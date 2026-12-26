package com.dashroot.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Typeface
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private val turnoutEase = CubicBezierEasing(.77f, 0f, .175f, 1f)
private val inkPanel = Color(0xFF151517)

// Paths, paints and dash intervals live for one size/theme, never one frame.
private class Rails(points: List<Offset>, rounded: Boolean) {
    val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    val dashes = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.lastIndex) {
            val p = points[i]
            // Keep the pivot and the entire blade on the exact diagonal.
            if (!rounded || i == 1) {
                lineTo(p.x, p.y)
            } else {
                val incoming = points[i - 1] - p
                val outgoing = points[i + 1] - p
                val r = minOf(18f, incoming.getDistance() * .45f, outgoing.getDistance() * .45f)
                val a = p + incoming * (r / incoming.getDistance())
                val b = p + outgoing * (r / outgoing.getDistance())
                lineTo(a.x, a.y)
                quadTo(p.x, p.y, b.x, b.y)
            }
        }
        lineTo(points.last().x, points.last().y)
    }
    val measure = PathMeasure(path, false)
    val visible = Path()
    val position = FloatArray(2)

    fun trace(canvas: Canvas, fraction: Float) {
        visible.rewind()
        if (measure.getSegment(0f, measure.length * fraction, visible, true)) canvas.drawPath(visible, pen)
    }

    fun stroke(color: Color, width: Float, alpha: Float = 1f): Paint {
        pen.style = Paint.Style.STROKE
        pen.color = color.copy(alpha = alpha.coerceIn(0f, 1f)).toArgb()
        pen.strokeWidth = width
        return pen
    }

    fun dot(canvas: Canvas, x: Float, y: Float, radius: Float, color: Color, opacity: Float = 1f) {
        pen.style = Paint.Style.FILL
        pen.color = color.copy(alpha = opacity.coerceIn(0f, 1f)).toArgb()
        canvas.drawCircle(x, y, radius, pen)
    }

    fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Color,
             opacity: Float = 1f, align: Paint.Align = Paint.Align.LEFT) {
        label.textAlign = align
        label.textSize = size
        label.color = color.copy(alpha = opacity.coerceIn(0f, 1f)).toArgb()
        canvas.drawText(value, x, y, label)
    }

    fun blade(canvas: Canvas, pivot: Offset, angle: Float, progress: Float, length: Float,
              color: Color, surface: Color, appear: Float = 1f) {
        val pulse = segment(progress, if (length == 40f) .65f else .72f, 1f)
        canvas.save()
        canvas.translate(pivot.x, pivot.y)
        val scale = .6f + .4f * appear
        canvas.scale(scale, scale)
        if (pulse > 0f && pulse < 1f) {
            canvas.drawCircle(0f, 0f, 9f + 16f * pulse, stroke(color, 1.6f, .52f * sin(PI * pulse).toFloat()))
        }
        dot(canvas, 0f, 0f, 8.5f, surface, appear)
        canvas.drawCircle(0f, 0f, 8.5f, stroke(color, 2f, appear))
        canvas.rotate(angle * progress)
        canvas.drawLine(0f, 0f, length, 0f, stroke(color, 3.5f, appear))
        dot(canvas, 0f, 0f, 3.4f, color, appear)
        canvas.restore()
    }
}

