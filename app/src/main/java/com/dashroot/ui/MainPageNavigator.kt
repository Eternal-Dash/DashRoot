package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import kotlin.math.abs
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val pageSpring = spring(dampingRatio = 0.86f, stiffness = 440f, visibilityThreshold = .003f)

internal val LocalTabSelected = staticCompositionLocalOf { true }
internal val LocalGoHome = staticCompositionLocalOf<() -> Unit> { {} }

internal fun usesNavigationRail(width: Dp, height: Dp): Boolean =
    width >= 960.dp && width > height

@Composable
internal fun DashRootPageNavigation(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    dark: Boolean,
    rail: Boolean,
    railCollapsed: Boolean,
    onToggleRail: () -> Unit,
    railPageWidth: Dp,
    content: @Composable (Int) -> Unit,
) {
    val position = remember { Animatable(selectedIndex.toFloat()) }
    val pagePosition = remember(position) { { position.value } }
    val pageStates = rememberSaveableStateHolder()
    val motion = remember { PageMotion() }
    LaunchedEffect(selectedIndex) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            position.snapTo(selectedIndex.toFloat())
            motion.velocity = 0f
            return@LaunchedEffect
        }
        position.animateTo(selectedIndex.toFloat(), pageSpring, initialVelocity = motion.velocity) {
            motion.velocity = velocity
        }
        motion.velocity = 0f
    }

    val pageContent: @Composable (Int) -> Unit = { index ->
        val interaction = if (index == selectedIndex) Modifier else Modifier
            .semantics { invisibleToUser() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // The intermediate pages can be seen during travel, but
                        // their actions must not intercept taps for the destination.
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
        Box(Modifier.fillMaxSize().then(interaction)) {
            CompositionLocalProvider(
                LocalTabSelected provides (index == selectedIndex),
                LocalGoHome provides { onSelect(Page.OVERVIEW.ordinal) },
            ) {
                pageStates.SaveableStateProvider(destinations[index].label) { content(index) }
            }
        }
    }
    if (rail) {
        // 侧栏模式没有底栏，这一支自己避开系统手势区。
        Row(Modifier.fillMaxSize().navigationBarsPadding()) {
            DashRootNavigationRail(
                selectedIndex, railCollapsed, dark, onSelect, onToggleRail,
                modifier = Modifier.fillMaxHeight(), pagePosition = pagePosition,
            )
            PageViewport(
                position = position.asState(),
                vertical = true,
                modifier = Modifier.weight(1f).fillMaxHeight().stablePageWidth(railPageWidth),
                content = pageContent,
            )
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            PageViewport(
                position = position.asState(),
                vertical = false,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                content = pageContent,
            )
            DashRootBottomNavigation(selectedIndex, onSelect, dark, pagePosition)
        }
    }
}

private class PageMotion(var velocity: Float = 0f)

/**
 * The four tab surfaces share a viewport. They are measured at its fixed size
 * and translated only in their graphics layers during travel. Crossing a page
 * boundary does not force composition or measurement of a new destination.
 */
@Composable
private fun PageViewport(
    position: State<Float>,
    vertical: Boolean,
    modifier: Modifier,
    content: @Composable (Int) -> Unit,
) {
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    Box(modifier.clipToBounds()) {
        destinations.indices.forEach { index ->
            Box(Modifier.fillMaxSize().graphicsLayer {
                val viewportPosition = position.value.coerceIn(0f, destinations.lastIndex.toFloat())
                val offset = (index - viewportPosition).coerceIn(-1f, 1f)
                val dist = abs(offset)
                val depthScale = 1f - 0.055f * dist
                scaleX = depthScale
                scaleY = depthScale
                alpha = (1f - dist * dist).coerceIn(0f, 1f)
                if (vertical) {
                    translationY = offset * size.height
                } else {
                    translationX = offset * size.width * direction
                }
            }) { content(index) }
        }
    }
}

/** Keep page constraints fixed while the rail's width animates. */
private fun Modifier.stablePageWidth(width: Dp) = layout { measurable, constraints ->
    val availableWidth = constraints.maxWidth
    val pageWidth = width.roundToPx().coerceIn(0, availableWidth)
    val page = measurable.measure(constraints.copy(minWidth = pageWidth, maxWidth = pageWidth))
    layout(availableWidth, page.height) {
        page.placeRelative((availableWidth - pageWidth) / 2, 0)
    }
}
