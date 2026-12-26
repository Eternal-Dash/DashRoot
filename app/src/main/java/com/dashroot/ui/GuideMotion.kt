package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties

@Composable
internal fun AssetIcon(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier) {
    Image(painterResource(id), contentDescription = description, modifier = modifier)
}

internal val LocalGuideEntryProgress = staticCompositionLocalOf<State<Float>?> { null }

/** 各元素独立计时，只在绘制层更新，避免影响测量与相邻卡片的布局。 */
@Composable
internal fun Modifier.guideEntrance(
    trigger: Int,
    delayMs: Int,
    durationMs: Int,
    easing: Easing,
    fromX: Dp = 0.dp,
    fromY: Dp = 0.dp,
    fromScale: Float = 1f,
): Modifier {
    if (!ValueAnimator.areAnimatorsEnabled()) return this
    val clock = remember(trigger) { Animatable(0f) }
    LaunchedEffect(clock) {
        clock.animateTo(1f, tween(durationMs, delayMs, LinearEasing))
    }
    return graphicsLayer {
        val t = clock.value
        val remaining = 1f - easing.transform(t)
        translationX = fromX.toPx() * remaining
        translationY = fromY.toPx() * remaining
        scaleX = 1f - (1f - fromScale) * remaining
        scaleY = scaleX
        alpha = 1f - (1f - t) * (1f - t)
    }
}

/** Share the reveal's frame clock and defer animation reads to the affected layers. */
@Composable
internal fun Staggered(index: Int, content: @Composable () -> Unit) {
    val progress = LocalGuideEntryProgress.current
    val delay = index.coerceIn(0, 5) * .075f
    Box(Modifier.graphicsLayer {
        val entry = (((progress?.value ?: 1f) - delay) / .54f).coerceIn(0f, 1f)
        val eased = LinearOutSlowInEasing.transform(entry)
        alpha = eased
        translationY = (1f - eased) * 6.dp.toPx()
    }) { content() }
}

/** The popup position provider chooses the closest corner as the transform origin. */
@Composable
internal fun GuideInfo(text: String, dark: Boolean, ink: Color, surface: Color, muted: Color) {
    val visible = remember { MutableTransitionState(false) }
    var origin by remember { mutableStateOf(TransformOrigin(0f, 0f)) }
    var availableHeight by remember { mutableIntStateOf(Int.MAX_VALUE) }
    var availableWidth by remember { mutableIntStateOf(Int.MAX_VALUE) }
    val density = LocalDensity.current
    val positioner = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val margin = 12
                val belowSpace = (windowSize.height - anchorBounds.bottom - margin * 2).coerceAtLeast(1)
                val aboveSpace = (anchorBounds.top - margin * 2).coerceAtLeast(1)
                val below = if (popupContentSize.height <= belowSpace) true else if (popupContentSize.height <= aboveSpace) false else belowSpace >= aboveSpace
                val heightLimit = maxOf(belowSpace, aboveSpace)
                val widthLimit = (windowSize.width - margin * 2).coerceAtLeast(1)
                if (availableHeight != heightLimit) availableHeight = heightLimit
                if (availableWidth != widthLimit) availableWidth = widthLimit
                val preferLeft = anchorBounds.center.x < windowSize.width / 2
                val proposedX = if (preferLeft) anchorBounds.left else anchorBounds.right - popupContentSize.width
                val x = proposedX.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin))
                val proposedY = if (below) anchorBounds.bottom + margin else anchorBounds.top - popupContentSize.height - margin
                val y = proposedY.coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin))
                val desired = TransformOrigin(if (anchorBounds.center.x <= x + popupContentSize.width / 2) 0f else 1f, if (below) 0f else 1f)
                if (origin != desired) origin = desired
                return IntOffset(x, y)
            }
        }
    }
    Box {
        Box(Modifier.size(48.dp).clip(CircleShape).clickable { visible.targetState = !visible.targetState }.semantics { contentDescription = "查看说明" }, contentAlignment = Alignment.Center) {
            AssetIcon(if (dark) R.drawable.ic_info_dark else R.drawable.ic_info_light, null, Modifier.size(23.dp))
        }
        if (visible.currentState || visible.targetState) {
            Popup(popupPositionProvider = positioner, onDismissRequest = { visible.targetState = false }, properties = PopupProperties(focusable = true)) {
                AnimatedVisibility(visibleState = visible,
                    enter = fadeIn(tween(150, easing = LinearOutSlowInEasing)) + scaleIn(tween(150, easing = LinearOutSlowInEasing), initialScale = .95f, transformOrigin = origin),
                    exit = fadeOut(tween(150, easing = LinearOutSlowInEasing)) + scaleOut(tween(150, easing = LinearOutSlowInEasing), targetScale = .95f, transformOrigin = origin)) {
                    val maxWidth = with(density) { availableWidth.toDp() }.coerceAtMost(300.dp)
                    val maxHeight = with(density) { availableHeight.toDp() }.coerceAtMost(220.dp)
                    Column(Modifier.widthIn(max = maxWidth).heightIn(max = maxHeight).shadow(10.dp, RoundedCornerShape(18.dp)).background(surface, RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState()).padding(18.dp)) {
                        Text("说明", color = ink, fontSize = 14.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(text, color = muted, fontSize = 13.sp, lineHeight = 21.sp)
                    }
                }
            }
        }
    }
}
