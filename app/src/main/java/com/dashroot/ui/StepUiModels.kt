package com.dashroot.ui

internal data class PreviewStep(val title: String, val summary: String, val details: String)

internal data class MacroStageSnapshot(
    val flow: Flow,
    val stage: Int?,
    val singleStage: Boolean,
    val manager: String,
    val kpmDecision: KpmDecision,
    val steps: List<PreviewStep>,
    val order: List<JourneyStep>,
    val stepIndex: Int,
    val currentStep: JourneyStep,
    val stepState: String,
    val operationMessage: String,
    val stepProgress: Float,
    val device: DetectedDevice,
    val taskSlot: String,
    val finalRootState: String,
    val plannedBackendCode: String = "",
    val needsShizuku: Boolean = false,
)

internal data class StepCardSnapshot(
    val stage: Int,
    val singleStage: Boolean,
    val kpmDecision: KpmDecision,
    val stepIndex: Int,
    val totalSteps: Int,
    val step: JourneyStep,
    val manager: String,
    val state: String,
    val message: String,
    val progress: Float,
    val device: DetectedDevice,
    val taskSlot: String,
    val plannedBackendCode: String = "",
    val needsShizuku: Boolean = false,
)
