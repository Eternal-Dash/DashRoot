package com.dashroot.ui

/** Stable IDs belong to the journal. Only the order within each displayed stage may change. */
internal enum class JourneyStep(val title: String) {
    DEVICE("检查设备环境"), PREPARATION("获取临时 Root"), APP_GRANT("授权给 DashRoot"),
    EXPORT("提取当前槽分区镜像"), RESIGN_IMAGE("重签镜像"),
    PREPARE_IMAGE("准备管理器镜像"), PROCESS_IMAGE("处理管理器镜像"),
    WRITE_FIRST("写入第一阶段镜像"), WRITE_FINAL("写入管理器镜像");

    val needsStorage get() = this in setOf(DEVICE, EXPORT, RESIGN_IMAGE, PREPARE_IMAGE, PROCESS_IMAGE, WRITE_FIRST, WRITE_FINAL)

    /** 只有第一阶段还要向用户要授权；第二阶段沿用第一次的授权，不再打断用户。 */
    val needsAppGrant get() = this in setOf(EXPORT, WRITE_FIRST)

    /** 这些步骤要 su 才能跑：两个阶段都要求先取到临时 Root。 */
    val needsRoot get() = this in setOf(EXPORT, PREPARE_IMAGE, PROCESS_IMAGE, WRITE_FIRST, WRITE_FINAL)
}

// 第一阶段同样先取临时 Root：后续的授权与分区提取都要用 su，没有 root 时这两步都跑不动。
private val firstStage = listOf(
    JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
    JourneyStep.EXPORT, JourneyStep.RESIGN_IMAGE, JourneyStep.WRITE_FIRST
)
// 单阶段直通：提取出原厂 vbmeta 确认已由 AOSP testkey 签名后，跳过换 ABL、第一阶段重签与中间重启，
// 直接承接修补 init_boot、非链式重签与写入固化。前四步（索引 0..3）与 firstStage 完全一致。
private val singleStageFirst = listOf(
    JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
    JourneyStep.EXPORT, JourneyStep.PREPARE_IMAGE, JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL
)
// 第二阶段不再要授权：DashRoot 在第一阶段就拿过 Root 权限，临时 Root 一到位就直接往下走。
private val secondStage = listOf(JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE, JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL)

/** 曾经短暂存在过的第一阶段顺序（缺 PREPARATION），仅用于把老检查点的序号映射回来。 */
private val legacyFirstStage = listOf(
    JourneyStep.DEVICE, JourneyStep.APP_GRANT, JourneyStep.EXPORT, JourneyStep.WRITE_FIRST
)

internal fun journeySteps(flow: Flow, singleStage: Boolean = false) = when (flow) {
    Flow.PREPARE2, Flow.RUN2, Flow.DONE2, Flow.RESTART2 -> secondStage
    Flow.RUN1 -> if (singleStage) singleStageFirst else firstStage
    else -> firstStage
}

internal fun restoreStepIndex(flow: Flow, key: String?, oldIndex: Int, singleStage: Boolean = false): Int {
    if (flow != Flow.RUN1 && flow != Flow.RUN2) return 0
    val steps = journeySteps(flow, singleStage)
    if (key != null) return steps.indexOfFirst { it.name == key }.coerceAtLeast(0)
    if (flow == Flow.RUN1) {
        // 旧检查点只有序号、且那一版第一阶段没有 PREPARATION：按"逻辑页"映射，避免整体错位。
        val step = legacyFirstStage.getOrNull(oldIndex) ?: return 0
        return steps.indexOf(step).coerceAtLeast(0)
    }
    // In the old four-step layout preparation and app authorization shared a page.
    val oldSteps = steps.filter { it != JourneyStep.APP_GRANT }
    return oldSteps.getOrNull(oldIndex)?.let(steps::indexOf) ?: 0
}

internal fun preparationSatisfied(flow: Flow, prepared: Boolean, singleStage: Boolean = false) =
    JourneyStep.PREPARATION !in journeySteps(flow, singleStage) || prepared

internal fun requiredEarlierStep(
    flow: Flow,
    step: JourneyStep,
    prepared: Boolean,
    authorized: Boolean,
    singleStage: Boolean = false,
): JourneyStep? = when {
    (step == JourneyStep.APP_GRANT || step.needsRoot) && !preparationSatisfied(flow, prepared, singleStage) -> JourneyStep.PREPARATION
    (step.needsAppGrant || (flow == Flow.RUN1 && singleStage && step.needsRoot)) && !authorized -> JourneyStep.APP_GRANT
    else -> null
}
