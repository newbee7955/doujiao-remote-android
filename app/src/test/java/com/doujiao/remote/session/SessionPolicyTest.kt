package com.doujiao.remote.session

import org.junit.Assert.*
import org.junit.Test

class SessionPolicyTest {
    @Test fun mustHaveBothGrants() {
        assertFalse(canControl("view", "control"))
        assertFalse(canControl("control", "view"))
        assertFalse(canControl("control", null))
        assertTrue(canControl("control", "control"))
    }

    @Test fun bindsRepliesToPendingRequestAndPeer() {
        val request = Request("s_example", "123 456 789", "control")
        assertTrue(request.matches("123456789", "s_example"))
        assertFalse(request.matches("123456780", "s_example"))
        assertFalse(request.matches("123456789", "s_expired"))
        assertFalse(request.matches("123456789", null))
    }

    @Test fun rememberOnlyTrustedAddressesWithoutAccessParameters() {
        assertEquals("wss://example.org/v1/signal", publicAddress("wss://example.org/v1/signal?access=example"))
        assertNull(publicAddress("ws://example.org/"))
        assertNull(publicAddress("wss://user:password@example.org/"))
        assertNull(publicAddress("wss:///"))
    }
}
