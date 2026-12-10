package main

/*
#cgo android LDFLAGS: -llog
#include <stdlib.h>
extern void yosei_android_log(int level, const char* msg);
*/
import "C"

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"sync/atomic"
	"time"
	"unsafe"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

type AndroidIfaceDTO struct {
	Name     string   `json:"name"`
	Index    int      `json:"index"`
	MTU      int      `json:"mtu"`
	Loopback bool     `json:"loopback"`
	Up       bool     `json:"up"`
	Addrs    []string `json:"addrs"` // CIDR strings e.g. "10.0.2.16/24"
}

type PeerDTO struct {
	ID           string   `json:"id"`
	HostName     string   `json:"hostName"`
	DNSName      string   `json:"dnsName"`
	TailscaleIPs []string `json:"tailscaleIPs"`
	OS           string   `json:"os"`
	Online       bool     `json:"online"`
	Active       bool     `json:"active"`
	Relay        string   `json:"relay"`
	CurAddr      string   `json:"curAddr"`
}

type StatusDTO struct {
	State           string    `json:"state"` // off | starting | needsSignIn | needsApproval | running | failed
	AuthURL         string    `json:"authURL"`
	SelfIP          string    `json:"selfIP"`
	SelfDNS         string    `json:"selfDNS"`
	TailnetName     string    `json:"tailnetName"`
	Error           string    `json:"error"`
	LastBridgeError string    `json:"lastBridgeError"`
	Peers           []PeerDTO `json:"peers"`
}

type tcpBridge struct {
	ln         net.Listener
	remoteConn net.Conn
	cancel     context.CancelFunc
}

type udpBridge struct {
	localConn  net.PacketConn
	remoteConn net.Conn
	cancel     context.CancelFunc
}

var (
	mu         sync.Mutex
	srv        *tsnet.Server
	lc         *local.Client
	watchCtx   context.Context
	watchStop  context.CancelFunc
	curStatus  = StatusDTO{State: "off", Peers: []PeerDTO{}}
	stateDir   string
	hostName   string
	nextBridge atomic.Int64
	tcpBridges = map[int]*tcpBridge{}
	udpBridges = map[int]*udpBridge{}

	androidIfacesMu sync.RWMutex
	androidIfaces   []netmon.Interface

	lastStatusRefreshNs atomic.Int64
	tcpCopyBufPool      = sync.Pool{
		New: func() any {
			b := make([]byte, 128*1024)
			return &b
		},
	}
)

func init() {
	// Android API 30+ blocks netlink RTM_GETLINK for unprivileged apps.
	// Register an alternate netmon interface getter backed by Android ConnectivityManager.
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		androidIfacesMu.RLock()
		defer androidIfacesMu.RUnlock()
		if len(androidIfaces) > 0 {
			out := make([]netmon.Interface, len(androidIfaces))
			copy(out, androidIfaces)
			return out, nil
		}
		// Safe non-empty fallback before first ConnectivityManager push
		_, ipNet, _ := net.ParseCIDR("127.0.0.1/8")
		return []netmon.Interface{{
			Interface: &net.Interface{
				Index: 1,
				MTU:   65536,
				Name:  "lo",
				Flags: net.FlagUp | net.FlagLoopback | net.FlagRunning,
			},
			AltAddrs: []net.Addr{ipNet},
		}}, nil
	})

	// Android has no /etc/resolv.conf; ensure Go's pure-Go DNS resolver has working public resolvers
	// alongside Tailscale's built-in DNS fallback & bootstrap IPs.
	if _, err := os.Stat("/etc/resolv.conf"); err != nil {
		net.DefaultResolver = &net.Resolver{
			PreferGo: true,
			Dial: func(ctx context.Context, network, address string) (net.Conn, error) {
				d := net.Dialer{Timeout: 4 * time.Second}
				conn, err := d.DialContext(ctx, "udp", "1.1.1.1:53")
				if err != nil {
					return d.DialContext(ctx, "udp", "8.8.8.8:53")
				}
				return conn, nil
			},
		}
	}
}

const (
	androidLogInfo  = 4
	androidLogWarn  = 5
	androidLogError = 6
)

