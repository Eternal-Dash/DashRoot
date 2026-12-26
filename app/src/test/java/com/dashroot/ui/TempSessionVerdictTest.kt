package com.dashroot.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 临时会话验收口径与每轮脚本日志隔离测试：
 * 锁死“退出码 137 / 未加载模块绝不误判成功”与“旧会话日志绝不污染新轮次”。
 */
class TempSessionVerdictTest {

    @Test
    fun sigkill137AfterChildIsRootMustFailAndPromptRetry() {
        val eval = TempSessionEvaluator.evaluate(
            transcript = "[route] creating waiter\nchild is root\nchild uid = 0\n",
            scriptLog = "",
            exit = 137,
            stopRequested = false,
        )
        assertTrue(eval.rootObtained)
        assertFalse(eval.moduleReported)
        assertFalse("退出码 137 且模块未加载绝不可误判成功", eval.confirmed)
        assertTrue(eval.message.contains("137"))
        assertTrue(eval.message.contains("重试"))
    }

    @Test
    fun rootObtainedWithModuleRefusedOrNotLoadedMustFail() {
        val cases = listOf(
            "[!] KernelSU module not loaded\n" to "未加载",
            "[!] ksud missing; cannot late-load\n" to "ksud",
            "[!] fixup failed; SELinux left permissive\n" to "SELinux",
            "[!] cannot parse KMI from uname -r\n" to "KMI",
        )
        for ((scriptLog, keyword) in cases) {
            val eval = TempSessionEvaluator.evaluate(
                transcript = "child is root\n",
                scriptLog = scriptLog,
                exit = 0,
                stopRequested = false,
            )
            assertTrue(eval.moduleRefused)
            assertFalse("scriptLog=$scriptLog 必须判失败", eval.confirmed)
            assertTrue("提示应包含 $keyword，实际：${eval.message}", eval.message.contains(keyword))
        }
    }

    @Test
    fun seccompFailureFromExploitTranscriptMustFail() {
        val eval = TempSessionEvaluator.evaluate(
            transcript = "child is root\ntemporary root ready; KernelSU module not loaded (W3 seccomp clear failed)\n",
            scriptLog = "",
            exit = 0,
            stopRequested = false,
        )
        assertTrue(eval.moduleRefused)
        assertFalse(eval.confirmed)
    }

    @Test
    fun moduleLoadedByScriptSucceedsOnNormalAndSettledExit() {
        for (exit in listOf(0, TempSessionEvaluator.SETTLED_EXIT)) {
            val eval = TempSessionEvaluator.evaluate(
                transcript = "child is root\n",
                scriptLog = "[*] late-load exit=0\n[+] KernelSU module loaded\n",
                exit = exit,
                stopRequested = false,
            )
            assertTrue("exit=$exit 且模块已加载应判成功", eval.confirmed)
            assertTrue(eval.moduleReported)
            assertFalse(eval.moduleRefused)
        }
    }

    @Test
    fun alreadyRootReportedByExploitMustBlockProceeding() {
        val eval = TempSessionEvaluator.evaluate(
            transcript = "KernelSU already has root; skipping exploit\n",
            scriptLog = "",
            exit = 0,
            stopRequested = false,
        )
        assertTrue(eval.alreadyRoot)
        assertFalse(eval.succeeded)
        assertFalse(eval.confirmed)
        assertTrue(eval.message.contains("更多"))

        val scriptAlreadyLoaded = TempSessionEvaluator.evaluate(
            transcript = "child is root\n",
            scriptLog = "kernelsu already loaded\n",
            exit = 0,
            stopRequested = false,
        )
        assertTrue(scriptAlreadyLoaded.alreadyRoot)
        assertFalse(scriptAlreadyLoaded.succeeded)
        assertFalse(scriptAlreadyLoaded.confirmed)

        val killed = TempSessionEvaluator.evaluate(
            transcript = "KernelSU already has root; skipping exploit\n",
            scriptLog = "",
            exit = 137,
            stopRequested = false,
        )
        assertFalse(killed.confirmed)
        assertFalse(killed.succeeded)
    }

    @Test
    fun userStopOrTimeoutBeforeModuleLoadedMustFail() {
        val stopped = TempSessionEvaluator.evaluate(
            transcript = "child is root\n",
            scriptLog = "",
            exit = TempSessionEvaluator.STOPPED_EXIT,
            stopRequested = true,
        )
        assertFalse(stopped.confirmed)
        assertTrue(stopped.message.contains("停止"))

        val timedOut = TempSessionEvaluator.evaluate(
            transcript = "child is root\n",
            scriptLog = "",
            exit = TempSessionEvaluator.TIMEOUT_EXIT,
            stopRequested = false,
        )
        assertFalse(timedOut.confirmed)
        assertTrue(timedOut.message.contains("2 分钟"))
    }

    /** 对照实验用：宽松口径会把 137 放行，严格口径不放行。 */
    @Test
    fun releasePolicyIsLooseButStrictPolicyStillRejects137() {
        val eval = TempSessionEvaluator.evaluate(
            transcript = "child is root\nchild uid = 0\n",
            scriptLog = "",
            exit = 137,
            stopRequested = false,
        )
        assertTrue("放行口径应放行（对照实验）", eval.succeeded)
        assertFalse("严格口径必须拒绝 137", eval.confirmed)
    }

    @Test
    fun perAttemptSessionLogFileIsolatesRunsAndAvoidsStaleCollision() {
        val dir = Files.createTempDirectory("dashroot-sessionlog").toFile()
        try {
            File(dir, "sess.log").writeText("[+] KernelSU module loaded\n")
            val first = TempSessionEvaluator.sessionLogFile(dir, "bdc0a20f-fa12-495b-b070-6e27118715c8")
            val second = TempSessionEvaluator.sessionLogFile(dir, "9911a20f-fa12-495b-b070-6e27118715c8")
            assertNotEquals("sess.log", first.name)
            assertNotEquals(first.name, second.name)
            assertFalse(first.exists())

            // 若同 ID 文件恰好已存在，自动避让生成不冲突的新文件名
            first.writeText("[+] KernelSU module loaded\n")
            val fallback = TempSessionEvaluator.sessionLogFile(dir, "bdc0a20f-fa12-495b-b070-6e27118715c8")
            assertNotEquals(first.name, fallback.name)
            assertFalse(fallback.exists())
        } finally {
            dir.deleteRecursively()
        }
    }
}
