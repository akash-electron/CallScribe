package com.callscribe.app.recording

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import com.callscribe.app.core.PcmGain
import com.callscribe.app.core.PcmStatistics

/** A PCM input owns its AudioRecords and any registered playback policy. */
interface PcmInput : AutoCloseable {
    val channels: Int
    /** Optional independent meter for a combined VOICE_CALL input. Never use the local mic here. */
    val remotePeak: Int? get() = null
    val remoteMeterAvailable: Boolean get() = true
    fun read(buffer: ShortArray): Int
    fun stop()
}

/** Shared AAC encoder for ordinary app capture and the shell process. No storage paths cross IPC. */
class PcmAacRecorder(
    private val sampleRate: Int,
    private val createInput: () -> PcmInput,
    private val createMuxer: () -> MediaMuxer,
    private val gain: Int = 1
) {
    private val statistics = PcmStatistics()
    val rms: Double get() = statistics.rms
    val sampleCount: Long get() = statistics.count
    private val running = AtomicBoolean(false)
    private val ready = CountDownLatch(1)
    private var worker: Thread? = null
    @Volatile private var input: PcmInput? = null
    @Volatile var started = false
        private set
    @Volatile var hasAudio = false
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var peak = 0
        private set
    /** Current PCM block, independent of the lifetime peak used by source calibration. */
    @Volatile var level = 0
        private set
    @Volatile var themPeak = 0
        private set
    @Volatile var remoteMeterAvailable = false
        private set
    val isRunning: Boolean get() = running.get()
    val isTerminated: Boolean get() = worker?.isAlive != true

    /** Called on an IO thread; success means AudioRecord and the AAC encoder really started. */
    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        worker = Thread(::record, "callscribe-pcm-aac").apply { start() }
        if (!ready.await(4, TimeUnit.SECONDS)) {
            error = "Audio source startup timed out"
            stop()
            return false
        }
        return started && error == null
    }

    fun stop() {
        running.set(false)
        runCatching { input?.stop() }
        worker?.join(2_500)
        if (worker?.isAlive == true) error = "Audio source did not stop in time"
    }

    private fun record() {
        var pcmInput: PcmInput? = null
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var wroteAudio = false
        var track = -1
        try {
            pcmInput = createInput()
            input = pcmInput
            remoteMeterAvailable = pcmInput.remoteMeterAvailable
            check(running.get()) { "Recording cancelled" }
            val channels = pcmInput.channels
            codec = MediaCodec.createEncoderByType(MIME)
            codec.configure(MediaFormat.createAudioFormat(MIME, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 2) 128_000 else 96_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            muxer = createMuxer()
            codec.start()
            started = true
            ready.countDown()
            val pcm = ShortArray(1_024 * channels)
            var samplesQueued = 0L

            fun drain(): Boolean {
                val info = MediaCodec.BufferInfo()
                while (true) {
                    when (val index = codec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            check(!muxerStarted) { "Encoder changed format twice" }
                            track = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        else -> if (index >= 0) {
                            try {
                                val data = codec.getOutputBuffer(index)
                                if (data != null && info.size > 0 && muxerStarted && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                    data.position(info.offset)
                                    data.limit(info.offset + info.size)
                                    muxer.writeSampleData(track, data, info)
                                    wroteAudio = true
                                }
                            } finally { codec.releaseOutputBuffer(index, false) }
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                        }
                    }
                }
            }

            while (running.get()) {
                val count = pcmInput.read(pcm)
                check(count >= 0 || !running.get()) { "Audio source stopped supplying audio ($count)" }
                if (!running.get()) break
                if (count == 0) {
                    Thread.sleep(5)
                    drain()
                    continue
                }
                val independentRemotePeak = pcmInput.remotePeak
                var blockPeak = 0
                for (index in 0 until count) {
                    pcm[index] = PcmGain.sample(pcm[index], gain)
                    statistics.add(pcm[index])
                    val level = abs(pcm[index].toInt())
                    blockPeak = maxOf(blockPeak, level)
                    peak = maxOf(peak, level)
                    if (independentRemotePeak == null && (channels == 1 || index % channels == 1)) themPeak = maxOf(themPeak, level)
                }
                level = blockPeak
                independentRemotePeak?.let { themPeak = maxOf(themPeak, it) }
                var offset = 0
                while (offset < count && running.get()) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val data = checkNotNull(codec.getInputBuffer(index)).order(ByteOrder.nativeOrder())
                        data.clear()
                        val take = minOf(count - offset, data.remaining() / (2 * channels) * channels)
                        check(take > 0) { "Encoder input buffer too small" }
                        data.asShortBuffer().put(pcm, offset, take)
                        codec.queueInputBuffer(index, 0, take * 2, samplesQueued * 1_000_000L / (sampleRate * channels), 0)
                        samplesQueued += take
                        offset += take
                    }
                    drain()
                }
            }
            val deadline = System.nanoTime() + 1_000_000_000L
            var eosQueued = false
            while (System.nanoTime() < deadline) {
                if (!eosQueued) {
                    val index = codec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        codec.queueInputBuffer(index, 0, 0, samplesQueued * 1_000_000L / (sampleRate * channels), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosQueued = true
                    }
                }
                if (drain()) break
            }
            hasAudio = wroteAudio
        } catch (failure: Exception) {
            error = "This audio source is unavailable. Check microphone permission and try another audio source."
            hasAudio = false
        } finally {
            level = 0
            ready.countDown()
            input = null
            runCatching { pcmInput?.close() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }.onFailure {
                hasAudio = false
                error = "Could not finish the audio file. Check free storage and try again."
            }
            runCatching { muxer?.release() }
            running.set(false)
        }
    }

    companion object { private const val MIME = "audio/mp4a-latm" }
}
