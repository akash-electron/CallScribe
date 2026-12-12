package com.callscribe.app.selfadb

import android.content.Context
import android.net.ConnectivityManager
import android.net.LocalServerSocket
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Base64
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.security.SecureRandom

enum class SelfAdbState { UNSUPPORTED, OFF, NEEDS_WIFI, NEEDS_PAIR, SEARCHING, PAIRING, CONNECTING, CONNECTED, RETRY_PAIR }
enum class SelfAdbFailure { DISCOVERY, PAIRING_TLS, PAIRING_SPAKE2, PAIRING_PEER_INFO, IDENTITY_STORAGE, ADB_CONNECT, HELPER_START }
data class SelfAdbStatus(val state: SelfAdbState = SelfAdbState.NEEDS_PAIR, val pairingPortFound: Boolean = false,
                         val uid: Int? = null, val failure: SelfAdbFailure? = null)

/** Lives in the app process; all network/crypto work stays on IO. No arbitrary shell API is exposed. */
object SelfAdbController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableStatus = MutableStateFlow(SelfAdbStatus())
    val status = mutableStatus.asStateFlow()
    private var context: Context? = null
    private var discovery: AdbDiscovery? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var connectionJob: Job? = null
    private var monitorJob: Job? = null
    private var discoveryJobs = mutableListOf<Job>()
    private var helper: HelperConnection? = null
    private var owner: Any? = null
    private var pairingRequested = false

    @Synchronized fun initialize(supplied: Context) {
        if (!AppSettings(supplied).labEnabled) { mutableStatus.value = SelfAdbStatus(SelfAdbState.OFF); return }
        if (context != null) return
        context = supplied.applicationContext
        if (Build.VERSION.SDK_INT < 30) { mutableStatus.value = SelfAdbStatus(SelfAdbState.UNSUPPORTED); return }
        val connectivity = supplied.getSystemService(ConnectivityManager::class.java)
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { refresh() } }
            override fun onLost(network: Network) { scope.launch { disconnect(); restartDiscovery(); refresh() } }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { scope.launch { refresh() } }
        }.also { connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), it) }
        refresh()
    }

    private fun wifiAvailable(): Boolean = context?.getSystemService(ConnectivityManager::class.java)?.let { manager ->
        manager.allNetworks.any { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    } == true

    fun refresh() {
        val app = context ?: return
        if (Build.VERSION.SDK_INT < 30) return
        if (!AppSettings(app).selfAdbEnabled) { disconnect(); restartDiscovery(); mutableStatus.value = SelfAdbStatus(SelfAdbState.OFF); return }
        if (!wifiAvailable()) { disconnect(); restartDiscovery(); mutableStatus.value = SelfAdbStatus(SelfAdbState.NEEDS_WIFI); return }
        if (discovery == null) {
            val next = AdbDiscovery(app); discovery = next
            discoveryJobs += scope.launch { next.pairing.collect { ports ->
                mutableStatus.value = mutableStatus.value.copy(pairingPortFound = ports.isNotEmpty())
                if (pairingRequested) PairingNotifications.show(app, ports.isNotEmpty())
            } }
            discoveryJobs += scope.launch { next.connect.collect { ports -> if (ports.isNotEmpty()) reconnect() } }
        }
        if (helper != null || connectionJob?.isActive == true) return
        val prefs = SecureStorage.preferences(app, "self-adb")
        mutableStatus.value = SelfAdbStatus(if (prefs.contains("server-pin")) SelfAdbState.SEARCHING else SelfAdbState.NEEDS_PAIR,
            discovery?.pairing?.value?.isNotEmpty() == true)
        if (prefs.contains("server-pin")) reconnect()
    }

    fun beginPairing(context: Context) {
        if (!AppSettings(context).labEnabled) return
        initialize(context)
        AppSettings(context).selfAdbEnabled = true
        pairingRequested = true
        androidx.core.content.ContextCompat.startForegroundService(context, android.content.Intent(context, PairingSessionService::class.java))
        refresh()
        PairingNotifications.show(context, discovery?.pairing?.value?.isNotEmpty() == true)
    }

    fun pair(code: CharArray, finished: () -> Unit = {}) {
        val app = context
        if (app != null && !AppSettings(app).labEnabled) { code.fill('\u0000'); finished(); return }
        if (app == null || code.size != 6 || code.any { it !in '0'..'9' }) {
            code.fill('\u0000'); if (app != null) PairingNotifications.show(app, false, error = true); finished(); return
        }
        if (connectionJob?.isActive == true && status.value.state == SelfAdbState.PAIRING) { code.fill('\u0000'); finished(); return }
        connectionJob?.cancel()
        connectionJob = scope.launch {
            mutableStatus.value = SelfAdbStatus(SelfAdbState.PAIRING, true)
            var stage = SelfAdbFailure.DISCOVERY
            try {
                val port = withTimeout(12_000) { checkNotNull(discovery).pairing.first { it.isNotEmpty() }.single() }
                val result = withContext(Dispatchers.IO) { AdbPairing.pair(port, code, AdbIdentity.load(app)) { stage = it } }
                stage = SelfAdbFailure.IDENTITY_STORAGE
                check(SecureStorage.preferences(app, "self-adb").edit()
                    .putString("server-pin", Base64.encodeToString(result.certificatePin, Base64.NO_WRAP))
                    .putString("server-guid", result.guid).commit())
                pairingRequested = false
                PairingNotifications.done(app)
                mutableStatus.value = SelfAdbStatus(SelfAdbState.CONNECTING)
            } catch (_: TimeoutCancellationException) {
                mutableStatus.value = SelfAdbStatus(SelfAdbState.RETRY_PAIR, failure = stage)
                PairingNotifications.show(app, true, error = true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableStatus.value = SelfAdbStatus(SelfAdbState.RETRY_PAIR, failure = stage); PairingNotifications.show(app, true, error = true) }
            finally { code.fill('\u0000'); finished() }
            if (!pairingRequested) { connectionJob = null; reconnect() }
        }
    }

    fun reconnect() {
        val app = context ?: return
        if (helper != null || connectionJob?.isActive == true || !wifiAvailable() || !AppSettings(app).selfAdbEnabled) return
        val storedPin = SecureStorage.preferences(app, "self-adb").getString("server-pin", null) ?: return
        connectionJob = scope.launch {
            mutableStatus.value = SelfAdbStatus(SelfAdbState.CONNECTING)
            var stage = SelfAdbFailure.DISCOVERY
            try {
                val ports = withTimeout(15_000) { checkNotNull(discovery).connect.first { it.isNotEmpty() } }
                var connected: HelperConnection? = null
                for (port in ports) {
                    try { stage = SelfAdbFailure.ADB_CONNECT; connected = launchHelper(app, port, Base64.decode(storedPin, Base64.NO_WRAP)) { stage = it }; break }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* A discovered LAN service may not belong to this phone. Try loopback only. */ }
                }
                helper = checkNotNull(connected)
                mutableStatus.value = SelfAdbStatus(SelfAdbState.CONNECTED, uid = 2000)
                monitorJob?.cancel()
                monitorJob = scope.launch {
                    while (helper === connected) {
                        delay(5_000)
                        try { if (owner == null) connected.command(ShellProtocol.STATUS) }
                        catch (_: Exception) { disconnect(); mutableStatus.value = SelfAdbStatus(SelfAdbState.SEARCHING); reconnect(); break }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                mutableStatus.value = SelfAdbStatus(SelfAdbState.RETRY_PAIR, failure = stage)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableStatus.value = SelfAdbStatus(if (wifiAvailable()) SelfAdbState.RETRY_PAIR else SelfAdbState.NEEDS_WIFI, failure = stage) }
        }
    }

    private suspend fun launchHelper(app: Context, port: Int, pin: ByteArray, phase: (SelfAdbFailure) -> Unit): HelperConnection = withContext(Dispatchers.IO) {
        val random = SecureRandom()
        val token = ByteArray(32).also(random::nextBytes)
        val name = "callscribe-" + ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        val server = LocalServerSocket(name)
        var accepted: android.net.LocalSocket? = null
        try {
            coroutineScope {
                val accept = async(Dispatchers.IO) {
                    while (true) {
                        val candidate = server.accept()
                        candidate.soTimeout = 6_000
                        if (candidate.peerCredentials.uid != 2000) { candidate.close(); continue }
                        val supplied = ByteArray(32).also { DataInputStream(candidate.inputStream).readFully(it) }
                        val authentic = MessageDigest.isEqual(token, supplied); supplied.fill(0)
                        if (!authentic) { candidate.close(); continue }
                        DataOutputStream(candidate.outputStream).apply { writeInt(1); flush() }
                        accepted = candidate
                        return@async HelperConnection(candidate)
                    }
                    @Suppress("UNREACHABLE_CODE") error("Helper did not connect")
                }
                val command = "IFS= read -r cs_token; (printf '%s' \"\$cs_token\" | base64 -d | /system/bin/app_process " +
                    "-Djava.class.path=${shellQuote(app.applicationInfo.sourceDir)} /system/bin " +
                    "com.callscribe.app.selfadb.ShellMain $name ${app.applicationInfo.uid} >/dev/null 2>&1) </dev/null >/dev/null 2>&1 &"
                try {
                    AdbWire(port, AdbIdentity.load(app), pin).use { adb ->
                        phase(SelfAdbFailure.HELPER_START)
                        adb.shell(command, Base64.encode(token, Base64.NO_WRAP) + byteArrayOf(10))
                    }
                    withTimeout(10_000) { accept.await() }.also { it.command(ShellProtocol.STATUS) }
                } finally { server.close(); accept.cancel() }
            }
        } catch (failure: Exception) { runCatching { accepted?.close() }; throw failure }
        finally { token.fill(0); server.close() }
    }

    internal suspend fun acquire(client: Any): HelperConnection = withContext(Dispatchers.Main.immediate) {
        check(context?.let { AppSettings(it).labEnabled } == true) { "Lab is off" }
        check(owner == null) { "Built-in recorder is busy" }
        check(status.value.state == SelfAdbState.CONNECTED)
        checkNotNull(helper).also { owner = client }
    }
    internal fun release(client: Any) { if (owner === client) owner = null }
    private fun disconnect() { connectionJob?.cancel(); connectionJob = null; monitorJob?.cancel(); monitorJob = null; helper?.close(); helper = null; owner = null }
    private fun restartDiscovery() { discoveryJobs.forEach { it.cancel() }; discoveryJobs.clear(); discovery?.close(); discovery = null }
    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
