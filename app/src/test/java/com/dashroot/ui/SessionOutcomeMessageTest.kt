package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 会话结论文案测试。
 *
 * 用户看到的必须是"下一步做什么"，而不是只有"失败了"：
 * 布局类失败要明确说"重启设备后再试"，自动重试过要说明次数，其它失败不许乱建议重启。
 */
class SessionOutcomeMessageTest {

    @Test
    fun layoutFailureTellsTheUserToReboot() {
        val text = sessionOutcomeMessage(
            base = "临时会话未成功：执行组件退出码 1，请查看日志确认失败阶段。",
            failure = SessionFailure.W1_WRITE_FAILED,
            attempts = 1,
            requireReboot = true,
        )
        assertTrue("必须给出重启指引，实际：$text", text.contains("重启"))
        assertTrue("必须保留原始结论，实际：$text", text.contains("执行组件退出码 1"))
    }

    @Test
    fun retriedRunReportsAttemptCount() {
        val text = sessionOutcomeMessage(
            base = "已取得高权限会话，但 KernelSU 模块未加载。",
            failure = SessionFailure.KILLED,
            attempts = 2,
            requireReboot = true,
        )
        assertTrue("必须报告尝试次数，实际：$text", text.contains("2"))
        assertTrue("必须给出重启指引，实际：$text", text.contains("重启"))
    }

    @Test
    fun managerSideFailureNeverSuggestsReboot() {
        val text = sessionOutcomeMessage(
            base = "已取得高权限会话，但没找到可用 ksud。",
            failure = SessionFailure.MODULE_BLOCKED,
            attempts = 1,
            requireReboot = false,
        )
        assertEquals("已取得高权限会话，但没找到可用 ksud。", text)
    }
}
