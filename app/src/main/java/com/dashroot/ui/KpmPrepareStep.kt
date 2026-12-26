package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun KpmPreparePane(
    card: StepCardSnapshot,
    onKpmDecision: (KpmDecision) -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val decision = card.kpmDecision
    val enabled = decision == KpmDecision.ENABLED
    val skipped = decision == KpmDecision.SKIPPED
    val state = card.state
    val locked = state == "RUNNING"
    val showDeterminate = card.progress > 0.005f || state == "DONE"
    val pct = if (state == "DONE") 100 else (card.progress.coerceIn(0f, 1f) * 100f).toInt()
    var rechooseAfterFailure by remember(card.stage, card.stepIndex) { mutableStateOf(false) }
    LaunchedEffect(state) {
        if (state == "RUNNING" || state == "READY") rechooseAfterFailure = false
    }
    // 选方案阶段只展示选项大卡片；点击确认开始修补后，选项大卡片移出屏幕，流程卡片从下方升起取代原位，一屏无滚动。
    val showProcessCard = enabled && state != "READY" && !(state == "FAILED" && rechooseAfterFailure)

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
        BuildTitle(
            title = "配置 KPM 支持",
            detail = if (showProcessCard) "正在使用 KPatch-Next 0.13.5-2 修补原厂 boot.img" else "可选启用 KPatch-Next 内核补丁支持（LKM 方案）",
        )
        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = showProcessCard,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else if (targetState) {
                    // 确认开启后：原选项大卡片向左移出屏幕，流程卡片从下方平滑升起落位。
                    val enter = slideInVertically(
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 300f),
                        initialOffsetY = { (it * 0.85f).roundToInt() },
                    ) + fadeIn(tween(260, delayMillis = 80, easing = WizardMotion.EnterEasing))
                    val exit = slideOutHorizontally(
                        animationSpec = tween(300, easing = WizardMotion.ExitEasing),
                        targetOffsetX = { -(it + 160) },
                    ) + fadeOut(tween(200, easing = WizardMotion.ExitEasing))
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                } else {
                    // 失败后点「重新选择」返回：流程卡片向下淡出，选项卡片从左侧回到原位。
                    val enter = slideInHorizontally(
                        animationSpec = spring(dampingRatio = 0.88f, stiffness = 320f),
                        initialOffsetX = { -(it / 2) },
                    ) + fadeIn(tween(240, delayMillis = 60, easing = WizardMotion.EnterEasing))
                    val exit = slideOutVertically(
                        animationSpec = tween(220, easing = WizardMotion.ExitEasing),
                        targetOffsetY = { it / 2 },
                    ) + fadeOut(tween(180, easing = WizardMotion.ExitEasing))
                    (enter togetherWith exit).using(SizeTransform(clip = false))
                }
            },
            label = "kpm-stage-swap",
        ) { inProcess ->
            if (!inProcess) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    KpmDecisionOptionCard(
                        title = "开启 KPM 支持",
                        tag = "KPatch-Next",
                        subtitle = "修补原厂 boot.img 并插入链式重签与模块安装，最终写入 boot、init_boot 与 vbmeta。",
                        selected = enabled,
                        enabled = !locked,
                        onClick = { onKpmDecision(KpmDecision.ENABLED) },
                    )
                    KpmDecisionOptionCard(
                        title = "跳过，仅固化管理器",
                        tag = "精简流程",
                        subtitle = "不改动 boot 分区，直接处理 ${card.manager} 镜像并仅写入 init_boot 与 vbmeta。",
                        selected = skipped,
                        enabled = !locked,
                        onClick = { onKpmDecision(KpmDecision.SKIPPED) },
                    )
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(24.dp))
                        .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                        .padding(22.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        StatusBadgePill(state)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (state == "FAILED") {
                                Text(
                                    text = "重新选择",
                                    color = P.sub,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(P.soft)
                                        .clickable(role = Role.Button) { rechooseAfterFailure = true }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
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
                    }
                    Spacer(Modifier.height(14.dp))
                    val detail = when (state) {
                        "DONE" -> card.message.ifBlank { "boot.img 已完成 KPatch-Next 修补并写入 PatchedImage/boot.img，下一步将进行链式重签。" }
                        else -> card.message.ifBlank { "正在调用 KPatch-Next 工具链修补内核镜像…" }
                    }
                    LocalSwap(detail, modifier = Modifier.fillMaxWidth()) { text ->
                        Text(text, color = P.sub, fontSize = 14.sp, lineHeight = 22.sp)
                    }
                    LocalReveal(state == "RUNNING") {
                        Column(Modifier.fillMaxWidth()) {
                            Spacer(Modifier.height(16.dp))
                            SmoothProgressBar(
                                progress = card.progress,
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
                            label = "修补源",
                            value = "FactoryImage/boot",
                            modifier = Modifier.weight(1f),
                        )
                        SlotMetaPill(
                            label = "修补产物",
                            value = "PatchedImage/boot",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KpmDecisionOptionCard(
    title: String,
    tag: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val dark = P == Dark
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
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
        label = "kpm-choice-scale",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) P.ink else P.line,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "kpm-choice-border",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.65f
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
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    color = P.ink,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(P.soft)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = tag,
                        color = P.sub,
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = subtitle,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }
        AssetIcon(radio, null, Modifier.size(22.dp))
    }
}
