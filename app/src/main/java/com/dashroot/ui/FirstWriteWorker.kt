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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

internal data class WriteFirstRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * ReSignedImage 目录的内容 → 要写哪些分区。
 * 只认第一阶段那六个分区名；目录里混进别的东西就整组拒绝，绝不"挑认识的那几个写"。
 */
internal object FirstWritePlan {
    val ORDER = listOf("abl", "vbmeta", "vbmeta_system", "boot", "init_boot", "recovery")

    /** 这四份必须是本轮 testkey 签名的 AVB 镜像；init_boot 不是签名格式，abl 是 QCOM 容器，都不检查。 */
    val AVB_SIGNED = setOf("vbmeta", "vbmeta_system", "boot", "recovery")

    fun build(names: Collection<String>): List<String> {
        val files = names.filter { !it.startsWith(".") }.sorted()
        check(files.isNotEmpty()) { "ReSignedImage 里没有可写入的镜像，请先完成重签。" }
        val parts = files.map { name ->
            check(name.endsWith(".img")) { "ReSignedImage 里有非镜像文件：" + name }
            val part = name.removeSuffix(".img")
            check(part in ORDER) { "ReSignedImage 里有不属于第一阶段的分区：" + name }
            part
        }
        return ORDER.filter { it in parts }
    }
}

/**
 * 第一阶段写入：把 TempFiles/ReSignedImage 里的镜像写到**当前运行槽**的对应分区。
 *
 * 约束：
 *   - 目标槽 = 本次运行槽（A 写 A、B 写 B），不切槽、不碰另一槽；
 *   - 写前整组体检：分区存在、尺寸放得下、四份 AVB 镜像必须是本轮 testkey 签名；
 *   - 每个分区先整份备份到 TempFiles/Backup/<槽>/first-<分区>.img，备份不完整就不写；
 *   - 顺序：abl → vbmeta → vbmeta_system → boot → init_boot → recovery；
 *   - 写完读回算 sha256，不一致立刻停下并报出是哪个分区。
 */
