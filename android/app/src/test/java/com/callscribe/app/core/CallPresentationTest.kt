package com.callscribe.app.core

import org.junit.Assert.*
import org.junit.Test

class CallPresentationTest {
    @Test fun durationHandlesHoursAndNegativeInput() {
        assertEquals("00:00", formatCallDuration(-10))
        assertEquals("02:14", formatCallDuration(134_000))
        assertEquals("1:02:14", formatCallDuration(3_734_000))
    }

    @Test fun activeTimerUsesMonotonicTimeAndDoesNotRunBackwards() {
        val call = ActiveCall("id", "WHATSAPP", "Contact", 100_000)
        assertEquals(134_000L, call.elapsedAt(234_000))
        assertEquals(0L, call.elapsedAt(50_000))
    }

    @Test fun legacyDesktopNoteSeparatesSummaryActionsAndTranscript() {
        val notes = CallNotesPresentation.parse("""
            ## Short summary
            Agreed on Friday.
            ## Action items with owner and deadline
            - Send the proposal
            - [x] Confirm budget
            ## Full transcript
            [00:04] You: I will send it.
            [00:09] Them: Friday works.
        """.trimIndent(), null)
        assertEquals(2, notes.sections.size)
        assertEquals(listOf(NoteAction("Send the proposal", false), NoteAction("Confirm budget", true)), notes.sections[1].actions)
        assertEquals(listOf(TranscriptSpeaker.YOU, TranscriptSpeaker.THEM), notes.turns.map { it.speaker })
        assertEquals("00:09", notes.turns.last().timestamp)
        assertFalse(notes.sections.any { it.text.contains("Friday works") })
    }

    @Test fun explicitTranscriptTakesPrecedenceAndNeverInventsSpeakerOrTime() {
        val notes = CallNotesPresentation.parse("## Transcript\nYou: Old content", "A plain transcript with no diarization.")
        assertEquals(1, notes.turns.size)
        assertEquals(TranscriptSpeaker.UNSPECIFIED, notes.turns.single().speaker)
        assertNull(notes.turns.single().timestamp)
        assertEquals("A plain transcript with no diarization.", notes.turns.single().text)
    }

    @Test fun hindiTurnsAndContinuedParagraphsKeepTheirIdentity() {
        val notes = CallNotesPresentation.parse(null, "[01:10] आप: पहला वाक्य\nअगली पंक्ति\n[01:15] वे: ठीक है")
        assertEquals(2, notes.turns.size)
        assertEquals(TranscriptSpeaker.YOU, notes.turns.first().speaker)
        assertTrue(notes.turns.first().text.contains("\nअगली पंक्ति"))
        assertEquals(TranscriptSpeaker.THEM, notes.turns.last().speaker)
    }

    @Test fun emptyNotesProduceAnEmptyState() {
        assertEquals(PresentedNotes(emptyList(), emptyList()), CallNotesPresentation.parse(null, " "))
    }
}
