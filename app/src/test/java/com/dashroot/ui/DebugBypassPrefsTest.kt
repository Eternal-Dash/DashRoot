package com.dashroot.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebugBypassPrefsTest {

    @Test
    fun verifyUnlockPasscode_acceptsExactAndTrimmedCode() {
        assertTrue(DebugBypassPrefs.verifyUnlockPasscode("114514"))
        assertTrue(DebugBypassPrefs.verifyUnlockPasscode(" 114514 "))
        assertTrue(DebugBypassPrefs.verifyUnlockPasscode("\t114514\n"))
    }

    @Test
    fun verifyUnlockPasscode_rejectsWrongOrPartialCodes() {
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode(""))
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode("   "))
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode("11451"))
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode("1145140"))
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode("000000"))
        assertFalse(DebugBypassPrefs.verifyUnlockPasscode("114 514"))
    }
}
