package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
internal fun ActualStep(card: StepCardSnapshot) {
    val step = card.step
    val state = card.state
    val kpmEnabled = card.kpmDecision == KpmDecision.ENABLED
    val spec = remember(step, card.singleStage, card.manager, kpmEnabled) {
        step.description(card.singleStage, card.manager, kpmEnabled)
    }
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
                "DONE" -> stepDoneText(step, card.singleStage, kpmEnabled) ?: card.message.ifBlank { fallback }
                "READY" -> stepWaitingText(step, kpmEnabled, card.manager) ?: card.message.ifBlank { fallback }
                else -> card.message.ifBlank { fallback }
            }
            // 运行中高频进度/百分比原地稳态渲染不闪烁；仅在离散状态切换时做轻柔过渡。
            if (state == "RUNNING") {
                Text(
                    text = detail,
                    color = P.sub,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LocalSwap(detail, modifier = Modifier.fillMaxWidth()) { text ->
                    Text(
                        text = text,
                        color = P.sub,
                        fontSize = 14.sp,
                        lineHeight = 22.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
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
                when (step) {
                    JourneyStep.KPM_RESIGN -> {
                        SlotMetaPill(
                            label = "签名方式",
                            value = "链式 CHAIN(boot)",
                            modifier = Modifier.weight(1f),
                        )
                        SlotMetaPill(
                            label = "输出产物",
                            value = "FinalProduct/boot",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    JourneyStep.KPM_MODULE -> {
                        SlotMetaPill(
                            label = "安装通道",
                            value = card.manager,
                            modifier = Modifier.weight(1f),
                        )
                        SlotMetaPill(
                            label = "内置模块",
                            value = "KPatch-Next v0.0.1",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    JourneyStep.DEVICE -> {
                        SlotMetaPill(
                            label = "起始运行槽",
                            value = card.taskSlot.ifBlank { "未确认" }.let { if (it == "A" || it == "B") "$it 槽" else it },
                            modifier = Modifier.weight(1f),
                        )
                        SlotMetaPill(
                            label = "计划选用",
                            value = card.plannedBackendCode.ifBlank { "待检测" },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    else -> {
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
