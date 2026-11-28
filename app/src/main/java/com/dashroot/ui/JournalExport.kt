package com.dashroot.ui

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 导出日志 = 把 TempFiles/Log 这一个目录只读打包。
 *
 * 约束：
 *   - 原件只被读取：不改名、不搬走、不裁剪、不删除；
 *   - 压缩包落在 Log/export/，不再往 Log 根目录里塞文件；
 *   - 包内固定三段：log/（Log 目录的只读副本）、journal/events.json（事件快照）、
 *     history/（任务历史库与提取报告）。
 */
@Composable
internal fun rememberJournalExporter(): () -> Unit {
    val app = LocalContext.current.applicationContext
    var waiting by rememberSaveable { mutableStateOf(false) }
    val requestAccess = rememberWorkspacePermissionRequest { granted ->
        if (waiting) {
            waiting = false
            if (granted) JournalExportWorker.export(app)
            else Toast.makeText(app, "未获得文件访问权限，日志仍保存在应用内。", Toast.LENGTH_LONG).show()
        }
    }
    return {
        if (!waiting) {
            waiting = true
            requestAccess()
        }
    }
}

/** Process-owned work survives Activity recreation and retains no Activity or view. */
private object JournalExportWorker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun export(context: Context) {
        val app = context.applicationContext
        scope.launch {
            val saved = try {
                buildArchive(app)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ""
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(app,
                    if (saved.isNotEmpty()) "日志已打包：" + saved else "日志未能写入，保存在应用内的记录可以重新导出",
                    if (saved.isNotEmpty()) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            }
        }
    }

    private suspend fun buildArchive(app: Context): String {
        // 打包过程中不写 Log：快照只读取现有内容，原件一个字节都不改。
        val entries = JournalQueue.entries(app)
        val report = buildJournalReport(app, entries)
        val workspace = WorkspacePaths.prepare(app)
        val logDir = File(workspace, WorkspacePaths.LOG_DIR)
        val exportDir = File(logDir, "export")
        check(exportDir.isDirectory || exportDir.mkdirs()) { "无法创建 Log/export" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date()) + "-" +
            UUID.randomUUID().toString().take(8)
        val target = File(exportDir, "DashRoot-logs-" + stamp + ".zip")
        val pending = File(exportDir, ".DashRoot-logs-" + stamp + ".tmp")
        try {
            FileOutputStream(pending).use { out ->
                ZipOutputStream(BufferedOutputStream(out)).use { zip ->
                    zip.putNextEntry(ZipEntry("journal/events.json"))
                    zip.write((report + "\n").toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                    TaskHistory.get(app).writeEntries(zip, "history/")
                    addLogTree(zip, logDir, exportDir)
                }
            }
            Files.move(pending.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
        val saved = WorkspacePaths.root().name + "/" + WorkspacePaths.LOG_DIR + "/export/" + target.name
        // 打完之后才记一条：快照是导出前的状态，日志文件只追加、不回改。
        JournalQueue.enqueue(app) { it.append("用户导出日志：已只读打包到 " + saved, "LOG_EXPORT") }
        return saved
    }

    /** 只读遍历：跳过导出目录本身，避免压缩包把自己打进去。 */
    private fun addLogTree(zip: ZipOutputStream, logDir: File, exportDir: File) {
        val root = logDir.absoluteFile
        root.walkTopDown()
            .onEnter { it.absoluteFile != exportDir.absoluteFile }
            .filter { it.isFile && !it.name.startsWith(".") }
            .sortedBy { it.absolutePath }
            .forEach { file ->
                zip.putNextEntry(ZipEntry("log/" + file.relativeTo(root).invariantSeparatorsPath))
                file.inputStream().use { input -> input.copyTo(zip) }
                zip.closeEntry()
            }
    }
}

/** Retains the recorded diagnostics verbatim. These may contain sensitive exit descriptions. */
private fun buildJournalReport(context: Context, entries: List<WorkflowLogEntry>): String {
    val stamp = stampUtc()
    @Suppress("DEPRECATION")
    val appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    val device = JSONObject()
        .put("manufacturer", Build.MANUFACTURER.orEmpty())
        .put("model", Build.MODEL.orEmpty())
        .put("build_display", Build.DISPLAY.orEmpty())
        .put("android_release", Build.VERSION.RELEASE.orEmpty())
        .put("android_sdk", Build.VERSION.SDK_INT)
    val events = JSONArray()
    entries.forEach { entry ->
        val record = journalRecord(entry, stamp)
        entry.reasonCode?.let { record.put("exit_reason_code", it) }
        entry.reasonDescription?.let { record.put("exit_description", it) }
        events.put(record)
    }
    return JSONObject()
        .put("format", "dashroot-journal-v1")
        .put("generated_at_utc", stamp.format(Date()))
        .put("log_dir", WorkspacePaths.LOG_DIR)
        .put("app_package", context.packageName)
        .put("app_version", appVersion ?: JSONObject.NULL)
        .put("device", device)
        .put("event_count", entries.size)
        .put("events", events)
        .toString(2)
}

internal fun stampUtc(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
    timeZone = TimeZone.getTimeZone("UTC")
}

private fun journalRecord(entry: WorkflowLogEntry, stamp: SimpleDateFormat): JSONObject = JSONObject()
    .put("timestamp_ms", entry.timestamp)
    .put("timestamp_utc", stamp.format(Date(entry.timestamp)))
    .put("type", entry.kind)
    .put("message", entry.message)
    .put("flow", entry.flowName)
