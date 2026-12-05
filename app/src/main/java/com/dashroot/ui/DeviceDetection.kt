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
/** 当前开放 Android 15 的 ZUXOS 1.1.10.043 ~ 1.1.11.263 与 Android 16 的 ZUXOS 1.5.10.004 ~ 1.5.10.358。 */
private val supportedA15ZuxosVersionPattern = Regex("^1\\.1\\.(10|11)\\.([0-9]{3})$")
private val supportedZuxosVersionPattern = Regex("^1\\.5\\.10\\.([0-9]{3})$")
internal const val MIN_SUPPORTED_A15_ZUXOS_PATCH = 43
internal const val MAX_SUPPORTED_A15_ZUXOS_PATCH = 263
internal const val MIN_SUPPORTED_ZUXOS_PATCH = 4
internal const val TWO_STAGE_MIN_ZUXOS_PATCH = 183
internal const val MAX_SUPPORTED_ZUXOS_PATCH = 358
/** 与已核验 Android 15 / 16 固件对应的四条内核构建串（覆盖 6.6.56 / 6.6.89 / 6.6.102 / 6.6.118）。 */
internal val SUPPORTED_KERNEL_RELEASES = setOf(
    "6.6.56-android15-8-g38447e018c92-ab12829524-4k",
    "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
    "6.6.102-android15-8-g06bc416365ef-ab14559830-4k",
    "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
)

/** 保留原 A16 全系判定辅助函数供后续扩展复用；当前启用范围由 [isSupportedZuxosVersion] 控制。 */
@Suppress("unused")
private fun isAndroid16Zuxos(version: String, android: String?): Boolean =
    version.trim().startsWith("1.5.10.") && android?.trim() == "16"

/**
 * 开放已核验原生采用 AOSP 信任链的 Android 15 正式版：ZUXOS 1.1.10.043 ~ 1.1.11.263
 * （覆盖 6.6.56 与 6.6.89 两条已核验内核线）。
 */
internal fun isSupportedAndroid15Zuxos(version: String?, android: String?): Boolean {
    if (version.isNullOrBlank()) return false
    if (android?.trim() != "15") return false
    val match = supportedA15ZuxosVersionPattern.matchEntire(version.trim()) ?: return false
    val minor = match.groupValues[1].toIntOrNull() ?: return false
    val patch = match.groupValues[2].toIntOrNull() ?: return false
    return when (minor) {
        10 -> patch >= MIN_SUPPORTED_A15_ZUXOS_PATCH
        11 -> patch <= MAX_SUPPORTED_A15_ZUXOS_PATCH
        else -> false
    }
}

/** 当前开放 Android 15 的 ZUXOS 1.1.10.043 ~ 1.1.11.263 与 Android 16 的 ZUXOS 1.5.10.004 ~ 1.5.10.358。 */
internal fun isSupportedZuxosVersion(version: String, android: String?): Boolean {
    if (isSupportedAndroid15Zuxos(version, android)) return true
    if (android?.trim() != "16") return false
    val patch = supportedZuxosVersionPattern.matchEntire(version.trim())?.groupValues?.get(1)?.toIntOrNull() ?: return false
    return patch in MIN_SUPPORTED_ZUXOS_PATCH..MAX_SUPPORTED_ZUXOS_PATCH
}

/**
 * 仅对原生采用 AOSP 信任链的受支持区间开放单阶段直通资格：
 * - Android 15：ZUXOS 1.1.10.043 ~ 1.1.11.263
 * - Android 16：ZUXOS 1.5.10.004 ~ 1.5.10.182（严格 < 183）
 * 1.5.10.183 及以上系统、更早未支持版本、缺失系统标识或异常版本无论 vbmeta 形态如何，一律强制走标准两阶段。
 */
internal fun isSingleStageEligibleZuxosVersion(version: String?, android: String? = "16"): Boolean {
    if (version.isNullOrBlank()) return false
    if (isSupportedAndroid15Zuxos(version, android)) return true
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
