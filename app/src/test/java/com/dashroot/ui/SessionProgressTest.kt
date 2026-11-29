package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话进度映射测试。
 *
 * 现场问题：旧映射把 "[spray] futex collisions found" 当成 0.78，且进度用 maxOf 单调取大，
 * 于是界面第 1 秒就跳到 78%，随后在 W1 的 15 轮重试里 40~55 秒不动 —— 看起来像"卡死"。
 * 新映射要求：W1 轮次驱动进度、整个 W1 区间压在 0.70 以下、未知行不改变进度。
 */
class SessionProgressTest {

    @Test
    fun w1AttemptsAdvanceMonotonicallyAndStayBelowHandoff() {
        var progress = 0f
        var previous = -1f
        for (round in 1..15) {
            progress = sessionProgressOf("W1: SELinux attempt $round/15", progress)
            assertTrue("第 $round 轮必须推进（或持平），实际 $progress", progress >= previous)
            previous = progress
        }
        assertTrue("W1 结束时应已越过起始段，实际 $progress", progress >= 0.12f)
        assertTrue("W1 未进入 handoff 前不得越过 0.70，实际 $progress", progress <= 0.70f)
    }

    @Test
    fun collisionSprayNoLongerJumpsToThreeQuarters() {
        val progress = sessionProgressOf("[spray] futex collisions found +621ms", 0f)
        assertTrue("碰撞行不能再跳到 0.78（旧缺陷），实际 $progress", progress <= 0.15f)
    }

    @Test
    fun retryLoopStaysMonotonicAcrossSprayAndRoute() {
        val lines = listOf(
            "prepare_kernel_page ok attempt=1",
            "[spray] futex collisions found +621ms",
            "pselect route done calls=1 success=1 status=0 clean=1/1 step=0 errno=0",
            "W1: SELinux attempt 1/15",
            "W1: SELinux attempt 12/15",
            "W1: SELinux attempt 15/15",
        )
        var progress = 0f
        val seen = ArrayList<Float>()
        for (line in lines) {
            progress = sessionProgressOf(line, progress)
            seen.add(progress)
        }
        assertEquals("进度必须单调不减：$seen", seen.sorted(), seen)
    }

    @Test
    fun unknownLineKeepsCurrentProgress() {
        assertEquals(0.33f, sessionProgressOf("something nobody mapped", 0.33f), 0.0001f)
    }

    @Test
    fun moduleLoadedReachesHandoffBand() {
        assertTrue(sessionProgressOf("[+] KernelSU module loaded", 0f) >= 0.95f)
        assertTrue(sessionProgressOf("KernelSU ready", 0f) >= 0.95f)
    }

    @Test
    fun rootObtainedSitsAboveTheW1Band() {
        val progress = sessionProgressOf("child is root", 0f)
        assertTrue("拿到 root 必须在 W1 区间之上，实际 $progress", progress > 0.70f)
    }
}
