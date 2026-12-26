package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessAdbPolicyTest {
    @Test
    fun acceptsExactShellUidWithOrWithoutName() {
        assertTrue(isVerifiedShellIdentity("uid=2000"))
        assertTrue(isVerifiedShellIdentity("  uid=2000(shell) gid=2000(shell) groups=1004(input)\r\n"))
    }

    @Test
    fun rejectsRootOtherUsersAndMisleadingFields() {
        for (output in listOf(
            "uid=0(root) gid=2000(shell)",
            "uid=20001(app)",
            "uid=2000x",
            "uid=2000.1",
            "euid=2000(shell)",
            "gid=2000(shell)",
            "error: uid=2000",
            "uid=0(root) uid=2000(shell)",
            "uid=2000(shell) uid=0(root)",
            "uid=2000(shell)\nuid=0(root)",
            "",
        )) {
            assertFalse(output, isVerifiedShellIdentity(output))
        }
    }

    @Test
    fun summaryUsesReportedUidAndOmitsUnrelatedFields() {
        assertEquals("uid=2000(shell)", formatUidSummary("uid=2000(shell) gid=2000(shell)"))
        assertEquals("uid=0(root)", formatUidSummary("uid=0(root) gid=0(root)"))
        assertEquals("uid=20001", formatUidSummary("uid=20001 gid=2000"))
        assertEquals("", formatUidSummary("id: permission denied"))
        assertEquals("", formatUidSummary("uid=2000 uid=0"))
    }

    @Test
    fun silentReconnectPolicyRespectsPairedFlagAndFiveSecondBudgetBoundaries() {
        assertFalse(shouldAttemptSilentReconnect(hasPairedBefore = false))
        assertTrue(shouldAttemptSilentReconnect(hasPairedBefore = true))
        assertEquals(5_000L, SILENT_RECONNECT_TIMEOUT_MS)

        val start = 10_000L
        val deadline = start + SILENT_RECONNECT_TIMEOUT_MS
        assertEquals(1L, silentRemainingMs(deadline, start + 4_999L))
        assertEquals(0L, silentRemainingMs(deadline, start + 5_000L))
        assertEquals(0L, silentRemainingMs(deadline, start + 5_001L))

        assertEquals(1800, silentProbeTimeoutMs(5_000L))
        assertEquals(950, silentProbeTimeoutMs(950L))
        assertEquals(0, silentProbeTimeoutMs(0L))
        assertEquals(0, silentProbeTimeoutMs(-250L))
    }
}
