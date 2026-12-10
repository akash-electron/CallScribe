package com.callscribe.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ApiUrlBuilderTest {
    @Test fun addsSchemeAndAvoidsDoubleSlashes() {
        assertEquals("https://192.168.1.5:8765/upload", ApiUrlBuilder.upload("192.168.1.5:8765/"))
        assertEquals("https://scribe.local/health", ApiUrlBuilder.health("https://scribe.local/"))
    }

    @Test fun encodesNoteId() {
        assertEquals("https://host/notes/a+b", ApiUrlBuilder.note("host", "a b"))
    }
}
