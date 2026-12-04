package com.doujiao.remote.session

import org.junit.Assert.*
import org.junit.Test
class TrustedRequestLifecycleTest {
    @Test fun pauseAloneInvalidatesInFlightLeaseAndResumeCannotAcceptItsLateReply() {
        val requests = TrustedRequestLifecycle()
        requests.resume()
        val beforePause = requireNotNull(requests.begin())
        assertTrue(requests.current(beforePause))
        assertTrue(requests.pause())
        assertFalse(requests.current(beforePause))
        assertNull(requests.begin())
        requests.resume()
        val later = requireNotNull(requests.begin())
        assertFalse(requests.current(beforePause))
        assertTrue(requests.current(later))
        requests.finish(later)
        assertFalse(requests.pause())
    }
}