@Composable
internal fun PrepTracks(clock: SwitchyardClockState, request: SwitchyardLaunchRequest) {
    val colors = P
    val a = "TRACK A · ${request.env.activeSpec.displayName}（旧轨）"
    val b = "TRACK B · ${request.target.spec.displayName}（主轨）"
    Spacer(Modifier.fillMaxSize().graphicsLayer {
        alpha = 1f - segment(clock.morph, .04f, .42f)
    }.drawWithCache {
        val rails = Rails(SwitchyardGeometry.route, rounded = true)
        val vp = SwitchyardGeometry.viewport(size.width, size.height)
        onDrawBehind {
            val track = clock.track
            if (track <= 0f) return@onDrawBehind
            val c = drawContext.canvas.nativeCanvas
            c.save()
            c.translate(vp.x(0f), vp.y(0f))
            c.scale(vp.scale, vp.scale)
            val blade = clock.blade
            val aOpacity = track * (.85f - .53f * blade)
            val bOpacity = track * (.28f + .67f * blade)
            val end = 128f + 1264f * track
            with(rails) {
                pen.pathEffect = dashes
                c.drawLine(128f, 369f, end, 369f, stroke(colors.sub, 1.8f, aOpacity))
                pen.pathEffect = null
                c.drawLine(128f, 713f, end, 713f, stroke(colors.sub, 1.9f, .38f * track))
                text(c, a, 1390f, 354f, 14f, colors.sub, aOpacity, Paint.Align.RIGHT)
                text(c, b, 130f, 741f, 14f, colors.ink, bOpacity)
                stroke(colors.sub, 2f, .2f)
                trace(c, track)
                val progress = clock.route
                stroke(colors.ink, 2.5f, .86f)
                trace(c, progress)
                SwitchyardGeometry.prep.forEachIndexed { i, r ->
                    val wake = SwitchyardGeometry.wake[i]
                    dot(c, r.left, r.center.y, 4f, colors.ink, segment(progress, wake, wake + .04f))
                }
                val appear = clock.enter(2120f, 2320f)
                blade(c, SwitchyardGeometry.route[1], SwitchyardGeometry.prepAngle, blade, 40f,
                    colors.ink, colors.bg, appear)
                text(c, "SWITCH 29.4°", 908f, 354f, 13f, colors.ink, segment(blade, .45f, .95f))
            }
            c.restore()
        }
    })
}

