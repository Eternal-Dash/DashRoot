package com.dashroot.ui

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 步骤日志落盘：每条检查点事件都镜像一行到 TempFiles/Log/steps.jsonl。
 *
 * 约定：
 *   - 写入方只有 JournalQueue 的单线程执行器，这里不再排队，只做追加；
 *   - 文件是给人看的副本，权威记录仍是检查点与任务历史库；
 *   - 目录不可写（没授权、SD 卡只读）时静默放弃，日志镜像不能拖垮主流程；
 *   - 超过 8 MiB 就整份归档到 Log/archive/，避免单文件无限增长。
 */
internal object LogStore {

    private const val EVENTS = "steps.jsonl"
    private const val ARCHIVE_DIR = "archive"
    private const val MAX_BYTES = 8L * 1024 * 1024

    private val utc: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
    private val lock = Any()

    fun dir(): File = WorkspacePaths.logDir()

    /** 导出读取的实时日志文件；不存在时返回不存在也不报错。 */
    fun eventsFile(): File = File(dir(), EVENTS)

    fun append(taskId: String?, entry: WorkflowLogEntry) {
        val line = JSONObject()
            .put("timestamp_ms", entry.timestamp)
            .put("timestamp_utc", utc.format(Instant.ofEpochMilli(entry.timestamp)))
            .put("task", taskId ?: JSONObject.NULL)
            .put("type", entry.kind)
            .put("flow", entry.flowName)
            .put("message", entry.message)
            .toString() + "\n"
        synchronized(lock) {
            runCatching {
                val directory = dir()
                if (!directory.isDirectory && !directory.mkdirs()) return@synchronized
                val target = File(directory, EVENTS)
                if (target.isFile && target.length() > MAX_BYTES) rotate(directory, target)
                FileOutputStream(target, true).use { it.write(line.toByteArray(Charsets.UTF_8)) }
            }
        }
    }

    private fun rotate(directory: File, current: File) {
        val archive = File(directory, ARCHIVE_DIR)
        if (!archive.isDirectory && !archive.mkdirs()) return
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(Instant.now())
        val pending = File(directory, "." + EVENTS + ".rotating")
        if (!current.renameTo(pending)) return
        if (!pending.renameTo(File(archive, "steps-" + stamp + ".jsonl"))) pending.delete()
    }
}
