package com.callscribe.app.ui

import android.content.res.Configuration
import android.os.SystemClock
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.callscribe.app.R
import com.callscribe.app.core.ActiveCall
import com.callscribe.app.core.CallApp
import com.callscribe.app.core.OnboardingStatus
import com.callscribe.app.core.SetupItemId
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.data.Recording
import com.callscribe.app.data.RecordingStatus
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.CallScribeTheme

@Preview(name = "Dark", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Preview(name = "Light", widthDp = 390, heightDp = 844, uiMode = Configuration.UI_MODE_NIGHT_NO, showBackground = true)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.ANNOTATION_CLASS)
@Retention(AnnotationRetention.BINARY)
internal annotation class ThemePreviews

@Composable
private fun PreviewTheme(content: @Composable () -> Unit) = CallScribeTheme(darkTheme = isSystemInDarkTheme(), content = content)

private fun previewCalls(): List<Recording> {
    val now = System.currentTimeMillis()
    return listOf(
        Recording("priya", "", now - 60_000, durationMs = 760_000, callerLabel = "Priya (Client)", callApp = "WHATSAPP", status = RecordingStatus.SUMMARIZED,
            summary = "## Short summary\nReviewed the proposal and agreed on the next delivery.\n## Action items\n- [ ] Send the revised proposal by Friday.\n- [x] Confirm the budget.",
            transcript = "[00:04] You: I will send the updated proposal.\n[00:09] Them: Friday works for us."),
        Recording("phone", "", now - 3_600_000, durationMs = 192_000, callerLabel = "+91 98xxx 21034", callApp = "PHONE", status = RecordingStatus.UPLOADING, noteId = "preview-note"),
        Recording("amit", "", now - 86_400_000, durationMs = 1_501_000, callerLabel = "Amit", callApp = "WHATSAPP", status = RecordingStatus.SUMMARIZED),
        Recording("standup", "", now - 90_000_000, durationMs = 1_110_000, callerLabel = "Team standup", callApp = "MEET"),
        Recording("failed", "", now - 172_800_000, durationMs = 35_000, callerLabel = "Unknown caller", callApp = "PHONE", status = RecordingStatus.FAILED)
    )
}

@ThemePreviews
@Preview(name = "Hindi · large text", widthDp = 375, heightDp = 812, locale = "hi", fontScale = 1.3f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SetupChecklistPreview() = PreviewTheme {
    val status = OnboardingStatus(37, microphone = true, phoneState = true, notifications = true)
    OnboardingPage(1, status, checklist = {
        setupChecklistGroups(status) { SetupChecklistRow(it) }
    })
}

@ThemePreviews
@Composable
private fun LanguagePreview() = PreviewTheme { OnboardingPage(0, OnboardingStatus(37)) }

@ThemePreviews
@Composable
private fun MicrophoneTestPreview() = PreviewTheme {
    OnboardingPage(2, OnboardingStatus(37), recordingTest = { OnboardingRecordingTestContent() })
}

@ThemePreviews
@Composable
private fun HomeRecordingPreview() = PreviewTheme {
    val call = remember { ActiveCall("preview-live", "WHATSAPP", "Rahul Sharma", SystemClock.elapsedRealtime() - 134_000,
        route = com.callscribe.app.core.AudioRoute.EARPIECE) }
    HomeScreen(previewCalls().take(4), true, call, onRecord = {}, onStop = {}, onOpen = {}, onSettings = {}, onTestAudio = {}, onRetry = {},
        levels = listOf(.3f, .6f, .45f, .9f, .7f, .4f, .85f, .55f, .35f, .75f, .5f, .95f, .6f, .3f, .65f, .45f, .8f, .4f, .7f, .35f),
        waitingForWifi = setOf("standup"))
}

@ThemePreviews
@Composable
private fun HomeReadyPreview() = PreviewTheme {
    HomeScreen(previewCalls(), false, null, onRecord = {}, onStop = {}, onOpen = {}, onSettings = {}, onTestAudio = {}, onRetry = {}, detectedApps = CallApp.defaults)
}

@ThemePreviews
@Composable
private fun EmptyCallsPreview() = PreviewTheme {
    HomeScreen(emptyList(), false, null, onRecord = {}, onStop = {}, onOpen = {}, onSettings = {}, onTestAudio = {}, onRetry = {})
}

@ThemePreviews
@Composable
private fun CallsPreview() = PreviewTheme {
    HomeScreen(previewCalls(), false, null, onRecord = {}, onStop = {}, onOpen = {}, onSettings = {}, onTestAudio = {}, onRetry = {}, callsOnly = true)
}

@ThemePreviews
@Composable
private fun CallErrorPreview() = PreviewTheme {
    HomeScreen(emptyList(), false, null, failed = true, onRecord = {}, onStop = {}, onOpen = {}, onSettings = {}, onTestAudio = {}, onRetry = {})
}

@ThemePreviews
@Preview(name = "Large text", widthDp = 375, heightDp = 812, fontScale = 1.3f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CallDetailPreview() = PreviewTheme {
    DetailPage(previewCalls().first(), PlaybackState(durationMs = 760_000, positionMs = 134_000))
}

@ThemePreviews
@Composable
private fun SettingsPreview() = PreviewTheme { SettingsPage(SettingsUiState(), pairing = { DesktopPairingContent() }) }

@ThemePreviews
@Composable
private fun AudioSourcesPreview() = PreviewTheme { TestAudioPage(AudioTestUiState(connected = true)) }

@ThemePreviews
@Composable
private fun ShizukuGuidePreview() = PreviewTheme { ShizukuSetupPage(ShizukuStatus.NOT_INSTALLED) }

@ThemePreviews
@Composable
private fun DesktopPairingPreview() = PreviewTheme {
    Scaffold(topBar = { AppBar(stringResource(R.string.setup_desktop), onBack = {}) }) { padding ->
        AppList(padding) { item { AppCard { DesktopPairingContent() } } }
    }
}
