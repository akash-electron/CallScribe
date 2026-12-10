package com.callscribe.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.drawable.toBitmap
import com.callscribe.app.core.CallApp
import com.callscribe.app.R
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppRadii
import com.callscribe.app.ui.theme.LocalBrandColors
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

@Composable
fun CallAppBadge(app: String?) {
    val context = LocalContext.current
    // Package visibility varies by device: use its actual installed icon when available,
    // otherwise a labelled Material Symbol. No broad package-query permission is needed.
    val icon = remember(context, app) {
        CallApp.entries.find { it.name == app }?.packages?.firstNotNullOfOrNull { pkg ->
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        }
    }
    val foreground = if (app in setOf(CallApp.WHATSAPP.name, CallApp.WHATSAPP_BUSINESS.name)) LocalBrandColors.current.success
        else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(color = foreground.copy(alpha = 0.12f), shape = RoundedCornerShape(AppRadii.tile)) {
        Box(Modifier.size(AppSpacing.iconTile).padding(AppSpacing.small), contentAlignment = Alignment.Center) {
            if (icon != null) Image(icon, null) else Icon(callAppIcon(app), null, tint = foreground)
        }
    }
}

@Composable
fun localCallDate(time: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(time, locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(time)) }
}

@Composable
fun relativeCallDate(time: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
    val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    return when {
        time >= today.timeInMillis -> stringResource(R.string.today_at, DateFormat.getTimeInstance(DateFormat.SHORT, locale).format(Date(time)))
        time >= yesterday.timeInMillis -> stringResource(R.string.yesterday)
        else -> DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(time))
    }
}
