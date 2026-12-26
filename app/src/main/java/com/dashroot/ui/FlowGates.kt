package com.dashroot.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/**
 * 流程里的对话框状态、构建路径标记、可选 KPM 决策与各步骤任务标识。
 *
 * 集中放进一个持有者而不是各占一个局部变量：DashRootApp 的字节码寄存器不能超过 255（否则触发 ART VerifyError）。
 */
internal class FlowGates {
    var rebootConfirm by mutableStateOf(false)
    var managerGate by mutableStateOf(false)
    var alreadyRootDialog by mutableStateOf(false)
    var checking by mutableStateOf(false)
    /** 原厂 vbmeta 已是 AOSP testkey 时置为 true，自动切换单阶段直通。 */
    var singleStage by mutableStateOf(false)
    var fastTrackNote by mutableStateOf("")
    var fastTrackPendingAttempt by mutableStateOf("")
    var fastTrackAcknowledgedAttempt by mutableStateOf("")

    /** 可选 KPM (KPatch-Next) 决策状态，统一由 FlowGates 托管不占 DashRootApp 寄存器。 */
    var kpmDecision by mutableStateOf(KpmDecision.UNDECIDED)
    val kpmEnabled: Boolean get() = kpmDecision == KpmDecision.ENABLED
    /** KPM 三个后台步骤的统一实时进度（0..1），由 KpmStepObserver 驱动。 */
    var kpmProgress by mutableFloatStateOf(0f)
    var kpmRunning by mutableStateOf(false)

    /** 「检查设备环境」判定的计划选用方案编号（`43499` / `98260`），以及是否需要动态插入「激活 Shizuku」步骤。 */
    var plannedBackendCode by mutableStateOf("")
    var needsShizuku by mutableStateOf(false)
    var shizukuReady by mutableStateOf(false)

    // 各步骤 attempt IDs 统一托管在此，既省掉 DashRootApp 的 rememberSaveable 槽位，又自动随旋转保存。
    var backupAttempt by mutableStateOf("")
    var rootAttempt by mutableStateOf("")
    var resignAttempt by mutableStateOf("")
    var writeAttempt by mutableStateOf("")
    var patchAttempt by mutableStateOf("")
    var kpmPatchAttempt by mutableStateOf("")
    var kpmResignAttempt by mutableStateOf("")
    var kpmModuleAttempt by mutableStateOf("")
    var finalAttempt by mutableStateOf("")
    var writeFinalAttempt by mutableStateOf("")

    fun clearKpmAttempts() {
        kpmPatchAttempt = ""
        kpmResignAttempt = ""
        kpmModuleAttempt = ""
        kpmProgress = 0f
        kpmRunning = false
    }

    fun clearAttempts() {
        backupAttempt = ""
        rootAttempt = ""
        resignAttempt = ""
        writeAttempt = ""
        patchAttempt = ""
        clearKpmAttempts()
        finalAttempt = ""
        writeFinalAttempt = ""
    }

    fun clearAll() {
        rebootConfirm = false
        managerGate = false
        alreadyRootDialog = false
        checking = false
        singleStage = false
        fastTrackNote = ""
        fastTrackPendingAttempt = ""
        fastTrackAcknowledgedAttempt = ""
        kpmDecision = KpmDecision.UNDECIDED
        plannedBackendCode = ""
        needsShizuku = false
        shizukuReady = false
        clearAttempts()
    }

    companion object {
        val Saver = listSaver<FlowGates, Any>(
            save = {
                listOf(
                    it.singleStage,
                    it.fastTrackNote,
                    it.backupAttempt,
                    it.rootAttempt,
                    it.resignAttempt,
                    it.writeAttempt,
                    it.patchAttempt,
                    it.finalAttempt,
                    it.writeFinalAttempt,
                    it.rebootConfirm,
                    it.managerGate,
                    it.kpmDecision.name,
                    it.kpmPatchAttempt,
                    it.kpmResignAttempt,
                    it.kpmModuleAttempt,
                    it.plannedBackendCode,
                    it.needsShizuku,
                    it.shizukuReady,
                    it.fastTrackPendingAttempt,
                    it.fastTrackAcknowledgedAttempt,
                )
            },
            restore = { saved ->
                FlowGates().apply {
                    singleStage = (saved.getOrNull(0) as? Boolean) ?: false
                    fastTrackNote = (saved.getOrNull(1) as? String).orEmpty()
                    backupAttempt = (saved.getOrNull(2) as? String).orEmpty()
                    rootAttempt = (saved.getOrNull(3) as? String).orEmpty()
                    resignAttempt = (saved.getOrNull(4) as? String).orEmpty()
                    writeAttempt = (saved.getOrNull(5) as? String).orEmpty()
                    patchAttempt = (saved.getOrNull(6) as? String).orEmpty()
                    finalAttempt = (saved.getOrNull(7) as? String).orEmpty()
                    writeFinalAttempt = (saved.getOrNull(8) as? String).orEmpty()
                    rebootConfirm = (saved.getOrNull(9) as? Boolean) ?: false
                    managerGate = (saved.getOrNull(10) as? Boolean) ?: false
                    kpmDecision = KpmDecision.parse(saved.getOrNull(11) as? String)
                    kpmPatchAttempt = (saved.getOrNull(12) as? String).orEmpty()
                    kpmResignAttempt = (saved.getOrNull(13) as? String).orEmpty()
                    kpmModuleAttempt = (saved.getOrNull(14) as? String).orEmpty()
                    plannedBackendCode = (saved.getOrNull(15) as? String).orEmpty()
                    needsShizuku = (saved.getOrNull(16) as? Boolean) ?: false
                    shizukuReady = (saved.getOrNull(17) as? Boolean) ?: false
                    fastTrackPendingAttempt = (saved.getOrNull(18) as? String).orEmpty()
                    fastTrackAcknowledgedAttempt = (saved.getOrNull(19) as? String).orEmpty()
                }
            },
        )
    }
}
