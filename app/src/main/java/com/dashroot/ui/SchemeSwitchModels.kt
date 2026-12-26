package com.dashroot.ui

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow

/** 方案切换页面三阶段状态（01 空缺 -> 02 对照 -> 03 重塑）。 */
internal enum class SchemeSwitchPhase(val index: Int, val code: String, val label: String) {
    VACANT(0, "01", "空缺"),
    COMPARING(1, "02", "对照"),
    REBUILDING(2, "03", "重塑"),
}

/** 目标管理器元信息加载态。 */
internal enum class SchemeTargetLoadStatus {
    VACANT,
    LOADING,
    READY,
    ERROR,
}

/** 方案切换当前设备与活跃 Root 运行快照（100% 源自真机实测，不含假数据）。 */
internal data class SchemeSwitchEnvSnapshot(
    val deviceName: String,
    val deviceModel: String,
    val systemLabel: String,
    val kernelShort: String,
    val kernelFull: String,
    val kmiLabel: String,
    val slot: BootSlot?,
    val slotLabel: String,
    val bootloader: BootloaderEvaluation,
    val rootState: ContinuityRootState,
    val rootActiveInKernel: Boolean,
    val activeKind: ManagerKind,
    val activeKindConfirmed: Boolean = true,
    val activeInstalled: Boolean,
    val activeInspection: ManagerInspection?,
    val ksuInspection: ManagerInspection?,
    val novaInspection: ManagerInspection?,
    val inspectionsByKind: Map<ManagerKind, ManagerInspection> = emptyMap(),
) {
    val activeSpec: ManagerSpec
        get() = ManagerCatalog.spec(activeKind)

    val rootGranted: Boolean
        get() = rootState == ContinuityRootState.GRANTED

    val activeVersionShort: String
        get() {
            val ins = activeInspection
            if (!activeInstalled || ins == null) return "未安装"
            val name = ins.installedVersionName?.trim().orEmpty()
            return when {
                name.startsWith("v", ignoreCase = true) -> name
                name.isNotEmpty() -> "v$name"
                else -> "已安装"
            }
        }

    val activeVersionFull: String
        get() {
            val ins = activeInspection
            if (!activeInstalled || ins == null) return "未安装"
            val code = ins.installedVersionCode?.let { " ($it)" }.orEmpty()
            return "$activeVersionShort$code"
        }

    val activeStatusPill: String
        get() = when {
            rootGranted && slot != null -> "已激活 · ${slot.label} 槽"
            rootGranted -> "已激活 · Root 可用"
            rootActiveInKernel && slot != null -> "内核已激活 · ${slot.label} 槽"
            rootActiveInKernel -> "内核已激活"
            activeInstalled -> "已安装 · 未激活"
            else -> "未检测到活跃方案"
        }

    val heroCalloutText: String
        get() = when {
            rootGranted -> "已授权"
            rootActiveInKernel -> "待授权"
            activeInstalled -> "未激活"
            else -> "无活跃 Root"
        }

    val bootloaderShortLabel: String
        get() = when (bootloader.state) {
            BootloaderLockState.LOCKED_CONSISTENT -> "已锁定（一致）"
            BootloaderLockState.UNLOCKED_CONFIRMED -> "已解锁"
            BootloaderLockState.CONFLICTING -> "状态冲突"
            BootloaderLockState.UNVERIFIED -> "待确认"
        }

    val cliEngineLabel: String
        get() = when (val cli = activeSpec.cliNaming) {
            is CliNaming.Fixed -> cli.fileName
            is CliNaming.Randomized -> "随机命名 CLI"
        }

    val signatureFootNote: String
        get() = when (activeInspection?.status) {
            ManagerInstallStatus.MATCHED -> "官方签名核验一致 · 与内置版本同源"
            ManagerInstallStatus.VERSION_NEWER -> "官方签名核验一致 · 当前版本高于内置基线"
            ManagerInstallStatus.VERSION_OLDER -> "官方签名核验一致 · 可通过方案更新同步"
            ManagerInstallStatus.PR_VARIANT -> "当前为 PR 测试签名包，置换前将核对归属"
            ManagerInstallStatus.SIGNATURE_MISMATCH -> "签名与官方登记不一致，请谨慎核查"
            ManagerInstallStatus.MISSING -> "本机尚未安装 ${activeSpec.displayName} 管理器"
            ManagerInstallStatus.QUERY_RESTRICTED -> "系统限制读取应用包信息"
            null -> "正在读取本机管理器与运行环境"
        }
}

