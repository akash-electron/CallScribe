package com.callscribe.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.payments.LabFeatures
import com.callscribe.app.selfadb.SelfAdbController
import com.callscribe.app.ui.theme.AppIcons

@Composable
fun LabScreen(settings: AppSettings, onBack: () -> Unit, onSelfAdb: () -> Unit, onShizuku: () -> Unit) {
    val context = LocalContext.current
    SettingsScaffold(stringResource(R.string.lab_title), onBack) {
            item { SettingsSection(stringResource(R.string.lab_title)) {
                Text(stringResource(R.string.lab_help))
                SettingsAction(stringResource(R.string.better_call_audio), AppIcons.GraphicEq, onSelfAdb)
                ShizukuSettingsCard(settings, onShizuku)
                PrimaryButton(stringResource(R.string.lab_turn_off), {
                    settings.labEnabled = false
                    SelfAdbController.refresh()
                    LabFeatures.sync(context)
                    onBack()
                }, Modifier.fillMaxWidth())
            } }
    }
}
