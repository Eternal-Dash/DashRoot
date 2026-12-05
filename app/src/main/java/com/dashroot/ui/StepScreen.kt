package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class PreviewStep(val title: String, val summary: String, val details: String)

private fun JourneyStep.description(singleStage: Boolean = false, managerName: String = "KernelSU"): PreviewStep = when (this) {
    JourneyStep.DEVICE -> PreviewStep(title, "核对本机和运行槽", "检查设备信息并准备工作目录。")
    JourneyStep.PREPARATION -> PreviewStep(title, "等待本阶段的 Root 环境就绪", "已有环境可在 $managerName 中确认。")
    JourneyStep.APP_GRANT -> PreviewStep(title, "向本应用授予权限", "通过 $managerName 核实 DashRoot 的实际授权。")
    JourneyStep.EXPORT -> PreviewStep(title, "准备后续步骤的输入", "从当前运行槽提取六个分区镜像并校验，作为后续重签与修补的输入。")
    JourneyStep.RESIGN_IMAGE -> PreviewStep(title, "把镜像换成 testkey 签名", "只读 FactoryImage：vbmeta、vbmeta_system、boot、recovery 换钥重签，init_boot 原样交接；ABL 将替换为内置改件。产物写入 ReSignedImage。")
    JourneyStep.PREPARE_IMAGE -> PreviewStep(title, "给 init_boot 打 $managerName 补丁", "只读 FactoryImage/init_boot.img，使用 $managerName 配套工具按本机 KMI 修补，产物改名回 init_boot.img 写入 PatchedImage。")
    JourneyStep.PROCESS_IMAGE -> PreviewStep(
        title,
        "非链式重签管理器镜像",
        if (singleStage) {
            "单阶段直通：只读 FactoryImage/vbmeta.img 与 PatchedImage/init_boot.img，重建 init_boot 尾部并保留原 vbmeta 链式描述符，使用 testkey 签名后写入 FinalProduct。"
        } else {
            "只读 ReSignedImage/vbmeta.img 与 PatchedImage/init_boot.img：init_boot 重打 AVB 尾部、vbmeta 用原描述符重拼，两者都用 testkey 签名，产物写入 FinalProduct。"
        },
    )
    JourneyStep.WRITE_FIRST -> PreviewStep(title, "写回第一阶段镜像", "把 ReSignedImage 里的镜像整组写入当前运行槽的对应分区：写前先备份到 TempFiles/Backup，写完逐个读回校验。")
    JourneyStep.WRITE_FINAL -> PreviewStep(title, "写入管理器镜像", "把 FinalProduct 的 init_boot.img 与 vbmeta.img 写进当前运行槽：写前先备份，写完逐个读回校验，重启后生效。")
}

/**
 * 外层页面键：处于同一阶段（RUN1 或 RUN2）内步进时保持宏观键不变，
 * 让平板横屏左侧的步骤时间轴锚定不动，只切换右侧当前步骤卡。
 */
private fun macroPageKey(flow: Flow): String = when (flow) {
    Flow.RUN1 -> "STAGE1"
    Flow.RUN2 -> "STAGE2"
    else -> flow.name
}

private data class MacroStageSnapshot(
    val flow: Flow,
    val stage: Int?,
    val singleStage: Boolean,
    val manager: String,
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
)

