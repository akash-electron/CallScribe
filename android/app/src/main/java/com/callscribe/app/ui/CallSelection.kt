package com.callscribe.app.ui

import com.callscribe.app.data.Recording

internal data class CallSelection(val ids: Set<String> = emptySet()) {
    fun toggle(id: String, active: String?) = when (id) {
        active -> this
        in ids -> CallSelection(ids - id)
        else -> CallSelection(ids + id)
    }

    fun targets(visible: List<Recording>, active: String?) = visible.filter { it.id != active && it.id in ids }

    companion object {
        fun all(visible: List<Recording>, active: String?) = CallSelection(visible.map { it.id }.filterNot { it == active }.toSet())
    }
}