internal object FirstWriteWorker {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(WriteFirstRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(
        context: Context,
        taskId: String,
        expectedResignTaskId: String = "",
        manager: String = ManagerCatalog.default.legacyKey,
    ) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮写入仍在进行" }
        val app = context.applicationContext
        val selectedManager = supportedManager(manager)
        mutable.value = WriteFirstRun(taskId, running = true, message = "正在核对 ReSignedImage", progress = 0f)
        job = scope.launch {
            try {
                run(app, taskId, expectedResignTaskId, selectedManager)
            } catch (cancelled: CancellationException) {
                mutable.value = WriteFirstRun(taskId, message = "写入已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了第一阶段写入。", "WRITE1_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "写入失败：" + (failure.message ?: "未知原因")
                mutable.value = WriteFirstRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "WRITE1_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@FirstWriteWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = WriteFirstRun(taskId, message = "写入已停止。")
                }
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(
        app: Context,
        id: String,
        expectedResignTaskId: String,
        selectedManager: String,
    ) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val source = File(workspace, "ReSignedImage")
        check(source.isDirectory) { "ReSignedImage 目录不存在，请先完成重签。" }
        val slot = readRunningSlot().slot ?: error("无法确认当前运行槽，已停止")
        val suffix = slot.suffix
        val parts = FirstWritePlan.build(source.listFiles()?.map { it.name } ?: emptyList())
        log(app, "目标槽：" + slot.label + "(" + suffix + ")，本轮要写：" + parts.joinToString("、"))
        if ("abl" !in parts) log(app, "提示：ReSignedImage 里没有 abl.img，本轮不写入 ABL 分区。")

        val expectedKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
            .let { AvbResign.sha1Hex(AvbResign.pubBlob(it)) }
        val vbmetaFile = File(source, "vbmeta.img")
        val vbmetaSystemChainSha1 = if (vbmetaFile.isFile) {
            runCatching {
                AvbTool.descriptors(vbmetaFile)
                    .firstOrNull { it.tag == 4 && it.partitionName == "vbmeta_system" && it.publicKey.isNotEmpty() }
                    ?.let { AvbResign.sha1Hex(it.publicKey) }
            }.getOrNull()
        } else null
        // 必须有完整的本轮重签报告，且 ReSignedImage 目录内容与报告 1:1 一致、溯源到当前原厂备份、包含全部必选核心分区，
        // 防止中途中断留下的残缺目录或上一轮旧任务残留被当成完整阶段一写入。
        val (reported, expectsAbl) = requireResignDigests(workspace, expectedResignTaskId)
        val mandatory = if (expectsAbl) {
            setOf("abl", "vbmeta", "vbmeta_system", "boot", "init_boot")
        } else {
            setOf("vbmeta", "vbmeta_system", "boot", "init_boot")
        }
        val missingMandatory = mandatory.filterNot { it in parts }
        check(missingMandatory.isEmpty()) {
            "ReSignedImage 缺少第一阶段必选分区：" + missingMandatory.joinToString("、") + "，整组不写。"
        }
        check(expectsAbl || "abl" !in parts) {
            "重签报告声明不替换 ABL，但 ReSignedImage 中出现了 abl.img，整组不写。"
        }
        check(parts.toSet() == reported.keys) {
            "ReSignedImage 目录分区(${parts.joinToString("、")})与重签报告(${reported.keys.sorted().joinToString("、")})不一致，请重新执行重签。"
        }

        // 整组体检：任何一项不过就整组不写，避免"写了一半才发现不合规"。
        val plan = parts.map { part ->
            val file = File(source, part + ".img")
            check(file.length() > 0) { part + ".img 是空文件" }
            val node = "/dev/block/by-name/" + part + suffix
            val capacity = SuShell.run("blockdev --getsize64 " + node).trim().toLongOrNull()
                ?: error(part + " 分区不可读(" + node + ")")
            check(file.length() <= capacity) {
                part + ".img 的 " + file.length() + " B 超过分区 " + capacity + " B"
            }
            if (part in FirstWritePlan.AVB_SIGNED) {
                val info = runCatching { AvbResign.inspect(file) }
                    .getOrElse { error(part + ".img 不是 AVB 镜像：" + (it.message ?: "无法解析")) }
                check(info.avb && info.signed) { part + ".img 未签名，写进去会导致校验失败，已停止。" }
                val allowedNon4096System = part == "vbmeta_system" &&
                    info.keyBits != 4096 &&
                    vbmetaSystemChainSha1 != null &&
                    info.keySha1.equals(vbmetaSystemChainSha1, ignoreCase = true)
                check(info.keySha1 == expectedKey || allowedNon4096System) {
                    part + ".img 的公钥不是本轮 testkey(" + info.keySha1.take(16) + ")，写入会导致无法启动，已停止。"
                }
                check(AvbResign.verify(file)) { part + ".img 签名自检未通过，已停止。" }
            }
            val sha = sha256Of(file)
            check(sha.length == 64) { part + ".img 摘要读取失败，已停止" }
            val recorded = reported[part] ?: error(part + ".img 未在重签报告登记，已停止。")
            check(recorded == sha) { part + ".img 与重签报告登记的摘要不一致，可能只写了一半，已停止。" }
            PlanEntry(part, file, file.length(), capacity, node, sha)
        }
        mutable.value = mutable.value.copy(message = "整组核对通过，开始整组备份", progress = 0.05f)
        log(app, "整组核对通过(分区尺寸、清单与签名)，先完成整组备份再开始写入")

        val backupDir = File(workspace, "Backup/" + slot.label)
        check(backupDir.isDirectory || backupDir.mkdirs()) { "无法创建备份目录" }

        val total = plan.size * 2
        var step = 0
        val backupRelByPart = LinkedHashMap<String, String>()
        // 第一阶段：在写入任何分区之前先完成全部目标分区的备份与校验；
        // 若首次原始备份（first-<part>.img）已完整存在，重试绝不覆盖原始备份，而是另存带任务前缀的快照。
        for (entry in plan) {
            currentCoroutineContext().ensureActive()
            val part = entry.part
            PartitionGuard.requirePower(app, part)
            mutable.value = mutable.value.copy(
                message = "正在备份 " + part + "(" + slot.label + " 槽)",
                progress = 0.05f + 0.9f * step / total,
            )
            val baseline = File(backupDir, "first-" + part + ".img")
            val targetName = if (baseline.isFile && baseline.length() == entry.capacity) {
                "first-" + id.take(8) + "-" + part + ".img"
            } else {
                "first-" + part + ".img"
            }
            val backup = File(backupDir, targetName)
            val backupTmp = File(backupDir, "." + targetName + ".tmp")
            if (backupTmp.exists()) backupTmp.delete()
            SuShell.orThrow("dd if=" + entry.node + " of=" + backupTmp.absolutePath + " bs=1048576 conv=fsync")
            check(backupTmp.isFile && backupTmp.length() == entry.capacity) { part + " 备份不完整，已停止" }
            Files.move(backupTmp.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            backupRelByPart[part] = "Backup/" + slot.label + "/" + targetName
            step++
            log(app, part + " 已备份到 Backup/" + slot.label + "/" + targetName)
        }

        // 首写前做最后一次整组取消、电源与源摘要核对；一旦进入连续写入阶段，不再因普通取消在分区之间中途停下，
        // 避免留下新旧混合不可启动槽位。
        currentCoroutineContext().ensureActive()
        PartitionGuard.requirePower(app, "第一阶段整组写入")
        for (entry in plan) {
            check(sha256Of(entry.file) == entry.sha) { entry.part + ".img 在写入前发生变化，已停止" }
        }

        // 第二阶段：整组备份全部通过后，连续完成整组写入与读回校验。
        val records = JSONArray()
        for (entry in plan) {
            val part = entry.part
            mutable.value = mutable.value.copy(
                message = "正在写入 " + part,
                progress = 0.05f + 0.9f * step / total,
            )
            val srcSha = entry.sha
            // 镜像比分区小时，先把尾部清零再写，避免分区尾残留旧数据。
            val tailZeroed = PartitionGuard.zeroTail(entry.node, entry.size, entry.capacity)
            SuShell.orThrow("dd if=" + entry.file.absolutePath + " of=" + entry.node + " bs=1048576 conv=fsync")
            val readBack = SuShell.run("head -c " + entry.size + " " + entry.node + " | sha256sum")
                .substringBefore(' ').trim()
            check(readBack == srcSha) {
                part + " 读回不一致(期望 " + srcSha.take(16) + "，实际 " + readBack.take(16) + ")，已停止"
            }
            step++
            records.put(JSONObject()
                .put("partition", part)
                .put("node", entry.node)
                .put("file", "ReSignedImage/" + entry.file.name)
                .put("bytes", entry.size)
                .put("partition_bytes", entry.capacity)
                .put("sha256", srcSha)
                .put("backup", backupRelByPart[part] ?: ("Backup/" + slot.label + "/first-" + part + ".img"))
                .put("tail_zeroed_bytes", tailZeroed)
                .put("readback_verified", true))
            log(app, part + " 已写入并读回一致(" + srcSha.take(16) + ")" +
                if (tailZeroed > 0) "，尾部清零 " + tailZeroed + " B" else "")
        }

        writeReport(workspace, id, slot, parts, records)
        StageProgress.markStageOneBuilt(app, slot, manager = selectedManager)
        val message = "已把 ReSignedImage 的 " + plan.size + " 个镜像写入 " + slot.label +
            " 槽；每个分区都先备份再读回校验。"
        mutable.value = WriteFirstRun(id, succeeded = true, message = message, progress = 1f)
        JournalQueue.enqueue(app) { it.append(message, "WRITE1_OK") }
    }

    private class PlanEntry(
        val part: String,
        val file: File,
        val size: Long,
        val capacity: Long,
        val node: String,
        val sha: String,
    )

    /** 强制读取并解析报告/resign.json 的登记摘要，并绑定当前任务 ID 与原厂备份 vbmeta 摘要；缺失或失配时拒绝写入。 */
    private fun requireResignDigests(workspace: File, expectedResignTaskId: String): Pair<Map<String, String>, Boolean> {
        val report = File(File(workspace, "报告"), "resign.json")
        check(report.isFile) { "缺少重签报告(resign.json)，请重新执行第一阶段重签。" }
        val json = runCatching { JSONObject(report.readText(Charsets.UTF_8)) }
            .getOrElse { error("重签报告(resign.json)已损坏，请重新执行第一阶段重签。") }
        if (expectedResignTaskId.isNotBlank()) {
            check(json.optString("task_id") == expectedResignTaskId) {
                "ReSignedImage 不是本轮重签的产物，请重新执行重签。"
            }
        }
        check(json.has("abl_asset")) { "重签报告缺少 abl_asset 计划字段，请重新执行第一阶段重签。" }
        val ablAssetVal = json.optString("abl_asset").trim()
        check(ablAssetVal.isNotEmpty()) { "重签报告的 abl_asset 计划为空，请重新执行第一阶段重签。" }
        val expectsAbl = ablAssetVal != "none"
        val images = json.optJSONArray("images") ?: error("重签报告缺少 images 清单，请重新执行重签。")
        val map = LinkedHashMap<String, String>()
        var resignVbmetaSourceSha = ""
        for (index in 0 until images.length()) {
            val record = images.optJSONObject(index) ?: continue
            val part = record.optString("partition")
            val sha = record.optString("sha256")
            check(part.isNotBlank() && sha.length == 64) { "重签报告存在无效条目，请重新执行重签。" }
            check(part !in map) { "重签报告存在重复分区条目($part)，已停止。" }
            if (part == "vbmeta") resignVbmetaSourceSha = record.optString("source_sha256")
            map[part] = sha
        }
        check(map.isNotEmpty()) { "重签报告没有可用镜像记录，请重新执行重签。" }
        // 溯源绑定当前原厂备份：避免把旧固件/旧任务的整组 ReSignedImage + 旧 resign.json 写入当前设备。
        val backupReport = File(File(workspace, "报告"), "factory-backup.json")
        check(backupReport.isFile) { "缺少原厂提取报告(factory-backup.json)，请重新提取镜像。" }
        val backupVbSha = runCatching {
            val arr = JSONObject(backupReport.readText(Charsets.UTF_8)).optJSONArray("images")
            if (arr == null) "" else (0 until arr.length())
                .mapNotNull { arr.optJSONObject(it) }
                .firstOrNull { it.optString("file") == "FactoryImage/vbmeta.img" }
                ?.optString("sha256").orEmpty()
        }.getOrNull().orEmpty()
        check(backupVbSha.length == 64 && resignVbmetaSourceSha.length == 64 && resignVbmetaSourceSha == backupVbSha) {
            "ReSignedImage 并非基于当前原厂备份重签(疑似旧任务残留)，请重新执行重签。"
        }
        return map to expectsAbl
    }

    private fun writeReport(workspace: File, id: String, slot: BootSlot, parts: List<String>, images: JSONArray) {
        val dir = File(workspace, "报告")
        if (!dir.isDirectory && !dir.mkdirs()) return
        val report = JSONObject()
            .put("format", "dashroot-write-first-v1")
            .put("task_id", id)
            .put("created_at_ms", System.currentTimeMillis())
            .put("slot", slot.label)
            .put("slot_suffix", slot.suffix)
            .put("source_dir", "ReSignedImage")
            .put("partitions", JSONArray(parts))
            .put("images", images)
        val target = File(dir, "write-first.json")
        val tmp = File(dir, ".write-first.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(report.toString(2).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "WRITE1") }
    }
}

/** su 的薄封装：分区读写都走这里，并发排空输出、强制检查退出码与真实超时。 */
internal object SuShell {
    private data class ExecOut(val code: Int, val text: String)

    private fun exec(command: String, timeoutMinutes: Long): ExecOut {
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val buffer = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { stream ->
                    val chunk = CharArray(4096)
                    while (true) {
                        val n = stream.read(chunk)
                        if (n < 0) break
                        synchronized(buffer) { buffer.append(chunk, 0, n) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        if (!process.waitFor(timeoutMinutes, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            reader.join(500)
            error("命令超时：" + command)
        }
        reader.join(1000)
        return ExecOut(process.exitValue(), synchronized(buffer) { buffer.toString() })
    }

    fun run(command: String, timeoutMinutes: Long = 10): String = exec(command, timeoutMinutes).text

    fun orThrow(command: String) {
        val res = exec(command, 10)
        check(
            res.code == 0 &&
                !res.text.contains("No such file") &&
                !res.text.contains("Permission denied") &&
                !res.text.contains("Operation not permitted"),
        ) {
            "命令失败(退出码 " + res.code + ")：" + command + "；输出：" + res.text.take(160)
        }
    }
}
