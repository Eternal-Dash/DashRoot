package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

internal data class SwapStep1Result(
    val passed: Boolean,
    val needsStoragePermission: Boolean = false,
    val needsRootAuth: Boolean = false,
    val blockedByUnlockedBl: Boolean = false,
    val slot: BootSlot? = null,
    val bootloader: BootloaderEvaluation,
    val rootState: ContinuityRootState,
    val dirReport: SwapDirInitReport? = null,
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal data class SwapStep2Result(
    val apkFile: File,
    val targetVersionName: String,
    val targetVersionCode: Long,
    val kmi: String,
    val ksudSha256: String,
    val hasExplicitLkm: Boolean,
    val hasExplicitKsuinit: Boolean,
    val alreadyInstalled: Boolean,
    val installedDisplay: String,
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal data class SwapStep3Result(
    val slot: BootSlot,
    val images: List<SwapImageEntry>,
    val parentPartition: String,
    val initBootHasFooter: Boolean,
    val ablStatus: String,
    val vbmetaKeySha1: String,
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal data class SwapStep4Result(
    val kmi: String,
    val initBootBytes: Long,
    val initBootSha256: String,
    val parentFileName: String,
    val parentSha256: String,
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal data class SwapStep5Result(
    val parentPartition: String,
    val parentFileName: String,
    val initBootHasFooter: Boolean,
    val productImages: List<SwapImageEntry>,
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal data class SwapStep6Result(
    val slot: BootSlot,
    val parentPartition: String,
    val reportRecorded: Boolean,
    val reportError: String? = null,
    val writeReportPath: String = "",
    val metric1Value: String,
    val metric2Value: String,
    val metric3Value: String,
    val summary: String,
    val detail: String,
)

internal object SwapTargetComponentPolicy {
    /**
     * 判断是否走应用内置正式版快路径（当前仅官方 KernelSU v3.3.2 完整内置）：
     * 当云端无更新（含离线/检查失败或云端版本 <= 内置版本）时，直接复用内置同源 APK 与内嵌全系 LKM/ksuinit 的 libksud.so。
     */
    fun shouldUseBuiltin(spec: ManagerSpec, latestVersionCode: Long?): Boolean {
        val builtinCode = spec.builtinVersionCode ?: return false
        return spec.hasCompleteBuiltinApk && (latestVersionCode == null || latestVersionCode <= builtinCode)
    }

    /**
     * 校验置换步骤 02 提取/准备好的目标管理器修补组件是否完备：
     * - 内置 KernelSU 的官方 libksud.so 已将同源 LKM 与 ksuinit 内嵌在二进制中，无需外部独立文件；
     * - 非内置（云端新版或其他 4 款云端管理器）按 updateSpec 严格核验外部同源 ksuinit / LKM。
     */
    fun validateComponents(
        spec: ManagerSpec,
        kmi: String,
        usedBuiltinKsud: Boolean,
        ksudReady: Boolean,
        lkmReady: Boolean,
        ksuinitReady: Boolean,
    ): String? {
        if (!ksudReady) return "未能获取有效的 ${spec.displayName} ARM64 ksud 二进制。"
        if (usedBuiltinKsud) return null
        val needsRemoteInit = spec.updateSpec?.ksuinitAssetName != null
        if (needsRemoteInit && !ksuinitReady) {
            return "${spec.displayName} 缺少同源 ksuinit 组件，请重新拉取。"
        }
        val needsRemoteLkm = spec.updateSpec?.lkmAssetPattern != null
        if (needsRemoteLkm && !lkmReady) {
            return "未找到适配 $kmi 的 ${spec.displayName} 同源内核模块（LKM），请确认上游是否支持该 KMI。"
        }
        return null
    }

    /** 构造 ksud boot-patch 参数：有完整显式外置组件时传 -m/-i，否则传 --kmi 由内置 ksud 内部匹配。 */
    fun buildPatchArgs(
        ksudPath: String,
        srcPath: String,
        outDirPath: String,
        kmi: String,
        lkmPath: String?,
        ksuinitPath: String?,
        needsRemoteInit: Boolean,
    ): List<String> {
        val useExplicit = !lkmPath.isNullOrBlank() && (!needsRemoteInit || !ksuinitPath.isNullOrBlank())
        return buildList {
            add(ksudPath)
            add("boot-patch")
            add("-b"); add(srcPath)
            add("-o"); add(outDirPath)
            add("--partition"); add("init_boot")
            if (useExplicit) {
                add("-m"); add(requireNotNull(lkmPath))
                if (!ksuinitPath.isNullOrBlank()) {
                    add("-i"); add(ksuinitPath)
                }
            } else if (kmi.isNotBlank()) {
                add("--kmi"); add(kmi)
            }
        }
    }
}

/**
 * 置换构建 6 步真实后端：
 * 01. 核验当前环境、核实 Root、初始化 TempFiles/SwapFile/{Outdated,Overwrite,Product}（已有则放弃）；
 * 02. 联网拉取并验真目标管理器，解包分析 ksud / LKM / ksuinit，随后校验或推送安装目标管理器 APK；
 * 03. 提取 abl / init_boot / vbmeta / vbmeta_system 至 SwapFile/Outdated，核实 AOSP 信任链并定位 init_boot 归属父分区；
 * 04. 使用目标管理器 ksud 与同源组件覆写修补 Outdated/init_boot.img 至 SwapFile/Overwrite，并复制对应父 vbmeta 镜像；
 * 05. 对 Overwrite 内双镜像执行非链式 AVB 重签，更新 init_boot 元数据并输出至 SwapFile/Product；
 * 06. 校验并顺序刷入 Product 双镜像至当前槽分区、整段回读 SHA-256 核对并落盘报告，随后引导重启设备。
 */
internal object SwapWorkers {

    private val REQUIRED_OUTDATED_PARTITIONS = listOf("abl", "init_boot", "vbmeta")
    private val OPTIONAL_OUTDATED_PARTITIONS = listOf("vbmeta_system")

    suspend fun step1CheckAndPrepare(
        context: Context,
        sessionId: String,
        request: SwitchyardLaunchRequest,
        onProgress: (String) -> Unit,
    ): SwapStep1Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val debugBypass = DebugBypassPrefs.isEnabled(app)

        onProgress("正在检查存储访问权限与当前运行槽位…")
        if (!WorkspacePaths.hasAccess(app)) {
            return@withContext SwapStep1Result(
                passed = false,
                needsStoragePermission = true,
                bootloader = BootloaderEvaluation(BootloaderLockState.UNVERIFIED, "待存储授权", emptyList()),
                rootState = ContinuityRootState.UNCHECKED,
                metric1Value = request.env.slotLabel,
                metric2Value = "缺少存储权限",
                metric3Value = "未创建",
                summary = "缺少所有文件访问权限",
                detail = "置换构建需要在 /storage/emulated/0/TempFiles/SwapFile 下管理隔离文件体系，请先授予「所有文件访问权限」后重试。",
            )
        }

        onProgress("正在静默核对 Bootloader 锁定状态与 Root 权限…")
        val blProps = ContinuityEnvChecker.collectBootloaderProps()
        val blEval = ContinuityEnvChecker.evaluateBootloaderState(blProps)
        val rootState = ContinuityEnvChecker.probeSilentRoot()
        val slot = readRunningSlot().slot ?: request.env.slot

        if (blEval.state == BootloaderLockState.UNLOCKED_CONFIRMED && !debugBypass) {
            return@withContext SwapStep1Result(
                passed = false,
                blockedByUnlockedBl = true,
                slot = slot,
                bootloader = blEval,
                rootState = rootState,
                metric1Value = slot?.let { "${it.label} 槽" } ?: "未知",
                metric2Value = "BL 已解锁",
                metric3Value = "已拦截",
                summary = "检测到 Bootloader 已解锁",
                detail = "置换构建面向锁定 Bootloader 的 AOSP 信任链环境，当前检测到 BL 已解锁，已拦截继续。",
            )
        }

        if (rootState != ContinuityRootState.GRANTED && !debugBypass) {
            val rootDesc = when (rootState) {
                ContinuityRootState.NEEDS_AUTH -> "尚未授权"
                ContinuityRootState.USER_DENIED -> "权限被拒绝"
                ContinuityRootState.TIMED_OUT -> "探测超时"
                ContinuityRootState.CHECK_FAILED -> "探测失败"
                else -> "未就绪"
            }
            return@withContext SwapStep1Result(
                passed = false,
                needsRootAuth = true,
                slot = slot,
                bootloader = blEval,
                rootState = rootState,
                metric1Value = slot?.let { "${it.label} 槽" } ?: "未知",
                metric2Value = "Root $rootDesc",
                metric3Value = "待授权",
                summary = "尚未获得 DashRoot Root 授权",
                detail = "置换构建需要真实 uid=0 Root 权限以读取并刷入分区镜像。请先在当前 Root 管理器中授予 DashRoot Root 权限后点击重试。",
            )
        }

        if (slot == null) {
            return@withContext SwapStep1Result(
                passed = false,
                bootloader = blEval,
                rootState = rootState,
                metric1Value = "槽位未知",
                metric2Value = "Root 已核实",
                metric3Value = "已暂停",
                summary = "无法确认当前活动槽位",
                detail = "未能读取当前活动运行槽（A/B），为防止误刷目标槽位，已停止继续。",
            )
        }

        onProgress("正在初始化 TempFiles/SwapFile（Outdated / Overwrite / Product）…")
        val workspace = WorkspacePaths.prepare(app)
        val dirReport = SwapWorkspace.ensureDirectoriesIfAbsent(workspace)

        val manifest = SwapManifest(
            sessionId = sessionId,
            slot = slot.label,
            fromManagerId = request.env.activeSpec.id,
            targetManagerId = request.target.spec.id,
        )
        SwapWorkspace.writeManifest(app, manifest)

        val rootLabel = if (rootState == ContinuityRootState.GRANTED) "uid=0 已核实" else "调试放行"
        val blLabel = when (blEval.state) {
            BootloaderLockState.LOCKED_CONSISTENT -> "BL 已锁定"
            BootloaderLockState.UNLOCKED_CONFIRMED -> "BL 已解锁(调试)"
            else -> blEval.summary.take(10)
        }
        val detail = "当前活动槽位 ${slot.label} 槽，Root 状态 $rootLabel，工作区 TempFiles/SwapFile/{Outdated, Overwrite, Product} 已就绪（${dirReport.summary}）。"
        JournalQueue.enqueue(app) { it.append("置换步骤 01 完成：${slot.label} 槽，$rootLabel，${dirReport.summary}", "SWAP_STEP1_OK") }

        SwapStep1Result(
            passed = true,
            slot = slot,
            bootloader = blEval,
            rootState = rootState,
            dirReport = dirReport,
            metric1Value = "${slot.label} 槽",
            metric2Value = "$rootLabel · $blLabel",
            metric3Value = dirReport.summary,
            summary = "环境核实通过 · SwapFile 已就绪",
            detail = detail,
        )
    }

    suspend fun step2FetchAndAnalyzeManager(
        context: Context,
        sessionId: String,
        request: SwitchyardLaunchRequest,
        onProgress: (String) -> Unit,
    ): SwapStep2Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val spec = request.target.spec
        val manifest = SwapWorkspace.readManifest(app)
            ?: error("缺少置换会话清单，请先完成步骤 01。")
        check(manifest.sessionId == sessionId) { "置换会话不一致，请重新执行步骤 01。" }

        onProgress("正在识别设备 KMI 并同步 ${spec.displayName} 官方发布元数据…")
        val kmi = detectDeviceKmiQuick()?.takeIf { it.isNotBlank() }
            ?: KsuPackageExtractor.normalizeKmi(request.env.kernelFull)
            ?: KsuPackageExtractor.normalizeKmi(request.env.kmiLabel)
            ?: request.env.kmiLabel.takeIf { it.startsWith("android", ignoreCase = true) }
            ?: error("无法识别本机内核 KMI（如 android15-6.6），无法匹配同源组件。")

        val cloudSupported = spec.updateSpec != null && spec.updateSpec.enabled
        var latestRelease = ManagerUpdateRepository.observe(spec.kind).value.latestRelease
        if (cloudSupported && latestRelease == null) {
            val refreshed = ManagerUpdateRepository.checkLatest(app, spec.kind, force = false)
            latestRelease = refreshed.latestRelease
        }

        val resolvedApkFile: File
        val resolvedKsudFile: File
        val resolvedKsudSha: String
        var resolvedLkmFile: File?
        var resolvedKsuinitFile: File?
        val resolvedVersionName: String
        val resolvedVersionCode: Long

        val builtinCode = spec.builtinVersionCode
        var usedBuiltinKsud = SwapTargetComponentPolicy.shouldUseBuiltin(spec, latestRelease?.versionCode)

        if (usedBuiltinKsud && builtinCode != null) {
            onProgress("目标版本与本地内置正式版一致，正在本地验真并解包 ${spec.displayName}…")
            val local = resolveBuiltinManagerComponents(app, spec, builtinCode, kmi)
            resolvedApkFile = local.apkFile
            resolvedKsudFile = local.ksudFile
            resolvedKsudSha = local.ksudSha256
            resolvedLkmFile = local.lkmFile
            resolvedKsuinitFile = local.ksuinitFile
            resolvedVersionName = spec.builtinVersionName?.let {
                if (it.startsWith("v", ignoreCase = true)) it else "v$it"
            } ?: request.target.versionShort
            resolvedVersionCode = builtinCode
        } else {
            check(cloudSupported) { "${spec.displayName} 未配置官方云端发布源。" }
            val targetCodeHint = latestRelease?.versionCode ?: request.target.versionCode
            var bundle = if (targetCodeHint != null) {
                ManagerUpdateRepository.findVerifiedBundle(app, spec.kind, expectedVersionCode = targetCodeHint)
            } else null

            val needsRemoteLkm = spec.updateSpec?.lkmAssetPattern != null &&
                (latestRelease?.lkmAssetsByKmi?.containsKey(kmi) == true)
            val needsRemoteInit = spec.updateSpec?.ksuinitAssetName != null
            val bundleComplete = bundle != null &&
                bundle.extractedKsudFile?.isFile == true &&
                KsudLocator.isValidElf64LittleEndian(bundle.extractedKsudFile) &&
                (!needsRemoteLkm || bundle.lkmFile?.isFile == true) &&
                (!needsRemoteInit || bundle.ksuinitFile?.isFile == true)

            if (!bundleComplete) {
                onProgress("正在联网拉取 ${spec.displayName} 官方正式版并核验 SHA-256…")
                var lastEmit = 0L
                val downloadedResult = ManagerUpdateRepository.downloadVerifiedBundle(
                    context = app,
                    kind = spec.kind,
                    targetKmi = kmi,
                ) { fraction, assetName ->
                    val now = System.currentTimeMillis()
                    if (now - lastEmit >= 200L || fraction >= 0.999f) {
                        lastEmit = now
                        val pct = (fraction.coerceIn(0f, 1f) * 100f).toInt()
                        val label = assetName.ifBlank { spec.displayName }
                        onProgress("正在下载并验真 $label（$pct%）…")
                    }
                }
                val downloaded = downloadedResult.getOrNull()
                if (downloaded != null) {
                    bundle = downloaded
                } else if (spec.hasCompleteBuiltinApk && builtinCode != null) {
                    // 云端网络异常时，若存在完整内置正式版（KernelSU），回退至本地内置验真组件
                    onProgress("云端拉取受阻，正在回退至本地内置 ${spec.displayName} 正式版…")
                    usedBuiltinKsud = true
                } else {
                    val err = downloadedResult.exceptionOrNull()
                    error("联网拉取或验真 ${spec.displayName} 失败：${err?.message ?: "网络或摘要校验异常"}")
                }
            }

            if (usedBuiltinKsud && builtinCode != null) {
                val local = resolveBuiltinManagerComponents(app, spec, builtinCode, kmi)
                resolvedApkFile = local.apkFile
                resolvedKsudFile = local.ksudFile
                resolvedKsudSha = local.ksudSha256
                resolvedLkmFile = local.lkmFile
                resolvedKsuinitFile = local.ksuinitFile
                resolvedVersionName = spec.builtinVersionName?.let {
                    if (it.startsWith("v", ignoreCase = true)) it else "v$it"
                } ?: request.target.versionShort
                resolvedVersionCode = builtinCode
            } else {
                val verified = checkNotNull(bundle) { "未能获取已验真的 ${spec.displayName} 安装包。" }
                onProgress("正在本地解包并分析 ${spec.displayName} 的 ksud 与同源组件…")
                resolvedApkFile = verified.apkFile
                resolvedVersionCode = verified.release.versionCode
                resolvedVersionName = verified.release.versionName.let {
                    if (it.startsWith("v", ignoreCase = true)) it else "v$it"
                }

                val extractedFromApk = runCatching {
                    val extractDir = File(app.filesDir, "swap-extract/${spec.id}-$resolvedVersionCode")
                    KsuPackageExtractor.extractFromApk(verified.apkFile, extractDir, spec.cliNaming)
                }.getOrNull()

                resolvedKsudFile = verified.extractedKsudFile?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
                    ?: extractedFromApk?.ksudFile?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
                    ?: error("未能从 ${spec.displayName} 安装包中解包出有效 ARM64 ksud 二进制。")
                resolvedKsudSha = verified.extractedKsudSha256?.takeIf { it.length == 64 } ?: sha256Of(resolvedKsudFile)

                val repackedLkm = KsuPackageExtractor.extractRepackedLkmFromKsud(
                    ksudFile = resolvedKsudFile,
                    targetKmi = kmi,
                    destDir = File(app.filesDir, "swap-extract/${spec.id}-$resolvedVersionCode-repacked"),
                )
                resolvedLkmFile = verified.lkmFile?.takeIf { it.isFile }
                    ?: extractedFromApk?.lkmFilesByKmi?.get(kmi)?.takeIf { it.isFile }
                    ?: repackedLkm
                resolvedKsuinitFile = verified.ksuinitFile?.takeIf { it.isFile }
                    ?: extractedFromApk?.ksuinitFile?.takeIf { it.isFile }
            }
        }

        val componentError = SwapTargetComponentPolicy.validateComponents(
            spec = spec,
            kmi = kmi,
            usedBuiltinKsud = usedBuiltinKsud,
            ksudReady = resolvedKsudFile.isFile && KsudLocator.isValidElf64LittleEndian(resolvedKsudFile),
            lkmReady = resolvedLkmFile?.isFile == true,
            ksuinitReady = resolvedKsuinitFile?.isFile == true,
        )
        check(componentError == null) { componentError.orEmpty() }

        val updatedManifest = manifest.copy(
            targetVersionName = resolvedVersionName,
            targetVersionCode = resolvedVersionCode,
            kmi = kmi,
            targetApkPath = resolvedApkFile.absolutePath,
            targetKsudPath = resolvedKsudFile.absolutePath,
            targetKsudSha256 = resolvedKsudSha,
            targetLkmPath = resolvedLkmFile?.absolutePath.orEmpty(),
            targetKsuinitPath = resolvedKsuinitFile?.absolutePath.orEmpty(),
        )
        SwapWorkspace.writeManifest(app, updatedManifest)

        val currentIns = inspectManager(app, spec)
        val alreadyInstalled = currentIns.installedPackage == spec.officialPackage &&
            currentIns.signerTrusted == true &&
            (currentIns.installedVersionCode ?: -1L) >= resolvedVersionCode

        val compSummary = buildList {
            add("ksud(${resolvedKsudSha.take(8)})")
            if (resolvedLkmFile?.isFile == true) add("LKM")
            else if (usedBuiltinKsud) add("内嵌 LKM")
            if (resolvedKsuinitFile?.isFile == true) add("ksuinit")
            else if (usedBuiltinKsud) add("内嵌 ksuinit")
        }.joinToString(" + ")

        JournalQueue.enqueue(app) {
            it.append(
                "置换步骤 02 分析完成：${spec.displayName} $resolvedVersionName($resolvedVersionCode)，组件=$compSummary，已安装=$alreadyInstalled",
                "SWAP_STEP2_ANALYZED",
            )
        }

        SwapStep2Result(
            apkFile = resolvedApkFile,
            targetVersionName = resolvedVersionName,
            targetVersionCode = resolvedVersionCode,
            kmi = kmi,
            ksudSha256 = resolvedKsudSha,
            hasExplicitLkm = resolvedLkmFile?.isFile == true,
            hasExplicitKsuinit = resolvedKsuinitFile?.isFile == true,
            alreadyInstalled = alreadyInstalled,
            installedDisplay = currentIns.installedDisplay,
            metric1Value = "${spec.displayName} $resolvedVersionName",
            metric2Value = compSummary,
            metric3Value = if (alreadyInstalled) "已安装并验真" else "待推送安装",
            summary = if (alreadyInstalled) "组件已分析 · 管理器已就绪" else "组件已分析 · 等待安装管理器",
            detail = if (alreadyInstalled) {
                "已完成 ${spec.displayName} $resolvedVersionName 组件解包（$compSummary，适配 $kmi），且本机已安装官方签名版本（${currentIns.installedDisplay}）。"
            } else {
                "已完成 ${spec.displayName} $resolvedVersionName 验真与解包（$compSummary，适配 $kmi）。请在弹窗中点击「确认」安装管理器，完成后点击「检查」复核。"
            },
        )
    }

    suspend fun verifyTargetManagerInstalled(
        context: Context,
        spec: ManagerSpec,
        targetVersionCode: Long,
    ): ContinuityApkInstallOutcome = withContext(Dispatchers.IO) {
        val ins = inspectManager(context.applicationContext, spec)
        if (ins.installedPackage == spec.officialPackage &&
            ins.signerTrusted == true &&
            (ins.installedVersionCode ?: -1L) >= targetVersionCode
        ) {
            ContinuityApkInstallOutcome(
                state = ContinuityApkInstallState.VERIFIED_INSTALLED,
                message = "已核实 ${spec.displayName} 官方安装包安装完成（${ins.installedDisplay}）。",
                installedDisplay = ins.installedDisplay,
            )
        } else {
            ContinuityApkInstallOutcome(
                state = ContinuityApkInstallState.USER_CANCELLED,
                message = "当前检测状态：${ins.installedDisplay}，尚未匹配目标官方版本（versionCode ≥ $targetVersionCode）。请点击「确认」完成安装后再点击「检查」。",
                installedDisplay = ins.installedDisplay,
            )
        }
    }

    suspend fun step3ExtractAndAnalyzeTrust(
        context: Context,
        sessionId: String,
        expectedSlot: BootSlot,
        onProgress: (String) -> Unit,
    ): SwapStep3Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = SwapWorkspace.readManifest(app)
            ?: error("缺少置换清单，请先完成前置步骤。")
        check(manifest.sessionId == sessionId) { "置换会话不一致，请重新开始。" }

        val source = RootPartitionSource()
        onProgress("正在申请工作区互斥锁并准备提取 ${expectedSlot.label} 槽分区镜像…")
        acquireExportLock().use {
            SwapWorkspace.ensureDirectoriesIfAbsent(workspace)
            val outdatedDir = SwapWorkspace.outdatedDir(workspace)
            val stagingDir = SwapWorkspace.sessionStagingDir(workspace, "$sessionId-extract")
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            check(stagingDir.mkdirs()) { "无法创建提取暂存目录" }

            try {
                slotPauseReason(expectedSlot, source.currentSlot())?.let { error(it) }
                val candidates = (REQUIRED_OUTDATED_PARTITIONS + OPTIONAL_OUTDATED_PARTITIONS)
                    .map { "$it${expectedSlot.suffix}" }
                val sizes = candidates.mapNotNull { part -> source.sizeOrNull(part)?.let { part to it } }.toMap()
                val missingRequired = REQUIRED_OUTDATED_PARTITIONS
                    .map { "$it${expectedSlot.suffix}" }
                    .filterNot { it in sizes }
                check(missingRequired.isEmpty()) {
                    "当前槽缺少关键分区：${missingRequired.joinToString("、")}，无法继续提取。"
                }
                check(sizes.values.all { it > 0L && it <= 2L * 1024L * 1024L * 1024L }) {
                    "检测到分区容量异常，已停止提取。"
                }
                check(stagingDir.usableSpace >= sizes.values.sum() + 32L * 1024L * 1024L) {
                    "内部存储可用空间不足，无法提取 Outdated 镜像快照。"
                }

                val entries = mutableListOf<SwapImageEntry>()
                var idx = 0
                for ((partition, size) in sizes) {
                    currentCoroutineContext().ensureActive()
                    slotPauseReason(expectedSlot, source.currentSlot())?.let { error(it) }
                    val fileName = partition.removeSuffix(expectedSlot.suffix) + ".img"
                    idx++
                    onProgress("正在提取 $idx/${sizes.size}：$partition → SwapFile/Outdated/$fileName")

                    val pending = File(stagingDir, fileName)
                    val digest = MessageDigest.getInstance("SHA-256")
                    FileOutputStream(pending).use { out ->
                        val dos = DigestOutputStream(out, digest)
                        source.copy(partition, dos)
                        dos.flush()
                        out.fd.sync()
                    }
                    check(pending.length() == size) {
                        "$partition 提取长度不完整（期望 $size B，实际 ${pending.length()} B）"
                    }
                    val expectedSha = digest.digest().joinToString("") { "%02x".format(it) }
                    val readBack = sha256Of(pending)
                    check(readBack == expectedSha) { "$fileName 回读 SHA-256 校验失败" }

                    entries += SwapImageEntry(
                        partition = partition,
                        fileName = fileName,
                        size = size,
                        sha256 = expectedSha,
                    )
                }

                currentCoroutineContext().ensureActive()
                onProgress("镜像回读一致，正在原子发布至 SwapFile/Outdated…")
                val keptNames = entries.map { it.fileName }.toSet()
                outdatedDir.listFiles()?.forEach { old ->
                    if (old.isFile && old.name.endsWith(".img") && old.name !in keptNames) {
                        old.delete()
                    }
                }
                entries.forEach { item ->
                    val src = File(stagingDir, item.fileName)
                    val dst = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OUTDATED_DIR}/${item.fileName}")
                    SwapWorkspace.publishAtomically(src, dst)
                }

                onProgress("正在分析 abl / vbmeta 信任链与 init_boot 描述符位置…")
                val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
                val keyBlob = AvbResign.pubBlob(key)
                val keySha1 = AvbResign.sha1Hex(keyBlob)
                val bundledAblSha256 = runCatching {
                    app.assets.open("abl/abl_259_aosp.img").use { stream -> sha256Of(stream) }
                }.getOrNull()

                val trust = AospTrustProbe.evaluate(
                    factoryDir = outdatedDir,
                    expectedTestkeySha1 = keySha1,
                    expectedPublicKeyBlob = keyBlob,
                    bundledAospAblSha256 = bundledAblSha256,
                    requireAblCheck = true,
                )
                check(trust.isSingleStage) {
                    "设备信任链核验未确认 AOSP testkey（${trust.reason}）。置换构建要求当前设备已信任 AOSP 签名链，请先确认环境后再操作。"
                }
                val parentPartition = trust.initBootHashOwner
                check(parentPartition == "vbmeta" || parentPartition == "vbmeta_system") {
                    "未能识别有效的 init_boot 描述符归属父分区：$parentPartition"
                }

                val updatedManifest = manifest.copy(
                    outdatedImages = entries,
                    parentVbmetaPartition = parentPartition,
                    initBootHasFooter = trust.initBootHasFooter,
                    ablStatus = trust.ablStatus,
                    vbmetaKeySha1 = trust.vbmetaKeySha1,
                )
                SwapWorkspace.writeManifest(app, updatedManifest)

                val topo = if (trust.initBootHasFooter) "AVB 尾部" else "无尾部（A17）"
                val detail = "已提取 ${entries.size} 个镜像至 SwapFile/Outdated 并回读验真；确认当前 ABL 与 vbmeta 完整信任 AOSP testkey（${trust.vbmetaKeySha1.take(12)}），init_boot 描述符位于 $parentPartition（$topo）。"
                JournalQueue.enqueue(app) {
                    it.append("置换步骤 03 完成：提取 ${entries.size} 镜像至 Outdated，AOSP 信任链通过，父分区=$parentPartition($topo)", "SWAP_STEP3_OK")
                }

                SwapStep3Result(
                    slot = expectedSlot,
                    images = entries,
                    parentPartition = parentPartition,
                    initBootHasFooter = trust.initBootHasFooter,
                    ablStatus = trust.ablStatus,
                    vbmetaKeySha1 = trust.vbmetaKeySha1,
                    metric1Value = "AOSP 已确认",
                    metric2Value = parentPartition,
                    metric3Value = "${entries.size} 镜像 · $topo",
                    summary = "AOSP 信任链通过 · 归属 $parentPartition",
                    detail = detail,
                )
            } finally {
                stagingDir.deleteRecursively()
            }
        }
    }

    suspend fun step4OverwritePatch(
        context: Context,
        sessionId: String,
        request: SwitchyardLaunchRequest,
        onProgress: (String) -> Unit,
    ): SwapStep4Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = SwapWorkspace.readManifest(app)
            ?: error("缺少置换清单，请先完成前置步骤。")
        check(manifest.sessionId == sessionId) { "置换会话不一致，请重新开始。" }

        val parentPartition = manifest.parentVbmetaPartition.takeIf { it == "vbmeta" || it == "vbmeta_system" }
            ?: error("缺少步骤 03 判定的 init_boot 归属父分区，请重新执行步骤 03。")
        val parentFileName = FinalProductCheck.parentVbmetaFileName(parentPartition)

        val outdatedInitBoot = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OUTDATED_DIR}/init_boot.img")
        val outdatedParent = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OUTDATED_DIR}/$parentFileName")
        check(outdatedInitBoot.isFile && outdatedInitBoot.length() > 0L) { "缺少 SwapFile/Outdated/init_boot.img" }
        check(outdatedParent.isFile && outdatedParent.length() > 0L) { "缺少 SwapFile/Outdated/$parentFileName" }

        val expectedInitSha = manifest.outdatedImages.firstOrNull { it.fileName == "init_boot.img" }?.sha256
        val actualOutdatedInitSha = sha256Of(outdatedInitBoot)
        if (!expectedInitSha.isNullOrBlank()) {
            check(actualOutdatedInitSha == expectedInitSha) {
                "SwapFile/Outdated/init_boot.img 摘要与提取清单不一致，已中止覆写修补。"
            }
        }

        val ksudFile = File(manifest.targetKsudPath)
        check(ksudFile.isFile && KsudLocator.isValidElf64LittleEndian(ksudFile)) {
            "缺少步骤 02 解包的目标管理器 ksud，请重新执行步骤 02。"
        }
        if (manifest.targetKsudSha256.length == 64) {
            check(sha256Of(ksudFile) == manifest.targetKsudSha256) {
                "目标管理器 ksud 摘要已变化，已拒绝执行修补。"
            }
        }
        val lkmFile = manifest.targetLkmPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val ksuinitFile = manifest.targetKsuinitPath.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isFile }
        val kmi = manifest.kmi.ifBlank { detectDeviceKmiQuick().orEmpty() }
        val spec = request.target.spec

        onProgress("正在使用 ${spec.displayName} ${manifest.targetVersionName} 覆写修补 Outdated/init_boot.img…")
        val stagingDir = SwapWorkspace.sessionStagingDir(workspace, "$sessionId-patch")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        check(stagingDir.mkdirs()) { "无法创建覆写暂存目录" }

        try {
            val res = runTargetPatch(
                app = app,
                targetKsud = ksudFile,
                srcInitBoot = outdatedInitBoot,
                outDir = stagingDir,
                kmi = kmi,
                lkmFile = lkmFile,
                ksuinitFile = ksuinitFile,
                spec = spec,
            )
            check(res.ok()) {
                "${spec.displayName} ksud 覆写修补失败（exit=${res.code}）：${res.output.takeLast(320)}"
            }

            currentCoroutineContext().ensureActive()
            onProgress("正在核验覆写修补产物并复制 $parentFileName 至 SwapFile/Overwrite…")
            val produced = stagingDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".img") }
                ?.maxWithOrNull(compareBy({ it.lastModified() }, { it.length() }))
                ?: error("ksud 未产出修补后的 init_boot 镜像。")
            check(produced.length() > 0L) { "覆写修补产物为空文件。" }
            check(produced.length() <= outdatedInitBoot.length()) {
                "覆写修补后的 init_boot.img（${produced.length()} B）超过当前分区容量（${outdatedInitBoot.length()} B）。"
            }
            val patchedSha = sha256Of(produced)
            check(patchedSha != actualOutdatedInitSha) {
                "覆写修补产物与 Outdated/init_boot.img 完全相同，补丁未生效，已中止。"
            }

            val overwriteDir = SwapWorkspace.overwriteDir(workspace)
            SwapWorkspace.removeObsoleteParent(overwriteDir, parentPartition)
            val dstInit = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OVERWRITE_DIR}/init_boot.img")
            SwapWorkspace.publishAtomically(produced, dstInit)
            check(sha256Of(dstInit) == patchedSha) { "SwapFile/Overwrite/init_boot.img 发布后回读 SHA-256 不一致。" }

            // 原子复制 Outdated 下的归属父 vbmeta 镜像至 Overwrite
            val parentCopyTmp = File(stagingDir, parentFileName)
            copyStream(outdatedParent, parentCopyTmp)
            val expectedParentSha = sha256Of(outdatedParent)
            val dstParent = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OVERWRITE_DIR}/$parentFileName")
            SwapWorkspace.publishAtomically(parentCopyTmp, dstParent)
            val actualParentSha = sha256Of(dstParent)
            check(actualParentSha == expectedParentSha) { "SwapFile/Overwrite/$parentFileName 复制后回读 SHA-256 不一致。" }

            val updatedManifest = manifest.copy(
                overwriteInitBootSha256 = patchedSha,
                overwriteInitBootBytes = dstInit.length(),
                overwriteParentFileName = parentFileName,
                overwriteParentSha256 = actualParentSha,
            )
            SwapWorkspace.writeManifest(app, updatedManifest)

            val detail = "已用 ${spec.displayName} ${manifest.targetVersionName} 覆写修补 init_boot.img（${dstInit.length() / 1024} KB，SHA-256 ${patchedSha.take(12)}…），并同步复制 $parentFileName 至 SwapFile/Overwrite。"
            JournalQueue.enqueue(app) {
                it.append("置换步骤 04 完成：Overwrite/init_boot.img + $parentFileName 已就绪", "SWAP_STEP4_OK")
            }

            SwapStep4Result(
                kmi = kmi,
                initBootBytes = dstInit.length(),
                initBootSha256 = patchedSha,
                parentFileName = parentFileName,
                parentSha256 = actualParentSha,
                metric1Value = "${dstInit.length() / 1024} KB",
                metric2Value = parentFileName,
                metric3Value = patchedSha.take(12),
                summary = "Overwrite 双文件已就绪",
                detail = detail,
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    suspend fun step5NonChainedResign(
        context: Context,
        sessionId: String,
        onProgress: (String) -> Unit,
    ): SwapStep5Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = SwapWorkspace.readManifest(app)
            ?: error("缺少置换清单，请先完成前置步骤。")
        check(manifest.sessionId == sessionId) { "置换会话不一致，请重新开始。" }

        val parentPartition = manifest.parentVbmetaPartition.takeIf { it == "vbmeta" || it == "vbmeta_system" }
            ?: error("缺少归属父分区标识，请重新执行步骤 03。")
        val parentFileName = FinalProductCheck.parentVbmetaFileName(parentPartition)

        val outdatedInitBoot = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OUTDATED_DIR}/init_boot.img")
        val outdatedMainVbmeta = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OUTDATED_DIR}/vbmeta.img")
        val overwriteInitBoot = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OVERWRITE_DIR}/init_boot.img")
        val overwriteParent = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.OVERWRITE_DIR}/$parentFileName")

        check(outdatedInitBoot.isFile && outdatedInitBoot.length() > 0L) { "缺少 SwapFile/Outdated/init_boot.img" }
        check(overwriteInitBoot.isFile && overwriteInitBoot.length() > 0L) { "缺少 SwapFile/Overwrite/init_boot.img" }
        check(overwriteParent.isFile && overwriteParent.length() > 0L) { "缺少 SwapFile/Overwrite/$parentFileName" }

        if (manifest.overwriteInitBootSha256.length == 64) {
            check(sha256Of(overwriteInitBoot) == manifest.overwriteInitBootSha256) {
                "SwapFile/Overwrite/init_boot.img 摘要与清单不一致，请重新执行步骤 04。"
            }
        }
        if (manifest.overwriteParentSha256.length == 64) {
            check(sha256Of(overwriteParent) == manifest.overwriteParentSha256) {
                "SwapFile/Overwrite/$parentFileName 摘要与清单不一致，请重新执行步骤 04。"
            }
        }

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val keySha1 = AvbResign.sha1Hex(keyBlob)

        if (parentPartition == "vbmeta_system") {
            val sysChains = AvbTool.descriptors(outdatedMainVbmeta).filter { it.tag == 4 && it.partitionName == "vbmeta_system" }
            check(sysChains.size == 1 && MessageDigest.isEqual(sysChains.single().publicKey, keyBlob)) {
                "顶层 vbmeta 中 CHAIN(vbmeta_system) 公钥与内置 testkey 不一致，无法安全重签 vbmeta_system。"
            }
        }

        onProgress("正在对 Overwrite 内镜像执行非链式 AVB 重签并更新 init_boot 元数据…")
        val stagingDir = SwapWorkspace.sessionStagingDir(workspace, "$sessionId-resign")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        check(stagingDir.mkdirs()) { "无法创建重签暂存目录" }

        try {
            val outdatedHasFooter = AvbTool.readFooter(outdatedInitBoot) != null
            val overwriteHasFooter = AvbTool.readFooter(overwriteInitBoot) != null
            val preserveFooterless = !outdatedHasFooter && !overwriteHasFooter

            val parentDescsBefore = AvbTool.descriptors(overwriteParent)
            val origInitDesc = parentDescsBefore.firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
                ?: error("Overwrite/$parentFileName 缺少原始 HASH(init_boot) 描述符。")

            val stagedInitBoot = File(stagingDir, "init_boot.img")
            val overrideInitDescs: List<AvbTool.Desc>

            if (preserveFooterless) {
                val alignedLen = AvbTool.prepareFooterlessImage(overwriteInitBoot, stagedInitBoot, outdatedInitBoot.length())
                val hashAlg = origInitDesc.hashAlgorithm.ifBlank { "sha256" }
                val salt = if (origInitDesc.salt.isNotEmpty()) origInitDesc.salt else ByteArray(32).also { SecureRandom().nextBytes(it) }
                val newDigest = AvbTool.streamDigest(stagedInitBoot, alignedLen, hashAlg, salt)
                val newRaw = AvbTool.encodeHashDescriptor("init_boot", alignedLen, hashAlg, salt, newDigest)
                overrideInitDescs = listOf(
                    AvbTool.Desc().apply {
                        tag = 2
                        raw = newRaw
                        partitionName = "init_boot"
                        imageSize = alignedLen
                        this.salt = salt
                        digest = newDigest
                        hashAlgorithm = hashAlg
                    },
                )
            } else {
                copyStream(overwriteInitBoot, stagedInitBoot)
                val initHdr = readAvbHeader(overwriteInitBoot) ?: readAvbHeader(outdatedInitBoot)
                    ?: error("init_boot.img 缺少 AVB 头部结构，无法重建尾部。")
                val initSalt = AvbTool.descriptors(overwriteInitBoot)
                    .firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
                    ?.salt?.takeIf { it.isNotEmpty() }
                    ?: origInitDesc.salt.takeIf { it.isNotEmpty() }
                    ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
                val initProps = AvbTool.descriptors(overwriteInitBoot).filter { it.tag == 0 }.map { it.raw }
                AvbTool.addHashFooter(
                    stagedInitBoot,
                    outdatedInitBoot.length(),
                    "init_boot",
                    initHdr.algo,
                    key,
                    initHdr.rollback,
                    initSalt,
                    initProps,
                )
                overrideInitDescs = AvbTool.descriptors(stagedInitBoot).filter { it.tag == 2 && it.partitionName == "init_boot" }
            }

            currentCoroutineContext().ensureActive()
            onProgress("正在无损重拼并签名 $parentFileName…")
            val parentHdr = readAvbHeader(overwriteParent) ?: error("Overwrite/$parentFileName 不是有效的 AVB 镜像。")
            val minPadSize = overwriteParent.length().coerceIn(AvbTool.BLOCK.toLong(), 1024L * 1024L).toInt()
            val rebuiltParentBlob = AvbTool.buildVbmetaMergingDescriptors(
                baseVbmeta = overwriteParent,
                overrideDescriptors = overrideInitDescs,
                key = key,
                algId = parentHdr.algo,
                rollbackIndex = parentHdr.rollback,
                flags = parentHdr.flags,
                rollbackIndexLocation = parentHdr.rollbackIndexLocation,
                requiredMinor = parentHdr.requiredMinor,
                minPaddedSize = minPadSize,
            )
            val stagedParent = File(stagingDir, parentFileName)
            AvbTool.writeFile(stagedParent, rebuiltParentBlob)

            currentCoroutineContext().ensureActive()
            onProgress("正在执行最终产物双镜像交叉验签并输出至 SwapFile/Product…")
            check(AvbResign.verify(stagedParent)) { "重签后的 $parentFileName 验签未通过。" }
            val describedLen = FinalProductCheck.verifyPair(stagedParent, stagedInitBoot, keySha1)
            check(describedLen > 0L) { "init_boot 描述长度异常。" }

            val initFinalSha = sha256Of(stagedInitBoot)
            val parentFinalSha = sha256Of(stagedParent)

            val productDir = SwapWorkspace.productDir(workspace)
            SwapWorkspace.removeObsoleteParent(productDir, parentPartition)
            val finalInitOut = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.PRODUCT_DIR}/init_boot.img")
            val finalParentOut = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.PRODUCT_DIR}/$parentFileName")
            SwapWorkspace.publishAtomically(stagedInitBoot, finalInitOut)
            SwapWorkspace.publishAtomically(stagedParent, finalParentOut)

            check(sha256Of(finalInitOut) == initFinalSha && sha256Of(finalParentOut) == parentFinalSha) {
                "SwapFile/Product 发布后回读 SHA-256 不一致。"
            }

            val productEntries = listOf(
                SwapImageEntry("init_boot", "init_boot.img", finalInitOut.length(), initFinalSha),
                SwapImageEntry(parentPartition, parentFileName, finalParentOut.length(), parentFinalSha),
            )
            val updatedManifest = manifest.copy(
                initBootHasFooter = !preserveFooterless,
                productImages = productEntries,
            )
            SwapWorkspace.writeManifest(app, updatedManifest)

            val topo = if (preserveFooterless) "无尾部（A17）" else "AVB 尾部"
            val detail = "已完成非链式 AVB 重签并更新 init_boot 元数据（$topo），最终产物 init_boot.img 与 $parentFileName 已通过交叉验签并输出至 SwapFile/Product。"
            JournalQueue.enqueue(app) {
                it.append("置换步骤 05 完成：Product/init_boot.img + $parentFileName 交叉验签通过", "SWAP_STEP5_OK")
            }

            SwapStep5Result(
                parentPartition = parentPartition,
                parentFileName = parentFileName,
                initBootHasFooter = !preserveFooterless,
                productImages = productEntries,
                metric1Value = "非链式重签通过",
                metric2Value = parentFileName,
                metric3Value = topo,
                summary = "Product 最终产物已验真",
                detail = detail,
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    suspend fun step6FlashAndPrepareReboot(
        context: Context,
        sessionId: String,
        expectedSlot: BootSlot,
        request: SwitchyardLaunchRequest,
        onProgress: (String) -> Unit,
    ): SwapStep6Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = SwapWorkspace.readManifest(app)
            ?: error("缺少置换清单，无法执行刷入。")
        check(manifest.sessionId == sessionId) { "置换清单会话不匹配，请重新执行前置步骤。" }
        check(manifest.slot.equals(expectedSlot.label, ignoreCase = true)) {
            "清单固定槽位（${manifest.slot}）与当前预期槽位（${expectedSlot.label}）不一致，已拒绝写入。"
        }

        val productDir = SwapWorkspace.productDir(workspace)
        check(productDir.isDirectory) { "SwapFile/Product 目录不存在，请先完成步骤 05。" }

        onProgress("正在申请互斥锁并执行写前槽位与 Product 交叉验签…")
        acquireExportLock().use {
            val currentSlot = readRunningSlot().slot ?: error("无法确认当前活动运行槽，已停止写入。")
            slotPauseReason(expectedSlot, currentSlot)?.let { error(it) }

            val parentPartition = manifest.parentVbmetaPartition.takeIf { it == "vbmeta" || it == "vbmeta_system" }
                ?: error("缺少归属父分区标识，请重新执行步骤 03/05。")
            val parentFileName = FinalProductCheck.parentVbmetaFileName(parentPartition)
            val hasMain = File(productDir, "vbmeta.img").isFile
            val hasSys = File(productDir, "vbmeta_system.img").isFile
            check(!(hasMain && hasSys)) {
                "SwapFile/Product 同时存在 vbmeta.img 与 vbmeta_system.img，存在混刷风险，已停止写入。"
            }

            val initBootFile = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.PRODUCT_DIR}/init_boot.img")
            val parentFile = SwapWorkspace.resolveInsideSwap(workspace, "${SwapWorkspace.PRODUCT_DIR}/$parentFileName")
            check(initBootFile.isFile && initBootFile.length() > 0L) { "Product 缺少 init_boot.img" }
            check(parentFile.isFile && parentFile.length() > 0L) { "Product 缺少 $parentFileName" }

            val expectedMap = manifest.productImages.associate { it.fileName to it.sha256 }
            val initSha = sha256Of(initBootFile)
            val parentSha = sha256Of(parentFile)
            check(expectedMap["init_boot.img"] == initSha && expectedMap[parentFileName] == parentSha) {
                "Product 文件摘要与置换清单不一致，已停止写入。"
            }

            val key = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
            val expectedKeySha1 = AvbResign.sha1Hex(AvbResign.pubBlob(key))
            FinalProductCheck.verifyPair(parentFile, initBootFile, expectedKeySha1)

            val initHasFooter = AvbTool.readFooter(initBootFile) != null
            val targets = listOf(
                SwapFlashTarget("init_boot", initBootFile, FinalProductCheck.node("init_boot.img", currentSlot.suffix), initSha, requireExactSize = initHasFooter),
                SwapFlashTarget(parentPartition, parentFile, FinalProductCheck.node(parentFileName, currentSlot.suffix), parentSha, requireExactSize = false),
            )

            val verifiedTargets = targets.map { t ->
                PartitionGuard.requirePower(app, t.partition)
                val cap = SuShell.run("blockdev --getsize64 ${t.node}").trim().toLongOrNull()
                    ?: error("${t.partition} 分区节点不可读（${t.node}）")
                if (t.requireExactSize) {
                    check(t.file.length() == cap) {
                        "${t.file.name} 长度（${t.file.length()} B）与分区容量（$cap B）不一致，AVB 尾部将错位，已停止。"
                    }
                } else {
                    check(t.file.length() <= cap) {
                        "${t.file.name} 长度（${t.file.length()} B）超出分区容量（$cap B），已停止。"
                    }
                }
                t.copy(capacity = cap)
            }

            val records = JSONArray()
            verifiedTargets.forEach { target ->
                currentCoroutineContext().ensureActive()
                PartitionGuard.requirePower(app, target.partition)
                onProgress("正在写入 ${target.partition}（${currentSlot.label} 槽）…")
                val tailZeroed = PartitionGuard.zeroTail(target.node, target.file.length(), target.capacity)
                SuShell.orThrow("dd if=${target.file.absolutePath} of=${target.node} bs=1048576 conv=fsync")
                onProgress("正在回读校验 ${target.partition} 分区 SHA-256…")
                val readBack = SuShell.run("head -c ${target.file.length()} ${target.node} | sha256sum")
                    .substringBefore(' ').trim()
                check(readBack.equals(target.sha256, ignoreCase = true)) {
                    "${target.partition} 写后回读不一致（期望 ${target.sha256.take(16)}，实际 ${readBack.take(16)}），已停止！"
                }
                records.put(
                    JSONObject()
                        .put("partition", target.partition)
                        .put("node", target.node)
                        .put("file", "${SwapWorkspace.SWAP_DIR}/${SwapWorkspace.PRODUCT_DIR}/${target.file.name}")
                        .put("bytes", target.file.length())
                        .put("partition_bytes", target.capacity)
                        .put("sha256", target.sha256)
                        .put("tail_zeroed_bytes", tailZeroed)
                        .put("readback_verified", true),
                )
            }

            onProgress("双镜像刷入与回读校验一致，正在登记置换写入报告…")
            val reportDir = File(workspace, "报告")
            val reportFile = File(reportDir, SwapWorkspace.WRITE_REPORT_NAME)
            var reportRecorded = false
            var reportError: String? = null
            try {
                check(reportDir.isDirectory || reportDir.mkdirs()) { "无法创建报告目录" }
                val reportJson = JSONObject()
                    .put("format", "dashroot-swap-write-v1")
                    .put("session_id", sessionId)
                    .put("created_at_ms", System.currentTimeMillis())
                    .put("slot", currentSlot.label)
                    .put("slot_suffix", currentSlot.suffix)
                    .put("from_manager_id", request.env.activeSpec.id)
                    .put("target_manager_id", request.target.spec.id)
                    .put("target_version", manifest.targetVersionName.ifBlank { request.target.versionShort })
                    .put("target_version_code", manifest.targetVersionCode)
                    .put("parent_vbmeta_partition", parentPartition)
                    .put("images", records)
                val tmp = File(reportDir, ".${SwapWorkspace.WRITE_REPORT_NAME}.tmp")
                FileOutputStream(tmp).use { out ->
                    out.write(reportJson.toString(2).toByteArray(Charsets.UTF_8))
                    out.fd.sync()
                }
                SwapWorkspace.publishAtomically(tmp, reportFile)
                reportRecorded = true
            } catch (err: Exception) {
                reportRecorded = false
                reportError = err.message ?: "报告落盘异常"
            }

            runCatching {
                SwapWorkspace.writeManifest(
                    app,
                    manifest.copy(
                        writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
                        imagesFlashed = true,
                    ),
                )
            }

            // 复用统一重启后闭环验收机制
            ContinuityRebootGate.markPending(
                context = app,
                sessionId = sessionId,
                slot = currentSlot,
                spec = request.target.spec,
                fromVersion = "${request.env.activeSpec.displayName} ${request.env.activeVersionShort}",
                toVersion = manifest.targetVersionName.ifBlank { request.target.versionShort },
                targetVersionCode = manifest.targetVersionCode.takeIf { it > 0L } ?: (request.target.versionCode ?: -1L),
                parentPartition = parentPartition,
                writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
            )

            val detail = if (reportRecorded) {
                "已将 SwapFile/Product 中的 init_boot 与 $parentPartition 顺序刷入 ${currentSlot.label} 槽并通过整分区回读校验。请前往重启设备以激活 ${request.target.spec.displayName}。"
            } else {
                "双镜像已刷入 ${currentSlot.label} 槽并通过回读校验，但写入报告落盘失败（$reportError）。请前往重启设备以激活 ${request.target.spec.displayName}。"
            }
            JournalQueue.enqueue(app) {
                it.append(
                    "置换步骤 06 刷入完成：${currentSlot.label} 槽(init_boot + $parentPartition) -> ${request.target.spec.displayName}",
                    "SWAP_STEP6_FLASH_OK",
                )
            }

            SwapStep6Result(
                slot = currentSlot,
                parentPartition = parentPartition,
                reportRecorded = reportRecorded,
                reportError = reportError,
                writeReportPath = if (reportRecorded) reportFile.absolutePath else "",
                metric1Value = "${currentSlot.label} 槽已写入",
                metric2Value = "init_boot + $parentPartition",
                metric3Value = "回读 SHA-256 一致",
                summary = "刷入与回读校验通过 · 等待重启",
                detail = detail,
            )
        }
    }

    private data class SwapFlashTarget(
        val partition: String,
        val file: File,
        val node: String,
        val sha256: String,
        val requireExactSize: Boolean,
        val capacity: Long = 0L,
    )

    private data class BuiltinComponents(
        val apkFile: File,
        val ksudFile: File,
        val ksudSha256: String,
        val lkmFile: File?,
        val ksuinitFile: File?,
    )

    private fun resolveBuiltinManagerComponents(
        app: Context,
        spec: ManagerSpec,
        targetCode: Long,
        kmi: String,
    ): BuiltinComponents {
        val assetPath = requireNotNull(spec.builtinApkAsset) { "内置管理器 APK 资产路径缺失" }
        val cacheDir = File(app.filesDir, "manager_verified/builtin")
        check(cacheDir.isDirectory || cacheDir.mkdirs()) { "无法创建内置缓存目录" }
        val apkFile = File(cacheDir, "${spec.id}-$targetCode.apk")
        val expectedAssetSha = app.assets.open(assetPath).use { sha256Of(it) }
        val reuse = apkFile.isFile &&
            apkFile.length() > 0L &&
            sha256Of(apkFile) == expectedAssetSha &&
            ApkIdentityVerifier.verify(app, apkFile, spec, targetCode)
        if (!reuse) {
            val tmp = File(cacheDir, ".${spec.id}-$targetCode.apk.tmp")
            try {
                app.assets.open(assetPath).use { input ->
                    FileOutputStream(tmp).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                        out.fd.sync()
                    }
                }
                check(sha256Of(tmp) == expectedAssetSha) { "内置管理器 APK 解包摘要不一致" }
                check(ApkIdentityVerifier.verify(app, tmp, spec, targetCode)) { "内置管理器官方签名或版本校验失败" }
                if (apkFile.exists()) apkFile.delete()
                check(tmp.renameTo(apkFile)) { "发布内置同源 APK 失败" }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }

        val extractDir = File(app.filesDir, "swap-extract/${spec.id}-$targetCode-builtin")
        val extracted = runCatching {
            KsuPackageExtractor.extractFromApk(apkFile, extractDir, spec.cliNaming)
        }.getOrNull()
        val bundledKsud = (AndroidKsudLocator.locate(app, spec, KsudPolicy.BUNDLED_ONLY, allowPrAndCustomSigner = true) as? KsudResolution.Found)?.located
        val ksudFile = bundledKsud?.file?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
            ?: extracted?.ksudFile?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
            ?: error("内置 ${spec.displayName} 缺少可用同源 ksud")
        val ksudSha = bundledKsud?.sha256?.takeIf { it.length == 64 }
            ?: extracted?.ksudSha256?.takeIf { it.length == 64 }
            ?: sha256Of(ksudFile)

        return BuiltinComponents(
            apkFile = apkFile,
            ksudFile = ksudFile,
            ksudSha256 = ksudSha,
            lkmFile = extracted?.lkmFilesByKmi?.get(kmi)?.takeIf { it.isFile },
            ksuinitFile = extracted?.ksuinitFile?.takeIf { it.isFile },
        )
    }

    private class ExecResult(val code: Int, val output: String, val execDenied: Boolean) {
        fun ok(): Boolean = code == 0 && !execDenied
    }

    private fun runTargetPatch(
        app: Context,
        targetKsud: File,
        srcInitBoot: File,
        outDir: File,
        kmi: String,
        lkmFile: File?,
        ksuinitFile: File?,
        spec: ManagerSpec,
    ): ExecResult {
        targetKsud.setReadable(true, false)
        targetKsud.setExecutable(true, false)
        val needsRemoteInit = spec.updateSpec?.ksuinitAssetName != null
        val argv = buildKsudArgs(targetKsud, srcInitBoot, outDir, kmi, lkmFile, ksuinitFile, needsRemoteInit)
        var res = execProcess(argv, 240_000L)
        if (res.execDenied) {
            res = execProcess(listOf("su", "-c", argv.joinToString(" ") { shellQuote(it) }), 240_000L)
        }
        if (res.execDenied && lkmFile != null) {
            val bundled = (AndroidKsudLocator.locate(app, spec, KsudPolicy.BUNDLED_ONLY, allowPrAndCustomSigner = true) as? KsudResolution.Found)?.located?.file
            if (bundled != null && bundled.isFile) {
                val hostArgv = buildKsudArgs(bundled, srcInitBoot, outDir, kmi, lkmFile, ksuinitFile, needsRemoteInit)
                res = execProcess(hostArgv, 240_000L)
            }
        }
        // 跨分支切回兜底：若 Outdated/init_boot.img 含异构分支的 ramdisk 补丁导致直接 boot-patch 失败，
        // 在隔离临时目录内先对副本尝试 boot-restore 剥离旧补丁，再执行目标 boot-patch（绝不修改 Outdated 原文件）。
        if (!res.ok()) {
            val restoreDir = File(outDir, ".restore-tmp")
            if (restoreDir.exists()) restoreDir.deleteRecursively()
            if (restoreDir.mkdirs()) {
                try {
                    val copySrc = File(restoreDir, "init_boot.img")
                    copyStream(srcInitBoot, copySrc)
                    val restoreArgv = listOf(targetKsud.absolutePath, "boot-restore", "-b", copySrc.absolutePath)
                    var restoreRes = execProcess(restoreArgv, 120_000L)
                    if (restoreRes.execDenied) {
                        restoreRes = execProcess(
                            listOf("su", "-c", restoreArgv.joinToString(" ") { shellQuote(it) }),
                            120_000L,
                        )
                    }
                    val restoredImg = restoreDir.listFiles()
                        ?.filter { it.isFile && it.name.endsWith(".img") && it.name != copySrc.name }
                        ?.maxByOrNull { it.lastModified() }
                        ?: copySrc.takeIf { restoreRes.ok() && it.length() > 0L }
                    if (restoreRes.ok() && restoredImg != null && restoredImg.isFile && restoredImg.length() > 0L) {
                        outDir.listFiles()?.forEach { f ->
                            if (f.isFile && f.name.endsWith(".img")) f.delete()
                        }
                        val retryArgv = buildKsudArgs(targetKsud, restoredImg, outDir, kmi, lkmFile, ksuinitFile, needsRemoteInit)
                        var retryRes = execProcess(retryArgv, 240_000L)
                        if (retryRes.execDenied) {
                            retryRes = execProcess(
                                listOf("su", "-c", retryArgv.joinToString(" ") { shellQuote(it) }),
                                240_000L,
                            )
                        }
                        if (retryRes.ok()) {
                            res = retryRes
                        }
                    }
                } finally {
                    restoreDir.deleteRecursively()
                }
            }
        }
        return res
    }

    private fun buildKsudArgs(
        ksud: File,
        src: File,
        outDir: File,
        kmi: String,
        lkmFile: File?,
        ksuinitFile: File?,
        needsRemoteInit: Boolean,
    ): List<String> = SwapTargetComponentPolicy.buildPatchArgs(
        ksudPath = ksud.absolutePath,
        srcPath = src.absolutePath,
        outDirPath = outDir.absolutePath,
        kmi = kmi,
        lkmPath = lkmFile?.absolutePath,
        ksuinitPath = ksuinitFile?.absolutePath,
        needsRemoteInit = needsRemoteInit,
    )

    private fun execProcess(argv: List<String>, timeoutMs: Long): ExecResult {
        var proc: Process? = null
        val buf = StringBuilder()
        return try {
            proc = ProcessBuilder(argv).redirectErrorStream(true).directory(File("/")).start()
            val running = proc
            val reader = Thread {
                runCatching {
                    running.inputStream.bufferedReader().use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            synchronized(buf) { buf.append(line).append('\n') }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = running.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                running.destroyForcibly()
                reader.join(500)
                return ExecResult(-1, "ksud 执行超时(${timeoutMs / 1000}s)", false)
            }
            reader.join(1000)
            val out = synchronized(buf) { buf.toString() }
            val denied = running.exitValue() == 126 || out.contains("Permission denied", ignoreCase = true)
            ExecResult(running.exitValue(), out, denied)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val denied = msg.contains("Permission denied", ignoreCase = true) || msg.contains("error=13")
            ExecResult(-1, msg, denied)
        } finally {
            proc?.destroy()
        }
    }

    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\"'\"'") + "'"

    private fun readAvbHeader(file: File): AvbResign.Hdr? = runCatching {
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return@runCatching null
            AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
        }
    }.getOrNull()

    private fun copyStream(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { out ->
                input.copyTo(out, bufferSize = 1 shl 20)
                out.fd.sync()
            }
        }
    }
}