private data class StepCardSnapshot(
    val stage: Int,
    val singleStage: Boolean,
    val stepIndex: Int,
    val totalSteps: Int,
    val step: JourneyStep,
    val manager: String,
    val state: String,
    val message: String,
    val progress: Float,
    val device: DetectedDevice,
    val taskSlot: String,
)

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
) {
    val order = journeySteps(flow, singleStage)
    val step = progress.coerceIn(order.indices)
    val current = order[step]
    val stage = when (flow) {
        Flow.PREPARE1, Flow.RUN1, Flow.DONE1, Flow.RESTART1 -> 1
        Flow.PREPARE2, Flow.RUN2, Flow.DONE2, Flow.RESTART2 -> 2
        else -> null
    }
    val steps = remember(order, singleStage, manager) { order.map { it.description(singleStage, manager) } }
    val running = flow == Flow.RUN1 || flow == Flow.RUN2

    // 流程只往前走：取临时 Root 和写分区期间隐藏「退出流程」入口，避免半途离开。
    val busyStep = (current == JourneyStep.PREPARATION || current == JourneyStep.WRITE_FIRST ||
        current == JourneyStep.WRITE_FINAL) && stepState == "RUNNING"
    val backLabel = when {
        busyStep -> null
        flow == Flow.COMPLETE -> null
        running -> "退出流程"
        else -> "退出"
    }
    val primary = when (flow) {
        Flow.SELECT -> "继续"
        Flow.PREPARE1, Flow.PREPARE2 -> "开始阶段"
        Flow.RUN1, Flow.RUN2 -> when (stepState) {
            "READY", "FAILED" -> when (current) {
                JourneyStep.PREPARATION -> "开始获取临时 Root"
                JourneyStep.APP_GRANT -> "请求 Root 授权"
                JourneyStep.DEVICE -> "开始检查"
                JourneyStep.EXPORT -> "开始提取"
                JourneyStep.RESIGN_IMAGE -> "开始重签"
                JourneyStep.WRITE_FIRST -> "开始写入"
                JourneyStep.PREPARE_IMAGE -> "开始修补"
                JourneyStep.PROCESS_IMAGE -> "开始重签"
                JourneyStep.WRITE_FINAL -> "开始写入"
            }
            "WAIT_STORAGE" -> "等待文件授权"
            "BLOCKED" -> "待接入"
            "DONE" -> if (step == order.lastIndex) "完成本阶段" else "下一步"
            "WAIT_AUTH" -> "等待授权"
            else -> "正在执行"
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
    val primaryEnabled = !running || stepState == "DONE" || stepState in setOf("READY", "FAILED")
    val forwardCue = flow == Flow.SELECT || flow == Flow.DONE1 || flow == Flow.DONE2 ||
        (running && stepState == "DONE")

    val headerProgress = WizardMotion.headerProgress(flow, step, order.size, stepState, rootProgress)
    val macroSnapshot = MacroStageSnapshot(
        flow = flow,
        stage = stage,
        singleStage = singleStage,
        manager = manager,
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
    )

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
                        val cardSnap = StepCardSnapshot(
                            stage = activeStage,
                            singleStage = snap.singleStage,
                            stepIndex = snap.stepIndex,
                            totalSteps = snap.order.size,
                            step = snap.currentStep,
                            manager = snap.manager,
                            state = snap.stepState,
                            message = snap.operationMessage,
                            progress = snap.stepProgress,
                            device = snap.device,
                            taskSlot = snap.taskSlot,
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
                                        stage = activeStage,
                                        singleStage = snap.singleStage,
                                        steps = snap.steps,
                                        currentIndex = snap.stepIndex,
                                        stepState = snap.stepState,
                                        modifier = Modifier
                                            .weight(0.39f)
                                            .widthIn(max = 310.dp),
                                    )
                                    StepPage(
                                        pageKey = "${snap.flow.name}:${snap.stepIndex}",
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
                                            ActiveStepPane(card)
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
                                    pageKey = "${snap.flow.name}:${snap.stepIndex}",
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
                                            ActiveStepPane(card)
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
                                    manager = snap.manager,
                                    steps = snap.steps,
                                    split = split,
                                )
                                Flow.DONE1, Flow.DONE2 -> StageSummary(snap.stage ?: 1, snap.singleStage)
                                Flow.RESTART1, Flow.RESTART2 -> RestartPage(snap.stage ?: 1, snap.singleStage, snap.manager)
                                Flow.COMPLETE -> FinalSummary(snap.device, snap.manager, snap.finalRootState, snap.singleStage)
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
            nextLabel = primary,
            onNext = action,
            nextEnabled = primaryEnabled,
            acceptTaps = !transitionActive,
            busy = primaryBusy,
            forwardCue = forwardCue,
        )
    }
}

@Composable
private fun ActiveStepPane(card: StepCardSnapshot) {
    if (card.step == JourneyStep.PREPARATION) {
        TempSessionPage(
            manager = card.manager,
            stage = card.stage,
            state = card.state,
            message = card.message,
            progress = card.progress,
            stepNumber = card.stepIndex + 1,
            totalSteps = card.totalSteps,
            taskSlot = card.taskSlot,
        )
    } else {
        ActualStep(card)
    }
}

/** 「等待开始」状态下的固定说明；没有对应条目时沿用运行消息。 */
private fun stepWaitingText(step: JourneyStep): String? = when (step) {
    JourneyStep.RESIGN_IMAGE -> "将把刚才提取的原厂镜像重签为 AOSP 镜像，用于调整您设备的信任链。"
    JourneyStep.WRITE_FIRST -> "将把上一步的产物写入您的设备，用于调整您设备的信任链。"
    JourneyStep.WRITE_FINAL -> "已生成最终产物，接下来会将最终的 init_boot 和 vbmeta 写入您的设备。"
    else -> null
}

