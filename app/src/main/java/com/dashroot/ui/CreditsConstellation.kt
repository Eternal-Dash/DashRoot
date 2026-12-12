package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private val labelStyle = TextStyle(fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
private val touchHalf = 24.dp
private val labelInset = 40.dp
private val chartPadding = 24.dp

/** 选中框：先移动到目标星，再播放选中动画。 */
private const val haloTravelMillis = 280
private const val haloSettleMillis = 240
private const val haloFadeMillis = 200

private val CreditProject.indirect: Boolean get() = parent != null && parent != CreditProject.DASHROOT

@Composable
internal fun CreditsConstellation(
    transition: CreditsTransition,
    view: CreditsViewState,
    selected: CreditProject?,
    active: Boolean,
    mute: () -> Float,
    focus: Map<CreditProject, FocusRequester>,
    modifier: Modifier = Modifier,
    onSelect: (CreditProject) -> Unit,
) {
    BoxWithConstraints(modifier.semantics { isTraversalGroup = true }) {
        val textMeasurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val fitsGraph = remember(maxWidth, maxHeight, density) {
            maxWidth >= 720.dp && maxHeight >= 294.dp && density.fontScale <= 1.4f &&
                CreditProject.entries.drop(1).all { project ->
                    val available = maxWidth * (1f - project.point().x) - chartPadding - (labelInset - touchHalf)
                    val measured = textMeasurer.measure(project.projectName, style = labelStyle, maxLines = 1).size.width
                    measured <= with(density) { available.toPx() }
                }
        }
        if (!fitsGraph) {
            CreditsList(transition, active, focus, onSelect)
            return@BoxWithConstraints
        }
        val graphWidth = maxWidth
        val graphHeight = maxHeight
        val halfPx = with(density) { touchHalf.toPx() }
        val halo = remember { CreditsHalo() }
        LaunchedEffect(selected) { halo.moveTo(selected, view) }
        val settle: () -> Float = { halo.settle.value }
        Box(
            Modifier.fillMaxSize()
                // 变换之后才裁切，放大时内容不会压到标题与底部提示。
                .clipToBounds()
                .onGloballyPositioned {
                    view.attach(it.positionInRoot(), Size(it.size.width.toFloat(), it.size.height.toFloat()))
                },
        ) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = view.zoom
                    scaleY = view.zoom
                    translationX = view.pan.x
                    translationY = view.pan.y
                    transformOrigin = TransformOrigin(.5f, .5f)
                },
            ) {
                CreditsEdges(transition, selected, mute, Modifier.matchParentSize())
                CreditProject.entries.forEach { project ->
                    val point = project.point()
                    val focused = selected == project
                    val x = graphWidth * point.x
                    val y = graphHeight * point.y
                    val requestFocus = focus.getValue(project)
                    if (project == CreditProject.DASHROOT) {
                        val centerSize = 150.dp
                        Column(
                            Modifier.offset(x = x - centerSize / 2, y = y - touchHalf)
                                .width(centerSize)
                                .creditTarget(project, requestFocus, active) { onSelect(project) }
                                .reportBounds(view, project, halfPx, starUnderName = true),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CreditCenterStar(transition, Modifier.size(36.dp).graphicsLayer {
                                    val scale = 1f + .15f * if (focused) settle() else 0f
                                    scaleX = scale
                                    scaleY = scale
                                })
                            }
                            Text(
                                project.projectName,
                                Modifier.graphicsLayer {
                                    alpha = transition.opacity(CreditsTimeline.LABEL.first, CreditsTimeline.LABEL.last)
                                },
                                color = P.ink,
                                fontSize = 31.sp,
                                lineHeight = 38.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-.85).sp,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    } else {
                        CreditNode(
                            project = project,
                            view = view,
                            transition = transition,
                            focused = focused,
                            settle = settle,
                            enabled = active,
                            requestFocus = requestFocus,
                            onSelect = onSelect,
                            modifier = Modifier.offset(x = x - touchHalf, y = y - touchHalf).height(48.dp)
                                .reportBounds(view, project, halfPx, starUnderName = false),
                        )
                    }
                }
                SelectionHalo(halo, active = active && selected != null)
            }
        }
    }
}

/**
 * 登记节点的图内范围（点击命中）与星星本体的视觉中心（选中框、运镜）。
 *
 * 两者都从同一个布局盒推导：图形变换不影响布局，所以这里是未缩放的真实位置；
 * 星心按「圆点在自己 48dp 盒子里的位置」算，与可点击区域（含名称）无关。
 */
