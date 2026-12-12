package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 详情面板宽度：星图与面板共用同一套计算，避免两处取值不一致。 */
internal fun creditPanelWidth(maxWidth: Dp): Dp = minOf(480.dp, maxWidth * .52f)

/** 面板占据的横向比例，用于给聚焦取景留出空间。 */
internal fun creditPanelShare(maxWidth: Dp): Float =
    if (maxWidth.value <= 0f) 0f else (creditPanelWidth(maxWidth) / maxWidth).coerceIn(0f, .6f)

/** 缩放限度。 */
internal const val creditsMinZoom = .85f
internal const val creditsMaxZoom = 2.2f

/** 自动聚焦的统一运镜：固定倍率 + 固定落点（星心落在视野中部偏左，给右侧面板留位）。 */
private const val creditsFocusZoom = 1.45f
private const val focusAnchorX = .3f
private const val focusAnchorY = .5f

/** 纵向额外余地，让靠近底部的星也能往中间挪一点。 */
private const val panSlackY = .12f

/** 节点的图内相对位置。 */
internal fun CreditProject.point(): Offset = when (this) {
    CreditProject.DASHROOT -> Offset(.438f, .46f)
    CreditProject.PARTFLASHER -> Offset(.417f, .105f)
    CreditProject.AVBTOOL -> Offset(.151f, .401f)
    CreditProject.KPATCH_NEXT -> Offset(.172f, .748f)
    CreditProject.KERNELSU -> Offset(.614f, .348f)
    CreditProject.GHOSTLOCK -> Offset(.55f, .767f)
    CreditProject.ANDROID_BOOTIMG -> Offset(.777f, .169f)
    CreditProject.NEBUSEC -> Offset(.72f, .901f)
}

/**
 * 星图视角：缩放与平移的唯一来源。
 *
 * 用户不再直接操作视角（手动拖拽 / 双指缩放都已移除），所有视角变化都从这里的方法发出，
 * 因此「限度」只需要在这一处保证：缩放固定在 [creditsMinZoom]–[creditsMaxZoom]，
 * 平移以「内容不被拖出可视区」为准；详情面板打开时以面板左缘为可视右界。
 */
internal class CreditsViewState {
    private val step = Animatable(0f)

    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set

    /** 星图区域在根坐标中的位置与尺寸。 */
    var origin by mutableStateOf(Offset.Zero)
        private set
    var area by mutableStateOf(Size.Zero)
        private set

    /** 详情面板占用的横向比例，0 表示没有面板。 */
    var panelShare by mutableFloatStateOf(0f)

    /** 节点在星图本地（未变换）坐标中的范围：用于点击命中。 */
    val nodes = mutableStateMapOf<CreditProject, Rect>()

    /** 星星本体的视觉中心（不含名称）：选中框与运镜都以它为准。 */
    val stars = mutableStateMapOf<CreditProject, Offset>()

    private val center: Offset get() = Offset(area.width / 2f, area.height / 2f)

    fun attach(origin: Offset, area: Size) {
        this.origin = origin
        this.area = area
    }

    fun report(project: CreditProject, bounds: Rect) {
        if (bounds.width > 0f && bounds.height > 0f) nodes[project] = bounds
    }

    fun reportStar(project: CreditProject, center: Offset) {
        stars[project] = center
    }

    /** 星图本地坐标 → 未变换的图内坐标。 */
    fun toGraph(local: Offset): Offset {
        val z = zoom
        if (z <= 0f) return local
        val c = center
        return c + (local - c - pan) / z
    }

    fun nodeAt(local: Offset): CreditProject? {
        val point = toGraph(local)
        return nodes.entries.firstOrNull { it.value.inflate(18f).contains(point) }?.key
    }

    /** 从当前视角平滑过渡到指定视角。 */
    suspend fun moveTo(targetZoom: Float, targetPan: Offset, millis: Int = 420) {
        val z = targetZoom.coerceIn(creditsMinZoom, creditsMaxZoom)
        val p = clamp(z, targetPan)
        if (!ValueAnimator.areAnimatorsEnabled()) {
            zoom = z
            pan = p
            step.snapTo(1f)
            return
        }
        val fromZoom = zoom
        val fromPan = pan
        step.snapTo(0f)
        step.animateTo(1f, tween(millis, easing = WizardMotion.EnterEasing)) {
            zoom = fromZoom + (z - fromZoom) * value
            pan = Offset(
                fromPan.x + (p.x - fromPan.x) * value,
                fromPan.y + (p.y - fromPan.y) * value,
            )
        }
    }

    /**
     * 选中某颗星时的运镜：统一倍率 + 统一落点。
     *
     * 星心固定落在 [focusAnchorX]×宽、[focusAnchorY]×高；只有当名称会伸到面板下面时，
     * 才按名称实际长度把落点往左收（收不动就以边界为准），避免遮挡。
     */
    fun focusFor(project: CreditProject, share: Float, padding: Float): Pair<Float, Offset>? {
        if (area.width <= 0f || area.height <= 0f) return null
        val zoom = creditsFocusZoom
        val star = stars[project] ?: Offset(area.width * project.point().x, area.height * project.point().y)
        val reach = ((nodes[project]?.right ?: star.x) - star.x).coerceAtLeast(0f) * zoom
        val panelLeft = area.width * (1f - share)
        val targetX = (area.width * focusAnchorX)
            .coerceAtMost(panelLeft - padding - reach)
            .coerceAtLeast(padding)
        val anchor = Offset(targetX, area.height * focusAnchorY)
        return zoom to clamp(zoom, anchor - center - (star - center) * zoom)
    }

    private fun clamp(zoom: Float, pan: Offset): Offset {
        val w = area.width
        val h = area.height
        if (w <= 0f || h <= 0f) return pan
        // 内容横向范围 [0, w] 变换后的左右缘；右缘只允许到面板左界，被面板盖住的区域不需要内容。
        val visibleRight = w * (1f - panelShare.coerceIn(0f, .6f))
        val minX = visibleRight - w * (1f + zoom) / 2f
        val maxX = w * (zoom - 1f) / 2f
        val minY = h * (1f - zoom) / 2f - h * panSlackY
        val maxY = h * (zoom - 1f) / 2f + h * panSlackY
        return Offset(
            pan.x.coerceIn(minX.coerceAtMost(maxX), maxX.coerceAtLeast(minX)),
            pan.y.coerceIn(minY.coerceAtMost(maxY), maxY.coerceAtLeast(minY)),
        )
    }
}
