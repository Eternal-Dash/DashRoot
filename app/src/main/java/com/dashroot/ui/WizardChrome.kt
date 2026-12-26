package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun BuildHeader(flow: Flow, stage: Int?, singleStage: Boolean, step: Int?, total: Int, progressFraction: Float) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val animatedProgress by animateFloatAsState(
        targetValue = progressFraction.coerceIn(0f, 1f),
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "header-progress",
    )
    val stageTag = when {
        flow == Flow.COMPLETE -> "已完成"
        singleStage && flow in setOf(Flow.PREPARE1, Flow.RUN1, Flow.DONE2, Flow.RESTART2) -> "单阶段直通"
        stage == 1 -> "第一阶段"
        stage == 2 -> "第二阶段"
        else -> "准备"
    }
    val stepCounter = when {
        stage == null -> null
        step != null -> "$step / $total"
        singleStage && flow in setOf(Flow.PREPARE1, Flow.DONE2, Flow.RESTART2) -> "单阶段 · 1 次重启"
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
                text = "创生构建",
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
    backEnabled: Boolean = true,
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
                        val effectiveBackEnabled = backEnabled && !busy
                        val pressScale by animateFloatAsState(
                            targetValue = if (pressed && effectiveBackEnabled && !reducedMotion) 0.96f else 1f,
                            animationSpec = WizardMotion.PressSpring,
                            label = "back-scale",
                        )
                        Row(
                            Modifier
                                .heightIn(min = 46.dp)
                                .graphicsLayer {
                                    scaleX = pressScale
                                    scaleY = pressScale
                                    alpha = when {
                                        !effectiveBackEnabled -> 0.42f
                                        pressed -> 0.80f
                                        else -> 1f
                                    }
                                }
                                .shadow(
                                    elevation = if (effectiveBackEnabled) 4.dp else 0.dp,
                                    shape = CircleShape,
                                    ambientColor = Color.Black.copy(alpha = 0.14f),
                                    spotColor = Color.Black.copy(alpha = 0.18f),
                                )
                                .clip(CircleShape)
                                .background(if (effectiveBackEnabled) P.card else P.soft)
                                .border(1.dp, P.line, CircleShape)
                                .clickable(
                                    interactionSource = source,
                                    indication = null,
                                    enabled = effectiveBackEnabled && acceptTaps,
                                    role = Role.Button,
                                    onClick = onBack,
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AssetIcon(
                                id = if (P == Dark) R.drawable.ic_back_dark else R.drawable.ic_back_light,
                                description = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = shownLabel.value,
                                color = if (effectiveBackEnabled) P.ink else P.sub,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.Medium,
                            )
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
internal fun BuildTitle(
    title: String,
    detail: String,
    center: Boolean = false,
    titleModifier: Modifier = Modifier,
    detailModifier: Modifier = Modifier,
) {
    val alignment = if (center) TextAlign.Center else TextAlign.Start
    Text(
        text = title,
        modifier = titleModifier.fillMaxWidth().semantics { heading() },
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
        modifier = detailModifier.fillMaxWidth(),
        color = P.sub,
        fontSize = 14.sp,
        lineHeight = 22.sp,
        textAlign = alignment,
    )
}
