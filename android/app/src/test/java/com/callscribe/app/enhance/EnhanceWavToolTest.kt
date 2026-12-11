package com.callscribe.app.enhance

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Opt-in offline harness, running exactly the production Kotlin DSP without Android or codecs. */
class EnhanceWavToolTest {
    @Test fun enhanceWav() {
        val path = System.getenv("CALLSCRIBE_ENHANCE_INPUT")
        assumeTrue("Set CALLSCRIBE_ENHANCE_INPUT to a PCM WAV", !path.isNullOrBlank())
        val input = File(checkNotNull(path)).canonicalFile
        val output = System.getenv("CALLSCRIBE_ENHANCE_OUTPUT")?.let(::File)?.canonicalFile
            ?: File(input.parentFile, "${input.nameWithoutExtension}-enhanced.wav")
        SmartEnhance.processWav(input, output)
        println("Enhanced WAV: ${output.absolutePath}")
    }
}