/** 「本步骤已完成」状态下的固定说明。 */
private fun stepDoneText(step: JourneyStep, singleStage: Boolean = false): String? = when (step) {
    JourneyStep.EXPORT -> if (singleStage) {
        "已提取到必要原厂镜像，大小和 SHA-256 回读校验均通过。检测到当前系统原生采用 AOSP 信任链，已自动切换为单阶段直通：跳过换 ABL 与中间重启，直接修补并写入固化。"
    } else {
        "已提取到必要原厂镜像，大小和 SHA-256 回读校验均通过，将按标准两阶段流程继续。"
    }
    JourneyStep.WRITE_FIRST -> "重签镜像已经写入，稍后请重启您的设备以应用。"
    JourneyStep.WRITE_FINAL -> "写入成功，请您跟随指引，完成对设备的重启以应用。"
    else -> null
}

/** 这些步骤后台会上报 0..1 的真实百分比进度。 */
private fun JourneyStep.reportsDeterminateProgress(): Boolean = this in setOf(
    JourneyStep.RESIGN_IMAGE,
    JourneyStep.WRITE_FIRST,
    JourneyStep.PREPARE_IMAGE,
    JourneyStep.PROCESS_IMAGE,
    JourneyStep.WRITE_FINAL,
)

/**
 * 授权步骤顶部的动态提示条（样式与首页 WarningBanner 一致）：
 * - 进入页面时先不死占位，下方卡片紧贴标题；
 * - 页面落稳后，先以物理弹簧将布局高度从 0 平滑撑开，推动下方「等待开始」卡片自然下移腾位；
 * - 紧接着提示条从物理屏幕最右边缘外丝滑滑入，精准插进标题下方与卡片上方，宽度与下方卡片一致。
 */
