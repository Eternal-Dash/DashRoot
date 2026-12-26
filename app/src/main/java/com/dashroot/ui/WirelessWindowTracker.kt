package com.dashroot.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 宿主 Activity 窗口与分屏覆盖观察结果（纯数据，便于单测）。
 */
internal enum class AdjacentLaunchOutcome {
    /** 当前未发起相邻分屏跳转。 */
    NONE,
    /** 已发出相邻分屏请求，正在观察系统窗口最终形态。 */
    PENDING,
    /** 发起相邻请求后，DashRoot 保持可见（成功分屏或已处于小窗/多窗口）。 */
    STAYED_VISIBLE,
    /** 发起相邻请求后短窗口期内未进入多窗口且自身进入 onStop，说明被全屏覆盖切到后台。 */
    COVERED_FULLSCREEN,
}

internal data class HostWindowSnapshot(
    val visible: Boolean = true,
    val inMultiWindow: Boolean = false,
    val windowWidthPx: Int = 0,
    val windowHeightPx: Int = 0,
    val maxWidthPx: Int = 0,
    val maxHeightPx: Int = 0,
    val launchOutcome: AdjacentLaunchOutcome = AdjacentLaunchOutcome.NONE,
    val launchSessionId: Long = 0L,
) {
    /** 当前窗口明显窄于最大可用宽度或高度（例如左右分屏或自由小窗）。 */
    val isCompactWindow: Boolean
        get() = inMultiWindow ||
            (maxWidthPx > 0 && windowWidthPx > 0 && windowWidthPx < (maxWidthPx * 0.85f).toInt()) ||
            (maxHeightPx > 0 && windowHeightPx > 0 && windowHeightPx < (maxHeightPx * 0.85f).toInt())
}

/**
 * 发起相邻分屏启动时的基准记录（与「跳关于本机 / 跳通知设置」等普通跳转彻底隔离）。
 */
internal data class AdjacentLaunchRecord(
    val sessionId: Long,
    val requestedAtElapsedMs: Long,
    val wasMultiWindowBefore: Boolean,
    val widthBeforePx: Int,
    val heightBeforePx: Int,
)

/**
 * 纯逻辑判定（无 Android 依赖，供单元测试直接覆盖）：
 * 判断在 `onStop()` 到来时，是否应将本次相邻分屏请求判定为「被全屏覆盖切到后台」。
 */
internal fun evaluateStopAfterAdjacentLaunch(
    record: AdjacentLaunchRecord?,
    nowElapsedMs: Long,
    isChangingConfigurations: Boolean,
    isInMultiWindowNow: Boolean,
    isInteractive: Boolean,
    isKeyguardLocked: Boolean,
    windowMs: Long = WirelessWindowTracker.ADJACENT_OBSERVE_WINDOW_MS,
): AdjacentLaunchOutcome {
    if (record == null) return AdjacentLaunchOutcome.NONE
    // 旋转/配置变更重建或锁屏息屏绝不算作「设置不支持分屏」。
    if (isChangingConfigurations || !isInteractive || isKeyguardLocked) {
        return AdjacentLaunchOutcome.PENDING
    }
    val elapsed = nowElapsedMs - record.requestedAtElapsedMs
    if (elapsed < 0L || elapsed > windowMs) {
        return AdjacentLaunchOutcome.NONE
    }
    // 如果当前仍然不是多窗口，且刚发出相邻请求就进入 onStop，说明系统用全屏覆盖了 DashRoot。
    return if (!isInMultiWindowNow) {
        AdjacentLaunchOutcome.COVERED_FULLSCREEN
    } else {
        AdjacentLaunchOutcome.STAYED_VISIBLE
    }
}

/**
 * 统一在 `MainActivity` 层维护的窗口可见性、多窗口模式与分屏覆盖监测器：
 * - 不引入无障碍服务、不依赖厂商私有接口；
 * - 只监听本次显式标记的 `ADJACENT_WIRELESS_SETTINGS` 跳转，绝不污染「关于本机」或「通知设置」跳转。
 */
