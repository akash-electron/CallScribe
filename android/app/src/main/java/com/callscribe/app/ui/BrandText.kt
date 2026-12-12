package com.callscribe.app.ui

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/** Fit the complete spaced brand to the available width without wrapping or ellipses. */
@Composable
internal fun BrandText(text: String, modifier: Modifier = Modifier, style: TextStyle = LocalTextStyle.current,
                       color: Color = Color.Unspecified, textAlign: TextAlign? = null) {
    Text(text, modifier, style = style, color = color, textAlign = textAlign, maxLines = 1, softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 1.sp, maxFontSize = style.fontSize, stepSize = 0.25.sp))
}
