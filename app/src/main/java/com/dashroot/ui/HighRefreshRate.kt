package com.dashroot.ui

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Window
import kotlin.math.abs

/**
 * 纯逻辑高刷模式描述，无 Android 依赖，便于单元测试。
 */
internal data class RefreshModeSpec(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

/**
 * 纯应用层高刷决策结果（方案 A：零 SurfaceView、零主线程轮询）：
 * - [preferredDisplayModeId] 恒为 0：清除历史版本或旧 Window 配置可能残留的硬锁模式 ID，
 *   避免 WindowManager 写入与系统上限冲突的 `Exact` 投票。
 * - [preferredRefreshRate] 与 [viewFrameRate] 指向同分辨率最高刷新率（如 165Hz），
 *   当设备处于 60Hz 低刷屏/低刷模式时返回 `enabled = false` 以便撤销此前的高刷请求。
 */
internal data class HighRefreshDecision(
    val enabled: Boolean,
    val preferredDisplayModeId: Int,
    val preferredRefreshRate: Float,
    val viewFrameRate: Float,
)

internal object HighRefreshPolicy {
    private const val HIGH_REFRESH_THRESHOLD_HZ = 75f

    fun decide(
        supportedModes: List<RefreshModeSpec>,
        currentWidth: Int,
        currentHeight: Int,
        currentRefreshRate: Float,
    ): HighRefreshDecision {
        val sameRes = supportedModes.filter { it.width == currentWidth && it.height == currentHeight }
        val peak = sameRes.maxByOrNull { it.refreshRate }?.refreshRate ?: currentRefreshRate
        if (peak < HIGH_REFRESH_THRESHOLD_HZ) {
            return HighRefreshDecision(
                enabled = false,
                preferredDisplayModeId = 0,
                preferredRefreshRate = 0f,
                viewFrameRate = 0f,
            )
        }
        return HighRefreshDecision(
            enabled = true,
            preferredDisplayModeId = 0,
            preferredRefreshRate = peak,
            viewFrameRate = peak,
        )
    }
}

/**
 * 纯应用层全局高刷控制器（不修改任何系统设置，无 SurfaceView 挖洞、无主线程轮询）：
 * 1. 清除容易与系统 120Hz 上限冲突的 `preferredDisplayModeId` 硬锁，改为 `preferredRefreshRate` 软偏好；
 * 2. 在 API 35+ 统一关闭帧率省电平衡、开启触摸提频，并将 `decorView.requestedFrameRate` 指向同分辨率峰值刷新率；
 * 3. 当切换至 60Hz 显示环境时主动撤销高刷请求，并通过缓存去重避免弹窗开合/显示回调引起的重复写入抖动。
 */
internal class HighRefreshController(private val activity: Activity) : DisplayManager.DisplayListener {
    private data class AppliedState(
        val displayId: Int,
        val enabled: Boolean,
        val preferredRefreshRate: Float,
        val viewFrameRate: Float,
    )

    private val displayManager = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false
    private var lastApplied: AppliedState? = null

    fun onCreate() {
        if (!registered && displayManager != null) {
            displayManager.registerDisplayListener(this, mainHandler)
            registered = true
        }
    }

    fun onAttachedToWindow() {
        applyWindowPolicy()
    }

    fun onResume() {
        applyWindowPolicy()
    }

    fun onWindowFocusChanged(hasFocus: Boolean) {
        if (hasFocus) applyWindowPolicy()
    }

    fun onDestroy() {
        if (registered) {
            displayManager?.unregisterDisplayListener(this)
            registered = false
        }
        lastApplied = null
    }

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit
    override fun onDisplayChanged(displayId: Int) {
        val currentId = resolveDisplay()?.displayId ?: Display.DEFAULT_DISPLAY
        if (displayId == currentId) {
            applyWindowPolicy()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveDisplay(): Display? {
        val w = activity.window ?: return null
        return if (Build.VERSION.SDK_INT >= 30) {
            w.decorView.display ?: activity.display
        } else {
            activity.windowManager.defaultDisplay
        }
    }

    @Suppress("DEPRECATION")
    fun applyWindowPolicy() {
        val w: Window = activity.window ?: return
        val display = resolveDisplay() ?: return
        val currentMode = display.mode
        val specs = display.supportedModes.map {
            RefreshModeSpec(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate)
        }
        val decision = HighRefreshPolicy.decide(
            supportedModes = specs,
            currentWidth = currentMode.physicalWidth,
            currentHeight = currentMode.physicalHeight,
            currentRefreshRate = currentMode.refreshRate,
        )
        val next = AppliedState(
            displayId = display.displayId,
            enabled = decision.enabled,
            preferredRefreshRate = decision.preferredRefreshRate,
            viewFrameRate = decision.viewFrameRate,
        )
        val prev = lastApplied
        if (prev != null &&
            prev.displayId == next.displayId &&
            prev.enabled == next.enabled &&
            abs(prev.preferredRefreshRate - next.preferredRefreshRate) <= 0.01f &&
            abs(prev.viewFrameRate - next.viewFrameRate) <= 0.01f
        ) {
            return
        }

        if (Build.VERSION.SDK_INT >= 35) {
            if (decision.enabled) {
                w.isFrameRatePowerSavingsBalanced = false
                w.setFrameRateBoostOnTouchEnabled(true)
                w.decorView.requestedFrameRate = decision.viewFrameRate
            } else {
                w.isFrameRatePowerSavingsBalanced = true
                w.decorView.requestedFrameRate = 0f
            }
        }

        val attrs = w.attributes
        val targetRate = if (decision.enabled) decision.preferredRefreshRate else 0f
        if (attrs.preferredDisplayModeId != decision.preferredDisplayModeId ||
            abs(attrs.preferredRefreshRate - targetRate) > 0.01f
        ) {
            attrs.preferredDisplayModeId = decision.preferredDisplayModeId
            attrs.preferredRefreshRate = targetRate
            w.attributes = attrs
        }
        lastApplied = next
    }
}
