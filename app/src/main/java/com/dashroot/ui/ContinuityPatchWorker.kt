package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

internal data class ContinuityPatchResult(
    val kmi: String,
    val outputFile: File,
    val outputBytes: Long,
    val outputSha256: String,
    val cloudKsudSha256: String,
    val bundleApkFile: File,
    val summary: String,
    val detail: String,
)

/**
 * 续态构建步骤 03：修补引导镜像
 * - 强制绑定目标版本同源 cloud-ksud 与目标 KMI 对应 LKM / ksuinit（严禁误用旧版已装管理器 ksud）；
 * - 读取 UpdateImage/InitialImage/init_boot.img，经 .staging 事务化发布至 UpdateImage/UpdatedImage/init_boot.img。
 */
internal object ContinuityPatchWorker {

    suspend fun patch(
        context: Context,
        sessionId: String,
        request: ContinuityLaunchRequest,
        onProgress: (Float, Int, String) -> Unit,
    ): ContinuityPatchResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val manifest = ContinuityWorkspace.readManifest(workspace)
            ?: error("缺少续态清单（update-manifest.json），请先完成提取设备镜像步骤。")
        check(manifest.sessionId == sessionId) { "续态工作区清单会话与当前流程不一致，请重新提取镜像。" }

        val targetCode = request.targetVersionCode
            ?: error("缺少目标版本码，无法核对目标同源修补组件。")
        val initialInitBoot = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/init_boot.img")
        val initialBoot = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/boot.img")
        check(initialInitBoot.isFile && initialInitBoot.length() > 0L) {
            "UpdateImage/InitialImage/init_boot.img 不存在，请先完成步骤 02。"
        }
        val expectedInitialSha = manifest.initialImages.firstOrNull { it.fileName == "init_boot.img" }?.sha256
        val actualInitialSha = sha256Of(initialInitBoot)
        if (!expectedInitialSha.isNullOrBlank()) {
            check(actualInitialSha == expectedInitialSha) {
                "InitialImage/init_boot.img 摘要与提取清单不一致，已停止修补。"
            }
        }

        // 1) 识别设备 KMI
        onProgress(0.08f, 0, "正在识别设备 KMI 并核验目标版本云端同源组件…")
        val kmi = detectKmi(initialBoot)
        check(kmi.isNotBlank()) { "无法识别设备 KMI（如 android15-6.6），无法匹配目标版本同源 LKM。" }

        // 2) 强制获取目标版本同源组件（绝不回退旧版已装管理器 ksud）：
        //    - 优先复用本地已验真云端包；
        //    - 若目标版本恰好等于应用内置正式版（如内置 KernelSU v3.3.2 / 32767），走零网络内置快路径直接本地验真解包；
        //    - 其余高于内置的新版本走多镜像云端拉取，并实时回传下载进度至 UI。
        var bundle = ManagerUpdateRepository.findVerifiedBundle(
            context = app,
            kind = request.spec.kind,
            expectedVersionCode = targetCode,
        )
        val cloudReady = bundle != null &&
            bundle.release.versionCode == targetCode &&
            bundle.extractedKsudFile?.isFile == true &&
            (!bundle.release.lkmAssetsByKmi.containsKey(kmi) ||
                bundle.release.ksuinitAsset == null ||
                (bundle.lkmFile?.isFile == true && bundle.ksuinitFile?.isFile == true))

        val resolvedApkFile: File
        val cloudKsud: File
        val cloudKsudSha: String
        var explicitLkm: File?
        var explicitKsuinit: File?

        val builtinMatch = !cloudReady &&
            request.spec.hasCompleteBuiltinApk &&
            request.spec.builtinVersionCode == targetCode

