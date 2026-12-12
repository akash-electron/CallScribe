package com.callscribe.app.payments

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.callscribe.app.R
import com.callscribe.app.data.AppSettings
import com.callscribe.app.ui.AppLanguage
import com.callscribe.app.ui.PrimaryButton
import com.callscribe.app.ui.theme.AppMotionPolicy
import com.callscribe.app.ui.theme.AppSpacing
import com.callscribe.app.ui.theme.CallScribeTheme
import com.callscribe.app.ui.theme.MotionTextButton

/** A real activity PendingIntent avoids Android's notification-trampoline restrictions. */
class PaymentReopenActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppSettings(this).whatsAppPaymentPaused) { finish(); return }
        if (savedInstanceState == null && intent.getStringExtra(PaymentApps.EXTRA_PACKAGE)?.let { PaymentApps.reopen(this, it) } == true) {
            finish()
            return
        }
        setContent {
            AppLanguage { CallScribeTheme(darkTheme = AppSettings(this).darkTheme) { AppMotionPolicy {
                var revision by remember { mutableIntStateOf(0) }
                var failed by remember { mutableStateOf(false) }
                val apps = remember(revision) { PaymentApps.installed(this) }
                fun open(packageName: String) {
                    if (PaymentApps.pick(this, packageName) && PaymentApps.reopen(this, packageName)) finish()
                    else { failed = true; revision++ }
                }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                    if (result.resultCode == Activity.RESULT_OK) result.data?.component?.packageName?.let { open(it) }
                }
                Scaffold { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(AppSpacing.large),
                        verticalArrangement = Arrangement.spacedBy(AppSpacing.medium)) {
                        Text(stringResource(R.string.payment_choose_app), style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.payment_reopen_help))
                        if (apps.isEmpty()) Text(stringResource(R.string.payment_no_apps))
                        apps.forEach { app ->
                            PrimaryButton(stringResource(R.string.payment_open_again, app.label), { open(app.packageName) }, Modifier.fillMaxWidth())
                        }
                        PrimaryButton(stringResource(R.string.payment_add_app), {
                            try {
                                picker.launch(Intent(Intent.ACTION_PICK_ACTIVITY).putExtra(Intent.EXTRA_INTENT,
                                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)))
                            } catch (_: RuntimeException) { failed = true }
                        }, Modifier.fillMaxWidth())
                        if (failed) Text(stringResource(R.string.payment_open_failed), color = MaterialTheme.colorScheme.error)
                        Text(stringResource(R.string.payment_reopen_tip), style = MaterialTheme.typography.bodyMedium)
                        MotionTextButton(onClick = { finish() }, modifier = Modifier.heightIn(min = AppSpacing.touchTarget)) {
                            Text(stringResource(R.string.close))
                        }
                    }
                }
            } } }
        }
    }
}
