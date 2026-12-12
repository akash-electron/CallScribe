package com.callscribe.app.recording

import android.app.Application
import org.robolectric.annotation.ConscryptMode
import android.media.AudioManager
import android.os.Build
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager
import java.time.Duration
import java.util.concurrent.Executor

@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class, shadows = [PaymentModeAudioShadow::class])
class VoipCallMonitorTest {
    private val audio get() = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
    private val main get() = shadowOf(Looper.getMainLooper())

    @Test fun callbackOrLegacyPollWaitsForTheExactDebounceAndUnregistersOnFinish() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        var ended = 0
        val monitor = VoipCallMonitor(audio, { 512 }, { ended++ })
        try {
            monitor.start()
            audio.mode = AudioManager.MODE_NORMAL
            main.idle()
            if (Build.VERSION.SDK_INT < 31) main.idleFor(Duration.ofSeconds(1))
            main.idleFor(Duration.ofMillis(2_999))
            assertEquals(0, ended)
            main.idleFor(Duration.ofMillis(1))
            assertEquals(1, ended)
            main.idleFor(Duration.ofSeconds(60))
            assertEquals(1, ended)
            if (Build.VERSION.SDK_INT >= 31) assertTrue((shadowOf(audio) as PaymentModeAudioShadow).listeners.isEmpty())
        } finally { monitor.close() }
    }

    @Test fun briefModeDipAndClosingTheServiceCancelAllTimers() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        var ended = 0
        val monitor = VoipCallMonitor(audio, { 0 }, { ended++ })
        monitor.start()
        audio.mode = AudioManager.MODE_NORMAL
        main.idleFor(Duration.ofSeconds(1))
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        main.idleFor(Duration.ofSeconds(31))
        assertEquals(0, ended)
        audio.mode = AudioManager.MODE_NORMAL
        main.idleFor(Duration.ofSeconds(1))
        monitor.close()
        main.idleFor(Duration.ofSeconds(60))
        assertEquals(0, ended)
    }

    @Config(sdk = [34])
    @Test fun missingCallbackHasIndependentThirtySecondNormalSilenceCap() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        var ended = 0
        val monitor = VoipCallMonitor(audio, { 0 }, { ended++ })
        try {
            monitor.start()
            (shadowOf(audio) as PaymentModeAudioShadow).deliverCallbacks = false
            audio.mode = AudioManager.MODE_NORMAL
            main.idleFor(Duration.ofSeconds(1))
            main.idleFor(Duration.ofMillis(29_999))
            assertEquals(0, ended)
            main.idleFor(Duration.ofMillis(1))
            assertEquals(1, ended)
        } finally { monitor.close() }
    }
}

/** Robolectric lacks mode-listener delivery. Replace only that Android callback boundary. */
@Implements(AudioManager::class)
class PaymentModeAudioShadow : ShadowAudioManager() {
    val listeners = mutableMapOf<AudioManager.OnModeChangedListener, Executor>()
    var deliverCallbacks = true
    @Implementation(minSdk = 31)
    fun addOnModeChangedListener(executor: Executor, listener: AudioManager.OnModeChangedListener) { listeners[listener] = executor }
    @Implementation(minSdk = 31)
    fun removeOnModeChangedListener(listener: AudioManager.OnModeChangedListener) { listeners.remove(listener) }
    @Implementation
    override fun setMode(mode: Int) {
        super.setMode(mode)
        if (Build.VERSION.SDK_INT >= 31 && deliverCallbacks) listeners.toMap().forEach { (listener, executor) -> executor.execute { listener.onModeChanged(mode) } }
    }
}
