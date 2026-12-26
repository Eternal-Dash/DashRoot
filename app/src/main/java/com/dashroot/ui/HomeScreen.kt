package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal const val APP_RELEASE_DATE = "2026.12.26"

internal enum class HomeLink { CREDITS, ABOUT, SUPPORT }

/**
 * 主页公告位：版本更新说明、重大缺陷警告等。
 *
 * 没有公告时**完全不占位**（不预留空白），有公告时才插入这一条；
 * 以后要发公告，只要给 [notice] 传值即可。
 */
@Composable
private fun WarningBanner(notice: String? = null) {
    if (notice == null) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Color(0xFF151615))
            .padding(horizontal = 17.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(10.dp))
        Text(notice, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    }
}

@Composable
private fun Meta(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = P.sub, fontSize = 13.sp, maxLines = 1)
        Text(
            value,
            modifier = Modifier.weight(1f),
            color = P.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Home(
    device: DetectedDevice,
    start: (Offset) -> Unit,
    onLink: (HomeLink) -> Unit,
    wide: Boolean,
    rebootEnabled: Boolean,
    onHomeReboot: suspend (HomeRebootMode) -> Boolean,
    creditsTransition: CreditsTransition?,
    active: Boolean,
) {
    // 适度下移一点整体重心，保持首屏完整且上下留白更平衡。
    Spacer(Modifier.height(if (wide) 32.dp else 20.dp))
    Row(
        Modifier.fillMaxWidth().cascadeEnter(0, travelDp = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "DashRoot",
            modifier = Modifier.weight(1f).semantics { heading() },
            color = P.ink,
            fontSize = 42.sp,
            lineHeight = 49.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1.4).sp,
        )
        HomePowerMenu(rebootEnabled, onHomeReboot)
    }
    Spacer(Modifier.height(2.dp))
    Text(
        "确认设备信息后即可开始构建。",
        modifier = Modifier.cascadeEnter(0, travelDp = 12.dp),
        color = P.sub,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    )
    Spacer(Modifier.height(7.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .cascadeEnter(0, travelDp = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .height(20.dp)
                .clip(CircleShape)
                .background(P.ink)
                .padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "v${BuildConfig.VERSION_NAME} - $APP_RELEASE_DATE",
                color = P.inverse,
                maxLines = 1,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
    WarningBanner()
    Spacer(Modifier.height(10.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (wide && maxWidth >= 720.dp) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Hero(Modifier.weight(1.18f).fillMaxHeight().cascadeEnter(1), device.matchesPlannedRange, device.unmatchedPortedRom, active, start)
                Device(Modifier.weight(1f).fillMaxHeight().cascadeEnter(2), device)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hero(Modifier.fillMaxWidth().cascadeEnter(1), device.matchesPlannedRange, device.unmatchedPortedRom, active, start)
                Device(Modifier.fillMaxWidth().cascadeEnter(2), device)
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HomeLinkCard("致谢", "开源项目与贡献者", R.drawable.ic_credits_light, R.drawable.ic_credits_dark, creditsTransition, Modifier.cascadeEnter(3)) {
            onLink(HomeLink.CREDITS)
        }
        HomeLinkCard("了解 DashRoot", "在浏览器中打开项目主页", R.drawable.ic_info_light, R.drawable.ic_info_dark, null, Modifier.cascadeEnter(4)) { onLink(HomeLink.ABOUT) }
        HomeLinkCard("支持开发", "查看项目支持渠道", R.drawable.ic_support_light, R.drawable.ic_support_dark, null, Modifier.cascadeEnter(5)) { onLink(HomeLink.SUPPORT) }
    }
}

@Composable
private fun HomeLinkCard(
    title: String, summary: String, lightIcon: Int, darkIcon: Int, onClick: () -> Unit,
) = HomeLinkCard(title, summary, lightIcon, darkIcon, credits = null, modifier = Modifier, onClick = onClick)

@Composable
private fun HomeLinkCard(
    title: String, summary: String, lightIcon: Int, darkIcon: Int, credits: CreditsTransition?, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val dark = P.bg.red < 0.5f
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) .968f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "home-card-press",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 5f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "home-card-arrow",
    )
    val cardMotion = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (credits != null) Modifier.onGloballyPositioned { credits.cardBounds = it.boundsInRoot() } else Modifier)
    val starMotion = if (credits != null) Modifier
        .onGloballyPositioned { credits.starBounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (credits.replacingSource) 0f else 1f } else Modifier
    val titleMotion = if (credits != null) Modifier
        .onGloballyPositioned { credits.titleBounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (credits.replacingSource) 0f else 1f } else Modifier
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 66.dp)
            .then(cardMotion)
            .clip(shape).background(if (pressed) P.soft else P.card)
            .border(1.dp, P.line, shape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(if (dark) darkIcon else lightIcon, null, Modifier.size(21.dp).then(starMotion))
        }
        Column(Modifier.weight(1f)) {
            Text(title, titleMotion, color = P.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(summary, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
        AssetIcon(
            if (dark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null,
            Modifier.size(16.dp).graphicsLayer {
                alpha = if (pressed) 1f else .68f
                translationX = arrowNudge.dp.toPx()
            },
        )
    }
}

@Composable
private fun Hero(modifier: Modifier, supported: Boolean, unmatchedPortedRom: Boolean, active: Boolean, start: (Offset) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val animateAmbient = active && !reducedMotion
    val darkTheme = P.bg.red < 0.5f
    val statusIcon = when {
        supported && darkTheme -> R.drawable.ic_hero_status_match_black
        supported -> R.drawable.ic_hero_status_match_white
        darkTheme -> R.drawable.ic_hero_status_unavailable_black
        else -> R.drawable.ic_hero_status_unavailable_white
    }
    val orbitState = if (animateAmbient) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "hero-orbit")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(22_000, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "hero-orbit-deg",
        )
    } else null
    val pulseState = if (animateAmbient && supported) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "hero-pulse")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "hero-pulse-wave",
        )
    } else null

    val inverseColor = P.inverse
    val shape = RoundedCornerShape(26.dp)
    Box(modifier.clip(shape).background(P.ink)) {
        // 精密工业感背景轨道：围绕右下角徽标缓慢运转的极简黑白同心弧，状态仅在绘制阶段读取，零重组开销。
        Canvas(Modifier.matchParentSize()) {
            val orbit = orbitState?.value ?: 0f
            val pivot = Offset(size.width - 36.dp.toPx(), size.height - 24.dp.toPx())
            val strokeThin = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
            val strokeArc = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 1.25.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            val r1 = 84.dp.toPx()
            val r2 = 132.dp.toPx()
            val r3 = 186.dp.toPx()
            drawCircle(inverseColor.copy(alpha = 0.06f), radius = r1, center = pivot, style = strokeThin)
            drawCircle(inverseColor.copy(alpha = 0.045f), radius = r2, center = pivot, style = strokeThin)
            drawCircle(inverseColor.copy(alpha = 0.03f), radius = r3, center = pivot, style = strokeThin)
            drawArc(
                color = inverseColor.copy(alpha = 0.14f),
                startAngle = orbit,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(pivot.x - r2, pivot.y - r2),
                size = androidx.compose.ui.geometry.Size(r2 * 2f, r2 * 2f),
                style = strokeArc,
            )
            drawArc(
                color = inverseColor.copy(alpha = 0.10f),
                startAngle = -orbit * 0.7f + 160f,
                sweepAngle = 54f,
                useCenter = false,
                topLeft = Offset(pivot.x - r3, pivot.y - r3),
                size = androidx.compose.ui.geometry.Size(r3 * 2f, r3 * 2f),
                style = strokeArc,
            )
        }
        if (supported) {
            AssetIcon(
                statusIcon,
                "设备标识匹配",
                Modifier.align(Alignment.BottomEnd).offset(x = 18.dp, y = 22.dp).size(100.dp),
            )
        } else {
            // 需检查兼容性时在构建卡片右下角绘制极简单色问号徽标（与对号印章严格对称）
            Canvas(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 14.dp, y = 18.dp)
                    .size(96.dp),
            ) {
                val w = size.minDimension
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(
                    color = inverseColor.copy(alpha = 0.08f),
                    radius = w * 0.44f,
                    center = c,
                )
                drawCircle(
                    color = inverseColor.copy(alpha = 0.28f),
                    radius = w * 0.44f,
                    center = c,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.6.dp.toPx()),
                )
                val q = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.36f, w * 0.39f)
                    cubicTo(w * 0.36f, w * 0.22f, w * 0.64f, w * 0.22f, w * 0.64f, w * 0.39f)
                    cubicTo(w * 0.64f, w * 0.49f, w * 0.50f, w * 0.51f, w * 0.50f, w * 0.60f)
                }
                drawPath(
                    path = q,
                    color = inverseColor.copy(alpha = 0.44f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 5.4.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    ),
                )
                drawCircle(
                    color = inverseColor.copy(alpha = 0.48f),
                    radius = 3.4.dp.toPx(),
                    center = Offset(w * 0.50f, w * 0.74f),
                )
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 19.dp)) {
            Text("让复杂步骤\n变得清晰。", color = P.inverse, fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("按步骤完成 Root 构建。", color = P.inverse.copy(alpha = .72f), fontSize = 13.sp, lineHeight = 19.sp)
            Spacer(Modifier.height(9.dp))
            // 呼吸状态胶囊：一眼辨识设备是否已匹配。
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(P.inverse.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Canvas(Modifier.size(10.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val pulse = pulseState?.value
                    if (supported && pulse != null) {
                        drawCircle(
                            color = inverseColor.copy(alpha = (1f - pulse) * 0.5f),
                            radius = 2.6.dp.toPx() + 3.dp.toPx() * pulse,
                            center = c,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )
                    }
                    drawCircle(color = inverseColor.copy(alpha = if (supported) 0.92f else 0.55f), radius = 2.8.dp.toPx(), center = c)
                }
                Text(
                    when {
                        supported -> "设备标识匹配"
                        unmatchedPortedRom -> "缺少移植包 Profile"
                        else -> "兼容性未确认"
                    },
                    color = P.inverse.copy(alpha = .86f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().padding(end = 62.dp), contentAlignment = Alignment.CenterStart) {
                HeroAction(supported, unmatchedPortedRom, animateAmbient, start)
            }
        }
    }
}

@Composable
private fun HeroAction(supported: Boolean, unmatchedPortedRom: Boolean, animateAmbient: Boolean, start: (Offset) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "hero-cta-scale",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 5f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "hero-cta-arrow",
    )
    // 每 4.2 秒在按钮表面掠过一道极克制的单色流光，仅在绘制层读取，零重组开销。
    val sheenState = if (supported && animateAmbient) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "cta-sheen")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(4200, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "cta-sheen-t",
        )
    } else null
    val sheenColor = P.ink.copy(alpha = 0.11f)
    val isDark = P.bg.red < 0.5f

    Row(
        Modifier.onGloballyPositioned { origin = it.boundsInRoot().center }
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (pressed) .88f else 1f
            }
            .clip(RoundedCornerShape(15.dp))
            .background(P.inverse)
            .drawWithContent {
                drawContent()
                val sheen = sheenState?.value
                if (supported && sheen != null && sheen < 0.24f) {
                    val phase = sheen / 0.24f
                    val band = size.width * 0.45f
                    val x = -band + (size.width + band * 2f) * phase
                    drawRect(
                        brush = androidx.compose.ui.graphics.Brush.linearGradient(
                            colors = listOf(Color.Transparent, sheenColor, Color.Transparent),
                            start = Offset(x - band * 0.5f, 0f),
                            end = Offset(x + band * 0.5f, size.height),
                        ),
                    )
                }
            }
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                start(origin)
            }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            when {
                supported -> "开始构建"
                unmatchedPortedRom -> "查看无法使用原因"
                else -> "查看兼容性"
            },
            modifier = Modifier.weight(1f, fill = false),
            color = P.ink,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Spacer(Modifier.width(8.dp))
        val icon = if (isDark) R.drawable.ic_arrow_out_dark else R.drawable.ic_arrow_out_light
        AssetIcon(icon, null, Modifier.size(16.dp).graphicsLayer { translationX = arrowNudge.dp.toPx() })
    }
}
@Composable
private fun Device(modifier: Modifier, device: DetectedDevice) {
    val isDark = P.bg.red < 0.5f
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 20.dp, vertical = 17.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(P.soft), contentAlignment = Alignment.Center) {
                AssetIcon(if (isDark) R.drawable.ic_device_dark else R.drawable.ic_device_light, null, Modifier.size(23.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("当前设备", color = P.sub, fontSize = 11.sp)
                Text(device.name, color = P.ink, fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
            }
            device.runningSlot?.let { slot ->
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(P.soft)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(P.ink))
                    Text("${slot.label} 槽", color = P.ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(11.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(11.dp))
        Meta("型号", device.model)
        Spacer(Modifier.height(7.dp))
        Meta("系统", device.system)
        Spacer(Modifier.height(7.dp))
        Meta("内核", shortKernelRelease(device.kernelRelease))
        Spacer(Modifier.height(7.dp))
        Meta("设备状态", when {
            device.unmatchedPortedRom -> "移植系统 · 缺少 Re98260 Profile"
            device.confirmedPortedTarget -> "已确认 Y700 四代 · 移植系统"
            device.support == DeviceSupport.IN_PLANNED_RANGE -> "标识匹配 · 支持范围内"
            device.suspectedPortedTarget -> "比例与 Profile 匹配 · 需确认机型"
            device.support == DeviceSupport.OUTSIDE_PLANNED_RANGE -> "未通过适配检查"
            else -> "未检测到"
        })
    }
}
