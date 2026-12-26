package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 全应用统一的 165 Hz 旗舰动效引擎。
 *
 * 原则：
 * 1) 一眼可辨的物理质感：所有转场、滑块、弹窗都带真实速度曲线、景深缩放与弹簧阻尼；
 * 2) 空间连续：固定顶栏、底栏、横屏步骤轨锚定不动，只让变化的内容层顺滑推进；
 * 3) 真实快照：切换时退出层冻结在旧页面的最终状态，杜绝「新页重影」；
 * 4) 全程 GPU 合成（graphicsLayer / Canvas）并严格尊重系统「移除动画」设置。
 */
internal object WizardMotion {

    /** 强调减速曲线（起步利落、尾段丝滑落位）。 */
    val EnterEasing = CubicBezierEasing(0.16f, 1f, 0.30f, 1f)

    /** 干脆退出曲线（快速让位，不拖尾）。 */
    val ExitEasing = CubicBezierEasing(0.32f, 0f, 0.67f, 0f)

    /** 主页圆形光环扩散进入流程的时长与节奏（780ms 电影感展开曲线，清楚看清从按钮扩散至全屏）。 */
    const val HomeRevealMillis = 780
    val HomeRevealEasing = CubicBezierEasing(0.32f, 0.04f, 0.22f, 1f)

    /** 页切换总时长（退 140ms / 间隔 45ms / 进 265ms = 310ms，高刷屏清晰跟手）。 */
    const val PageTotalMillis = 310
    const val PageExitMillis = 140
    const val PageEnterMillis = 265
    const val PageEnterDelayMillis = 45

    /** 水平位移距离：方向感清晰明确。 */
    val PageShift = 40.dp

    /** 切页时的前后景深微缩。 */
    const val PageDepthScale = 0.968f

    /** 里程碑页（阶段完成 / 重启 / 结果）的 Z 轴绽放参数。 */
    const val MilestoneEnterMillis = 340
    const val MilestoneScaleFrom = 0.91f

    /** 局部文案/徽章交叉切换。 */
    const val LocalSwapMillis = 150
    const val LocalSwapExitMillis = 95

    /** 物理弹簧家族：液态跟手、清脆回弹、无多余抖动。 */
    val RailSpring = spring<Float>(dampingRatio = 0.88f, stiffness = 360f)
    val ProgressSpring = spring<Float>(dampingRatio = 1f, stiffness = 240f)
    val PressSpring = spring<Float>(dampingRatio = 0.68f, stiffness = 560f)
    val DialogSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 480f)
    val ContentSizeSpring = spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.92f, stiffness = 400f)

    /** 临时 Root 界面展示进度：按 20 秒节奏推进并在 20 秒整正好停在 94%，脱离日志跳变。 */
    const val TempRootPacedMillis = 20_000L
    const val TempRootHoldProgress = 0.94f
    const val TempRootFinishSprintMillis = 280
    const val TempRootFinishHoldMillis = 260L
    private val TempRootCurve = CubicBezierEasing(0.22f, 0.68f, 0.32f, 1f)

    internal fun tempRootPacedProgress(elapsedMs: Long): Float {
        if (elapsedMs <= 0L) return 0f
        if (elapsedMs >= TempRootPacedMillis) return TempRootHoldProgress
        val fraction = elapsedMs.toFloat() / TempRootPacedMillis.toFloat()
        return (TempRootCurve.transform(fraction) * TempRootHoldProgress).coerceIn(0f, TempRootHoldProgress)
    }

    internal fun isMilestone(pageKey: String): Boolean =
        pageKey.startsWith("DONE") || pageKey.startsWith("RESTART") || pageKey.startsWith("COMPLETE")

    internal fun pageOrdinal(flow: Flow, step: Int = 0): Int = when (flow) {
        Flow.HOME -> -1
        Flow.SELECT -> 0
        Flow.PREPARE1 -> 10
        Flow.RUN1 -> 100 + step
        Flow.DONE1 -> 200
        Flow.RESTART1 -> 210
        Flow.PREPARE2 -> 300
        Flow.RUN2 -> 400 + step
        Flow.DONE2 -> 500
        Flow.RESTART2 -> 510
        Flow.COMPLETE -> 600
    }

    internal fun headerProgress(
        flow: Flow,
        stepIndex: Int,
        totalSteps: Int,
        stepState: String,
        stepProgress: Float,
    ): Float {
        val count = totalSteps.coerceAtLeast(1).toFloat()
        val activeSlice = when (stepState) {
            "DONE" -> 1f
            "RUNNING" -> stepProgress.coerceIn(0.06f, 0.96f)
            "WAIT_AUTH", "WAIT_STORAGE" -> 0.45f
            else -> 0.08f
        }
        return when (flow) {
            Flow.HOME -> 0f
            Flow.SELECT -> 0.06f
            Flow.PREPARE1 -> 0.14f
            Flow.RUN1 -> ((stepIndex + activeSlice) / count).coerceIn(0.05f, 0.98f)
            Flow.DONE1 -> 1f
            Flow.RESTART1 -> 1f
            Flow.PREPARE2 -> 0.12f
            Flow.RUN2 -> ((stepIndex + activeSlice) / count).coerceIn(0.05f, 0.98f)
            Flow.DONE2 -> 1f
            Flow.RESTART2 -> 1f
            Flow.COMPLETE -> 1f
        }
    }
}

