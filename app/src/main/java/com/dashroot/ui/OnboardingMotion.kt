package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val QuickPageMillis = 120
internal val QuickPageEasing = CubicBezierEasing(.16f, .72f, .28f, 1f)

internal enum class OnboardingDesign(val label: String, val description: String) {
    SCULPTURE("实心形变", "大轮廓连续变形，过渡柔和（横屏左图右文）。"),
    WINDOW("展开成窗", "窗口展开与收拢，层次分明（横屏左图右文）。"),
    ASSEMBLY("图块分合", "图块交错移动，分离与合拢（横屏左图右文）。");

    companion object {
        val Default = ASSEMBLY
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: Default
    }
}

private val forwardShapeMillis = intArrayOf(410, 370, 430, 480)
private val backwardShapeMillis = intArrayOf(340, 310, 350, 390)
private val ShapeEasing = CubicBezierEasing(.30f, .04f, .24f, 1f)
internal val OnboardingSettleEasing = CubicBezierEasing(.18f, .60f, .27f, 1f)

/** The timeline follows the same shapes in both directions and starts from its displayed position. */
@Stable
internal class OnboardingMotionState(initialPage: Int, playEntrance: Boolean) {
    private val animation = Animatable(initialPage.coerceIn(0, LAST_PAGE).toFloat())
    private val entrance = Animatable(if (initialPage == 0 && playEntrance) 0f else 1f)

    val position: Float get() = animation.value
    val entranceProgress: Float get() = entrance.value

    suspend fun playEntrance(reduceMotion: Boolean) {
        if (reduceMotion) entrance.snapTo(1f)
        else if (entrance.value < 1f) entrance.animateTo(1f, tween(420, easing = OnboardingSettleEasing))
    }

    suspend fun animateTo(page: Int, reduceMotion: Boolean) {
        val target = page.coerceIn(0, LAST_PAGE).toFloat()
        if (reduceMotion) {
            animation.snapTo(target)
            return
        }
        val distance = abs(target - animation.value)
        if (distance < .001f) {
            animation.snapTo(target)
            return
        }
        val forward = target > animation.value
        val edge = (if (forward) page - 1 else page).coerceIn(0, LAST_PAGE - 1)
        val fullDuration = if (forward) forwardShapeMillis[edge] else backwardShapeMillis[edge]
        val duration = (fullDuration * distance).roundToInt().coerceIn(100, 520)
        // Each piece eases on its own window within this shared timeline.
        animation.animateTo(target, tween(duration, easing = LinearEasing))
    }
}

internal const val LAST_PAGE = 4

@Composable
internal fun rememberOnboardingMotionState(page: Int, playEntrance: Boolean, reduceMotion: Boolean): OnboardingMotionState {
    val motion = remember { OnboardingMotionState(page, playEntrance) }
    LaunchedEffect(motion, reduceMotion) { motion.playEntrance(reduceMotion) }
    return motion
}

private data class Pose(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val roundness: Float = 2f,
    val lobe: Float = 0f,
    val rotation: Float = 0f,
    val alpha: Float = 1f,
)

private fun hidden(x: Float = 180f, y: Float = 125f) = Pose(x, y, 1f, 1f, alpha = 0f)

