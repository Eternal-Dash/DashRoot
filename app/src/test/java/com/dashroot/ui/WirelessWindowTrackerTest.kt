package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WirelessWindowTrackerTest {

    @Test
    fun stopShortlyAfterAdjacentLaunchWithoutMultiWindowMarksCoveredFullscreen() {
        val rec = AdjacentLaunchRecord(
            sessionId = 7L,
            requestedAtElapsedMs = 10_000L,
            wasMultiWindowBefore = false,
            widthBeforePx = 3040,
            heightBeforePx = 1904,
        )
        val outcome = evaluateStopAfterAdjacentLaunch(
            record = rec,
            nowElapsedMs = 10_650L,
            isChangingConfigurations = false,
            isInMultiWindowNow = false,
            isInteractive = true,
            isKeyguardLocked = false,
        )
        assertEquals(AdjacentLaunchOutcome.COVERED_FULLSCREEN, outcome)
    }

    @Test
    fun configChangeOrLockScreenOrTimeoutNeverFalseTriggersCover() {
        val rec = AdjacentLaunchRecord(
            sessionId = 8L,
            requestedAtElapsedMs = 20_000L,
            wasMultiWindowBefore = false,
            widthBeforePx = 3040,
            heightBeforePx = 1904,
        )
        // 旋转/配置变更重建
        assertEquals(
            AdjacentLaunchOutcome.PENDING,
            evaluateStopAfterAdjacentLaunch(
                record = rec,
                nowElapsedMs = 20_300L,
                isChangingConfigurations = true,
                isInMultiWindowNow = false,
                isInteractive = true,
                isKeyguardLocked = false,
            ),
        )
        // 息屏或锁屏
        assertEquals(
            AdjacentLaunchOutcome.PENDING,
            evaluateStopAfterAdjacentLaunch(
                record = rec,
                nowElapsedMs = 20_300L,
                isChangingConfigurations = false,
                isInMultiWindowNow = false,
                isInteractive = false,
                isKeyguardLocked = false,
            ),
        )
        assertEquals(
            AdjacentLaunchOutcome.PENDING,
            evaluateStopAfterAdjacentLaunch(
                record = rec,
                nowElapsedMs = 20_300L,
                isChangingConfigurations = false,
                isInMultiWindowNow = false,
                isInteractive = true,
                isKeyguardLocked = true,
            ),
        )
        // 超过观察窗口期（用户早已在设置或按 Home 离开）
        assertEquals(
            AdjacentLaunchOutcome.NONE,
            evaluateStopAfterAdjacentLaunch(
                record = rec,
                nowElapsedMs = 20_000L + WirelessWindowTracker.ADJACENT_OBSERVE_WINDOW_MS + 500L,
                isChangingConfigurations = false,
                isInMultiWindowNow = false,
                isInteractive = true,
                isKeyguardLocked = false,
            ),
        )
        // 没有发过相邻跳转记录（例如跳「关于本机」或「通知设置」）
        assertEquals(
            AdjacentLaunchOutcome.NONE,
            evaluateStopAfterAdjacentLaunch(
                record = null,
                nowElapsedMs = 20_300L,
                isChangingConfigurations = false,
                isInMultiWindowNow = false,
                isInteractive = true,
                isKeyguardLocked = false,
            ),
        )
    }

    @Test
    fun multiWindowVisibleOnStopReportsStayedVisibleAndCompactWindowWorks() {
        val rec = AdjacentLaunchRecord(
            sessionId = 9L,
            requestedAtElapsedMs = 30_000L,
            wasMultiWindowBefore = false,
            widthBeforePx = 3040,
            heightBeforePx = 1904,
        )
        assertEquals(
            AdjacentLaunchOutcome.STAYED_VISIBLE,
            evaluateStopAfterAdjacentLaunch(
                record = rec,
                nowElapsedMs = 30_400L,
                isChangingConfigurations = false,
                isInMultiWindowNow = true,
                isInteractive = true,
                isKeyguardLocked = false,
            ),
        )

        val full = HostWindowSnapshot(
            inMultiWindow = false,
            windowWidthPx = 3040,
            windowHeightPx = 1904,
            maxWidthPx = 3040,
            maxHeightPx = 1904,
        )
        assertFalse(full.isCompactWindow)

        val freeform = full.copy(inMultiWindow = true, windowWidthPx = 980, windowHeightPx = 1280)
        assertTrue(freeform.isCompactWindow)
    }

    @Test
    fun transientHyperOsSplitBounceThenStopStillDetectsCover() {
        // 复现 HyperOS 4 真实时序：发起相邻启动 30ms 后先被短暂拉进 MULTI_WINDOW(6)，
        // 125ms 后因设置不支持分屏踢回 FULLSCREEN(1)，380ms 后触发 onStop()。
        val rec = AdjacentLaunchRecord(
            sessionId = 12L,
            requestedAtElapsedMs = 50_000L,
            wasMultiWindowBefore = false,
            widthBeforePx = 3040,
            heightBeforePx = 1904,
        )
        val afterBounceStop = evaluateStopAfterAdjacentLaunch(
            record = rec,
            nowElapsedMs = 50_380L,
            isChangingConfigurations = false,
            isInMultiWindowNow = false,
            isInteractive = true,
            isKeyguardLocked = false,
        )
        assertEquals(AdjacentLaunchOutcome.COVERED_FULLSCREEN, afterBounceStop)
    }
}
