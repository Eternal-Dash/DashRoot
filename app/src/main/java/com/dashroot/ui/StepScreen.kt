package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun BuildJourney(
    flow: Flow,
    device: DetectedDevice,
    manager: String,
    progress: Int,
    stepState: String,
    onManager: (String) -> Unit,
    onContinue: () -> Unit,
    onStartStage: () -> Unit,
    onPreviewStep: () -> Unit,
    onNextStep: () -> Unit,
    onExit: () -> Unit,
    onHome: () -> Unit,
    transitionActive: Boolean,
    operationMessage: String = "",
    taskSlot: String = "",
    onReboot: () -> Unit = {},
    finalRootState: String = "未验证",
    rootProgress: Float = 0f,
    singleStage: Boolean = false,
    kpmDecision: KpmDecision = KpmDecision.UNDECIDED,
    onKpmDecision: (KpmDecision) -> Unit = {},
    plannedBackendCode: String = "",
    needsShizuku: Boolean = false,
) {
    val kpmEnabled = kpmDecision == KpmDecision.ENABLED
    val order = journeySteps(flow, singleStage, kpmEnabled, needsShizuku)
    val step = progress.coerceIn(order.indices)
    val current = order[step]
    val stage = when (flow) {
        Flow.PREPARE1, Flow.RUN1, Flow.DONE1, Flow.RESTART1 -> 1
        Flow.PREPARE2, Flow.RUN2, Flow.DONE2, Flow.RESTART2 -> 2
        else -> null
    }
    val steps = remember(order, singleStage, manager, kpmEnabled) {
        order.map { it.description(singleStage, manager, kpmEnabled) }
    }
    val running = flow == Flow.RUN1 || flow == Flow.RUN2

    // 流程只往前走：取临时 Root、装模块和写分区期间隐藏「退出流程」入口，避免半途离开。
    val busyStep = (current == JourneyStep.PREPARATION || current == JourneyStep.KPM_MODULE ||
        current == JourneyStep.WRITE_FIRST || current == JourneyStep.WRITE_FINAL) && stepState == "RUNNING"
    val backLabel = when {
        busyStep -> null
        flow == Flow.COMPLETE -> null
        else -> "退出"
    }
    val primary = when (flow) {
        Flow.SELECT -> "继续"
        Flow.PREPARE1 -> if (singleStage) "开始构建" else "开始阶段"
        Flow.PREPARE2 -> "开始阶段"
        Flow.RUN1, Flow.RUN2 -> when (stepState) {
            "READY", "FAILED" -> when (current) {
                JourneyStep.PREPARATION -> "开始获取临时 Root"
                JourneyStep.SHIZUKU_ACTIVATE -> if (stepState == "FAILED") "重新开始配对" else "开始配对"
                JourneyStep.APP_GRANT -> "请求 Root 授权"
                JourneyStep.DEVICE -> "开始检查"
                JourneyStep.EXPORT -> "开始提取"
                JourneyStep.RESIGN_IMAGE -> "开始重签"
                JourneyStep.WRITE_FIRST -> "开始写入"
                JourneyStep.PREPARE_IMAGE -> "开始修补"
                JourneyStep.KPM_PREPARE -> when (kpmDecision) {
                    KpmDecision.UNDECIDED -> "请先选择是否开启 KPM"
                    KpmDecision.SKIPPED -> "跳过并继续"
                    KpmDecision.ENABLED -> if (stepState == "FAILED") "重试修补" else "确认并开始修补"
                }
                JourneyStep.KPM_RESIGN -> "开始链式重签"
                JourneyStep.KPM_MODULE -> "开始安装模块"
                JourneyStep.PROCESS_IMAGE -> "开始重签"
                JourneyStep.WRITE_FINAL -> "开始写入"
            }
            "WAIT_STORAGE" -> "等待文件授权"
            "BLOCKED" -> "当前不可用"
            "DONE" -> if (step == order.lastIndex) "完成本阶段" else "下一步"
            "WAIT_AUTH" -> "等待授权"
            else -> if (current == JourneyStep.SHIZUKU_ACTIVATE) "正在连接…" else "正在执行"
        }
        Flow.DONE1 -> "下一步：重启设备"
        Flow.DONE2 -> "下一步"
        Flow.RESTART1 -> "重启设备"
        Flow.RESTART2 -> "重启设备"
        Flow.COMPLETE -> "返回主页"
        Flow.HOME -> error("BuildJourney requires an active preview")
    }
    val action = when (flow) {
        Flow.PREPARE1, Flow.PREPARE2 -> onStartStage
        Flow.RUN1, Flow.RUN2 -> if (stepState == "DONE") onNextStep else onPreviewStep
        Flow.RESTART1, Flow.RESTART2 -> onReboot
        Flow.COMPLETE -> onHome
        else -> onContinue
    }
    val primaryBusy = running && stepState in setOf("RUNNING", "WAIT_AUTH", "WAIT_STORAGE")
    val kpmWaitingDecision = running && current == JourneyStep.KPM_PREPARE &&
        stepState in setOf("READY", "FAILED") && kpmDecision == KpmDecision.UNDECIDED
    val primaryEnabled = !kpmWaitingDecision &&
        (!running || stepState == "DONE" || stepState in setOf("READY", "FAILED"))
    val forwardCue = flow == Flow.SELECT || flow == Flow.DONE1 || flow == Flow.DONE2 ||
        (running && stepState == "DONE") ||
        (running && current == JourneyStep.KPM_PREPARE && stepState in setOf("READY", "FAILED") && kpmDecision == KpmDecision.SKIPPED)

    val headerProgress = WizardMotion.headerProgress(flow, step, order.size, stepState, rootProgress)
    val macroSnapshot = MacroStageSnapshot(
        flow = flow,
        stage = stage,
        singleStage = singleStage,
        manager = manager,
        kpmDecision = kpmDecision,
        steps = steps,
        order = order,
        stepIndex = step,
        currentStep = current,
        stepState = stepState,
        operationMessage = operationMessage,
        stepProgress = rootProgress,
        device = device,
        taskSlot = taskSlot,
        finalRootState = finalRootState,
        plannedBackendCode = plannedBackendCode,
        needsShizuku = needsShizuku,
    )

    val wirelessUi by WirelessAdbEngine.status.collectAsState()
    val showWirelessPairingScreen = running &&
        current == JourneyStep.SHIZUKU_ACTIVATE &&
        wirelessUi.pairingScreenOpen &&
        !wirelessUi.ready

    AnimatedContent(
        targetState = showWirelessPairingScreen,
        transitionSpec = {
            val reduced = !ValueAnimator.areAnimatorsEnabled()
            if (reduced) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
            } else {
                (fadeIn(tween(220, easing = WizardMotion.EnterEasing)) togetherWith
                    fadeOut(tween(180, easing = WizardMotion.ExitEasing)))
            }
        },
        modifier = Modifier.fillMaxSize(),
        label = "wireless-pairing-fullscreen-swap",
    ) { inPairingScreen ->
        if (inPairingScreen) {
            val hostCtx = androidx.compose.ui.platform.LocalContext.current
            WirelessAdbPairingScreen(
                plannedCode = plannedBackendCode,
                onBackToIntro = { WirelessAdbEngine.exitPairingScreen(hostCtx) },
            )
        } else {
    Column(Modifier.fillMaxSize()) {
        BuildHeader(
            flow = flow,
            stage = stage,
            singleStage = singleStage,
            step = if (running) step + 1 else null,
            total = order.size,
            progressFraction = headerProgress,
        )
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val split = maxWidth >= 730.dp && maxHeight >= 330.dp
            val horizontalPad = if (maxWidth >= 600.dp) 34.dp else 20.dp
            val macroKey = macroPageKey(flow)
            val macroOrdinal = WizardMotion.pageOrdinal(flow, 0)

            StepPage(
                pageKey = macroKey,
                ordinal = macroOrdinal,
                state = macroSnapshot,
                modifier = Modifier.fillMaxSize(),
            ) { snap ->
                when (snap.flow) {
                    Flow.RUN1, Flow.RUN2 -> {
                        val activeStage = snap.stage ?: 1
                        val snapKpmEnabled = snap.kpmDecision == KpmDecision.ENABLED
                        val cardSnap = StepCardSnapshot(
                            stage = activeStage,
                            singleStage = snap.singleStage,
                            kpmDecision = snap.kpmDecision,
                            stepIndex = snap.stepIndex,
                            totalSteps = snap.order.size,
                            step = snap.currentStep,
                            manager = snap.manager,
                            state = snap.stepState,
                            message = snap.operationMessage,
                            progress = snap.stepProgress,
                            device = snap.device,
                            taskSlot = snap.taskSlot,
                            plannedBackendCode = snap.plannedBackendCode,
                            needsShizuku = snap.needsShizuku,
                        )
                        if (split) {
                            // 平板横屏专属双栏工作台：左轨稳如磐石、右卡丝滑步进。
                            // 将右侧水平留白收进滚动容器内部，避免从右侧屏缘滑入的提示条在右缘被提前裁切。
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Row(
                                    Modifier
                                        .widthIn(max = 920.dp + horizontalPad * 2)
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                        .padding(start = horizontalPad),
                                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    StageStepperRail(
                                        flow = snap.flow,
                                        stage = activeStage,
                                        singleStage = snap.singleStage,
                                        kpmEnabled = snapKpmEnabled,
                                        needsShizuku = snap.needsShizuku,
                                        order = snap.order,
                                        currentStep = snap.currentStep,
                                        currentIndex = snap.stepIndex,
                                        stepState = snap.stepState,
                                        modifier = Modifier
                                            .weight(0.39f)
                                            .widthIn(max = 310.dp),
                                    )
                                    StepPage(
                                        pageKey = "${snap.flow.name}:${snap.currentStep.name}",
                                        ordinal = WizardMotion.pageOrdinal(snap.flow, snap.stepIndex),
                                        state = cardSnap,
                                        modifier = Modifier.weight(0.61f).fillMaxHeight(),
                                    ) { card ->
                                        Column(
                                            Modifier
                                                .fillMaxWidth()
                                                .verticalScroll(rememberScrollState())
                                                .padding(end = horizontalPad, top = 8.dp, bottom = 8.dp),
                                        ) {
                                            ActiveStepPane(
                                                card = card,
                                                onKpmDecision = onKpmDecision,
                                                onStartPairing = action,
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            // 竖屏 / 窄屏：滚动容器占满屏宽，水平留白与最大宽度放在内部，确保右缘滑入动效贯通屏边。
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                StepPage(
                                    pageKey = "${snap.flow.name}:${snap.currentStep.name}",
                                    ordinal = WizardMotion.pageOrdinal(snap.flow, snap.stepIndex),
                                    state = cardSnap,
                                    modifier = Modifier.fillMaxSize(),
                                ) { card ->
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState())
                                            .padding(horizontal = horizontalPad, vertical = 8.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                                            ActiveStepPane(
                                                card = card,
                                                onKpmDecision = onKpmDecision,
                                                onStartPairing = action,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        Column(
                            Modifier
                                .widthIn(max = 920.dp)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = horizontalPad, vertical = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            when (snap.flow) {
                                Flow.SELECT -> ManagerSelection(snap.manager, onManager, split)
                                Flow.PREPARE1, Flow.PREPARE2 -> StagePreparation(
                                    stage = snap.stage ?: 1,
                                    singleStage = snap.singleStage,
                                    manager = snap.manager,
                                    steps = snap.steps,
                                    split = split,
                                )
                                Flow.DONE1, Flow.DONE2 -> StageSummary(snap.stage ?: 1, snap.singleStage)
                                Flow.RESTART1, Flow.RESTART2 -> RestartPage(
                                    stage = snap.stage ?: 1,
                                    singleStage = snap.singleStage,
                                    manager = snap.manager,
                                    kpmEnabled = snap.kpmDecision == KpmDecision.ENABLED,
                                )
                                Flow.COMPLETE -> FinalSummary(
                                    device = snap.device,
                                    manager = snap.manager,
                                    rootState = snap.finalRootState,
                                    singleStage = snap.singleStage,
                                    kpmEnabled = snap.kpmDecision == KpmDecision.ENABLED,
                                )
                                Flow.RUN1, Flow.RUN2, Flow.HOME -> Unit
                            }
                        }
                    }
                }
            }
        }
        WizardActionBar(
            backLabel = backLabel,
            onBack = onExit,
            backEnabled = !primaryBusy,
            nextLabel = primary,
            onNext = action,
            nextEnabled = primaryEnabled,
            acceptTaps = !transitionActive,
            busy = primaryBusy,
            forwardCue = forwardCue,
        )
    }
        }
    }
}

@Composable
private fun ActiveStepPane(
    card: StepCardSnapshot,
    onKpmDecision: (KpmDecision) -> Unit = {},
    onStartPairing: () -> Unit = {},
) {
    when (card.step) {
        JourneyStep.SHIZUKU_ACTIVATE -> WirelessAdbStepPage(
            stepNumber = card.stepIndex + 1,
            totalSteps = card.totalSteps,
            state = card.state,
            message = card.message,
            plannedCode = card.plannedBackendCode,
            onRetryStartPairing = onStartPairing,
        )
        JourneyStep.PREPARATION -> TempSessionPage(
            manager = card.manager,
            stage = card.stage,
            state = card.state,
            message = card.message,
            progress = card.progress,
            stepNumber = card.stepIndex + 1,
            totalSteps = card.totalSteps,
            taskSlot = card.taskSlot,
            plannedCode = card.plannedBackendCode,
            needsShizuku = card.needsShizuku,
        )
        JourneyStep.KPM_PREPARE -> KpmPreparePane(card, onKpmDecision)
        else -> ActualStep(card)
    }
}
