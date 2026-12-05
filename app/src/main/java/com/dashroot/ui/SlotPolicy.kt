package com.dashroot.ui

internal enum class BootSlot(val suffix: String, val label: String) {
    A("_a", "A"), B("_b", "B");
    companion object {
        fun parse(value: String?): BootSlot? = when (value?.trim()?.lowercase()) {
            "a", "_a" -> A
            "b", "_b" -> B
            else -> null
        }
    }
}

internal data class RunningSlot(val slot: BootSlot?, val description: String)

/** These are the slot of this boot, never bootctl's next preferred slot. */
internal fun detectRunningSlot(suffix: String?, slot: String?): RunningSlot {
    val raw = listOf(suffix, slot).map { it.orEmpty().trim() }.filter { it.isNotEmpty() }
    val parsed = raw.map(BootSlot::parse)
    return when {
        raw.isEmpty() -> RunningSlot(null, "未能读取运行槽，任务已暂停")
        parsed.any { it == null } -> RunningSlot(null, "运行槽字段无法识别，任务已暂停")
        parsed.distinct().size != 1 -> RunningSlot(null, "运行槽字段相互冲突，任务已暂停")
        else -> RunningSlot(parsed.first(), "当前运行槽 ${parsed.first()!!.label}")
    }
}

internal fun slotPauseReason(start: BootSlot?, current: BootSlot?): String? = when {
    start == null -> "任务没有有效的起始槽标签，请返回主页重新开始。"
    current == null -> "当前运行槽无法确认，任务已暂停。请检查设备后重试。"
    start != current -> "开始时为 ${start.label} 槽，现在为 ${current.label} 槽，任务已暂停。请返回主页重新检查设备。"
    else -> null
}

internal val factoryPartitionBases = listOf("abl", "boot", "init_boot", "recovery", "vbmeta", "vbmeta_system")
internal fun selectedPartitionNames(slot: BootSlot): List<String> = factoryPartitionBases.map { it + slot.suffix }
internal fun supportedManager(value: String): String =
    ManagerCatalog.findById(value)?.takeIf { it.enabled }?.legacyKey ?: ManagerCatalog.default.legacyKey