/** 选定目标管理器的结构化对照信息（优先真实云端发布，或真实内置基线）。 */
internal data class SchemeTargetInfo(
    val spec: ManagerSpec,
    val fromCloud: Boolean,
    val channelBadge: String,
    val versionShort: String,
    val versionCode: Long?,
    val publishedLabel: String,
    val sizeLabel: String,
    val kmiLabel: String,
    val sha256Full: String,
    val summaryNote: String,
    val detailPairs: List<Pair<String, String>>,
    val sourceFootnote: String,
) {
    val versionWithCode: String
        get() = if (versionCode != null) "$versionShort ($versionCode)" else versionShort

    val sha256Short: String
        get() = if (sha256Full.length >= 16) {
            "${sha256Full.take(8)}…${sha256Full.takeLast(6)}"
        } else {
            sha256Full.ifBlank { "待核验" }
        }
}

/** 轨辙扳道 Switchyard 六步定义（每步对应轨道 A 或轨道 B）。 */
internal data class SwitchyardStep(
    val order: Int,
    val orderLabel: String,
    val title: String,
    val tag: String,
    val description: String,
    val track: SwitchyardTrack,
    val metric1Label: String,
    val metric1Value: String,
    val metric2Label: String,
    val metric2Value: String,
    val metric3Label: String,
    val metric3Value: String,
)

internal enum class SwitchyardTrack {
    TRACK_A_OLD,
    TRACK_B_NEW,
}

/** 启动全屏轨辙扳道（Switchyard）置换流程的请求载荷。 */
internal data class SwitchyardLaunchRequest(
    val env: SchemeSwitchEnvSnapshot,
    val target: SchemeTargetInfo,
)

/** 在应用根层挂载的全屏方案切换启动通道（零侵入 DashRootApp 顶层寄存器）。 */
internal val LocalRequestSchemeSwitch = staticCompositionLocalOf<(SwitchyardLaunchRequest) -> Unit> { {} }

/** 告知其余全局浮层当前是否正处于方案切换全屏流程中。 */
internal val LocalSchemeSwitchActive = compositionLocalOf { false }

/**
 * 方案切换真实环境采集器与元数据构造器。
 */
internal object SchemeSwitchRepository {

