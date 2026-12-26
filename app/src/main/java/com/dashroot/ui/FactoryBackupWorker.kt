package com.dashroot.ui

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

internal data class BackupRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val fastTrackAosp: Boolean = false,
    val trustSummary: String = "",
)

/** Process-owned work survives Activity recreation. Process death never restarts an image extraction. */
internal object FactoryBackupWorker {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(BackupRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(context: Context, id: String, slot: BootSlot, version: String) {
        if (mutable.value.taskId == id) return
        check(!mutable.value.running) { "上一轮镜像提取仍在结束，请稍后重试" }
        val app = context.applicationContext
        mutable.value = BackupRun(id, running = true, message = "正在准备提取当前槽分区镜像")
        job = scope.launch {
            fun record(outcome: String, detail: String = "", manifest: String? = null) {
                try {
                    val report = JSONObject().put("task_id", id).put("slot", slot.label).put("firmware", version)
                        .put("state", outcome).put("detail", detail).put("timestamp_ms", System.currentTimeMillis())
                    if (manifest != null) report.put("manifest", JSONObject(manifest))
                    TaskHistory.get(app).recordAttempt(id, report)
                } catch (_: android.database.SQLException) {
                    JournalQueue.enqueue(app) { it.append("本轮详细提取报告未能写入本地历史库", "HISTORY_WARNING") }
                }
            }
            try {
                record("started")
                val workspace = WorkspacePaths.prepare(app)
                val tag = ExportSlotTag(slot, android.os.Build.FINGERPRINT, id)
                val lease = acquireExportLock()
                try {
                    val report = File(workspace, "报告/factory-backup.json")
                    val incomplete = File(workspace, "报告/factory-backup.incomplete")
                    val images = FactoryBackupEngine(RootPartitionSource()).export(workspace, slot, id,
                        onProgress = { message ->
                            readOtaState(authorized = true).pause?.let { error(it) }
                            mutable.value = BackupRun(id, running = true, message = message)
                            JournalQueue.enqueue(app) { it.append(message, "BACKUP") }
                        },
                        beforePublish = {
                            readOtaState(authorized = true).pause?.let { error(it) }
                            Files.deleteIfExists(File(workspace, ExportSlotTag.NAME).toPath())
                            AtomicFile(report).delete()
                            incomplete.writeText("$id\n${slot.label}\n", Charsets.UTF_8)
                        })
                    val records = JSONArray()
                    images.forEach {
                        records.put(JSONObject().put("partition", it.partition).put("file", "${ExportSlotTag.FACTORY_DIR}/${it.filename}")
                            .put("bytes", it.size).put("sha256", it.sha256))
                    }
                    // 无条件对本次实际导出的全部镜像做独立回读校验（即便可选分区缺席也不跳过），
                    // 全部通过后再发布槽位标签并清除未完成标记，避免校验失败留下已发布假象。
                    verifyMaterialFiles(
                        workspace, slot,
                        images.map { MaterialRecord(it.partition, it.filename, it.size, it.sha256) },
                        allowMissingOptional = true,
                    )
                    // 校验完原厂镜像后执行 9 道密码学信任链探针（零版本号白名单，含 abl.img 信任锚与 A17 vbmeta_system 动态归属）：
                    // UNKNOWN 代表镜像缺失/损坏/验签或归属异常，必须直接阻断，绝不带病当双阶段写入。
                    val testkeyBlob = app.assets.open("testkey_rsa4096.pk8").use {
                        AvbResign.pubBlob(AvbResign.loadKey(it))
                    }
                    val testkeySha1 = AvbResign.sha1Hex(testkeyBlob)
                    val bundledAblSha256 = runCatching {
                        app.assets.open("abl/abl_259_aosp.img").use { stream ->
                            val md = java.security.MessageDigest.getInstance("SHA-256")
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = stream.read(buf)
                                if (n <= 0) break
                                md.update(buf, 0, n)
                            }
                            md.digest().joinToString("") { "%02x".format(it) }
                        }
                    }.getOrNull()
                    val trust = BuildRoutePolicy.resolve(
                        probe = AospTrustProbe.evaluate(
                            factoryDir = File(workspace, ExportSlotTag.FACTORY_DIR),
                            expectedTestkeySha1 = testkeySha1,
                            expectedPublicKeyBlob = testkeyBlob,
                            bundledAospAblSha256 = bundledAblSha256,
                            requireAblCheck = true,
                        ),
                    )
                    check(!trust.isBlocked) {
                        "原厂镜像密码学核验未通过，已阻断流程：${trust.reason}"
                    }
                    val json = JSONObject().put("format", "dashroot-factory-backup-v1")
                        .put("task_id", id).put("running_slot_at_start", slot.label)
                        .put("firmware", version).put("model", android.os.Build.MODEL)
                        .put("completed_at_ms", System.currentTimeMillis())
                        .put("overwrite_policy", "replace")
                        .put("build_route", trust.route.wireName)
                        .put("trust_verdict", trust.verdict.wireName)
                        .put("init_boot_hash_owner", trust.initBootHashOwner)
                        .put("init_boot_has_footer", trust.initBootHasFooter)
                        .put("abl_trusts_aosp", trust.ablTrustsAospTestkey)
                        .put("abl_status", trust.ablStatus)
                        .put("vbmeta_key_sha1", trust.vbmetaKeySha1)
                        .put("vbmeta_key_bits", trust.vbmetaKeyBits)
                        .put("images", records).toString(2)
                    val atomic = AtomicFile(report)
                    val stream = atomic.startWrite()
                    try { stream.write(json.toByteArray(Charsets.UTF_8)); atomic.finishWrite(stream) }
                    catch (failure: Exception) { atomic.failWrite(stream); throw failure }
                    check(readRunningSlot().slot == slot) { "发布标签前无法确认本次运行槽" }
                    tag.publish(workspace)
                    if (incomplete.exists() && !incomplete.delete()) {
                        Files.deleteIfExists(File(workspace, ExportSlotTag.NAME).toPath())
                        error("无法清除镜像提取的未完成标记")
                    }
                    JournalQueue.enqueue(app) {
                        it.append(trust.reason, if (trust.isSingleStage) "ROUTE_FAST_TRACK" else "ROUTE_TWO_STAGE")
                    }
                    val routeTail = if (trust.isSingleStage) {
                        "检测到当前系统原生采用 AOSP 信任链(${trust.vbmetaKeySha1.take(12)})，已自动切换为单阶段直通：将跳过换 ABL 与中间重启，直接修补并固化。"
                    } else {
                        "将按标准两阶段流程继续。"
                    }
                    val message = "已从 ${slot.label} 槽提取 ${images.size} 个分区镜像，大小和 SHA-256 回读校验通过。$routeTail"
                    record("completed", message, json)
                    JournalQueue.enqueue(app) { it.append(message, "BACKUP_OK") }
                    mutable.value = BackupRun(
                        taskId = id,
                        succeeded = true,
                        message = message,
                        fastTrackAosp = trust.isSingleStage,
                        trustSummary = trust.reason,
                    )
                } finally { lease.close() }
            } catch (cancelled: CancellationException) {
                mutable.value = BackupRun(id, message = "镜像提取已停止。请重新执行本步骤，完成整组校验后才能继续。")
                record("cancelled", "提取已取消")
                JournalQueue.enqueue(app) { it.append("用户停止了镜像提取。", "BACKUP_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "镜像提取未完成：${failure.message ?: "读取失败"}"
                mutable.value = BackupRun(id, message = message)
                record("failed", message)
                JournalQueue.enqueue(app) { it.append(message, "BACKUP_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@FactoryBackupWorker) {
                if (cause is CancellationException && mutable.value.taskId == id && mutable.value.running) {
                    mutable.value = BackupRun(id, message = "镜像提取已停止，请重新执行本步骤。")
                }
            }
        }
    }

    @Synchronized
    fun cancel() { job?.cancel() }
}
