package com.callscribe.app.core

import java.util.Locale

fun formatCallDuration(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1_000
    return if (seconds >= 3_600) String.format(Locale.getDefault(), "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    else String.format(Locale.getDefault(), "%02d:%02d", seconds / 60, seconds % 60)
}

enum class TranscriptSpeaker { YOU, THEM, UNSPECIFIED }
data class TranscriptTurn(val speaker: TranscriptSpeaker, val timestamp: String?, val text: String)
data class NoteAction(val text: String, val checked: Boolean)
data class NoteSection(val title: String?, val text: String, val actions: List<NoteAction> = emptyList())
data class PresentedNotes(val sections: List<NoteSection>, val turns: List<TranscriptTurn>)

/** Accept both the desktop JSON fields and its legacy complete Markdown note.
 * Speaker identities/times are displayed only when the desktop actually supplied them.
 */
object CallNotesPresentation {
    private val heading = Regex("^#{1,6}\\s+(.+?)\\s*#*\\s*$")
    private val transcriptHeading = Regex("(?im)^#{1,6}\\s+(?:Full transcript|Transcript|पूरा ट्रांसक्रिप्ट|ट्रांसक्रिप्ट)\\s*$")
    private val turn = Regex("^\\s*(?:\\[(\\d{1,3}:\\d{2}(?::\\d{2})?)\\]\\s*)?(?:(You|Them|Speaker|आप|वे)\\s*:\\s*)?(.*)$", RegexOption.IGNORE_CASE)
    private val task = Regex("^\\s*(?:[-*+]\\s+|\\d+[.)]\\s+)?\\[([ xX])]\\s+(.+)$")
    private val bullet = Regex("^\\s*(?:[-*+]\\s+|\\d+[.)]\\s+)(.+)$")

    fun parse(summary: String?, transcript: String?): PresentedNotes {
        val raw = summary.orEmpty()
        val marker = transcriptHeading.find(raw)
        val body = if (marker == null) raw else raw.substring(0, marker.range.first)
        val fullTranscript = transcript?.takeIf { it.isNotBlank() }
            ?: marker?.let { raw.substring(it.range.last + 1).trim() }.orEmpty()
        val sections = mutableListOf<NoteSection>()
        var title: String? = null
        val lines = mutableListOf<String>()
        fun finish() {
            val text = lines.joinToString("\n").trim()
            if (text.isNotEmpty()) {
                val isActionSection = title?.let {
                    it.contains("action item", true) || it.contains("कार्य") || it.contains("करने वाले काम")
                } == true
                val actions = mutableListOf<NoteAction>()
                val paragraphs = mutableListOf<String>()
                lines.forEach { line ->
                    val checkbox = task.matchEntire(line)
                    val item = if (isActionSection) bullet.matchEntire(line) else null
                    when {
                        checkbox != null -> actions += NoteAction(checkbox.groupValues[2], checkbox.groupValues[1].equals("x", true))
                        item != null -> actions += NoteAction(item.groupValues[1], false)
                        else -> paragraphs += line
                    }
                }
                sections += NoteSection(title, paragraphs.joinToString("\n").trim(), actions)
            }
            lines.clear()
        }
        body.lines().forEach { line ->
            val match = heading.matchEntire(line)
            if (match != null) { finish(); title = match.groupValues[1] } else lines += line
        }
        finish()
        return PresentedNotes(sections, transcriptTurns(fullTranscript))
    }

    fun transcriptTurns(value: String): List<TranscriptTurn> {
        val turns = mutableListOf<TranscriptTurn>()
        value.lines().filter { it.isNotBlank() }.forEach { line ->
            val match = turn.matchEntire(line)!!
            val timestamp = match.groupValues[1].takeIf { it.isNotEmpty() }
            val speaker = when (match.groupValues[2].lowercase(Locale.ROOT)) {
                "you", "आप" -> TranscriptSpeaker.YOU
                "them", "वे" -> TranscriptSpeaker.THEM
                else -> TranscriptSpeaker.UNSPECIFIED
            }
            val content = match.groupValues[3]
            if (timestamp == null && match.groupValues[2].isEmpty() && turns.isNotEmpty()) {
                val previous = turns.removeAt(turns.lastIndex)
                turns += previous.copy(text = previous.text + "\n" + line.trim())
            } else turns += TranscriptTurn(speaker, timestamp, content)
        }
        return turns
    }
}