private fun Modifier.reportBounds(
    view: CreditsViewState,
    project: CreditProject,
    halfPx: Float,
    starUnderName: Boolean,
): Modifier = this.onGloballyPositioned {
    val bounds = it.boundsInParent()
    view.report(project, bounds)
    val star = if (starUnderName) {
        Offset(bounds.center.x, bounds.top + halfPx)
    } else {
        Offset(bounds.left + halfPx, bounds.top + halfPx)
    }
    view.reportStar(project, star)
}

/**
 * 一颗上游节点：圆点 + 名称。
 * 出现时刻由它自己那条边决定（走到终点才冒出来），冒出来时带一圈扩散环。
 */
@Composable
private fun CreditNode(
    project: CreditProject,
    view: CreditsViewState,
    transition: CreditsTransition,
    focused: Boolean,
    settle: () -> Float,
    enabled: Boolean,
    requestFocus: FocusRequester,
    onSelect: (CreditProject) -> Unit,
    modifier: Modifier,
) {
    val revealAt = CreditsTimeline.nodeReveal(project)
    val appeared by remember(transition, project) { derivedStateOf { transition.time >= revealAt } }
    val burst = remember(transition, project) { Animatable(0f) }
    LaunchedEffect(appeared) {
        if (appeared) {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(CreditsTimeline.BURST_MILLIS, easing = FastOutSlowInEasing))
        }
    }
    val ink = P.ink
    Box(modifier.creditTarget(project, requestFocus, enabled && appeared) { onSelect(project) }) {
        Box(Modifier.size(48.dp).align(Alignment.CenterStart), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(if (project.indirect) 8.dp else 9.dp)
                    .graphicsLayer {
                        val grow = if (appeared) .72f + .28f * burst.value else 0f
                        val scale = grow * (1f + .15f * if (focused) settle() else 0f)
                        scaleX = scale
                        scaleY = scale
                        alpha = if (appeared) 1f else 0f
                    }
                    .then(
                        if (project.indirect) Modifier.border(1.3.dp, ink, CircleShape)
                        else Modifier.background(ink, CircleShape)
                    )
                    .drawBehind {
                        if (!appeared) return@drawBehind
                        val ring = burst.value
                        if (ring < 1f) {
                            drawCircle(
                                color = ink.copy(alpha = .38f * (1f - ring)),
                                radius = size.minDimension * (.6f + 2.6f * ring),
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        }
                    },
            )
        }
        Text(
            project.projectName,
            Modifier.align(Alignment.CenterStart).padding(start = labelInset, end = 8.dp)
                .graphicsLayer {
                    val labelAt = revealAt + 18
                    val visibility = transition.opacity(labelAt, labelAt + 120)
                    alpha = visibility
                    translationY = 4.dp.toPx() * (1f - visibility)
                },
            color = P.ink,
            style = labelStyle,
            softWrap = false,
            maxLines = 1,
        )
    }
}

