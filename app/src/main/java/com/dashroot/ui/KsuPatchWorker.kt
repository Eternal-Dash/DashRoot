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
        ManagerKind.SUKISU_NOVA -> KsudPolicy.INSTALLED_ONLY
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
        val resolution = when (
            val result = AndroidKsudLocator.locate(
                context = app,
                spec = spec,
                policy = policy,
                allowPrAndCustomSigner = true,
            )
        ) {
            is KsudResolution.Found -> result
            is KsudResolution.NotFound -> {
                val installedNow = inspectManager(app, spec).status != ManagerInstallStatus.MISSING
                val hint = if (installedNow) {
                    "已检测到 ${spec.displayName}，但未能识别其配套修补组件(可能为高版本结构变化或系统限制读取)，可尝试换用内置正式版后重试"
                } else {
                    "未找到已安装的 ${spec.displayName} 配套修补工具，请先安装 ${spec.displayName} 后重试"
                }
                error("$hint(${result.reasons.joinToString(" | ")})")
            }
        }
        val located = resolution.located
        val ksud = located.file
        log(app, "源：" + SRC_REL + "(" + src.length() + " B，sha256=" + sha256(src).take(16) + ")")
        log(app, "ksud ${located.source} ${ksud.absolutePath} (sha256=${located.sha256.take(16)})")
        resolution.diagnostics.forEach { log(app, it) }

        // 清掉上一轮的产物，避免"最新文件"把旧镜像当成本轮结果。
        outDir.listFiles()?.forEach { stale ->
            if (stale.isFile && stale.name.endsWith(".img") && stale.delete()) {
                log(app, "清理上一轮产物：" + stale.name)
            }
        }

        mutable.value = mutable.value.copy(message = "正在识别设备 KMI", progress = 0.05f)
        val kmi = detectKmi(app, ksud)
        if (kmi.isBlank()) {
            log(app, "未能识别 KMI，交给 ksud 自行判定")
        } else {
            log(app, "设备 KMI：" + kmi)
        }

        mutable.value = mutable.value.copy(message = "正在修补 init_boot.img", progress = 0.15f, kmi = kmi)
        var result = patch(app, ksud, src, outDir, kmi)
        if (!result.ok() && kmi.isNotBlank() && looksLikeKmiFailure(result.output)) {
            log(app, "ksud 不认这个 KMI，改由它自行判定重试")
            result = patch(app, ksud, src, outDir, "")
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

        writeReport(workspace, id, kmi, src, target, srcSha, outSha, spec, located)
        val fallbackNote = if (
            located.source == KsudSource.BUNDLED &&
            inspectManager(app, spec).status == ManagerInstallStatus.VERSION_NEWER
        ) {
            "；未能调用已装高版本组件，已回退内置配套版修补，重启后如提示内核较旧请留意"
        } else {
            ""
        }
        val message = "已完成修补：" + OUT_DIR + "/" + OUT_NAME + "(" + target.length() + " B，" +
            (if (kmi.isBlank()) "ksud 自选 KMI" else "KMI " + kmi) + fallbackNote + ")。"
        mutable.value = PatchRun(id, succeeded = true, message = message, progress = 1f, kmi = kmi)
        JournalQueue.enqueue(app) { it.append(message, "KSUpatch_OK") }
    }

    private class ExecResult(val code: Int, val output: String, val execDenied: Boolean) {
        fun ok() = code == 0 && !execDenied
    }

    private fun ksudArgs(ksud: File, src: File, outDir: File, kmi: String): MutableList<String> {
        val argv = mutableListOf(ksud.absolutePath, "boot-patch", "-b", src.absolutePath,
            "-o", outDir.absolutePath, "--partition", PARTITION)
        if (kmi.isNotBlank()) { argv += "--kmi"; argv += kmi }
        return argv
    }

    private fun patch(app: Context, ksud: File, src: File, outDir: File, kmi: String): ExecResult {
        val argv = ksudArgs(ksud, src, outDir, kmi)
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

    private fun detectKmi(app: Context, ksud: File): String {
        val probe = exec(listOf(ksud.absolutePath, "boot-info", "current-kmi"), 20_000) { }
        if (!probe.execDenied) {
            for (line in probe.output.lineSequence()) normalizeKmi(line)?.let { return it }
        }
        val fromKernel = normalizeKmi(readKernelRelease()) ?: return ""
        return fromKernel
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
                .apply {
                    located.managerPackage?.let { put("manager_package", it) }
                    located.managerVersionCode?.let { put("manager_version_code", it) }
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
