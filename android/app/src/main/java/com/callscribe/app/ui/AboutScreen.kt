package com.callscribe.app.ui

import com.callscribe.app.ui.theme.MotionTextButton as TextButton

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.callscribe.app.BuildConfig
import com.callscribe.app.R
import com.callscribe.app.ui.theme.AppIcons
import com.callscribe.app.ui.theme.AppSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal enum class AboutLink(val url: String) {
    RELEASES("https://github.com/akash-electron/CallScribe-releases"),
    GITHUB("https://github.com/akash-electron"),
    INSTAGRAM("https://instagram.com/dev_electron")
}

/** Resolve a scheme-only selector to a browser, then deliver the real URL in ACTION_VIEW. */
internal fun aboutBrowserIntent(link: AboutLink): Intent = httpsBrowserIntent(link.url)

/** Use generic HTTPS resolution so verified social links still open in a browser. */
internal fun httpsBrowserIntent(url: String): Intent {
    require(com.callscribe.app.news.NewsPolicy.https(url))
    return Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        selector = Intent(Intent.ACTION_VIEW, Uri.parse("https:")).addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

internal fun openAboutLink(context: Context, link: AboutLink) {
    try { context.startActivity(aboutBrowserIntent(link)) }
    catch (_: RuntimeException) { Toast.makeText(context, R.string.about_link_failed, Toast.LENGTH_LONG).show() }
}

@Composable
fun AboutScreen(onBack: () -> Unit, onUpdates: () -> Unit, onNews: () -> Unit = {}, onLab: () -> Unit = {}) {
    val context = LocalContext.current
    var versionTaps by remember { mutableIntStateOf(0) }
    var licences by rememberSaveable { mutableStateOf(false) }
    if (licences) LicencesDialog { licences = false }
    SettingsScaffold(stringResource(R.string.settings_about), onBack) {
            item { Column(Modifier.fillMaxWidth().padding(vertical = AppSpacing.medium),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                AppBrandMark(Modifier.size(AppSpacing.illustration * 2))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(stringResource(R.string.app_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.heightIn(min = AppSpacing.touchTarget).clickable {
                        versionTaps++
                        if (versionTaps == 7) { versionTaps = 0; onLab() }
                    }.padding(vertical = AppSpacing.small),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                BrandText(stringResource(R.string.about_credit), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            } }
            item { Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                BrandText(stringResource(R.string.about_electron), Modifier.fillMaxWidth().semantics { heading() },
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SettingsSection {
                    SettingsAction(stringResource(R.string.about_star), AppIcons.CheckCircle) { openAboutLink(context, AboutLink.RELEASES) }
                    SettingsAction(stringResource(R.string.about_follow), AppIcons.Contacts) { openAboutLink(context, AboutLink.GITHUB) }
                    SettingsAction(stringResource(R.string.about_instagram), AppIcons.Chat) { openAboutLink(context, AboutLink.INSTAGRAM) }
                }
            } }
            item { SettingsSection {
                SettingsAction(stringResource(R.string.about_updates), AppIcons.Retry, onUpdates)
                SettingsRow(stringResource(R.string.news_title), icon = AppIcons.Notifications, singleLineTitle = true, onClick = onNews)
                SettingsAction(stringResource(R.string.licences), AppIcons.Notes) { licences = true }
                SettingsAction(stringResource(R.string.copy_diagnostics), AppIcons.Info) { copyDiagnostics(context) }
            } }
            item { SettingsSection(stringResource(R.string.about_privacy)) {
                Text(stringResource(R.string.about_local), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.privacy_storage_help), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            item { Spacer(Modifier.height(AppSpacing.medium)) }
    }
}

@Composable
private fun LicencesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val failedText = stringResource(R.string.about_licences_failed)
    val text by produceState<String?>(null, context, failedText) {
        value = withContext(Dispatchers.IO) { runCatching {
            listOf("NOTICE.txt", "Apache-2.0.txt", "CC0-1.0.txt").joinToString("\n\n") { name ->
                context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
            }
        }.getOrDefault(failedText) }
    }
    MotionAlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.licences)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
            Text(stringResource(R.string.licences_body))
            if (text == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else Text(text.orEmpty())
        }
    }, confirmButton = { TextButton(onDismiss, Modifier.heightIn(min = AppSpacing.touchTarget)) { Text(stringResource(R.string.close)) } })
}
