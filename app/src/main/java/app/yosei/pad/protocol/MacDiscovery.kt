package app.yosei.pad.protocol

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import app.yosei.pad.tailnet.TailnetPeer
import app.yosei.pad.tailnet.TailnetPeerProbe
import app.yosei.pad.tailnet.TailnetYoseiProbeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

data class DiscoveredMac(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val model: String = "",
    val source: String = "LAN",
    val hostKeyBase64: String = ""
)

/**
 * Discovers Yosei Mac hosts via Bonjour/mDNS (_macworkspace._tcp.) and automatically
 * probes the Android Emulator host bridge (10.0.2.2:7700) when running in an emulator.
 *
 * - Acquires a WifiManager.MulticastLock while active so mDNS packets are not filtered by Wi-Fi firmware.
 * - Serializes NsdManager.resolveService calls to avoid FAILURE_ALREADY_ACTIVE when multiple Macs exist.
 */
class MacDiscovery(
    context: Context,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val _discovered = MutableStateFlow<List<DiscoveredMac>>(emptyList())
    val discovered: StateFlow<List<DiscoveredMac>> = _discovered.asStateFlow()

    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val foundMap = LinkedHashMap<String, DiscoveredMac>()

    private val resolveLock = Any()
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    /**
     * Merges ONLY online macOS Tailscale peers that have been verified to run Yosei on port 7700,
     * so offline Tailnet devices and non-Yosei nodes never clutter the Home screen.
     */
    fun updateTailnetPeers(
        peers: List<TailnetPeer>,
        probes: Map<String, TailnetPeerProbe> = emptyMap()
    ) {
        val verified = filterVerifiedTailnetPeers(peers, probes)
        synchronized(foundMap) {
            foundMap.keys.removeAll { it.startsWith("ts:") }
            for (mac in verified) {
                foundMap[mac.id] = mac
            }
            _discovered.value = foundMap.values.toList()
        }
    }

    fun start() {
        stop()
        synchronized(foundMap) {
            foundMap.keys.removeAll { it.startsWith("nsd:") }
            _discovered.value = foundMap.values.toList()
        }
        acquireMulticastLock()
        probeEmulatorHostIfApplicable()
        startNsdDiscovery()
    }

    fun stop() {
        synchronized(resolveLock) {
            resolveQueue.clear()
            resolving = false
        }
        discoveryListener?.let { listener ->
            try {
                nsdManager.stopServiceDiscovery(listener)
            } catch (_: Exception) {
            }
        }
        discoveryListener = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        try {
            val lock = multicastLock ?: wifiManager?.createMulticastLock("yosei_mdns_lock")?.apply {
                setReferenceCounted(false)
            }
            multicastLock = lock
            if (lock != null && !lock.isHeld) {
                lock.acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "MulticastLock acquire failed: ${e.message}")
        }
    }

    private fun releaseMulticastLock() {
        try {
            multicastLock?.let { lock ->
                if (lock.isHeld) lock.release()
            }
        } catch (_: Exception) {
        }
    }

    private fun isEmulator(): Boolean {
        return Build.FINGERPRINT.startsWith("generic")
            || Build.FINGERPRINT.contains("emulator")
            || Build.MODEL.contains("Emulator")
            || Build.MODEL.contains("sdk_gphone")
            || Build.HARDWARE.contains("ranchu")
            || Build.HARDWARE.contains("goldfish")
    }

    private fun probeEmulatorHostIfApplicable() {
        if (!isEmulator()) return
        scope.launch(Dispatchers.IO) {
            try {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress("10.0.2.2", YoseiWire.DEFAULT_PORT), 1200)
                }
                addOrUpdate(
                    DiscoveredMac(
                        id = "emu-host",
                        name = "This Mac (Host Bridge)",
                        host = "10.0.2.2",
                        port = YoseiWire.DEFAULT_PORT,
                        model = "Local Mac via Emulator",
                        source = "USB / Local"
                    )
                )
            } catch (_: Exception) {
                // Yosei Mac not listening on 7700 yet
            }
        }
    }

    private fun startNsdDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                Log.d(TAG, "mDNS discovery started for $regType")
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.contains("macworkspace")) {
                    enqueueResolve(serviceInfo)
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                synchronized(foundMap) {
                    foundMap.remove("nsd:${serviceInfo.serviceName}")
                    _discovered.value = foundMap.values.toList()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "mDNS start failed: $errorCode")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        discoveryListener = listener
        try {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            Log.w(TAG, "discoverServices failed", e)
        }
    }

    private fun enqueueResolve(serviceInfo: NsdServiceInfo) {
        val next: NsdServiceInfo? = synchronized(resolveLock) {
            if (resolveQueue.none { it.serviceName == serviceInfo.serviceName }) {
                resolveQueue.addLast(serviceInfo)
            }
            if (!resolving) {
                resolving = true
                resolveQueue.removeFirstOrNull()
            } else {
                null
            }
        }
        if (next != null) {
            resolveNext(next)
        }
    }

    private fun onResolveDone() {
        val next: NsdServiceInfo? = synchronized(resolveLock) {
            val polled = resolveQueue.removeFirstOrNull()
            if (polled == null) {
                resolving = false
            }
            polled
        }
        if (next != null) {
            resolveNext(next)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNext(serviceInfo: NsdServiceInfo) {
        try {
            nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "Resolve failed for ${serviceInfo.serviceName}: $errorCode")
                    onResolveDone()
                }

                override fun onServiceResolved(resolved: NsdServiceInfo) {
                    val hostAddr = resolved.host
                    val ip = if (hostAddr is Inet4Address) hostAddr.hostAddress else hostAddr?.hostAddress
                    if (!ip.isNullOrBlank()) {
                        val modelBytes = resolved.attributes["model"]
                        val model = modelBytes?.toString(Charsets.UTF_8) ?: "Mac"
                        addOrUpdate(
                            DiscoveredMac(
                                id = "nsd:${resolved.serviceName}",
                                name = resolved.serviceName,
                                host = ip,
                                port = resolved.port,
                                model = model,
                                source = "Wi-Fi / LAN"
                            )
                        )
                    }
                    onResolveDone()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "resolveService exception", e)
            onResolveDone()
        }
    }

    private fun addOrUpdate(mac: DiscoveredMac) {
        synchronized(foundMap) {
            foundMap[mac.id] = mac
            _discovered.value = foundMap.values.toList()
        }
    }

    companion object {
        private const val TAG = "MacDiscovery"
        private const val SERVICE_TYPE = "_macworkspace._tcp."

        /**
         * Pure filter: returns only online macOS Tailscale peers verified to answer Yosei's
         * Noise XX handshake on port 7700, ordered with direct WireGuard paths first.
         */
        fun filterVerifiedTailnetPeers(
            peers: List<TailnetPeer>,
            probes: Map<String, TailnetPeerProbe>
        ): List<DiscoveredMac> {
            return peers
                .filter { p ->
                    val ip = p.primaryIp ?: return@filter false
                    p.isMac && p.online && probes[ip]?.state == TailnetYoseiProbeState.AVAILABLE
                }
                .sortedWith(
                    compareByDescending<TailnetPeer> { it.curAddr.isNotBlank() }
                        .thenBy { it.hostName.lowercase() }
                )
                .mapNotNull { p ->
                    val ip = p.primaryIp ?: return@mapNotNull null
                    val probe = probes[ip] ?: return@mapNotNull null
                    val displayName = probe.hostName.ifBlank {
                        p.hostName.ifBlank { p.dnsName.substringBefore(".") }
                    }
                    DiscoveredMac(
                        id = "ts:${p.id}",
                        name = displayName,
                        host = ip,
                        port = YoseiWire.DEFAULT_PORT,
                        model = "Mac · Tailscale 在线",
                        source = "Tailscale",
                        hostKeyBase64 = probe.hostKeyBase64
                    )
                }
        }
    }
}