@Composable
internal fun DispatchPanel(
    clock: SwitchyardClockState,
    request: SwitchyardLaunchRequest,
    step: SwitchyardStep,
    stepStatus: SwapStepRunStatus,
    done: Boolean,
    s: Float,
    modifier: Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val corner = RoundedCornerShape((23 * s).coerceIn(14f, 22f).dp)
    val trackBadge = when {
        done -> "刷入完成 · 等待重启"
        stepStatus == SwapStepRunStatus.FAILED -> "步骤 ${step.orderLabel} · 已阻断"
        stepStatus == SwapStepRunStatus.RUNNING -> "步骤 ${step.orderLabel} · 执行中"
        stepStatus == SwapStepRunStatus.WAITING_INSTALL -> "步骤 02 · 等待安装管理器"
        stepStatus == SwapStepRunStatus.PASSED -> "步骤 ${step.orderLabel} · 已通过"
        step.order == 1 -> "TRACK A · 环境准备"
        step.order == 2 -> "转辙 · 获取目标方案"
        else -> "TRACK B · 待确认执行"
    }
    Column(modifier.graphicsLayer {
        val appear = clock.enter(5450f, 6000f)
        alpha = appear
        translationY = (22 * s).dp.toPx() * (1f - appear)
    }, verticalArrangement = Arrangement.spacedBy((16 * s).dp)) {
        Column(Modifier.weight(1.35f).fillMaxWidth().background(inkPanel, corner)
            .border(1.dp, Color.White.copy(.12f), corner).padding(horizontal = (22 * s).dp, vertical = (14 * s).dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("联锁道岔实时轨图", Modifier.weight(1f), color = Color.White.copy(.78f),
                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Box(
                    Modifier.background(Color.White.copy(.1f), CircleShape)
                        .padding(horizontal = 9.dp, vertical = 3.dp),
                ) {
                    LocalSwap(trackBadge, alignment = Alignment.Center, verticalDrift = 4.dp) { badge ->
                        Text(badge, color = Color.White, fontSize = 10.5.sp, maxLines = 1)
                    }
                }
            }
            LiveTrack(clock, request, step, done)
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().background(P.card, corner)
                .border(1.dp, P.line, corner)
                .padding(horizontal = (21 * s).dp, vertical = (14 * s).dp),
        ) {
            AnimatedContent(
                targetState = step,
                contentKey = { it.order },
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        val forward = targetState.order >= initialState.order
                        val dir = if (forward) 1 else -1
                        (fadeIn(tween(260, delayMillis = 40, easing = WizardMotion.EnterEasing)) +
                            slideInHorizontally(tween(300, easing = WizardMotion.EnterEasing)) { (dir * 22 * s).roundToInt() }) togetherWith
                            (fadeOut(tween(150, easing = WizardMotion.ExitEasing)) +
                                slideOutHorizontally(tween(180, easing = WizardMotion.ExitEasing)) { (-dir * 16 * s).roundToInt() })
                    }
                },
                label = "switchyard-step-detail",
            ) { displayed ->
                val live = if (displayed.order == step.order) step else displayed
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(live.orderLabel, Modifier.size(27.dp).background(P.ink, RoundedCornerShape(8.dp))
                            .wrapContentSize(), fontSize = 11.sp, color = P.inverse, fontWeight = FontWeight.Bold)
                        Column(Modifier.weight(1f)) {
                            Text(live.title, fontSize = 14.sp, color = P.ink, fontWeight = FontWeight.Bold)
                            Text(
                                live.description,
                                fontSize = 11.5.sp,
                                color = P.sub,
                                lineHeight = 15.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Text(live.tag, Modifier.background(P.soft, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                            fontSize = 10.sp, color = P.sub, maxLines = 1)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy((12 * s).dp)) {
                        Signal(live.metric1Label, live.metric1Value, Modifier.weight(1.35f))
                        Signal(live.metric2Label, live.metric2Value, Modifier.weight(1f))
                        Signal(live.metric3Label, live.metric3Value, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun Signal(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(P.soft, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp)) {
        Text(label, color = P.sub, fontSize = 10.sp, maxLines = 1)
        Text(value, color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun LiveTrack(clock: SwitchyardClockState, request: SwitchyardLaunchRequest, step: SwitchyardStep, done: Boolean) {
    val from = "TRACK A · ${request.env.activeSpec.displayName}"
    val to = "TRACK B · ${request.target.spec.displayName}"
    Spacer(Modifier.fillMaxSize().drawWithCache {
        val g = SwitchyardGeometry
        val rails = Rails(g.schematic, rounded = false)
        val s = minOf(size.width / 1200f, size.height / 248f)
        val labels = List(6) { "0${it + 1}" }
        onDrawBehind {
            val c = drawContext.canvas.nativeCanvas
            c.save()
            c.translate((size.width - 1200f * s) / 2f, (size.height - 248f * s) / 2f)
            c.scale(s, s)
            val ov = clock.overall
            val turn = turnoutEase.transform(segment(ov, .14f, .28f))
            val white = Color.White
            with(rails) {
                stroke(white, 1.6f, .12f)
                repeat(28) { i ->
                    val x = 80f + 38f * i
                    c.drawLine(x, 188f, x, 200f, pen)
                }
                pen.pathEffect = dashes
                c.drawLine(60f, 74f, 1140f, 74f, stroke(white, 3f, .38f - .24f * turn))
                pen.pathEffect = null
                c.drawLine(60f, 194f, 1140f, 194f, stroke(white, 3.5f, .2f))
                c.drawPath(path, pen)
                text(c, from, 1140f, 51f, 16f, white, .55f, Paint.Align.RIGHT)
                text(c, to, 60f, 230f, 16f, white, .74f)
                stroke(white, 4f)
                trace(c, ov)
                blade(c, g.schematic[1], g.executionAngle, turn, 54f, white, inkPanel)
                g.stations.forEachIndexed { i, station ->
                    val passed = ov >= g.stops[i] - .005f
                    val active = step.order == i + 1
                    val x = station.x
                    val y = station.y
                    if (active) {
                        val pulse = if (done) 0f else sin(PI * (ov * 6f - i)).toFloat().coerceIn(0f, 1f)
                        c.drawCircle(x, y, 15f + 7f * pulse, stroke(white, 2f, .48f - .24f * pulse))
                    }
                    dot(c, x, y, 6f, if (passed) white else inkPanel)
                    c.drawCircle(x, y, 6f, stroke(white, 2f))
                    text(c, labels[i], x, y - 25f, 16f, white, if (passed || active) 1f else .55f, Paint.Align.CENTER)
                }
                measure.getPosTan(measure.length * ov, position, null)
                val x = position[0]
                val y = position[1]
                pen.style = Paint.Style.FILL
                pen.color = white.toArgb()
                c.drawRoundRect(x - 25f, y - 14f, x + 25f, y + 14f, 14f, 14f, pen)
                text(c, if (done) "✓" else step.orderLabel, x, y + 5.5f, 16f, inkPanel, align = Paint.Align.CENTER)
            }
            c.restore()
        }
    })
}
