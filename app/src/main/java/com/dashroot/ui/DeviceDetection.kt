package com.dashroot.ui

import kotlin.math.abs

/** Read-only inputs: public Android build fields are identifiers, not proof of compatibility. */
internal data class DeviceBuildFields(
    val manufacturer: String?,
    val model: String?,
    val display: String?,
    val incremental: String?,
    val fingerprint: String?,
    val androidRelease: String?,
    val kernelRelease: String? = null,
    /** 底层硬件标识（支持基于 TB322FC 的移植 ROM 在修改 Build.MODEL 后仍可识别原硬件）。 */
    val device: String? = null,
    val board: String? = null,
    val vendorDevice: String? = null,
    val vendorModel: String? = null,
    val securityPatch: String? = null,
    val screenWidthPx: Int? = null,
    val screenHeightPx: Int? = null,
    /**
     * 启动时核验宿主机内核是否命中成对 `Re98260` Profile（`.c982` + `kallsyms`）：
     * - `null` 表示未做运行时资产检查（仅纯静态单测使用）；
     * - `true` / `false` 表示真机核验结果，移植 ROM 未命中时直接阻断创生构建。
     */
    val hasRe98260Profile: Boolean? = null,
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
    val securityPatch: String? = null,
    val screenRatioMatchesTarget: Boolean = false,
    val kernelMatchesTarget: Boolean = false,
    val suspectedPortedTarget: Boolean = false,
    val confirmedPortedTarget: Boolean = false,
    val hasRe98260Profile: Boolean = false,
    /** 屏幕/硬件符合 Y700 四代特征但运行非 ZUXOS 移植系统且缺少对应 Re98260 Profile，禁止进入创生构建。 */
    val unmatchedPortedRom: Boolean = false,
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

private val targetHardwarePattern = Regex("^(?:lenovo[\\s-]+)?tb322fc$", RegexOption.IGNORE_CASE)
private val zuxosVersionPattern = Regex("(?<![0-9.])[0-9]{1,3}\\.[0-9]{1,3}\\.[0-9]{1,4}\\.[0-9]{1,6}(?![0-9.])")

/** 保留历史常量供测试与日志引用；版本号门禁已彻底废除，阶段裁决改由 AospTrustProbe 密码学实况决定。 */
internal const val MIN_SUPPORTED_A15_ZUXOS_PATCH = 43
internal const val MAX_SUPPORTED_A15_ZUXOS_PATCH = 263
internal const val MIN_SUPPORTED_ZUXOS_PATCH = 4
internal const val TWO_STAGE_MIN_ZUXOS_PATCH = 183
internal const val MAX_SUPPORTED_ZUXOS_PATCH = 358

/** 已登记的内置参考内核构建串（不再作为首页/构建入口的硬性阻断条件）。 */
internal val SUPPORTED_KERNEL_RELEASES = setOf(
    "6.6.56-android15-8-g38447e018c92-ab12829524-4k",
    "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
    "6.6.102-android15-8-g06bc416365ef-ab14559830-4k",
    "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
    "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
)

internal fun isTargetY700Gen4ScreenRatio(widthPx: Int?, heightPx: Int?): Boolean {
    if (widthPx == null || heightPx == null) return false
    val shortSide = minOf(widthPx, heightPx)
    if (shortSide <= 0) return false
    val longSide = maxOf(widthPx, heightPx)
    return longSide.toDouble() / shortSide in 1.50..1.70 ||
        (abs(longSide - 3040) <= 100 && abs(shortSide - 1904) <= 100)
}

private val targetKernelPattern = Regex("""^6\.6\.\d+-android15\b""", RegexOption.IGNORE_CASE)

internal fun isTargetY700Gen4Kernel(kernelRelease: String?): Boolean {
    val release = usable(kernelRelease) ?: return false
    return release in SUPPORTED_KERNEL_RELEASES || targetKernelPattern.containsMatchIn(release)
}

private val supportedA15ZuxosVersionPattern = Regex("^1\\.1\\.(10|11)\\.([0-9]{3})$")
private val supportedZuxosVersionPattern = Regex("^1\\.5\\.10\\.([0-9]{3})$")

/** 仅作历史 ZUXOS 版本格式识别辅助函数，不再用于阻断任何系统或移植 ROM。 */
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

/** 版本号白名单已废除：兼容全部 Android 15 / 16 / 17 官方与第三方移植 ROM。 */
internal fun isSupportedZuxosVersion(version: String, android: String?): Boolean = true

/** 单阶段直通不再按系统版本号裁决，统一交由 [AospTrustProbe] 密码学探针判定。 */
internal fun isSingleStageEligibleZuxosVersion(version: String?, android: String? = "16"): Boolean = true

private fun isTargetTb322Hardware(fields: DeviceBuildFields): Boolean {
    val candidates = listOfNotNull(
        usable(fields.model),
        usable(fields.device),
        usable(fields.vendorDevice),
        usable(fields.vendorModel),
        usable(fields.board),
    )
    if (candidates.any { targetHardwarePattern.matches(it) }) return true
    // 移植 ROM 常在 fingerprint / display 之外保留底层 device/vendor 含 tb322fc 的字段
    return candidates.any { it.contains("tb322fc", ignoreCase = true) }
}

/**
 * 仅依据底层硬件是否为拯救者 Y700 四代（TB322FC）进行机型识别，**彻底废除版本号白名单检查**：
 * - 支持官方 Android 15 / 16 / 17 任意版本及基于 TB322FC 底层构建的移植 ROM；
 * - 实际临时会话能否执行由后端与 Profile 匹配（或设置页手动强选）决定；
 * - 实际走单阶段直通还是标准两阶段由 [AospTrustProbe] 对原厂镜像的 9 道密码学探针决定。
 */
internal fun detectDevice(fields: DeviceBuildFields): DetectedDevice {
    val manufacturer = usable(fields.manufacturer)
    val model = usable(fields.model)
    val device = usable(fields.device)
    val vendorDevice = usable(fields.vendorDevice)
    val vendorModel = usable(fields.vendorModel)
    val buildFields = listOfNotNull(usable(fields.display), usable(fields.incremental), usable(fields.fingerprint))
    val android = usable(fields.androidRelease)
    val target = isTargetTb322Hardware(fields)
    val zuxos = buildFields.any { it.contains("zuxos", ignoreCase = true) }
    val versions = buildFields.filter { it.contains("zuxos", ignoreCase = true) }
        .flatMap { zuxosVersionPattern.findAll(it).map(MatchResult::value).toList() }.distinct()
    val version = versions.singleOrNull()

    val effectiveModel = when {
        target -> vendorModel ?: model ?: vendorDevice ?: device ?: "TB322FC"
        else -> model ?: device ?: "未检测到"
    }
    val name = when {
        target -> "拯救者 Y700 四代"
        model == null && device == null -> "未检测到"
        model != null && (manufacturer == null || model.startsWith(manufacturer, ignoreCase = true)) -> model
        model != null -> "$manufacturer $model"
        else -> device ?: "未检测到"
    }
    val system = when {
        zuxos && version != null -> "ZUXOS $version"
        zuxos && android != null -> "ZUXOS (Android $android)"
        zuxos -> "ZUXOS"
        android != null && target -> "Android $android（非 ZUXOS / 移植系统）"
        android != null -> "Android $android"
        else -> "未检测到"
    }
    val kernel = usable(fields.kernelRelease)
    val screenMatches = isTargetY700Gen4ScreenRatio(fields.screenWidthPx, fields.screenHeightPx)
    val kernelMatches = isTargetY700Gen4Kernel(kernel)
    val hasAnyHardwareId = model != null || device != null || vendorDevice != null || vendorModel != null
    val hasReProfile = fields.hasRe98260Profile
    // 非 ZUXOS 的移植 ROM 仅允许走 Re98260；启动即核验宿主机内核是否有对应 Re98260 Profile。
    val nonZuxosPortedCandidate = !zuxos && (target || screenMatches)
    val unmatchedPorted = hasReProfile == false && nonZuxosPortedCandidate
    val support = when {
        !hasAnyHardwareId -> DeviceSupport.UNDETERMINED
        unmatchedPorted -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        !target -> DeviceSupport.OUTSIDE_PLANNED_RANGE
        else -> DeviceSupport.IN_PLANNED_RANGE
    }
    val suspectedPorted = when {
        target || !screenMatches -> false
        hasReProfile != null -> hasReProfile
        else -> kernelMatches
    }
    return DetectedDevice(
        name = name,
        model = effectiveModel,
        system = system,
        zuxosVersion = version,
        support = support,
        kernelRelease = kernel,
        securityPatch = usable(fields.securityPatch),
        screenRatioMatchesTarget = screenMatches,
        kernelMatchesTarget = kernelMatches,
        suspectedPortedTarget = suspectedPorted,
        hasRe98260Profile = hasReProfile == true,
        unmatchedPortedRom = unmatchedPorted,
    )
}