/**
 * 深浅主题平滑融化：切换深色模式时全屏所有色值同步在 280ms 内丝滑过渡，不再 1 帧硬闪。
 */
@Composable
internal fun animatedPalette(target: Palette): Palette {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    if (reducedMotion) return target
    val spec = tween<Color>(durationMillis = 280, easing = WizardMotion.EnterEasing)
    val bg by animateColorAsState(target.bg, spec, label = "pal-bg")
    val card by animateColorAsState(target.card, spec, label = "pal-card")
    val ink by animateColorAsState(target.ink, spec, label = "pal-ink")
    val sub by animateColorAsState(target.sub, spec, label = "pal-sub")
    val line by animateColorAsState(target.line, spec, label = "pal-line")
    val soft by animateColorAsState(target.soft, spec, label = "pal-soft")
    val inverse by animateColorAsState(target.inverse, spec, label = "pal-inv")
    return Palette(bg = bg, card = card, ink = ink, sub = sub, line = line, soft = soft, inverse = inverse)
}

/**
 * 卡片交错入场修饰：首次进入页面时以清晰的位移 + 微缩 + 淡入阶梯落位。
 */
@Composable
internal fun Modifier.cascadeEnter(
    index: Int,
    key: Any = Unit,
    travelDp: Dp = 20.dp,
): Modifier {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val progress = remember(key) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(key, reducedMotion) {
        if (reducedMotion) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 360,
                    delayMillis = (index.coerceIn(0, 8) * 48),
                    easing = WizardMotion.EnterEasing,
                ),
            )
        }
    }
    return this.graphicsLayer {
        val t = progress.value
        alpha = t
        translationY = (1f - t) * travelDp.toPx()
        val s = 0.965f + 0.035f * t
        scaleX = s
        scaleY = s
    }
}

private data class WizardPageTarget(val key: String, val ordinal: Int)

/**
 * 构建流程的真·快照页切换。
 */
