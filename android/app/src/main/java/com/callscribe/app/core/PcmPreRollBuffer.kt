package com.callscribe.app.core

import java.util.ArrayDeque
import kotlin.math.ceil

/** Bounded RAM-only PCM history. Timestamps use the same monotonic clock as connection detection. */
class PcmPreRollBuffer(private val sampleRate: Int, private val channels: Int = 1, durationMs: Int = 2_000) {
    private data class Chunk(val samples: ShortArray, var offset: Int, var startUs: Long)
    private val chunks = ArrayDeque<Chunk>()
    private val capacity = sampleRate * channels * durationMs / 1_000
    var size = 0
        private set

    init { require(sampleRate > 0 && channels > 0 && capacity > 0) }

    @Synchronized fun append(pcm: ShortArray, count: Int, endAtMs: Long) {
        require(count in 0..pcm.size && count % channels == 0)
        if (count == 0) return
        chunks.addLast(Chunk(pcm.copyOf(count), 0, endAtMs * 1_000 - count.toLong() * 1_000_000 / (sampleRate * channels)))
        size += count
        discard((size - capacity).coerceAtLeast(0))
    }

    @Synchronized fun trimTo(connectedAtMs: Long) {
        while (chunks.isNotEmpty()) {
            val first = chunks.first()
            val frames = ceil(((connectedAtMs * 1_000 - first.startUs).coerceAtLeast(0)) * sampleRate / 1_000_000.0).toLong()
            val drop = (frames * channels).coerceAtMost((first.samples.size - first.offset).toLong()).toInt()
            if (drop == 0) break
            discard(drop)
        }
    }

    @Synchronized fun read(output: ShortArray): Int {
        var written = 0
        while (written < output.size && chunks.isNotEmpty()) {
            val first = chunks.first()
            val take = minOf(output.size - written, first.samples.size - first.offset)
            first.samples.copyInto(output, written, first.offset, first.offset + take)
            discard(take)
            written += take
        }
        return written
    }

    @Synchronized fun clear() = discard(size)

    private fun discard(count: Int) {
        var remaining = count
        while (remaining > 0) {
            val first = chunks.first()
            val drop = minOf(remaining, first.samples.size - first.offset)
            first.samples.fill(0, first.offset, first.offset + drop)
            first.offset += drop
            first.startUs += drop.toLong() * 1_000_000 / (sampleRate * channels)
            size -= drop
            remaining -= drop
            if (first.offset == first.samples.size) chunks.removeFirst()
        }
    }
}