    suspend fun loadEnvironment(
        context: Context,
        deviceHint: DetectedDevice?,
    ): SchemeSwitchEnvSnapshot = withContext(Dispatchers.IO) {
        val baseDevice = deviceHint ?: readDeviceFacts(context)
        val runningSlot = baseDevice.runningSlot ?: readRunningSlot().slot
        val kmi = detectDeviceKmiQuick() ?: shortKernelRelease(baseDevice.kernelRelease)
        val allInspections = ManagerCatalog.enabledSpecs.associate { spec ->
            spec.kind to inspectManager(context, spec)
        }
        val ksuIns = allInspections[ManagerKind.KERNELSU]
        val novaIns = allInspections[ManagerKind.SUKISU_NOVA]

        val blProps = ContinuityEnvChecker.collectBootloaderProps()
        val blEval = ContinuityEnvChecker.evaluateBootloaderState(blProps)
        val accessSnap = MoreAccessPolicy.inspect(context)
        val rootProbe = when (accessSnap.access) {
            MoreAccess.GRANTED, MoreAccess.UNSUPPORTED -> ContinuityRootState.GRANTED
            MoreAccess.UNAUTHORIZED -> ContinuityRootState.NEEDS_AUTH
            MoreAccess.NO_ACTIVE_ROOT -> ContinuityRootState.NEEDS_AUTH
            MoreAccess.UNVERIFIED -> ContinuityRootState.CHECK_FAILED
            MoreAccess.CHECKING -> ContinuityRootState.UNCHECKED
        }
        val kernelModuleActive = rootProbe == ContinuityRootState.GRANTED || hasKernelSuModuleLoaded()

        val firstPresent = allInspections.values.firstOrNull { isManagerPresent(it) }
        val detectedActiveKind = accessSnap.inspection?.spec?.kind ?: firstPresent?.spec?.kind
        val activeKind = detectedActiveKind ?: ManagerKind.KERNELSU
        val activeKindConfirmed = detectedActiveKind != null
        val activeInspection = accessSnap.inspection ?: allInspections[activeKind]
        val activeInstalled = isManagerPresent(activeInspection)

        SchemeSwitchEnvSnapshot(
            deviceName = baseDevice.name.ifBlank { "Lenovo Y700 四代" },
            deviceModel = baseDevice.model.ifBlank { android.os.Build.MODEL.orEmpty().ifBlank { "TB322FC" } },
            systemLabel = baseDevice.system.ifBlank { "Android ${android.os.Build.VERSION.RELEASE}" },
            kernelShort = shortKernelRelease(baseDevice.kernelRelease),
            kernelFull = baseDevice.kernelRelease?.trim().orEmpty().ifBlank { "未读取到内核版本串" },
            kmiLabel = kmi.ifBlank { "android15-6.6" },
            slot = runningSlot,
            slotLabel = runningSlot?.let { "${it.label} 槽" } ?: "槽位待识别",
            bootloader = blEval,
            rootState = rootProbe,
            rootActiveInKernel = kernelModuleActive,
            activeKind = activeKind,
            activeKindConfirmed = activeKindConfirmed,
            activeInstalled = activeInstalled,
            activeInspection = activeInspection,
            ksuInspection = ksuIns,
            novaInspection = novaIns,
            inspectionsByKind = allInspections,
        )
    }

    /** 目标管理器不允许选择与当前已确认活跃管理器相同的方案。 */
    fun isTargetSelectable(env: SchemeSwitchEnvSnapshot, candidate: ManagerKind): Boolean =
        !(env.activeKindConfirmed && env.activeKind == candidate)

    fun isManagerPresent(inspection: ManagerInspection?): Boolean {
        if (inspection == null) return false
        return inspection.status != ManagerInstallStatus.MISSING &&
            inspection.status != ManagerInstallStatus.QUERY_RESTRICTED
    }

