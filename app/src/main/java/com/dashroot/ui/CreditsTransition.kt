package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlin.math.min

// 入场时间轴放慢：主星就位 → 关系线一条条延伸 → 线到点处星才出现（带特效）。
internal const val creditsEntryMillis = 1250
private const val entryMillis = creditsEntryMillis
private const val containerMillis = 330
private const val exitMillis = 300

internal data class CreditsAnchor(val card: Rect, val star: Rect, val title: Rect)

internal class CreditsTransition(initiallyOpen: Boolean = false) {
    private val clock = Animatable(if (initiallyOpen) entryMillis.toFloat() else 0f)
    private var exitFrom by mutableStateOf<Float?>(null)
    var displayed by mutableStateOf(initiallyOpen)
        private set
    var anchor by mutableStateOf<CreditsAnchor?>(null)
        private set
    var cardBounds = Rect.Zero
    var starBounds = Rect.Zero
    var titleBounds = Rect.Zero

    val replacingSource: Boolean get() = displayed && anchor != null
    val time: Float get() = exitFrom ?: clock.value
    private val exitRatio: Float get() = exitFrom?.let { if (it > 0f) (clock.value / it).coerceIn(0f, 1f) else 0f } ?: 1f
    private val containerAtEntry: Float get() = interval(time, 0, containerMillis)
    val container: Float get() = FastOutSlowInEasing.transform(containerAtEntry * exitRatio)
    val homeAlpha: Float get() = 1f - FastOutSlowInEasing.transform(interval(time, 0, 230) * exitRatio)
    private val exitOpacity: Float get() = if (exitFrom == null) 1f else interval(exitRatio, .36f, 1f)

    fun opacity(start: Int, end: Int): Float =
        LinearOutSlowInEasing.transform(interval(time, start, end)) * exitOpacity

    fun capture() {
        anchor = if (listOf(cardBounds, starBounds, titleBounds).all { it.width > 0 && it.height > 0 }) {
            CreditsAnchor(cardBounds, starBounds, titleBounds)
        } else null
    }

    suspend fun show(open: Boolean) {
        if (open) {
            val from = clock.value
            displayed = true
            exitFrom = null
            if (!ValueAnimator.areAnimatorsEnabled()) clock.snapTo(entryMillis.toFloat())
            else if (from < entryMillis) {
                clock.animateTo(entryMillis.toFloat(), tween((entryMillis - from).toInt(), easing = LinearEasing))
            }
        } else if (displayed) {
            val from = clock.value
            exitFrom = from
            if (ValueAnimator.areAnimatorsEnabled() && from > 0f) {
                val duration = (exitMillis * interval(from, 0, containerMillis)).toInt().coerceAtLeast(80)
                clock.animateTo(0f, tween(duration, easing = LinearEasing))
            } else clock.snapTo(0f)
            displayed = false
            anchor = null
            exitFrom = null
        }
    }

    suspend fun finishEntry() {
        if (exitFrom == null && clock.value < entryMillis) {
            if (ValueAnimator.areAnimatorsEnabled()) clock.animateTo(entryMillis.toFloat(), tween(55, easing = LinearEasing))
            else clock.snapTo(entryMillis.toFloat())
        }
    }
}

internal fun interval(value: Float, start: Int, end: Int) = interval(value, start.toFloat(), end.toFloat())

private fun interval(value: Float, start: Float, end: Float) = ((value - start) / (end - start)).coerceIn(0f, 1f)

@Composable
internal fun CreditsRoute(
    open: Boolean,
    transition: CreditsTransition,
    onBack: () -> Unit,
    home: @Composable () -> Unit,
) {
    val showingCredits = open || transition.displayed
    val palette = P
    LaunchedEffect(open) { transition.show(open) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = transition.homeAlpha }
                .then(if (showingCredits) Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                } else Modifier),
        ) { home() }
        if (showingCredits) {
            var origin by remember { mutableStateOf(Offset.Zero) }
            Box(
                Modifier.fillMaxSize()
                    .onGloballyPositioned { origin = it.positionInRoot() }
                    .drawWithCache {
                        val page = Rect(Offset.Zero, size)
                        val clip = Path()
                        val corner = 17.dp.toPx()
                        onDrawWithContent {
                            val progress = transition.container
                            val anchor = transition.anchor
                            when {
                                progress >= 1f -> drawContent()
                                anchor != null -> {
                                    val bounds = lerp(anchor.card.translate(-origin), page, progress)
                                    clip.reset()
                                    clip.addRoundRect(RoundRect(bounds, CornerRadius(corner * (1f - progress))))
                                    clipPath(clip) { this@onDrawWithContent.drawContent() }
                                }
                                else -> drawContent()
                            }
                        }
                    }
                    .graphicsLayer {
                        if (transition.anchor == null) {
                            alpha = transition.container
                            translationY = (1f - alpha) * 10.dp.toPx()
                        } else {
                            alpha = 1f
                            translationY = 0f
                        }
                    }
                    .drawWithCache {
                        onDrawWithContent {
                            drawRect(lerp(palette.card, palette.bg, transition.container))
                            drawContent()
                        }
                    },
            ) { CreditsScreen(transition, active = open, onBack = onBack) }
        }
    }
}

/** The measured placeholder stays in layout while its child travels from the card. */
@Composable
internal fun CreditsSharedElement(
    transition: CreditsTransition,
    source: CreditsAnchor.() -> Rect,
    modifier: Modifier = Modifier,
    hideWithoutAnchorBefore: Int = 100,
    content: @Composable BoxScope.() -> Unit,
) {
    var destination by remember { mutableStateOf(Rect.Zero) }
    Box(modifier.onGloballyPositioned {
        val offset = it.positionInRoot()
        destination = Rect(offset.x, offset.y, offset.x + it.size.width, offset.y + it.size.height)
    }) {
        Box(Modifier.graphicsLayer {
            val initial = transition.anchor?.source()
            if (initial != null && destination.width > 0 && destination.height > 0) {
                val t = transition.container
                val ratio = min(initial.width / destination.width, initial.height / destination.height)
                val delta = initial.center - destination.center
                scaleX = ratio + (1f - ratio) * t
                scaleY = scaleX
                translationX = delta.x * (1f - t)
                translationY = delta.y * (1f - t)
                alpha = 1f
            } else {
                scaleX = 1f
                scaleY = 1f
                translationX = 0f
                translationY = 0f
                alpha = transition.opacity(hideWithoutAnchorBefore, 310)
            }
        }, content = content)
    }
}
