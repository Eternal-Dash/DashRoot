package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.res.Configuration
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 纯逻辑横屏判定（双维度核验，便于单测并避免自由窗口/分屏误判）：
 * - 以实际可用视口宽高比为主（宽 > 高 且至少宽出 24dp）；
 * - 极窄方屏回退参考系统 orientation。
 */
internal fun isLandscapeViewport(widthDp: Float, heightDp: Float, orientation: Int): Boolean {
    if (widthDp <= 0f || heightDp <= 0f) {
        return orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    if (widthDp > heightDp + 24f) return true
    if (heightDp > widthDp + 24f) return false
    return orientation == Configuration.ORIENTATION_LANDSCAPE
}

/** 欢迎页哪些页码执行强制横屏门禁：第 1 页（0）与最后 1 页（LAST_PAGE）。 */
internal fun requiresLandscapeOnboardingGate(page: Int): Boolean =
    page == 0 || page == LAST_PAGE

/**
 * 极简单色「请横屏使用」全屏引导画面：
 * - 纯粹双色（墨黑 + 留白）厚重几何线条，摒弃虚线环与杂灰堆砌；
 * - 实心厚边框平板轮廓以非线性阻尼顺滑翻转 90° 并微微落定，右侧单段粗弧线箭头指引旋转方向；
 * - 横屏后自动放行，亦支持点击「重新检测横屏状态」即时复查。
 */
@Composable
internal fun OnboardingLandscapeGateScreen(
    isFinalPage: Boolean,
    viewportWidthDp: Int,
    viewportHeightDp: Int,
    recheckHint: String?,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    val btnSource = remember { MutableInteractionSource() }
    val btnPressed by btnSource.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (btnPressed && !reducedMotion) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "landscape-recheck-scale",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(P.bg)
            .padding(horizontal = 32.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // 极简顶部状态提示（去杂色、去冗长英文噪音）
            Text(
                text = if (isFinalPage) "终审方向检查" else "横屏模式",
                color = P.sub,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.6.sp,
            )

            // 雕塑感纯黑白厚线条平板旋转动效
            AnimatedTabletRotateVisual(
                reducedMotion = reducedMotion,
                modifier = Modifier.size(196.dp),
            )

            // 主标题与简洁说明
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = if (isFinalPage) "请保持横屏进入主页" else "请将平板横屏使用",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 27.sp,
                    lineHeight = 34.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = if (isFinalPage) {
                        "DashRoot 围绕横屏双栏排版设计，请横向握持平板或开启自动旋转后再进入主页。"
                    } else {
                        "DashRoot 围绕横屏双栏排版设计，旋转平板至横屏后将自动放行。"
                    },
                    color = P.sub,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                )
            }

            // 克制单行状态条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.card)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "当前为竖屏方向",
                        color = P.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = recheckHint ?: "旋转后自动通过，或点击下方手动复检",
                        color = P.sub,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Text(
                    text = "${viewportWidthDp} × ${viewportHeightDp}",
                    color = P.sub,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Spacer(Modifier.height(2.dp))

            // 实心黑色重新检测胶囊
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .graphicsLayer { scaleX = btnScale; scaleY = btnScale }
                    .clip(CircleShape)
                    .background(P.ink)
                    .clickable(
                        interactionSource = btnSource,
                        indication = null,
                        role = Role.Button,
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onRecheck()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "重新检测横屏状态",
                    color = P.inverse,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private val RotateEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val ReturnEase = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

/**
 * 纯黑白工业极简平板翻转动画：
 * - 无杂色、无虚线圆环、无碎刻度；
 * - 厚重 3.4dp 实心轮廓 + 极简底条 + 3.0dp 单段弧线方向箭头；
 * - 3.2s 周期：竖屏蓄势 → 非线性翻转 -90° → 横屏落定轻弹 → 柔和复位。
 */
@Composable
private fun AnimatedTabletRotateVisual(
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val ink = P.ink
    val card = P.card

    val cycle = if (!reducedMotion) {
        val inf = rememberInfiniteTransition(label = "tablet-rotate-cycle")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "tablet-rotate-t",
        )
    } else null

    Canvas(modifier = modifier) {
        val t = cycle?.value ?: 0.56f
        val cx = size.width / 2f
        val cy = size.height / 2f
        val pivot = Offset(cx, cy)

        // 0.00..0.14 竖屏停留
        // 0.14..0.52 非线性旋转 0° -> -90°
        // 0.52..0.80 横屏定格（伴极轻弹性落定）
        // 0.80..0.95 顺滑复位 -90° -> 0°
        val rotProgress = when {
            t < 0.14f -> 0f
            t < 0.52f -> RotateEase.transform((t - 0.14f) / 0.38f)
            t < 0.80f -> 1f
            t < 0.95f -> 1f - ReturnEase.transform((t - 0.80f) / 0.15f)
            else -> 0f
        }
        val angleDeg = -90f * rotProgress

        // 横屏落定瞬间做极克制的 2.5% 质感呼吸缩放（绝不闪烁）
        val settleScale = if (t in 0.52f..0.72f) {
            val u = (t - 0.52f) / 0.20f
            1f + 0.028f * sin(u * PI).toFloat()
        } else 1f

        // 1. 粗实利落的单段 90° 逆时针旋转指引弧（纯黑色、3.0dp 线条）
        val arcRadius = size.minDimension * 0.43f
        val arcAlpha = (0.90f - 0.58f * rotProgress).coerceIn(0.28f, 0.92f)
        val arcStart = -14f
        val arcSweep = -68f * (0.45f + 0.55f * (1f - rotProgress * 0.45f))
        val arcStroke = 3.0.dp.toPx()
        drawArc(
            color = ink.copy(alpha = arcAlpha),
            startAngle = arcStart,
            sweepAngle = arcSweep,
            useCenter = false,
            topLeft = Offset(cx - arcRadius, cy - arcRadius),
            size = Size(arcRadius * 2f, arcRadius * 2f),
            style = Stroke(width = arcStroke, cap = StrokeCap.Round),
        )
        // 弧尾厚实箭头
        val tipRad = Math.toRadians((arcStart + arcSweep).toDouble())
        val tipX = cx + arcRadius * cos(tipRad).toFloat()
        val tipY = cy + arcRadius * sin(tipRad).toFloat()
        val head = Path().apply {
            moveTo(tipX - 8.dp.toPx(), tipY + 1.2.dp.toPx())
            lineTo(tipX, tipY)
            lineTo(tipX + 2.8.dp.toPx(), tipY + 8.dp.toPx())
        }
        drawPath(
            path = head,
            color = ink.copy(alpha = arcAlpha),
            style = Stroke(width = arcStroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // 2. 纯黑白厚边框平板实体（宽 42% × 高 60%，旋转 -90° 即成大气横屏比例）
        val bodyW = size.minDimension * 0.40f
        val bodyH = size.minDimension * 0.60f
        val bodyLeft = cx - bodyW / 2f
        val bodyTop = cy - bodyH / 2f
        val corner = CornerRadius(15.dp.toPx(), 15.dp.toPx())
        val frameStroke = 3.4.dp.toPx()

        scale(scale = settleScale, pivot = pivot) {
            rotate(degrees = angleDeg, pivot = pivot) {
                // 纯白内底
                drawRoundRect(
                    color = card,
                    topLeft = Offset(bodyLeft, bodyTop),
                    size = Size(bodyW, bodyH),
                    cornerRadius = corner,
                )
                // 厚实墨黑外框
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(bodyLeft, bodyTop),
                    size = Size(bodyW, bodyH),
                    cornerRadius = corner,
                    style = Stroke(width = frameStroke),
                )

                // 顶部极简摄像头实点
                drawCircle(
                    color = ink,
                    radius = 2.2.dp.toPx(),
                    center = Offset(cx, bodyTop + 9.5.dp.toPx()),
                )

                // 底部极简实心导航条（厚重利落，随横屏到位略微加宽强调）
                val barW = bodyW * (0.34f + 0.10f * rotProgress)
                val barH = 3.2.dp.toPx()
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(cx - barW / 2f, bodyTop + bodyH - 11.dp.toPx()),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barH / 2f, barH / 2f),
                )
            }
        }
    }
}