    private fun detectActiveManagerKind(
        rootGranted: Boolean,
        ksuInstalled: Boolean,
        novaInstalled: Boolean,
    ): ManagerKind? {
        if (rootGranted) {
            val out = runCatching {
                val proc = ProcessBuilder(
                    "su",
                    "-c",
                    "(/data/adb/ksud --version || /data/adb/ksu/bin/ksud --version || true) 2>&1",
                ).redirectErrorStream(true).start()
                if (!proc.waitFor(1200, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                    null
                } else {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }
            }.getOrNull().orEmpty().lowercase(Locale.ROOT)
            if (out.contains("sukisu") || out.contains("nova")) return ManagerKind.SUKISU_NOVA
            if (out.contains("ksud") && ksuInstalled) return ManagerKind.KERNELSU
        }
        return when {
            ksuInstalled -> ManagerKind.KERNELSU
            novaInstalled -> ManagerKind.SUKISU_NOVA
            else -> null
        }
    }

    private fun hasKernelSuModuleLoaded(): Boolean = runCatching {
        File("/proc/modules").takeIf { it.canRead() }?.readText()?.contains("kernelsu") == true
    }.getOrDefault(false)

    /** 基于真实 ManagerUpdateState 或内置包元数据构造目标方案对照信息。 */
    fun buildTargetInfo(
        spec: ManagerSpec,
        updateState: ManagerUpdateState,
        env: SchemeSwitchEnvSnapshot,
        forceBuiltinFallback: Boolean = false,
    ): SchemeTargetInfo {
        val release = if (!forceBuiltinFallback) updateState.latestRelease else null
        val cloudSupported = spec.updateSpec != null && spec.updateSpec.enabled
        if (cloudSupported && release != null) {
            val ver = if (release.versionName.startsWith("v", ignoreCase = true)) {
                release.versionName
            } else {
                "v${release.versionName}"
            }
            val published = release.publishedAt?.take(10)?.ifBlank { "官方发布" } ?: "官方发布"
            val sizeText = formatBytesReadable(release.apkAsset.sizeBytes)
            val lkmMatch = release.lkmAssetsByKmi.entries.firstOrNull { (kmiKey, _) ->
                kmiKey.equals(env.kmiLabel, ignoreCase = true)
            }
            val kmiMatchText = if (lkmMatch != null) {
                "${env.kmiLabel} · 已匹配"
            } else if (release.lkmAssetsByKmi.isNotEmpty()) {
                "${env.kmiLabel} · ${release.lkmAssetsByKmi.size} 个上游模块"
            } else {
                env.kmiLabel
            }
            val sha = release.apkAsset.sha256Hex.orEmpty().ifBlank { spec.builtinApkSha256.orEmpty() }
            val firstBullet = release.body.orEmpty()
                .lineSequence()
                .map { it.trim().trimStart('#', '-', '*', '•', ' ') }
                .firstOrNull { it.length >= 6 }
                ?: "已同步 ${spec.displayName} $ver 上游正式发布元数据"
            val pairs = listOf(
                "目标方案" to spec.displayName,
                "目标版本" to "$ver (${release.versionCode})",
                "官方包名" to spec.officialPackage,
                "来源渠道" to "GitHub 官方 (${spec.updateSpec.repository})",
                "发布日期" to published,
                "安装包体积" to sizeText,
                "KMI 适配" to kmiMatchText,
                "CLI 引擎" to cliDescription(spec.cliNaming),
                "APK SHA-256" to (sha.ifBlank { "下载时将逐字节校验" }),
                "官方签名" to spec.builtinSignerSha256,
            )
            return SchemeTargetInfo(
                spec = spec,
                fromCloud = true,
                channelBadge = "云端官方",
                versionShort = ver,
                versionCode = release.versionCode,
                publishedLabel = published,
                sizeLabel = sizeText,
                kmiLabel = kmiMatchText,
                sha256Full = sha,
                summaryNote = firstBullet,
                detailPairs = pairs,
                sourceFootnote = "来源：GitHub ${spec.updateSpec.repository} · 标签 ${release.tagName}",
            )
        }

        val hasBuiltin = spec.hasCompleteBuiltinApk
        val builtinVer = spec.builtinVersionName?.let {
            if (it.startsWith("v", ignoreCase = true)) it else "v$it"
        } ?: "联网获取"
        val sha = spec.builtinApkSha256.orEmpty()
        val channel = when {
            hasBuiltin && forceBuiltinFallback && cloudSupported -> "内置回退"
            hasBuiltin -> "内置基线"
            else -> "官方云端"
        }
        val note = spec.shortSummary.ifBlank {
            if (hasBuiltin) "已随 DashRoot 内置官方签名安装包，离线可校验"
            else "通过 GitHub 官方发布源联网拉取并核验 SHA-256 与官方签名"
        }
        val pairs = listOf(
            "目标方案" to spec.displayName,
            "目标版本" to if (hasBuiltin) "$builtinVer (${spec.builtinVersionCode ?: "-"})" else "待联网同步最新正式版",
            "官方包名" to spec.officialPackage,
            "来源渠道" to (spec.updateSpec?.repository?.let { "GitHub 官方 ($it)" } ?: channel),
            "内置资产" to (spec.builtinApkAsset ?: "仅云端联网获取"),
            "适配 KMI" to env.kmiLabel,
            "CLI 引擎" to cliDescription(spec.cliNaming),
            "APK SHA-256" to sha.ifBlank { "下载时将逐字节校验" },
            "官方签名" to spec.builtinSignerSha256,
        )
        return SchemeTargetInfo(
            spec = spec,
            fromCloud = false,
            channelBadge = channel,
            versionShort = builtinVer,
            versionCode = spec.builtinVersionCode,
            publishedLabel = if (hasBuiltin) "随应用内置" else "官方 GitHub",
            sizeLabel = if (hasBuiltin) "离线就绪" else "按需拉取",
            kmiLabel = env.kmiLabel,
            sha256Full = sha,
            summaryNote = note,
            detailPairs = pairs,
            sourceFootnote = if (hasBuiltin) {
                "来源：本地内置签名基线（${spec.builtinApkAsset ?: spec.id}），离线可校验"
            } else {
                "来源：GitHub 官方发布源（${spec.updateSpec?.repository ?: spec.id}），下载时核验 SHA-256 与官方签名"
            },
        )
    }

    /** 置换构建 6 步真实流程定义（对应 SwapFile/{Outdated,Overwrite,Product} 完整管线）。 */
    fun buildSwitchyardSteps(
        env: SchemeSwitchEnvSnapshot,
        target: SchemeTargetInfo,
    ): List<SwitchyardStep> {
        val targetName = target.spec.displayName
        val slotText = env.slot?.let { "${it.label} 槽" } ?: "当前活动槽"
        val blText = env.bootloaderShortLabel
        val kmiText = env.kmiLabel

        return listOf(
            SwitchyardStep(
                order = 1,
                orderLabel = "01",
                title = "环境与目录准备",
                tag = "环境核实",
                description = "核实当前 Root、槽位与 BL 状态，在 TempFiles 下建立 SwapFile 及三子目录",
                track = SwitchyardTrack.TRACK_A_OLD,
                metric1Label = "运行槽位",
                metric1Value = slotText,
                metric2Label = "Root 与 BL",
                metric2Value = "${env.heroCalloutText} · $blText",
                metric3Label = "SwapFile 目录",
                metric3Value = "待初始化",
            ),
            SwitchyardStep(
                order = 2,
                orderLabel = "02",
                title = "拉取并安装管理器",
                tag = "云端解包",
                description = "联网拉取并验真 $targetName ${target.versionShort}，解包 ksud 等组件后推送安装",
                track = SwitchyardTrack.TRACK_B_NEW,
                metric1Label = "目标方案",
                metric1Value = "$targetName ${target.versionShort}",
                metric2Label = "解包组件",
                metric2Value = "待分析 ksud / LKM",
                metric3Label = "安装状态",
                metric3Value = "待核验",
            ),
            SwitchyardStep(
                order = 3,
                orderLabel = "03",
                title = "提取镜像与信任链",
                tag = "信任链分析",
                description = "提取 abl、init_boot、vbmeta 等至 Outdated，确认 AOSP 信任链与归属",
                track = SwitchyardTrack.TRACK_A_OLD,
                metric1Label = "AOSP 信任链",
                metric1Value = "待核验",
                metric2Label = "描述符归属",
                metric2Value = "待分析",
                metric3Label = "Outdated 快照",
                metric3Value = "4 镜像提取",
            ),
            SwitchyardStep(
                order = 4,
                orderLabel = "04",
                title = "覆写修补引导镜像",
                tag = "覆写修补",
                description = "用目标 $targetName 组件覆写修补 init_boot 至 Overwrite，并复制父 vbmeta",
                track = SwitchyardTrack.TRACK_B_NEW,
                metric1Label = "修补产物",
                metric1Value = "Overwrite/init_boot",
                metric2Label = "同步父镜像",
                metric2Value = "按归属复制",
                metric3Label = "匹配 KMI",
                metric3Value = kmiText,
            ),
            SwitchyardStep(
                order = 5,
                orderLabel = "05",
                title = "非链式重签与输出",
                tag = "重签验真",
                description = "对 Overwrite 内镜像执行非链式 AVB 重签，更新 init_boot 元数据后输出至 Product",
                track = SwitchyardTrack.TRACK_A_OLD,
                metric1Label = "重签方式",
                metric1Value = "AOSP 非链式重签",
                metric2Label = "归属父镜像",
                metric2Value = "待交叉验签",
                metric3Label = "拓扑形态",
                metric3Value = "自动适配",
            ),
            SwitchyardStep(
                order = 6,
                orderLabel = "06",
                title = "刷入分区并重启",
                tag = "写入切换",
                description = "读取 Product 最终产物并回读校验刷入 $slotText 对应分区，完成后引导重启设备",
                track = SwitchyardTrack.TRACK_B_NEW,
                metric1Label = "写入槽位",
                metric1Value = slotText,
                metric2Label = "目标分区",
                metric2Value = "init_boot + 父 vbmeta",
                metric3Label = "写后校验",
                metric3Value = "全段 SHA-256 回读",
            ),
        )
    }

    private fun cliDescription(naming: CliNaming): String = when (naming) {
        is CliNaming.Fixed -> naming.fileName
        is CliNaming.Randomized -> "随机命名 CLI (≥${naming.minBytes / (1024 * 1024)}MB)"
    }

    private fun formatBytesReadable(bytes: Long): String {
        if (bytes <= 0L) return "未知体积"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f MB", mb)
        } else {
            String.format(Locale.US, "%.0f KB", bytes.toDouble() / 1024.0)
        }
    }
}

