package com.callscribe.app.enhance

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Second-order Butterworth filters, transposed direct form II. One instance per channel. */
internal class Biquad private constructor(
    private val b0: Double, private val b1: Double, private val b2: Double,
    private val a1: Double, private val a2: Double
) {
    private var z1 = 0.0
    private var z2 = 0.0

    fun sample(input: Double): Double {
        val output = b0 * input + z1
        z1 = b1 * input - a1 * output + z2
        z2 = b2 * input - a2 * output
        return output
    }

    companion object {
        fun highPass(rate: Int, hz: Double = 120.0) = create(rate, hz, true)
        fun lowPass(rate: Int, hz: Double = 4_000.0) = create(rate, minOf(hz, rate * 0.49), false)

        private fun create(rate: Int, hz: Double, high: Boolean): Biquad {
            require(hz > 0 && hz < rate / 2.0)
            val w = 2 * PI * hz / rate
            val c = cos(w)
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            val b = if (high) (1 + c) / 2 else (1 - c) / 2
            return Biquad(b / a0, (if (high) -2 * b else 2 * b) / a0, b / a0,
                -2 * c / a0, (1 - alpha) / a0)
        }
    }
}