func logBridge(level int, format string, args ...any) {
	msg := fmt.Sprintf(format, args...)
	log.Printf("[YoseiTsnet] %s", msg)
	cMsg := C.CString(msg)
	C.yosei_android_log(C.int(level), cMsg)
	C.free(unsafe.Pointer(cMsg))
}

func setLastBridgeError(msg string) {
	mu.Lock()
	curStatus.LastBridgeError = msg
	mu.Unlock()
}

func sanitizeHostname(raw string) string {
	var b strings.Builder
	for _, r := range strings.ToLower(strings.TrimSpace(raw)) {
		if (r >= 'a' && r <= 'z') || (r >= '0' && r <= '9') {
			b.WriteRune(r)
		} else if r == ' ' || r == '-' || r == '_' {
			if b.Len() > 0 {
				b.WriteByte('-')
			}
		}
	}
	res := strings.Trim(b.String(), "-")
	if res == "" {
		return "yosei-pad"
	}
	if len(res) > 32 {
		res = strings.TrimRight(res[:32], "-")
	}
	return res
}

func updateStatusLocked(fn func(s *StatusDTO)) {
	fn(&curStatus)
	if curStatus.Peers == nil {
		curStatus.Peers = []PeerDTO{}
	}
}

func refreshStatusFromLocalClient(ctx context.Context, client *local.Client) {
	if client == nil {
		return
	}
	cctx, cancel := context.WithTimeout(ctx, 3*time.Second)
	defer cancel()
	st, err := client.Status(cctx)
	if err != nil || st == nil {
		return
	}
	mu.Lock()
	defer mu.Unlock()
	if lc != client {
		return
	}
	switch st.BackendState {
	case "Running":
		curStatus.State = "running"
		curStatus.AuthURL = ""
		curStatus.Error = ""
	case "NeedsLogin":
		curStatus.State = "needsSignIn"
		if st.AuthURL != "" {
			curStatus.AuthURL = st.AuthURL
		}
	case "NeedsMachineAuth":
		curStatus.State = "needsApproval"
		curStatus.AuthURL = ""
	case "Starting":
		if curStatus.State != "needsSignIn" {
			curStatus.State = "starting"
		}
	case "Stopped":
		if curStatus.State != "off" {
			curStatus.State = "off"
		}
	}
	if st.Self != nil {
		if len(st.Self.TailscaleIPs) > 0 {
			curStatus.SelfIP = st.Self.TailscaleIPs[0].String()
		}
		curStatus.SelfDNS = strings.TrimSuffix(st.Self.DNSName, ".")
	}
	if st.CurrentTailnet != nil {
		curStatus.TailnetName = st.CurrentTailnet.Name
	}
	peers := make([]PeerDTO, 0, len(st.Peer))
	for _, p := range st.Peer {
		if p == nil {
			continue
		}
		ips := make([]string, 0, len(p.TailscaleIPs))
		for _, ip := range p.TailscaleIPs {
			if ip.Is4() {
				ips = append(ips, ip.String())
			}
		}
		if len(ips) == 0 {
			for _, ip := range p.TailscaleIPs {
				ips = append(ips, ip.String())
			}
		}
		peers = append(peers, PeerDTO{
			ID:           string(p.ID),
			HostName:     p.HostName,
			DNSName:      strings.TrimSuffix(p.DNSName, "."),
			TailscaleIPs: ips,
			OS:           p.OS,
			Online:       p.Online,
			Active:       p.Active,
			Relay:        p.Relay,
			CurAddr:      p.CurAddr,
		})
	}
	curStatus.Peers = peers
	lastStatusRefreshNs.Store(time.Now().UnixNano())
}

