package com.dashroot.ui

/** Read-only inputs: public Android build fields are identifiers, not proof of compatibility. */
internal data class DeviceBuildFields(
    val manufacturer: String?,
    val model: String?,
    val display: String?,
    val incremental: String?,
    val fingerprint: String?,
    val androidRelease: String?,
    val kernelRelease: String? = null,
)

internal enum class DeviceSupport { IN_PLANNED_RANGE, OUTSIDE_PLANNED_RANGE, UNDETERMINED }

internal data class DetectedDevice(
    val name: String,
    val model: String,
    val system: String,
    val zuxosVersion: String?,
    val support: DeviceSupport,
    val runningSlot: BootSlot? = null,
    val slotDescription: String = "正在读取运行槽",
    val kernelRelease: String? = null,
) {
    /** This is a build-identifier match, not a claim that Root has been validated. */
    val matchesPlannedRange: Boolean get() = support == DeviceSupport.IN_PLANNED_RANGE
}

/** 首页卡片展示用的精简内核版本：截取主版本与 GKI KMI 前半段（如 6.6.118-android15-8），避免撑破单行。 */
internal fun shortKernelRelease(raw: String?): String {
    val clean = raw?.trim().orEmpty()
    if (clean.isEmpty()) return "未检测到"
    val parts = clean.split('-')
    return if (parts.size >= 3) {
        parts.take(3).joinToString("-")
    } else {
        clean.substringBefore(' ').take(24)
    }
}

private fun usable(value: String?): String? = value?.trim()?.takeIf {
    it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) && !it.equals("null", ignoreCase = true)
}

private val targetModel = Regex("^(?:lenovo[\\s-]+)?tb322fc$", RegexOption.IGNORE_CASE)
private val zuxosVersionPattern = Regex("(?<![0-9.])[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,4}\\.[0-9]{1,6}(?![0-9.])")
/** 当前开放 Android 16 的 ZUXOS 1.5.10.004 ~ ZUXOS 1.5.10.358（Android 15 暂不放行）。 */
private val supportedZuxosVersionPattern = Regex("^1\\.5\\.10\\.([0-9]{3})$")
internal const val MIN_SUPPORTED_ZUXOS_PATCH = 4
internal const val TWO_STAGE_MIN_ZUXOS_PATCH = 183
internal const val MAX_SUPPORTED_ZUXOS_PATCH = 358
/** 与内置三份 profile 精确对应的内核构建串（覆盖 6.6.89 / 6.6.102 / 6.6.118 三条已验证内核）。 */
internal val SUPPORTED_KERNEL_RELEASES = setOf(
    "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
    "6.6.102-android15-8-g06bc416365ef-ab14559830-4k",
    "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
)

/** 保留原 A16 全系判定辅助函数供后续扩展复用；当前启用范围由 [isSupportedZuxosVersion] 控制。 */
@Suppress("unused")
private fun isAndroid16Zuxos(version: String, android: String?): Boolean =
    version.trim().startsWith("1.5.10.") && android?.trim() == "16"

/** 当前开放 Android 16 的 ZUXOS 1.5.10.004 ~ ZUXOS 1.5.10.358；Android 15、缺失系统版本与超出上限版本均不放行。 */
internal fun isSupportedZuxosVersion(version: String, android: String?): Boolean {
    if (android?.trim() != "16") return false
    val patch = supportedZuxosVersionPattern.matchEntire(version.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return false
    return patch in MIN_SUPPORTED_ZUXOS_PATCH..MAX_SUPPORTED_ZUXOS_PATCH
}

/**
 * 仅对 1.5.10.183 以下（004 ~ 182）的早期 Android 16 系统开放单阶段直通资格。
 * 183 及以上系统、缺失 Android 16 标识或异常版本无论 vbmeta 形态如何，一律强制走标准两阶段。
 */
internal fun isSingleStageEligibleZuxosVersion(version: String?, android: String? = "16"): Boolean {
    if (version.isNullOrBlank()) return false
    if (android?.trim() != "16") return false
    val patch = supportedZuxosVersionPattern.matchEntire(version.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return false
    return patch in MIN_SUPPORTED_ZUXOS_PATCH until TWO_STAGE_MIN_ZUXOS_PATCH
}

/**
 * Builds from a different product, missing identifiers, and conflicting version
 * markers never silently pass the gate. Unknown identifiers stay unknown in UI.
 */
internal fun detectDevice(fields: DeviceBuildFields): DetectedDevice {
    val manufacturer = usable(fields.manufacturer)
    val model = usable(fields.model)
    val buildFields = listOfNotNull(usable(fields.display), usable(fields.incremental), usable(fields.fingerprint))
    val android = usable(fields.androidRelease)
    val target = model?.let(targetModel::matches) == true
    val zuxos = buildFields.any { it.contains("zuxos", ignoreCase = true) }
    val versions = buildFields.filter { it.contains("zuxos", ignoreCase = true) }
        .flatMap { zuxosVersionPattern.findAll(it).map(MatchResult::value).toList() }.distinct()
    val version = versions.singleOrNull()

    val name = when {
        target -> "拯救者 Y700 四代"
        model == null -> "未检测到"
        manufacturer == null || model.startsWith(manufacturer, ignoreCase = true) -> model
        else -> "$manufacturer $model"
    }
    val system = when {
        zuxos && version != null -> "ZUXOS $version"
        zuxos -> "ZUXOS(版本未检测到)"
        android != null -> "Android $android"
        else -> "未检测到"
    }
    val kernel = usable(fields.kernelRelease)
    val support = when {
        model == null -> DeviceSupport.UNDETERMINED
        !target -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        buildFields.isEmpty() || versions.size > 1 -> DeviceSupport.UNDETERMINED
        !zuxos -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        version == null -> DeviceSupport.UNDETERMINED
        !isSupportedZuxosVersion(version, android) -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        kernel != null && kernel !in SUPPORTED_KERNEL_RELEASES -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        else -> DeviceSupport.IN_PLANNED_RANGE
    }
    return DetectedDevice(name, model ?: "未检测到", system, version, support, kernelRelease = kernel)
}
