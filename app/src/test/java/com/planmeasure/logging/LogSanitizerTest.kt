package com.planmeasure.logging

import org.junit.Assert.assertEquals
import org.junit.Test

class LogSanitizerTest {

    @Test
    fun replacesMacAddressesInColonAndDashForms() {
        assertEquals(
            "Connecting to <device>",
            LogSanitizer.redact("Connecting to AA:BB:CC:DD:EE:FF"),
        )
        assertEquals(
            "Failed for <device>",
            LogSanitizer.redact("Failed for aa-bb-cc-dd-ee-ff"),
        )
    }

    @Test
    fun leavesUuidsAndOrdinaryTextIntact() {
        val text = "char 0000cbb1-0000-1000-8000-00805f9b34fb, status=0"
        assertEquals(text, LogSanitizer.redact(text))
    }

    @Test
    fun replacesEveryAddressInOneMessage() {
        assertEquals(
            "from <device> to <device>",
            LogSanitizer.redact("from 11:22:33:44:55:66 to 77:88:99:AA:BB:CC"),
        )
    }
}