private fun poses(design: OnboardingDesign): List<List<Pose>> = when (design) {
    OnboardingDesign.SCULPTURE -> listOf(
        listOf(Pose(180f, 125f, 178f, 173f, lobe = .21f, rotation = 45f)),
        listOf(Pose(180f, 125f, 218f, 110f, lobe = .19f, rotation = -36f)),
        listOf(Pose(180f, 125f, 168f, 164f, roundness = 3.4f, rotation = 45f)),
        listOf(Pose(180f, 127f, 226f, 128f, roundness = 4.6f)),
        listOf(Pose(180f, 125f, 151f, 151f)),
    )
    OnboardingDesign.WINDOW -> listOf(
        listOf(Pose(169f, 120f, 181f, 101f, 3.7f, rotation = -19f), Pose(206f, 139f, 174f, 93f, 3.7f, rotation = 15f, alpha = .23f), hidden()),
        listOf(Pose(170f, 117f, 267f, 155f, 4.8f), Pose(187f, 137f, 263f, 151f, 4.8f, alpha = .19f), hidden()),
        listOf(Pose(181f, 104f, 251f, 119f, 4.1f), Pose(181f, 182f, 244f, 54f, 4f, alpha = .32f), Pose(133f, 104f, 42f, 42f, alpha = .42f)),
        listOf(Pose(169f, 128f, 181f, 182f, 4.4f, rotation = -12f), Pose(212f, 138f, 181f, 171f, 4.4f, rotation = 16f, alpha = .26f), hidden()),
        listOf(Pose(180f, 125f, 117f, 117f, 4.2f), Pose(180f, 125f, 164f, 164f, 4.2f, alpha = .18f), hidden()),
    )
    OnboardingDesign.ASSEMBLY -> listOf(
        listOf(Pose(126f, 118f, 109f, 142f, 3.6f, rotation = 24f), Pose(222f, 142f, 108f, 131f, 3.4f, rotation = 24f, alpha = .52f), Pose(243f, 68f, 44f, 44f, alpha = .27f)),
        listOf(Pose(133f, 149f, 153f, 76f, 3.1f, rotation = -32f), Pose(225f, 97f, 112f, 63f, 3.2f, rotation = -31f, alpha = .52f), Pose(244f, 187f, 42f, 42f, alpha = .26f)),
        listOf(Pose(142f, 101f, 132f, 105f, 4.3f), Pose(222f, 147f, 123f, 108f, 4.2f, alpha = .49f), Pose(107f, 178f, 46f, 46f, 3.8f, alpha = .24f)),
        listOf(Pose(169f, 133f, 147f, 134f, 3.7f, rotation = 45f), Pose(239f, 120f, 105f, 105f, 3.5f, rotation = 45f, alpha = .46f), Pose(104f, 90f, 46f, 44f, 3.3f, rotation = 45f, alpha = .27f)),
        listOf(Pose(180f, 125f, 140f, 140f, 3.8f), hidden(), hidden()),
    )
}

private const val SAMPLE_COUNT = 64
private const val ART_WIDTH = 360f
private const val ART_HEIGHT = 250f

private data class Contour(val points: FloatArray, val alpha: Float)

/** Sample matching anchors once; animation only interpolates coordinates and draws cached paths. */
private fun Pose.contour(): Contour {
    val rotationRadians = rotation * PI / 180.0
    val rotationCos = cos(rotationRadians).toFloat()
    val rotationSin = sin(rotationRadians).toFloat()
    val points = FloatArray(SAMPLE_COUNT * 2)
    repeat(SAMPLE_COUNT) { index ->
        val theta = 2 * PI * index / SAMPLE_COUNT
        val dx = cos(theta).toFloat()
        val dy = sin(theta).toFloat()
        val norm = (abs(dx).pow(roundness) + abs(dy).pow(roundness)).pow(1f / roundness)
        val radius = (1f + lobe * cos(theta * 4).toFloat()) / norm
        val localX = dx * radius * width / 2f
        val localY = dy * radius * height / 2f
        points[index * 2] = x + rotationCos * localX - rotationSin * localY
        points[index * 2 + 1] = y + rotationSin * localX + rotationCos * localY
    }
    return Contour(points, alpha)
}

private fun blend(start: Float, end: Float, progress: Float) = start + (end - start) * progress

private fun assemblyProgress(fraction: Float, piece: Int, merging: Boolean): Float {
    val start = when (piece) {
        0 -> if (merging) .05f else 0f
        1 -> if (merging) .02f else .09f
        else -> if (merging) 0f else .17f
    }
    val end = when (piece) {
        0 -> if (merging) .94f else .90f
        1 -> if (merging) .90f else 1f
        else -> if (merging) .86f else .98f
    }
    return ShapeEasing.transform(((fraction - start) / (end - start)).coerceIn(0f, 1f))
}