internal object WirelessWindowTracker {
    const val ADJACENT_OBSERVE_WINDOW_MS = 2_800L

    private val mutable = MutableStateFlow(HostWindowSnapshot())
    val state = mutable.asStateFlow()

    @Volatile
    private var pendingRecord: AdjacentLaunchRecord? = null

    /** 记录一次发向系统「无线调试」的相邻分屏启动请求。 */
    fun markAdjacentWirelessLaunch(activity: Activity?, sessionId: Long) {
        val inMw = activity?.isInMultiWindowMode == true
        val (w, h, _, _) = readWindowBounds(activity)
        pendingRecord = AdjacentLaunchRecord(
            sessionId = sessionId,
            requestedAtElapsedMs = SystemClock.elapsedRealtime(),
            wasMultiWindowBefore = inMw,
            widthBeforePx = w,
            heightBeforePx = h,
        )
        mutable.update {
            it.copy(
                inMultiWindow = inMw,
                launchOutcome = AdjacentLaunchOutcome.PENDING,
                launchSessionId = sessionId,
            )
        }
    }

    /** 清理本次分屏覆盖观察记录（例如用户主动退出配对或完成激活）。 */
    fun clearLaunchObservation() {
        pendingRecord = null
        mutable.update {
            if (it.launchOutcome == AdjacentLaunchOutcome.NONE && it.launchSessionId == 0L) {
                it
            } else {
                it.copy(launchOutcome = AdjacentLaunchOutcome.NONE, launchSessionId = 0L)
            }
        }
    }

    fun onActivityStarted(activity: Activity) {
        syncVisibleMetrics(activity)
    }

    fun onActivityResumed(activity: Activity) {
        syncVisibleMetrics(activity)
        val rec = pendingRecord
        val inMw = activity.isInMultiWindowMode
        val (w, h, _, _) = readWindowBounds(activity)
        val now = SystemClock.elapsedRealtime()
        if (rec != null && inMw) {
            val shrunk = rec.widthBeforePx > 0 && w > 0 && w < (rec.widthBeforePx * 0.9f).toInt()
            // 仅在窗口已稳定停留超过观察期后才彻底清除 pendingRecord，避免 HyperOS 4 先拉 1→6 再 125ms 踢回 6→1 的抖动误清。
            if ((!rec.wasMultiWindowBefore || shrunk) && (now - rec.requestedAtElapsedMs) > ADJACENT_OBSERVE_WINDOW_MS) {
                pendingRecord = null
            }
            if (!rec.wasMultiWindowBefore || shrunk) {
                mutable.update {
                    it.copy(
                        visible = true,
                        inMultiWindow = true,
                        windowWidthPx = w,
                        windowHeightPx = h,
                        launchOutcome = AdjacentLaunchOutcome.STAYED_VISIBLE,
                    )
                }
                WirelessAdbEngine.onHostWindowUpdate(
                    context = activity.applicationContext,
                    visible = true,
                    inMultiWindow = true,
                    splitCoverDetected = false,
                )
                return
            }
        }
        // 用户回到前台：如果之前已检测到分屏覆盖，保持该标记（供页内显示小窗教程并防止再次死循环拉分屏）。
        val keepCover = mutable.value.launchOutcome == AdjacentLaunchOutcome.COVERED_FULLSCREEN && !inMw
        if (!keepCover && rec != null) {
            if (now - rec.requestedAtElapsedMs > ADJACENT_OBSERVE_WINDOW_MS) {
                pendingRecord = null
            }
        }
        WirelessAdbEngine.onHostWindowUpdate(
            context = activity.applicationContext,
            visible = true,
            inMultiWindow = inMw,
            splitCoverDetected = keepCover,
        )
    }

