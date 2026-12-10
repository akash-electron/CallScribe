package com.callscribe.app.ui

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.core.ShizukuStatus
import com.callscribe.app.data.AppSettings
import com.callscribe.app.shizuku.ShizukuController

@Composable
fun rememberShizukuController(): ShizukuController {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val controller = remember(context) { ShizukuController(context.applicationContext) }
    DisposableEffect(controller, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) controller.refresh() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer); controller.close() }
    }
    return controller
}

@Composable
fun ShizukuSettingsCard(settings: AppSettings, onSetup: () -> Unit) {
    val controller = rememberShizukuController()
    val status by controller.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(settings.shizukuEnabled) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Shizuku mode (no root)", fontWeight = FontWeight.SemiBold)
                    Text("Off by default. Try both sides with speaker off.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = enabled, onCheckedChange = { enabled = it; settings.shizukuEnabled = it },
                    modifier = Modifier.semantics { contentDescription = "Shizuku mode (no root)" })
            }
            Text(status.label, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.primary)
            Text("Install Shizuku, start it via Wireless debugging, then come back. If unavailable, CallScribe uses the normal accessibility method.", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { message = controller.requestPermission() }, enabled = status == ShizukuStatus.PERMISSION_NEEDED,
                modifier = Modifier.fillMaxWidth()) { Text("Request Shizuku permission") }
            OutlinedButton(onClick = { message = controller.openApp() }, modifier = Modifier.fillMaxWidth()) { Text("Open Shizuku app") }
            TextButton(onClick = onSetup, modifier = Modifier.fillMaxWidth()) { Text("Step-by-step Shizuku setup") }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShizukuSetupScreen(onBack: () -> Unit, onTest: () -> Unit) {
    val context = LocalContext.current
    val controller = rememberShizukuController()
    val status by controller.status.collectAsStateWithLifecycle()
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text("Set up Shizuku") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back") }
        })
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text("Record with speaker off", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Shizuku lets CallScribe try shell audio sources without rooting your phone. Availability depends on Android, the phone and the call app.", Modifier.padding(top = 8.dp))
                Text(status.label, Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }, fontWeight = FontWeight.SemiBold)
            }
            item {
                SetupStep("1. Install Shizuku", "Download the free, open-source Shizuku app from its official website.") {
                    OutlinedButton(onClick = { message = controller.install() }, modifier = Modifier.fillMaxWidth()) { Text("Install Shizuku") }
                }
            }
            item { SetupStep("2. Enable Developer options", "Open Android Settings → About phone → tap Build number seven times (on some phones, tap OS version). Complete any device verification yourself.") }
            if (Build.VERSION.SDK_INT >= 30) {
                item {
                    SetupStep("3. Enable Wireless debugging", "Connect to Wi-Fi. In Android Settings → System → Developer options, enable Wireless debugging.") {
                        OutlinedButton(onClick = {
                            try { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                            catch (_: RuntimeException) { message = "Open Developer options from Android Settings." }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Open Developer options") }
                    }
                }
                item { SetupStep("4. Pair Shizuku", "In Shizuku, choose Pairing. In Wireless debugging, choose Pair device with pairing code and enter that code in Shizuku's pairing notification. Return to Shizuku.") }
                item { SetupStep("5. Start Shizuku", "Tap Start under Start via Wireless debugging. Wait until Shizuku says it is running. On Android 11, keep the phone unlocked while starting a recording.") {
                    OutlinedButton(onClick = { message = controller.openApp() }, modifier = Modifier.fillMaxWidth()) { Text("Open Shizuku app") }
                } }
            } else {
                item { SetupStep("3. Connect a PC (Android 8–10)", "Enable USB debugging in Developer options, connect a PC with Android platform-tools, and approve its debugging prompt on your phone.") }
                item { SetupStep("4. Start Shizuku from the PC", "Run this once after each phone reboot:") {
                    Text("adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh", style = MaterialTheme.typography.bodyMedium)
                    Text("Android 8–10 support depends on the device; rejected sources automatically fall back.", style = MaterialTheme.typography.bodySmall)
                } }
            }
            item {
                SetupStep("6. Grant CallScribe permission", "Return here and grant Shizuku access. Enable Shizuku mode in CallScribe Settings. Keep accessibility call detection enabled for automatic detection and fallback.") {
                    Button(onClick = { message = controller.requestPermission() }, enabled = status == ShizukuStatus.PERMISSION_NEEDED, modifier = Modifier.fillMaxWidth()) { Text("Request Shizuku permission") }
                    if (status == ShizukuStatus.READY) Text("Permission granted. Ready to test.", color = MaterialTheme.colorScheme.primary)
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                }
            }
            item {
                SetupStep("7. Compare during a real call", "Test with Speaker off, listen to each clip and mark whether both sides are audible. Save separate sources for WhatsApp and normal phone calls.") {
                    Button(onClick = onTest, modifier = Modifier.fillMaxWidth()) { Text("Test audio sources") }
                }
            }
            item { Text("Restart Shizuku after every phone reboot. CallScribe falls back automatically if Shizuku is stopped or permission is missing. Shizuku mode never enables speaker.", fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
private fun SetupStep(title: String, description: String, actions: @Composable () -> Unit = {}) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(description)
            actions()
        }
    }
}
