package com.callscribe.app.summary

import com.callscribe.app.core.*
import com.callscribe.app.data.*
import com.callscribe.app.data.RecordingJson.decode
import com.callscribe.app.data.RecordingJson.encode
import com.callscribe.app.ui.CallSelection
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import kotlin.test.*

class SummaryTest {
    private val contact = ContactRule("1", "Asha", "+919876543210")
    private val caller = CallerIdentity("9876543210")
    private val other = CallerIdentity(name = "Asha")

    @Test fun listModesUseTheRecordingMatcher() {
        val rules = AutoSummaryRules(selected = listOf(contact))
        assertFalse(rules.decide(caller, CallApp.PHONE))
        assertTrue(rules.copy(mode = AutoSummaryMode.ALL).decide(CallerIdentity(), CallApp.PHONE))
        val only = rules.copy(mode = AutoSummaryMode.ONLY)
        assertTrue(only.decide(caller, CallApp.PHONE))
        assertFalse(only.decide(other, CallApp.PHONE))
        assertTrue(only.decide(other, CallApp.WHATSAPP))
        val except = only.copy(mode = AutoSummaryMode.EXCEPT)
        assertFalse(except.decide(caller, CallApp.PHONE))
        assertTrue(except.decide(CallerIdentity(), CallApp.PHONE))
    }

    @Test fun overridesWinEvenWhenOffAndNeverWinsConflicts() {
        val always = contact.copy(autoSummary = SummaryOverride.ALWAYS)
        val never = contact.copy(autoSummary = SummaryOverride.NEVER)
        assertTrue(AutoSummaryRules(overrides = listOf(always)).decide(caller, CallApp.PHONE))
        assertFalse(AutoSummaryRules(AutoSummaryMode.ALL, overrides = listOf(always, never)).decide(caller, CallApp.PHONE))
        assertTrue(AutoSummaryRules(AutoSummaryMode.ALL, overrides = listOf(contact)).decide(caller, CallApp.PHONE))
    }

    @Test fun legacyAndNewRecordingJson() {
        val old = decode("""[{"id":"a","filePath":"x","createdAt":1},
            {"id":"b","filePath":"y","createdAt":2,"status":"SUMMARIZED","summary":"notes","transcript":"text"}]""")
        assertEquals(SummaryState.NONE, old.first().summaryState)
        assertEquals(SummaryState.DONE, old.last().summaryState)
        assertEquals(RecordingStatus.SUMMARIZED, old.last().status)
        assertEquals("notes", old.last().summary)
        assertEquals("text", old.last().transcript)
        val updated = old + old.first().copy(id = "c", title = "Title", summaryEngine = SummaryEngine.CLOUD,
            summaryProgress = 47, summaryState = SummaryState.TRANSCRIBING)
        assertEquals(updated, decode(encode(updated)))
    }

    @Test fun bulkSelectionOnlyDeletesVisibleFinishedCalls() {
        val calls = listOf("a", "b", "c").map { Recording(it, it, 0) }
        assertTrue(CallSelection().toggle("a", "a").ids.isEmpty())
        val all = CallSelection.all(calls, "c")
        assertEquals(setOf("a", "b"), all.ids)
        assertEquals(setOf("b"), all.toggle("a", null).ids)
        assertEquals(listOf(calls[1]), all.targets(calls, "a"))
        assertTrue(all.targets(calls.takeLast(1), null).isEmpty())
    }

    private val config = CloudConfig(Preset.GO, model = "model", key = "dummy")
    private fun reply(text: String) = Reply(200, """{"choices":[{"message":{"content":${JSONObject.quote(text)}}}]}""")

    @Test fun sendsOnlyTextAndReusesSessionAcrossRetries() = runBlocking {
        val delays = mutableListOf<Long>()
        val sessions = mutableListOf<String>()
        val client = CloudSummarizer(config, SummaryHttp { url, headers, raw ->
            assertEquals("${Preset.GO.base}/chat/completions", url)
            assertEquals("Bearer dummy", headers["Authorization"])
            assertTrue(headers.getValue("User-Agent").startsWith("CallScribe-Android/"))
            sessions += headers.getValue("x-opencode-session")
            val body = JSONObject(raw)
            assertEquals(setOf("model", "messages"), body.keys().asSequence().toSet())
            assertEquals("model", body.getString("model"))
            assertEquals("कॉल", body.getJSONArray("messages").getJSONObject(1).getString("content"))
            when (sessions.size) {
                1 -> Reply(429, "")
                2 -> Reply(503, "")
                else -> reply("# Plan\n## Short summary\nMeeting")
            }
        }, backoff = { delays += it })
        assertEquals(SummaryResult("Plan", "## Short summary\nMeeting"), client.summarize("कॉल", SummaryMeta()))
        assertEquals(listOf(1000L, 2000L), delays)
        assertEquals(1, sessions.distinct().size)
    }

    @Test fun doesNotRetryBadKeysOrMalformedSuccessAndCapsServerRetries() = runBlocking {
        for (status in listOf(401, 200, 500)) {
            var attempts = 0
            val client = CloudSummarizer(config, SummaryHttp { _, _, _ -> attempts++; Reply(status, "{}") }, backoff = {})
            assertFails { client.test() }
            assertEquals(if (status == 500) 3 else 1, attempts)
        }
        assertFalse(config.copy(base = "http://example.org").ready)
    }

    @Test fun longCallMergesPartialSummariesInOrder() = runBlocking {
        val messages = mutableListOf<String>()
        val client = CloudSummarizer(config, SummaryHttp { _, _, raw ->
            messages += JSONObject(raw).getJSONArray("messages").getJSONObject(1).getString("content")
            reply("note ${messages.size}")
        })
        val text = "a".repeat(12000) + "b"
        assertEquals("note 3", client.summarize(text, SummaryMeta()).summary)
        assertEquals(text, messages.take(2).joinToString(""))
        assertEquals("note 1\n\nnote 2", messages.last())
    }
}
