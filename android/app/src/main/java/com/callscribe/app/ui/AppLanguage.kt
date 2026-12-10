package com.callscribe.app.ui

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import com.callscribe.app.data.AppSettings
import java.util.Locale

val LocalLanguageChange = staticCompositionLocalOf<(String) -> Unit> { {} }

@Composable
fun AppLanguage(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemConfig = LocalConfiguration.current
    val settings = remember(context) { AppSettings(context) }
    var chosen by remember { mutableStateOf(settings.uiLanguage) }
    val language = chosen.ifBlank { if (systemConfig.locales[0].language == "hi") "hi" else "en" }
    val configuration = remember(systemConfig, language) {
        Configuration(systemConfig).apply { setLocale(Locale.forLanguageTag(language)) }
    }
    val localized = remember(context, configuration) { context.createConfigurationContext(configuration) }
    CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides configuration,
        LocalResources provides localized.resources,
        LocalLanguageChange provides { value -> settings.uiLanguage = value; chosen = value }) { content() }
}
