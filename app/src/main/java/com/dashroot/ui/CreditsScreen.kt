package com.dashroot.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 致谢页。
 *
 * 三份状态彼此独立：
 *  - selectedName  选中的星星（关闭面板后仍然保留）
 *  - sheetOpen     详情面板是否显示
 *  - view          视角（只由选中/关闭驱动，用户不能直接拖动或捏合）
 */
@Composable
internal fun CreditsScreen(transition: CreditsTransition, active: Boolean, onBack: () -> Unit) {
    val focus = remember { CreditProject.entries.associateWith { FocusRequester() } }
    val view = remember { CreditsViewState() }
    val density = LocalDensity.current
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var panelShown by remember { mutableStateOf(false) }
    val reveal = remember { Animatable(0f) }
    // 连接线变浅只跟面板开合绑定，跟选中状态无关。
    val mute = remember { Animatable(0f) }
    var restore by remember { mutableStateOf<Pair<Float, Offset>?>(null) }
    val selected = selectedName?.let(CreditProject::valueOf)

    // 打开详情抽屉时，系统返回键优先关闭抽屉并平滑回退镜头，不直接退回主页。
    BackHandler(enabled = active && sheetOpen) { sheetOpen = false }

    LaunchedEffect(sheetOpen) {
        val animate = android.animation.ValueAnimator.areAnimatorsEnabled()
        if (sheetOpen) {
            panelShown = true
            // 先让面板完成一次组合与布局（文字量最大的那一帧），再开始滑动：
            // 这一帧的开销落在动画之前，而不是动画中间，帧时间因此稳定。
            withFrameNanos { }
            withFrameNanos { }
        }
        coroutineScope {
            launch {
                when {
                    !animate -> reveal.snapTo(if (sheetOpen) 1f else 0f)
                    sheetOpen -> reveal.animateTo(1f, tween(270, easing = WizardMotion.EnterEasing))
                    else -> reveal.animateTo(0f, tween(190, easing = WizardMotion.ExitEasing))
                }
            }
            launch {
                val target = if (sheetOpen) 1f else 0f
                if (animate) mute.animateTo(target, tween(180, easing = WizardMotion.EnterEasing)) else mute.snapTo(target)
            }
        }
        if (!sheetOpen) panelShown = false
    }

    LaunchedEffect(selected, sheetOpen) {
        val project = selected
        if (project != null && sheetOpen) {
            // 只在「从静止视角开始一次新的选中」时记录回退点；面板中途换目标沿用同一个回退点。
            if (restore == null) restore = view.zoom to view.pan
            val width = view.area.width
            if (width > 0f) {
                val share = creditPanelShare(with(density) { width.toDp() })
                view.panelShare = share
                val padding = with(density) { 18.dp.toPx() }
                view.focusFor(project, share, padding)?.let { (zoom, pan) -> view.moveTo(zoom, pan, 460) }
            }
        } else {
            val saved = restore
            if (saved != null) {
                view.panelShare = 0f
                view.moveTo(saved.first, saved.second, 380)
                restore = null
                if (active && project != null) focus.getValue(project).requestFocus()
            }
        }
    }

    val tone = P
    BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
        val broad = maxWidth >= 720.dp
        val gutter = if (broad) 46.dp else 22.dp
        CreditsBackdrop(transition, view, active, Modifier.matchParentSize())
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = gutter - 10.dp, end = gutter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val backSource = remember { MutableInteractionSource() }
                val backPressed by backSource.collectIsPressedAsState()
                val backScale by animateFloatAsState(
                    targetValue = if (backPressed && android.animation.ValueAnimator.areAnimatorsEnabled()) 0.92f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "credits-back-scale",
                )
                Box(
                    Modifier.size(48.dp)
                        .graphicsLayer {
                            scaleX = backScale
                            scaleY = backScale
                            alpha = transition.opacity(80, 250) * if (backPressed) .72f else 1f
                        }
                        .clickable(
                            interactionSource = backSource,
                            indication = null,
                            enabled = active,
                            role = Role.Button,
                            onClick = onBack,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(if (tone == Dark) R.drawable.ic_back_dark else R.drawable.ic_back_light, "返回", Modifier.size(20.dp))
                }
                CreditsSharedElement(transition, { title }) {
                    Text("致谢", fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = tone.ink)
                }
            }

            Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = if (broad) 21.dp else 12.dp)) {
                Text(
                    "开源项目与贡献者",
                    Modifier.semantics { heading() }.graphicsLayer {
                        val visibility = transition.opacity(100, 310)
                        alpha = visibility
                        translationY = 6.dp.toPx() * (1f - visibility)
                    },
                    color = tone.ink,
                    fontSize = if (broad) 29.sp else 25.sp,
                    lineHeight = if (broad) 37.sp else 32.sp,
                    letterSpacing = (-.55).sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "以下项目为 DashRoot 提供了重要的代码、工具或思路支持。",
                    Modifier.graphicsLayer {
                        val visibility = transition.opacity(125, 330)
                        alpha = visibility
                        translationY = 4.dp.toPx() * (1f - visibility)
                    },
                    color = tone.sub,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            }

            CreditsConstellation(transition, view, selected, active, { mute.value }, focus, Modifier.weight(1f).fillMaxWidth()) { project ->
                if (active) {
                    selectedName = project.name
                    sheetOpen = true
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = 5.dp, bottom = if (broad) 20.dp else 12.dp)
                    .graphicsLayer { alpha = transition.opacity(CreditsTimeline.HINT.first, CreditsTimeline.HINT.last) },
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssetIcon(if (tone == Dark) R.drawable.ic_info_dark else R.drawable.ic_info_light, null, Modifier.size(17.dp).graphicsLayer { alpha = .67f })
                Text("点击星星查看项目详情", color = tone.sub, fontSize = 14.sp)
            }
        }
    }

    if (selected != null && panelShown) {
        CreditDetailsSheet(
            project = selected,
            reveal = reveal.asState(),
            open = sheetOpen,
            onBackgroundTap = { point ->
                val hit = view.nodeAt(point - view.origin)
                if (hit != null) selectedName = hit.name else sheetOpen = false
            },
            onClose = { sheetOpen = false },
        )
    }
}

