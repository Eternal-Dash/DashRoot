package com.dashroot.ui

import org.junit.Assert.*
import org.junit.Test

class JourneyStepTest {
    private val phases = listOf(Flow.RUN1, Flow.RUN2)

    /**
     * 第一阶段必须先取临时 Root：后面的「授权给 DashRoot」与「提取分区」都要用 su。
     * 之前有一版把 PREPARATION 只留在第二阶段，导致没 root 就让用户去授权。
     */
    @Test fun stageOneTakesTempSessionBeforeAnyGrant() {
        assertEquals(
            listOf(JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
                JourneyStep.EXPORT, JourneyStep.RESIGN_IMAGE, JourneyStep.WRITE_FIRST),
            journeySteps(Flow.RUN1)
        )
        // 第二阶段不再向用户要授权：取到临时 Root 就直接进修补。
        assertEquals(listOf(JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE), journeySteps(Flow.RUN2).take(2))
        assertTrue(journeySteps(Flow.RUN2).none { it == JourneyStep.APP_GRANT })
        assertEquals(1, restoreStepIndex(Flow.RUN1, "PREPARATION", 1))

        // 没取到 Root 时，授权页与提取都会被挡回 PREPARATION。
        assertEquals(JourneyStep.PREPARATION, requiredEarlierStep(Flow.RUN1, JourneyStep.APP_GRANT, false, false))
        assertNull(requiredEarlierStep(Flow.RUN1, JourneyStep.APP_GRANT, true, false))
        assertEquals(JourneyStep.PREPARATION, requiredEarlierStep(Flow.RUN1, JourneyStep.EXPORT, false, false))
        assertEquals(JourneyStep.APP_GRANT, requiredEarlierStep(Flow.RUN1, JourneyStep.EXPORT, true, false))
        assertNull(requiredEarlierStep(Flow.RUN1, JourneyStep.EXPORT, true, true))
    }

    @Test fun legacyCheckpointsKeepTheOriginalLogicalPage() {
        val legacy = mapOf(
            Flow.RUN1 to listOf(JourneyStep.DEVICE, JourneyStep.APP_GRANT, JourneyStep.EXPORT, JourneyStep.WRITE_FIRST),
            Flow.RUN2 to listOf(JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE, JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL),
        )
        for ((phase, oldSteps) in legacy) {
            oldSteps.forEachIndexed { index, step ->
                assertEquals(step, journeySteps(phase)[restoreStepIndex(phase, null, index)])
            }
        }
    }

    @Test fun stableKeyWinsOverIndexAndUnknownKeyResetsSafely() {
        for (phase in phases) {
            val steps = journeySteps(phase)
            for (step in steps) assertEquals(step, steps[restoreStepIndex(phase, step.name, 99)])
            assertEquals(0, restoreStepIndex(phase, "OBSOLETE", 2))
            assertEquals(0, restoreStepIndex(phase, null, -1))
        }
    }

    @Test fun manualConfirmationIsRequiredBeforeTheGrantPageCanRun() {
        // 第二阶段没有授权页，但准备步骤仍然是前置条件。
        assertEquals(JourneyStep.PREPARATION, requiredEarlierStep(Flow.RUN2, JourneyStep.PREPARE_IMAGE, false, true))
        assertNull(requiredEarlierStep(Flow.RUN2, JourneyStep.PREPARE_IMAGE, true, false))
        assertFalse(JourneyStep.PREPARATION.needsAppGrant)
        assertFalse(JourneyStep.PREPARATION.needsStorage)
    }

    @Test fun protectedStepsRequireBothChecksInOrder() {
        for (step in journeySteps(Flow.RUN1).filter { it.needsAppGrant }) {
            assertEquals(JourneyStep.PREPARATION, requiredEarlierStep(Flow.RUN1, step, false, true))
            assertEquals(JourneyStep.APP_GRANT, requiredEarlierStep(Flow.RUN1, step, true, false))
            assertNull(requiredEarlierStep(Flow.RUN1, step, true, true))
            assertTrue(step.needsStorage)
        }
        assertTrue(JourneyStep.DEVICE.needsStorage)
        assertFalse(JourneyStep.APP_GRANT.needsStorage)
    }

    @Test fun singleStageSharesExportPrefixAndRequiresRootAndGrantOnRecovery() {
        val standard = journeySteps(Flow.RUN1, singleStage = false)
        val fastTrack = journeySteps(Flow.RUN1, singleStage = true)
        // 索引 0..3（设备检查→临时Root→授权→提取）必须完全一致，保证提取完成切换路径时索引零跳变。
        assertEquals(standard.take(4), fastTrack.take(4))
        assertEquals(
            listOf(JourneyStep.PREPARE_IMAGE, JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL),
            fastTrack.drop(4),
        )
        assertEquals(6, restoreStepIndex(Flow.RUN1, "WRITE_FINAL", 6, singleStage = true))
        for (step in fastTrack.drop(4)) {
            assertEquals(JourneyStep.PREPARATION, requiredEarlierStep(Flow.RUN1, step, false, true, singleStage = true))
            assertEquals(JourneyStep.APP_GRANT, requiredEarlierStep(Flow.RUN1, step, true, false, singleStage = true))
            assertNull(requiredEarlierStep(Flow.RUN1, step, true, true, singleStage = true))
        }
    }
}
