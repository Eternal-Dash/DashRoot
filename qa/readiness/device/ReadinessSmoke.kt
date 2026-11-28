package com.dashroot.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

class ReadinessSmoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = Bundle()
        val ctx = targetContext
        val root = java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(), "material-test").toFile()
        try {
            val uri = managerInstallerIntent(ctx)
            check(uri.action == Intent.ACTION_VIEW && uri.type == "application/vnd.android.package-archive")
            check(uri.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            val md = MessageDigest.getInstance("SHA-256")
            ctx.contentResolver.openInputStream(checkNotNull(uri.data))!!.use { input ->
                val b = ByteArray(65536)
                while (true) {
                    val count = input.read(b)
                    if (count < 0) break
                    md.update(b, 0, count)
                }
            }
            check(md.digest().hexDigest() == "b4a059ace71de2fa65cc7f12b1c58d55fc23ab25e057ee4230ce779742abe450")
            result.putString("manager", "content URI, MIME and pinned release SHA-256 OK")
            result.putString("power", readPower(ctx).label)
            runBlocking {
                result.putString("ota", readOtaState().name)
                val slot = checkNotNull(readRunningSlot().slot)
                val tag = ExportSlotTag(slot, Build.FINGERPRINT, "device-smoke")
                val dir = File(root, "FactoryImage").also { check(it.mkdirs()) }
                val items = JSONArray()
                for (base in factoryPartitionBases) {
                    val file = File(dir, "$base.img").apply { writeText("synthetic $base") }
                    items.put(JSONObject().put("partition", base + slot.suffix).put("file", "FactoryImage/${file.name}")
                        .put("bytes", file.length()).put("sha256", MessageDigest.getInstance("SHA-256").digest(file.readBytes()).hexDigest()))
                }
                val report = File(File(root, "报告").also { check(it.mkdirs()) }, "factory-backup.json")
                val json = JSONObject().put("format", "dashroot-factory-backup-v1").put("task_id", tag.attempt)
                    .put("running_slot_at_start", slot.label).put("firmware", "test").put("images", items)
                report.writeText(json.toString())
                tag.publish(root)
                check(verifyPublishedMaterials(root, tag, "test").size == 6)
                File(dir, "boot.img").writeText("synthetic Boot")
                check(runCatching { verifyPublishedMaterials(root, tag, "test") }.isFailure)
                File(dir, "boot.img").writeText("synthetic boot")
                report.writeText(json.put("task_id", "stale").toString())
                check(runCatching { verifyPublishedMaterials(root, tag, "test") }.isFailure)
                result.putString("materials", "valid six, same-size corruption and stale task checked")
            }
            val history = TaskHistory.get(ctx)
            history.append("smoke", JSONObject().put("kind", "test"))
            history.recordAttempt("smoke", JSONObject().put("state", "failed"))
            val output = File(root, "history.zip")
            history.exportTo(output)
            java.util.zip.ZipFile(output).use { zip ->
                check(zip.getEntry("tasks/smoke.jsonl") != null)
                val report = zip.getEntry("attempts/smoke.json")
                check(JSONObject(zip.getInputStream(report).bufferedReader().use { it.readText() }).getString("state") == "failed")
            }
            result.putString("history", "per-task log and failure report archive OK")
            result.putString("check", "PASS")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("check", "FAIL " + e.stackTraceToString().take(1800))
            finish(Activity.RESULT_CANCELED, result)
        } finally { root.deleteRecursively() }
    }
}
