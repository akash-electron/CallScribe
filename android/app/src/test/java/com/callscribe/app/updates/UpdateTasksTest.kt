package com.callscribe.app.updates

import android.app.Application
import android.content.Context
import android.media.AudioManager
import com.callscribe.app.data.AppSettings
import com.callscribe.app.data.SecureStorage
import com.callscribe.app.recording.RecordingService
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 34], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class UpdateTasksTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var store: UpdateStore
    private var busy = false
    private var requests = 0
    private var downloads = 0
    private var verifications = 0
    private var notifications = 0
    private var signerMatches = true
    private var corruptDownload = false
    private var failNetwork = false
    private var becomeBusyAfterRead = false
    private var becomeBusyDuringDownload = false
    private var now = UpdatePolicy.DAY_MS
    private val bytes = byteArrayOf(1, 2, 3)
    private val sha get() = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Before fun isolatedPreferences() {
        val field = SecureStorage::class.java.getDeclaredField("preferences").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val preferences = field.get(null) as MutableMap<String, android.content.SharedPreferences>
        for (name in listOf("settings", "updates")) preferences[name] = context.getSharedPreferences("update-test-$name", Context.MODE_PRIVATE)
        store = UpdateStore(context)
        store.directory.mkdirs()
        store.apk.delete()
        store.partial.delete()
    }

    private fun tasks(current: String = "0.1.3", active: () -> Boolean = { busy }, available: (AndroidRelease) -> Boolean = { false }) = UpdateTasks(store, current, active,
        { url, _ ->
            requests++
            if (failNetwork) error("Offline")
            if (becomeBusyAfterRead) busy = true
            if (url == UpdatePolicy.LATEST_URL) UpdatePolicyTest.releaseJson().toString() else "$sha  ${UpdatePolicy.APK}"
        }, { _, target: File ->
            downloads++
            target.writeBytes(if (corruptDownload) byteArrayOf(3, 2, 1) else bytes)
            if (becomeBusyDuringDownload) busy = true
            MessageDigest.getInstance("SHA-256").digest(target.readBytes())
        }, {
            verifications++
            UpdatePolicy.requireIdentity("app", "app", setOf("installed"), setOf(if (signerMatches) "installed" else "other"))
        }, { notifications++ }, { now }, available)

    @Test fun dailyAvailabilityNotifiesOncePerVersionAndNeverWhileACallIsActive() {
        var available = 0
        val notify: (AndroidRelease) -> Boolean = { available++; true }
        tasks(available = notify).check(false, true)
        assertEquals(1, available)
        assertEquals(setOf("v0.1.4"), UpdateStore(context).notifiedVersions)
        now += UpdatePolicy.DAY_MS
        tasks(available = notify).check(false, true)
        assertEquals(1, available)
        store.notifiedVersions = emptySet()
        busy = true
        assertThrows(UpdateDeferred::class.java) { tasks(available = notify).check(true, true) }
        assertEquals(1, available)
    }

    @Test fun switchDefaultsOnAndAutomaticRequestsStayDailyAcrossStoreRecreation() {
        assertTrue(AppSettings(context).autoUpdateCheck)
        tasks().check(false, true)
        assertEquals(1, requests)
        assertEquals(now, UpdateStore(context).lastAttempt)
        now += UpdatePolicy.DAY_MS - 1
        tasks().check(false, true)
        assertEquals(1, requests)
        now++
        tasks().check(false, true)
        assertEquals(2, requests)
        tasks().check(true, false)
        assertEquals(3, requests)
    }

    @Test fun failedAutomaticAttemptsAlsoConsumeTheDailyBudget() {
        failNetwork = true
        assertThrows(IllegalStateException::class.java) { tasks().check(false, true) }
        failNetwork = false
        tasks().check(false, true)
        assertEquals(1, requests)
        tasks().check(true, true)
        assertEquals(2, requests)
    }

    @Test fun automaticTestBuildAndOptOutNeverRequestTheNetwork() {
        tasks("test-14").check(false, true)
        tasks().check(false, false)
        assertEquals(0, requests)
        tasks("test-14").check(true, false)
        assertTrue(store.offered)
        assertEquals("v0.1.4", store.release?.tag)
    }

    @Test fun callDefersEvenAManualCheckWithoutConsumingTheDailyBudget() {
        busy = true
        assertThrows(UpdateDeferred::class.java) { tasks().check(true, true) }
        assertEquals(0, requests)
        assertEquals(0L, store.lastAttempt)
        busy = false
        tasks().check(true, true)
        assertTrue(store.offered)
    }

    @Test fun newCallDuringTheCheckHidesTheOfferAndDefers() {
        becomeBusyAfterRead = true
        assertThrows(UpdateDeferred::class.java) { tasks().check(true, true) }
        assertFalse(store.offered)
        assertEquals(1, requests)
    }

    @Test fun automaticCheckInterruptedByACallResumesFromTheResponseWithoutASecondDailyRequest() {
        becomeBusyAfterRead = true
        assertThrows(UpdateDeferred::class.java) { tasks().check(false, true) }
        assertFalse(store.offered)
        busy = false
        becomeBusyAfterRead = false
        tasks().check(false, true)
        assertEquals(1, requests)
        assertTrue(store.offered)
        assertEquals(UpdateStatus.AVAILABLE, store.status)
    }

    @Test fun recordingDefersDownloadsAndNoReadyNotificationInterruptsTheCall() {
        tasks().check(true, true)
        busy = true
        assertThrows(UpdateDeferred::class.java) { tasks().prepare() }
        assertEquals(0, downloads)
        busy = false
        becomeBusyDuringDownload = true
        assertThrows(UpdateDeferred::class.java) { tasks().prepare() }
        assertEquals(0, notifications)
        assertEquals(0, verifications)
        assertFalse(store.partial.exists())
        assertFalse(store.ready)
        busy = false
        becomeBusyDuringDownload = false
        tasks().prepare()
        assertTrue(store.ready)
        assertEquals(1, notifications)
    }

    @Test fun signerMismatchAndChecksumMismatchCannotBecomeReady() {
        tasks().check(true, true)
        signerMatches = false
        assertThrows(IllegalArgumentException::class.java) { tasks().prepare() }
        assertFalse(store.ready)
        assertFalse(store.partial.exists())
        assertEquals(0, notifications)
        signerMatches = true
        corruptDownload = true
        assertThrows(IllegalArgumentException::class.java) { tasks().prepare() }
        assertFalse(store.ready)
        assertEquals(1, verifications) // The corrupted download never reaches PackageManager.
        assertEquals(0, notifications)
    }

    @Test fun verifiedFileIsCheckedAgainBeforeInstallationAndCannotBeSubstituted() {
        tasks().check(true, true)
        tasks().prepare()
        assertTrue(store.ready)
        assertEquals(1, notifications)
        store.apk.writeBytes(byteArrayOf(9, 9, 9))
        assertThrows(IllegalArgumentException::class.java) { tasks().verifyReady() }
        assertEquals(1, verifications)
        assertEquals(1, notifications)
    }

    @Test fun productionGuardDetectsUnrecordedCommunicationCalls() {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        assertTrue(UpdateActivityGuard.busy(context))
        assertThrows(UpdateDeferred::class.java) { tasks(active = { UpdateActivityGuard.busy(context) }).check(true, true) }
        assertEquals(0, requests)
        audio.mode = AudioManager.MODE_NORMAL
        assertFalse(UpdateActivityGuard.busy(context))
    }

    @Test fun productionGuardDefersTheRealRecordingStateWithoutAnyNetworkOrNotification() {
        val recording = ReflectionHelpers.getStaticField<MutableStateFlow<Boolean>>(RecordingService::class.java, "mutableRecording")
        try {
            recording.value = true
            assertTrue(UpdateActivityGuard.busy(context))
            assertThrows(UpdateDeferred::class.java) { tasks(active = { UpdateActivityGuard.busy(context) }).check(true, true) }
            assertEquals(0, requests)
            assertEquals(0, notifications)
        } finally { recording.value = false }
    }
}
