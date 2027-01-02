package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val BootStageEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * DashRoot 专属启动镜像操作与 AOSP 链式重签高规格动画弹窗：
 * 统一承载五大 boot 分区原子流水线（启用底座 / 静态嵌入 / 补签 boot / 卸载底座 / 还原备份）：
 * - 顶部定制暗色精密矢量动效舞台：随当前阶段实时切换内核分层、注入/脱壳、AOSP 签名锁闭、双弧回读核验与完成态对勾动效；
 * - 中段竖向联通步骤轨道：带错峰非线性入场与平滑进度百分比；
 * - 全程无光污染，坚持纯黑白灰工业仪器美学。
 */
@Composable
internal fun KpmBootOperationDialog(
    kind: KpmBootOperationKind,
    slotLabel: String,
    progress: KpmBootStepProgress?,
    running: Boolean,
    pendingModules: List<KpmEmbeddedModule>,
    backupLabel: String,
    onStart: () -> Unit,
    onReboot: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    val finished = progress?.finished == true
    val succeeded = progress?.succeeded == true
    val failed = finished && !succeeded

    var entered by remember { mutableStateOf(reducedMotion) }
    LaunchedEffect(Unit) { entered = true }

    val smoothFraction by animateFloatAsState(
        targetValue = when {
            succeeded -> 1f
            failed -> 0f
            progress != null -> progress.fraction.coerceIn(0f, 1f)
            else -> 0f
        },
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 420, easing = BootStageEase),
        label = "kpm-boot-fraction",
    )

    val stageTag = when {
        succeeded -> "VERIFIED · READY TO REBOOT"
        failed && progress?.wrotePartition == true -> "WRITE INTERRUPTED · DO NOT REBOOT"
        failed -> "ABORTED · BACKUP INTACT"
        running -> "STEP ${(progress?.stepIndex ?: 0) + 1} / 5 · RUNNING"
        else -> "AOSP CHAINED SIGNING PIPELINE"
    }

    Dialog(
        onDismissRequest = { if (!running) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !running,
            dismissOnClickOutside = !running,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(28.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. 顶部暗色工业精密动效舞台
            KpmBootStageBanner(
                kind = kind,
                stageTag = stageTag,
                title = kind.title,
                slotLabel = slotLabel,
                stepIndex = progress?.stepIndex ?: -1,
                running = running,
                succeeded = succeeded,
                failed = failed,
                fraction = smoothFraction,
                reducedMotion = reducedMotion,
            )

            // 2. 摘要上下文提示（执行前展示作用范围，执行中/后展示实时阶段详情）
            val summaryText = when {
                progress != null -> progress.detail
                kind == KpmBootOperationKind.APPLY_EMBEDDED && pendingModules.isNotEmpty() ->
                    "本次写入后将静态嵌入 ${pendingModules.size} 个模块：${pendingModules.joinToString("、") { it.name }}，并自动执行 AOSP 链式重签。"
                kind == KpmBootOperationKind.APPLY_EMBEDDED ->
                    "本次将清空所有已嵌入模块并仅保留纯净 KPM 内核底座，自动执行 AOSP 链式重签。"
                kind == KpmBootOperationKind.RESTORE_BACKUP && backupLabel.isNotBlank() ->
                    "目标还原镜像：$backupLabel。写回前会先备份当前现场并核验 AOSP 链式签名。"
                else -> kind.subtitle
            }

            AnimatedContent(
                targetState = summaryText,
                transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
                label = "kpm-boot-summary",
            ) { msg ->
                Text(
                    text = msg,
                    color = if (failed) P.ink else P.sub,
                    fontSize = 12.5.sp,
                    lineHeight = 18.5.sp,
                    fontWeight = if (failed) FontWeight.SemiBold else FontWeight.Normal,
                )
            }

            // 3. 竖向联通 5 步流水线轨道（错峰非线性入场）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                kind.steps.forEachIndexed { idx, label ->
                    val curIdx = progress?.stepIndex ?: -1
                    val stepDone = succeeded || (curIdx > idx && !failed)
                    val stepActive = running && curIdx == idx
                    val stepFailed = failed && curIdx == idx

                    val rowEnter by animateFloatAsState(
                        targetValue = if (entered) 1f else 0f,
                        animationSpec = tween(
                            durationMillis = if (reducedMotion) 0 else 280 + idx * 45,
                            easing = BootStageEase,
                        ),
                        label = "step-enter-$idx",
                    )

                    KpmPipelineStepRow(
                        index = idx,
                        label = label,
                        isLast = idx == kind.steps.lastIndex,
                        done = stepDone,
                        active = stepActive,
                        failed = stepFailed,
                        reducedMotion = reducedMotion,
                        modifier = Modifier.graphicsLayer {
                            alpha = rowEnter
                            translationX = (1f - rowEnter) * 14.dp.toPx()
                        },
                    )
                }
            }

            // 若有备份路径或成功完成，展示极简留底条
            val backupPath = progress?.backupPath.orEmpty()
            if (backupPath.isNotBlank() && finished) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(P.bg)
                        .border(1.dp, P.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("写前备份留底", color = P.sub, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = backupPath.substringAfterLast('/'),
                        color = P.ink,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 4. 底部动作按钮区
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    !running && !finished -> {
                        KpmModalActionButton(
                            label = "取消",
                            primary = false,
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                        KpmModalActionButton(
                            label = if (kind == KpmBootOperationKind.UNINSTALL_BASE) "确认卸载并重签" else "确认并开始",
                            primary = true,
                            enabled = true,
                            modifier = Modifier.weight(1.35f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onStart()
                            },
                        )
                    }
                    running -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .clip(CircleShape)
                                .background(P.soft)
                                .border(1.dp, P.line, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "正在执行原子流水线，请勿关闭或断电… ${(smoothFraction * 100).toInt()}%",
                                color = P.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    succeeded -> {
                        KpmModalActionButton(
                            label = "稍后重启",
                            primary = false,
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                        KpmModalActionButton(
                            label = "立即重启生效",
                            primary = true,
                            enabled = true,
                            modifier = Modifier.weight(1.35f),
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onReboot()
                            },
                        )
                    }
                    else -> {
                        KpmModalActionButton(
                            label = "关闭",
                            primary = false,
                            enabled = true,
                            modifier = Modifier.weight(1f),
                            onClick = onDismiss,
                        )
                        if (progress?.wrotePartition != true) {
                            KpmModalActionButton(
                                label = "重试",
                                primary = true,
                                enabled = true,
                                modifier = Modifier.weight(1.1f),
                                onClick = onStart,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpmBootStageBanner(
    kind: KpmBootOperationKind,
    stageTag: String,
    title: String,
    slotLabel: String,
    stepIndex: Int,
    running: Boolean,
    succeeded: Boolean,
    failed: Boolean,
    fraction: Float,
    reducedMotion: Boolean,
) {
    val shape = RoundedCornerShape(20.dp)
    val bgBrush = remember {
        Brush.linearGradient(listOf(Color(0xFF141518), Color(0xFF1E2025), Color(0xFF131417)))
    }

    val inf = if (!reducedMotion) rememberInfiniteTransition(label = "kpm-stage-motion") else null
    val orbitPhase = inf?.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "kpm-stage-orbit",
    )?.value ?: 0.25f

    val successReveal by animateFloatAsState(
        targetValue = if (succeeded) 1f else 0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 0 else 520, easing = BootStageEase),
        label = "kpm-success-reveal",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(126.dp)
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = stageTag,
                        color = Color.White.copy(alpha = 0.54f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp,
                        maxLines = 1,
                    )
                    Text(
                        text = title,
                        modifier = Modifier.semantics { heading() },
                        color = Color.White,
                        fontSize = 20.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 底部细长进度槽 + 槽位铭牌
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "目标分区 · boot ($slotLabel 槽)",
                            color = Color.White.copy(alpha = 0.65f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = when {
                                succeeded -> "100%"
                                failed -> "已中止"
                                running -> "${(fraction * 100).toInt()}%"
                                else -> "待执行"
                            },
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(Color.White),
                        )
                    }
                }
            }

            // 右侧精密几何仪器动效画布（92×92）
            Canvas(Modifier.size(90.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val rOuter = size.minDimension * 0.44f
                val rInner = size.minDimension * 0.30f
                val strokeBold = 2.4.dp.toPx()
                val strokeFine = 1.4.dp.toPx()

                // 外基础精密环
                drawCircle(
                    color = Color.White.copy(alpha = 0.14f),
                    radius = rOuter,
                    center = Offset(cx, cy),
                    style = Stroke(width = strokeFine),
                )

                when {
                    succeeded -> {
                        // 完成态：单圈实线扩散呼吸 + 流畅绘制实心对勾
                        drawCircle(
                            color = Color.White.copy(alpha = 0.92f * successReveal),
                            radius = rOuter,
                            center = Offset(cx, cy),
                            style = Stroke(width = strokeBold),
                        )
                        val check = Path().apply {
                            val x1 = cx - rInner * 0.56f
                            val y1 = cy + rInner * 0.04f
                            val x2 = cx - rInner * 0.10f
                            val y2 = cy + rInner * 0.48f
                            val x3 = cx + rInner * 0.64f
                            val y3 = cy - rInner * 0.42f
                            moveTo(x1, y1)
                            val seg1 = (successReveal * 2f).coerceIn(0f, 1f)
                            lineTo(x1 + (x2 - x1) * seg1, y1 + (y2 - y1) * seg1)
                            if (successReveal > 0.5f) {
                                val seg2 = ((successReveal - 0.5f) * 2f).coerceIn(0f, 1f)
                                lineTo(x2 + (x3 - x2) * seg2, y2 + (y3 - y2) * seg2)
                            }
                        }
                        drawPath(
                            path = check,
                            color = Color.White,
                            style = Stroke(width = 3.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }

                    failed -> {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.45f),
                            radius = rOuter,
                            center = Offset(cx, cy),
                            style = Stroke(width = strokeBold),
                        )
                        val d = rInner * 0.48f
                        drawLine(Color.White, Offset(cx - d, cy - d), Offset(cx + d, cy + d), 2.8.dp.toPx(), StrokeCap.Round)
                        drawLine(Color.White, Offset(cx + d, cy - d), Offset(cx - d, cy + d), 2.8.dp.toPx(), StrokeCap.Round)
                    }

                    running -> {
                        // 运行中：按步骤展示不同仪器轨迹（备份扫描 / 分层注入 / AOSP 链式锁环 / 双弧校验）
                        val sweepAngle = orbitPhase * 360f
                        drawArc(
                            color = Color.White,
                            startAngle = sweepAngle - 90f,
                            sweepAngle = if (stepIndex >= 3) 210f else 118f,
                            useCenter = false,
                            topLeft = Offset(cx - rOuter, cy - rOuter),
                            size = Size(rOuter * 2f, rOuter * 2f),
                            style = Stroke(width = strokeBold, cap = StrokeCap.Round),
                        )
                        if (stepIndex >= 3) {
                            // AOSP 重签/回读阶段：内侧反向校验弧 + 锁芯方核
                            drawArc(
                                color = Color.White.copy(alpha = 0.60f),
                                startAngle = -sweepAngle * 1.4f,
                                sweepAngle = 140f,
                                useCenter = false,
                                topLeft = Offset(cx - rInner, cy - rInner),
                                size = Size(rInner * 2f, rInner * 2f),
                                style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round),
                            )
                            val boxS = 14.dp.toPx()
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(cx - boxS / 2f, cy - boxS / 2f),
                                size = Size(boxS, boxS),
                                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                style = Stroke(width = 2.dp.toPx()),
                            )
                            drawCircle(Color.White, radius = 2.2.dp.toPx(), center = Offset(cx, cy))
                        } else {
                            // 备份 / 解包 / 注入阶段：三层内核薄片做呼吸分层动画
                            val wave = sin(orbitPhase * 2f * PI).toFloat()
                            val gap = (8.dp.toPx() + 3.5.dp.toPx() * wave) * (if (kind == KpmBootOperationKind.UNINSTALL_BASE) 1.15f else 1f)
                            val slabW = 30.dp.toPx()
                            val slabH = 5.dp.toPx()
                            for (layer in -1..1) {
                                val ly = cy + layer * gap - slabH / 2f
                                val alpha = if (layer == 0) 1f else 0.45f
                                drawRoundRect(
                                    color = Color.White.copy(alpha = alpha),
                                    topLeft = Offset(cx - slabW / 2f, ly),
                                    size = Size(slabW, slabH),
                                    cornerRadius = CornerRadius(slabH / 2f, slabH / 2f),
                                )
                            }
                        }
                    }

                    else -> {
                        // 预审待机态：优雅静态内核三层结构 + 轻缓呼吸轨道弧
                        val breath = sin(orbitPhase * 2f * PI).toFloat()
                        drawArc(
                            color = Color.White.copy(alpha = 0.65f),
                            startAngle = -55f + breath * 14f,
                            sweepAngle = 110f,
                            useCenter = false,
                            topLeft = Offset(cx - rOuter, cy - rOuter),
                            size = Size(rOuter * 2f, rOuter * 2f),
                            style = Stroke(width = strokeBold, cap = StrokeCap.Round),
                        )
                        val dotRad = Math.toRadians((-55f + 110f + breath * 14f).toDouble())
                        drawCircle(
                            color = Color.White,
                            radius = 2.6.dp.toPx(),
                            center = Offset(
                                cx + rOuter * cos(dotRad).toFloat(),
                                cy + rOuter * sin(dotRad).toFloat(),
                            ),
                        )
                        val slabW = 30.dp.toPx()
                        val slabH = 5.dp.toPx()
                        val gap = 9.dp.toPx() + 1.2.dp.toPx() * breath
                        for (layer in -1..1) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = if (layer == 0) 0.95f else 0.36f),
                                topLeft = Offset(cx - slabW / 2f, cy + layer * gap - slabH / 2f),
                                size = Size(slabW, slabH),
                                cornerRadius = CornerRadius(slabH / 2f, slabH / 2f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KpmPipelineStepRow(
    index: Int,
    label: String,
    isLast: Boolean,
    done: Boolean,
    active: Boolean,
    failed: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val nodeBg by animateColorAsState(
        targetValue = when {
            done || active -> P.ink
            else -> P.card
        },
        animationSpec = tween(220),
        label = "step-node-bg",
    )
    val spin = if (active && !reducedMotion) {
        rememberInfiniteTransition(label = "step-spin").animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
            label = "step-spin-deg",
        ).value
    } else 0f

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 左侧联通圆点轨道
        Box(
            modifier = Modifier.width(24.dp).fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val lineColor = if (done) P.ink else P.line
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .padding(top = 22.dp)
                        .width(1.6.dp)
                        .fillMaxHeight()
                        .background(lineColor),
                )
            }
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(nodeBg)
                    .then(if (!done && !active) Modifier.border(1.dp, P.line, CircleShape) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    done -> {
                        val fg = P.inverse
                        Canvas(Modifier.size(11.dp)) {
                            val p = Path().apply {
                                moveTo(size.width * 0.16f, size.height * 0.52f)
                                lineTo(size.width * 0.42f, size.height * 0.78f)
                                lineTo(size.width * 0.86f, size.height * 0.24f)
                            }
                            drawPath(p, fg, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                    active -> {
                        val fg = P.inverse
                        Canvas(Modifier.size(12.dp)) {
                            drawArc(
                                color = fg,
                                startAngle = spin,
                                sweepAngle = 220f,
                                useCenter = false,
                                style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    }
                    failed -> {
                        Text("×", color = P.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    else -> {
                        Text(
                            text = "${index + 1}",
                            color = P.sub,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }

        // 右侧步骤名称 + 状态字
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(top = 2.dp, bottom = if (isLast) 2.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = if (done || active || failed) P.ink else P.sub,
                fontSize = 13.5.sp,
                fontWeight = if (active || done) FontWeight.SemiBold else FontWeight.Normal,
            )
            when {
                active -> Text("进行中", color = P.ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                done -> Text("已完成", color = P.sub, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                failed -> Text("失败", color = P.ink, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun KpmModalActionButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "kpm-modal-btn-scale",
    )
    Box(
        modifier = modifier
            .height(46.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (primary) P.ink else P.soft)
            .then(if (primary) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (primary) P.inverse else P.ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
