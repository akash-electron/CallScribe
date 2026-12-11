package com.callscribe.app.selfadb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/** mDNS supplies ports only. Never connect to a discovered LAN host: both ADB endpoints use loopback. */
@Suppress("DEPRECATION")
internal class AdbDiscovery(context: Context) : AutoCloseable {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private val services = mutableMapOf<String, Pair<Boolean, Int>>()
    private val pending = ArrayDeque<Pair<Boolean, NsdServiceInfo>>()
    private var resolving = false
    private var closed = false
    private val multicast = context.applicationContext.getSystemService(WifiManager::class.java)
        .createMulticastLock("callscribe-adb-discovery").apply { setReferenceCounted(false); acquire() }
    private val mutablePairing = MutableStateFlow<List<Int>>(emptyList())
    val pairing = mutablePairing.asStateFlow()
    private val mutableConnect = MutableStateFlow<List<Int>>(emptyList())
    val connect = mutableConnect.asStateFlow()

    init { discover("_adb-tls-pairing._tcp.", true); discover("_adb-tls-connect._tcp.", false) }
    private fun discover(type: String, pairing: Boolean) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) { handler.post { if (!closed) { pending.add(pairing to info); resolveNext() } } }
            override fun onServiceLost(info: NsdServiceInfo) { handler.post {
                services.remove(info.serviceName + pairing); publish()
            } }
        }
        listeners += listener
        runCatching { manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }.getOrNull()
    }
    private fun resolveNext() {
        if (closed || resolving || pending.isEmpty()) return
        val (pairing, info) = pending.removeFirst(); resolving = true
        try { manager.resolveService(info, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, code: Int) { handler.post { resolving = false; resolveNext() } }
            override fun onServiceResolved(info: NsdServiceInfo) { handler.post {
                if (!closed && info.port in 1..65535) services[info.serviceName + pairing] = pairing to info.port
                resolving = false; publish(); resolveNext()
            } }
        }) } catch (_: RuntimeException) { resolving = false; resolveNext() }
    }
    private fun publish() {
        mutablePairing.value = services.values.filter { it.first }.map { it.second }.distinct()
        mutableConnect.value = services.values.filter { !it.first }.map { it.second }.distinct()
    }
    override fun close() {
        closed = true
        listeners.forEach { runCatching { manager.stopServiceDiscovery(it) }.getOrNull() }; listeners.clear()
        pending.clear(); services.clear(); publish()
        if (multicast.isHeld) multicast.release()
    }
}