@Composable
private fun CreditsList(
    transition: CreditsTransition,
    active: Boolean,
    focus: Map<CreditProject, FocusRequester>,
    onSelect: (CreditProject) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, top = 12.dp),
    ) {
        CreditProject.entries.forEach { project ->
            val revealAt = if (project == CreditProject.DASHROOT) 0 else CreditsTimeline.nodeReveal(project)
            val ready by remember(transition, revealAt) { derivedStateOf { transition.time >= revealAt } }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .creditTarget(project, focus.getValue(project), active && ready) { onSelect(project) }
                    .graphicsLayer { if (project != CreditProject.DASHROOT) alpha = transition.opacity(revealAt, revealAt + 90) }
                    .padding(horizontal = 7.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    if (project == CreditProject.DASHROOT) CreditCenterStar(transition, Modifier.size(24.dp))
                    else CreditDot(project, Modifier)
                }
                Column {
                    Text(project.projectName, color = P.ink, fontSize = 17.sp,
                        lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(project.relationship, color = P.sub, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            if (project != CreditProject.NEBUSEC) HorizontalDivider(
                Modifier.graphicsLayer { alpha = transition.opacity(revealAt + 40, revealAt + 120) },
                color = P.line,
            )
        }
    }
}

@Composable
private fun Modifier.creditTarget(project: CreditProject, focus: FocusRequester, enabled: Boolean, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val outline = if (focused) P.sub else androidx.compose.ui.graphics.Color.Transparent
    return this.focusRequester(focus)
        .onFocusChanged { focused = it.isFocused }
        .clip(shape)
        .border(1.dp, outline, shape)
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "查看项目详情", onClick = onClick)
        .semantics { traversalIndex = project.ordinal.toFloat(); if (!enabled) invisibleToUser() }
}

@Composable
private fun CreditDot(project: CreditProject, modifier: Modifier) {
    val shape = CircleShape
    Box(modifier.size(if (project.indirect) 8.dp else 9.dp).then(
        if (project.indirect) Modifier.border(1.3.dp, P.ink, shape)
        else Modifier.background(P.ink, shape),
    ))
}

@Composable
private fun CreditCenterStar(transition: CreditsTransition, modifier: Modifier) {
    val palette = P
    CreditsSharedElement(transition, { star }, modifier, hideWithoutAnchorBefore = 0) {
        Box(Modifier.matchParentSize().drawWithCache {
            val mark = creditStar(center = Offset(size.width / 2, size.height / 2), radius = size.minDimension / 2)
            onDrawBehind { drawPath(mark, palette.ink, alpha = transition.container) }
        })
        val resource = if (palette == Dark) R.drawable.ic_credits_dark else R.drawable.ic_credits_light
        AssetIcon(resource, null, Modifier.matchParentSize().graphicsLayer {
            alpha = if (transition.anchor == null) 0f else 1f - transition.container
        })
        Spacer(Modifier.fillMaxSize())
    }
}

internal fun creditStar(center: Offset, radius: Float): Path = Path().apply {
    val x = center.x
    val y = center.y
    val shoulder = radius * .235f
    moveTo(x, y - radius)
    cubicTo(x + shoulder, y - shoulder, x + shoulder, y - shoulder, x + radius, y)
    cubicTo(x + shoulder, y + shoulder, x + shoulder, y + shoulder, x, y + radius)
    cubicTo(x - shoulder, y + shoulder, x - shoulder, y + shoulder, x - radius, y)
    cubicTo(x - shoulder, y - shoulder, x - shoulder, y - shoulder, x, y - radius)
    close()
}

/**
 * 唯一的一个选中框。
 *
 * 首次选中非主星时从主星出发飞到目标星；已选中别的星时从上一颗飞过去；
 * 重复选中当前星不动。抵达后才播放已有的选中动画（放大 + 外圈），因此不会闪、不会重复生成。
 */
private class CreditsHalo {
    val travel = Animatable(Offset.Zero, Offset.VectorConverter)
    val appear = Animatable(0f)
    val settle = Animatable(0f)
    private var shown: CreditProject? = null

    suspend fun moveTo(target: CreditProject?, view: CreditsViewState) {
        if (target == null) {
            settle.snapTo(0f)
            appear.snapTo(0f)
            shown = null
            return
        }
        if (target == shown) return
        val area = view.area
        fun centerOf(project: CreditProject) = view.stars[project]
            ?: Offset(area.width * project.point().x, area.height * project.point().y)
        val destination = centerOf(target)
        val first = shown == null
        shown = target
        val travelSpring = spring<Offset>(dampingRatio = 0.80f, stiffness = 310f)
        if (first) {
            travel.snapTo(centerOf(CreditProject.DASHROOT))
            settle.snapTo(0f)
            coroutineScope {
                launch { appear.animateTo(1f, tween(haloFadeMillis, easing = WizardMotion.EnterEasing)) }
                if (target != CreditProject.DASHROOT) {
                    launch { travel.animateTo(destination, travelSpring) }
                }
            }
        } else {
            settle.snapTo(0f)
            travel.animateTo(destination, travelSpring)
        }
        settle.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 360f))
    }
}

/**
 * 选中框：独立的一个小图层。
 *
 * 位置只在图层矩阵里更新，外圈只在自身绘制里更新，因此放大/飞行期间不会让整张星图重录显示列表。
 * 视觉上用「外圈 + 内圈」两道细环，比一圈更容易辨认，又不会盖住星星本体。
 */
@Composable
private fun SelectionHalo(halo: CreditsHalo, active: Boolean) {
    val ink = P.ink
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val orbitState = if (active && !reducedMotion) {
        val inf = rememberInfiniteTransition(label = "halo-orbit")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(14_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "halo-orbit-deg",
        )
    } else null
    Box(
        Modifier.size(72.dp).graphicsLayer {
            translationX = halo.travel.value.x - size.width / 2f
            translationY = halo.travel.value.y - size.height / 2f
            rotationZ = orbitState?.value ?: 0f
        }.drawWithCache {
            val unit = 4.6.dp.toPx()
            val outer = 1.6.dp.toPx()
            val inner = 1.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(12.dp.toPx(), 7.dp.toPx()), 0f)
            onDrawBehind {
                val visible = halo.appear.value
                if (visible <= 0f) return@onDrawBehind
                val radius = unit * (1.95f + 1.05f * halo.settle.value)
                drawCircle(ink.copy(alpha = .54f * visible), radius, center, style = Stroke(outer, pathEffect = dash, cap = StrokeCap.Round))
                drawCircle(ink.copy(alpha = .24f * visible), radius * .72f, center, style = Stroke(inner))
            }
        },
    )
}

