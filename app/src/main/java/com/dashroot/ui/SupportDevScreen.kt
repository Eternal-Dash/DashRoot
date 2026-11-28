package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val SUPPORT_REPO_URL = "https://github.com/Eternal-Dash/DashRoot"

internal enum class SupportWay(
    val index: String,
    val code: String,
    val title: String,
    val shortLabel: String,
    val headline: String,
    val body: String,
    val extraNote: String,
) {
    COMMENT(
        index = "01",
        code = "LEAVE A NOTE",
        title = "留句评论",
        shortLabel = "评论区留句话",
        headline = "在评论区留下一句真实反馈",
        body = "比起任何打赏，您的一句“实测可用”、机型系统版本记录或体验建议，都会被认真看到，也能帮助后来折腾的机友少走弯路。",
        extraNote = "已为您按当前设备信息整理好一段自然留言模板，可直接一键复制后按需微调。",
    ),
    SHARE(
        index = "02",
        code = "SPREAD THE WORD",
        title = "推荐分享",
        shortLabel = "介绍给需要的机友",
        headline = "把 DashRoot 介绍给需要的朋友",
        body = "如果身边有同机型朋友正在找稳妥的免解 Root 工具，或在社区、交流群里看到有人求助，顺手提一句 DashRoot，便是对维护者最大的鼓励。",
        extraNote = "支持直接唤起系统分享面板，也可一键复制开源仓库地址。",
    ),
    GITHUB(
        index = "03",
        code = "OPEN SOURCE",
        title = "点亮星标",
        shortLabel = "GitHub Star",
        headline = "前往开源仓库点亮一颗星",
        body = "DashRoot 始终以 GNU GPL-3.0 协议免费开源，不设付费墙也不接受赞助。若您使用 GitHub，点亮仓库 Star 或提出改进建议同样意义非凡。",
        extraNote = "由 EternalDash(恒定破折号) 开发与持续维护，项目构想由 Analytical_CN 发起。",
    ),
}

private data class StarSpark(
    val angle: Float,
    val speedDp: Float,
    val sizeDp: Float,
    val kind: Int, // 0 = sharp 4-point micro-star, 1 = needle ray, 2 = diamond
    val birthSec: Float,
    val lifeSec: Float,
    val spin: Float,
)

private data class StarWave(
    val birthSec: Float,
    val lifeSec: Float,
    val strokeDp: Float,
)

private class AstrolabeKineticEngine {
    var clockSec by mutableFloatStateOf(0f)
    val sparks = mutableStateListOf<StarSpark>()
    val waves = mutableStateListOf<StarWave>()
    var beamFlashBirthSec by mutableFloatStateOf(-10f)

    fun fireResonance(seed: Int) {
        val now = clockSec
        beamFlashBirthSec = now
        waves.add(StarWave(now, 0.96f, 1.8f))
        waves.add(StarWave(now + 0.09f, 1.12f, 1.15f))
        waves.add(StarWave(now + 0.19f, 1.28f, 0.8f))

        // 28 颗沿主轴与对角轴爆发的精密星芒粒子
        val count = 28
        for (i in 0 until count) {
            val axisBias = if (i < 8) {
                (i * 45f) * (PI.toFloat() / 180f) + sin(i * 3.7f + seed) * 0.07f
            } else {
                ((i - 8).toFloat() / 20f) * (2f * PI.toFloat()) + (seed * 0.41f) + sin(i * 7.13f) * 0.12f
            }
            val tier = when (i % 3) {
                0 -> 1.0f
                1 -> 0.72f
                else -> 0.48f
            }
            val speed = 152f * tier + (absFrac(sin(i * 5.19f + seed * 1.7f)) * 54f)
            sparks.add(
                StarSpark(
                    angle = axisBias,
                    speedDp = speed,
                    sizeDp = when (i % 3) {
                        0 -> 5.6f
                        1 -> 9.5f
                        else -> 3.4f
                    },
                    kind = i % 3,
                    birthSec = now + (i % 4) * 0.012f,
                    lifeSec = 0.82f + (i % 5) * 0.09f,
                    spin = (if (i % 2 == 0) 1f else -1f) * (70f + (i % 4) * 38f),
                ),
            )
        }
        while (sparks.size > 110) sparks.removeAt(0)
        while (waves.size > 16) waves.removeAt(0)
    }

    fun step(nowSec: Float) {
        clockSec = nowSec
        sparks.removeAll { nowSec - it.birthSec > it.lifeSec }
        waves.removeAll { nowSec - it.birthSec > it.lifeSec }
    }

    private fun absFrac(v: Float): Float {
        val a = if (v < 0f) -v else v
        return a - a.toInt()
    }
}

internal fun buildSupportCommentTemplate(device: DetectedDevice): String {
    val modelTag = if (device.zuxosVersion != null) {
        "${device.name}(${device.system})"
    } else {
        device.name
    }
    return "用 DashRoot 在 $modelTag 上实测顺利完成，步骤清楚、校验安心，推荐给有免解 Root 需要的机友！"
}

internal fun buildSupportShareText(device: DetectedDevice): String =
    "推荐一款简洁安心的免解 Root 编排工具 DashRoot(免费开源，不设打赏)。" +
        (if (device.zuxosVersion != null) "刚在 ${device.name} ${device.system} 上体验顺手。" else "") +
        "项目地址：$SUPPORT_REPO_URL"

/**
 * 雕塑级全屏「支持开发」展陈页（与「致谢」星图同源双生设计语言，零卡片堆砌）：
 *
 * - 整屏开放画布 + 瑞士精密星盘游标刻度 + 8 棱切面复合四角星（含快门拖影虚像、45° 反向镂空副星与光学中心孔径）；
 * - 支持直接拖拽星盘产生多景深磁吸视差回弹，轻触中央星芒触发星轨脉冲波、28 粒子轴向爆发、副星旋转绽放与触觉反馈；
 * - 三颗周边轨道星点（留句评论 / 推荐分享 / 点亮星标）按需呼出悬浮侧滑面板执行真实操作，主画面始终保持纯净克制的画廊级留白。
 */
