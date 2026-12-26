package com.dashroot.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BadgeEntry = CubicBezierEasing(0.14f, 0.96f, 0.24f, 1f)
private val TitleEntry = CubicBezierEasing(0.18f, 0.92f, 0.24f, 1f)
private val DetailEntry = CubicBezierEasing(0.22f, 0.88f, 0.26f, 1f)
private val PanelEntry = CubicBezierEasing(0.18f, 0.94f, 0.24f, 1f)

@Composable
private fun Modifier.stageBadge() = background(
    if (P == Dark) Color(0xFF282B2D) else Color(0xFFDFDFDA), CircleShape,
).border(1.dp, if (P == Dark) Color(0xFF3A3E42) else Color(0xFFCBCBC4), CircleShape)

@Composable
internal fun StagePreparation(
    stage: Int,
    singleStage: Boolean,
    manager: String,
    steps: List<PreviewStep>,
    split: Boolean,
) {
    val isSingleTrack = stage == 1 && singleStage
    TwoPane(
        split = split,
        introduction = {
            Box(
                Modifier
                    .guideEntrance(stage, 0, 560, BadgeEntry, fromX = 64.dp)
                    .stageBadge()
                    .padding(horizontal = 11.dp, vertical = 5.dp),
            ) {
                Text(
                    text = if (isSingleTrack) "单阶段直通 · 共 ${steps.size} 步" else "阶段 $stage / 2 · 共 ${steps.size} 步",
                    color = P.ink.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Spacer(Modifier.height(14.dp))
            BuildTitle(
                title = if (stage == 1) "创生构建已就绪" else "第二阶段已就绪",
                titleModifier = Modifier.guideEntrance(stage, 25, 700, TitleEntry, fromX = 88.dp),
                detailModifier = Modifier.guideEntrance(stage, 50, 840, DetailEntry, fromX = 112.dp),
                detail = when {
                    isSingleTrack -> "当前系统原生信任 AOSP 签名，全程走单阶段直通：完成设备核对、获取临时 Root、提取原厂镜像、修补 $manager 镜像、可选配置 KPM 支持并写入最终镜像，只需重启一次设备。"
                    stage == 1 -> "本阶段将完成设备核对、获取临时 Root、提取原厂分区镜像、换钥重签并写入当前运行槽，完成后需重启一次设备。"
                    else -> "重启后临时 Root 已失效，本阶段会重新获取一次，再修补 $manager 镜像、可选配置 KPM 支持并写入最终镜像。"
                },
            )
        },
        supporting = {
            StageStepsPreviewCard(
                title = if (isSingleTrack) "「本次流程内容」" else "「本阶段内容」",
                modifier = Modifier.guideEntrance(stage, 35, 760, PanelEntry, fromX = (-92).dp, fromScale = 0.975f),
                steps = steps,
            )
        },
    )
}

/**
 * 准备页右侧的流程步骤预览卡：
 * - 统一把步骤列表视口高度限制在接近双阶段第一阶段（6 步）的体量内，避免单阶段直通或后续扩展步骤把卡片撑得过高；
 * - 超过视口时自动呈现上下轻渐隐边缘，支持用户随时手动上下滑动；
 * - 无操作闲置后以轻柔匀速自动往返滚动展示全部步骤，用户触碰或拖动即刻暂停把控制权还给用户。
 */
@Composable
private fun StageStepsPreviewCard(
    modifier: Modifier,
    title: String,
    steps: List<PreviewStep>,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val listScroll = rememberScrollState()
    val dragged by listScroll.interactionSource.collectIsDraggedAsState()
    var lastTouchUptime by remember { mutableLongStateOf(0L) }
    val canScroll by remember { derivedStateOf { listScroll.maxValue > 0 } }

    LaunchedEffect(listScroll, steps.size, dragged, reducedMotion, lastTouchUptime) {
        if (reducedMotion || dragged) return@LaunchedEffect
        // 等首帧完成测量，拿到真实的 maxValue。
        withFrameNanos { }
        withFrameNanos { }
        if (listScroll.maxValue <= 0) return@LaunchedEffect
        val initialDelay = if (lastTouchUptime == 0L) 2000L else 2800L
        delay(initialDelay)
        while (true) {
            val max = listScroll.maxValue
            if (max <= 0) break

            if (listScroll.value < max) {
                val dist = max - listScroll.value
                val downMs = (dist * 24L).coerceIn(2200L, 9500L).toInt()
                listScroll.animateScrollTo(max, tween(durationMillis = downMs, easing = LinearEasing))
                delay(1800L)
            }

            val upMs = (listScroll.value * 10L).coerceIn(1100L, 3200L).toInt()
            listScroll.animateScrollTo(0, tween(durationMillis = upMs, easing = FastOutSlowInEasing))
            delay(2400L)
        }
    }

    val cardBg = P.card
    val lineColor = P.line

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(cardBg)
            .border(1.dp, P.line, RoundedCornerShape(24.dp))
            .padding(20.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                title, modifier = Modifier.weight(1f), color = P.ink,
                fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp,
            )
            if (canScroll) {
                Box(
                    Modifier
                        .stageBadge()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "可滚动 · ${steps.size} 步",
                        color = P.ink.copy(alpha = 0.82f),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 248.dp, max = 304.dp)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        lastTouchUptime = SystemClock.uptimeMillis()
                    }
                }
                .drawWithContent {
                    drawContent()
                    val fadeH = 22.dp.toPx()
                    if (listScroll.canScrollBackward) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(cardBg, Color.Transparent),
                                startY = 0f,
                                endY = fadeH,
                            ),
                            topLeft = Offset.Zero,
                            size = Size(size.width, fadeH),
                        )
                    }
                    if (listScroll.canScrollForward) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, cardBg),
                                startY = size.height - fadeH,
                                endY = size.height,
                            ),
                            topLeft = Offset(0f, size.height - fadeH),
                            size = Size(size.width, fadeH),
                        )
                    }
                }
                .verticalScroll(listScroll),
        ) {
            Box(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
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
    }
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