@Composable
internal fun <T> StepPage(
    pageKey: String,
    ordinal: Int,
    state: T,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable (T) -> Unit,
) {
    if (!ValueAnimator.areAnimatorsEnabled()) {
        Box(modifier, contentAlignment = contentAlignment) { content(state) }
        return
    }
    val snapshots = remember { mutableStateMapOf<String, T>() }
    snapshots[pageKey] = state

    val shiftPx = with(LocalDensity.current) { WizardMotion.PageShift.roundToPx() }
    val target = WizardPageTarget(pageKey, ordinal)

    AnimatedContent(
        targetState = target,
        modifier = modifier,
        contentAlignment = contentAlignment,
        transitionSpec = {
            val forward = targetState.ordinal >= initialState.ordinal
            val enteringMilestone = WizardMotion.isMilestone(targetState.key)
            val leavingMilestone = WizardMotion.isMilestone(initialState.key)
            val slide = if (forward) shiftPx else -shiftPx

            val enter = if (enteringMilestone) {
                val alphaSpec = tween<Float>(
                    WizardMotion.MilestoneEnterMillis,
                    delayMillis = WizardMotion.PageEnterDelayMillis,
                    easing = WizardMotion.EnterEasing,
                )
                fadeIn(alphaSpec) + scaleIn(
                    animationSpec = alphaSpec,
                    initialScale = WizardMotion.MilestoneScaleFrom,
                    transformOrigin = TransformOrigin.Center,
                )
            } else {
                val alphaSpec = tween<Float>(
                    WizardMotion.PageEnterMillis,
                    delayMillis = WizardMotion.PageEnterDelayMillis,
                    easing = WizardMotion.EnterEasing,
                )
                val offsetSpec = tween<IntOffset>(
                    WizardMotion.PageEnterMillis,
                    delayMillis = WizardMotion.PageEnterDelayMillis,
                    easing = WizardMotion.EnterEasing,
                )
                fadeIn(alphaSpec) +
                    slideInHorizontally(offsetSpec) { slide } +
                    scaleIn(alphaSpec, initialScale = WizardMotion.PageDepthScale, transformOrigin = TransformOrigin.Center)
            }

            val exit = if (enteringMilestone || leavingMilestone) {
                val exitSpec = tween<Float>(WizardMotion.PageExitMillis, easing = WizardMotion.ExitEasing)
                fadeOut(exitSpec) + scaleOut(exitSpec, targetScale = WizardMotion.PageDepthScale, transformOrigin = TransformOrigin.Center)
            } else {
                val exitAlpha = tween<Float>(WizardMotion.PageExitMillis, easing = WizardMotion.ExitEasing)
                val exitOffset = tween<IntOffset>(WizardMotion.PageExitMillis, easing = WizardMotion.ExitEasing)
                fadeOut(exitAlpha) +
                    slideOutHorizontally(exitOffset) { -slide } +
                    scaleOut(exitAlpha, targetScale = WizardMotion.PageDepthScale, transformOrigin = TransformOrigin.Center)
            }

            enter togetherWith exit
        },
        label = "wizard-page",
    ) { page ->
        val rendered = if (page.key == pageKey) state else (snapshots[page.key] ?: state)
        Box(Modifier.fillMaxSize(), contentAlignment = contentAlignment) {
            content(rendered)
        }
    }
}

/**
 * 同一页面内的真·快照局部切换（状态标题、说明、按钮文案、顶栏计数）。
 */
@Composable
internal fun <T> LocalSwap(
    targetState: T,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.CenterStart,
    verticalDrift: Dp = 0.dp,
    content: @Composable (T) -> Unit,
) {
    if (!ValueAnimator.areAnimatorsEnabled()) {
        Box(modifier, contentAlignment = alignment) { content(targetState) }
        return
    }
    val driftPx = with(LocalDensity.current) { verticalDrift.roundToPx() }
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentAlignment = alignment,
        transitionSpec = {
            val fadeInSpec = tween<Float>(WizardMotion.LocalSwapMillis, delayMillis = 25, easing = WizardMotion.EnterEasing)
            val fadeOutSpec = tween<Float>(WizardMotion.LocalSwapExitMillis, easing = WizardMotion.ExitEasing)
            if (driftPx > 0) {
                val slideInSpec = tween<IntOffset>(WizardMotion.LocalSwapMillis, delayMillis = 25, easing = WizardMotion.EnterEasing)
                val slideOutSpec = tween<IntOffset>(WizardMotion.LocalSwapExitMillis, easing = WizardMotion.ExitEasing)
                (fadeIn(fadeInSpec) + slideInVertically(slideInSpec) { driftPx }) togetherWith
                    (fadeOut(fadeOutSpec) + slideOutVertically(slideOutSpec) { -driftPx })
            } else {
                fadeIn(fadeInSpec) togetherWith fadeOut(fadeOutSpec)
            }
        },
        label = "local-swap",
    ) { value ->
        content(value)
    }
}

