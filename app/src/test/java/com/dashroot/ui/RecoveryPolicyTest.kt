package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryPolicyTest {
    @Test fun rotationDoesNotReportProcessDeath() {
        assertEquals(RecoveryDecision.NONE, recoveryDecision(true, false, "process-a", "process-a"))
    }

    @Test fun newProcessReportsAnUnfinishedSession() {
        assertEquals(RecoveryDecision.REPORT_INTERRUPTED, recoveryDecision(true, false, "process-a", "process-b"))
    }

    @Test fun pendingRecoverySurvivesAnotherRestartWithoutDuplicateLog() {
        assertEquals(RecoveryDecision.SHOW_PENDING, recoveryDecision(false, true, "process-a", "process-b"))
        assertEquals(RecoveryDecision.SHOW_PENDING, recoveryDecision(true, true, "process-a", "process-b"))
    }

    @Test fun cleanExitDoesNotResumeACompletedWorkflow() {
        assertEquals(RecoveryDecision.NONE, recoveryDecision(false, false, "process-a", "process-b"))
    }
}
