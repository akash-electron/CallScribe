package com.callscribe.app.enhance

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/** Android's existing platform decoder only unwraps AAC; every enhancement stage is Kotlin. */
internal object AndroidAudioDecoder {
    fun toWav(input: File, output: File, checkCancelled: () -> Unit) {
        var writer: WavWriter? = null
        try {
            decode(input, checkCancelled) { samples, count, rate, channels, _ ->
                val target = writer ?: WavWriter(output, rate, channels).also { writer = it }
                target.write(samples, count)
            }
        } finally { writer?.close() }
    }

    fun decode(input: File, checkCancelled: () -> Unit, consume: (FloatArray, Int, Int, Int, Long) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var started = false
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: error("No audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputEnded = false
            var done = false
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var lastProgress = System.nanoTime()
            var buffer = FloatArray(8_192)
            while (!done) {
                checkCancelled()
                check(System.nanoTime() - lastProgress < 30_000_000_000L) { "Audio decoder stalled" }
                if (!inputEnded) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val data = checkNotNull(decoder.getInputBuffer(index))
                        data.clear()
                        val count = extractor.readSampleData(data, 0)
                        if (count < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            decoder.queueInputBuffer(index, 0, count, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        lastProgress = System.nanoTime()
                    }
                }
                when (val index = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        check(!started) { "Audio format changed during decoding" }
                        val decoded = decoder.outputFormat
                        rate = decoded.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = decoded.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (decoded.containsKey(MediaFormat.KEY_PCM_ENCODING)) decoded.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            else AudioFormat.ENCODING_PCM_16BIT
                        require(encoding in setOf(AudioFormat.ENCODING_PCM_16BIT, AudioFormat.ENCODING_PCM_FLOAT))
                    }
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                val data = checkNotNull(decoder.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                                data.position(info.offset); data.limit(info.offset + info.size)
                                val width = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
                                require(info.size % (channels * width) == 0)
                                val count = info.size / width
                                if (buffer.size < count) buffer = FloatArray(count)
                                for (i in 0 until count) buffer[i] = if (width == 4) data.float else data.short / 32768f
                                started = true
                                consume(buffer, count, rate, channels, durationUs)
                            }
                            done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            lastProgress = System.nanoTime()
                        } finally { decoder.releaseOutputBuffer(index, false) }
                    }
                }
            }
            check(started) { "Empty decoded audio" }
        } finally {
            try { codec?.stop() } catch (_: RuntimeException) { /* configure/start may have failed */ }
            try { codec?.release() } finally { extractor.release() }
        }
    }
}
