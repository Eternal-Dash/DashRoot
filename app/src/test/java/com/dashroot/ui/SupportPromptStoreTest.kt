package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportPromptStoreTest {
    @Test fun recompositionDoesNotCountAsColdLaunch() {
        val session = SupportPromptSession()
        val once = session.coldLaunch(SupportPromptState())
        assertEquals(1, once.launches)
        assertEquals(once, session.coldLaunch(once))
        assertNull(session.pendingReason(once))
    }

    @Test fun coldLaunchTriggersOnSecondLaunchAndPeriodicallyEveryFourLaunches() {
        var state = SupportPromptState()
        // 第 1 次冷启动静默
        state = SupportPromptSession().coldLaunch(state)
        assertNull(SupportPromptSession().pendingReason(state))

        // 第 2 次冷启动首次轻弹
        val second = SupportPromptSession()
        state = second.coldLaunch(state)
        assertEquals(SupportPromptReason.THIRD_COLD_LAUNCH, second.pendingReason(state))
        state = state.handled(SupportPromptReason.THIRD_COLD_LAUNCH, false)

        // 第 3、4、5 次冷启动间隔期内不弹
        repeat(3) {
            val s = SupportPromptSession()
            state = s.coldLaunch(state)
            assertNull(s.pendingReason(state))
        }

        // 第 6 次冷启动（间隔 4 次）再次轻弹
        val sixth = SupportPromptSession()
        state = sixth.coldLaunch(state)
        assertEquals(SupportPromptReason.THIRD_COLD_LAUNCH, sixth.pendingReason(state))
    }

    @Test fun rootRebootIsImmediateAndConsumed() {
        val session = SupportPromptSession()
        val state = session.markRootCompletedAfterReboot(SupportPromptState())
        assertEquals(SupportPromptReason.AFTER_ROOT_REBOOT, session.pendingReason(state))
        assertNull(session.pendingReason(state.handled(SupportPromptReason.AFTER_ROOT_REBOOT, false)))
    }

    @Test fun continuityIsDeferredAcrossProcessBoundary() {
        val first = SupportPromptSession()
        var state = first.armPendingAfterContinuity(SupportPromptState(launches = 2))
        assertNull(first.pendingReason(state))
        val next = SupportPromptSession()
        state = next.coldLaunch(state)
        assertEquals(SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH, next.pendingReason(state))
        state = state.handled(SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH, false)
        assertFalse(state.afterContinuity)
        // 刚处理过续态提醒，记录 lastPeriodicLaunch=3，不会在同一轮立刻连弹普通冷启动提醒
        assertNull(next.pendingReason(state))
    }

    @Test fun rootTakesPriorityWithoutLosingDeferredReminder() {
        val session = SupportPromptSession()
        val both = SupportPromptState(afterRoot = true, afterContinuity = true)
        assertEquals(SupportPromptReason.AFTER_ROOT_REBOOT, session.pendingReason(both))
        assertEquals(SupportPromptReason.AFTER_CONTINUITY_COLD_LAUNCH,
            session.pendingReason(both.handled(SupportPromptReason.AFTER_ROOT_REBOOT, false)))
    }

    @Test fun optOutClearsAllReasonsAndPreventsRearming() {
        for (reason in SupportPromptReason.entries) {
            val session = SupportPromptSession()
            val state = SupportPromptState(3, afterRoot = true, afterContinuity = true).handled(reason, true)
            assertTrue(state.muted)
            assertFalse(state.afterRoot || state.afterContinuity)
            assertEquals(state, session.markRootCompletedAfterReboot(state))
            assertEquals(state, session.armPendingAfterContinuity(state))
            assertNull(session.pendingReason(session.coldLaunch(state)))
        }
    }
}