func startWatcher(ctx context.Context, s *tsnet.Server) {
	if err := s.Start(); err != nil {
		mu.Lock()
		if srv == s {
			curStatus.State = "failed"
			curStatus.Error = err.Error()
		}
		mu.Unlock()
		return
	}

	client, err := s.LocalClient()
	if err != nil {
		mu.Lock()
		if srv == s {
			curStatus.State = "failed"
			curStatus.Error = err.Error()
		}
		mu.Unlock()
		return
	}

	mu.Lock()
	if srv != s {
		mu.Unlock()
		return
	}
	lc = client
	mu.Unlock()

	// Watch IPN bus for instant AuthURL / Running / NeedsMachineAuth transitions
	go func() {
		for ctx.Err() == nil {
			watcher, err := client.WatchIPNBus(ctx, ipn.NotifyInitialState)
			if err != nil {
				time.Sleep(1 * time.Second)
				continue
			}
			for {
				n, err := watcher.Next()
				if err != nil {
					break
				}
				mu.Lock()
				if lc != client {
					mu.Unlock()
					watcher.Close()
					return
				}
				if n.BrowseToURL != nil && *n.BrowseToURL != "" {
					curStatus.AuthURL = *n.BrowseToURL
					curStatus.State = "needsSignIn"
					curStatus.Error = ""
				}
				if n.State != nil {
					switch *n.State {
					case ipn.Running:
						curStatus.State = "running"
						curStatus.AuthURL = ""
						curStatus.Error = ""
					case ipn.NeedsLogin:
						curStatus.State = "needsSignIn"
					case ipn.NeedsMachineAuth:
						curStatus.State = "needsApproval"
						curStatus.AuthURL = ""
					case ipn.Starting:
						if curStatus.State != "needsSignIn" {
							curStatus.State = "starting"
						}
					case ipn.Stopped:
						curStatus.State = "off"
					}
				}
				mu.Unlock()
				refreshStatusFromLocalClient(ctx, client)
			}
			watcher.Close()
			if ctx.Err() != nil {
				return
			}
			time.Sleep(1 * time.Second)
		}
	}()

	// Periodic peer/online status refresh every 8 seconds while running
	go func() {
		ticker := time.NewTicker(8 * time.Second)
		defer ticker.Stop()
		refreshStatusFromLocalClient(ctx, client)
		for {
			select {
			case <-ctx.Done():
				return
			case <-ticker.C:
				refreshStatusFromLocalClient(ctx, client)
			}
		}
	}()
}

func stopLocked() {
	if watchStop != nil {
		watchStop()
		watchStop = nil
	}
	for port, b := range tcpBridges {
		b.cancel()
		_ = b.ln.Close()
		if b.remoteConn != nil {
			_ = b.remoteConn.Close()
		}
		delete(tcpBridges, port)
	}
	for port, b := range udpBridges {
		b.cancel()
		_ = b.localConn.Close()
		if b.remoteConn != nil {
			_ = b.remoteConn.Close()
		}
		delete(udpBridges, port)
	}
	if srv != nil {
		_ = srv.Close()
		srv = nil
	}
	lc = nil
	curStatus = StatusDTO{State: "off", Peers: []PeerDTO{}}
}

//export YoseiTsnetSetInterfaces
func YoseiTsnetSetInterfaces(cIfacesJson *C.char, cDefaultIf *C.char, cDefaultGw *C.char) {
	raw := C.GoString(cIfacesJson)
	defIf := strings.TrimSpace(C.GoString(cDefaultIf))
	defGw := strings.TrimSpace(C.GoString(cDefaultGw))

	var dtos []AndroidIfaceDTO
	if err := json.Unmarshal([]byte(raw), &dtos); err == nil {
		list := make([]netmon.Interface, 0, len(dtos))
		for i, d := range dtos {
			flags := net.FlagBroadcast | net.FlagMulticast
			if d.Up {
				flags |= net.FlagUp | net.FlagRunning
			}
			if d.Loopback {
				flags |= net.FlagLoopback
			}
			mtu := d.MTU
			if mtu <= 0 {
				mtu = 1500
			}
			idx := d.Index
			if idx <= 0 {
				idx = i + 1
			}
			addrs := make([]net.Addr, 0, len(d.Addrs))
			for _, cidr := range d.Addrs {
				ip, ipNet, err := net.ParseCIDR(cidr)
				if err == nil && ipNet != nil {
					addrs = append(addrs, &net.IPNet{IP: ip, Mask: ipNet.Mask})
				}
			}
			list = append(list, netmon.Interface{
				Interface: &net.Interface{
					Index: idx,
					MTU:   mtu,
					Name:  d.Name,
					Flags: flags,
				},
				AltAddrs: addrs,
			})
		}
		androidIfacesMu.Lock()
		androidIfaces = list
		androidIfacesMu.Unlock()
	}

	updatePlatformDefaultRoute(defIf, defGw)
}

