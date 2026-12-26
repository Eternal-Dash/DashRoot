package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class PatchRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
    val kmi: String = "",
)

/**
 * 准备管理器镜像：把 FactoryImage/init_boot.img 交给内嵌的 ksud 打 KernelSU 补丁，
 * 产物落到 PatchedImage/init_boot.img。
 *
 * 与 KernelSU 管理器的调用方式一致（同一个二进制、同一组参数）：
 *   libksud.so boot-patch -b <src> -o <outDir> --partition init_boot --kmi <kmi>
 *
 * 要点：
 *   - init_boot 里没有 kernel，ksud 无法自己嗅探 KMI，所以这里显式传 --kmi；
 *     KMI 优先问 ksud（boot-info current-kmi），问不到再按内核版本自己算。
 *   - 修补只做纯文件操作，不需要 root；若 SELinux 拒绝直接 exec，自动改走 su 同一条命令。
 *   - ksud 输出名是 kernelsu_patched_<时间戳>.img，这里统一改名成 init_boot.img。
 *   - 不碰 FactoryImage：只读源文件，原始摘要进报告。
 */
internal object KsuPatchWorker {

    const val SRC_REL = "FactoryImage/init_boot.img"
    const val OUT_DIR = "PatchedImage"
    const val OUT_NAME = "init_boot.img"
    private const val PARTITION = "init_boot"