@Composable
internal fun SupportDevScreen(
    device: DetectedDevice,
    onBack: () -> Unit,
    initialSelectedWay: SupportWay? = null,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val inspection = LocalInspectionMode.current
    val reducedMotion = inspection || !ValueAnimator.areAnimatorsEnabled()
    val palette = P
    val isDark = palette.bg.red < 0.5f

    var selectedWayName by rememberSaveable { mutableStateOf(initialSelectedWay?.name) }
    var sheetOpen by rememberSaveable { mutableStateOf(initialSelectedWay != null) }
    var panelMounted by remember { mutableStateOf(initialSelectedWay != null) }
    val selectedWay = selectedWayName?.let { name -> SupportWay.entries.firstOrNull { it.name == name } }

    var sentimentCount by remember { mutableIntStateOf(0) }
    var copiedComment by remember { mutableStateOf(false) }
    var copiedRepo by remember { mutableStateOf(false) }

    val engine = remember { AstrolabeKineticEngine() }
    val pageEnter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val sheetReveal = remember { Animatable(if (initialSelectedWay != null) 1f else 0f) }
    val starPulse = remember { Animatable(1f) }
    val starKickDeg = remember { Animatable(0f) }
    val filigreeFlare = remember { Animatable(0f) }

    // 拖拽磁吸视差双弹簧：主星紧跟，快门拖影虚像略滞后，形成真实动力学分离。
    val dragOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val ghostOffset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }

    // 打开悬浮操作面板时，返回键优先收起面板而不是直接退出页面。
    BackHandler(enabled = sheetOpen) { sheetOpen = false }
    BackHandler(enabled = !sheetOpen) { onBack() }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            pageEnter.snapTo(1f)
        } else {
            pageEnter.animateTo(1f, tween(420, easing = WizardMotion.EnterEasing))
        }
    }

    // 165Hz 物理与星盘时钟
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) return@LaunchedEffect
        var startNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (startNanos == 0L) startNanos = frameNanos
                engine.step((frameNanos - startNanos) / 1_000_000_000f)
            }
        }
    }

    LaunchedEffect(sheetOpen) {
        if (sheetOpen) {
            panelMounted = true
            if (!reducedMotion) {
                withFrameNanos { }
                withFrameNanos { }
            }
        }
        if (reducedMotion) {
            sheetReveal.snapTo(if (sheetOpen) 1f else 0f)
        } else {
            sheetReveal.animateTo(
                targetValue = if (sheetOpen) 1f else 0f,
                animationSpec = if (sheetOpen) tween(290, easing = WizardMotion.EnterEasing) else tween(200, easing = WizardMotion.ExitEasing),
            )
        }
        if (!sheetOpen) panelMounted = false
    }

    LaunchedEffect(copiedComment) {
        if (copiedComment) {
            delay(2400)
            copiedComment = false
        }
    }
    LaunchedEffect(copiedRepo) {
        if (copiedRepo) {
            delay(2400)
            copiedRepo = false
        }
    }

    fun fireStarResonance() {
        sentimentCount++
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (!reducedMotion) {
            engine.fireResonance(sentimentCount)
            scope.launch {
                starPulse.snapTo(0.86f)
                starPulse.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 420f))
            }
            scope.launch {
                val target = starKickDeg.value + 45f
                starKickDeg.animateTo(target, spring(dampingRatio = 0.56f, stiffness = 260f))
            }
            scope.launch {
                filigreeFlare.snapTo(1f)
                filigreeFlare.animateTo(0f, tween(760, easing = WizardMotion.EnterEasing))
            }
        }
    }

    fun selectWay(way: SupportWay) {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        selectedWayName = way.name
        sheetOpen = true
    }

    fun copyText(label: String, text: String, onDone: () -> Unit) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onDone()
    }

    fun shareRecommendation() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "DashRoot · 免解 Root 编排工具")
            putExtra(Intent.EXTRA_TEXT, buildSupportShareText(device))
        }
        try {
            context.startActivity(Intent.createChooser(shareIntent, "分享 DashRoot 给朋友"))
        } catch (_: Exception) {
            copyText("DashRoot 推荐语", buildSupportShareText(device)) {
                Toast.makeText(context, "未找到可用分享入口，已为您复制推荐语。", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun openRepo() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_REPO_URL)))
        } catch (_: Exception) {
            Toast.makeText(context, "没有可用的浏览器，暂时打不开仓库页面。", Toast.LENGTH_SHORT).show()
        }
    }

    val whisperText = when (sentimentCount) {
        0 -> "轻触中央星芒送出一份免费心意 · 点击周边星点查看支持方式"
        1 -> "这份心意已稳稳收下，一分都不用花 · 欢迎点击周边星点留句评论"
        2 -> "谢谢您的惦记，能为您省下折腾时间就是最好的回报"
        3 -> "若用得顺手，在评论区留个脚印、顺手推荐给机友便胜过千金"
        else -> "已珍藏您的第 $sentimentCount 份心意 · 感谢一路同行与口碑相传"
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(palette.bg)
            .navigationBarsPadding(),
    ) {
        val broad = maxWidth >= 720.dp
        val gutter = if (broad) 46.dp else 22.dp

        // 1. 建筑感极简曲线与角落准星背景（与致谢页同源视觉语言）
        SupportArchitecturalBackdrop(
            clockSec = engine.clockSec,
            enter = pageEnter.value,
            reducedMotion = reducedMotion,
            modifier = Modifier.matchParentSize(),
        )

        // 2. 主展陈层（零堆叠卡片，开放画布排布）
        Column(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = pageEnter.value
                    alpha = t
                    translationY = (1f - t) * 14.dp.toPx()
                },
        ) {
            // 顶部极简栏
            SupportHeaderBar(
                gutter = gutter,
                isDark = isDark,
                sentimentCount = sentimentCount,
                reducedMotion = reducedMotion,
                onBack = onBack,
            )

            // 开放式杂志刊头（无卡片外框）
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = gutter)
                    .padding(top = if (broad) 16.dp else 8.dp),
            ) {
                Text(
                    "心意已收下，不必破费。",
                    Modifier.semantics { heading() },
                    color = palette.ink,
                    fontSize = if (broad) 31.sp else 26.sp,
                    lineHeight = if (broad) 38.sp else 33.sp,
                    letterSpacing = (-0.75).sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "DashRoot 永久免费且开源，不设打赏或赞助通道；如果它确实帮到了您，在评论区留一句话或顺手分享给有需要的朋友，便是最大的支持。",
                    color = palette.sub,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp,
                    modifier = Modifier.widthIn(max = 680.dp),
                )
            }

            // 中央雕塑级复合四角星星盘 + 三颗可点击轨道星点
            SupportAstrolabeStage(
                engine = engine,
                selectedWay = if (sheetOpen) selectedWay else null,
                sheetReveal = sheetReveal.value,
                starPulse = starPulse.value,
                starKickDeg = starKickDeg.value,
                filigreeFlare = filigreeFlare.value,
                dragOffset = dragOffset.value,
                ghostOffset = ghostOffset.value,
                enter = pageEnter.value,
                reducedMotion = reducedMotion,
                onDragDelta = { delta ->
                    if (!reducedMotion) {
                        scope.launch {
                            val clamped = Offset(
                                (dragOffset.value.x + delta.x * 0.42f).coerceIn(-68f, 68f),
                                (dragOffset.value.y + delta.y * 0.42f).coerceIn(-68f, 68f),
                            )
                            dragOffset.snapTo(clamped)
                            ghostOffset.animateTo(clamped * 0.72f, spring(dampingRatio = 0.76f, stiffness = 120f))
                        }
                    }
                },
                onDragRelease = {
                    if (!reducedMotion) {
                        scope.launch {
                            coroutineScope {
                                launch { dragOffset.animateTo(Offset.Zero, spring(dampingRatio = 0.54f, stiffness = 240f)) }
                                launch { ghostOffset.animateTo(Offset.Zero, spring(dampingRatio = 0.62f, stiffness = 130f)) }
                            }
                        }
                    }
                },
                onTapCenterStar = ::fireStarResonance,
                onSelectWay = ::selectWay,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            // 底部极简回声细栏 + 谦逊署名（无外框，纯细线与开放排版）
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = gutter)
                    .padding(bottom = if (broad) 20.dp else 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HorizontalDivider(color = palette.line.copy(alpha = 0.8f))
                if (broad) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        LocalSwap(whisperText, modifier = Modifier.weight(1f), verticalDrift = 4.dp) { text ->
                            Text(text, color = palette.sub, fontSize = 12.5.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.width(16.dp))
                        Text(
                            "EternalDash(恒定破折号) 开发与维护 · 构想发起 Analytical_CN",
                            color = palette.sub.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else {
                    LocalSwap(whisperText, alignment = Alignment.Center, verticalDrift = 4.dp, modifier = Modifier.fillMaxWidth()) { text ->
                        Text(text, color = palette.sub, fontSize = 12.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
                    }
                    Text(
                        "EternalDash(恒定破折号) 开发与维护 · 构想发起 Analytical_CN",
                        modifier = Modifier.fillMaxWidth(),
                        color = palette.sub.copy(alpha = 0.74f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        // 3. 按需呼出的悬浮操作面板（与 CreditDetailsSheet 同源设计，支持右滑关闭）
        if (selectedWay != null && panelMounted) {
            SupportDetailSheet(
                way = selectedWay,
                device = device,
                reveal = sheetReveal.asState(),
                open = sheetOpen,
                copiedComment = copiedComment,
                copiedRepo = copiedRepo,
                onSwitchWay = { next -> selectedWayName = next.name },
                onCopyComment = {
                    copyText("DashRoot 实测留言", buildSupportCommentTemplate(device)) {
                        copiedComment = true
                    }
                },
                onShare = ::shareRecommendation,
                onCopyRepo = {
                    copyText("DashRoot 项目地址", SUPPORT_REPO_URL) {
                        copiedRepo = true
                    }
                },
                onOpenRepo = ::openRepo,
                onClose = { sheetOpen = false },
            )
        }
    }
}

@Composable
private fun SupportArchitecturalBackdrop(
    clockSec: Float,
    enter: Float,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = P
    val isDark = palette.bg.red < 0.5f
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val ink = palette.ink
        val upper = Path().apply {
            moveTo(w * 0.60f, 0f)
            cubicTo(w * 0.70f, h * 0.19f, w * 0.86f, h * 0.31f, w, h * 0.27f)
        }
        val lower = Path().apply {
            moveTo(0f, h * 0.72f)
            cubicTo(w * 0.22f, h * 0.74f, w * 0.40f, h * 0.87f, w * 0.54f, h)
        }
        val topFill = Path().apply { addPath(upper); lineTo(w, 0f); close() }
        val bottomFill = Path().apply { addPath(lower); lineTo(0f, h); close() }
        val edge = if (isDark) ink.copy(alpha = 0.08f * enter) else palette.card.copy(alpha = 0.82f * enter)
        drawPath(topFill, ink.copy(alpha = 0.025f * enter))
        drawPath(bottomFill, ink.copy(alpha = 0.025f * enter))
        drawPath(upper, edge, style = Stroke(0.9.dp.toPx()))
        drawPath(lower, edge, style = Stroke(0.9.dp.toPx()))

        // 四角精密瑞士准星刻度（极淡）
        val inset = 18.dp.toPx()
        val arm = 5.dp.toPx()
        val tickColor = ink.copy(alpha = 0.14f * enter)
        listOf(
            Offset(inset, inset + 48.dp.toPx()),
            Offset(w - inset, inset + 48.dp.toPx()),
            Offset(inset, h - inset - 46.dp.toPx()),
            Offset(w - inset, h - inset - 46.dp.toPx()),
        ).forEach { pt ->
            drawLine(tickColor, Offset(pt.x - arm, pt.y), Offset(pt.x + arm, pt.y), 0.9.dp.toPx())
            drawLine(tickColor, Offset(pt.x, pt.y - arm), Offset(pt.x, pt.y + arm), 0.9.dp.toPx())
        }

        // 慢呼吸微星点缀
        val stars = listOf(
            Triple(0.14f, 0.28f, 6.5.dp.toPx()),
            Triple(0.86f, 0.19f, 8.dp.toPx()),
            Triple(0.89f, 0.74f, 6.dp.toPx()),
        )
        stars.forEachIndexed { idx, (fx, fy, r) ->
            val shimmer = if (reducedMotion) 0.15f else 0.08f + 0.14f * (0.5f + 0.5f * sin(clockSec * 1.3f + idx * 2.1f))
            drawPrecisionFourStar(Offset(w * fx, h * fy), r, 0.20f, ink.copy(alpha = shimmer * enter))
        }
    }
}

@Composable
private fun SupportHeaderBar(
    gutter: androidx.compose.ui.unit.Dp,
    isDark: Boolean,
    sentimentCount: Int,
    reducedMotion: Boolean,
    onBack: () -> Unit,
) {
    val palette = P
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "support-back-scale",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = gutter - 12.dp, end = gutter, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed) 0.72f else 1f }
                .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(if (isDark) R.drawable.ic_back_dark else R.drawable.ic_back_light, "返回", Modifier.size(20.dp))
        }
        Text("支持开发", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = palette.ink)
        Spacer(Modifier.weight(1f))
        LocalSwap(sentimentCount, alignment = Alignment.CenterEnd, verticalDrift = 6.dp) { count ->
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(if (count > 0) palette.ink else palette.soft)
                    .border(1.dp, if (count > 0) palette.ink else palette.line, CircleShape)
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(if (count > 0) palette.inverse else palette.sub),
                )
                Text(
                    if (count > 0) "已领心意 × $count · ¥0" else "ZERO DONATION · ¥0",
                    color = if (count > 0) palette.inverse else palette.sub,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.7.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

/**
 * 中央雕塑级复合四角星星盘 + 三颗可点击轨道星点。
 */
@Composable
private fun SupportAstrolabeStage(
    engine: AstrolabeKineticEngine,
    selectedWay: SupportWay?,
    sheetReveal: Float,
    starPulse: Float,
    starKickDeg: Float,
    filigreeFlare: Float,
    dragOffset: Offset,
    ghostOffset: Offset,
    enter: Float,
    reducedMotion: Boolean,
    onDragDelta: (Offset) -> Unit,
    onDragRelease: () -> Unit,
    onTapCenterStar: () -> Unit,
    onSelectWay: (SupportWay) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = P
    val density = LocalDensity.current

    val breathe = if (!reducedMotion) {
        val inf = rememberInfiniteTransition(label = "astrolabe-breathe")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(3200, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "breathe-f",
        )
    } else null

    BoxWithConstraints(modifier.clipToBounds()) {
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val wideStage = maxWidth >= 680.dp && maxHeight >= 340.dp

        // 星盘几何中心与主半径
        val baseCenter = if (wideStage) {
            Offset(widthPx * 0.44f, heightPx * 0.50f)
        } else {
            Offset(widthPx * 0.50f, heightPx * 0.42f)
        }
        val minDim = minOf(widthPx, heightPx)
        val vernierRadius = if (wideStage) {
            (minDim * 0.40f).coerceIn(with(density) { 112.dp.toPx() }, with(density) { 210.dp.toPx() })
        } else {
            (minDim * 0.35f).coerceIn(with(density) { 96.dp.toPx() }, with(density) { 168.dp.toPx() })
        }

        // 三颗轨道卫星节点的位置（宽屏分布于右侧星轨弧，竖屏/窄屏分布于星盘下方开放弧线）
        val nodePositions = remember(widthPx, heightPx, wideStage, vernierRadius) {
            if (wideStage) {
                val orbitX = (baseCenter.x + vernierRadius * 1.24f).coerceAtMost(widthPx - with(density) { 196.dp.toPx() })
                mapOf(
                    SupportWay.COMMENT to Offset(orbitX - vernierRadius * 0.14f, baseCenter.y - vernierRadius * 0.72f),
                    SupportWay.SHARE to Offset(orbitX + vernierRadius * 0.08f, baseCenter.y),
                    SupportWay.GITHUB to Offset(orbitX - vernierRadius * 0.14f, baseCenter.y + vernierRadius * 0.72f),
                )
            } else {
                val yTop = (baseCenter.y + vernierRadius + with(density) { 46.dp.toPx() })
                    .coerceAtMost(heightPx - with(density) { 78.dp.toPx() })
                val spread = (widthPx * 0.31f).coerceAtLeast(with(density) { 104.dp.toPx() })
                mapOf(
                    SupportWay.COMMENT to Offset(baseCenter.x - spread, yTop),
                    SupportWay.SHARE to Offset(baseCenter.x, yTop + with(density) { 22.dp.toPx() }),
                    SupportWay.GITHUB to Offset(baseCenter.x + spread, yTop),
                )
            }
        }

        // 悬浮面板滑入时，星盘镜头柔和左移并微缩，与致谢页运镜一致
        val cameraShiftX = if (wideStage) -widthPx * 0.16f * sheetReveal else 0f
        val cameraScale = 1f - 0.06f * sheetReveal
        val starTapRadius = vernierRadius * 0.62f

        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = cameraShiftX
                    scaleX = cameraScale
                    scaleY = cameraScale
                }
                .pointerInput(baseCenter, starTapRadius) {
                    detectTapGestures { tap ->
                        if (hypot(tap.x - baseCenter.x, tap.y - baseCenter.y) <= starTapRadius) {
                            onTapCenterStar()
                        }
                    }
                }
                .pointerInput(reducedMotion) {
                    if (!reducedMotion) {
                        detectDragGestures(
                            onDragEnd = onDragRelease,
                            onDragCancel = onDragRelease,
                        ) { change, dragAmount ->
                            change.consume()
                            onDragDelta(dragAmount)
                        }
                    }
                },
        ) {
            // 精密星盘 + 复合八棱切面四角星 Canvas（165Hz 零重组纯绘制）
            Canvas(Modifier.fillMaxSize()) {
                val now = engine.clockSec
                val ink = palette.ink
                val bg = palette.bg
                val line = palette.line
                val sub = palette.sub
                val b = breathe?.value ?: 0.5f

                // 多层景深偏移中心
                val outerCenter = baseCenter + dragOffset * 0.24f
                val midCenter = baseCenter + dragOffset * 0.52f
                val ghostCenter = baseCenter + ghostOffset * 1.18f + Offset(3.5.dp.toPx(), 3.5.dp.toPx())
                val starCenter = baseCenter + dragOffset

                val rVernier = vernierRadius
                val rMid = vernierRadius * 0.76f
                val rInner = vernierRadius * 0.50f
                val rStar = vernierRadius * 0.48f * starPulse * (0.985f + 0.025f * b)

                // 0. 卫星节点到中央星盘的极细导引星线 + 游走微光点
                val dashGuide = Stroke(
                    width = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx()), 0f),
                )
                nodePositions.forEach { (way, nodePos) ->
                    val isSelected = selectedWay == way
                    val dx = nodePos.x - starCenter.x
                    val dy = nodePos.y - starCenter.y
                    val dist = hypot(dx, dy).coerceAtLeast(1f)
                    val ux = dx / dist
                    val uy = dy / dist
                    val startPt = Offset(starCenter.x + ux * (rStar * 0.92f), starCenter.y + uy * (rStar * 0.92f))
                    val endPt = Offset(nodePos.x - ux * 16.dp.toPx(), nodePos.y - uy * 16.dp.toPx())
                    if (dist > rStar + 24.dp.toPx()) {
                        drawLine(
                            color = ink.copy(alpha = if (isSelected) 0.42f else 0.14f),
                            start = startPt,
                            end = endPt,
                            strokeWidth = if (isSelected) 1.3.dp.toPx() else 0.9.dp.toPx(),
                            pathEffect = if (isSelected) null else dashGuide.pathEffect,
                        )
                        // 沿导引线缓慢游走的信号光点
                        if (!reducedMotion) {
                            val travel = ((now * 0.28f + way.ordinal * 0.33f) % 1f)
                            val dotPos = Offset(
                                startPt.x + (endPt.x - startPt.x) * travel,
                                startPt.y + (endPt.y - startPt.y) * travel,
                            )
                            drawCircle(ink.copy(alpha = 0.42f * sin(travel * PI).toFloat()), 2.dp.toPx(), dotPos)
                        }
                    }
                }

                // 1. 外圈 72 刻度精密瑞士游标环（慢速顺时针旋转）
                val vernierDeg = if (reducedMotion) 12f else (now * 3.8f) % 360f
                drawCircle(line.copy(alpha = 0.95f), rVernier, outerCenter, style = Stroke(0.9.dp.toPx()))
                drawCircle(
                    ink.copy(alpha = 0.11f),
                    rVernier * 1.07f,
                    outerCenter,
                    style = Stroke(
                        width = 0.8.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 7.dp.toPx()), 0f),
                    ),
                )
                rotate(degrees = vernierDeg, pivot = outerCenter) {
                    for (i in 0 until 72) {
                        val deg = i * 5.0
                        val rad = deg * PI / 180.0
                        val isCardinal = i % 18 == 0
                        val isMajor = i % 6 == 0
                        val tickLen = when {
                            isCardinal -> 11.dp.toPx()
                            isMajor -> 6.5.dp.toPx()
                            else -> 3.2.dp.toPx()
                        }
                        val tickAlpha = when {
                            isCardinal -> 0.46f
                            isMajor -> 0.24f
                            else -> 0.11f
                        }
                        val cs = cos(rad).toFloat()
                        val sn = sin(rad).toFloat()
                        drawLine(
                            color = ink.copy(alpha = tickAlpha),
                            start = Offset(outerCenter.x + cs * (rVernier - tickLen), outerCenter.y + sn * (rVernier - tickLen)),
                            end = Offset(outerCenter.x + cs * rVernier, outerCenter.y + sn * rVernier),
                            strokeWidth = if (isCardinal) 1.3.dp.toPx() else 0.85.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }

                // 2. 解构偏心轨道断弧 + 双轨道伴星节点
                val arcDeg1 = if (reducedMotion) 32f else (now * 10.5f) % 360f
                val arcDeg2 = if (reducedMotion) 204f else (-now * 7.2f + 160f) % 360f
                val ecc1 = midCenter + Offset(4.dp.toPx(), -3.dp.toPx())
                val ecc2 = midCenter + Offset(-3.dp.toPx(), 4.dp.toPx())

                drawCircle(ink.copy(alpha = 0.08f), rMid, ecc1, style = Stroke(0.9.dp.toPx()))
                drawArc(
                    color = ink.copy(alpha = 0.34f),
                    startAngle = arcDeg1,
                    sweepAngle = 76f,
                    useCenter = false,
                    topLeft = Offset(ecc1.x - rMid, ecc1.y - rMid),
                    size = Size(rMid * 2f, rMid * 2f),
                    style = Stroke(1.35.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = ink.copy(alpha = 0.16f),
                    startAngle = arcDeg1 + 188f,
                    sweepAngle = 44f,
                    useCenter = false,
                    topLeft = Offset(ecc1.x - rMid, ecc1.y - rMid),
                    size = Size(rMid * 2f, rMid * 2f),
                    style = Stroke(1.1.dp.toPx(), cap = StrokeCap.Round),
                )

                drawCircle(
                    ink.copy(alpha = 0.09f),
                    rInner,
                    ecc2,
                    style = Stroke(0.85.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()), 0f)),
                )
                drawArc(
                    color = ink.copy(alpha = 0.28f),
                    startAngle = arcDeg2,
                    sweepAngle = 62f,
                    useCenter = false,
                    topLeft = Offset(ecc2.x - rInner, ecc2.y - rInner),
                    size = Size(rInner * 2f, rInner * 2f),
                    style = Stroke(1.25.dp.toPx(), cap = StrokeCap.Round),
                )

                // 伴星节点
                val sat1Rad = arcDeg1 * PI / 180.0
                val sat1 = Offset(ecc1.x + cos(sat1Rad).toFloat() * rMid, ecc1.y + sin(sat1Rad).toFloat() * rMid)
                drawCircle(ink.copy(alpha = 0.85f), 2.8.dp.toPx(), sat1)
                drawCircle(ink.copy(alpha = 0.18f), 7.dp.toPx(), sat1)

                val sat2Rad = arcDeg2 * PI / 180.0
                val sat2 = Offset(ecc2.x + cos(sat2Rad).toFloat() * rInner, ecc2.y + sin(sat2Rad).toFloat() * rInner)
                drawCircle(bg, 2.6.dp.toPx(), sat2)
                drawCircle(ink.copy(alpha = 0.65f), 2.6.dp.toPx(), sat2, style = Stroke(1.2.dp.toPx()))

                // 3. 四轴精密延长准线（由四角星尖端直抵游标环）
                val beamAge = now - engine.beamFlashBirthSec
                val beamBoost = if (!reducedMotion && beamAge in 0f..0.55f) (1f - beamAge / 0.55f) * 0.42f else 0f
                val axisAlpha = 0.13f + beamBoost
                drawLine(ink.copy(alpha = axisAlpha), Offset(starCenter.x, starCenter.y - rVernier * 0.94f), Offset(starCenter.x, starCenter.y + rVernier * 0.94f), 0.9.dp.toPx())
                drawLine(ink.copy(alpha = axisAlpha), Offset(starCenter.x - rVernier * 0.94f, starCenter.y), Offset(starCenter.x + rVernier * 0.94f, starCenter.y), 0.9.dp.toPx())

                // 4. 三重错峰扩散脉冲波
                engine.waves.forEach { wave ->
                    val age = now - wave.birthSec
                    if (age in 0f..wave.lifeSec) {
                        val p = (age / wave.lifeSec).coerceIn(0f, 1f)
                        val eased = 1f - (1f - p) * (1f - p) * (1f - p)
                        val rad = rStar * 0.55f + rVernier * 1.18f * eased
                        val a = (1f - p) * (1f - p) * 0.42f
                        drawCircle(ink.copy(alpha = a), rad, starCenter, style = Stroke(wave.strokeDp.dp.toPx()))
                    }
                }

                // 5. 28 颗多形态精密星芒粒子
                engine.sparks.forEach { pt ->
                    val age = now - pt.birthSec
                    if (age in 0f..pt.lifeSec) {
                        val p = (age / pt.lifeSec).coerceIn(0f, 1f)
                        val dist = pt.speedDp.dp.toPx() * (1f - (1f - p) * (1f - p) * (1f - p))
                        val pos = Offset(starCenter.x + cos(pt.angle) * dist, starCenter.y + sin(pt.angle) * dist)
                        val a = ((1f - p) * (1f - 0.35f * p)).coerceIn(0f, 1f) * 0.82f
                        val sz = pt.sizeDp.dp.toPx() * (1f - 0.3f * p)
                        when (pt.kind) {
                            0 -> rotate(degrees = pt.spin * age, pivot = pos) {
                                drawPrecisionFourStar(pos, sz, 0.20f, ink.copy(alpha = a))
                            }
                            1 -> {
                                val tip = Offset(pos.x + cos(pt.angle) * sz, pos.y + sin(pt.angle) * sz)
                                drawLine(ink.copy(alpha = a), pos, tip, 1.3.dp.toPx(), StrokeCap.Round)
                            }
                            else -> rotate(degrees = pt.spin * age, pivot = pos) {
                                drawTinyDiamond(pos, sz, ink.copy(alpha = a))
                            }
                        }
                    }
                }

                // 6. 45° 反向镂空镂刻副星（点击时绽放并旋转）
                val minorDeg = 45f + (if (reducedMotion) 0f else -now * 5.2f) + starKickDeg
                val minorRadius = rStar * (0.64f + 0.16f * filigreeFlare)
                rotate(degrees = minorDeg, pivot = starCenter) {
                    drawPrecisionFourStarOutline(
                        center = starCenter,
                        radius = minorRadius,
                        waistRatio = 0.22f,
                        color = ink.copy(alpha = 0.28f + 0.34f * filigreeFlare),
                        strokeWidth = 1.15.dp.toPx(),
                    )
                }

                // 7. 快门拖影虚像星（Swiss Shutter-Drag Kinetic Echo）
                val ghostAlpha = 0.16f + (hypot(dragOffset.x - ghostOffset.x, dragOffset.y - ghostOffset.y) / 140f).coerceIn(0f, 0.22f)
                drawPrecisionFourStarOutline(
                    center = ghostCenter,
                    radius = rStar * 1.03f,
                    waistRatio = 0.175f,
                    color = ink.copy(alpha = ghostAlpha),
                    strokeWidth = 1.0.dp.toPx(),
                )

                // 8. 雕塑核心：八棱切面复合四角星（明暗交替切面 + 精密描边 + 光学中心孔径）
                drawFacetedCompoundFourStar(
                    center = starCenter,
                    outerRadius = rStar,
                    waistRadius = rStar * 0.23f,
                    litColor = ink,
                    shadowColor = ink.copy(alpha = 0.64f),
                    rimColor = ink,
                    coreBg = bg,
                    breathe = b,
                )

                // 中央微弱点击引导光环
                drawCircle(
                    color = sub.copy(alpha = 0.14f * (0.6f + 0.4f * b) * enter),
                    radius = rStar * 1.16f,
                    center = starCenter,
                    style = Stroke(0.8.dp.toPx()),
                )
            }

            // 三颗周边轨道星点（与致谢页节点一致的开放式排版，无卡片外框）
            nodePositions.forEach { (way, pos) ->
                val isSelected = selectedWay == way
                SupportOrbitNode(
                    way = way,
                    selected = isSelected,
                    wideStage = wideStage,
                    reducedMotion = reducedMotion,
                    onClick = { onSelectWay(way) },
                    modifier = Modifier.offset(
                        x = with(density) { pos.x.toDp() } - if (wideStage) 24.dp else 46.dp,
                        y = with(density) { pos.y.toDp() } - 24.dp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun SupportOrbitNode(
    way: SupportWay,
    selected: Boolean,
    wideStage: Boolean,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = P
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed && !reducedMotion -> 0.92f
            selected && !reducedMotion -> 1.04f
            else -> 1f
        },
        animationSpec = WizardMotion.PressSpring,
        label = "support-node-scale",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(220),
        label = "support-node-halo",
    )

    if (wideStage) {
        Row(
            modifier
                .height(48.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(14.dp))
                .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
                .padding(end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OrbitNodeStarDot(selected = selected, haloAlpha = haloAlpha, ink = palette.ink)
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        way.index,
                        color = palette.sub.copy(alpha = 0.7f),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        way.title,
                        color = palette.ink,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    )
                }
                Text(
                    way.shortLabel,
                    color = palette.sub,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    } else {
        Column(
            modifier
                .width(92.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(RoundedCornerShape(14.dp))
                .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
                .padding(bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            OrbitNodeStarDot(selected = selected, haloAlpha = haloAlpha, ink = palette.ink)
            Text(
                way.title,
                color = palette.ink,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                way.index,
                color = palette.sub.copy(alpha = 0.72f),
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

@Composable
private fun OrbitNodeStarDot(selected: Boolean, haloAlpha: Float, ink: Color) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2f, size.height / 2f)
            if (haloAlpha > 0.01f) {
                drawCircle(
                    color = ink.copy(alpha = 0.32f * haloAlpha),
                    radius = 15.dp.toPx(),
                    center = c,
                    style = Stroke(1.2.dp.toPx()),
                )
            }
            drawCircle(
                color = ink.copy(alpha = if (selected) 0.16f else 0.08f),
                radius = 10.dp.toPx(),
                center = c,
            )
            drawPrecisionFourStar(c, if (selected) 6.5.dp.toPx() else 5.2.dp.toPx(), 0.24f, ink)
        }
    }
}

/**
 * 悬浮右侧操作检查面板（与 CreditDetailsSheet 同源交互，支持右滑关闭与面板内自由切换三种方式）。
 */
@Composable
private fun SupportDetailSheet(
    way: SupportWay,
    device: DetectedDevice,
    reveal: State<Float>,
    open: Boolean,
    copiedComment: Boolean,
    copiedRepo: Boolean,
    onSwitchWay: (SupportWay) -> Unit,
    onCopyComment: () -> Unit,
    onShare: () -> Unit,
    onCopyRepo: () -> Unit,
    onOpenRepo: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = P
    val scope = rememberCoroutineScope()
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val dragX = remember { Animatable(0f) }

    LaunchedEffect(open, way) {
        if (open && dragX.value != 0f) {
            if (reducedMotion) dragX.snapTo(0f)
            else dragX.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 520f))
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 半透明遮罩（点击空白关闭）
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val dragDim = (1f - (dragX.value / 420.dp.toPx()).coerceIn(0f, 0.7f))
                    drawRect(Color.Black, alpha = 0.26f * reveal.value * dragDim)
                }
                .then(
                    if (!open) Modifier else Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    ),
                ),
        )

        BoxWithConstraints(
            Modifier.fillMaxSize().navigationBarsPadding(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val panelWidth = creditPanelWidth(maxWidth).coerceAtMost(440.dp)
            val maxCardHeight = (maxHeight - 36.dp).coerceAtLeast(320.dp)
            val cardShape = RoundedCornerShape(26.dp)
            Column(
                Modifier
                    .padding(18.dp)
                    .width(panelWidth)
                    .heightIn(max = maxCardHeight)
                    .graphicsLayer {
                        val widthPx = panelWidth.toPx()
                        val dragFrac = if (widthPx > 0f) (dragX.value / widthPx).coerceIn(0f, 1f) else 0f
                        val dismissScale = 1f - 0.045f * dragFrac
                        translationX = (1f - reveal.value) * (widthPx + 32.dp.toPx()) + dragX.value
                        scaleX = dismissScale
                        scaleY = dismissScale
                        alpha = (0.35f + 0.65f * reveal.value).coerceIn(0f, 1f)
                    }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                    .then(
                        if (!open) Modifier else Modifier.pointerInput(way) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (dragX.value > 92.dp.toPx()) onClose()
                                    else scope.launch {
                                        if (reducedMotion) dragX.snapTo(0f)
                                        else dragX.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 520f))
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        if (reducedMotion) dragX.snapTo(0f)
                                        else dragX.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 520f))
                                    }
                                },
                            ) { _, amount ->
                                scope.launch { dragX.snapTo((dragX.value + amount).coerceAtLeast(0f)) }
                            }
                        },
                    )
                    .clip(cardShape)
                    .background(palette.card)
                    .border(1.dp, palette.line, cardShape),
            ) {
                LocalSwap(way, modifier = Modifier.fillMaxWidth(), verticalDrift = 10.dp) { activeWay ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // 顶部徽章 + 关闭
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(palette.ink)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        "NO.${activeWay.index}",
                                        color = palette.inverse,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(palette.soft)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        activeWay.code,
                                        color = palette.ink,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        letterSpacing = 0.7.sp,
                                    )
                                }
                            }
                            SupportSheetCloseButton(onClose)
                        }

                        // 标题 + 正文
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                activeWay.headline,
                                Modifier.semantics { heading() },
                                color = palette.ink,
                                fontSize = 22.sp,
                                lineHeight = 28.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                activeWay.body,
                                color = palette.sub,
                                fontSize = 13.5.sp,
                                lineHeight = 21.sp,
                            )
                        }

                        // 辅助内容预览框（留言模板 / 分享信息 / 署名说明）
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.soft)
                                .border(1.dp, palette.line, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                when (activeWay) {
                                    SupportWay.COMMENT -> "实测留言参考"
                                    SupportWay.SHARE -> "推荐文案预览"
                                    SupportWay.GITHUB -> "开源与署名"
                                },
                                color = palette.ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                when (activeWay) {
                                    SupportWay.COMMENT -> buildSupportCommentTemplate(device)
                                    SupportWay.SHARE -> buildSupportShareText(device)
                                    SupportWay.GITHUB -> activeWay.extraNote
                                },
                                color = palette.sub,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                            )
                        }

                        // 主操作按钮组
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when (activeWay) {
                                SupportWay.COMMENT -> {
                                    SupportSheetButton(
                                        label = if (copiedComment) "✓ 已复制实测留言" else "复制这条实测留言",
                                        primary = true,
                                        external = false,
                                        onClick = onCopyComment,
                                    )
                                }
                                SupportWay.SHARE -> {
                                    SupportSheetButton(
                                        label = "调用系统分享推荐语",
                                        primary = true,
                                        external = false,
                                        onClick = onShare,
                                    )
                                    SupportSheetButton(
                                        label = if (copiedRepo) "✓ 已复制仓库地址" else "复制项目仓库地址",
                                        primary = false,
                                        external = false,
                                        onClick = onCopyRepo,
                                    )
                                }
                                SupportWay.GITHUB -> {
                                    SupportSheetButton(
                                        label = "前往 GitHub 开源仓库",
                                        primary = true,
                                        external = true,
                                        onClick = onOpenRepo,
                                    )
                                }
                            }
                        }

                        HorizontalDivider(color = palette.line)

                        // 底部三节点快捷切换条
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SupportWay.entries.forEach { candidate ->
                                val active = candidate == activeWay
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(CircleShape)
                                        .background(if (active) palette.ink else palette.soft)
                                        .clickable(role = Role.Tab) { onSwitchWay(candidate) }
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        candidate.title,
                                        color = if (active) palette.inverse else palette.sub,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SupportSheetCloseButton(onClick: () -> Unit) {
    val palette = P
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.90f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "support-close-scale",
    )
    Box(
        Modifier
            .size(34.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (pressed) palette.line else palette.soft)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("×", color = palette.ink, fontSize = 18.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SupportSheetButton(
    label: String,
    primary: Boolean,
    external: Boolean,
    onClick: () -> Unit,
) {
    val palette = P
    val isDark = palette.bg.red < 0.5f
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.97f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "support-sheet-btn",
    )
    val bg by animateColorAsState(
        targetValue = if (primary) palette.ink else palette.soft,
        animationSpec = tween(180),
        label = "support-btn-bg",
    )
    val fg by animateColorAsState(
        targetValue = if (primary) palette.inverse else palette.ink,
        animationSpec = tween(180),
        label = "support-btn-fg",
    )
    val arrowIcon = when {
        primary && isDark -> R.drawable.ic_arrow_out_light
        primary -> R.drawable.ic_arrow_out_dark
        isDark -> R.drawable.ic_arrow_out_dark
        else -> R.drawable.ic_arrow_out_light
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed) 0.88f else 1f }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, if (primary) palette.ink else palette.line, CircleShape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        LocalSwap(label, alignment = Alignment.Center, verticalDrift = 4.dp) { text ->
            Text(text, color = fg, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
        if (external) {
            Spacer(Modifier.width(7.dp))
            AssetIcon(arrowIcon, null, Modifier.size(14.dp))
        }
    }
}

/**
 * 雕塑级八棱切面复合四角星：
 * 将每条尖锐主星臂沿中脊拆为明/暗两块单色几何棱面（经典瑞士制表与罗盘玫瑰切面技法），
 * 外圈勾勒锐利细描边，核心嵌套反色光学孔径圆环与微呼吸核心点。
 */
private fun DrawScope.drawFacetedCompoundFourStar(
    center: Offset,
    outerRadius: Float,
    waistRadius: Float,
    litColor: Color,
    shadowColor: Color,
    rimColor: Color,
    coreBg: Color,
    breathe: Float,
) {
    val cx = center.x
    val cy = center.y
    val diag = waistRadius * 0.7071f
    val tips = listOf(
        Offset(cx, cy - outerRadius), // N
        Offset(cx + outerRadius, cy), // E
        Offset(cx, cy + outerRadius), // S
        Offset(cx - outerRadius, cy), // W
    )
    val waists = listOf(
        Offset(cx + diag, cy - diag), // NE
        Offset(cx + diag, cy + diag), // SE
        Offset(cx - diag, cy + diag), // SW
        Offset(cx - diag, cy - diag), // NW
    )

    // 8 块交替明暗切面（每个主臂左亮右暗，营造建筑棱面光影）
    for (i in 0 until 4) {
        val tip = tips[i]
        val rightWaist = waists[i]
        val leftWaist = waists[(i + 3) % 4]

        val litFacet = Path().apply {
            moveTo(cx, cy)
            lineTo(tip.x, tip.y)
            lineTo(leftWaist.x, leftWaist.y)
            close()
        }
        val shadowFacet = Path().apply {
            moveTo(cx, cy)
            lineTo(tip.x, tip.y)
            lineTo(rightWaist.x, rightWaist.y)
            close()
        }
        drawPath(litFacet, litColor)
        drawPath(shadowFacet, shadowColor)
    }

    // 外轮廓精密细描边 + 内部四条中脊高光线
    val outline = Path().apply {
        moveTo(tips[0].x, tips[0].y)
        for (i in 0 until 4) {
            lineTo(waists[i].x, waists[i].y)
            lineTo(tips[(i + 1) % 4].x, tips[(i + 1) % 4].y)
        }
        close()
    }
    drawPath(outline, rimColor, style = Stroke(1.1.dp.toPx(), join = StrokeJoin.Miter))

    tips.forEach { tip ->
        drawLine(
            color = coreBg.copy(alpha = 0.24f),
            start = center,
            end = Offset(cx + (tip.x - cx) * 0.84f, cy + (tip.y - cy) * 0.84f),
            strokeWidth = 0.8.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }

    // 核心光学孔径：反色底环 + 精细外框 + 呼吸微核
    val apertureR = outerRadius * 0.145f
    drawCircle(coreBg, apertureR, center)
    drawCircle(rimColor, apertureR, center, style = Stroke(1.3.dp.toPx()))
    drawCircle(rimColor.copy(alpha = 0.72f + 0.28f * breathe), apertureR * (0.36f + 0.08f * breathe), center)
}

private fun DrawScope.drawPrecisionFourStar(
    center: Offset,
    radius: Float,
    waistRatio: Float,
    color: Color,
) {
    drawPath(precisionFourStarPath(center, radius, waistRatio), color)
}

private fun DrawScope.drawPrecisionFourStarOutline(
    center: Offset,
    radius: Float,
    waistRatio: Float,
    color: Color,
    strokeWidth: Float,
) {
    drawPath(
        path = precisionFourStarPath(center, radius, waistRatio),
        color = color,
        style = Stroke(width = strokeWidth, join = StrokeJoin.Round),
    )
}

private fun precisionFourStarPath(center: Offset, radius: Float, waistRatio: Float): Path = Path().apply {
    val x = center.x
    val y = center.y
    val s = radius * waistRatio
    moveTo(x, y - radius)
    cubicTo(x + s, y - s, x + s, y - s, x + radius, y)
    cubicTo(x + s, y + s, x + s, y + s, x, y + radius)
    cubicTo(x - s, y + s, x - s, y + s, x - radius, y)
    cubicTo(x - s, y - s, x - s, y - s, x, y - radius)
    close()
}

private fun DrawScope.drawTinyDiamond(center: Offset, radius: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + radius * 0.65f, center.y)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - radius * 0.65f, center.y)
        close()
    }
    drawPath(path, color)
}

