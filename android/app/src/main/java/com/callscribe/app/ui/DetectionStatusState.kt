package com.callscribe.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.callscribe.app.accessibility.DetectionStatus
import com.callscribe.app.accessibility.DetectionStatusMonitor

@Composable
internal fun rememberDetectionStatus(): DetectionStatus {
    val application = LocalContext.current.applicationContext
    val status = remember(application) { DetectionStatusMonitor.observe(application) }
    return status.collectAsStateWithLifecycle().value
}
