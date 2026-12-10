package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AudioSourcesTest {
    @Test fun defaultOrderIncludesAllOrdinarySources() {
        assertEquals(listOf(6, 7, 1, 5), AudioSources.fallbackOrder())
    }

    @Test fun unprocessedIsOnlyOfferedWhenSupported() {
        assertEquals(listOf(6, 7, 1, 5), AudioSources.fallbackOrder(supportsUnprocessed = false))
        assertEquals(listOf(6, 7, 1, 5, 9), AudioSources.fallbackOrder(supportsUnprocessed = true))
    }

    @Test fun noPrivilegedCallSourcesAreOffered() {
        val sources = AudioSources.fallbackOrder(supportsUnprocessed = true)
        assertFalse(sources.any { it in listOf(2, 3, 4, 8) })
        assertEquals(sources.size, sources.distinct().size)
    }
}
