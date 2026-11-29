package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 临时会话失败分型与"同一次开机要不要再赌"的策略测试。
 *
 * 背景（2026-11-29 现场日志 6 条记录）：
 *  - 退出码 137 不一定等于"被系统杀"，也可能是我们自己的 120s 超时（destroyForcibly 后读到 137）；
 *  - exit 1 + "Write 1 failed" 是 W1 写没落地、15 轮全灭后**自行放弃**，不是被杀；
 *  - 同一次开机重试 58 次 0 命中，因此 W1 写失败不允许在同一次开机内重试。
 */
class SessionFailurePolicyTest {

    @Test
    fun w1WriteFailureIsClassifiedAsLayoutFailure() {
        val failure = classifySessionFailure(
            transcript = "W1: SELinux attempt 15/15\n[-] Write 1 failed\n",
            scriptLog = "",
            exit = 1,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.W1_WRITE_FAILED, failure)
    }

    @Test
    fun externalKillWithoutDeadlineIsKilled() {
        val failure = classifySessionFailure(
            transcript = "[spray] futex collisions found +621ms\nW1: SELinux attempt 7/15\n",
            scriptLog = "",
            exit = 137,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.KILLED, failure)
    }

    @Test
    fun ourOwnDeadlineIsTimeoutEvenWhenExitCodeReads137() {
        // 这是我们自己的 bug：先 destroyForcibly 再读 exitValue，拿到 137，124 分支不可达。
        val failure = classifySessionFailure(
            transcript = "[route] creating waiter/owner/consumer\n",
            scriptLog = "",
            exit = 137,
            timedOut = true,
            stopRequested = false,
        )
        assertEquals(SessionFailure.TIMEOUT, failure)
    }

    @Test
    fun userStopWinsOverDeadlineAndExitCode() {
        val failure = classifySessionFailure(
            transcript = "child is root\n",
            scriptLog = "",
            exit = 125,
            timedOut = true,
            stopRequested = true,
        )
        assertEquals(SessionFailure.STOPPED, failure)
    }

    @Test
    fun moduleLoadedEvidenceIsNotAFailure() {
        val failure = classifySessionFailure(
            transcript = "child is root\nKernelSU ready\n",
            scriptLog = "[+] KernelSU module loaded\n",
            exit = 0,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.NONE, failure)
    }

    @Test
    fun alreadyRootOnCleanExitIsNotAFailure() {
        val failure = classifySessionFailure(
            transcript = "KernelSU already has root; skipping exploit\n",
            scriptLog = "",
            exit = 0,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.ALREADY_ROOT, failure)
    }

    @Test
    fun managerSideBlockIsClassifiedSeparatelyFromKernelLayout() {
        val failure = classifySessionFailure(
            transcript = "child is root\n",
            scriptLog = "[!] ksud missing; cannot late-load\n",
            exit = 0,
            timedOut = false,
            stopRequested = false,
        )
        assertEquals(SessionFailure.MODULE_BLOCKED, failure)
    }

    @Test
    fun w1WriteFailureNeverRetriesOnTheSameBoot() {
        assertEquals(
            RetryAction.STOP_AND_REQUIRE_REBOOT,
            nextRetryAction(SessionFailure.W1_WRITE_FAILED, attemptsDone = 1),
        )
    }

    @Test
    fun killGetsExactlyOneRetryThenRequiresReboot() {
        assertEquals(RetryAction.RETRY, nextRetryAction(SessionFailure.KILLED, attemptsDone = 1))
        assertEquals(
            RetryAction.STOP_AND_REQUIRE_REBOOT,
            nextRetryAction(SessionFailure.KILLED, attemptsDone = 2),
        )
    }

    @Test
    fun timeoutGetsOneRetryThenStopsWithoutAskingForReboot() {
        assertEquals(RetryAction.RETRY, nextRetryAction(SessionFailure.TIMEOUT, attemptsDone = 1))
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.TIMEOUT, attemptsDone = 2))
    }

    @Test
    fun managerSideProblemsNeverAskForAReboot() {
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.MODULE_BLOCKED, attemptsDone = 1))
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.MODULE_NOT_LOADED, attemptsDone = 1))
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.STOPPED, attemptsDone = 1))
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.NONE, attemptsDone = 1))
        assertEquals(RetryAction.STOP, nextRetryAction(SessionFailure.ALREADY_ROOT, attemptsDone = 1))
    }
}