    fun onActivityMultiWindowChanged(activity: Activity, isInMultiWindowMode: Boolean) {
        val (w, h, maxW, maxH) = readWindowBounds(activity)
        val rec = pendingRecord
        // 关键：进入多窗口时不立即清空 pendingRecord！
        // HyperOS 4 会在 125ms 内先将宿主从 FULLSCREEN(1) 拉到 MULTI_WINDOW(6)，随后因设置不支持分屏踢回 6→1 再触发 onStop()。
        val nextOutcome = when {
            isInMultiWindowMode -> AdjacentLaunchOutcome.STAYED_VISIBLE
            rec != null -> AdjacentLaunchOutcome.PENDING
            else -> mutable.value.launchOutcome
        }
        mutable.update {
            it.copy(
                inMultiWindow = isInMultiWindowMode,
                windowWidthPx = w,
                windowHeightPx = h,
                maxWidthPx = maxW,
                maxHeightPx = maxH,
                launchOutcome = nextOutcome,
            )
        }
        WirelessAdbEngine.onHostWindowUpdate(
            context = activity.applicationContext,
            visible = mutable.value.visible,
            inMultiWindow = isInMultiWindowMode,
            splitCoverDetected = if (isInMultiWindowMode) false else mutable.value.launchOutcome == AdjacentLaunchOutcome.COVERED_FULLSCREEN,
        )
    }

    fun onActivityStopped(activity: Activity) {
        val app = activity.applicationContext
        val pm = app.getSystemService(PowerManager::class.java)
        val km = app.getSystemService(KeyguardManager::class.java)
        val interactive = pm?.isInteractive ?: true
        val locked = km?.isKeyguardLocked ?: false
        val inMw = activity.isInMultiWindowMode
        val outcome = evaluateStopAfterAdjacentLaunch(
            record = pendingRecord,
            nowElapsedMs = SystemClock.elapsedRealtime(),
            isChangingConfigurations = activity.isChangingConfigurations,
            isInMultiWindowNow = inMw,
            isInteractive = interactive,
            isKeyguardLocked = locked,
        )
        val covered = outcome == AdjacentLaunchOutcome.COVERED_FULLSCREEN
        if (covered || outcome == AdjacentLaunchOutcome.NONE) {
            pendingRecord = null
        }
        mutable.update { cur ->
            val nextOutcome = when {
                covered -> AdjacentLaunchOutcome.COVERED_FULLSCREEN
                outcome == AdjacentLaunchOutcome.STAYED_VISIBLE -> AdjacentLaunchOutcome.STAYED_VISIBLE
                else -> cur.launchOutcome
            }
            cur.copy(
                visible = false,
                inMultiWindow = inMw,
                launchOutcome = nextOutcome,
            )
        }
        WirelessAdbEngine.onHostWindowUpdate(
            context = app,
            visible = false,
            inMultiWindow = inMw,
            splitCoverDetected = covered || (mutable.value.launchOutcome == AdjacentLaunchOutcome.COVERED_FULLSCREEN && !inMw),
        )
    }

    private fun syncVisibleMetrics(activity: Activity) {
        val inMw = activity.isInMultiWindowMode
        val (w, h, maxW, maxH) = readWindowBounds(activity)
        mutable.update {
            it.copy(
                visible = true,
                inMultiWindow = inMw,
                windowWidthPx = w,
                windowHeightPx = h,
                maxWidthPx = maxW,
                maxHeightPx = maxH,
            )
        }
    }

    private data class BoundsQuad(val w: Int, val h: Int, val maxW: Int, val maxH: Int)

    private fun readWindowBounds(activity: Activity?): BoundsQuad {
        if (activity == null) return BoundsQuad(0, 0, 0, 0)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val wm = activity.getSystemService(WindowManager::class.java)
                val cur = wm.currentWindowMetrics.bounds
                val max = wm.maximumWindowMetrics.bounds
                BoundsQuad(cur.width(), cur.height(), max.width(), max.height())
            } else {
                val dm = activity.resources.displayMetrics
                BoundsQuad(dm.widthPixels, dm.heightPixels, dm.widthPixels, dm.heightPixels)
            }
        }.getOrDefault(BoundsQuad(0, 0, 0, 0))
    }
}
