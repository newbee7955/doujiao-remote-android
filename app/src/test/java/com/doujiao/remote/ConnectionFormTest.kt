package com.doujiao.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionFormTest {
    @Test fun acceptsDesktopFormattingAndPreservesZeroes() {
        assertEquals("012345678", normalizeDeviceCode(" 012 345 678 "))
        assertEquals("123456789", normalizeDeviceCode("123456789"))
    }

    @Test fun refusesInvalidCodesInsteadOfSilentlyTruncating() {
        for (input in listOf("", "12345678", "1234567890", "123-456-789", "１２３４５６７８９", "12345678A")) {
            assertNull(normalizeDeviceCode(input))
            assertEquals(FormIssue.DEVICE, validateForm(input, "123456"))
        }
    }

    @Test fun allowsOmittedOrSixDigitPairingCode() {
        for (code in listOf("", "  ", "000123", " 123456 ")) {
            assertNull(validateForm("123 456 789", code))
        }
    }

    @Test fun refusesMalformedPairingCode() {
        for (code in listOf("12345", "1234567", "123 456", "abcdef")) {
            assertEquals(FormIssue.PAIRING, validateForm("123456789", code))
        }
    }
}
