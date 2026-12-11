package com.callscribe.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.callscribe.app.core.OnboardingStatus
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.AppRadii
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import kotlinx.coroutines.launch

@Composable
fun LanguagePicker() {
    val change = LocalLanguageChange.current
    val selected = LocalAppLanguage.current
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.ui_language), style = MaterialTheme.typography.titleMedium)
        listOf("en" to R.string.language_english, "hi" to R.string.language_hindi).forEach { (tag, label) ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = selected == tag,
                role = Role.RadioButton, onClick = { change(tag) }), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RadioButton(selected = selected == tag, onClick = null)
                Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(settings: AppSettings, onDone: () -> Unit) {
    val resources = LocalResources.current
    val windowSize = LocalWindowInfo.current.containerSize
    val shortHeight = with(LocalDensity.current) { windowSize.height.toDp() < 480.dp }
    // Old saved wizard steps all resume at the new checklist.
    var step by rememberSaveable { mutableIntStateOf(if (settings.setupStep == 0) 0 else 1) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val imported by com.callscribe.app.importing.BuiltInRecorderImport.state.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    val status = rememberOnboardingStatus(settings, com.callscribe.app.core.ShizukuStatus.NOT_INSTALLED, refresh) { item ->
        scope.launch { snackbar.showSnackbar(resources.getString(R.string.setup_granted_feedback, resources.getString(setupItemTitle(item)))) }
    }
    fun move(value: Int) { step = value; settings.setupStep = value }
    BackHandler(enabled = detail != null || step > 0) {
        if (detail != null) detail = null else move(step - 1)
    }
    if (detail == "desktop") {
        Scaffold(topBar = {
            AppBar(stringResource(R.string.setup_desktop), onBack = { detail = null })
        }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                DesktopPairingCard(settings, onPaired = { detail = null })
                TextButton(onClick = { detail = null }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.back)) }
            }
        }
        return
    }
    OnboardingPage(step, status, shortHeight, snackbar, onBack = { move(step - 1) },
        onContinue = { if (step >= 2) onDone() else move(step + 1) }, onLater = onDone,
        importSkipped = imported.recorderDetected && (!imported.enabled || !imported.permission),
        checklist = {
            setupChecklist(status, settings, onRefresh = { refresh++ }, onDesktop = { detail = "desktop" })
        })
}

@Composable
internal fun OnboardingPage(step: Int, status: OnboardingStatus, shortHeight: Boolean = false,
                            snackbar: SnackbarHostState = remember { SnackbarHostState() }, onBack: () -> Unit = {},
                             onContinue: () -> Unit = {}, onLater: () -> Unit = {},
                             importSkipped: Boolean = false,
                            checklist: LazyListScope.() -> Unit = {}, recordingTest: @Composable () -> Unit = { OnboardingRecordingTest() }) {
    Scaffold(topBar = { AppBar(onBack = if (step >= 2) onBack else null, actions = { SetupOverflowMenu() }) },
        bottomBar = {
            if (!shortHeight) Surface(color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = AppSpacing.page).padding(top = AppSpacing.small),
                    contentAlignment = Alignment.Center) {
                    SetupActions(step, status, onContinue, onLater)
                }
            }
        }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = AppSpacing.contentWidth).fillMaxSize(),
            contentPadding = PaddingValues(horizontal = AppSpacing.page),
            verticalArrangement = Arrangement.spacedBy(AppSpacing.large)) {
            if (step == 0) {
                item {
                    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                        Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
                        Text(stringResource(R.string.setup_intro))
                        LanguagePicker()
                    }
                }
            } else if (step == 1) {
                item {
                    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(AppSpacing.small)) {
                            Text(stringResource(R.string.setup_checklist_title), style = MaterialTheme.typography.headlineSmall,
                                modifier = Modifier.semantics { heading() })
                            Text(stringResource(R.string.setup_continue_hint, status.requiredCount), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SetupProgress(status.grantedRequiredCount, status.requiredCount, status.progress)
                    }
                }
                checklist()
            } else {
                if (importSkipped) item {
                    Text(stringResource(R.string.builtin_skipped_reminder), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item { recordingTest() }
            }
            if (shortHeight) item {
                SetupActions(step, status, onContinue, onLater)
            }
        }
        }
    }
}

@Composable
private fun SetupProgress(done: Int, required: Int, fraction: Float, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.setup_required_progress, done, required), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            Text(stringResource(R.string.setup_required), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val progress by animateFloatAsState(fraction, label = "setup progress")
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(AppRadii.pill)),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.outlineVariant, gapSize = 0.dp, drawStopIndicator = {})
    }
}

@Composable
private fun SetupActions(step: Int, status: OnboardingStatus, onContinue: () -> Unit, onLater: () -> Unit) {
    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
        val remaining = status.requiredCount - status.grantedRequiredCount
        val title = if (step == 1 && remaining > 0) stringResource(R.string.continue_remaining, remaining)
            else stringResource(if (step >= 2) R.string.finish_setup else R.string.continue_setup)
        PrimaryButton(title, onContinue, enabled = step != 1 || status.canContinue, modifier = Modifier.fillMaxWidth())
        TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.setup_later), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        }
    }
}