func startEngineLocked(dir string, host string) int {
	if srv != nil {
		return 0
	}
	if dir == "" {
		curStatus = StatusDTO{State: "failed", Error: "empty state directory", Peers: []PeerDTO{}}
		return -1
	}
	if err := os.MkdirAll(dir, 0700); err != nil {
		curStatus = StatusDTO{State: "failed", Error: err.Error(), Peers: []PeerDTO{}}
		return -1
	}
	// Android app processes do not set HOME / XDG_CACHE_HOME / TMPDIR; tailscale's
	// internal logstate / cache helpers require writable directories inside app storage.
	cacheDir := filepath.Join(dir, "cache")
	configDir := filepath.Join(dir, "config")
	tmpDir := filepath.Join(dir, "tmp")
	_ = os.MkdirAll(cacheDir, 0700)
	_ = os.MkdirAll(configDir, 0700)
	_ = os.MkdirAll(tmpDir, 0700)
	_ = os.Setenv("HOME", dir)
	_ = os.Setenv("XDG_CACHE_HOME", cacheDir)
	_ = os.Setenv("XDG_CONFIG_HOME", configDir)
	_ = os.Setenv("TMPDIR", tmpDir)

	stateDir = dir
	hostName = sanitizeHostname(host)
	s := &tsnet.Server{
		Dir:      dir,
		Hostname: hostName,
		Logf:     func(format string, args ...any) {},
		UserLogf: func(format string, args ...any) {
			logBridge(androidLogInfo, format, args...)
		},
	}
	ctx, cancel := context.WithCancel(context.Background())
	srv = s
	watchCtx = ctx
	watchStop = cancel
	curStatus = StatusDTO{State: "starting", Peers: []PeerDTO{}}

	go startWatcher(ctx, s)
	return 0
}

//export YoseiTsnetStart
func YoseiTsnetStart(cDir *C.char, cHostname *C.char) C.int {
	dir := C.GoString(cDir)
	host := C.GoString(cHostname)

	mu.Lock()
	defer mu.Unlock()
	return C.int(startEngineLocked(dir, host))
}

//export YoseiTsnetSignIn
func YoseiTsnetSignIn() C.int {
	mu.Lock()
	client := lc
	s := srv
	dir := stateDir
	host := hostName
	if s == nil {
		if dir != "" {
			rc := startEngineLocked(dir, host)
			mu.Unlock()
			return C.int(rc)
		}
		mu.Unlock()
		return -1
	}
	mu.Unlock()

	if client == nil {
		return -1
	}
	go func() {
		ctx, cancel := context.WithTimeout(context.Background(), 15*time.Second)
		defer cancel()
		_ = client.StartLoginInteractive(ctx)
		refreshStatusFromLocalClient(ctx, client)
	}()
	return 0
}

//export YoseiTsnetSignOut
func YoseiTsnetSignOut() C.int {
	mu.Lock()
	client := lc
	dir := stateDir
	mu.Unlock()

	if client != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		_ = client.Logout(ctx)
		cancel()
	}

	mu.Lock()
	stopLocked()
	stateDir = ""
	hostName = ""
	mu.Unlock()

	if dir != "" {
		_ = os.RemoveAll(dir)
	}
	return 0
}

//export YoseiTsnetStop
func YoseiTsnetStop() {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
}

//export YoseiTsnetGetStatusJson
func YoseiTsnetGetStatusJson() *C.char {
	mu.Lock()
	client := lc
	ctx := watchCtx
	mu.Unlock()

	if client != nil && ctx != nil {
		// Avoid redundant synchronous IPC if IPN watcher or ticker refreshed within the last 1s
		if time.Now().UnixNano()-lastStatusRefreshNs.Load() > int64(time.Second) {
			refreshStatusFromLocalClient(ctx, client)
		}
	}

	mu.Lock()
	snap := curStatus
	mu.Unlock()

	raw, err := json.Marshal(snap)
	if err != nil {
		return C.CString(`{"state":"failed","error":"json marshal failed","peers":[]}`)
	}
	return C.CString(string(raw))
}

