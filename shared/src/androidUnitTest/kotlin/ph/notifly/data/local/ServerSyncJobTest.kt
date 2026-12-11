package ph.notifly.data.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSyncJobTest {
    @Test fun uploadRequestedDuringCompletionRunsAgain() {
        val requests = ImmediateUploadRequests()

        requests.request()
        requests.begin()
        requests.request()

        assertTrue(requests.needsFollowUp(retrying = false))
        assertFalse(requests.needsFollowUp(retrying = false))
    }

    @Test fun retryOwnsTheNextRun() {
        val requests = ImmediateUploadRequests()

        requests.request()
        requests.begin()
        requests.request()

        assertFalse(requests.needsFollowUp(retrying = true))
    }
}
