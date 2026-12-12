package com.callscribe.app.recording

import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.callscribe.app.core.AudioRoute
import com.callscribe.app.core.AudioDeviceSnapshot

/** Observe connections AND selected communication-device changes without opening an activity. */
internal class AudioRouteMonitor(
    private val audio: AudioManager?,
    private val changed: (AudioRoute) -> Unit
) : AutoCloseable {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var last: AudioRoute? = null
    private var lastDevice: AudioDeviceSnapshot? = null
    var bluetoothNamesAllowed: () -> Boolean = { Build.VERSION.SDK_INT < 31 }
    var onDeviceChanged: ((AudioDeviceSnapshot) -> Unit)? = null
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = refresh()
    }
    private var communicationListener: AudioManager.OnCommunicationDeviceChangedListener? = null
    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            refresh()
            // Legacy speakerphone toggles have no route callback; also covers OEM callback omissions.
            handler.postDelayed(this, 500)
        }
    }

    fun start() {
        if (running) return
        running = true
        try { audio?.registerAudioDeviceCallback(devices, handler) } catch (_: RuntimeException) { }
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnCommunicationDeviceChangedListener { refresh() }
            communicationListener = listener
            try { audio?.addOnCommunicationDeviceChangedListener({ handler.post(it) }, listener) }
            catch (_: RuntimeException) { }
        }
        refresh()
        handler.postDelayed(poll, 500)
    }

    fun refresh() {
        if (!running) return
        val device = ActiveAudioRoute.device(audio, bluetoothNamesAllowed())
        val route = device.route
        if (device != lastDevice) { lastDevice = device; onDeviceChanged?.invoke(device) }
        if (route == last) return
        last = route
        changed(route)
    }

    override fun close() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        try { audio?.unregisterAudioDeviceCallback(devices) } catch (_: RuntimeException) { }
        if (Build.VERSION.SDK_INT >= 31) communicationListener?.let {
            try { audio?.removeOnCommunicationDeviceChangedListener(it) } catch (_: RuntimeException) { }
        }
        communicationListener = null
    }
}
