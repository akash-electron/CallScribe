package com.callscribe.app.accessibility

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings

object CallAccessibilitySettings {
    fun intents(context: Context): List<Intent> {
        val component = ComponentName(context, CallAccessibilityService::class.java)
        val highlight = Bundle().apply { putString(":settings:fragment_args_key", component.flattenToString()) }
        return listOf(
            Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS").putExtra(Intent.EXTRA_COMPONENT_NAME, component),
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", component.flattenToString())
                .putExtra(":settings:show_fragment_args", highlight)
        )
    }

    fun supportedIntent(context: Context): Intent = intents(context).let { candidates ->
        candidates.firstOrNull { it.resolveActivity(context.packageManager) != null } ?: candidates.last()
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
