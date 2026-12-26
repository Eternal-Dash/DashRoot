package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SingleStageNoticeTest {
    private val attempt = "export-1"

    private fun FlowGates.reconcile(
        id: String = backupAttempt,
        verified: Boolean = true,
    ) = evaluateSingleStageTransition(
        wasSingle = singleStage,
        verifiedSingle = verified,
        attemptId = id,
        expectedAttemptId = backupAttempt,
        acknowledgedAttemptId = fastTrackAcknowledgedAttempt,
        pendingAttemptId = fastTrackPendingAttempt,
    )

    @Test fun onlyANewVerifiedTransitionForTheExpectedAttemptTriggersANotice() {
        assertTrue(shouldShowSingleStageNotice(false, true, attempt, attempt, "older"))
        assertFalse(shouldShowSingleStageNotice(true, true, attempt, attempt, ""))
        assertFalse(shouldShowSingleStageNotice(false, false, attempt, attempt, ""))
        assertFalse(shouldShowSingleStageNotice(false, true, " ", " ", ""))
        assertFalse(shouldShowSingleStageNotice(false, true, "stale", attempt, ""))
        assertFalse(shouldShowSingleStageNotice(false, true, attempt, attempt, attempt))
    }

    @Test fun duplicateCompletionAndRotationKeepTheSamePendingNotice() {
        val gates = FlowGates().apply { backupAttempt = attempt }
        val first = gates.reconcile()
        assertTrue(first.singleStage)
        assertEquals(attempt, first.pendingAttempt)
        gates.singleStage = first.singleStage
        gates.fastTrackPendingAttempt = first.pendingAttempt
        assertEquals(first, gates.reconcile())

        val rotated = requireNotNull(FlowGates.Saver.restore(gates.savedFields()))
        assertEquals(first, rotated.reconcile())
        assertEquals(first, rotated.reconcile(id = "stale", verified = false))
    }

    @Test fun acknowledgementSurvivesRotationAndAnOlderTwoStageCheckpoint() {
        val acknowledged = FlowGates().apply {
            backupAttempt = attempt
            singleStage = true
            fastTrackAcknowledgedAttempt = attempt
        }
        val rotated = requireNotNull(FlowGates.Saver.restore(acknowledged.savedFields()))
        assertEquals("", rotated.reconcile().pendingAttempt)
        rotated.singleStage = false
        val replay = rotated.reconcile()
        assertTrue(replay.singleStage)
        assertEquals("", replay.pendingAttempt)
    }

    @Test fun aHistoricalSingleStageCheckpointDoesNotCreateANotice() {
        val gates = FlowGates().apply {
            backupAttempt = attempt
            singleStage = true
        }
        assertEquals("", gates.reconcile().pendingAttempt)
        gates.singleStage = false
        assertEquals("", gates.reconcile(id = "old-export").pendingAttempt)
        assertEquals("", gates.reconcile(id = "").pendingAttempt)
    }

    @Test fun fallbackClearsPendingAndKeepsTheExistingTwoStageWarning() {
        val gates = FlowGates().apply {
            backupAttempt = attempt
            singleStage = true
            fastTrackPendingAttempt = attempt
        }
        val fallback = gates.reconcile(verified = false)
        assertFalse(fallback.singleStage)
        assertTrue(fallback.revertedToTwoStages)
        assertEquals("", fallback.pendingAttempt)
    }

    @Test fun resetClearsPendingAndAcknowledgedAttemptsAndAllowsANewNotice() {
        val gates = FlowGates().apply {
            backupAttempt = attempt
            singleStage = true
            fastTrackPendingAttempt = attempt
            fastTrackAcknowledgedAttempt = "older"
        }
        gates.clearAll()
        assertEquals("", gates.fastTrackPendingAttempt)
        assertEquals("", gates.fastTrackAcknowledgedAttempt)
        assertEquals("", gates.reconcile(id = attempt).pendingAttempt)
        gates.backupAttempt = "export-2"
        assertEquals("export-2", gates.reconcile().pendingAttempt)
    }
}
