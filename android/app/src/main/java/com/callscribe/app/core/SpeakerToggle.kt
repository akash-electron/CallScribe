package com.callscribe.app.core

import java.util.Locale

enum class SpeakerToggleState { NOT_SPEAKER, NEEDS_ENABLE, ALREADY_ON }

object SpeakerToggle {
    private val separators = Regex("[\\s\\p{Z},:;.!]+")
    private val englishLabels = listOf("speaker", "speakerphone", "speaker phone")
    private val needsEnableLabels = englishLabels.flatMap { label ->
        listOf(label, "$label off", "$label is off", "turn on $label", "turn $label on", "enable $label")
    }.toSet() + setOf(
        "स्पीकर", "स्पीकर बंद", "स्पीकर बंद है", "स्पीकर ऑफ", "स्पीकर ऑफ है",
        "स्पीकर चालू करें", "स्पीकर ऑन करें"
    )
    private val alreadyOnLabels = englishLabels.flatMap { label ->
        listOf("$label on", "$label is on", "turn off $label", "turn $label off", "disable $label")
    }.toSet() + setOf(
        "स्पीकर चालू", "स्पीकर चालू है", "स्पीकर ऑन", "स्पीकर ऑन है",
        "स्पीकर बंद करें", "स्पीकर ऑफ करें"
    )
    private val onStates = setOf("on", "चालू", "चालू है", "ऑन", "ऑन है")

    /** An enable command ("Turn on speaker") differs from an on state ("Speaker on"). */
    fun state(
        contentDescription: String?,
        text: String? = null,
        isChecked: Boolean = false,
        isSelected: Boolean = false
    ): SpeakerToggleState {
        val labels = listOfNotNull(contentDescription, text).map { label ->
            label.lowercase(Locale.ROOT).replace(separators, " ").trim()
                .removeSuffix(" button").removeSuffix(" बटन").trim()
        }
        val alreadyOn = labels.any { it in alreadyOnLabels }
        if (!alreadyOn && labels.none { it in needsEnableLabels }) return SpeakerToggleState.NOT_SPEAKER
        return if (alreadyOn || isChecked || isSelected || labels.any { it in onStates }) {
            SpeakerToggleState.ALREADY_ON
        } else {
            SpeakerToggleState.NEEDS_ENABLE
        }
    }
}
