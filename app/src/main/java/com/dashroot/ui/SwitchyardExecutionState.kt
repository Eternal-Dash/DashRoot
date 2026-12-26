package com.dashroot.ui

/**
 * 置换构建 6 步真实执行状态机（纯逻辑，无 Compose 依赖，便于单元测试验证）：
 * - 步骤 01 进入后自动核验当前环境、核实 Root 并初始化 TempFiles/SwapFile/{Outdated,Overwrite,Product}；
 * - 步骤 02 ~ 06 均需用户主动触发执行（每步经 READY → RUNNING → PASSED / FAILED / WAITING_INSTALL），
 *   单步通过后再由用户手动点击推进至下一站台，防连点跳步与误刷；
 * - 步骤 06 刷入并回读校验通过后，进入重启引导收尾态。
 */
internal enum class SwapStepRunStatus {
    READY,
    RUNNING,
    WAITING_INSTALL,
    PASSED,
    FAILED,
}

internal data class SwitchyardStepOverride(
    val description: String? = null,
    val metric1Value: String? = null,
    val metric2Value: String? = null,
    val metric3Value: String? = null,
)

internal data class SwitchyardExecutionSnapshot(
    val stepIndex: Int = 0,
    val maxReachedIndex: Int = 0,
    val stepStatus: SwapStepRunStatus = SwapStepRunStatus.READY,
    val stepError: String? = null,
    val progressMessage: String? = null,
    val transitioning: Boolean = false,
    val completed: Boolean = false,
) {
    val isBusy: Boolean
        get() = transitioning || stepStatus == SwapStepRunStatus.RUNNING

    val canRunCurrentStep: Boolean
        get() = !transitioning && !completed && (
            stepStatus == SwapStepRunStatus.READY ||
                stepStatus == SwapStepRunStatus.FAILED
            )

    val canOpenInstallDialog: Boolean
        get() = !transitioning && !completed && stepIndex == 1 && stepStatus == SwapStepRunStatus.WAITING_INSTALL

    val canAdvance: Boolean
        get() = !transitioning && !completed && stepStatus == SwapStepRunStatus.PASSED

    val isLastStep: Boolean
        get() = stepIndex >= SwitchyardExecutionReducer.TOTAL_STEPS - 1

    val primaryButtonLabel: String
        get() = when {
            completed -> "重启设备"
            transitioning -> "切换中…"
            stepStatus == SwapStepRunStatus.RUNNING -> when (stepIndex) {
                0 -> "核验环境中…"
                1 -> "拉取分析中…"
                2 -> "提取分析中…"
                3 -> "覆写修补中…"
                4 -> "非链式重签中…"
                else -> "刷入校验中…"
            }
            stepStatus == SwapStepRunStatus.WAITING_INSTALL -> "安装目标管理器"
            stepStatus == SwapStepRunStatus.FAILED -> "重新执行"
            stepStatus == SwapStepRunStatus.PASSED -> when (stepIndex) {
                0 -> "进入步骤 02"
                1 -> "进入步骤 03"
                2 -> "进入步骤 04"
                3 -> "进入步骤 05"
                4 -> "进入步骤 06"
                else -> "前往重启"
            }
            else -> when (stepIndex) {
                0 -> "开始检查"
                1 -> "拉取并分析"
                2 -> "提取并分析"
                3 -> "覆写修补"
                4 -> "非链式重签"
                else -> "确认并刷入"
            }
        }
}

internal object SwitchyardExecutionReducer {
    const val TOTAL_STEPS = 6

    fun reset(): SwitchyardExecutionSnapshot = SwitchyardExecutionSnapshot()

    fun beginStepRun(
        state: SwitchyardExecutionSnapshot,
        progressMessage: String? = null,
    ): SwitchyardExecutionSnapshot {
        if (state.transitioning || state.completed || state.stepStatus == SwapStepRunStatus.RUNNING) return state
        return state.copy(
            stepStatus = SwapStepRunStatus.RUNNING,
            stepError = null,
            progressMessage = progressMessage,
        )
    }

    fun onProgress(
        state: SwitchyardExecutionSnapshot,
        message: String,
    ): SwitchyardExecutionSnapshot {
        if (state.stepStatus != SwapStepRunStatus.RUNNING) return state
        return state.copy(progressMessage = message)
    }

    fun onStepPassed(
        state: SwitchyardExecutionSnapshot,
    ): SwitchyardExecutionSnapshot {
        if (state.completed) return state
        return state.copy(
            stepStatus = SwapStepRunStatus.PASSED,
            stepError = null,
            progressMessage = null,
        )
    }

    fun onStepWaitingInstall(
        state: SwitchyardExecutionSnapshot,
    ): SwitchyardExecutionSnapshot {
        if (state.completed || state.stepIndex != 1) return state
        return state.copy(
            stepStatus = SwapStepRunStatus.WAITING_INSTALL,
            stepError = null,
            progressMessage = null,
        )
    }

    fun onStepFailed(
        state: SwitchyardExecutionSnapshot,
        errorMessage: String,
    ): SwitchyardExecutionSnapshot {
        if (state.completed) return state
        return state.copy(
            stepStatus = SwapStepRunStatus.FAILED,
            stepError = errorMessage.ifBlank { "当前步骤执行失败，请排查后重试。" },
            progressMessage = null,
        )
    }

    /** 单步通过后推进至下一站台；若已在步骤 06 通过则进入重启收尾态。 */
    fun beginAdvance(state: SwitchyardExecutionSnapshot): Pair<SwitchyardExecutionSnapshot, Int?> {
        if (!state.canAdvance) return state to null
        if (state.stepIndex >= TOTAL_STEPS - 1) {
            return state.copy(
                completed = true,
                transitioning = false,
                maxReachedIndex = TOTAL_STEPS - 1,
            ) to null
        }
        val next = state.stepIndex + 1
        return state.copy(
            stepIndex = next,
            maxReachedIndex = maxOf(state.maxReachedIndex, next),
            stepStatus = SwapStepRunStatus.READY,
            stepError = null,
            progressMessage = null,
            transitioning = true,
        ) to next
    }

    fun finishTransition(state: SwitchyardExecutionSnapshot): SwitchyardExecutionSnapshot =
        if (!state.transitioning) state else state.copy(transitioning = false)

    /** 评估步骤 01 真实环境快照是否允许继续置换流程。 */
    fun evaluateStep1Env(env: SchemeSwitchEnvSnapshot): Pair<Boolean, String?> = when {
        env.bootloader.state == BootloaderLockState.UNLOCKED_CONFIRMED ->
            false to "检测到 Bootloader 已解锁，当前置换构建流程仅面向未解锁 BL 环境。"
        env.rootState != ContinuityRootState.GRANTED ->
            false to "尚未获得 DashRoot Root 授权（当前状态：${env.heroCalloutText}），请先在管理器中授权后重试。"
        env.slot == null ->
            false to "未能确认当前活动运行槽，无法安全规划置换路径。"
        else -> true to null
    }
}