@Composable
internal fun OnboardingArt(
    design: OnboardingDesign, motion: OnboardingMotionState, ink: Color,
    showFinishCheck: Boolean, modifier: Modifier = Modifier,
) {
    val frames = remember(design) { poses(design).map { frame -> frame.map { it.contour() } } }
    val drawOrder = remember(design) {
        when (design) {
            OnboardingDesign.SCULPTURE -> intArrayOf(0)
            OnboardingDesign.WINDOW -> intArrayOf(1, 0, 2)
            OnboardingDesign.ASSEMBLY -> intArrayOf(1, 2, 0)
        }
    }
    val paths = remember(design) { Array(drawOrder.size) { Path() } }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val ambientState = if (!reducedMotion) {
        val inf = rememberInfiniteTransition(label = "onboarding-ambient")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(5400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "onboarding-float-phase",
        )
    } else null

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val ambientPhase = ambientState?.value ?: 0f
            val floatY = if (reducedMotion) 0f else sin(ambientPhase) * 4.5f
            val breatheScale = if (reducedMotion) 1f else 1f + 0.018f * cos(ambientPhase)
            val position = motion.position.coerceIn(0f, LAST_PAGE.toFloat())
            val sourceIndex = floor(position).toInt()
            val goalIndex = (sourceIndex + 1).coerceAtMost(LAST_PAGE)
            val fraction = position - sourceIndex
            val entrance = if (sourceIndex == 0) motion.entranceProgress else 1f
            val scale = minOf(size.width / ART_WIDTH, size.height / ART_HEIGHT) * blend(.78f, 1f, entrance) * breatheScale
            val translateX = (size.width - ART_WIDTH * scale) / 2f
            val translateY = (size.height - ART_HEIGHT * scale) / 2f + floatY.dp.toPx()

            // 背景极简呼吸精密圆环：衬托三套几何雕塑的空间纵深感。
            val ringCenter = Offset(size.width / 2f, size.height / 2f + floatY.dp.toPx() * 0.45f)
            val ringBase = minOf(size.width, size.height) * (0.37f + 0.015f * sin(position * PI.toFloat()))
            drawCircle(
                color = ink.copy(alpha = 0.055f * entrance),
                radius = ringBase,
                center = ringCenter,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = ink.copy(alpha = 0.032f * entrance),
                radius = ringBase * 1.24f,
                center = ringCenter,
                style = Stroke(width = 0.9.dp.toPx()),
            )
            val assembly = design == OnboardingDesign.ASSEMBLY
            val merging = goalIndex == LAST_PAGE
            drawOrder.forEachIndexed { layer, piece ->
                val start = frames[sourceIndex][piece]
                val end = frames[goalIndex][piece]
                val progress = if (assembly) assemblyProgress(fraction, piece, merging) else ShapeEasing.transform(fraction)
                val arc = if (assembly) sin(progress * PI).toFloat() else 0f
                val alpha = blend(start.alpha, end.alpha, progress)
                if (alpha <= .002f) return@forEachIndexed

                val outline = paths[layer]
                outline.rewind()
                var previousX = 0f
                var previousY = 0f
                val lift = when (piece) {
                    0 -> -19f * arc
                    1 -> 14f * arc
                    else -> 28f * arc
                }
                val drift = when (piece) {
                    0 -> -7f * arc
                    1 -> 15f * arc
                    else -> 12f * arc
                }
                for (index in 0..SAMPLE_COUNT) {
                    val point = index % SAMPLE_COUNT * 2
                    val x = translateX + scale * (blend(start.points[point], end.points[point], progress) + drift)
                    val y = translateY + scale * (blend(start.points[point + 1], end.points[point + 1], progress) + lift)
                    when (index) {
                        0 -> Unit
                        1 -> outline.moveTo((previousX + x) / 2f, (previousY + y) / 2f)
                        else -> outline.quadraticTo(previousX, previousY, (previousX + x) / 2f, (previousY + y) / 2f)
                    }
                    previousX = x
                    previousY = y
                }
                val nextX = translateX + scale * (blend(start.points[2], end.points[2], progress) + drift)
                val nextY = translateY + scale * (blend(start.points[3], end.points[3], progress) + lift)
                outline.quadraticTo(previousX, previousY, (previousX + nextX) / 2f, (previousY + nextY) / 2f)
                outline.close()
                drawPath(outline, ink.copy(alpha = alpha * blend(.7f, 1f, entrance)))
            }
        }
        if (showFinishCheck) {
            val mark = if (P == Dark) R.drawable.ic_success_light else R.drawable.ic_success_dark
            AssetIcon(mark, null, Modifier.fillMaxHeight(.21f).aspectRatio(1f).graphicsLayer {
                val progress = OnboardingSettleEasing.transform(((motion.position - 3.75f) / .25f).coerceIn(0f, 1f))
                alpha = progress
                scaleX = .82f + .18f * progress
                scaleY = scaleX
            })
        }
    }
}
