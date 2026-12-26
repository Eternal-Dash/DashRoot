package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 平板横屏左侧的锚定步骤轨：同阶段推进时整轨不重绘、不晃动，
 * 开启 KPM 时在「配置 KPM 支持」下方丝滑插入「链式重签启动镜像」与「安装 KPatch-Next 模块」两行，
 * 脊线与高亮滑块按每行真实布局坐标连续跟随，插拔过渡期间零错位。
 */
@Composable
internal fun StageStepperRail(
    flow: Flow,
    stage: Int,
    singleStage: Boolean,
    kpmEnabled: Boolean,
    needsShizuku: Boolean,
    order: List<JourneyStep>,
    currentStep: JourneyStep,
    currentIndex: Int,
    stepState: String,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val density = LocalDensity.current
    val rowHeight = 44.dp
    val rowGap = 4.dp
    val rowHeightPx = with(density) { rowHeight.toPx() }
    val rowGapPx = with(density) { rowGap.toPx() }
    val stridePx = rowHeightPx + rowGapPx

    val supportsKpmInsert = flow == Flow.RUN2 || (flow == Flow.RUN1 && singleStage)
    val railTemplate = remember(flow, singleStage, supportsKpmInsert) {
        journeySteps(flow, singleStage, kpmEnabled = supportsKpmInsert, needsShizuku = true)
    }
    val rowTops = remember(flow, singleStage) { mutableStateMapOf<JourneyStep, Float>() }
    val railScroll = rememberScrollState()

    val targetTopPx = rowTops[currentStep] ?: (currentIndex.coerceAtLeast(0) * stridePx)
    val activeTopPx by animateFloatAsState(
        targetValue = targetTopPx,
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "rail-active-top",
    )
    LaunchedEffect(currentStep, kpmEnabled, needsShizuku, targetTopPx) {
        val desired = (targetTopPx - stridePx * 1.5f).coerceAtLeast(0f).roundToInt()
        if (reducedMotion) railScroll.scrollTo(desired) else railScroll.animateScrollTo(desired)
    }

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
            LocalSwap(
                targetState = "${currentIndex + 1} / ${order.size}",
                alignment = Alignment.CenterEnd,
                verticalDrift = 3.dp,
            ) { counter ->
                Text(
                    text = counter,
                    color = P.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(10.dp))

        val lineColor = P.line
        val inkColor = P.ink
        val travelFrac = (abs(activeTopPx - targetTopPx) / stridePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val stretchDp = if (reducedMotion) 0.dp else (9f * sin(travelFrac * PI).toFloat()).dp

        Box(
            Modifier
                .fillMaxWidth()
                .verticalScroll(railScroll),
        ) {
            Box(Modifier.fillMaxWidth()) {
                // 物理滑移高亮胶囊 + 液态拉伸：按当前激活步骤真实 Y 坐标滑移。
                if (order.isNotEmpty()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(rowHeight)
                            .graphicsLayer {
                                translationY = activeTopPx
                                scaleY = 1f + stretchDp.toPx() / rowHeight.toPx()
                            }
                            .clip(RoundedCornerShape(14.dp))
                            .background(P.soft)
                    )
                }
                // 背景脊线 + 动态推进脊线：严格对齐首项中心到末项中心与当前激活项中心。
                if (order.size > 1) {
                    val firstCenterY = (rowTops[order.first()] ?: 0f) + rowHeightPx / 2f
                    val lastCenterY = (rowTops[order.last()] ?: (order.lastIndex * stridePx)) + rowHeightPx / 2f
                    val activeCenterY = (activeTopPx + rowHeightPx / 2f).coerceIn(firstCenterY, lastCenterY.coerceAtLeast(firstCenterY))
                    Canvas(Modifier.matchParentSize()) {
                        val x = 22.dp.toPx()
                        if (lastCenterY > firstCenterY) {
                            drawLine(
                                color = lineColor,
                                start = Offset(x, firstCenterY),
                                end = Offset(x, lastCenterY),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                            if (activeCenterY > firstCenterY + 0.5f) {
                                drawLine(
                                    color = inkColor,
                                    start = Offset(x, firstCenterY),
                                    end = Offset(x, activeCenterY),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }

                Column(Modifier.fillMaxWidth()) {
                    railTemplate.forEachIndexed { templateIdx, itemStep ->
                        val isKpmExtra = itemStep == JourneyStep.KPM_RESIGN || itemStep == JourneyStep.KPM_MODULE
                        val isShizukuExtra = itemStep == JourneyStep.SHIZUKU_ACTIVATE
                        val isDynamicExtra = isKpmExtra || isShizukuExtra
                        val visible = (!isKpmExtra || kpmEnabled) && (!isShizukuExtra || needsShizuku)
                        val activeIdx = order.indexOf(itemStep)
                        var lastShownNumber by remember(itemStep) { mutableIntStateOf(templateIdx + 1) }
                        if (activeIdx >= 0) lastShownNumber = activeIdx + 1
                        val finished = activeIdx >= 0 && (activeIdx < currentIndex || (activeIdx == currentIndex && stepState == "DONE"))
                        val active = activeIdx == currentIndex
                        val isLast = templateIdx == railTemplate.lastIndex

                        if (isDynamicExtra) {
                            AnimatedVisibility(
                                visible = visible,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { coords ->
                                        if (visible) rowTops[itemStep] = coords.positionInParent().y
                                    },
                                enter = if (reducedMotion) {
                                    fadeIn(tween(0))
                                } else {
                                    expandVertically(
                                        animationSpec = WizardMotion.ContentSizeSpring,
                                        expandFrom = Alignment.Top,
                                    ) + fadeIn(
                                        tween(240, delayMillis = 45, easing = WizardMotion.EnterEasing),
                                    ) + slideInHorizontally(
                                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 360f),
                                        initialOffsetX = { -it / 5 },
                                    )
                                },
                                exit = if (reducedMotion) {
                                    fadeOut(tween(0))
                                } else {
                                    shrinkVertically(
                                        animationSpec = WizardMotion.ContentSizeSpring,
                                        shrinkTowards = Alignment.Top,
                                    ) + fadeOut(tween(150, easing = WizardMotion.ExitEasing))
                                },
                            ) {
                                StepperRailRow(
                                    step = itemStep,
                                    number = lastShownNumber,
                                    finished = finished,
                                    active = active,
                                    running = active && stepState == "RUNNING",
                                    kpmBadge = isKpmExtra,
                                    rowHeight = rowHeight,
                                    bottomGap = if (isLast) 0.dp else rowGap,
                                )
                            }
                        } else {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .onGloballyPositioned { coords ->
                                        rowTops[itemStep] = coords.positionInParent().y
                                    },
                            ) {
                                StepperRailRow(
                                    step = itemStep,
                                    number = lastShownNumber,
                                    finished = finished,
                                    active = active,
                                    running = active && stepState == "RUNNING",
                                    kpmBadge = false,
                                    rowHeight = rowHeight,
                                    bottomGap = if (isLast) 0.dp else rowGap,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepperRailRow(
    step: JourneyStep,
    number: Int,
    finished: Boolean,
    active: Boolean,
    running: Boolean,
    kpmBadge: Boolean,
    rowHeight: Dp,
    bottomGap: Dp,
) {
    val titleColor by animateColorAsState(
        targetValue = when {
            active -> P.ink
            finished -> P.ink.copy(alpha = 0.78f)
            else -> P.sub
        },
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "step-row-title-${step.name}",
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(rowHeight)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StepNodeDot(
                index = number,
                finished = finished,
                active = active,
                running = running,
            )
            Text(
                text = step.title,
                color = titleColor,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (kpmBadge) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (active) P.card else P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(50))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = "KPM",
                        color = P.sub,
                        fontSize = 9.sp,
                        lineHeight = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (bottomGap > 0.dp) Spacer(Modifier.height(bottomGap))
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
