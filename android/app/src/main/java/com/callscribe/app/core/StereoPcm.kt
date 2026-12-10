package com.callscribe.app.core

import kotlin.math.abs

/** Signed 16-bit PCM: left is the user's stream, right is the remote stream. */
object StereoPcm {
    fun interleave(you: ShortArray, youCount: Int, them: ShortArray, themCount: Int, output: ShortArray): Int {
        val frames = maxOf(youCount, themCount).coerceAtMost(output.size / 2)
        for (index in 0 until frames) {
            output[index * 2] = if (index < youCount) you[index] else 0
            output[index * 2 + 1] = if (index < themCount) them[index] else 0
        }
        return frames * 2
    }

    fun peak(samples: ShortArray, count: Int): Int {
        var peak = 0
        for (index in 0 until count) peak = maxOf(peak, abs(samples[index].toInt()))
        return peak
    }
}