//export YoseiTsnetOpenTcpBridge
func YoseiTsnetOpenTcpBridge(cTargetAddr *C.char) C.int {
	return C.int(openTcpBridgeGo(strings.TrimSpace(C.GoString(cTargetAddr))))
}

func openTcpBridgeGo(target string) int {
	if target == "" {
		setLastBridgeError("empty target address")
		return -1
	}

	mu.Lock()
	s := srv
	curStatus.LastBridgeError = ""
	mu.Unlock()
	if s == nil {
		setLastBridgeError("tsnet engine is not running")
		return -1
	}

	ctx, cancel := context.WithCancel(context.Background())
	t0 := time.Now()
	dialCtx, dialCancel := context.WithTimeout(ctx, 10*time.Second)
	remoteConn, err := s.Dial(dialCtx, "tcp", target)
	dialCancel()
	if err != nil {
		cancel()
		errMsg := fmt.Sprintf("dial tcp %s failed (%dms): %v", target, time.Since(t0).Milliseconds(), err)
		setLastBridgeError(errMsg)
		logBridge(androidLogError, "TCP bridge %s", errMsg)
		return -1
	}
	if tc, ok := remoteConn.(*net.TCPConn); ok {
		_ = tc.SetNoDelay(true)
	}
	logBridge(androidLogInfo, "TCP bridge dialed %s in %dms", target, time.Since(t0).Milliseconds())

	ln, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		cancel()
		_ = remoteConn.Close()
		errMsg := fmt.Sprintf("local listen failed: %v", err)
		setLastBridgeError(errMsg)
		logBridge(androidLogError, "TCP bridge %s", errMsg)
		return -1
	}
	localPort := ln.Addr().(*net.TCPAddr).Port

	bridge := &tcpBridge{ln: ln, remoteConn: remoteConn, cancel: cancel}
	mu.Lock()
	tcpBridges[localPort] = bridge
	mu.Unlock()

	go func() {
		defer func() {
			cancel()
			_ = ln.Close()
			_ = remoteConn.Close()
			mu.Lock()
			if tcpBridges[localPort] == bridge {
				delete(tcpBridges, localPort)
			}
			mu.Unlock()
		}()
		if tcpLn, ok := ln.(*net.TCPListener); ok {
			_ = tcpLn.SetDeadline(time.Now().Add(8 * time.Second))
		}
		localConn, err := ln.Accept()
		if err != nil {
			logBridge(androidLogWarn, "TCP bridge 127.0.0.1:%d -> %s accept ended: %v", localPort, target, err)
			return
		}
		defer localConn.Close()
		// Single-connection handoff: stop listening once the caller attaches.
		_ = ln.Close()
		if tc, ok := localConn.(*net.TCPConn); ok {
			_ = tc.SetNoDelay(true)
			_ = tc.SetReadBuffer(512 * 1024)
			_ = tc.SetWriteBuffer(512 * 1024)
		}

		done := make(chan struct{}, 2)
		go func() {
			bufPtr := tcpCopyBufPool.Get().(*[]byte)
			defer tcpCopyBufPool.Put(bufPtr)
			_, _ = io.CopyBuffer(remoteConn, localConn, *bufPtr)
			done <- struct{}{}
		}()
		go func() {
			bufPtr := tcpCopyBufPool.Get().(*[]byte)
			defer tcpCopyBufPool.Put(bufPtr)
			_, _ = io.CopyBuffer(localConn, remoteConn, *bufPtr)
			done <- struct{}{}
		}()
		select {
		case <-done:
		case <-ctx.Done():
		}
	}()

	return localPort
}

//export YoseiTsnetCloseTcpBridge
func YoseiTsnetCloseTcpBridge(port C.int) {
	mu.Lock()
	b, ok := tcpBridges[int(port)]
	if ok {
		delete(tcpBridges, int(port))
	}
	mu.Unlock()
	if ok {
		b.cancel()
		_ = b.ln.Close()
		if b.remoteConn != nil {
			_ = b.remoteConn.Close()
		}
	}
}