/** 局部展开/收起（进度条、补充提示等）：丝滑过渡不塌陷。 */
@Composable
internal fun LocalReveal(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (!ValueAnimator.areAnimatorsEnabled()) {
        if (visible) Box(modifier) { content() }
        return
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(WizardMotion.LocalSwapMillis + 30, delayMillis = 20, easing = WizardMotion.EnterEasing)) +
            expandVertically(tween(WizardMotion.PageEnterMillis, easing = WizardMotion.EnterEasing)),
        exit = fadeOut(tween(WizardMotion.LocalSwapExitMillis, easing = WizardMotion.ExitEasing)) +
            shrinkVertically(tween(WizardMotion.PageExitMillis + 30, easing = WizardMotion.ExitEasing)),
    ) { content() }
}

/**
 * 全应用统一的弹窗弹簧弹出动效：明显而利落的 0.88× → 1.0× 弹性绽放 + 14dp 轻上浮 + 淡入。
 */
@Composable
internal fun Modifier.dialogEnter(): Modifier {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val progress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, WizardMotion.DialogSpring)
    }
    return this.graphicsLayer {
        val value = progress.value
        alpha = value.coerceIn(0f, 1f)
        val scale = 0.88f + 0.12f * value
        scaleX = scale
        scaleY = scale
        translationY = (1f - value) * 14.dp.toPx()
    }
}

/**
 * 极简黑白胶囊进度条（带平滑补间 + 柔和流光呼吸扫光）。
 */
@Composable
internal fun SmoothProgressBar(
    progress: Float?,
    running: Boolean,
    done: Boolean = false,
    modifier: Modifier = Modifier,
    height: Dp = 7.dp,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val determinate = done || (progress != null && progress > 0.005f)
    val targetFraction = when {
        done -> 1f
        progress != null -> progress.coerceIn(0f, 1f)
        else -> 0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.ProgressSpring,
        label = "progress-fill",
    )

    val sweepAlpha by animateFloatAsState(
        targetValue = if (running) 1f else 0f,
        animationSpec = tween(durationMillis = 220, easing = WizardMotion.EnterEasing),
        label = "progress-sweep-alpha",
    )
    val sweepState = if ((running || sweepAlpha > 0.01f) && !reducedMotion) {
        val infinite = rememberInfiniteTransition(label = "progress-sweep")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1280, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "sweep-phase",
        )
    } else null

    val trackColor = P.line
    val fillColor = P.ink
    val sheenColor = P.inverse.copy(alpha = 0.34f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(50))
    ) {
        val sweep = sweepState?.value ?: 0f
        val radius = size.height / 2f
        val corner = CornerRadius(radius, radius)
        drawRoundRect(color = trackColor, size = size, cornerRadius = corner)

        if (determinate) {
            val fillWidth = (size.width * animatedFraction).coerceAtLeast(if (animatedFraction > 0f) size.height else 0f)
            if (fillWidth > 0f) {
                drawRoundRect(
                    color = fillColor,
                    size = Size(fillWidth, size.height),
                    cornerRadius = corner,
                )
                if (running && !reducedMotion && fillWidth > size.height * 2f) {
                    val band = (fillWidth * 0.36f).coerceIn(32.dp.toPx(), 120.dp.toPx())
                    val center = -band + (fillWidth + band * 2f) * sweep
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = listOf(Color.Transparent, sheenColor, Color.Transparent),
                            startX = center - band / 2f,
                            endX = center + band / 2f,
                        ),
                        size = Size(fillWidth, size.height),
                        cornerRadius = corner,
                    )
                }
            }
        } else if (running || sweepAlpha > 0.01f) {
            val eased = CubicBezierEasing(0.4f, 0f, 0.2f, 1f).transform(sweep)
            val segWidth = size.width * (0.24f + 0.16f * sin(eased * PI).toFloat())
            val startX = -segWidth + (size.width + segWidth) * eased
            drawRoundRect(
                color = fillColor.copy(alpha = sweepAlpha),
                topLeft = Offset(startX, 0f),
                size = Size(segWidth, size.height),
                cornerRadius = corner,
            )
        }
    }
}