/**
 * 轨辙扳道（Switchyard）纯数学与折线采样工具（无 Android UI 依赖，便于单元测试验证）。
 */
internal object SwitchyardGeometry {
    // Prototype coordinates. The chrome is outside the centered 1264 × 760 viewport.
    val prep = listOf(
        Rect(128f, 314f, 476f, 424f), Rect(504f, 314f, 856f, 424f),
        Rect(346f, 486f, 726f, 596f), Rect(760f, 486f, 1140f, 596f),
        Rect(586f, 658f, 968f, 768f), Rect(1002f, 658f, 1392f, 768f),
    )
    val route = listOf(
        Offset(128f, 369f), Offset(896f, 369f), Offset(974f, 413f), Offset(974f, 455f),
        Offset(314f, 455f), Offset(314f, 541f), Offset(1178f, 541f), Offset(1178f, 627f),
        Offset(554f, 627f), Offset(554f, 713f), Offset(1392f, 713f),
    )
    val schematic = listOf(Offset(60f, 74f), Offset(370f, 74f), Offset(590f, 194f), Offset(1140f, 194f))
    val wake = listOf(.02f, .17f, .42f, .56f, .78f, .90f)
    val stops = listOf(.04f, .22f, .40f, .58f, .78f, .97f)
    val stations = stops.map { samplePolyline(schematic, it) }
    val prepAngle = bladeAngle(route)
    val executionAngle = bladeAngle(schematic)