@Composable
private fun AppGrantRetryNotice(
    notice: String,
    triggerKey: String,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val density = LocalDensity.current
    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val extraEdgePx = with(density) { 16.dp.toPx() }
    val gapPx = with(density) { 12.dp.roundToPx() }
    var travelPx by remember(screenWidthPx) { mutableFloatStateOf(screenWidthPx + extraEdgePx) }

    val expand = remember(triggerKey) { Animatable(if (reducedMotion) 1f else 0f) }
    val slide = remember(triggerKey) { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(triggerKey, reducedMotion) {
        if (reducedMotion) {
            expand.snapTo(1f)
            slide.snapTo(1f)
        } else {
            expand.snapTo(0f)
            slide.snapTo(0f)
            delay(220L)
            coroutineScope {
                launch {
                    expand.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 280f),
                    )
                }
                launch {
                    delay(55L)
                    slide.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 460, easing = WizardMotion.EnterEasing),
                    )
                }
            }
        }
    }

    val shape = RoundedCornerShape(15.dp)
    val borderMod = if (P == Dark) Modifier.border(1.dp, P.line, shape) else Modifier

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                val dist = screenWidthPx - coords.positionInWindow().x + extraEdgePx
                if (dist > 0f) travelPx = dist
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val fullHeight = placeable.height + gapPx
                val currentHeight = (fullHeight * expand.value.coerceIn(0f, 1.04f)).roundToInt().coerceAtLeast(0)
                layout(placeable.width, currentHeight) {
                    if (slide.value > 0.001f || expand.value > 0.001f) {
                        placeable.placeRelative(0, 0)
                    }
                }
            },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val s = slide.value
                    translationX = (1f - s) * travelPx
                    alpha = if (s <= 0.001f) 0f else (s * 4f).coerceIn(0f, 1f)
                }
                .clip(shape)
                .background(Color(0xFF151615))
                .then(borderMod)
                .padding(horizontal = 17.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
            Spacer(Modifier.width(10.dp))
            Text(
                text = buildAnnotatedString {
                    withStyle(SpanStyle(color = Color.White, fontWeight = FontWeight.SemiBold)) {
                        append("小贴士 · ")
                    }
                    withStyle(SpanStyle(color = Color(0xFFB4B8B2), fontWeight = FontWeight.Normal)) {
                        append(notice)
                    }
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
    }
}

@Composable
private fun ActualStep(card: StepCardSnapshot) {
    val step = card.step
    val state = card.state
    val spec = remember(step, card.singleStage, card.manager) { step.description(card.singleStage, card.manager) }
    val showDeterminate = step.reportsDeterminateProgress() && (card.progress > 0.005f || state == "DONE")
    val pct = if (state == "DONE") 100 else (card.progress.coerceIn(0f, 1f) * 100f).toInt()

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "步骤 ${card.stepIndex + 1} / ${card.totalSteps}",
            color = P.sub,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(6.dp))
        BuildTitle(step.title, spec.summary)
        Spacer(Modifier.height(18.dp))
        if (step == JourneyStep.APP_GRANT) {
            AppGrantRetryNotice(
                notice = "若管理器未出现授权入口，可重启后再试",
                triggerKey = "${card.stage}:${card.stepIndex}",
            )
        }

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                .padding(22.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                StatusBadgePill(state)
                if (state == "RUNNING" && showDeterminate) {
                    Text(
                        text = "$pct%",
                        color = P.ink,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            val fallback = if (step == JourneyStep.EXPORT) spec.details else "文件与目录由应用自动处理。"
            val detail = when (state) {
                "DONE" -> stepDoneText(step, card.singleStage) ?: card.message.ifBlank { fallback }
                "READY" -> stepWaitingText(step) ?: card.message.ifBlank { fallback }
                else -> card.message.ifBlank { fallback }
            }
            LocalSwap(detail, modifier = Modifier.fillMaxWidth()) { text ->
                Text(text, color = P.sub, fontSize = 14.sp, lineHeight = 22.sp)
            }

            LocalReveal(state == "RUNNING") {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(16.dp))
                    SmoothProgressBar(
                        progress = if (step.reportsDeterminateProgress()) card.progress else null,
                        running = true,
                        done = false,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
            Spacer(Modifier.height(14.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SlotMetaPill(
                    label = "起始运行槽",
                    value = card.taskSlot.ifBlank { "未确认" }.let { if (it == "A" || it == "B") "$it 槽" else it },
                    modifier = Modifier.weight(1f),
                )
                SlotMetaPill(
                    label = "当前运行槽",
                    value = card.device.runningSlot?.let { "${it.label} 槽" } ?: "未确认",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun SlotMetaPill(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(P.soft)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = P.sub, fontSize = 12.sp, lineHeight = 16.sp)
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = P.ink,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 平板横屏左侧的锚定步骤轨：同阶段推进时整轨不重绘、不晃动，
 * 连接脊线与当前激活项用临界阻尼弹簧顺滑向下延展。
 */
@Composable
private fun StageStepperRail(
    stage: Int,
    singleStage: Boolean,
    steps: List<PreviewStep>,
    currentIndex: Int,
    stepState: String,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val completedProgress = when {
        steps.size <= 1 -> 1f
        else -> (currentIndex.toFloat() / steps.lastIndex).coerceIn(0f, 1f)
    }
    val spineFill by animateFloatAsState(
        targetValue = completedProgress,
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "rail-spine",
    )
    val activeRowFraction by animateFloatAsState(
        targetValue = currentIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0)).toFloat(),
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "rail-active-row",
    )

    Column(
        modifier
            .clip(RoundedCornerShape(24.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(24.dp))
            .padding(18.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = when {
                    singleStage && stage == 1 -> "单阶段直通"
                    stage == 1 -> "第一阶段"
                    else -> "第二阶段"
                },
                color = P.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "${currentIndex + 1} / ${steps.size}",
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(10.dp))

        val lineColor = P.line
        val inkColor = P.ink
        val rowHeight = 44.dp
        val rowGap = 4.dp
        // 液态拉伸感：滑块在两行之间移动中途纵向轻微拉长，落位后平滑回弹至标准高度。
        val travelFrac = abs(activeRowFraction - kotlin.math.floor(activeRowFraction))
        val stretchDp = if (reducedMotion) 0.dp else (10f * sin(travelFrac * PI).toFloat()).dp

        Box(Modifier.fillMaxWidth()) {
            // 物理滑移高亮胶囊 + 液态拉伸：零重排 GPU 合成。
            if (steps.isNotEmpty()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .graphicsLayer {
                            val stride = (rowHeight + rowGap).toPx()
                            translationY = activeRowFraction * stride
                            scaleY = 1f + stretchDp.toPx() / rowHeight.toPx()
                        }
                        .clip(RoundedCornerShape(14.dp))
                        .background(P.soft)
                )
            }
            // 背景脊线 + 动态推进脊线（严格从节点中心连接到节点中心：8dp 行内边距 + 14dp 节点半宽 = 22dp）。
            if (steps.size > 1) {
                Canvas(
                    Modifier
                        .matchParentSize()
                        .padding(start = 22.dp, top = rowHeight / 2, bottom = rowHeight / 2)
                ) {
                    val x = 0f
                    drawLine(
                        color = lineColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    if (spineFill > 0.001f) {
                        drawLine(
                            color = inkColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height * spineFill),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(rowGap)) {
                steps.forEachIndexed { index, item ->
                    val finished = index < currentIndex || (index == currentIndex && stepState == "DONE")
                    val active = index == currentIndex
                    val titleColor by animateColorAsState(
                        targetValue = when {
                            active -> P.ink
                            finished -> P.ink.copy(alpha = 0.78f)
                            else -> P.sub
                        },
                        animationSpec = tween(WizardMotion.LocalSwapMillis),
                        label = "step-row-title-$index",
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(rowHeight)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        StepNodeDot(
                            index = index + 1,
                            finished = finished,
                            active = active,
                            running = active && stepState == "RUNNING",
                        )
                        Text(
                            text = item.title,
                            color = titleColor,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StepNodeDot(index: Int, finished: Boolean, active: Boolean, running: Boolean) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val fill by animateColorAsState(
        targetValue = when {
            finished -> P.ink
            active -> P.card
            else -> P.soft
        },
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "node-fill",
    )
    val ring by animateColorAsState(
        targetValue = when {
            finished -> P.ink
            active && !running -> P.ink
            else -> P.line
        },
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "node-ring",
    )
    val finishBurst = remember { Animatable(if (finished) 1f else 0f) }
    LaunchedEffect(finished) {
        if (finished && !reducedMotion) {
            finishBurst.snapTo(0f)
            finishBurst.animateTo(1f, tween(420, easing = WizardMotion.EnterEasing))
        } else {
            finishBurst.snapTo(if (finished) 1f else 0f)
        }
    }
    val spinState = if (running && !finished && !reducedMotion) {
        val infinite = rememberInfiniteTransition(label = "node-spin")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(920, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "node-spin-deg",
        )
    } else null

    val inverse = P.inverse
    val ink = P.ink

    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        // 完成瞬间的轻量单次外扩波纹 & 执行中的实时旋转精密进度弧（仅在绘制阶段读取）。
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            if (finished && !reducedMotion && finishBurst.value in 0.01f..0.99f) {
                val t = finishBurst.value
                drawCircle(
                    color = ink.copy(alpha = (1f - t) * 0.42f),
                    radius = 12.dp.toPx() + 6.dp.toPx() * t,
                    center = c,
                    style = Stroke(width = 1.4.dp.toPx()),
                )
            }
            if (running && !finished) {
                val inset = 2.dp.toPx()
                drawArc(
                    color = ink,
                    startAngle = spinState?.value ?: 0f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
        Box(
            Modifier
                .size(24.dp)
                .graphicsLayer {
                    val pop = if (finished && !reducedMotion && finishBurst.value < 1f) {
                        1f + 0.14f * sin(finishBurst.value * PI).toFloat()
                    } else 1f
                    scaleX = pop
                    scaleY = pop
                }
                .clip(CircleShape)
                .background(fill)
                .border(if (active && !finished && !running) 2.dp else 1.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                finished -> {
                    Canvas(Modifier.size(11.dp)) {
                        val path = Path().apply {
                            moveTo(size.width * 0.14f, size.height * 0.52f)
                            lineTo(size.width * 0.41f, size.height * 0.78f)
                            lineTo(size.width * 0.86f, size.height * 0.24f)
                        }
                        drawPath(
                            path = path,
                            color = inverse,
                            style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                }
                active -> {
                    Box(
                        Modifier
                            .size(if (running) 7.dp else 6.dp)
                            .clip(CircleShape)
                            .background(ink)
                    )
                }
                else -> {
                    Text(
                        text = "$index",
                        color = P.sub,
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildHeader(flow: Flow, stage: Int?, singleStage: Boolean, step: Int?, total: Int, progressFraction: Float) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val animatedProgress by animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "header-progress",
    )
    val stageTag = when {
        flow == Flow.COMPLETE -> "已完成"
        singleStage && flow in setOf(Flow.RUN1, Flow.DONE2, Flow.RESTART2) -> "单阶段直通"
        stage == 1 -> "第一阶段"
        stage == 2 -> "第二阶段"
        else -> "准备"
    }
    val stepCounter = when {
        stage == null -> null
        step != null -> "$step / $total"
        singleStage && flow in setOf(Flow.DONE2, Flow.RESTART2) -> "单阶段 · 1 次重启"
        else -> "阶段 $stage / 2"
    }
    val trackColor = P.line
    val fillColor = P.ink

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 920.dp).fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AssetIcon(
                id = if (P == Dark) R.drawable.ic_brand_dark else R.drawable.ic_brand_light,
                description = null,
                modifier = Modifier.size(24.dp),
            )
            Text(
                text = "构建流程",
                color = P.ink,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.soft)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                LocalSwap(stageTag, alignment = Alignment.Center) { label ->
                    Text(
                        text = label,
                        color = P.sub,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (stepCounter != null) {
                LocalSwap(
                    targetState = stepCounter,
                    alignment = Alignment.CenterEnd,
                    verticalDrift = 4.dp,
                ) { text ->
                    Text(
                        text = text,
                        color = P.sub,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.End,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        // 2.5dp 连续推进细线：在顶栏底缘静默表达全局节奏，绝不抢戏。
        Canvas(
            Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(50))
        ) {
            val corner = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(color = trackColor, size = size, cornerRadius = corner)
            val width = size.width * animatedProgress
            if (width > 0f) {
                drawRoundRect(color = fillColor, size = Size(width, size.height), cornerRadius = corner)
            }
        }
    }
}

/** A quiet back action and a single forward target stay visible while content scrolls. */
@Composable
internal fun WizardActionBar(
    backLabel: String?,
    onBack: () -> Unit,
    nextLabel: String,
    onNext: () -> Unit,
    nextEnabled: Boolean,
    horizontalPadding: Dp = 22.dp,
    showDivider: Boolean = true,
    acceptTaps: Boolean = true,
    busy: Boolean = false,
    forwardCue: Boolean = false,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val maxBarWidth = if (showDivider) 920.dp else 712.dp

    Box(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = maxBarWidth).fillMaxWidth()) {
            if (showDivider) Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = backLabel != null,
                        enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(160, easing = WizardMotion.EnterEasing)) +
                            slideInHorizontally(tween(180, easing = WizardMotion.EnterEasing)) { -12 },
                        exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(110, easing = WizardMotion.ExitEasing)) +
                            slideOutHorizontally(tween(110, easing = WizardMotion.ExitEasing)) { -12 },
                    ) {
                        val shownLabel = remember { mutableStateOf(backLabel.orEmpty()) }
                        if (backLabel != null) shownLabel.value = backLabel
                        val source = remember { MutableInteractionSource() }
                        val pressed by source.collectIsPressedAsState()
                        val pressScale by animateFloatAsState(
                            targetValue = if (pressed && !reducedMotion) 0.96f else 1f,
                            animationSpec = WizardMotion.PressSpring,
                            label = "back-scale",
                        )
                        Row(
                            Modifier
                                .heightIn(min = 48.dp)
                                .graphicsLayer {
                                    scaleX = pressScale
                                    scaleY = pressScale
                                    alpha = if (pressed) 0.70f else 1f
                                }
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onBack)
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AssetIcon(
                                id = if (P == Dark) R.drawable.ic_back_dark else R.drawable.ic_back_light,
                                description = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(shownLabel.value, color = P.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val pressScale by animateFloatAsState(
                    targetValue = if (pressed && nextEnabled && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "primary-scale",
                )
                // 只有在真正不可操作（运行中/等待授权）时才柔和过渡为浅灰，切页过渡中绝不闪灰。
                val pillColor by animateColorAsState(
                    targetValue = if (nextEnabled) P.ink else P.soft,
                    animationSpec = tween(WizardMotion.LocalSwapMillis),
                    label = "pill",
                )
                val labelColor by animateColorAsState(
                    targetValue = if (nextEnabled) P.inverse else P.sub,
                    animationSpec = tween(WizardMotion.LocalSwapMillis),
                    label = "pillLabel",
                )

                Row(
                    Modifier
                        .widthIn(min = 128.dp)
                        .heightIn(min = 50.dp)
                        .graphicsLayer {
                            scaleX = pressScale
                            scaleY = pressScale
                            alpha = if (pressed && nextEnabled) 0.86f else 1f
                        }
                        .clip(RoundedCornerShape(50))
                        .background(pillColor)
                        .clickable(
                            interactionSource = source,
                            indication = null,
                            enabled = nextEnabled,
                            role = Role.Button,
                            onClick = {
                                if (acceptTaps) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onNext()
                                }
                            },
                        )
                        .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            color = labelColor,
                            strokeWidth = 1.8.dp,
                        )
                        Spacer(Modifier.width(9.dp))
                    }
                    LocalSwap(nextLabel, alignment = Alignment.Center) { label ->
                        Text(
                            text = label,
                            color = labelColor,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (forwardCue && nextEnabled && !busy) {
                        Spacer(Modifier.width(7.dp))
                        AssetIcon(
                            id = if (P == Dark) R.drawable.ic_forward_light else R.drawable.ic_forward_dark,
                            description = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildTitle(title: String, detail: String, center: Boolean = false) {
    val alignment = if (center) TextAlign.Center else TextAlign.Start
    Text(
        text = title,
        modifier = Modifier.fillMaxWidth().semantics { heading() },
        color = P.ink,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.7).sp,
        textAlign = alignment,
    )
    Spacer(Modifier.height(8.dp))
    Text(
        text = detail,
        modifier = Modifier.fillMaxWidth(),
        color = P.sub,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        textAlign = alignment,
    )
}

@Composable
private fun ManagerSelection(manager: String, onManager: (String) -> Unit, split: Boolean) {
    val selectedSpec = remember(manager) { ManagerCatalog.findById(manager) ?: ManagerCatalog.default }
    val choices = ManagerCatalog.all
    Column(Modifier.widthIn(max = 780.dp).fillMaxWidth()) {
        Staggered(0) {
            Column {
                BuildTitle("选择 Root 管理器", "支持 KernelSU 与 SukiSU Nova，流程与内置配套将自动切换。")
            }
        }
        Spacer(Modifier.height(20.dp))
        Staggered(1) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ManagerPackageCard(selectedSpec)
                if (split) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        choices.forEach { spec ->
                            ManagerChoice(
                                spec = spec,
                                selected = selectedSpec.kind == spec.kind,
                                onClick = { onManager(spec.legacyKey) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        choices.forEach { spec ->
                            ManagerChoice(
                                spec = spec,
                                selected = selectedSpec.kind == spec.kind,
                                onClick = { onManager(spec.legacyKey) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagerChoice(spec: ManagerSpec, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val enabled = spec.enabled
    val dark = P == Dark
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val icon = when (spec.kind) {
        ManagerKind.SUKISU_NOVA -> if (dark) R.drawable.ic_sukisu_dark else R.drawable.ic_sukisu_light
        ManagerKind.KERNELSU -> if (dark) R.drawable.ic_kernelsu_dark else R.drawable.ic_kernelsu_light
    }
    val subtitle = when {
        !enabled -> "当前版本暂未开放"
        spec.kind == ManagerKind.KERNELSU -> "内置 v${spec.builtinVersionName} · 标准内核级管理器"
        else -> "内置 v${spec.builtinVersionName} · 社区增强分支"
    }
    val radio = when {
        selected && dark -> R.drawable.ic_radio_on_dark
        selected -> R.drawable.ic_radio_on_light
        dark -> R.drawable.ic_radio_off_dark
        else -> R.drawable.ic_radio_off_light
    }
    val shape = RoundedCornerShape(22.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.985f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "choice-scale",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) P.ink else P.line,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "choice-border",
    )

    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.62f
            }
            .clip(shape)
            .background(P.card)
            .border(if (selected) 2.dp else 1.dp, borderColor, shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(icon, null, Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = spec.displayName,
                color = if (enabled) P.ink else P.sub,
                fontSize = 17.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        AssetIcon(radio, null, Modifier.size(22.dp))
    }
}

@Composable
private fun StagePreparation(stage: Int, manager: String, steps: List<PreviewStep>, split: Boolean) {
    TwoPane(
        split = split,
        introduction = {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.soft)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "阶段 $stage / 2 · 共 ${steps.size} 步",
                    color = P.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(14.dp))
            BuildTitle(
                title = if (stage == 1) "准备开始构建" else "准备第二阶段",
                detail = if (stage == 1) "本阶段将完成设备核对、获取临时 Root、提取原厂分区镜像、换钥重签并写入当前运行槽，完成后需重启一次设备。"
                else "重启后临时 Root 已失效，本阶段会重新获取一次，再处理 $manager 的镜像。",
            )
        },
        supporting = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(P.card)
                    .border(1.dp, P.line, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("本阶段内容", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(14.dp))
                val lineColor = P.line
                Box(Modifier.fillMaxWidth()) {
                    if (steps.size > 1) {
                        Canvas(
                            Modifier
                                .matchParentSize()
                                .padding(start = 12.dp, top = 16.dp, bottom = 16.dp)
                        ) {
                            drawLine(
                                color = lineColor,
                                start = Offset(0f, 0f),
                                end = Offset(0f, size.height),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        steps.forEachIndexed { index, item ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(P.soft)
                                        .border(1.dp, P.line, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        color = P.ink,
                                        fontSize = 11.sp,
                                        lineHeight = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        color = P.ink,
                                        fontSize = 14.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = item.summary,
                                        color = P.sub,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun TwoPane(split: Boolean, introduction: @Composable () -> Unit, supporting: @Composable () -> Unit) {
    if (split) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(36.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1.1f)) { introduction() }
            Column(Modifier.weight(1f)) { supporting() }
        }
    } else {
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            introduction()
            Spacer(Modifier.height(22.dp))
            supporting()
        }
    }
}

@Composable
private fun CenteredMilestone(
    kind: MilestoneEmblemKind,
    title: String,
    message: String,
    restartIcon: Int = 0,
) {
    Column(
        Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MilestoneEmblem(kind = kind, restartIcon = restartIcon)
        Spacer(Modifier.height(14.dp))
        BuildTitle(title, message, center = true)
    }
}

@Composable
private fun StageSummary(stage: Int, singleStage: Boolean = false) {
    CenteredMilestone(
        kind = MilestoneEmblemKind.SUCCESS,
        title = if (singleStage && stage == 2) "单阶段写入已完成" else "阶段 $stage 已完成",
        message = when {
            singleStage && stage == 2 -> "已跳过换 ABL 与中间重启，管理器镜像已写入当前运行槽，接下来只需一次重启即可完成固化。"
            stage == 1 -> "您已完成第 1 阶段，请跟随指引完成第二阶段。"
            else -> "您已到达流程尾声，请完成剩余环节，完成固化。"
        },
    )
}

/**
 * 重启页：两阶段与单阶段直通各自清晰说明写入范围。
 */
@Composable
private fun RestartPage(stage: Int, singleStage: Boolean = false, manager: String = "KernelSU") {
    val restartIcon = if (P == Dark) R.drawable.ic_restart_dark else R.drawable.ic_restart_light
    if (stage == 1) {
        Column(
            Modifier.widthIn(max = 580.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CenteredMilestone(
                kind = MilestoneEmblemKind.RESTART,
                title = "重启设备",
                message = "镜像已经写入当前运行槽，需要重启才会生效。",
                restartIcon = restartIcon,
            )
            Spacer(Modifier.height(22.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(P.card)
                    .border(1.dp, P.line, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("重启后请回到 DashRoot", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "重启后回到本应用时，会自动跳转到当前进度，您无需顾虑丢失进度。\n" +
                        "重启后临时 Root 将会失效，第二阶段会再次获取。",
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 21.sp,
                )
            }
        }
        return
    }

    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MilestoneEmblem(kind = MilestoneEmblemKind.RESTART, restartIcon = restartIcon)
            Column(Modifier.weight(1f)) {
                Text(
                    "重启让 Root 常驻",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 30.sp,
                    lineHeight = 38.sp,
                    letterSpacing = (-0.7).sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    if (singleStage) "单阶段直通已完成 init_boot 与 vbmeta 写入(未改动 ABL 与其余分区)，重启一次即可常驻 Root。"
                    else "已完成所有镜像的写入，请您进行最终重启。",
                    color = P.sub,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Text("本步骤写入内容", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            listOf(
                "init_boot：$manager 补丁 + 重新打好的 AVB 尾部",
                if (singleStage) "vbmeta：基于原厂 AOSP 描述符非链式重拼并签名(未替换 ABL)"
                else "vbmeta：非链式重拼并用 testkey 重新签名",
                "两个分区都做了整份备份与写后读回校验",
            ).forEach { line ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.padding(top = 7.dp).size(5.dp).clip(CircleShape).background(P.ink))
                    Text(line, modifier = Modifier.weight(1f), color = P.ink, fontSize = 14.sp, lineHeight = 21.sp)
                }
            }
        }
    }
}

@Composable
private fun FinalSummary(device: DetectedDevice, manager: String, rootState: String, singleStage: Boolean = false) {
    Column(
        Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CenteredMilestone(
            kind = MilestoneEmblemKind.SUCCESS,
            title = if (singleStage) "单阶段流程已完成" else "两阶段流程已完成",
            message = "每一步的执行结果都记录在 TempFiles/Log；镜像已写入当前运行槽，重启后 Root 才会常驻。",
        )
        Spacer(Modifier.height(22.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            ResultLine("设备", "${device.model} · ${device.system}")
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("构建路径", if (singleStage) "单阶段直通(原厂已信任 AOSP)" else "标准两阶段")
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("所选管理器", manager)
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("最终 Root 状态", rootState)
        }
    }
}

@Composable
private fun ResultLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, modifier = Modifier.weight(.36f), color = P.sub, fontSize = 13.sp, lineHeight = 19.sp)
        Text(
            text = value,
            modifier = Modifier.weight(.64f),
            color = P.ink,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
        )
    }
}
