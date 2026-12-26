package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

internal val ExpandedRailWidth = 218.dp
private val railSpring = spring<Float>(dampingRatio = 0.84f, stiffness = 400f, visibilityThreshold = .001f)
private fun blend(a: Float, b: Float, t: Float) = a + (b - a) * t

internal data class NavigationDestination(val label: String, @DrawableRes val lightIcon: Int, @DrawableRes val darkIcon: Int)
internal val destinations = listOf(
    NavigationDestination("主页", R.drawable.ic_overview_light, R.drawable.ic_overview_dark),
    NavigationDestination("更多", R.drawable.ic_more_light, R.drawable.ic_more_dark),
    NavigationDestination("日志", R.drawable.ic_logs_light, R.drawable.ic_logs_dark),
    NavigationDestination("设置", R.drawable.ic_settings_light, R.drawable.ic_settings_dark),
)

private fun Modifier.railWidth(progress: State<Float>) = layout { measurable, constraints ->
    val width = blend(ExpandedRailWidth.toPx(), 96.dp.toPx(), progress.value).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
    val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(width, child.height) { child.placeRelative(0, 0) }
}
private fun Modifier.motionHeight(progress: State<Float>, expanded: Dp, compact: Dp) = layout { measurable, constraints ->
    val height = blend(expanded.toPx(), compact.toPx(), progress.value).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
    layout(child.width, height) { child.placeRelative(0, 0) }
}
private fun Modifier.motionSize(progress: State<Float>, expandedW: Dp, compactW: Dp, expandedH: Dp, compactH: Dp) = layout { measurable, constraints ->
    val t = progress.value
    val width = blend(expandedW.toPx(), compactW.toPx(), t).roundToInt().coerceIn(constraints.minWidth, constraints.maxWidth)
    val height = blend(expandedH.toPx(), compactH.toPx(), t).roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = height, maxHeight = height))
    layout(width, height) { child.placeRelative(0, 0) }
}