//export YoseiTsnetOpenUdpBridge
func YoseiTsnetOpenUdpBridge(cTargetAddr *C.char) C.int {
	target := strings.TrimSpace(C.GoString(cTargetAddr))
	if target == "" {
		return -1
	}

	mu.Lock()
	s := srv
	mu.Unlock()
	if s == nil {
		return -1
	}

	localConn, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		return -1
	}
	localUDP, ok := localConn.(*net.UDPConn)
	if !ok {
		_ = localConn.Close()
		return -1
	}
	_ = localUDP.SetReadBuffer(2 * 1024 * 1024)
	_ = localUDP.SetWriteBuffer(2 * 1024 * 1024)

	ctx, cancel := context.WithCancel(context.Background())
	t0 := time.Now()
	dialCtx, dialCancel := context.WithTimeout(ctx, 10*time.Second)
	remoteConn, err := s.Dial(dialCtx, "udp", target)
	dialCancel()
	if err != nil {
		cancel()
		_ = localConn.Close()
		errMsg := fmt.Sprintf("dial udp %s failed (%dms): %v", target, time.Since(t0).Milliseconds(), err)
		setLastBridgeError(errMsg)
		logBridge(androidLogWarn, "UDP bridge %s", errMsg)
		return -1
	}
	logBridge(androidLogInfo, "UDP bridge dialed %s in %dms", target, time.Since(t0).Milliseconds())

	localPort := localUDP.LocalAddr().(*net.UDPAddr).Port
	bridge := &udpBridge{
		localConn:  localConn,
		remoteConn: remoteConn,
		cancel:     cancel,
	}
	mu.Lock()
	udpBridges[localPort] = bridge
	mu.Unlock()

	var closeOnce sync.Once
	closeBridge := func() {
		closeOnce.Do(func() {
			cancel()
			_ = localConn.Close()
			_ = remoteConn.Close()
			mu.Lock()
			if udpBridges[localPort] == bridge {
				delete(udpBridges, localPort)
			}
			mu.Unlock()
		})
	}

	var appAddrPtr atomic.Pointer[netip.AddrPort]

	// Local Android app -> tsnet remote UDP 7703 (lock-free, zero-allocation ReadFromUDPAddrPort)
	go func() {
		defer closeBridge()
		buf := make([]byte, 4096)
		var lastAddr netip.AddrPort
		for ctx.Err() == nil {
			n, addr, err := localUDP.ReadFromUDPAddrPort(buf)
			if err != nil {
				return
			}
			if addr != lastAddr {
				lastAddr = addr
				a := addr
				appAddrPtr.Store(&a)
			}
			if n > 0 {
				if _, werr := remoteConn.Write(buf[:n]); werr != nil {
					return
				}
			}
		}
	}()

	// tsnet remote UDP 7703 -> Local Android app (lock-free, zero-allocation WriteToUDPAddrPort)
	go func() {
		defer closeBridge()
		buf := make([]byte, 4096)
		for ctx.Err() == nil {
			n, err := remoteConn.Read(buf)
			if err != nil {
				return
			}
			dst := appAddrPtr.Load()
			if n > 0 && dst != nil {
				if _, werr := localUDP.WriteToUDPAddrPort(buf[:n], *dst); werr != nil {
					return
				}
			}
		}
	}()

	return C.int(localPort)
}

//export YoseiTsnetCloseUdpBridge
func YoseiTsnetCloseUdpBridge(port C.int) {
	mu.Lock()
	b, ok := udpBridges[int(port)]
	if ok {
		delete(udpBridges, int(port))
	}
	mu.Unlock()
	if ok {
		b.cancel()
		_ = b.localConn.Close()
		if b.remoteConn != nil {
			_ = b.remoteConn.Close()
		}
	}
}

//export YoseiTsnetFreeString
func YoseiTsnetFreeString(s *C.char) {
	if s != nil {
		C.free(unsafe.Pointer(s))
	}
}

func main() {
	fmt.Println("yosei-tsnet shared library")
}
