package com.dashroot.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 重启门禁的纯判定：只有"开机计数没有前进"才拦住下一次尝试。
 *
 * 依据：现场那次开机 W1 累计 58 次 0 命中，重启后一次通过；重启唯一改变的是
 * KASLR slide 与内核堆布局，所以在同一次开机内重试没有意义。
 */
class RootAttemptEpochTest {

    @Test
    fun sameBootAfterFailureMustRequireReboot() {
        assertTrue(needsReboot(lastFailedBootCount = 42, currentBootCount = 42))
    }

    @Test
    fun bootCountGoingBackwardsStillRequiresReboot() {
        assertTrue(needsReboot(lastFailedBootCount = 42, currentBootCount = 41))
    }

    @Test
    fun advancedBootCountMeansTheUserReallyRebooted() {
        assertFalse(needsReboot(lastFailedBootCount = 42, currentBootCount = 43))
    }

    @Test
    fun noRecordedFailureNeverBlocksTheFirstAttempt() {
        assertFalse(needsReboot(lastFailedBootCount = -1, currentBootCount = 43))
    }

    @Test
    fun unknownBootCountDoesNotBlock() {
        assertFalse(needsReboot(lastFailedBootCount = 42, currentBootCount = -1))
    }

    @Test
    fun onlyLayoutAndKillFailuresJustifyAskingForAReboot() {
        assertTrue(rebootWorthy(SessionFailure.W1_WRITE_FAILED))
        assertTrue(rebootWorthy(SessionFailure.KILLED))
        assertFalse(rebootWorthy(SessionFailure.TIMEOUT))
        assertFalse(rebootWorthy(SessionFailure.MODULE_BLOCKED))
        assertFalse(rebootWorthy(SessionFailure.MODULE_NOT_LOADED))
        assertFalse(rebootWorthy(SessionFailure.STOPPED))
        assertFalse(rebootWorthy(SessionFailure.NONE))
    }
}