/** 平板侧栏：弹簧收展 + 液态拉伸选中滑块 + 左侧激活指示柱 + 选中图标轻弹。 */
@Composable
fun DashRootNavigationRail(
    selectedIndex: Int,
    collapsed: Boolean,
    dark: Boolean,
    onSelect: (Int) -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    pagePosition: () -> Float = { selectedIndex.toFloat() },
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val collapse = animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = if (reducedMotion) tween(0) else railSpring,
        label = "rail-collapse",
    )
    val palette = P
    val ink = palette.ink
    val muted = palette.sub
    val selectedSurface by animateColorAsState(
        targetValue = if (dark) Color(0xFF0A0B0A) else Color.White,
        animationSpec = tween(260, easing = WizardMotion.EnterEasing),
        label = "rail-selected-surface",
    )
    val divider = palette.line
    val toggleInteraction = remember { MutableInteractionSource() }
    val togglePressed by toggleInteraction.collectIsPressedAsState()
    val toggleScale by animateFloatAsState(
        targetValue = if (togglePressed && !reducedMotion) 0.88f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "rail-toggle-scale",
    )
    val expandedTabsHeight = (58 * destinations.size).dp
    val compactTabsHeight = (76 * destinations.size).dp

    Box(modifier.railWidth(collapse).fillMaxHeight().clipToBounds()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.offset { IntOffset(blend(16.dp.toPx(), 24.dp.toPx(), collapse.value).roundToInt(), 12.dp.roundToPx()) }
                .size(48.dp)
                .graphicsLayer {
                    scaleX = toggleScale
                    scaleY = toggleScale
                    alpha = if (togglePressed) .72f else 1f
                }
                .clip(RoundedCornerShape(14.dp))
                .clickable(interactionSource = toggleInteraction, indication = null, role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = if (collapsed) "显示侧边栏" else "收起侧边栏" },
                contentAlignment = Alignment.Center) {
                RailIcon(
                    light = R.drawable.ic_sidebar_collapse_light,
                    dark = R.drawable.ic_sidebar_collapse_dark,
                    onDarkSurface = dark,
                    modifier = Modifier.size(24.dp).graphicsLayer {
                        rotationY = if (reducedMotion) 0f else collapse.value * 180f
                    },
                )
            }
            Spacer(Modifier.height(18.dp))
            Box(Modifier.fillMaxWidth().motionHeight(collapse, 64.dp, 96.dp).clipToBounds()) {
                RailIcon(R.drawable.ic_brand_light, R.drawable.ic_brand_dark, dark,
                    Modifier.offset { IntOffset(blend(20.dp.toPx(), 24.dp.toPx(), collapse.value).roundToInt(), 2.dp.roundToPx()) }
                        .motionSize(collapse, 40.dp, 48.dp, 40.dp, 48.dp))
                MovingLabel("DashRoot", collapse, 72.dp, 2.dp, 54.dp, 17.sp, ink, true)
                Box(Modifier.offset(x = 72.dp, y = 28.dp).motionSize(collapse, 125.dp, 0.dp, 20.dp, 20.dp).clipToBounds()
                    .graphicsLayer { alpha = (1f - collapse.value * 1.45f).coerceIn(0f, 1f) }) {
                    Text("v" + BuildConfig.VERSION_NAME, modifier = Modifier.requiredWidth(125.dp), color = muted, fontSize = 9.sp, letterSpacing = .5.sp, maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().motionHeight(collapse, expandedTabsHeight, compactTabsHeight).clipToBounds()) {
                // 液态拉伸选中卡片：移动中途垂直拉长，落位后平滑弹性回稳。
                Box(Modifier.offset {
                    val t = collapse.value
                    IntOffset(blend(16.dp.toPx(), 12.dp.toPx(), t).roundToInt(), 3.dp.roundToPx())
                }.motionSize(collapse, 186.dp, 72.dp, 52.dp, 70.dp).graphicsLayer {
                    val rowHeight = blend(58.dp.toPx(), 76.dp.toPx(), collapse.value)
                    val position = pagePosition().coerceIn(0f, destinations.lastIndex.toFloat())
                    val travel = position - floor(position)
                    val stretch = if (reducedMotion) 0f else sin(travel * PI).toFloat()
                    translationY = rowHeight * position
                    scaleY = 1f + 0.22f * stretch
                    scaleX = 1f - 0.03f * stretch
                }
                    .shadow(3.dp, RoundedCornerShape(17.dp), clip = false)
                    .clip(RoundedCornerShape(17.dp)).background(selectedSurface))

                // 左侧高对比激活小胶囊指示条：跟随主滑块一起液态移动。
                Box(
                    Modifier
                        .offset {
                            val t = collapse.value
                            IntOffset(blend(22.dp.toPx(), 15.dp.toPx(), t).roundToInt(), blend(19.dp.toPx(), 26.dp.toPx(), t).roundToInt())
                        }
                        .size(width = 3.dp, height = 20.dp)
                        .graphicsLayer {
                            val rowHeight = blend(58.dp.toPx(), 76.dp.toPx(), collapse.value)
                            val position = pagePosition().coerceIn(0f, destinations.lastIndex.toFloat())
                            val travel = position - floor(position)
                            val stretch = if (reducedMotion) 0f else sin(travel * PI).toFloat()
                            translationY = rowHeight * position
                            scaleY = 1f + 0.55f * stretch
                            alpha = (1f - collapse.value * 0.85f).coerceIn(0.15f, 1f)
                        }
                        .clip(CircleShape)
                        .background(ink)
                )

                destinations.forEachIndexed { index, destination ->
                    val selected = index == selectedIndex
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val tabScale by animateFloatAsState(
                        targetValue = if (pressed && !reducedMotion) 0.945f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "rail-tab-scale-$index",
                    )
                    val iconPop by animateFloatAsState(
                        targetValue = if (selected && !reducedMotion) 1.12f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "rail-icon-pop-$index",
                    )
                    val labelColor by animateColorAsState(
                        targetValue = if (selected) ink else muted,
                        animationSpec = tween(WizardMotion.LocalSwapMillis),
                        label = "rail-tab-color-$index",
                    )
                    val iconAlpha by animateFloatAsState(
                        targetValue = if (selected) 1f else 0.65f,
                        animationSpec = tween(WizardMotion.LocalSwapMillis),
                        label = "rail-icon-alpha-$index",
                    )
                    Box(Modifier.offset {
                        val t = collapse.value
                        IntOffset(blend(16.dp.toPx(), 12.dp.toPx(), t).roundToInt(), (blend(58.dp.toPx(), 76.dp.toPx(), t) * index).roundToInt())
                    }.motionSize(collapse, 186.dp, 72.dp, 58.dp, 76.dp).graphicsLayer {
                        scaleX = tabScale
                        scaleY = tabScale
                        alpha = if (pressed) .78f else 1f
                    }
                        .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = { onSelect(index) })
                        .semantics { contentDescription = destination.label }) {
                        RailIcon(destination.lightIcon, destination.darkIcon, dark,
                            Modifier.offset { val t = collapse.value; IntOffset(blend(16.dp.toPx(), 24.dp.toPx(), t).roundToInt(), blend(14.dp.toPx(), 8.dp.toPx(), t).roundToInt()) }
                                .size(24.dp)
                                .graphicsLayer {
                                    scaleX = iconPop
                                    scaleY = iconPop
                                    alpha = iconAlpha
                                })
                        MovingLabel(destination.label, collapse, 58.dp, 15.dp, 42.dp, 13.sp, labelColor, selected)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).width(1.dp).fillMaxHeight().background(divider))
    }
}

@Composable
private fun MovingLabel(text: String, progress: State<Float>, expandedX: Dp, expandedY: Dp, compactY: Dp, size: TextUnit, color: Color, bold: Boolean) {
    var textWidth by remember(text, size) { mutableIntStateOf(0) }
    Text(text = text, fontSize = size, color = color, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
        onTextLayout = { textWidth = it.size.width },
        modifier = Modifier.offset {
            val t = progress.value
            val compactLeft = (if (expandedX == 72.dp) 96.dp.toPx() else 72.dp.toPx()) / 2f - textWidth / 2f
            IntOffset(blend(expandedX.toPx(), compactLeft, t).roundToInt(), blend(expandedY.toPx(), compactY.toPx(), t).roundToInt())
        })
}

@Composable
private fun RailIcon(@DrawableRes light: Int, @DrawableRes dark: Int, onDarkSurface: Boolean, modifier: Modifier = Modifier) {
    Image(painterResource(if (onDarkSurface) dark else light), contentDescription = null, modifier = modifier)
}

@androidx.compose.ui.tooling.preview.Preview(name = "展开侧栏", widthDp = 218, heightDp = 720, showBackground = true, backgroundColor = 0xFFF3F3F1)
@Composable private fun ExpandedRailPreview() { DashRootNavigationRail(0, false, false, {}, {}) }
@androidx.compose.ui.tooling.preview.Preview(name = "折叠侧栏 · 深色", widthDp = 96, heightDp = 720, showBackground = true, backgroundColor = 0xFF111211)
@Composable private fun CollapsedRailPreview() { DashRootNavigationRail(1, true, true, {}, {}) }