@Composable
private fun CreditsBackdrop(transition: CreditsTransition, view: CreditsViewState, active: Boolean, modifier: Modifier) {
    val palette = P
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(modifier.onGloballyPositioned { origin = it.positionInRoot() }) {
        // 静态装饰：只随入场淡入，不参与视角变换，所以缩放/平移时不会被逐帧重画。
        Box(Modifier.matchParentSize().drawWithCache {
            val w = size.width
            val h = size.height
            val upper = Path().apply {
                moveTo(w * .617f, 0f)
                cubicTo(w * .71f, h * .20f, w * .86f, h * .333f, w, h * .286f)
            }
            val lower = Path().apply {
                moveTo(0f, h * .71f)
                cubicTo(w * .235f, h * .724f, w * .412f, h * .865f, w * .54f, h)
            }
            val topFill = Path().apply { addPath(upper); lineTo(w, 0f); close() }
            val bottomFill = Path().apply { addPath(lower); lineTo(0f, h); close() }
            onDrawBehind {
                val alpha = transition.opacity(100, 330)
                val tone = palette.ink
                val edge = if (palette == Dark) tone.copy(alpha = .07f * alpha) else palette.card.copy(alpha = .78f * alpha)
                drawPath(topFill, tone.copy(alpha = .025f * alpha))
                drawPath(bottomFill, tone.copy(alpha = .025f * alpha))
                val stroke = Stroke(.85.dp.toPx())
                drawPath(upper, edge, style = stroke)
                drawPath(lower, edge, style = stroke)
            }
        })
        // 点缀星：与星图共用同一套变换（同一中心、同一缩放与平移），靠图层矩阵跟随，不重绘。
        Box(
            Modifier.matchParentSize().graphicsLayer {
                scaleX = view.zoom
                scaleY = view.zoom
                translationX = view.pan.x
                translationY = view.pan.y
                if (size.width > 0f && size.height > 0f) {
                    val pivotX = view.origin.x - origin.x + view.area.width / 2f
                    val pivotY = view.origin.y - origin.y + view.area.height / 2f
                    transformOrigin = TransformOrigin(pivotX / size.width, pivotY / size.height)
                }
            },
        ) {
            val reducedMotion = !android.animation.ValueAnimator.areAnimatorsEnabled()
            val twinkleState = if (active && !reducedMotion) {
                val inf = rememberInfiniteTransition(label = "credits-twinkle")
                inf.animateFloat(
                    initialValue = 0f,
                    targetValue = (2.0 * kotlin.math.PI).toFloat(),
                    animationSpec = infiniteRepeatable(
                        animation = tween(4600, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "credits-twinkle-phase",
                )
            } else null
            Box(Modifier.matchParentSize().drawWithCache {
                val w = size.width
                val h = size.height
                val stars = listOf(
                    creditStar(Offset(w * .645f, h * .175f), 11.dp.toPx()),
                    creditStar(Offset(w * .117f, h * .702f), 8.dp.toPx()),
                    creditStar(Offset(w * .88f, h * .7f), 8.dp.toPx()),
                )
                onDrawBehind {
                    val base = transition.opacity(100, 330)
                    val twinklePhase = twinkleState?.value
                    stars.forEachIndexed { idx, star ->
                        val shimmer = if (twinklePhase == null) 0.18f else 0.11f + 0.16f * (0.5f + 0.5f * kotlin.math.sin(twinklePhase + idx * 2.1f))
                        drawPath(star, palette.ink.copy(alpha = shimmer * base))
                    }
                }
            })
        }
    }
}
