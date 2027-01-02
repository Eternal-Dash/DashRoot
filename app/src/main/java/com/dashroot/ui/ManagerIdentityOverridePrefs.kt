package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ManagerIdentityOverride(
    val kind: ManagerKind,
    val suVersionCode: Long?,
    val bootCount: Int,
) {
    // 同一次启动中 APK 升降级不会改变用户确认的内核身份。
    fun isStale(currentCode: Long?, currentBoot: Int): Boolean {
        if (bootCount >= 0 && currentBoot == bootCount) return false
        if (bootCount >= 0 && currentBoot >= 0 && currentBoot < bootCount) return true
        if (suVersionCode == null) return bootCount >= 0 && currentBoot > bootCount && currentCode != null
        return currentCode != null && currentCode != suVersionCode
    }
}

internal object ManagerIdentityOverridePrefs {
    private val mutable = MutableStateFlow<ManagerIdentityOverride?>(null)
    val state = mutable.asStateFlow()

    private fun prefs(context: Context) =
        context.getSharedPreferences("manager_identity_override", Context.MODE_PRIVATE)

    @Synchronized
    fun setManualOverride(context: Context, kind: ManagerKind, currentSuVersionCode: Long?) {
        save(context, ManagerIdentityOverride(
            kind, currentSuVersionCode?.takeIf { it > 0 }, RootAttemptEpoch.bootCount(context),
        ))
    }

    @Synchronized
    fun clearManualOverride(context: Context) = save(context, null)

    @Synchronized
    fun resolve(context: Context, currentCode: Long?): ManagerIdentityOverride? {
        val values = prefs(context).all
        val kind = ManagerCatalog.enabledSpecs.singleOrNull { it.id == values["kind"] }?.kind
        val saved = kind?.let {
            ManagerIdentityOverride(
                kind = it,
                suVersionCode = (values["code"] as? Long)?.takeIf { code -> code > 0 },
                bootCount = values["boot"] as? Int ?: -1,
            )
        }
        val currentBoot = RootAttemptEpoch.bootCount(context)
        val valid = when {
            saved == null || saved.isStale(currentCode, currentBoot) -> null
            saved.suVersionCode == null && currentCode != null && saved.bootCount == currentBoot && currentBoot >= 0 ->
                saved.copy(suVersionCode = currentCode)
            else -> saved
        }
        if (saved != valid || (valid == null && values.isNotEmpty())) save(context, valid)
        else mutable.value = valid
        return valid
    }

    private fun save(context: Context, value: ManagerIdentityOverride?) {
        val editor = prefs(context).edit().clear()
        if (value != null) {
            editor.putString("kind", ManagerCatalog.spec(value.kind).id)
                .putInt("boot", value.bootCount)
            value.suVersionCode?.let { editor.putLong("code", it) }
        }
        editor.apply()
        mutable.value = value
    }
}
