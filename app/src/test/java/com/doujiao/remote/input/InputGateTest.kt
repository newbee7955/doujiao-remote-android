package com.doujiao.remote.input

import org.junit.Assert.assertEquals
import org.junit.Test

class InputGateTest {
    @Test fun onlyAllFiveConditionsAllowInput() {
        for (mask in 0..31) {
            fun bit(n: Int) = mask and (1 shl n) != 0
            assertEquals(mask == 31, inputEnabled(bit(0), bit(1), bit(2), bit(3), bit(4)))
        }
    }
}
