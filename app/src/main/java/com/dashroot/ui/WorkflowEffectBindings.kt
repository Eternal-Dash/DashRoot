package com.dashroot.ui

import android.os.Build
import androidx.compose.runtime.*

internal fun shouldShowSingleStageNotice(
    wasSingle: Boolean,
    verifiedSingle: Boolean,
    attemptId: String,
    expectedAttemptId: String,
    acknowledgedAttemptId: String,
): Boolean = !wasSingle && verifiedSingle && attemptId.isNotBlank() &&
    attemptId == expectedAttemptId && attemptId != acknowledgedAttemptId

internal data class SingleStageTransition(
    val singleStage: Boolean,
    val pendingAttempt: String,
    val revertedToTwoStages: Boolean,
)

/** 只响应本轮提取。重复对账保留尚未确认的提示，单阶段历史检查点本身不产生提示。 */
internal fun evaluateSingleStageTransition(
    wasSingle: Boolean,
    verifiedSingle: Boolean,
    attemptId: String,
    expectedAttemptId: String,
    acknowledgedAttemptId: String,
    pendingAttemptId: String,
): SingleStageTransition {
    if (attemptId.isBlank() || attemptId != expectedAttemptId) {
        return SingleStageTransition(wasSingle, pendingAttemptId, revertedToTwoStages = false)
    }
    val showNotice = shouldShowSingleStageNotice(
        wasSingle, verifiedSingle, attemptId, expectedAttemptId, acknowledgedAttemptId,
    )
    val pending = when {
        showNotice -> attemptId
        verifiedSingle && pendingAttemptId == attemptId && attemptId != acknowledgedAttemptId -> pendingAttemptId
        else -> ""
    }
    return SingleStageTransition(verifiedSingle, pending, revertedToTwoStages = wasSingle && !verifiedSingle)
}

/** 实时观察和两处重建对账均在匹配到成功的提取任务后调用。 */
internal fun FlowGates.applySuccessfulExport(run: BackupRun, zuxosVersion: String?): SingleStageTransition {
    val transition = evaluateSingleStageTransition(
        wasSingle = singleStage,
        verifiedSingle = BuildRoutePolicy.isSingleStageAllowed(run.fastTrackAosp, zuxosVersion, Build.VERSION.RELEASE),
        attemptId = run.taskId,
        expectedAttemptId = backupAttempt,
        acknowledgedAttemptId = fastTrackAcknowledgedAttempt,
        pendingAttemptId = fastTrackPendingAttempt,
    )
    singleStage = transition.singleStage
    fastTrackNote = run.trustSummary
    fastTrackPendingAttempt = transition.pendingAttempt
    return transition
}

@Composable
internal fun KpmStepObserver(
    initialized: Boolean,
    hasRecovery: Boolean,
    currentStep: JourneyStep?,
    stepState: String,
    gates: FlowGates,
    onMessage: (String) -> Unit,
    onState: (String) -> Unit,
) {
    val patchRun by KpmPatchWorker.status.collectAsState()
    val resignRun by KpmResignWorker.status.collectAsState()
    val moduleRun by KpmModuleWorker.status.collectAsState()

    LaunchedEffect(patchRun.running, resignRun.running, moduleRun.running) {
        gates.kpmRunning = patchRun.running || resignRun.running || moduleRun.running
    }
    LaunchedEffect(patchRun, gates.kpmPatchAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_PREPARE &&
            patchRun.taskId == gates.kpmPatchAttempt && gates.kpmPatchAttempt.isNotBlank()
        ) {
            gates.kpmProgress = patchRun.progress
            onMessage(patchRun.message)
            if (stepState == "RUNNING" && !patchRun.running) {
                onState(if (patchRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
    LaunchedEffect(resignRun, gates.kpmResignAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_RESIGN &&
            resignRun.taskId == gates.kpmResignAttempt && gates.kpmResignAttempt.isNotBlank()
        ) {
            gates.kpmProgress = resignRun.progress
            onMessage(resignRun.message)
            if (stepState == "RUNNING" && !resignRun.running) {
                onState(if (resignRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
    LaunchedEffect(moduleRun, gates.kpmModuleAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_MODULE &&
            moduleRun.taskId == gates.kpmModuleAttempt && gates.kpmModuleAttempt.isNotBlank()
        ) {
            gates.kpmProgress = moduleRun.progress
            onMessage(moduleRun.message)
            if (stepState == "RUNNING" && !moduleRun.running) {
                onState(if (moduleRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
}
