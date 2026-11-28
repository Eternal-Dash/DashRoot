package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WizardMotionTest {

    @Test
    fun milestoneDetectionCoversOnlyMilestoneKeys() {
        listOf("DONE1", "DONE2", "RESTART1", "RESTART2", "COMPLETE").forEach { key ->
            assertTrue("$key 应判定为里程碑页", WizardMotion.isMilestone(key))
        }
        listOf("SELECT", "PREPARE1", "PREPARE2", "STAGE1", "STAGE2", "RUN1:0", "RUN2:2").forEach { key ->
            assertFalse("$key 不应判定为里程碑页", WizardMotion.isMilestone(key))
        }
    }

    @Test
    fun pageOrdinalStrictlyIncreasesAcrossFullTwoStageJourney() {
        val sequence = buildList {
            add(WizardMotion.pageOrdinal(Flow.HOME, 0))
            add(WizardMotion.pageOrdinal(Flow.SELECT, 0))
            add(WizardMotion.pageOrdinal(Flow.PREPARE1, 0))
            journeySteps(Flow.RUN1).indices.forEach { add(WizardMotion.pageOrdinal(Flow.RUN1, it)) }
            add(WizardMotion.pageOrdinal(Flow.DONE1, 0))
            add(WizardMotion.pageOrdinal(Flow.RESTART1, 0))
            add(WizardMotion.pageOrdinal(Flow.PREPARE2, 0))
            journeySteps(Flow.RUN2).indices.forEach { add(WizardMotion.pageOrdinal(Flow.RUN2, it)) }
            add(WizardMotion.pageOrdinal(Flow.DONE2, 0))
            add(WizardMotion.pageOrdinal(Flow.RESTART2, 0))
            add(WizardMotion.pageOrdinal(Flow.COMPLETE, 0))
        }
        for (i in 1 until sequence.size) {
            assertTrue(
                "页序应严格递增：index $i (${sequence[i - 1]} -> ${sequence[i]})",
                sequence[i] > sequence[i - 1],
            )
        }
    }

    @Test
    fun headerProgressStaysBoundedAndAdvancesMonotonically() {
        val run1Count = journeySteps(Flow.RUN1).size
        var previous = 0f
        for (step in 0 until run1Count) {
            val ready = WizardMotion.headerProgress(Flow.RUN1, step, run1Count, "READY", 0f)
            val mid = WizardMotion.headerProgress(Flow.RUN1, step, run1Count, "RUNNING", 0.5f)
            val done = WizardMotion.headerProgress(Flow.RUN1, step, run1Count, "DONE", 1f)
            assertTrue(ready in 0f..1f && mid in 0f..1f && done in 0f..1f)
            assertTrue("步骤 $step 内进度应递增", ready < mid && mid <= done)
            assertTrue("跨步骤进度不应倒退", ready >= previous - 0.001f)
            previous = done
        }

        listOf(Flow.DONE1, Flow.RESTART1, Flow.DONE2, Flow.RESTART2, Flow.COMPLETE).forEach { flow ->
            assertEquals(1f, WizardMotion.headerProgress(flow, 0, 6, "READY", 0f), 0.0001f)
        }
    }

    @Test
    fun tempRootPacedProgressLandsAt94PercentAt20SecondsAndHolds() {
        assertEquals(0f, WizardMotion.tempRootPacedProgress(-100L), 0.0001f)
        assertEquals(0f, WizardMotion.tempRootPacedProgress(0L), 0.0001f)

        var last = 0f
        for (ms in 1_000L..19_000L step 1_000L) {
            val value = WizardMotion.tempRootPacedProgress(ms)
            assertTrue("时间 ${ms}ms 处进度应严格递增且小于 0.94f", value > last && value < 0.94f)
            last = value
        }

        // 20 秒整必须精确停在 94%，超时后稳定卡在 94%
        assertEquals(0.94f, WizardMotion.tempRootPacedProgress(20_000L), 0.0001f)
        assertEquals(0.94f, WizardMotion.tempRootPacedProgress(25_000L), 0.0001f)
        assertEquals(0.94f, WizardMotion.tempRootPacedProgress(90_000L), 0.0001f)
    }
}