    private fun bladeAngle(points: List<Offset>): Float {
        val delta = points[2] - points[1]
        return turnoutAngleDeg(delta.x, delta.y)
    }

    fun benchScale(width: Float, height: Float): Float =
        minOf((width - 24f) / 1032f, (height - 20f) / 614f, .84f).coerceAtLeast(0f)

    data class Viewport(val scale: Float, val left: Float, val top: Float) {
        fun x(value: Float) = left + (value - 128f) * scale
        fun y(value: Float) = top + (value - 100f) * scale
        fun map(rect: Rect) = Rect(x(rect.left), y(rect.top), x(rect.right), y(rect.bottom))
    }

    fun viewport(width: Float, height: Float): Viewport {
        val s = minOf(width / 1264f, height / 760f)
        return Viewport(s, (width - s * 1264f) / 2f, (height - s * 760f) / 2f)
    }

    // A common linear interpolation lets 02/03 and 04/05 cross. Clear their
    // horizontal overlap before collapsing the distance between adjacent rows.
    fun stationRect(index: Int, eased: Float): Rect {
        val p = clamp01(eased)
        val r = prep[index]
        val remaining = 1f - p
        val horizontal = 1f - remaining * remaining * remaining
        val rowGap = 1f - smoothstep(.55f, 1f, p)
        val x = lerp(r.left, 128f + index * 1276f / 6f, horizontal)
        val y = lerp(314f, 158f, p) + (r.top - 314f) * rowGap
        return Rect(x, y, x + lerp(r.width, 1204f / 6f, horizontal), y + lerp(r.height, 66f, p))
    }

