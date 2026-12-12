package com.callscribe.app.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

// Native Material controls retain their ripple, focus, minimum hit target and accessibility.
@Composable
fun MotionButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                 shape: Shape = RoundedCornerShape(AppRadii.button), colors: ButtonColors = ButtonDefaults.buttonColors(
                     containerColor = LocalBrandColors.current.button, contentColor = LocalBrandColors.current.onButton),
                 elevation: ButtonElevation? = ButtonDefaults.buttonElevation(), border: BorderStroke? = null,
                 contentPadding: PaddingValues = ButtonDefaults.ContentPadding, interactionSource: MutableInteractionSource? = null,
                 content: @Composable RowScope.() -> Unit) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    Button(onClick, modifier.pressScale(source), enabled, shape, colors, elevation, border, contentPadding, source, content)
}

@Composable
fun MotionOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                         shape: Shape = RoundedCornerShape(AppRadii.button), colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                         border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
                         contentPadding: PaddingValues = ButtonDefaults.ContentPadding, content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    OutlinedButton(onClick, modifier.pressScale(source), enabled, shape = shape, colors = colors,
        border = border, contentPadding = contentPadding, interactionSource = source, content = content)
}

@Composable
fun MotionTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                     colors: ButtonColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
                     content: @Composable RowScope.() -> Unit) {
    val source = remember { MutableInteractionSource() }
    TextButton(onClick, modifier.pressScale(source), enabled, shape = RoundedCornerShape(AppRadii.button), colors = colors, contentPadding = contentPadding,
        interactionSource = source, content = content)
}

@Composable
fun MotionIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                     colors: IconButtonColors = IconButtonDefaults.iconButtonColors(), content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    IconButton(onClick, modifier.pressScale(source), enabled, colors = colors, interactionSource = source, content = content)
}

@Composable
fun MotionFilterChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
                     modifier: Modifier = Modifier, enabled: Boolean = true, leadingIcon: (@Composable () -> Unit)? = null) {
    val source = remember { MutableInteractionSource() }
    FilterChip(selected, onClick, label, modifier.pressScale(source), enabled, leadingIcon = leadingIcon, interactionSource = source)
}
