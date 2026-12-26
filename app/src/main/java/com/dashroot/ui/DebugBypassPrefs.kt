package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 开发者调试开关：跳过全部前置拦截机制（默认关闭）。
 *
 * 独立于 DashRootApp 状态之外管理（不占用 DashRootApp 字节码寄存器），
 * 开启后用于开发与回归验收（如强制使用旧版 KernelSU 跑完创生构建，再测试续态构建原地升级）：
 * 1. 跳过创生构建选择管理器后的旧版/签名不匹配/PR 版拦截弹窗；
 * 2. 跳过临时 Root 步骤检测到已有活跃 Root 时的强制暂停，以及同开机重启门禁与 ksud 阻断；
 * 3. 跳过设备兼容性/任务版本一致性拦截、Re98260 非 KernelSU 门禁及续态构建签名/BL 阻断。
 */
internal object DebugBypassPrefs {
    private const val PREFS = "dashroot_debug_bypass"
    private const val KEY_BYPASS_ALL = "bypass_all_gates"

    /** 解锁设置页「调试模式 · 跳过前置拦截」的静态口令，防止普通用户误触。 */
    internal const val UNLOCK_PASSCODE = "114514"

    @Volatile
    private var loadedFromDisk = false

    private val mutable = MutableStateFlow(false)
    val state = mutable.asStateFlow()

    /** 校验调试模式解锁口令（忽略首尾空白）。 */
    fun verifyUnlockPasscode(input: String): Boolean = input.trim() == UNLOCK_PASSCODE

    fun load(context: Context): Boolean {
        val enabled = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_BYPASS_ALL, false)
        }.getOrDefault(false)
        loadedFromDisk = true
        mutable.value = enabled
        return enabled
    }

    fun isEnabled(context: Context? = null): Boolean {
        if (!loadedFromDisk && context != null) {
            return load(context)
        }
        return mutable.value
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        loadedFromDisk = true
        mutable.value = enabled
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BYPASS_ALL, enabled)
                .commit()
        }
    }

    /** 仅供纯 JVM 单元测试切换调试开关状态。 */
    internal fun setForTest(enabled: Boolean) {
        loadedFromDisk = true
        mutable.value = enabled
    }
}
