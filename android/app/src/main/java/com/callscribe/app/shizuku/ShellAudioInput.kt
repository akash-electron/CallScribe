package com.callscribe.app.shizuku

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import com.callscribe.app.core.ShizukuSources
import com.callscribe.app.core.StereoPcm
import com.callscribe.app.recording.PcmInput
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit

/** All hidden APIs stay in the unrestricted shell UserService process. */
internal object ShellAudioInput {
    fun open(context: ShellAudioContext, source: Int, rate: Int): PcmInput {
        check(ShizukuSources.supported(source, Build.VERSION.SDK_INT)) { "This source needs Android 13 or later" }
        var left: AudioRecord? = null
        var right: AudioRecord? = null
        var policy: PlaybackPolicy? = null
        var downlinkMeter: AudioRecord? = null
        val android11 = Build.VERSION.SDK_INT == 30
        try {
            if (android11) {
                // Android 11 requires the shell uid to have a foreground activity, as in scrcpy.
                shellActivity("start", "-n", "com.android.shell/.HeapDumpActivity")
                Thread.sleep(150)
            }
            when (source) {
                ShizukuSources.VOICE_CALL -> right = direct(context, MediaRecorder.AudioSource.VOICE_CALL, rate)
                ShizukuSources.UPLINK_DOWNLINK -> {
                    right = direct(context, MediaRecorder.AudioSource.VOICE_DOWNLINK, rate)
                    left = direct(context, MediaRecorder.AudioSource.VOICE_UPLINK, rate)
                }
                ShizukuSources.REMOTE_SUBMIX -> {
                    right = direct(context, MediaRecorder.AudioSource.REMOTE_SUBMIX, rate)
                    left = direct(context, MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate)
                }
                ShizukuSources.PLAYBACK -> {
                    policy = PlaybackPolicy(context, rate)
                    right = policy.recorder
                    left = direct(context, MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate)
                }
                else -> error("Unknown shell source")
            }
            right.startRecording()
            check(right.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Remote audio source could not start" }
            left?.let {
                it.startRecording()
                check(it.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone/uplink could not start" }
            }
            if (source == ShizukuSources.VOICE_CALL) {
                downlinkMeter = runCatching {
                    direct(context, MediaRecorder.AudioSource.VOICE_DOWNLINK, rate).also { probe ->
                        try {
                            probe.startRecording()
                            check(probe.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                        } catch (failure: Exception) { probe.release(); throw failure }
                    }
                }.getOrNull()
            }
            return StereoInput(left, right, policy, downlinkMeter)
        } catch (failure: Exception) {
            runCatching { left?.stop() }
            runCatching { right?.stop() }
            runCatching { left?.release() }
            runCatching { right?.release() }
            runCatching { downlinkMeter?.release() }
            policy?.close()
            throw failure
        } finally {
            if (android11) runCatching { shellActivity("force-stop", "com.android.shell") }
        }
    }

    private fun shellActivity(vararg arguments: String) {
        val command = ProcessBuilder(listOf("/system/bin/am") + arguments).redirectErrorStream(true).start()
        try {
            check(command.waitFor(2, TimeUnit.SECONDS) && command.exitValue() == 0) { "Android 11 needs the phone unlocked to start shell audio capture" }
        } finally { command.destroy() }
    }

    private fun direct(context: Context, source: Int, rate: Int): AudioRecord {
        val format = format(rate)
        val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "Audio format unsupported" }
        val builder = AudioRecord.Builder().setAudioSource(source).setAudioFormat(format).setBufferSizeInBytes(maxOf(8_192, minimum * 8))
        if (Build.VERSION.SDK_INT >= 31) {
            AudioRecord.Builder::class.java.getMethod("setContext", Context::class.java).invoke(builder, context)
        }
        // Do not silence WhatsApp's own microphone when concurrently reading VOICE_COMMUNICATION.
        if (Build.VERSION.SDK_INT >= 30 && source == MediaRecorder.AudioSource.VOICE_COMMUNICATION) builder.setPrivacySensitive(false)
        val recorder = try { builder.build() }
        catch (denied: SecurityException) { throw IllegalStateException("Android denied this shell audio source; check Shizuku access or try another source", denied) }
        return recorder.also {
            if (it.state != AudioRecord.STATE_INITIALIZED) {
                it.release()
                error("Shell source $source is unavailable on this phone")
            }
        }
    }

    private fun format(rate: Int): AudioFormat = AudioFormat.Builder().setSampleRate(rate)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()

    private class StereoInput(
        private val mic: AudioRecord?, private val remote: AudioRecord, private val policy: PlaybackPolicy?,
        private val downlinkMeter: AudioRecord?
    ) : PcmInput {
        override val channels = 2
        private val you = ShortArray(1_024)
        private val them = ShortArray(1_024)
        private val meter = ShortArray(1_024)
        private var downlinkPeak = 0
        override val remotePeak: Int? get() = if (mic == null) downlinkPeak else null
        override val remoteMeterAvailable: Boolean get() = mic != null || downlinkMeter != null

        override fun read(buffer: ShortArray): Int {
            val frames = buffer.size / 2
            val read = remote.read(them, 0, frames, AudioRecord.READ_NON_BLOCKING)
            if (read < 0) return read
            val meterRead = downlinkMeter?.read(meter, 0, frames, AudioRecord.READ_NON_BLOCKING) ?: 0
            if (meterRead > 0) downlinkPeak = maxOf(downlinkPeak, StereoPcm.peak(meter, meterRead))
            val micRead = mic?.read(you, 0, frames, AudioRecord.READ_NON_BLOCKING) ?: read
            if (micRead < 0) return micRead
            return StereoPcm.interleave(if (mic == null) them else you, micRead, them, read, buffer)
        }

        override fun stop() {
            runCatching { mic?.stop() }
            runCatching { remote.stop() }
            runCatching { downlinkMeter?.stop() }
        }

        override fun close() {
            stop()
            runCatching { mic?.release() }
            runCatching { remote.release() }
            runCatching { downlinkMeter?.release() }
            policy?.close()
        }
    }

    /** Privileged AudioPolicy equivalent of playback capture; no MediaProjection permission dialog. */
    private class PlaybackPolicy(context: Context, rate: Int) : AutoCloseable {
        private val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
        private var policy: Any? = null
        val recorder: AudioRecord

        init {
            try {
                val ruleClass = Class.forName("android.media.audiopolicy.AudioMixingRule")
                val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
                val rules = ruleBuilderClass.getConstructor().newInstance()
                ruleBuilderClass.getMethod("setTargetMixRole", Int::class.javaPrimitiveType)
                    .invoke(rules, ruleClass.getField("MIX_ROLE_PLAYERS").getInt(null))
                val add = ruleBuilderClass.getMethod("addMixRule", Int::class.javaPrimitiveType, Any::class.java)
                val matchUsage = ruleClass.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null)
                // Android public usages 0..16 include media, games, voice communication and signalling.
                (0..16).filter { it != 15 }.forEach { usage ->
                    add.invoke(rules, matchUsage, AudioAttributes.Builder().setUsage(usage).build())
                }
                ruleBuilderClass.getMethod("voiceCommunicationCaptureAllowed", Boolean::class.javaPrimitiveType).invoke(rules, true)
                val rule = ruleBuilderClass.getMethod("build").invoke(rules)
                val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
                val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
                val mixBuilder = mixBuilderClass.getConstructor(ruleClass).newInstance(rule)
                mixBuilderClass.getMethod("setFormat", AudioFormat::class.java).invoke(mixBuilder, format(rate))
                // Keep the call audible in the current earpiece/headset route; never select speaker.
                mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType)
                    .invoke(mixBuilder, mixClass.getField("ROUTE_FLAG_LOOP_BACK_RENDER").getInt(null))
                val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)
                val builderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
                val builder = builderClass.getConstructor(Context::class.java).newInstance(context)
                builderClass.getMethod("addMix", mixClass).invoke(builder, mix)
                val built = builderClass.getMethod("build").invoke(builder)
                val register: Method = AudioManager::class.java.getDeclaredMethod("registerAudioPolicyStatic", policyClass).apply { isAccessible = true }
                check(register.invoke(null, built) == 0) { "Shell playback capture was rejected" }
                policy = built
                recorder = checkNotNull(policyClass.getMethod("createAudioRecordSink", mixClass).invoke(built, mix) as? AudioRecord)
                check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Playback capture unavailable" }
            } catch (failure: Exception) {
                close()
                throw failure
            }
        }

        override fun close() {
            val registered = policy ?: return
            policy = null
            runCatching {
                AudioManager::class.java.getDeclaredMethod("unregisterAudioPolicyAsyncStatic", policyClass)
                    .apply { isAccessible = true }.invoke(null, registered)
            }
        }
    }
}