    // 必须是 androidN-<major>.<minor>；像 android15-8 这种是构建号，不是 KMI。
    private val KMI_LINE = Regex("android\\d+-\\d+\\.\\d+")
    private val KMI_FROM_RELEASE = Regex("(\\d+\\.\\d+).*?(android\\d+)")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(PatchRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    /** 设备内核标识 → ksud 认的 KMI（如 android15-6.6）；认不出返回 null。 */
    fun normalizeKmi(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        KMI_LINE.find(text)?.let { return it.value }
        val match = KMI_FROM_RELEASE.find(text) ?: return null
        return match.groupValues[2] + "-" + match.groupValues[1]
    }

    @Synchronized
    fun start(
        context: Context,
        taskId: String,
        spec: ManagerSpec = ManagerCatalog.default,
        policy: KsudPolicy = defaultPolicyFor(spec),
    ) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮修补仍在进行" }
        val app = context.applicationContext
        mutable.value = PatchRun(taskId, running = true, message = "正在准备修补(${spec.displayName})", progress = 0f)
        job = scope.launch {
            try {
                run(app, taskId, spec, policy)
            } catch (cancelled: CancellationException) {
                mutable.value = PatchRun(taskId, message = "修补已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了管理器镜像修补。", "KSUpatch_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "修补失败：" + (failure.message ?: "未知原因")
                mutable.value = PatchRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "KSUpatch_FAILED") }
            }
        }
    }

    internal fun defaultPolicyFor(spec: ManagerSpec): KsudPolicy = when (spec.kind) {
        ManagerKind.KERNELSU -> KsudPolicy.INSTALLED_THEN_BUNDLED
        else -> KsudPolicy.INSTALLED_ONLY
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(
        app: Context,
        id: String,
        spec: ManagerSpec,
        policy: KsudPolicy,
    ) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val src = File(workspace, SRC_REL)
        check(src.isFile && src.length() > 0) { "FactoryImage 里缺少 init_boot.img，请先完成提取。" }
        val outDir = File(workspace, OUT_DIR)
        check(outDir.isDirectory || outDir.mkdirs()) { "无法创建 PatchedImage 目录" }
        val installed = inspectManager(app, spec)
        val installedCode = installed.installedVersionCode
        var cloudBundle = if (installedCode != null && installed.signerTrusted == true) {
            ManagerUpdateRepository.findVerifiedBundle(app, spec.kind, expectedVersionCode = installedCode)
        } else null

        // 1. 优先尝试从已安装管理器读取配套 ksud；不急于静默回退内置版
        val installedKsud = if (policy != KsudPolicy.BUNDLED_ONLY) {
            AndroidKsudLocator.locate(
                context = app,
                spec = spec,
                policy = KsudPolicy.INSTALLED_ONLY,
                allowPrAndCustomSigner = true,
            )
        } else null
        val bundledKsud = if (policy != KsudPolicy.INSTALLED_ONLY) {
            AndroidKsudLocator.locate(
                context = app,
                spec = spec,
                policy = KsudPolicy.BUNDLED_ONLY,
                allowPrAndCustomSigner = true,
            )
        } else null

        val preExtractedCloudKsud = cloudBundle?.extractedKsudFile?.takeIf { it.isFile && it.canRead() }
        val extractedCloud = if (preExtractedCloudKsud == null || cloudBundle?.lkmFile == null || cloudBundle.ksuinitFile == null) {
            cloudBundle?.let { bundle ->
                val dir = File(app.filesDir, "cloud-patch-extract/${spec.id}-${bundle.release.versionCode}")
                runCatching {
                    KsuPackageExtractor.extractFromApk(bundle.apkFile, dir, spec.cliNaming)
                }.onFailure { err ->
                    log(app, "云端验真 APK 只读解包失败: ${err.message}")
                }.getOrNull()
            }
        } else null

        val primaryLocated: LocatedKsud? = when {
            installedKsud is KsudResolution.Found -> {
                installedKsud.diagnostics.forEach { log(app, it) }
                installedKsud.located
            }
            preExtractedCloudKsud != null -> {
                preExtractedCloudKsud.setReadable(true, false)
                preExtractedCloudKsud.setExecutable(true, false)
                LocatedKsud(
                    file = preExtractedCloudKsud,
                    source = KsudSource.INSTALLED,
                    sha256 = cloudBundle?.extractedKsudSha256 ?: sha256(preExtractedCloudKsud),
                    managerPackage = spec.officialPackage,
                    managerVersionCode = cloudBundle?.release?.versionCode,
                )
            }
            extractedCloud?.ksudFile?.isFile == true -> {
                val f = checkNotNull(extractedCloud.ksudFile)
                f.setReadable(true, false)
                f.setExecutable(true, false)
                LocatedKsud(
                    file = f,
                    source = KsudSource.INSTALLED,
                    sha256 = extractedCloud.ksudSha256,
                    managerPackage = spec.officialPackage,
                    managerVersionCode = cloudBundle?.release?.versionCode,
                )
            }
            bundledKsud is KsudResolution.Found -> {
                bundledKsud.diagnostics.forEach { log(app, it) }
                bundledKsud.located
            }
            else -> null
        }

        val ksudForKmiProbe = primaryLocated?.file ?: (bundledKsud as? KsudResolution.Found)?.located?.file
        val located = primaryLocated ?: run {
            val reasons = buildList {
                if (installedKsud is KsudResolution.NotFound) addAll(installedKsud.reasons)
                if (bundledKsud is KsudResolution.NotFound) addAll(bundledKsud.reasons)
            }
            val hint = if (installed.status != ManagerInstallStatus.MISSING) {
                "已检测到 ${spec.displayName}，但未能识别其配套修补组件(可能为高版本结构变化或系统限制读取)，可尝试在「更多 → 方案更新」下载同版本或改用内置正式版后重试"
            } else {
                "未找到已安装的 ${spec.displayName} 配套修补工具，请先安装 ${spec.displayName} 后重试"
            }
            error("$hint(${reasons.joinToString(" | ")})")
        }
        val ksud = located.file
        log(app, "源：" + SRC_REL + "(" + src.length() + " B，sha256=" + sha256(src).take(16) + ")")
        log(app, "ksud ${located.source} ${ksud.absolutePath} (sha256=${located.sha256.take(16)})")

        // 清掉上一轮的产物，避免"最新文件"把旧镜像当成本轮结果。
        outDir.listFiles()?.forEach { stale ->
            if (stale.isFile && stale.name.endsWith(".img") && stale.delete()) {
                log(app, "清理上一轮产物：" + stale.name)
            }
        }

        mutable.value = mutable.value.copy(message = "正在识别设备 KMI", progress = 0.05f)
        val kmi = detectKmi(app, ksudForKmiProbe ?: ksud, workspace)
        if (kmi.isBlank()) {
            log(app, "未能识别 KMI，交给 ksud 自行判定")
        } else {
            log(app, "设备 KMI：" + kmi)
        }

        // 2. 若命中云端新版管理器且当前已装该版本，确保对应 KMI 的同源 lkm.ko 与 ksuinit 已就绪（供 W^X 解耦修补使用）
        val needsRemoteInit = spec.updateSpec?.ksuinitAssetName != null
        if (cloudBundle != null && kmi.isNotBlank() && (cloudBundle.lkmFile == null || (needsRemoteInit && cloudBundle.ksuinitFile == null))) {
            if (cloudBundle.release.lkmAssetsByKmi.containsKey(kmi) && (!needsRemoteInit || cloudBundle.release.ksuinitAsset != null)) {
                log(app, "本地已验真云端包缺少 $kmi 对应 LKM，尝试按需补下并校验…")
                val refreshed = ManagerUpdateRepository.downloadVerifiedBundle(app, spec.kind, targetKmi = kmi).getOrNull()
                if (refreshed != null && refreshed.release.versionCode == installedCode) {
                    cloudBundle = refreshed
                    log(app, "已按需补齐并验真 $kmi 同源 LKM 与 ksuinit")
                }
            }
        }

        val repackedLkm: File? = kmi.takeIf { it.isNotBlank() }?.let {
            KsuPackageExtractor.extractRepackedLkmFromKsud(
                ksudFile = ksud,
                targetKmi = it,
                destDir = File(app.filesDir, "cloud-patch-extract/${spec.id}-repacked"),
            )
        }
        val explicitLkm: File? = cloudBundle?.lkmFile?.takeIf { it.isFile }
            ?: kmi.takeIf { it.isNotBlank() }?.let { extractedCloud?.lkmFilesByKmi?.get(it)?.takeIf(File::isFile) }
            ?: repackedLkm
        val explicitKsuinit: File? = cloudBundle?.ksuinitFile?.takeIf { it.isFile }
            ?: extractedCloud?.ksuinitFile?.takeIf { it.isFile }
        val hasExplicitComponents = explicitLkm != null && (!needsRemoteInit || explicitKsuinit != null)

        // 若手机已装高版本管理器，但既拿不到已装/解包 ksud，也拿不到同源 LKM+ksuinit，禁止静默降级旧版修补！
        val isHigherVersionWithoutComponents =
            installed.status == ManagerInstallStatus.VERSION_NEWER &&
                located.source == KsudSource.BUNDLED &&
                !hasExplicitComponents
        check(!isHigherVersionWithoutComponents) {
            "已安装高版本 ${installed.installedDisplay}，但未能读取其配套修补组件且本地无匹配版本的验真组件。" +
                "请先在「更多 → 方案更新」下载匹配版本，或改用内置正式版后重试。"
        }

        val bundledHostKsud = (bundledKsud as? KsudResolution.Found)?.located?.file
        val usedExplicitLkm: Boolean

        mutable.value = mutable.value.copy(message = "正在修补 init_boot.img", progress = 0.15f, kmi = kmi)
        var result: ExecResult
        if (hasExplicitComponents && bundledHostKsud != null && located.source == KsudSource.BUNDLED) {
            // 显式注入同源新版 LKM + ksuinit，由本应用 nativeLibraryDir/libksud.so（满足 Android 10+ W^X）执行修补
            log(app, "使用 W^X 安全通道：本应用 libksud.so + 显式同源 LKM(${explicitLkm!!.name})" + (explicitKsuinit?.let { " + ksuinit(${it.name})" } ?: ""))
            usedExplicitLkm = true
            result = patch(app, bundledHostKsud, src, outDir, kmi, explicitLkm, explicitKsuinit)
        } else {
            var localUsedExplicit = false
            result = patch(app, ksud, src, outDir, kmi, explicitLkm.takeIf { hasExplicitComponents }, explicitKsuinit.takeIf { hasExplicitComponents })
            if (result.execDenied && hasExplicitComponents && bundledHostKsud != null && bundledHostKsud != ksud) {
                log(app, "目标 ksud 触发 W^X/exec 限制，切换本应用 nativeLibraryDir/libksud.so + 显式同源 LKM/ksuinit 修补")
                localUsedExplicit = true
                result = patch(app, bundledHostKsud, src, outDir, kmi, explicitLkm, explicitKsuinit)
            }
            if (!result.ok() && kmi.isNotBlank() && looksLikeKmiFailure(result.output)) {
                log(app, "ksud 不认这个 KMI，改由它自行判定重试")
                result = patch(app, if (localUsedExplicit && bundledHostKsud != null) bundledHostKsud else ksud, src, outDir, "", explicitLkm.takeIf { hasExplicitComponents }, explicitKsuinit.takeIf { hasExplicitComponents })
            }
            usedExplicitLkm = localUsedExplicit || hasExplicitComponents
        }
        check(result.ok()) { "ksud 退出码 " + result.code + "；输出：" + result.output.takeLast(300) }

        mutable.value = mutable.value.copy(message = "正在整理产物", progress = 0.85f)
        val produced = outDir.listFiles()?.filter { it.isFile && it.name.endsWith(".img") && it.name != OUT_NAME }
            ?.maxWithOrNull(compareBy({ it.lastModified() }, { it.length() }))
            ?: error("ksud 没有产出镜像文件")
        val target = File(outDir, OUT_NAME)
        Files.move(produced.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        if (produced.name != OUT_NAME) log(app, "产物已改名：" + produced.name + " → " + OUT_NAME)

        val srcSha = sha256(src)
        val outSha = sha256(target)
        check(target.length() > 0) { "产物为空文件" }
        check(outSha != srcSha) { "产物与源完全一致，补丁没有生效，已停止" }

        writeReport(workspace, id, kmi, src, target, srcSha, outSha, spec, located, cloudBundle?.release?.tagName, usedExplicitLkm)
        val cloudTagNote = cloudBundle?.release?.tagName?.takeIf { usedExplicitLkm }?.let { "，云端同源 $it" }.orEmpty()
        val message = "已完成修补：" + OUT_DIR + "/" + OUT_NAME + "(" + target.length() + " B，" +
            (if (kmi.isBlank()) "ksud 自选 KMI" else "KMI " + kmi) + cloudTagNote + ")。"
        mutable.value = PatchRun(id, succeeded = true, message = message, progress = 1f, kmi = kmi)
        JournalQueue.enqueue(app) { it.append(message, "KSUpatch_OK") }
    }

    private class ExecResult(val code: Int, val output: String, val execDenied: Boolean) {
        fun ok() = code == 0 && !execDenied
    }

    private fun ksudArgs(
        ksud: File,
        src: File,
        outDir: File,
        kmi: String,
        lkmFile: File? = null,
        ksuinitFile: File? = null,
    ): MutableList<String> {
        val argv = mutableListOf(ksud.absolutePath, "boot-patch", "-b", src.absolutePath,
            "-o", outDir.absolutePath, "--partition", PARTITION)
        if (lkmFile != null) {
            argv += "-m"; argv += lkmFile.absolutePath
            if (ksuinitFile != null) {
                argv += "-i"; argv += ksuinitFile.absolutePath
            }
        } else if (kmi.isNotBlank()) {
            argv += "--kmi"; argv += kmi
        }
        return argv
    }

    private fun patch(
        app: Context,
        ksud: File,
        src: File,
        outDir: File,
        kmi: String,
        lkmFile: File? = null,
        ksuinitFile: File? = null,
    ): ExecResult {
        val argv = ksudArgs(ksud, src, outDir, kmi, lkmFile, ksuinitFile)
        log(app, "+ " + argv.joinToString(" "))
        var result = exec(argv, 300_000) { line -> if (line.isNotBlank()) log(app, line.trim()) }
        if (result.execDenied) {
            // SELinux 不让普通应用 exec apk_data_file：改走 root 通道跑同一条命令。
            log(app, "直接执行被系统拒绝，改用 su 重跑")
            result = exec(listOf("su", "-c", argv.joinToString(" ") { shellQuote(it) }), 300_000) { line ->
                if (line.isNotBlank()) log(app, line.trim())
            }
        }
        log(app, "ksud 结束，退出码 " + result.code)
        return result
    }

    private fun detectKmi(app: Context, ksud: File, workspace: File): String {
        val probe = exec(listOf(ksud.absolutePath, "boot-info", "current-kmi"), 20_000) { }
        if (!probe.execDenied) {
            for (line in probe.output.lineSequence()) normalizeKmi(line)?.let { return it }
        }
        normalizeKmi(readKernelRelease())?.let { return it }
        val bootImg = File(workspace, "FactoryImage/boot.img")
        if (bootImg.isFile) {
            KsuPackageExtractor.detectKmiFromBootImage(bootImg)?.let {
                log(app, "通过 FactoryImage/boot.img 离线识别到 KMI：$it")
                return it
            }
        }
        return ""
    }

    private fun readKernelRelease(): String? = runCatching {
        val version = File("/proc/version")
        if (version.canRead()) version.readText().take(4096) else null
    }.getOrNull()

    private fun exec(argv: List<String>, timeoutMs: Long, onLine: (String) -> Unit): ExecResult {
        var process: Process? = null
        val buffer = StringBuilder()
        return try {
            val builder = ProcessBuilder(argv).redirectErrorStream(true).directory(File("/"))
            process = builder.start()
            val running = process
            val reader = Thread {
                try {
                    running.inputStream.bufferedReader().use { stream ->
                        while (true) {
                            val line = stream.readLine() ?: break
                            synchronized(buffer) { buffer.append(line).append('\n') }
                            onLine(line)
                        }
                    }
                } catch (_: Exception) {
                    // 流已关闭
                }
            }
            reader.isDaemon = true
            reader.start()
            if (!running.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                running.destroyForcibly()
                ExecResult(-2, synchronized(buffer) { buffer.toString() }, false)
            } else {
                reader.join(600)
                ExecResult(running.exitValue(), synchronized(buffer) { buffer.toString() }, false)
            }
        } catch (failure: Exception) {
            ExecResult(-1, synchronized(buffer) { buffer.toString() } + (failure.message ?: ""), true)
        } finally {
            process?.takeIf { it.isAlive }?.destroyForcibly()
        }
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun looksLikeKmiFailure(output: String): Boolean {
        val text = output.lowercase()
        return text.contains("failed to get kmi") || text.contains("please specify kmi") ||
            text.contains("no kernel found") || text.contains("try to choose lkm manually")
    }

    private fun writeReport(
        workspace: File, id: String, kmi: String, src: File, out: File,
        srcSha: String, outSha: String, spec: ManagerSpec, located: LocatedKsud,
        cloudTag: String?, explicitLkm: Boolean,
    ) {
        runCatching {
            val dir = File(workspace, "报告")
            if (!dir.isDirectory && !dir.mkdirs()) return@runCatching
            val report = JSONObject()
                .put("format", "dashroot-ksu-patch-v1")
                .put("task_id", id)
                .put("created_at_ms", System.currentTimeMillis())
                .put("source", SRC_REL)
                .put("source_sha256", srcSha)
                .put("source_bytes", src.length())
                .put("output", OUT_DIR + "/" + OUT_NAME)
                .put("output_sha256", outSha)
                .put("output_bytes", out.length())
                .put("kmi", if (kmi.isBlank()) "ksud-auto" else kmi)
                .put("partition", PARTITION)
                .put("ksud_sha256", located.sha256)
                .put("manager_id", spec.id)
                .put("ksud_source", located.source.name.lowercase())
                .put("explicit_lkm", explicitLkm)
                .apply {
                    located.managerPackage?.let { put("manager_package", it) }
                    located.managerVersionCode?.let { put("manager_version_code", it) }
                    cloudTag?.let { put("cloud_bundle_tag", it) }
                }
            val target = File(dir, "ksu-patch.json")
            val tmp = File(dir, ".ksu-patch.tmp")
            FileOutputStream(tmp).use { stream ->
                stream.write(report.toString(2).toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "KSUpatch") }
    }
}
