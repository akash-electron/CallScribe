package com.callscribe.app.ui

import android.content.res.Configuration
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.callscribe.app.data.AppSettings
import java.util.Locale

val LocalLanguageChange = staticCompositionLocalOf<(String) -> Unit> { {} }
val LocalAppLanguage = staticCompositionLocalOf { "en" }

@Composable
fun AppLanguage(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val systemConfig = LocalConfiguration.current
    val settings = remember(context) { AppSettings(context) }
    var refresh by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val observer = settings.observeLanguage { refresh++ }
        onDispose { observer.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }
    // Read the framework again on configuration changes and resume, including a system Settings edit.
    val chosen = remember(settings, systemConfig, refresh) { settings.uiLanguage }
    val language = chosen.ifBlank { if (systemConfig.locales[0].language == "hi") "hi" else "en" }
    val change: (String) -> Unit = { value -> settings.uiLanguage = value; refresh++ }
    if (Build.VERSION.SDK_INT >= 33) {
        // LocaleManager updates the real Activity resources and recreates it. Keep its Context/owners.
        CompositionLocalProvider(LocalAppLanguage provides language, LocalLanguageChange provides change) { content() }
        return
    }
    val configuration = remember(systemConfig, language) {
        Configuration(systemConfig).apply { setLocale(Locale.forLanguageTag(language)) }
    }
    val localized = remember(context, configuration) { context.createConfigurationContext(configuration) }
    CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides configuration,
        LocalResources provides localized.resources,
        LocalAppLanguage provides language, LocalLanguageChange provides change) { content() }
}
