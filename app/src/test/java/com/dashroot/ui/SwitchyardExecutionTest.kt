package com.dashroot.ui

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchyardExecutionTest {

    private fun sampleEnv(
        blState: BootloaderLockState = BootloaderLockState.LOCKED_CONSISTENT,
        rootState: ContinuityRootState = ContinuityRootState.GRANTED,
        slot: BootSlot? = BootSlot.A,
    ) = SchemeSwitchEnvSnapshot(
        deviceName = "Lenovo Y700 四代",
        deviceModel = "TB322FC",
        systemLabel = "Android 16",
        kernelShort = "6.6.89-android15-8",
        kernelFull = "6.6.89-android15-8",
        kmiLabel = "android15-6.6",
        slot = slot,
        slotLabel = slot?.let { "${it.label} 槽" } ?: "未知",
        bootloader = BootloaderEvaluation(blState, "summary", emptyList()),
        rootState = rootState,
        rootActiveInKernel = rootState == ContinuityRootState.GRANTED,
        activeKind = ManagerKind.KERNELSU,
        activeKindConfirmed = true,
        activeInstalled = true,
        activeInspection = null,
        ksuInspection = null,
        novaInspection = null,
    )

    @Test
    fun `step failure blocks advancement until retry passes`() {
        var state = SwitchyardExecutionReducer.beginStepRun(SwitchyardExecutionReducer.reset(), "核验中")
        assertFalse(state.canAdvance)
        assertTrue(state.isBusy)
        assertEquals("核验环境中…", state.primaryButtonLabel)

        val (failPassed, failMsg) = SwitchyardExecutionReducer.evaluateStep1Env(
            sampleEnv(rootState = ContinuityRootState.NEEDS_AUTH),
        )
        assertFalse(failPassed)
        assertNotNull(failMsg)

        state = SwitchyardExecutionReducer.onStepFailed(state, failMsg!!)
        assertEquals(SwapStepRunStatus.FAILED, state.stepStatus)
        assertFalse(state.canAdvance)
        assertTrue(state.canRunCurrentStep)
        assertEquals("重新执行", state.primaryButtonLabel)

        // 失败状态下强行尝试推进必须被拦截
        val (unchanged, nextIdx) = SwitchyardExecutionReducer.beginAdvance(state)
        assertEquals(state, unchanged)
        assertNull(nextIdx)

        // 重试并通过
        state = SwitchyardExecutionReducer.beginStepRun(state)
        state = SwitchyardExecutionReducer.onStepPassed(state)
        assertTrue(state.canAdvance)
        assertEquals("进入步骤 02", state.primaryButtonLabel)
    }

    @Test
    fun `six steps require explicit run and pass on each station with step 2 install gate`() {
        var state = SwitchyardExecutionReducer.reset()

        // Step 01 -> pass -> Step 02
        state = SwitchyardExecutionReducer.onStepPassed(SwitchyardExecutionReducer.beginStepRun(state))
        val (toStep2, idx2) = SwitchyardExecutionReducer.beginAdvance(state)
        assertEquals(1, idx2)
        assertTrue(toStep2.transitioning)
        assertFalse(toStep2.canAdvance)
        assertFalse(toStep2.canRunCurrentStep)
        // 防连点拦截
        val (dupBlocked, dupIdx) = SwitchyardExecutionReducer.beginAdvance(toStep2)
        assertEquals(toStep2, dupBlocked)
        assertNull(dupIdx)

        state = SwitchyardExecutionReducer.finishTransition(toStep2)
        assertEquals(1, state.stepIndex)
        assertEquals(SwapStepRunStatus.READY, state.stepStatus)
        assertEquals("拉取并分析", state.primaryButtonLabel)

        // Step 02: waiting install gate blocks advance until install verified
        state = SwitchyardExecutionReducer.beginStepRun(state)
        state = SwitchyardExecutionReducer.onStepWaitingInstall(state)
        assertEquals(SwapStepRunStatus.WAITING_INSTALL, state.stepStatus)
        assertTrue(state.canOpenInstallDialog)
        assertFalse(state.canAdvance)
        assertEquals("安装目标管理器", state.primaryButtonLabel)

        // Install verified -> pass -> advance through Steps 03..06
        state = SwitchyardExecutionReducer.onStepPassed(state)
        assertTrue(state.canAdvance)
        for (expectedNext in 2..5) {
            val (advancing, nextIdx) = SwitchyardExecutionReducer.beginAdvance(state)
            assertEquals(expectedNext, nextIdx)
            state = SwitchyardExecutionReducer.finishTransition(advancing)
            assertEquals(SwapStepRunStatus.READY, state.stepStatus)
            assertFalse(state.canAdvance)
            state = SwitchyardExecutionReducer.onStepPassed(SwitchyardExecutionReducer.beginStepRun(state))
            assertTrue(state.canAdvance)
        }
        assertEquals("前往重启", state.primaryButtonLabel)

        val (doneState, doneNext) = SwitchyardExecutionReducer.beginAdvance(state)
        assertTrue(doneState.completed)
        assertNull(doneNext)
        assertEquals("重启设备", doneState.primaryButtonLabel)
    }

    @Test
    fun `step 1 rejects unlocked bootloader and missing slot`() {
        assertFalse(SwitchyardExecutionReducer.evaluateStep1Env(sampleEnv(blState = BootloaderLockState.UNLOCKED_CONFIRMED)).first)
        assertFalse(SwitchyardExecutionReducer.evaluateStep1Env(sampleEnv(slot = null)).first)
        assertTrue(SwitchyardExecutionReducer.evaluateStep1Env(sampleEnv()).first)
    }

    @Test
    fun `clock parkAt and advanceTo stop accurately at every station`() = runBlocking {
        val clock = SwitchyardClockState { false }
        clock.parkAt(0)
        assertEquals(SwitchyardGeometry.stops[0], clock.overall, 0.0001f)
        for (i in 1..5) {
            clock.advanceTo(i, 480f)
            assertEquals(SwitchyardGeometry.stops[i], clock.overall, 0.0001f)
        }
    }
}
