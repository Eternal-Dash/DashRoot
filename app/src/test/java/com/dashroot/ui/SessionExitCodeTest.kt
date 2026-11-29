package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 退出码归一化测试。
 *
 * 现场缺陷：`execStreaming` 在超时分支先 `destroyForcibly()` 再读 `exitValue()`，
 * 此时进程已死（SIGKILL），读到的永远是 137，于是"我们自己的超时"被记成"被系统杀"，
 * 还会触发"137 自动重试"的路径。归一化后：超时必须报 124。
 */
class SessionExitCodeTest {

    @Test
    fun ourOwnDeadlineReports124EvenWhenRawExitIs137() {
        assertEquals(
            TempSessionEvaluator.TIMEOUT_EXIT,
            sessionExitCode(stopRequested = false, settledEarly = false, timedOut = true, rawExit = 137),
        )
    }

    @Test
    fun naturalExitKeepsItsRawCode() {
        assertEquals(137, sessionExitCode(false, settledEarly = false, timedOut = false, rawExit = 137))
        assertEquals(1, sessionExitCode(false, settledEarly = false, timedOut = false, rawExit = 1))
        assertEquals(0, sessionExitCode(false, settledEarly = false, timedOut = false, rawExit = 0))
    }

    @Test
    fun userStopReports125() {
        assertEquals(
            TempSessionEvaluator.STOPPED_EXIT,
            sessionExitCode(stopRequested = true, settledEarly = false, timedOut = true, rawExit = 137),
        )
    }

    @Test
    fun settledScriptReports126() {
        assertEquals(
            TempSessionEvaluator.SETTLED_EXIT,
            sessionExitCode(stopRequested = false, settledEarly = true, timedOut = false, rawExit = 0),
        )
    }
}
