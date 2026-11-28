package com.dashroot.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue

/**
 * 流程里的对话框状态、构建路径标记与各步骤任务标识。
 *
 * 集中放进一个持有者而不是各占一个局部变量：DashRootApp 的字节码寄存器不能超过 255（否则触发 ART VerifyError）。
 */
internal class FlowGates {
    var rebootConfirm by mutableStateOf(false)
    var managerGate by mutableStateOf(false)
    var checking by mutableStateOf(false)
    /** 原厂 vbmeta 已是 AOSP testkey 时置为 true，自动切换单阶段直通。 */
    var singleStage by mutableStateOf(false)
    var fastTrackNote by mutableStateOf("")

    // 各步骤 attempt IDs 统一托管在此，既省掉 DashRootApp 的 7 个 rememberSaveable 槽位，又自动随旋转保存。
    var backupAttempt by mutableStateOf("")
    var rootAttempt by mutableStateOf("")
    var resignAttempt by mutableStateOf("")
    var writeAttempt by mutableStateOf("")
    var patchAttempt by mutableStateOf("")
    var finalAttempt by mutableStateOf("")
    var writeFinalAttempt by mutableStateOf("")

    fun clearAttempts() {
        backupAttempt = ""
        rootAttempt = ""
        resignAttempt = ""
        writeAttempt = ""
        patchAttempt = ""
        finalAttempt = ""
        writeFinalAttempt = ""
    }

    fun clearAll() {
        rebootConfirm = false
        managerGate = false
        checking = false
        singleStage = false
        fastTrackNote = ""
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
                }
            },
        )
    }
}