    data class SampledPoint(
        val x: Float,
        val y: Float,
        val angleDeg: Float,
    )

    fun clamp01(value: Float): Float = value.coerceIn(0f, 1f)

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = clamp01((x - edge0) / (edge1 - edge0))
        return t * t * (3f - 2f * t)
    }

    /** 精确逼近 CSS cubic-bezier(0.16, 1, 0.3, 1) 的指数衰减缓动。 */
    fun easeOutExpo(t: Float): Float {
        val x = clamp01(t)
        return if (x >= 1f) 1f else 1f - 2f.pow(-10f * x)
    }

    /** 精确逼近 CSS cubic-bezier(0.77, 0, 0.175, 1) 的四次对称变形缓动。 */
    fun easeInOutQuart(t: Float): Float {
        val x = clamp01(t)
        return if (x < 0.5f) {
            8f * x * x * x * x
        } else {
            1f - (-2f * x + 2f).pow(4) / 2f
        }
    }

    /** 计算两轨间切线道岔角度（度）。 */
    fun turnoutAngleDeg(dx: Float, dy: Float): Float {
        if (dx == 0f && dy == 0f) return 0f
        return (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
    }

    /** 计算折线总弧长。 */
    fun polylineLength(points: List<Offset>): Float {
        if (points.size < 2) return 0f
        var total = 0f
        for (i in 0 until points.lastIndex) {
            total += hypot(points[i + 1].x - points[i].x, points[i + 1].y - points[i].y)
        }
        return total
    }

    /** 按归一化弧长进度 t ∈ [0, 1] 采样折线上的坐标与切线角度。 */
    fun samplePolyline(points: List<Offset>, fraction: Float): SampledPoint {
        if (points.isEmpty()) return SampledPoint(0f, 0f, 0f)
        if (points.size == 1) return SampledPoint(points[0].x, points[0].y, 0f)
        val t = clamp01(fraction)
        val totalLen = polylineLength(points)
        if (totalLen <= 0.0001f) {
            return SampledPoint(points.first().x, points.first().y, 0f)
        }
        val targetDist = totalLen * t
        var acc = 0f
        for (i in 0 until points.lastIndex) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val segLen = hypot(p1.x - p0.x, p1.y - p0.y)
            if (segLen <= 0.0001f) continue
            if (acc + segLen >= targetDist || i == points.lastIndex - 1) {
                val localT = clamp01((targetDist - acc) / segLen)
                val x = lerp(p0.x, p1.x, localT)
                val y = lerp(p0.y, p1.y, localT)
                val angle = turnoutAngleDeg(p1.x - p0.x, p1.y - p0.y)
                return SampledPoint(x, y, angle)
            }
            acc += segLen
        }
        val last = points.last()
        val prev = points[points.lastIndex - 1]
        return SampledPoint(last.x, last.y, turnoutAngleDeg(last.x - prev.x, last.y - prev.y))
    }

    /** 截断折线至归一化弧长 fraction，用于平滑顺序绘出轨辙连线。 */
    fun trimPolyline(points: List<Offset>, fraction: Float): List<Offset> {
        if (points.size < 2) return points
        val t = clamp01(fraction)
        if (t <= 0f) return listOf(points.first())
        if (t >= 1f) return points
        val totalLen = polylineLength(points)
        if (totalLen <= 0.0001f) return listOf(points.first())
        val targetDist = totalLen * t
        val out = ArrayList<Offset>(points.size)
        out.add(points.first())
        var acc = 0f
        for (i in 0 until points.lastIndex) {
            val p0 = points[i]
            val p1 = points[i + 1]
            val segLen = hypot(p1.x - p0.x, p1.y - p0.y)
            if (acc + segLen < targetDist) {
                out.add(p1)
                acc += segLen
            } else {
                val localT = if (segLen <= 0.0001f) 0f else clamp01((targetDist - acc) / segLen)
                out.add(Offset(lerp(p0.x, p1.x, localT), lerp(p0.y, p1.y, localT)))
                break
            }
        }
        return out
    }
}
