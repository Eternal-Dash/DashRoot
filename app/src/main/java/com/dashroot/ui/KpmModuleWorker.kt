package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal data class KpmModuleRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * KPM 步骤 3（安装 KPatch-Next 模块）：
 * 释放内置的 KPatch-Next-Module.zip，调用当前所选管理器对应的 ksud (KernelSU / SukiSU Nova)
 * 以 Root 权限执行 `ksud module install <zip>`，校验真实退出码及 modules_update / update 落盘标记。
 */
internal object KpmModuleWorker {

    const val REPORT_NAME = "kpm-module.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(KpmModuleRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null
    private val activeProc = AtomicReference<Process?>(null)

    @Synchronized
    fun start(context: Context, taskId: String, spec: ManagerSpec = ManagerCatalog.default) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮模块安装仍在进行" }
        val app = context.applicationContext
        mutable.value = KpmModuleRun(taskId, running = true, message = "正在定位 ${spec.displayName} 配套工具", progress = 0.08f)
        job = scope.launch {
            try {
                run(app, taskId, spec)
            } catch (cancelled: CancellationException) {
                mutable.value = KpmModuleRun(taskId, message = "模块安装已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了 KPatch-Next 模块安装。", "KPM_MODULE_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "模块安装失败：" + (failure.message ?: "未知原因")
                mutable.value = KpmModuleRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "KPM_MODULE_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@KpmModuleWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = KpmModuleRun(taskId, message = "模块安装已停止。")
                }
            }
        }
    }

    @Synchronized
    fun cancel() {
        activeProc.getAndSet(null)?.destroyForcibly()
        job?.cancel()
    }

    private suspend fun run(app: Context, id: String, spec: ManagerSpec) = withContext(Dispatchers.IO) {
        val workspace = runCatching { WorkspacePaths.prepare(app) }.getOrNull()

        val policy = when (spec.kind) {
            ManagerKind.KERNELSU -> KsudPolicy.INSTALLED_THEN_BUNDLED
            ManagerKind.SUKISU_NOVA -> KsudPolicy.INSTALLED_ONLY
        }
        val located = when (val res = AndroidKsudLocator.locate(app, spec, policy, allowPrAndCustomSigner = true)) {
            is KsudResolution.Found -> res.located
            is KsudResolution.NotFound -> error(
                "未找到可用的 ${spec.displayName} ksud 工具，请先确认已安装 ${spec.displayName}。" +
                    res.reasons.firstOrNull()?.let { "($it)" }.orEmpty(),
            )
        }
        log(app, "模块安装使用 ${spec.displayName} ksud：${located.file.absolutePath} (source=${located.source})")

        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在释放并校验内置 KPatch-Next 模块包", progress = 0.25f)

        val stagedZip = File(app.cacheDir, "kpatch-next-module-$id.zip")
        try {
            app.assets.open(KpmAssets.MODULE_ZIP_ASSET).use { input ->
                FileOutputStream(stagedZip).use { output -> input.copyTo(output); output.fd.sync() }
            }
            val zipSha = sha256Of(stagedZip)
            check(zipSha.equals(KpmAssets.MODULE_ZIP_SHA256, ignoreCase = true)) {
                "内置 KPatch-Next 模块包校验不匹配(${zipSha.take(16)})，安装包可能已损坏"
            }

            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在通过 ${spec.displayName} 安装 KPatch-Next 模块", progress = 0.52f)

            val installCmd = "${shQuote(located.file.absolutePath)} module install ${shQuote(stagedZip.absolutePath)}"
            val installRes = execSu(installCmd, 90_000L)
            log(app, "ksud module install 退出码=${installRes.exitCode}，输出：${installRes.summary()}")
            check(installRes.exitCode == 0) {
                "${spec.displayName} 安装模块失败(exit=${installRes.exitCode})：${installRes.summary()}"
            }

            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在核验模块落盘标记", progress = 0.82f)

            val modId = KpmAssets.MODULE_ID
            val verifyCmd = "cat /data/adb/modules_update/$modId/module.prop 2>/dev/null || cat /data/adb/modules/$modId/module.prop 2>/dev/null"
            val propRes = execSu(verifyCmd, 15_000L)
            check(propRes.exitCode == 0 && KpmPatchPolicy.verifyInstalledModuleProp(propRes.output)) {
                "未在 /data/adb/modules_update/$modId 或 modules/$modId 核验到有效 module.prop，请重试。"
            }

            val markerCheck = execSu(
                "[ -f /data/adb/modules/$modId/update ] || [ -d /data/adb/modules_update/$modId ] || [ -d /data/adb/modules/$modId ]",
                15_000L,
            )
            check(markerCheck.exitCode == 0) { "模块更新标记未就绪，已停止。" }

            if (workspace != null) {
                val report = JSONObject()
                    .put("format", "dashroot-kpm-module-v1")
                    .put("task_id", id)
                    .put("created_at_ms", System.currentTimeMillis())
                    .put("manager_id", spec.id)
                    .put("manager_name", spec.displayName)
                    .put("ksud_source", located.source.name)
                    .put("module_id", KpmAssets.MODULE_ID)
                    .put("module_version", KpmAssets.MODULE_VERSION)
                    .put("zip_sha256", zipSha)
                writeReport(workspace, report)
            }

            val msg = "KPatch-Next(${KpmAssets.MODULE_VERSION}) 模块已通过 ${spec.displayName} 暂存安装，完成最终镜像写入并重启后生效。"
            log(app, msg)
            mutable.value = KpmModuleRun(id, succeeded = true, message = msg, progress = 1f)
        } finally {
            if (stagedZip.exists()) runCatching { stagedZip.delete() }
        }
    }

    private data class SuResult(val exitCode: Int, val output: String) {
        fun summary(): String = output.trim().lines().takeLast(4).joinToString(" | ").take(260)
    }

    private fun execSu(command: String, timeoutMs: Long): SuResult {
        val proc = ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .start()
        activeProc.set(proc)
        try {
            val buf = ByteArrayOutputStream()
            val reader = Thread {
                runCatching {
                    proc.inputStream.use { input ->
                        val chunk = ByteArray(4096)
                        var total = 0
                        while (true) {
                            val n = input.read(chunk)
                            if (n <= 0) break
                            if (total < 128 * 1024) {
                                val keep = minOf(n, 128 * 1024 - total)
                                buf.write(chunk, 0, keep)
                                total += keep
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                reader.join(500)
                error("Root 命令执行超时(${timeoutMs / 1000}s)")
            }
            reader.join(1000)
            return SuResult(proc.exitValue(), buf.toString(Charsets.UTF_8.name()))
        } finally {
            activeProc.compareAndSet(proc, null)
        }
    }

    private fun shQuote(path: String): String = "'" + path.replace("'", "'\"'\"'") + "'"

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeReport(workspace: File, report: JSONObject) {
        val dir = File(workspace, "报告")
        if (!dir.isDirectory) dir.mkdirs()
        val tmp = File(dir, ".$REPORT_NAME.tmp")
        val target = File(dir, REPORT_NAME)
        FileOutputStream(tmp).use { out ->
            out.write(report.toString(2).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "KPM_MODULE") }
    }
}
