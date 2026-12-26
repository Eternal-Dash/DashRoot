package com.dashroot.ui

/** Stable IDs belong to the journal. Only the order within each displayed stage may change. */
internal enum class JourneyStep(val title: String) {
    DEVICE("检查设备环境"),
    SHIZUKU_ACTIVATE("激活 Shizuku"),
    PREPARATION("获取临时 Root"),
    APP_GRANT("授权给 DashRoot"),
    EXPORT("提取当前槽分区镜像"),
    RESIGN_IMAGE("重签镜像"),
    PREPARE_IMAGE("准备管理器镜像"),
    KPM_PREPARE("配置 KPM 支持"),
    KPM_RESIGN("链式重签启动镜像"),
    KPM_MODULE("安装 KPatch-Next 模块"),
    PROCESS_IMAGE("处理管理器镜像"),
    WRITE_FIRST("写入第一阶段镜像"),
    WRITE_FINAL("写入最终镜像");

    val needsStorage get() = this in setOf(
        DEVICE, EXPORT, RESIGN_IMAGE, PREPARE_IMAGE,
        KPM_PREPARE, KPM_RESIGN, PROCESS_IMAGE, WRITE_FIRST, WRITE_FINAL,
    )

    /** 只有第一阶段还要向用户要授权；第二阶段沿用第一次的授权，不再打断用户。 */
    val needsAppGrant get() = this in setOf(EXPORT, WRITE_FIRST)

    /** 这些步骤需要 Root 环境就绪（模块安装、分区读写及后续镜像处理）。 */
    val needsRoot get() = this in setOf(
        EXPORT, PREPARE_IMAGE, KPM_PREPARE, KPM_RESIGN, KPM_MODULE,
        PROCESS_IMAGE, WRITE_FIRST, WRITE_FINAL,
    )

    /** 条件插入的 KPM 扩展步骤（后续 SuSFS 等可选扩展沿用同一约定）。 */
    val isConditionalKpmStep get() = this == KPM_RESIGN || this == KPM_MODULE

    /** 条件插入的内置无线调试（Shizuku）步骤：当安全补丁判定或手动选用 `98260` 时插入。 */
    val isConditionalShizukuStep get() = this == SHIZUKU_ACTIVATE
}

// 第一阶段同样先取临时 Root：后续的授权与分区提取都要用 su，没有 root 时这两步都跑不动。
private val firstStage = listOf(
    JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
    JourneyStep.EXPORT, JourneyStep.RESIGN_IMAGE, JourneyStep.WRITE_FIRST,
)

// 单阶段直通：提取出原厂 vbmeta 确认已由 AOSP testkey 签名后，跳过换 ABL、第一阶段重签与中间重启，
// 直接承接修补 init_boot、可选 KPM 支持、非链式重签与写入固化。前四步（索引 0..3）与 firstStage 完全一致。
private val singleStageFirst = listOf(
    JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
    JourneyStep.EXPORT, JourneyStep.PREPARE_IMAGE, JourneyStep.KPM_PREPARE,
    JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL,
)

private val singleStageFirstWithKpm = listOf(
    JourneyStep.DEVICE, JourneyStep.PREPARATION, JourneyStep.APP_GRANT,
    JourneyStep.EXPORT, JourneyStep.PREPARE_IMAGE, JourneyStep.KPM_PREPARE,
    JourneyStep.KPM_RESIGN, JourneyStep.KPM_MODULE,
    JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL,
)

// 第二阶段不再要授权：DashRoot 在第一阶段就拿过 Root 权限，临时 Root 一到位就直接往下走。
private val secondStage = listOf(
    JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE, JourneyStep.KPM_PREPARE,
    JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL,
)

private val secondStageWithKpm = listOf(
    JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE, JourneyStep.KPM_PREPARE,
    JourneyStep.KPM_RESIGN, JourneyStep.KPM_MODULE,
    JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL,
)

/** 曾经短暂存在过的第一阶段顺序（缺 PREPARATION），仅用于把老检查点的序号映射回来。 */
private val legacyFirstStage = listOf(
    JourneyStep.DEVICE, JourneyStep.APP_GRANT, JourneyStep.EXPORT, JourneyStep.WRITE_FIRST,
)

/** 历史无 stepKey 的第二阶段顺序（无 KPM_PREPARE），避免旧序号错位。 */
private val legacySecondStage = listOf(
    JourneyStep.PREPARATION, JourneyStep.PREPARE_IMAGE, JourneyStep.PROCESS_IMAGE, JourneyStep.WRITE_FINAL,
)

internal fun journeySteps(
    flow: Flow,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
    needsShizuku: Boolean = false,
): List<JourneyStep> {
    val base = when (flow) {
        Flow.PREPARE2, Flow.RUN2, Flow.DONE2, Flow.RESTART2 ->
            if (kpmEnabled) secondStageWithKpm else secondStage
        Flow.PREPARE1, Flow.RUN1 -> when {
            singleStage && kpmEnabled -> singleStageFirstWithKpm
            singleStage -> singleStageFirst
            else -> firstStage
        }
        else -> firstStage
    }
    if (!needsShizuku) return base
    val prepIdx = base.indexOf(JourneyStep.PREPARATION)
    if (prepIdx < 0) return base
    return buildList(base.size + 1) {
        addAll(base.subList(0, prepIdx))
        add(JourneyStep.SHIZUKU_ACTIVATE)
        addAll(base.subList(prepIdx, base.size))
    }
}

internal fun restoreStepIndex(
    flow: Flow,
    key: String?,
    oldIndex: Int,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
    needsShizuku: Boolean = false,
): Int {
    if (flow != Flow.RUN1 && flow != Flow.RUN2) return 0
    val steps = journeySteps(flow, singleStage, kpmEnabled, needsShizuku)
    if (key != null) {
        val exact = steps.indexOfFirst { it.name == key }
        if (exact >= 0) return exact
        // 若检查点存了条件 KPM 步骤键但当前未启用 KPM，安全回退到 KPM_PREPARE 决策页；
        // 其它无法识别的废旧键一律重置回 0。
        if (key == JourneyStep.KPM_RESIGN.name || key == JourneyStep.KPM_MODULE.name) {
            val fallback = steps.indexOf(JourneyStep.KPM_PREPARE)
            if (fallback >= 0) return fallback
        }
        return 0
    }
    if (flow == Flow.RUN1) {
        val step = legacyFirstStage.getOrNull(oldIndex) ?: return 0
        return steps.indexOf(step).coerceAtLeast(0)
    }
    val step = legacySecondStage.getOrNull(oldIndex) ?: return 0
    return steps.indexOf(step).coerceAtLeast(0)
}

internal fun preparationSatisfied(
    flow: Flow,
    prepared: Boolean,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
    needsShizuku: Boolean = false,
) = JourneyStep.PREPARATION !in journeySteps(flow, singleStage, kpmEnabled, needsShizuku) || prepared

internal fun requiredEarlierStep(
    flow: Flow,
    step: JourneyStep,
    prepared: Boolean,
    authorized: Boolean,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
    needsShizuku: Boolean = false,
): JourneyStep? = when {
    (step == JourneyStep.APP_GRANT || step.needsRoot) && !preparationSatisfied(flow, prepared, singleStage, kpmEnabled, needsShizuku) ->
        JourneyStep.PREPARATION
    (step.needsAppGrant || (flow == Flow.RUN1 && singleStage && step.needsRoot)) && !authorized ->
        JourneyStep.APP_GRANT
    else -> null
}
