package com.callscribe.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import com.callscribe.app.ui.theme.MotionOutlinedButton as OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.callscribe.app.R
import com.callscribe.app.core.DesktopPairing
import com.callscribe.app.data.AppSettings
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun DesktopPairingCard(settings: AppSettings, onPaired: () -> Unit = {}) {
    val context = LocalContext.current
    val scanPrompt = stringResource(R.string.scan_prompt)
    var address by remember { mutableStateOf(settings.desktopAddress) }
    var token by remember { mutableStateOf(settings.token) }
    var fingerprint by remember { mutableStateOf(settings.fingerprint) }
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { value ->
            runCatching { DesktopPairing.fromQr(value).also(settings::savePairing) }
                .onSuccess { pairing -> address = pairing.address; token = pairing.token; fingerprint = pairing.sha256; message = R.string.pairing_saved; onPaired() }
                .onFailure { message = R.string.pairing_invalid }
        }
    }
    DesktopPairingContent(address, token, fingerprint, message,
        onAddress = { address = it }, onToken = { token = it }, onFingerprint = { fingerprint = it },
        onScan = {
            runCatching { scanner.launch(ScanOptions().apply {
                setDesiredBarcodeFormats(ScanOptions.QR_CODE); setPrompt(scanPrompt)
                setBeepEnabled(false); setOrientationLocked(false)
            }) }.onFailure { message = R.string.camera_unavailable }
        }, onSave = {
            runCatching { settings.savePairing(DesktopPairing.manual(address, token, fingerprint)) }
                .onSuccess { message = R.string.pairing_saved; onPaired() }.onFailure { message = R.string.pairing_invalid }
        })
}

@Composable
internal fun DesktopPairingContent(address: String = "", token: String = "", fingerprint: String = "", message: Int? = null,
                                   onAddress: (String) -> Unit = {}, onToken: (String) -> Unit = {}, onFingerprint: (String) -> Unit = {},
                                   onScan: () -> Unit = {}, onSave: () -> Unit = {}) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.desktop_connection), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.pairing_help))
        OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan_pairing)) }
        OutlinedTextField(address, onAddress, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.desktop_address)) },
            placeholder = { Text(stringResource(R.string.address_placeholder)) }, singleLine = true)
        OutlinedTextField(token, onToken, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.access_token)) },
            visualTransformation = PasswordVisualTransformation(), singleLine = true)
        OutlinedTextField(fingerprint, onFingerprint, modifier = Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.certificate_fingerprint)) }, singleLine = true)
        PrimaryButton(stringResource(R.string.save_connection), onSave, modifier = Modifier.fillMaxWidth())
        message?.let { Text(stringResource(it), color = if (it == R.string.pairing_saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
    }
}
