package com.callscribe.app.upload

import org.junit.Test
import java.net.ConnectException
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotePollWorkerTest {
    @Test fun networkErrorAfterManyPollsKeepsWaiting() {
        assertTrue(NotePollWorker.retryPoll(ConnectException(), 12))
        assertFalse(NotePollWorker.retryPoll(ConnectException(), 30))
    }

    @Test fun desktopErrorStopsAfterThreeRetries() {
        assertTrue(NotePollWorker.retryPoll(IllegalStateException("Notes failed (500)"), 2))
        assertFalse(NotePollWorker.retryPoll(IllegalStateException("Notes failed (500)"), 3))
    }
}