        if (builtinMatch) {
            onProgress(0.24f, 0, "目标版本与内置正式版一致，正在本地验真并解包同源组件（零网络）…")
            val localTarget = resolveBuiltinTargetBundle(app, request.spec, targetCode, kmi)
            resolvedApkFile = localTarget.apkFile
            cloudKsud = localTarget.ksudFile
            cloudKsudSha = localTarget.ksudSha256
            explicitLkm = localTarget.lkmFile
            explicitKsuinit = localTarget.ksuinitFile
        } else {
            if (!cloudReady) {
                onProgress(0.14f, 0, "正在拉取并验真 ${request.spec.displayName} ${request.toVersion} 同源组件（$kmi）…")
                var lastEmitMs = 0L
                val downloaded = ManagerUpdateRepository.downloadVerifiedBundle(
                    context = app,
                    kind = request.spec.kind,
                    targetKmi = kmi,
                ) { p, assetName ->
                    val now = System.currentTimeMillis()
                    if (now - lastEmitMs >= 200L || p >= 0.999f) {
                        lastEmitMs = now
                        val clamped = p.coerceIn(0f, 1f)
                        val mapped = 0.14f + 0.34f * clamped
                        val pct = (clamped * 100f).toInt()
                        val label = assetName.ifBlank { "${request.spec.displayName} ${request.toVersion}" }
                        onProgress(mapped, 0, "正在下载并验真 $label（$pct%）…")
                    }
                }.getOrElse { err ->
                    error("拉取或验真目标版本云端资源失败：${err.message ?: "网络或摘要校验异常"}")
                }
                bundle = downloaded
            }
            val verifiedBundle = checkNotNull(bundle) { "未能获取目标版本 ${request.toVersion} 的验真资源包。" }
            check(verifiedBundle.release.versionCode == targetCode) {
                "云端验真包版本(${verifiedBundle.release.versionCode})与本轮目标版本($targetCode)不一致，已拒绝修补。"
            }
            cloudKsud = verifiedBundle.extractedKsudFile?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
                ?: error("目标版本 ${request.toVersion} 缺少已隔离解包的有效 cloud-ksud，严禁回退旧版管理器 ksud。")
            cloudKsudSha = verifiedBundle.extractedKsudSha256?.takeIf { it.length == 64 } ?: sha256Of(cloudKsud)
            resolvedApkFile = verifiedBundle.apkFile

            // 优先尝试目标版本显式同源 LKM + ksuinit（可从 bundle 或目标 APK 只读解包获取）
            val extractedFromTargetApk = if (verifiedBundle.lkmFile?.isFile != true || verifiedBundle.ksuinitFile?.isFile != true) {
                runCatching {
                    val extractDir = File(app.filesDir, "continuity-extract/${request.spec.id}-$targetCode")
                    KsuPackageExtractor.extractFromApk(verifiedBundle.apkFile, extractDir, request.spec.cliNaming)
                }.getOrNull()
            } else null

            val repackedLkm = kmi.takeIf { it.isNotBlank() }?.let {
                KsuPackageExtractor.extractRepackedLkmFromKsud(
                    ksudFile = cloudKsud,
                    targetKmi = it,
                    destDir = File(app.filesDir, "continuity-extract/${request.spec.id}-$targetCode-repacked"),
                )
            }
            explicitLkm = verifiedBundle.lkmFile?.takeIf { it.isFile }
                ?: extractedFromTargetApk?.lkmFilesByKmi?.get(kmi)?.takeIf { it.isFile }
                ?: repackedLkm
            explicitKsuinit = verifiedBundle.ksuinitFile?.takeIf { it.isFile }
                ?: extractedFromTargetApk?.ksuinitFile?.takeIf { it.isFile }
        }
        val needsRemoteInit = request.spec.updateSpec?.ksuinitAssetName != null
        val hasExplicitComponents = explicitLkm != null && (!needsRemoteInit || explicitKsuinit != null)

        currentCoroutineContext().ensureActive()
        onProgress(0.52f, 1, "已验证目标同源 cloud-ksud（${cloudKsudSha.take(12)}），开始修补 init_boot.img…")

        val stagingDir = ContinuityWorkspace.sessionStagingDir(workspace, "$sessionId-patch")
        if (stagingDir.exists()) stagingDir.deleteRecursively()
        check(stagingDir.mkdirs()) { "无法创建修补暂存目录" }

