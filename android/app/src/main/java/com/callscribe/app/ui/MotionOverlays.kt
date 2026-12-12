package com.callscribe.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import com.callscribe.app.ui.theme.AppMotion
import com.callscribe.app.ui.theme.LocalMotionEnabled
import com.callscribe.app.ui.theme.modalEnter

@Composable
internal fun MotionAlertDialog(onDismissRequest: () -> Unit, confirmButton: @Composable () -> Unit,
                               modifier: Modifier = Modifier, dismissButton: (@Composable () -> Unit)? = null,
                               title: (@Composable () -> Unit)? = null, text: (@Composable () -> Unit)? = null) {
    AlertDialog(onDismissRequest, confirmButton, modifier.modalEnter(), dismissButton = dismissButton, title = title, text = text)
}

@Composable
internal fun MotionDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest) {
        androidx.compose.material3.Surface(Modifier.modalEnter(), shape = MaterialTheme.shapes.extraLarge) { content() }
    }
}

/** Opens inline search without moving or clipping its eventual touch target. */
@Composable
internal fun ExpandSearch(content: @Composable () -> Unit) {
    val motion = LocalMotionEnabled.current
    var open by remember { mutableStateOf(!motion) }
    LaunchedEffect(Unit) { open = true }
    AnimatedVisibility(open || !motion, enter = expandVertically(tween(AppMotion.standard, easing = AppMotion.emphasized)) +
        fadeIn(tween(AppMotion.standard, easing = AppMotion.emphasized))) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}
