package com.callscribe.app.ui

import com.callscribe.app.ui.theme.MotionTextButton as TextButton

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.news.NewsPolicy
import com.callscribe.app.news.NewsStore
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing

@Composable
fun NewsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { NewsStore(context) }
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(store) {
        val observer = store.observe { revision++ }
        onDispose { observer.close() }
    }
    val items = remember(revision) { store.items.sortedByDescending { it.date } }
    val language = LocalAppLanguage.current
    Scaffold(topBar = { AppBar(stringResource(R.string.news_title), onBack) }) { padding ->
        AppList(padding) {
            item { Text(stringResource(R.string.news_privacy), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (items.isEmpty()) item { MessageState(AppIcons.Info, stringResource(R.string.news_empty), null, {}) }
            items(items, key = { it.id }) { item -> AppCard {
                Text(item.title(language), style = MaterialTheme.typography.titleLarge)
                Text(item.date, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(item.body(language), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = {
                    if (NewsPolicy.https(item.url)) runCatching { context.startActivity(httpsBrowserIntent(item.url)) }
                        .onFailure { android.widget.Toast.makeText(context, R.string.news_open_failed, android.widget.Toast.LENGTH_LONG).show() }
                }, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.news_read_more)) }
            } }
        }
    }
}

@Composable
fun NewsSettings(settings: AppSettings) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(settings.newsNotifications) }
    AppCard {
        SettingsToggle(stringResource(R.string.news_title), stringResource(R.string.news_privacy), enabled) {
            enabled = it
            settings.newsNotifications = it
            if (!it) {
                val manager = context.getSystemService(android.app.NotificationManager::class.java)
                manager.activeNotifications.filter { notification -> notification.notification.channelId == com.callscribe.app.notifications.AppNotifications.NEWS }
                    .forEach { notification -> manager.cancel(notification.tag, notification.id) }
            }
        }
    }
}

@Composable
fun UpdatesScreen(settings: AppSettings, onBack: () -> Unit) {
    Scaffold(topBar = { AppBar(stringResource(R.string.updates_title), onBack) }) { padding ->
        AppList(padding) { item { UpdateSettingsCard(settings) } }
    }
}
