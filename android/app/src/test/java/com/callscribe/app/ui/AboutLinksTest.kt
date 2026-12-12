package com.callscribe.app.ui

import android.content.Intent
import org.robolectric.annotation.ConscryptMode
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@ConscryptMode(ConscryptMode.Mode.OFF)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AboutLinksTest {
    @Test fun linksDeliverExactPublicUrlsAndResolveToABrowserWithoutSocialAppLinks() {
        val urls = listOf("https://github.com/akash-electron/CallScribe-releases", "https://github.com/akash-electron", "https://instagram.com/dev_electron")
        assertEquals(urls, AboutLink.entries.map { it.url })
        AboutLink.entries.forEach { link ->
            val intent = aboutBrowserIntent(link)
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(link.url, intent.dataString)
            assertEquals(Intent.ACTION_VIEW, intent.selector?.action)
            assertEquals("https", intent.selector?.scheme)
            assertNull(intent.selector?.data?.host)
            assertTrue(intent.selector?.hasCategory(Intent.CATEGORY_BROWSABLE) == true)
        }
    }

    @Test fun newsSocialUrlsResolveToABrowserAndUnsafeSchemesAreRejected() {
        val intent = httpsBrowserIntent("https://instagram.com/dev_electron")
        assertEquals("https://instagram.com/dev_electron", intent.dataString)
        assertEquals("https:", intent.selector?.dataString)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        listOf("http://example.org", "intent://example.org", "https://user@example.org").forEach { url ->
            assertThrows(IllegalArgumentException::class.java) { httpsBrowserIntent(url) }
        }
    }
}
