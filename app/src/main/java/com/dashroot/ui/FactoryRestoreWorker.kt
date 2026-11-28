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
import java.io.File
import java.util.concurrent.TimeUnit

internal data class RestoreRun(
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * 一键恢复原厂：把 TempFiles/FactoryImage 里的六个镜像写回当前运行槽的分区。
 *
 * 约束：
 *   - 目标槽 = 本次运行槽（A 刷 A、B 刷 B），不切槽、不碰另一槽；
 *   - 写前先把当前分区整份备份到 TempFiles/Backup/<槽>/，备份失败就不写；
 *   - 顺序：abl → vbmeta → vbmeta_system → boot → init_boot → recovery；
 *   - 每个分区写完读回算 sha256，不一致就立刻停下并报出是哪个分区。
 *
 * 这是不可逆操作，调用前必须由用户确认（界面负责）。
 */
internal object FactoryRestoreWorker {

    private val ORDER = listOf("abl", "vbmeta", "vbmeta_system", "boot", "init_boot", "recovery")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(RestoreRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(context: Context) {
        check(!mutable.value.running) { "上一轮恢复仍在进行" }
        val app = context.applicationContext
        mutable.value = RestoreRun(running = true, message = "正在准备恢复", progress = 0f)
        job = scope.launch {
            try {
                run(app)
            } catch (cancelled: CancellationException) {
                mutable.value = RestoreRun(message = "恢复已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了原厂恢复。", "RESTORE_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "恢复失败：" + (failure.message ?: "未知原因")
                mutable.value = RestoreRun(message = message)
                JournalQueue.enqueue(app) { it.append(message, "RESTORE_FAILED") }
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(app: Context) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val factory = File(workspace, ExportSlotTag.FACTORY_DIR)
        val slot = readRunningSlot().slot ?: error("无法确认当前运行槽，已停止")
        val suffix = slot.suffix
        log(app, "目标槽：" + slot.label + "(" + suffix + ")")

        val missing = ORDER.filterNot { File(factory, it + ".img").isFile }
        check(missing.isEmpty()) {
            "FactoryImage 缺少：" + missing.joinToString("、") { it + ".img" } + "，整组不写。"
        }

        val backupDir = File(workspace, "Backup/" + slot.label)
        check(backupDir.isDirectory || backupDir.mkdirs()) { "无法创建备份目录" }

        val total = ORDER.size * 2
        var step = 0
        for (part in ORDER) {
            val node = "/dev/block/by-name/" + part + suffix
            val src = File(factory, part + ".img")
            val size = src.length()
            check(size > 0) { part + ".img 是空文件" }

            val partitionSize = su("blockdev --getsize64 " + node).trim().toLongOrNull()
                ?: error(part + " 分区不可读(" + node + ")")
            check(size <= partitionSize) {
                part + " 镜像 " + size + " B 超过分区 " + partitionSize + " B"
            }

            mutable.value = mutable.value.copy(
                message = "正在备份 " + part + "(" + slot.label + " 槽)",
                progress = step.toFloat() / total,
            )
            val backup = File(backupDir, part + ".img")
            suOrThrow("dd if=" + node + " of=" + backup.absolutePath + " bs=1048576 conv=fsync")
            check(backup.length() == partitionSize) { part + " 备份不完整，已停止" }
            val backupSha = su("sha256sum " + backup.absolutePath).substringBefore(' ').trim()
            log(app, part + " 已备份到 Backup/" + slot.label + "/" + part + ".img(" + backupSha.take(16) + ")")
            step++

            mutable.value = mutable.value.copy(
                message = "正在写入 " + part,
                progress = step.toFloat() / total,
            )
            val srcSha = su("sha256sum " + src.absolutePath).substringBefore(' ').trim()
            suOrThrow("dd if=" + src.absolutePath + " of=" + node + " bs=1048576 conv=fsync")
            val readBack = su("head -c " + size + " " + node + " | sha256sum").substringBefore(' ').trim()
            check(readBack == srcSha) {
                part + " 读回不一致(期望 " + srcSha.take(16) + "，实际 " + readBack.take(16) + ")，已停止"
            }
            log(app, part + " 写入并读回一致(" + srcSha.take(16) + ")")
            step++
        }

        val message = "已把 FactoryImage 的六个镜像写回 " + slot.label + " 槽；每个分区都做了备份与读回校验。"
        mutable.value = RestoreRun(succeeded = true, message = message, progress = 1f)
        JournalQueue.enqueue(app) { it.append(message, "RESTORE_OK") }
    }

    private fun suOrThrow(command: String) {
        val out = su(command)
        check(!out.contains("No such file") && !out.contains("Permission denied")) {
            "命令失败：" + command + "；输出：" + out.take(120)
        }
    }

    private fun su(command: String): String {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { it.readText() }
        if (!process.waitFor(10, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            error("命令超时：" + command)
        }
        return text
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "RESTORE") }
    }
}
