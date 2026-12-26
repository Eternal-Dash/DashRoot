package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ContinuityEnvPolicyTest {

    @Test
    fun consistentLockedSourcesPassGate() {
        val eval = ContinuityEnvChecker.evaluateBootloaderState(
            BootloaderPropSnapshot(
                flashLocked = "1",
                verifiedBootState = "green",
                vbmetaDeviceState = "locked",
            ),
        )
        assertEquals(BootloaderLockState.LOCKED_CONSISTENT, eval.state)
    }

    @Test
    fun yellowVerifiedBootWithLockedPropsIsConsistentLocked() {
        val eval = ContinuityEnvChecker.evaluateBootloaderState(
            BootloaderPropSnapshot(
                flashLocked = "1",
                verifiedBootState = "yellow",
                vbmetaDeviceState = "locked",
            ),
        )
        assertEquals(BootloaderLockState.LOCKED_CONSISTENT, eval.state)
    }

    @Test
    fun explicitUnlockedSourcesAreConfirmedUnlocked() {
        val eval = ContinuityEnvChecker.evaluateBootloaderState(
            BootloaderPropSnapshot(
                flashLocked = "0",
                verifiedBootState = "orange",
                vbmetaDeviceState = "unlocked",
            ),
        )
        assertEquals(BootloaderLockState.UNLOCKED_CONFIRMED, eval.state)
    }

    @Test
    fun conflictingSourcesAreNeverTreatedAsLocked() {
        val eval = ContinuityEnvChecker.evaluateBootloaderState(
            BootloaderPropSnapshot(
                flashLocked = "1",
                verifiedBootState = "orange",
                vbmetaDeviceState = "locked",
            ),
        )
        assertEquals(BootloaderLockState.CONFLICTING, eval.state)
    }

    @Test
    fun missingSingleSourceOrTimeoutAreUnverifiedNeverDefaultLocked() {
        assertEquals(
            BootloaderLockState.UNVERIFIED,
            ContinuityEnvChecker.evaluateBootloaderState(BootloaderPropSnapshot()).state,
        )
        assertEquals(
            BootloaderLockState.UNVERIFIED,
            ContinuityEnvChecker.evaluateBootloaderState(
                BootloaderPropSnapshot(flashLocked = "1"),
            ).state,
        )
        assertEquals(
            BootloaderLockState.UNVERIFIED,
            ContinuityEnvChecker.evaluateBootloaderState(
                BootloaderPropSnapshot(flashLocked = "1", vbmetaDeviceState = "locked", readTimedOut = true),
            ).state,
        )
        assertEquals(
            BootloaderLockState.UNVERIFIED,
            ContinuityEnvChecker.evaluateBootloaderState(
                BootloaderPropSnapshot(flashLocked = "1", vbmetaDeviceState = "mystery"),
            ).state,
        )
    }

    @Test
    fun rootProbeClassifiesSixStatesAccurately() {
        assertEquals(
            ContinuityRootState.GRANTED,
            ContinuityEnvChecker.classifyRootProbe(true, 0, "0\n", timedOut = false, ioFailed = false),
        )
        assertEquals(
            ContinuityRootState.NEEDS_AUTH,
            ContinuityEnvChecker.classifyRootProbe(false, -1, "", timedOut = false, ioFailed = false),
        )
        assertEquals(
            ContinuityRootState.NEEDS_AUTH,
            ContinuityEnvChecker.classifyRootProbe(true, 13, "Permission denied", timedOut = false, ioFailed = false),
        )
        assertEquals(
            ContinuityRootState.USER_DENIED,
            ContinuityEnvChecker.classifyRootProbe(true, 255, "denied", timedOut = false, ioFailed = false),
        )
        assertEquals(
            ContinuityRootState.TIMED_OUT,
            ContinuityEnvChecker.classifyRootProbe(true, -1, "", timedOut = true, ioFailed = false),
        )
        assertEquals(
            ContinuityRootState.CHECK_FAILED,
            ContinuityEnvChecker.classifyRootProbe(false, -1, "", timedOut = false, ioFailed = true),
        )
    }
}