private class CreditsEdge(val project: CreditProject, val path: Path) {
    val measure = PathMeasure().apply { setPath(path, false) }
    val segment = Path()
}

@Composable
private fun CreditsEdges(
    transition: CreditsTransition,
    selected: CreditProject?,
    mute: () -> Float,
    modifier: Modifier,
) {
    val ink = P.ink
    // 置灰：往底色方向退，越接近底色越不抢眼；两种主题下都表现为一条淡灰线。
    val muted = lerpColor(ink, P.bg, .74f)
    Box(modifier.drawWithCache {
        val edges = CreditProject.entries.drop(1).map { project ->
            val parent = requireNotNull(project.parent).point()
            val point = project.point()
            val a = Offset(parent.x * size.width, parent.y * size.height)
            val b = Offset(point.x * size.width, point.y * size.height)
            val path = Path().apply {
                when (project) {
                    CreditProject.PARTFLASHER -> {
                        moveTo(a.x - 12.dp.toPx(), a.y - 29.dp.toPx())
                        cubicTo(a.x - 16.dp.toPx(), a.y - 73.dp.toPx(),
                            b.x - 36.dp.toPx(), b.y + 49.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.AVBTOOL -> {
                        moveTo(a.x - 32.dp.toPx(), a.y + 5.dp.toPx())
                        cubicTo(a.x - 130.dp.toPx(), a.y - 31.dp.toPx(),
                            b.x + 103.dp.toPx(), b.y + 59.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.KPATCH_NEXT -> {
                        moveTo(a.x - 30.dp.toPx(), a.y + 38.dp.toPx())
                        cubicTo(a.x - 86.dp.toPx(), a.y + 78.dp.toPx(),
                            b.x + 76.dp.toPx(), b.y - 34.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.KERNELSU -> {
                        moveTo(a.x + 32.dp.toPx(), a.y + 3.dp.toPx())
                        cubicTo(a.x + 97.dp.toPx(), a.y + 4.dp.toPx(),
                            b.x - 82.dp.toPx(), b.y, b.x, b.y)
                    }
                    CreditProject.GHOSTLOCK -> {
                        moveTo(a.x + 41.dp.toPx(), a.y + 53.dp.toPx())
                        cubicTo(a.x + 69.dp.toPx(), a.y + 86.dp.toPx(),
                            b.x - 45.dp.toPx(), b.y - 14.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.ANDROID_BOOTIMG -> {
                        moveTo(a.x, a.y)
                        cubicTo(a.x + 102.dp.toPx(), a.y - 26.dp.toPx(),
                            b.x - 82.dp.toPx(), b.y + 17.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.NEBUSEC -> {
                        moveTo(a.x, a.y)
                        cubicTo(a.x + 42.dp.toPx(), a.y + 27.dp.toPx(),
                            b.x - 83.dp.toPx(), b.y + 6.dp.toPx(), b.x, b.y)
                    }
                    CreditProject.DASHROOT -> Unit
                }
            }
            CreditsEdge(project, path)
        }
        val stroke = Stroke(width = .85.dp.toPx(), cap = StrokeCap.Round)
        onDrawBehind {
            val grey = mute().coerceIn(0f, 1f)
            for (edge in edges) {
                val window = CreditsTimeline.edge(edge.project)
                val progress = interval(transition.time, window.first, window.last)
                if (progress <= 0f) continue
                val path = if (progress >= 1f) edge.path else edge.segment.apply {
                    reset()
                    edge.measure.getSegment(0f, progress * edge.measure.length, this, true)
                }
                // 变浅只跟详情面板是否展开绑定：展开时保留与被选中星直接相连的线，其余变浅。
                val related = selected != null &&
                    (edge.project == selected || edge.project.parent == selected)
                val color = if (related || grey <= 0f) ink else lerpColor(ink, muted, grey)
                drawPath(path, color, alpha = .28f * interval(transition.time, window.first, window.first + 60), style = stroke)
            }
        }
    })
}
