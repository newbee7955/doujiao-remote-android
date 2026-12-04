package com.doujiao.remote.signal

import org.junit.Assert.assertEquals
import org.junit.Test

class PairingTest {
    @Test fun proofUsesUngroupedCodesAndPreservesLeadingZero() {
        assertEquals(
            "af6b2467174688c06258ca4e4f8275e8a8361fdc21645a862758d79c8142f3f3",
            pairingProof("012345", "987 654 321", "123456789", "s_fixture", "0123")
        )
    }
}
