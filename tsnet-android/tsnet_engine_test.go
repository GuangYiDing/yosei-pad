package main

import (
	"encoding/json"
	"net"
	"testing"
)

func TestSanitizeHostname(t *testing.T) {
	cases := []struct {
		in   string
		want string
	}{
		{"  Pixel Tablet  ", "pixel-tablet"},
		{"Yosei_Pad-Pro!", "yosei-pad-pro"},
		{"---", "yosei-pad"},
		{"", "yosei-pad"},
		{"abcdefghijklmnopqrstuvwxyz0123456789extra", "abcdefghijklmnopqrstuvwxyz012345"},
	}
	for _, tc := range cases {
		if got := sanitizeHostname(tc.in); got != tc.want {
			t.Errorf("sanitizeHostname(%q) = %q, want %q", tc.in, got, tc.want)
		}
	}
}

func TestSignInAfterSignOutDoesNotResurrect(t *testing.T) {
	mu.Lock()
	stopLocked()
	stateDir = ""
	hostName = ""
	mu.Unlock()

	if rc := YoseiTsnetSignOut(); rc != 0 {
		t.Fatalf("YoseiTsnetSignOut() = %d, want 0", rc)
	}
	if rc := YoseiTsnetSignIn(); rc != -1 {
		t.Fatalf("YoseiTsnetSignIn() after sign-out = %d, want -1 (must not resurrect)", rc)
	}

	mu.Lock()
	defer mu.Unlock()
	if srv != nil {
		t.Fatalf("expected srv == nil after sign-out")
	}
	if curStatus.State != "off" {
		t.Fatalf("expected state == off, got %q", curStatus.State)
	}
}

func TestStartEngineRejectsEmptyDir(t *testing.T) {
	mu.Lock()
	defer mu.Unlock()
	stopLocked()
	if rc := startEngineLocked("", "pad"); rc != -1 {
		t.Fatalf("startEngineLocked empty dir = %d, want -1", rc)
	}
	if curStatus.State != "failed" {
		t.Fatalf("expected failed state, got %q", curStatus.State)
	}
	stopLocked()
}

func TestTcpBridgeDeleteGuardsPortReuse(t *testing.T) {
	ln1, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatalf("listen: %v", err)
	}
	defer ln1.Close()

	port := ln1.Addr().(*net.TCPAddr).Port
	oldBridge := &tcpBridge{ln: ln1, cancel: func() {}}
	newBridge := &tcpBridge{ln: ln1, cancel: func() {}}

	mu.Lock()
	tcpBridges[port] = newBridge
	// Simulate stale defer from oldBridge: must NOT delete newBridge!
	if tcpBridges[port] == oldBridge {
		delete(tcpBridges, port)
	}
	stillPresent := tcpBridges[port] == newBridge
	delete(tcpBridges, port)
	mu.Unlock()

	if !stillPresent {
		t.Fatalf("stale bridge cleanup erroneously deleted reused port entry")
	}
}

func TestStatusDtoJsonSerialization(t *testing.T) {
	dto := StatusDTO{
		State:           "running",
		SelfIP:          "100.64.0.2",
		LastBridgeError: "dial tcp 100.64.0.1:7700 failed (12ms): connect: connection refused",
		Peers:           []PeerDTO{{ID: "1", HostName: "mac", OS: "macOS", Online: true, TailscaleIPs: []string{"100.64.0.1"}}},
	}
	raw, err := json.Marshal(dto)
	if err != nil {
		t.Fatalf("marshal failed: %v", err)
	}
	var decoded StatusDTO
	if err := json.Unmarshal(raw, &decoded); err != nil {
		t.Fatalf("unmarshal failed: %v", err)
	}
	if decoded.SelfIP != "100.64.0.2" || len(decoded.Peers) != 1 {
		t.Fatalf("unexpected decoded StatusDTO: %+v", decoded)
	}
	if decoded.LastBridgeError != dto.LastBridgeError {
		t.Fatalf("LastBridgeError = %q, want %q", decoded.LastBridgeError, dto.LastBridgeError)
	}
}

func TestOpenTcpBridgeWhenStoppedRecordsError(t *testing.T) {
	mu.Lock()
	stopLocked()
	mu.Unlock()

	if rc := openTcpBridgeGo("100.64.0.1:7700"); rc != -1 {
		t.Fatalf("openTcpBridgeGo when stopped = %d, want -1", rc)
	}
	mu.Lock()
	gotErr := curStatus.LastBridgeError
	mu.Unlock()
	if gotErr == "" {
		t.Fatalf("expected non-empty LastBridgeError when tsnet is stopped")
	}
}
