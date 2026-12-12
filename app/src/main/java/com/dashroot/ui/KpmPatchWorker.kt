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

internal data class KpmPatchRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * KPM 步骤 1（修补 boot.img）：
 * 只读 TempFiles/FactoryImage/boot.img，使用随包解包到 nativeLibraryDir 的 libmagiskboot.so / libkptools.so
 * 与 assets/kpm/kpimg 按 KPatch-Next 官方流程解包、核验 CONFIG_KALLSYMS_ALL=y、注入 kpimg、重打包，
 * 原子输出到 TempFiles/PatchedImage/boot.img 并写 报告/kpm-patch.json。
 */
internal object KpmPatchWorker {

    const val SRC_BOOT = "FactoryImage/boot.img"
    const val OUT_DIR = "PatchedImage"
    const val OUT_BOOT = "boot.img"
    const val REPORT_NAME = "kpm-patch.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(KpmPatchRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null
    private val activeProc = AtomicReference<Process?>(null)

    @Synchronized
    fun start(context: Context, taskId: String) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮 KPM 内核修补仍在进行" }
        val app = context.applicationContext
        mutable.value = KpmPatchRun(taskId, running = true, message = "正在核对原厂 boot.img 与修补工具", progress = 0.05f)
        job = scope.launch {
            try {
                run(app, taskId)
            } catch (cancelled: CancellationException) {
                mutable.value = KpmPatchRun(taskId, message = "KPM 修补已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了 KPM 内核修补。", "KPM_PATCH_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "KPM 修补失败：" + (failure.message ?: "未知原因")
                mutable.value = KpmPatchRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "KPM_PATCH_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@KpmPatchWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = KpmPatchRun(taskId, message = "KPM 修补已停止。")
                }
            }
        }
    }

    @Synchronized
    fun cancel() {
        activeProc.getAndSet(null)?.destroyForcibly()
        job?.cancel()
    }

    private suspend fun run(app: Context, id: String) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val factoryBoot = File(workspace, SRC_BOOT)
        check(factoryBoot.isFile && factoryBoot.length() > 0L) {
            "缺少 $SRC_BOOT，请先完成原厂镜像提取。"
        }
        val factorySha = sha256Of(factoryBoot)
        verifyFactoryBootAgainstBackupReport(workspace, factorySha)

        val nativeDir = File(app.applicationInfo.nativeLibraryDir)
        val magiskboot = File(nativeDir, KpmAssets.LIB_MAGISKBOOT)
        val kptools = File(nativeDir, KpmAssets.LIB_KPTOOLS)
        check(magiskboot.isFile && magiskboot.canExecute()) { "缺少或无法执行内置组件(${KpmAssets.LIB_MAGISKBOOT})" }
        check(kptools.isFile && kptools.canExecute()) { "缺少或无法执行内置组件(${KpmAssets.LIB_KPTOOLS})" }

        val workDir = File(app.cacheDir, "kpm-patch-$id")
        if (workDir.exists()) workDir.deleteRecursively()
        check(workDir.mkdirs()) { "无法创建 KPM 临时工作目录" }

        try {
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在准备 KPatch-Next 组件与原厂 boot 副本", progress = 0.14f)
            val kpimg = File(workDir, "kpimg")
            app.assets.open(KpmAssets.KPIMG_ASSET).use { input ->
                FileOutputStream(kpimg).use { output -> input.copyTo(output); output.fd.sync() }
            }
            val kpimgSha = sha256Of(kpimg)
            check(kpimgSha.equals(KpmAssets.KPIMG_SHA256, ignoreCase = true)) {
                "内置 kpimg 校验不匹配(${kpimgSha.take(16)})，安装包可能已损坏"
            }

            val workBoot = File(workDir, "boot.img")
            copyStream(factoryBoot, workBoot)
            log(app, "开始 KPatch-Next(${KpmAssets.KPATCH_NEXT_VERSION}) 修补：源 $SRC_BOOT(${factoryBoot.length()} B，sha256=${factorySha.take(16)})")

            // 1) 解包 boot.img
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在解包原厂 boot.img", progress = 0.28f)
            val unpack = exec(listOf(magiskboot.absolutePath, "unpack", workBoot.absolutePath), workDir, 60_000L)
            check(unpack.exitCode == 0) { "magiskboot 解包失败(exit=${unpack.exitCode})：${unpack.summary()}" }
            val kernel = File(workDir, "kernel")
            check(kernel.isFile && kernel.length() > 0L) { "解包后未找到 kernel 载荷，不支持的 boot 结构" }

            // 2) 核验内核配置 (CONFIG_KALLSYMS_ALL=y 且无内置 CONFIG_KPM=y) 与未修补状态
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在核验内核配置(CONFIG_KALLSYMS_ALL)", progress = 0.44f)
            val cfg = exec(listOf(kptools.absolutePath, "-i", kernel.absolutePath, "-f"), workDir, 45_000L)
            check(cfg.exitCode == 0) { "kptools 读取内核配置失败(exit=${cfg.exitCode})：${cfg.summary()}" }
            KpmPatchPolicy.verifyKernelConfig(cfg.output)?.let { error(it) }

            val preList = exec(listOf(kptools.absolutePath, "-i", kernel.absolutePath, "-l"), workDir, 30_000L)
            check(preList.exitCode == 0) { "kptools 读取内核状态失败(exit=${preList.exitCode})：${preList.summary()}" }
            check(KpmPatchPolicy.isKernelUnpatched(preList.output)) {
                "原厂 kernel 显示已被 KPatch 修补过，拒绝重复注入。"
            }

            // 3) 注入 kpimg
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在注入 KPatch-Next 内核补丁", progress = 0.64f)
            val kernelOri = File(workDir, "kernel.ori")
            check(kernel.renameTo(kernelOri)) { "无法暂存原始 kernel 文件" }
            val patch = exec(
                listOf(kptools.absolutePath, "-p", "-i", kernelOri.absolutePath, "-k", kpimg.absolutePath, "-o", kernel.absolutePath),
                workDir,
                90_000L,
            )
            check(patch.exitCode == 0 && kernel.isFile && kernel.length() > 0L) {
                "kptools 注入失败(exit=${patch.exitCode})：${patch.summary()}"
            }

            val postList = exec(listOf(kptools.absolutePath, "-i", kernel.absolutePath, "-l"), workDir, 30_000L)
            check(postList.exitCode == 0 && KpmPatchPolicy.isKernelPatched(postList.output)) {
                "注入后核验未确认 patched=true，已停止(${postList.summary()})"
            }

            // 4) 重打包 boot.img
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在重打包修补后的 boot.img", progress = 0.84f)
            val repack = exec(listOf(magiskboot.absolutePath, "repack", workBoot.absolutePath), workDir, 60_000L)
            val newBoot = File(workDir, "new-boot.img")
            check(repack.exitCode == 0 && newBoot.isFile && newBoot.length() > 0L) {
                "magiskboot 重打包失败(exit=${repack.exitCode})：${repack.summary()}"
            }
            check(newBoot.length() <= factoryBoot.length()) {
                "修补后的 boot.img(${newBoot.length()} B)超过原厂分区大小(${factoryBoot.length()} B)，已停止。"
            }

            // 5) 原子发布至 TempFiles/PatchedImage/boot.img 并落盘溯源报告
            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在写入 PatchedImage/boot.img", progress = 0.94f)
            val outDir = File(workspace, OUT_DIR)
            check(outDir.isDirectory || outDir.mkdirs()) { "无法创建 $OUT_DIR 目录" }
            val tmpOut = File(outDir, ".$OUT_BOOT.tmp")
            val finalOut = File(outDir, OUT_BOOT)
            copyStream(newBoot, tmpOut)
            val outSha = sha256Of(tmpOut)
            moveAtomic(tmpOut, finalOut)

            val report = JSONObject()
                .put("format", "dashroot-kpm-patch-v1")
                .put("task_id", id)
                .put("created_at_ms", System.currentTimeMillis())
                .put("kpatch_next_version", KpmAssets.KPATCH_NEXT_VERSION)
                .put("kpimg_sha256", kpimgSha)
                .put("source", SRC_BOOT)
                .put("source_sha256", factorySha)
                .put("source_bytes", factoryBoot.length())
                .put("output", "$OUT_DIR/$OUT_BOOT")
                .put("output_sha256", outSha)
                .put("output_bytes", finalOut.length())
            writeReport(workspace, report)

            val msg = "已完成 KPatch-Next(${KpmAssets.KPATCH_NEXT_VERSION}) 内核修补：PatchedImage/boot.img(${finalOut.length()} B，sha256=${outSha.take(16)})。"
            log(app, msg)
            mutable.value = KpmPatchRun(id, succeeded = true, message = msg, progress = 1f)
        } finally {
            runCatching { workDir.deleteRecursively() }
        }
    }

    private fun verifyFactoryBootAgainstBackupReport(workspace: File, factoryBootSha: String) {
        val backupReport = File(File(workspace, "报告"), "factory-backup.json")
        check(backupReport.isFile) { "缺少原厂提取报告(factory-backup.json)，请先完成镜像提取" }
        val expected = runCatching {
            val arr = JSONObject(backupReport.readText(Charsets.UTF_8)).optJSONArray("images")
            var hit = ""
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optString("file") == SRC_BOOT) {
                        hit = obj.optString("sha256")
                        break
                    }
                }
            }
            hit
        }.getOrDefault("")
        check(expected.length == 64 && expected == factoryBootSha) {
            "FactoryImage/boot.img 与原厂提取报告摘要不一致，请重新提取镜像"
        }
    }

    private data class ExecResult(val exitCode: Int, val output: String) {
        fun summary(): String = output.trim().lines().takeLast(3).joinToString(" | ").take(240)
    }

    private fun exec(argv: List<String>, dir: File, timeoutMs: Long): ExecResult {
        val proc = ProcessBuilder(argv)
            .directory(dir)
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
            val done = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!done) {
                proc.destroyForcibly()
                reader.join(500)
                error("工具执行超时(${timeoutMs / 1000}s)：${argv.firstOrNull()}")
            }
            reader.join(1000)
            return ExecResult(proc.exitValue(), buf.toString(Charsets.UTF_8.name()))
        } finally {
            activeProc.compareAndSet(proc, null)
        }
    }

    private fun copyStream(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                }
                output.fd.sync()
            }
        }
    }

    private fun moveAtomic(src: File, dst: File) {
        try {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: Exception) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(1 shl 20)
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
        moveAtomic(tmp, target)
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "KPM_PATCH") }
    }
}
