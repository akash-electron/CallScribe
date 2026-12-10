package com.callscribe.app.ui

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkQuery
import kotlinx.coroutines.launch

/** Show the Wi-Fi state only for a real queued upload blocked by its unmetered constraint. */
@Composable
internal fun rememberWaitingForWifi(): Set<String> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    fun unmetered(): Boolean = manager.activeNetwork?.let { manager.getNetworkCapabilities(it) }
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
    var connected by remember { mutableStateOf(unmetered()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { scope.launch { connected = unmetered() } }
            override fun onLost(network: Network) { scope.launch { connected = unmetered() } }
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { scope.launch { connected = unmetered() } }
        }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    val queued = remember(context) {
        WorkManager.getInstance(context).getWorkInfosFlow(WorkQuery.Builder.fromStates(listOf(WorkInfo.State.ENQUEUED)).build())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    return if (connected) emptySet() else queued.value.flatMap { info ->
        info.tags.filter { it.startsWith("callscribe-upload-") }.map { it.removePrefix("callscribe-upload-") }
    }.toSet()
}
