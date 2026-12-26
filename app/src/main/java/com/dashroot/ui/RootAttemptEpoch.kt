package com.dashroot.ui

import android.content.Context
import android.provider.Settings

/**
 * 重启门禁："同一次开机只赌一次"。
 *
 * 依据（2026-11-29 现场日志）：某次开机上 W1 累计 58 次尝试 0 命中，重启一次即通过；
 * 重启唯一改变的是 KASLR slide 与内核堆布局。因此在同一次开机内反复重试没有意义。
 *
 * 判定只用系统开机计数（`Settings.Global.BOOT_COUNT`）：
 * 记录"失败发生在第几次开机"，只有计数前进才认为用户**真的**重启过。
 * 应用在没有 root 时无法自行重启设备（`StageProgress.reboot()` 依赖 su），
 * 所以这里只能做"验证"，重启动作必须由用户完成。
 */
internal object RootAttemptEpoch {

    private const val PREFS = "root_epoch"
    private const val KEY_FAILED_BOOT_COUNT = "failed_boot_count"
    private const val KEY_FAILURE = "failure"
    private const val KEY_AT = "failed_at_ms"

    fun bootCount(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: RuntimeException) {
        -1
    }

    /** 记录一次失败；默认只记录值得重启的失败，扩展后端也可通过 [forceRequireReboot] 显式锁定重启门禁。 */
    fun recordFailure(
        context: Context,
        failure: SessionFailure,
        message: String,
        forceRequireReboot: Boolean = false,
    ) {
        if (DebugBypassPrefs.isEnabled(context)) return
        if (!forceRequireReboot && !rebootWorthy(failure)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_FAILED_BOOT_COUNT, bootCount(context))
            .putString(KEY_FAILURE, message.take(300))
            .putLong(KEY_AT, System.currentTimeMillis())
            .commit()
    }

    /** 同一次开机内已失败过 → 必须先重启（调试模式开启时放行）。 */
    fun needsReboot(context: Context): Boolean {
        if (DebugBypassPrefs.isEnabled(context)) return false
        val preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val lastFailed = preferences.getInt(KEY_FAILED_BOOT_COUNT, -1)
        val blocked = needsReboot(lastFailed, bootCount(context))
        if (!blocked && lastFailed >= 0) clear(context)
        return blocked
    }

    fun lastFailureMessage(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_FAILURE, "").orEmpty()

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }
}

/**
 * 纯判定：`lastFailedBootCount` 是失败发生时的开机计数，`currentBootCount` 是现在的。
 *
 * - 任一侧未知（< 0）→ 不拦（宁可放行也不误挡）。
 * - 当前计数没有超过失败时的计数 → 认为用户没重启过 → 拦。
 * - 计数前进（含设备重启后计数回绕倒退的极端情况）→ 放行。
 */
internal fun needsReboot(lastFailedBootCount: Int, currentBootCount: Int): Boolean =
    lastFailedBootCount >= 0 && currentBootCount >= 0 && currentBootCount <= lastFailedBootCount
