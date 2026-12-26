package com.dashroot.ui

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Test

internal fun FlowGates.savedFields(): List<*> = with(FlowGates.Saver) {
    SaverScope { true }.save(this@savedFields) as List<*>
}

class FlowGatesSaverTest {
    // 固定旧版本的实际排列，避免保存与恢复同时调换下标却仍能往返通过。
    private val legacy = listOf(
        true, "trust", "backup", "root", "resign", "write", "patch", "final", "writeFinal",
        true, false, "ENABLED", "kpmPatch", "kpmResign", "kpmModule", "98260", true, false,
    )

    @Test fun allTwentyFieldsRoundTripAtTheirOriginalIndices() {
        val gates = FlowGates().apply {
            singleStage = true
            fastTrackNote = "trust"
            backupAttempt = "backup"
            rootAttempt = "root"
            resignAttempt = "resign"
            writeAttempt = "write"
            patchAttempt = "patch"
            finalAttempt = "final"
            writeFinalAttempt = "writeFinal"
            rebootConfirm = true
            managerGate = false
            kpmDecision = KpmDecision.ENABLED
            kpmPatchAttempt = "kpmPatch"
            kpmResignAttempt = "kpmResign"
            kpmModuleAttempt = "kpmModule"
            plannedBackendCode = "98260"
            needsShizuku = true
            shizukuReady = false
            fastTrackPendingAttempt = "backup"
            fastTrackAcknowledgedAttempt = "previous"
        }
        val saved = gates.savedFields()
        assertEquals(20, saved.size)
        assertEquals(legacy + listOf("backup", "previous"), saved)
        val restored = requireNotNull(FlowGates.Saver.restore(saved))
        assertEquals(saved, restored.savedFields())
        assertEquals("backup", restored.fastTrackPendingAttempt)
        assertEquals("previous", restored.fastTrackAcknowledgedAttempt)
    }

    @Test fun previousEighteenFieldsRestoreWithoutCreatingANotice() {
        val restored = requireNotNull(FlowGates.Saver.restore(legacy))
        assertEquals(legacy, restored.savedFields().take(18))
        assertEquals("", restored.fastTrackPendingAttempt)
        assertEquals("", restored.fastTrackAcknowledgedAttempt)
    }
}
