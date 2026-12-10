package com.callscribe.app.recording

import com.callscribe.app.core.AudioTestOutcome
import com.callscribe.app.core.CallType
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.nio.file.Files

class AudioTestSessionTest {
    @Before fun prepare() { AudioTestSession.clear(); AudioTestSession.selectCallType(CallType.PHONE); AudioTestSession.begin() }
    @After fun cleanup() { AudioTestSession.clear() }

    @Test fun completedPlaybackDeletesAudioButStillAllowsReview() {
        val clip = Files.createTempFile("callscribe-test-", ".m4a").toFile()
        clip.writeText("sample audio")
        AudioTestSession.start(6, clip.path)
        AudioTestSession.finish(6, true)
        AudioTestSession.listened(6)
        assertFalse(clip.exists())
        AudioTestSession.markOtherSide(6, true)
        assertEquals(AudioTestOutcome.OTHER_SIDE_AUDIBLE, AudioTestSession.samples.value[6]?.result?.outcome)
        assertEquals("", AudioTestSession.samples.value[6]?.filePath)
    }

    @Test fun leavingTestScreenCleansClipsForBothCallTypes() {
        val phone = Files.createTempFile("callscribe-phone-", ".m4a").toFile()
        val voip = Files.createTempFile("callscribe-voip-", ".m4a").toFile()
        AudioTestSession.start(6, phone.path)
        AudioTestSession.finish(6, true)
        AudioTestSession.selectCallType(CallType.WHATSAPP)
        AudioTestSession.start(6, voip.path)
        AudioTestSession.finish(6, true)
        AudioTestSession.end()
        assertFalse(phone.exists())
        assertFalse(voip.exists())
    }

    @Test fun failedAndInterruptedTestsDeleteTheirClips() {
        val clip = Files.createTempFile("callscribe-failed-", ".m4a").toFile()
        AudioTestSession.start(6, clip.path)
        AudioTestSession.finish(6, false)
        assertFalse(clip.exists())
        val interrupted = Files.createTempFile("callscribe-interrupted-", ".m4a").toFile()
        AudioTestSession.start(6, interrupted.path)
        AudioTestSession.interrupt(6)
        assertFalse(interrupted.exists())
    }
}
