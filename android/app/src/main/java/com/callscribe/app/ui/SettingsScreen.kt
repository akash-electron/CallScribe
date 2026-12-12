package com.callscribe.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.ThemeMode
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.tapScale

/** One destination catalog drives both Settings and the drawer. Routes are NavHost names. */
internal enum class SettingsDestination(val title: Int) {
    APPEARANCE(R.string.appearance), LANGUAGE(R.string.ui_language),
    PHONE_CALLS(R.string.calls_phone), WHATSAPP_RECORDING(R.string.whatsapp_recording),
    RECORDING_RULES(R.string.recording_rules), NOTIFICATIONS(R.string.settings_notifications),
    UPDATES(R.string.updates_title), PRIVACY(R.string.settings_privacy),
    SUMMARY(R.string.settings_summary_sync), ABOUT(R.string.settings_about), NEWS(R.string.news_title);

    val route: String get() = name
}

internal val settingsGroups = listOf(
    R.string.settings_personalize to listOf(SettingsDestination.APPEARANCE, SettingsDestination.LANGUAGE),
    R.string.recording to listOf(SettingsDestination.PHONE_CALLS, SettingsDestination.WHATSAPP_RECORDING, SettingsDestination.RECORDING_RULES),
    R.string.settings_app to listOf(SettingsDestination.NOTIFICATIONS, SettingsDestination.UPDATES, SettingsDestination.PRIVACY, SettingsDestination.SUMMARY, SettingsDestination.ABOUT)
)
internal val drawerDestinations = settingsGroups.flatMap { it.second } + SettingsDestination.NEWS

internal fun SettingsDestination.icon(): ImageVector = when (this) {
    SettingsDestination.APPEARANCE -> AppIcons.Appearance
    SettingsDestination.LANGUAGE -> AppIcons.Language
    SettingsDestination.PHONE_CALLS -> AppIcons.Call
    SettingsDestination.WHATSAPP_RECORDING -> AppIcons.Chat
    SettingsDestination.RECORDING_RULES -> AppIcons.Contacts
    SettingsDestination.NOTIFICATIONS, SettingsDestination.NEWS -> AppIcons.Notifications
    SettingsDestination.UPDATES -> AppIcons.Retry
    SettingsDestination.PRIVACY -> AppIcons.Shield
    SettingsDestination.SUMMARY -> AppIcons.Desktop
    SettingsDestination.ABOUT -> AppIcons.Info
}

@Composable
internal fun SettingsScaffold(title: String, onBack: (() -> Unit)? = null,
                              bottomBar: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    Scaffold(topBar = { AppBar(title, onBack) }, bottomBar = bottomBar) { padding ->
        AppList(padding, spacing = AppSpacing.medium) {
            content()
        }
    }
}

/** Flat sections, shared by every settings page; no expandable cards or nested scrolling. */
@Composable
internal fun SettingsSection(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        if (title != null) SectionTitle(title)
        GroupDivider()
        content()
    }
}

@Composable
internal fun SettingsScreen(settings: AppSettings, onTab: (AppTab) -> Unit = {}, onOpen: (SettingsDestination) -> Unit) {
    val summaries = rememberSettingsSummaries(settings)
    SettingsPage(summaries, onTab, onOpen)
}

@Composable
internal fun SettingsPage(summaries: Map<SettingsDestination, String> = emptyMap(), onTab: (AppTab) -> Unit = {},
                          onOpen: (SettingsDestination) -> Unit = {}) {
    SettingsScaffold(stringResource(R.string.settings), bottomBar = { AppBottomBar(AppTab.SETTINGS, onTab) }) {
        settingsGroups.forEach { (title, rows) ->
            item { SettingsSection(stringResource(title)) {
                rows.forEach { destination ->
                    SettingsRow(stringResource(destination.title), summaries[destination], destination.icon(), onClick = { onOpen(destination) })
                }
            } }
        }
    }
}

@Composable
internal fun rememberSettingsSummaries(settings: AppSettings): Map<SettingsDestination, String> {
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(settings) {
        val observer = settings.observeSettings { revision++ }
        onDispose { observer.close() }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { revision++ }
    val import by com.callscribe.app.importing.BuiltInRecorderImport.state.collectAsState()
    val detection = rememberDetectionStatus()
    // The revision also refreshes values when a preference changes while the drawer is open.
    val mode = remember(revision) { settings.themeMode }
    val rules = remember(revision) { settings.rules }
    val paired = remember(revision) { settings.desktopAddress.isNotBlank() }
    val paused = remember(revision) { settings.whatsAppPaymentPaused }
    return mapOf(
        SettingsDestination.APPEARANCE to themeLabel(mode),
        SettingsDestination.LANGUAGE to stringResource(if (LocalAppLanguage.current == "hi") R.string.language_hindi else R.string.language_english),
        SettingsDestination.PHONE_CALLS to stringResource(if (import.enabled && import.permission &&
            com.callscribe.app.core.CallApp.PHONE in settings.selectedApps) R.string.builtin_enabled else R.string.settings_phone_summary),
        SettingsDestination.WHATSAPP_RECORDING to stringResource(when {
            paused -> R.string.payment_paused_title
            detection.active -> R.string.detection_active
            detection.enabled -> R.string.detection_warning
            else -> R.string.detection_off
        }),
        SettingsDestination.RECORDING_RULES to stringResource(if (rules.mode == com.callscribe.app.core.RuleMode.ALLOWLIST) R.string.rules_selected else R.string.rules_all),
        SettingsDestination.NOTIFICATIONS to stringResource(R.string.settings_notifications_summary),
        SettingsDestination.UPDATES to stringResource(R.string.app_version, BuildConfig.VERSION_NAME),
        SettingsDestination.PRIVACY to stringResource(R.string.settings_privacy_summary),
        SettingsDestination.SUMMARY to stringResource(if (paired) R.string.settings_desktop_paired else R.string.settings_desktop_unpaired),
        SettingsDestination.ABOUT to stringResource(R.string.drawer_maker),
        SettingsDestination.NEWS to stringResource(R.string.settings_news_summary)
    )
}

@Composable
internal fun themeLabel(mode: ThemeMode): String = stringResource(when (mode) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
})

@Composable
internal fun SettingsRow(title: String, summary: String? = null, icon: ImageVector? = null, enabled: Boolean = true,
                         singleLineTitle: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.action)
        .then(if (onClick != null) Modifier.tapScale().clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
        .padding(vertical = AppSpacing.rowGap), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.rowGap)) {
        if (icon != null) IconTile(icon)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
            val titleColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            if (singleLineTitle) BrandText(title, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge, color = titleColor)
            else Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
            if (!summary.isNullOrBlank()) Text(summary, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = Int.MAX_VALUE)
        }
        if (onClick != null) Icon(AppIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingsAction(label: String, icon: ImageVector, onClick: () -> Unit) = SettingsRow(label, icon = icon, onClick = onClick)

@Composable
internal fun SettingsToggle(title: String, description: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.action).toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = AppSpacing.small), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(AppSpacing.tiny)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            description?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
internal fun SettingsRadio(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = AppSpacing.action).tapScale().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .padding(vertical = AppSpacing.tiny), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        RadioButton(selected, onClick = null)
    }
}