/**
 * 步骤卡片顶部的状态胶囊徽章：运行态带双层脉冲点，完成态用高对比反白胶囊 + 绘出对勾。
 */
@Composable
internal fun StatusBadgePill(state: String, modifier: Modifier = Modifier) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isRunning = state == "RUNNING" || state == "WAIT_AUTH" || state == "WAIT_STORAGE"
    val isDone = state == "DONE"
    val isFailed = state == "FAILED"

    val label = when (state) {
        "DONE" -> "本步骤已完成"
        "RUNNING" -> "正在执行"
        "WAIT_AUTH" -> "等待 Root 授权"
        "WAIT_STORAGE" -> "等待文件访问权限"
        "FAILED" -> "已暂停，可重试"
        "BLOCKED" -> "当前不可用"
        else -> "等待开始"
    }

    val bg by animateColorAsState(
        targetValue = when {
            isDone -> P.ink
            isRunning -> P.soft
            isFailed -> P.card
            else -> P.soft
        },
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "badge-bg",
    )
    val fg by animateColorAsState(
        targetValue = when {
            isDone -> P.inverse
            isFailed -> P.ink
            isRunning -> P.ink
            else -> P.sub
        },
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "badge-fg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (isFailed) P.ink.copy(alpha = 0.45f) else Color.Transparent,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "badge-border",
    )

    val pulseState = if (isRunning && !reducedMotion) {
        val infinite = rememberInfiniteTransition(label = "status-pulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1150, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulse-wave",
        )
    } else null

    val donePop by animateFloatAsState(
        targetValue = if (isDone || reducedMotion) 1f else 0.95f,
        animationSpec = WizardMotion.PressSpring,
        label = "badge-done-pop",
    )

    val dotColor = if (isFailed || isRunning) P.ink else P.sub.copy(alpha = 0.65f)

    Row(
        modifier = modifier
            .graphicsLayer { scaleX = donePop; scaleY = donePop }
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isDone) {
            Canvas(Modifier.size(12.dp)) {
                val check = Path().apply {
                    moveTo(size.width * 0.16f, size.height * 0.52f)
                    lineTo(size.width * 0.42f, size.height * 0.78f)
                    lineTo(size.width * 0.86f, size.height * 0.26f)
                }
                drawPath(
                    path = check,
                    color = fg,
                    style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        } else {
            Canvas(Modifier.size(12.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                val pulse = pulseState?.value
                if (isRunning && pulse != null) {
                    val ringRadius = 3.2.dp.toPx() + 3.2.dp.toPx() * pulse
                    drawCircle(
                        color = dotColor.copy(alpha = (1f - pulse) * 0.48f),
                        radius = ringRadius,
                        center = c,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                }
                drawCircle(color = dotColor, radius = 3.4.dp.toPx(), center = c)
            }
        }
        LocalSwap(label) { text ->
            Text(
                text = text,
                color = fg,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

internal enum class MilestoneEmblemKind { SUCCESS, RESTART }

/**
 * 里程碑页专属程序化极简庆典徽章（单次 680ms 盛放，播完即静止）：
 *
 * - SUCCESS：弹簧回弹实心圆 + 双层错峰扩散光环 + 8 道极简精密放射刻度 + 对勾路径顺滑绘出；
 * - RESTART：双环脉冲 + 重启图标丝滑 180° 回正落位。
 */
@Composable
internal fun MilestoneEmblem(
    kind: MilestoneEmblemKind,
    modifier: Modifier = Modifier,
    @DrawableRes restartIcon: Int = 0,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val progress = remember(kind) { Animatable(if (reducedMotion) 1f else 0f) }
    val discSpring = remember(kind) { Animatable(if (reducedMotion) 1f else 0.72f) }
    LaunchedEffect(kind, reducedMotion) {
        if (reducedMotion) {
            progress.snapTo(1f)
            discSpring.snapTo(1f)
        } else {
            progress.snapTo(0f)
            discSpring.snapTo(0.72f)
            coroutineScope {
                launch {
                    discSpring.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 420f))
                }
                launch {
                    progress.animateTo(1f, tween(durationMillis = 680, easing = WizardMotion.EnterEasing))
                }
            }
        }
    }

    val ink = P.ink
    val inverse = P.inverse
    val soft = P.soft
    val line = P.line

    Box(modifier.size(104.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val t = progress.value
            val discScale = discSpring.value
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = 31.dp.toPx()

            // 双层错峰外扩精密光环（单次绽放后隐去）。
            if (!reducedMotion && t < 1f) {
                val r1 = baseRadius * (1.0f + 0.56f * t)
                val a1 = (1f - t) * (1f - t) * 0.30f
                drawCircle(color = ink.copy(alpha = a1), radius = r1, center = center, style = Stroke(1.6.dp.toPx()))

                val t2 = ((t - 0.14f) / 0.86f).coerceIn(0f, 1f)
                if (t2 > 0f && t2 < 1f) {
                    val r2 = baseRadius * (1.0f + 0.72f * t2)
                    val a2 = (1f - t2) * (1f - t2) * 0.16f
                    drawCircle(color = ink.copy(alpha = a2), radius = r2, center = center, style = Stroke(1.dp.toPx()))
                }
            }

            // 8 道极简放射精密刻度：只在 SUCCESS 时绽放后柔和隐去，仪式感拉满且绝不花哨。
            if (kind == MilestoneEmblemKind.SUCCESS && !reducedMotion && t in 0.12f..0.95f) {
                val burst = ((t - 0.12f) / 0.83f).coerceIn(0f, 1f)
                val tickAlpha = sin(burst * PI).toFloat() * 0.42f
                val innerR = baseRadius * (1.16f + 0.24f * burst)
                val outerR = innerR + 6.5.dp.toPx() * (1f - burst * 0.5f)
                repeat(8) { idx ->
                    val angle = (idx * 45.0 + 22.5) * PI / 180.0
                    val dx = cos(angle).toFloat()
                    val dy = sin(angle).toFloat()
                    drawLine(
                        color = ink.copy(alpha = tickAlpha),
                        start = Offset(center.x + dx * innerR, center.y + dy * innerR),
                        end = Offset(center.x + dx * outerR, center.y + dy * outerR),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }

            when (kind) {
                MilestoneEmblemKind.SUCCESS -> {
                    drawCircle(color = ink, radius = baseRadius * discScale, center = center)
                    val drawFrac = ((t - 0.14f) / 0.56f).coerceIn(0f, 1f)
                    if (drawFrac > 0f) {
                        val r = baseRadius * discScale
                        val full = Path().apply {
                            moveTo(center.x - r * 0.34f, center.y + r * 0.02f)
                            lineTo(center.x - r * 0.07f, center.y + r * 0.28f)
                            lineTo(center.x + r * 0.36f, center.y - r * 0.24f)
                        }
                        val segment = Path()
                        val measure = PathMeasure()
                        measure.setPath(full, false)
                        measure.getSegment(0f, measure.length * drawFrac, segment, true)
                        drawPath(
                            path = segment,
                            color = inverse,
                            style = Stroke(
                                width = 3.2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
                MilestoneEmblemKind.RESTART -> {
                    drawCircle(color = soft, radius = baseRadius * discScale, center = center)
                    drawCircle(
                        color = line,
                        radius = baseRadius * discScale,
                        center = center,
                        style = Stroke(width = 1.2.dp.toPx()),
                    )
                }
            }
        }
        if (kind == MilestoneEmblemKind.RESTART && restartIcon != 0) {
            AssetIcon(
                id = restartIcon,
                description = null,
                modifier = Modifier
                    .size(28.dp)
                    .graphicsLayer {
                        val t = progress.value
                        rotationZ = if (reducedMotion) 0f else -140f * (1f - t)
                        alpha = (t / 0.4f).coerceIn(0f, 1f)
                    },
            )
        }
    }
}