private val supportPreviewDevice = DetectedDevice(
    "拯救者 Y700 四代", "TB322FC", "ZUXOS 1.5.10.183", "1.5.10.183",
    DeviceSupport.IN_PLANNED_RANGE, BootSlot.A, "当前运行槽 A",
    kernelRelease = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
)

@Preview(name = "支持开发 · 竖屏浅色", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable
private fun SupportDevLightPreview() {
    CompositionLocalProvider(LocalPalette provides Light) {
        MaterialTheme { SupportDevScreen(device = supportPreviewDevice, onBack = {}) }
    }
}

@Preview(name = "支持开发 · 竖屏深色", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable
private fun SupportDevDarkPreview() {
    CompositionLocalProvider(LocalPalette provides Dark) {
        MaterialTheme { SupportDevScreen(device = supportPreviewDevice, onBack = {}) }
    }
}

@Preview(name = "支持开发 · 横屏浅色", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun SupportDevLandscapeLightPreview() {
    CompositionLocalProvider(LocalPalette provides Light) {
        MaterialTheme { SupportDevScreen(device = supportPreviewDevice, onBack = {}) }
    }
}

@Preview(name = "支持开发 · 面板展开", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun SupportDevSheetLightPreview() {
    CompositionLocalProvider(LocalPalette provides Light) {
        MaterialTheme {
            SupportDevScreen(
                device = supportPreviewDevice,
                onBack = {},
                initialSelectedWay = SupportWay.COMMENT,
            )
        }
    }
}