        try {
            val patchResult = runTargetPatch(
                app = app,
                cloudKsud = cloudKsud,
                srcInitBoot = initialInitBoot,
                outDir = stagingDir,
                kmi = kmi,
                lkmFile = explicitLkm.takeIf { hasExplicitComponents },
                ksuinitFile = explicitKsuinit.takeIf { hasExplicitComponents },
                spec = request.spec,
            )
            check(patchResult.ok()) {
                "目标同源 ksud 修补失败（exit=${patchResult.code}）：${patchResult.output.takeLast(320)}"
            }

            currentCoroutineContext().ensureActive()
            onProgress(0.84f, 2, "正在校验修补产物长度边界与 SHA-256…")

            val produced = stagingDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".img") }
                ?.maxWithOrNull(compareBy({ it.lastModified() }, { it.length() }))
                ?: error("ksud 未产出修补后的镜像文件")

            check(produced.length() > 0L) { "修补产物为空文件，已中止。" }
            check(produced.length() <= initialInitBoot.length()) {
                "修补后的 init_boot.img（${produced.length()} B）超过当前分区镜像容量（${initialInitBoot.length()} B），已中止。"
            }
            val patchedSha = sha256Of(produced)
            check(patchedSha != actualInitialSha) {
                "修补产物与更新前 init_boot.img 完全相同，补丁未生效，已中止。"
            }

            val updatedDir = ContinuityWorkspace.updatedDir(workspace)
            updatedDir.listFiles()?.forEach { stale ->
                if (stale.isFile && stale.name.endsWith(".img")) stale.delete()
            }
            val destination = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.UPDATED_DIR}/init_boot.img")
            ContinuityWorkspace.publishAtomically(produced, destination)
            val verifySha = sha256Of(destination)
            check(verifySha == patchedSha) { "UpdatedImage/init_boot.img 发布后回读 SHA-256 不一致" }

            val updatedManifest = manifest.copy(
                patchedInitBootSha256 = patchedSha,
                patchedInitBootBytes = destination.length(),
                kmi = kmi,
                cloudKsudSha256 = cloudKsudSha,
            )
            ContinuityWorkspace.writeManifest(workspace, updatedManifest)

            val detail = "已使用 ${request.spec.displayName} ${request.toVersion} 同源 cloud-ksud（KMI $kmi${if (hasExplicitComponents) " + 同源 LKM/ksuinit" else ""}）修补 init_boot.img，产物已发布至 TempFiles/UpdateImage/UpdatedImage/init_boot.img（${destination.length()} B，SHA-256 ${patchedSha.take(16)}…）。请确认后进入分析与重建步骤。"
            JournalQueue.enqueue(app) { it.append("续态修补完成：UpdatedImage/init_boot.img (${destination.length()} B, KMI=$kmi)", "CONT_PATCH_OK") }
            onProgress(1f, 3, "引导镜像修补与校验完成")

            ContinuityPatchResult(
                kmi = kmi,
                outputFile = destination,
                outputBytes = destination.length(),
                outputSha256 = patchedSha,
                cloudKsudSha256 = cloudKsudSha,
                bundleApkFile = resolvedApkFile,
                summary = "UpdatedImage/init_boot.img 已就绪（$kmi）",
                detail = detail,
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private data class BuiltinTargetBundle(
        val apkFile: File,
        val ksudFile: File,
        val ksudSha256: String,
        val lkmFile: File?,
        val ksuinitFile: File?,
    )

    /**
     * 当目标版本码精确等于安装包内置正式版时，直接从 assets 解包并验真同源 APK、ksud 与 LKM/ksuinit，
     * 避免对同一版本重复发起公网下载。
     */
    private fun resolveBuiltinTargetBundle(
        app: Context,
        spec: ManagerSpec,
        targetCode: Long,
        kmi: String,
    ): BuiltinTargetBundle {
        val assetPath = requireNotNull(spec.builtinApkAsset) { "内置管理器 APK 资产路径缺失" }
        // 落在 files/manager_verified/builtin/ 内，与 FileProvider(manager_verified) 与 verifiedApkInstallerIntent 白名单完全一致
        val cacheDir = File(app.filesDir, "manager_verified/builtin")
        check(cacheDir.isDirectory || cacheDir.mkdirs()) { "无法创建内置同源缓存目录" }
        val apkFile = File(cacheDir, "${spec.id}-$targetCode.apk")
        val expectedAssetSha = app.assets.open(assetPath).use { sha256Of(it) }
        val reuseApk = apkFile.isFile &&
            apkFile.length() > 0L &&
            sha256Of(apkFile) == expectedAssetSha &&
            ApkIdentityVerifier.verify(app, apkFile, spec, targetCode)
        if (!reuseApk) {
            val tmp = File(cacheDir, ".${spec.id}-$targetCode.apk.tmp")
            try {
                app.assets.open(assetPath).use { input ->
                    tmp.outputStream().use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                        out.fd.sync()
                    }
                }
                check(sha256Of(tmp) == expectedAssetSha) { "内置管理器 APK 解包摘要不一致" }
                check(ApkIdentityVerifier.verify(app, tmp, spec, targetCode)) { "内置管理器 APK 官方签名或版本校验失败" }
                if (apkFile.exists()) apkFile.delete()
                check(tmp.renameTo(apkFile)) { "发布内置同源 APK 失败" }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }

        val extractDir = File(app.filesDir, "continuity-extract/${spec.id}-$targetCode-builtin")
        val extracted = runCatching {
            KsuPackageExtractor.extractFromApk(apkFile, extractDir, spec.cliNaming)
        }.getOrNull()

        val bundledKsud = (AndroidKsudLocator.locate(app, spec, KsudPolicy.BUNDLED_ONLY, allowPrAndCustomSigner = true) as? KsudResolution.Found)?.located
        val ksudFile = bundledKsud?.file?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
            ?: extracted?.ksudFile?.takeIf { it.isFile && KsudLocator.isValidElf64LittleEndian(it) }
            ?: error("内置 ${spec.displayName} v${spec.builtinVersionName} 缺少可用同源 ksud")
        val ksudSha = bundledKsud?.sha256?.takeIf { it.length == 64 }
            ?: extracted?.ksudSha256?.takeIf { it.length == 64 }
            ?: sha256Of(ksudFile)

        return BuiltinTargetBundle(
            apkFile = apkFile,
            ksudFile = ksudFile,
            ksudSha256 = ksudSha,
            lkmFile = extracted?.lkmFilesByKmi?.get(kmi)?.takeIf { it.isFile },
            ksuinitFile = extracted?.ksuinitFile?.takeIf { it.isFile },
        )
    }

    private fun detectKmi(initialBoot: File): String {
        val fromProc = runCatching {
            val f = File("/proc/version")
            if (f.canRead()) KsuPatchWorker.normalizeKmi(f.readText().take(4096)) else null
        }.getOrNull()
        if (!fromProc.isNullOrBlank()) return fromProc
        if (initialBoot.isFile) {
            KsuPackageExtractor.detectKmiFromBootImage(initialBoot)?.let { return it }
        }
        return ""
    }

    private class PatchExecResult(val code: Int, val output: String, val execDenied: Boolean) {
        fun ok(): Boolean = code == 0 && !execDenied
    }

    private fun runTargetPatch(
        app: Context,
        cloudKsud: File,
        srcInitBoot: File,
        outDir: File,
        kmi: String,
        lkmFile: File?,
        ksuinitFile: File?,
        spec: ManagerSpec,
    ): PatchExecResult {
        cloudKsud.setReadable(true, false)
        cloudKsud.setExecutable(true, false)
        val argv = buildKsudArgs(cloudKsud, srcInitBoot, outDir, kmi, lkmFile, ksuinitFile)
        var res = execProcess(argv, 240_000L)
        if (res.execDenied) {
            // Android 10+ W^X 限制 app filesDir 直接 exec：先走已授权 su 执行目标同源 cloud-ksud
            res = execProcess(listOf("su", "-c", argv.joinToString(" ") { shellQuote(it) }), 240_000L)
        }
        if (res.execDenied && lkmFile != null) {
            // 若 su 环境仍限制执行 filesDir 二进制，仅在目标同源 LKM（及可选 ksuinit）齐全时，
            // 借用本应用 nativeLibraryDir/libksud.so 作为宿主外壳加载目标版本组件
            val bundled = (AndroidKsudLocator.locate(app, spec, KsudPolicy.BUNDLED_ONLY, allowPrAndCustomSigner = true) as? KsudResolution.Found)?.located?.file
            if (bundled != null && bundled.isFile) {
                val hostArgv = buildKsudArgs(bundled, srcInitBoot, outDir, kmi, lkmFile, ksuinitFile)
                res = execProcess(hostArgv, 240_000L)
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
    ): List<String> = buildList {
        add(ksud.absolutePath)
        add("boot-patch")
        add("-b"); add(src.absolutePath)
        add("-o"); add(outDir.absolutePath)
        add("--partition"); add("init_boot")
        if (lkmFile != null) {
            add("-m"); add(lkmFile.absolutePath)
            if (ksuinitFile != null) {
                add("-i"); add(ksuinitFile.absolutePath)
            }
        } else if (kmi.isNotBlank()) {
            add("--kmi"); add(kmi)
        }
    }

    private fun execProcess(argv: List<String>, timeoutMs: Long): PatchExecResult {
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
                return PatchExecResult(-1, "ksud 执行超时(${timeoutMs / 1000}s)", false)
            }
            reader.join(1000)
            val out = synchronized(buf) { buf.toString() }
            val denied = running.exitValue() == 126 || out.contains("Permission denied", ignoreCase = true)
            PatchExecResult(running.exitValue(), out, denied)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val denied = msg.contains("Permission denied", ignoreCase = true) || msg.contains("error=13")
            PatchExecResult(-1, msg, denied)
        } finally {
            proc?.destroy()
        }
    }

    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\"'\"'") + "'"
}
