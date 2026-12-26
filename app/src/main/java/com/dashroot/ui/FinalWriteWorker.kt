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
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class FinalWriteRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * 纯逻辑部分：这一阶段要写哪两个分区、以及"这两个产物是否能配成一对"。
 * 与 Android 无关，便于单测。
 */
internal object FinalProductCheck {

    /** 文件名 → 分区节点后缀规则（节点名 = 分区名 + 槽后缀）。 */
    val FILES = listOf("init_boot.img", "vbmeta.img")
    /** 开启 KPM 时的三分区写入顺序：先独立链式 boot，再紧邻成对写入 init_boot 与父 vbmeta。 */
    val FILES_WITH_KPM = listOf("boot.img", "init_boot.img", "vbmeta.img")

    fun parentVbmetaFileName(parentPartition: String): String = when (parentPartition) {
        "vbmeta_system" -> "vbmeta_system.img"
        "vbmeta", "" -> "vbmeta.img"
        else -> error("不支持的父 vbmeta 分区名：$parentPartition")
    }

    fun filesFor(kpmEnabled: Boolean, parentPartition: String = "vbmeta"): List<String> {
        val parentFile = parentVbmetaFileName(parentPartition)
        return if (kpmEnabled) listOf("boot.img", "init_boot.img", parentFile)
        else listOf("init_boot.img", parentFile)
    }

    /** 根据 final-product.json 与 FinalProduct 目录实际文件动态确定父校验分区（互斥防混刷）。 */
    fun resolveParentVbmetaPartition(sourceDir: File, reportFile: File? = null): String {
        val fromReport = reportFile?.takeIf { it.isFile }?.let { file ->
            runCatching { JSONObject(file.readText(Charsets.UTF_8)).optString("parent_vbmeta_partition").trim() }
                .getOrNull()
        }.orEmpty()
        val hasMain = File(sourceDir, "vbmeta.img").isFile
        val hasSys = File(sourceDir, "vbmeta_system.img").isFile
        check(!(hasMain && hasSys)) {
            "FinalProduct 同时存在 vbmeta.img 与 vbmeta_system.img，存在混刷风险，请重新执行非链式重签。"
        }
        return when {
            fromReport == "vbmeta_system" -> "vbmeta_system"
            fromReport == "vbmeta" -> "vbmeta"
            hasSys -> "vbmeta_system"
            else -> "vbmeta"
        }
    }

    fun node(fileName: String, suffix: String): String =
        "/dev/block/by-name/" + fileName.removeSuffix(".img") + suffix

    /**
     * 交叉校验：父校验镜像（`vbmeta.img` 或 `vbmeta_system.img`）必须由预期 testkey 签名，
     * 且其中 `init_boot` 的哈希描述符必须与这块 `init_boot` 的实际内容一致（兼容有尾部与 A17 无尾部）。
     * 返回 `init_boot` 被描述的数据长度。
     */
    fun verifyPair(vbmeta: File, initBoot: File, expectedKeySha1: String): Long {
        val label = vbmeta.name
        val info = AvbResign.inspect(vbmeta)
        check(info.avb) { "$label 不是 AVB 镜像" }
        check(info.signed) { "$label 未签名，写入后无法通过校验" }
        check(info.keySha1.equals(expectedKeySha1, ignoreCase = true)) {
            "$label 的公钥不是本轮 testkey(${info.keySha1.take(16)})，已停止。"
        }
        check(AvbResign.verify(vbmeta)) { "$label 签名自检未通过，已停止。" }
        val desc = AvbTool.descriptors(vbmeta).firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
            ?: error("$label 里没有 init_boot 的哈希描述符，两个产物不成对")
        val size = desc.imageSize
        check(size > 0 && size <= initBoot.length()) { "init_boot 的描述长度超出文件" }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(initBoot, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) error("init_boot.img 读取中断")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        check(MessageDigest.isEqual(md.digest(), desc.digest)) {
            "$label 里 init_boot 的摘要与 init_boot.img 内容不一致，已停止。"
        }
        return size
    }
}

/**
 * 写入管理器镜像：把 FinalProduct 里的 init_boot.img / vbmeta.img 写进**当前运行槽**。
 *
 * 约束与其他写分区步骤一致：
 *   - 目标槽 = 本次运行槽（A 写 A、B 写 B）；
 *   - 写前整组体检：分区存在、装得下、vbmeta 是本轮 testkey 且与 init_boot 成对；
 *   - 每个分区先整份备份到 Backup/<槽>/final-<分区>.img，备份不完整就不写；
 *   - 写完读回算 sha256，不一致立刻停并报出分区名。
 */
internal object FinalWriteWorker {

    const val SRC_DIR = "FinalProduct"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(FinalWriteRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(
        context: Context,
        taskId: String,
        expectedFinalTaskId: String = "",
        expectedRoute: BuildRoute? = null,
        manager: String = ManagerCatalog.default.legacyKey,
        kpmEnabled: Boolean = false,
    ) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮写入仍在进行" }
        val app = context.applicationContext
        val selectedManager = supportedManager(manager)
        mutable.value = FinalWriteRun(taskId, running = true, message = "正在核对 FinalProduct", progress = 0f)
        job = scope.launch {
            try {
                run(app, taskId, expectedFinalTaskId, expectedRoute, selectedManager, kpmEnabled)
            } catch (cancelled: CancellationException) {
                mutable.value = FinalWriteRun(taskId, message = "写入已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了管理器镜像写入。", "WRITE2_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "写入失败：" + (failure.message ?: "未知原因")
                mutable.value = FinalWriteRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "WRITE2_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@FinalWriteWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = FinalWriteRun(taskId, message = "写入已停止。")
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
        expectedFinalTaskId: String,
        expectedRoute: BuildRoute?,
        selectedManager: String,
        kpmEnabled: Boolean,
    ) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val source = File(workspace, SRC_DIR)
        check(source.isDirectory) { "FinalProduct 目录不存在，请先完成非链式重签。" }
        val slot = readRunningSlot().slot ?: error("无法确认当前运行槽，已停止")
        val suffix = slot.suffix

        val reportFile = File(File(workspace, "报告"), "final-product.json")
        val parentPartition = FinalProductCheck.resolveParentVbmetaPartition(source, reportFile)
        val parentFileName = FinalProductCheck.parentVbmetaFileName(parentPartition)
        val targetFiles = FinalProductCheck.filesFor(kpmEnabled, parentPartition)
        // 跳过 KPM 模式下若目录偶然残留旧 boot.img，不将其视作陌生文件阻塞旧路径，且绝不纳入写入计划。
        val allowedNames = if (kpmEnabled) targetFiles else (targetFiles + "boot.img")
        val extra = source.listFiles()?.map { it.name }?.filter { it !in allowedNames && !it.startsWith(".") }
            ?: emptyList()
        check(extra.isEmpty()) { "FinalProduct 里有不属于本阶段的文件：" + extra.joinToString("、") + "，整组不写。" }
        val files = targetFiles.map { name ->
            val file = File(source, name)
            check(file.isFile && file.length() > 0) { "FinalProduct 缺少 $name" }
            file
        }
        log(app, "目标槽：${slot.label}($suffix)，父校验分区：$parentPartition，本轮要写：${files.joinToString("、") { it.name }}")

        val key = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val expectedKey = AvbResign.sha1Hex(keyBlob)
        val parentVbmeta = files.first { it.name == parentFileName }
        val initBoot = files.first { it.name == "init_boot.img" }
        val described = FinalProductCheck.verifyPair(parentVbmeta, initBoot, expectedKey)
        log(app, "成对校验通过：$parentFileName 由 testkey 签名，init_boot 描述长度 $described B")

        val initBootHasFooter = AvbTool.readFooter(initBoot) != null
        // 核对 final-product.json 清单：防止把旧版本或上一轮遗留在 FinalProduct 的镜像误写入分区。
        val plan = files.map { file ->
            val node = FinalProductCheck.node(file.name, suffix)
            val capacity = SuShell.run("blockdev --getsize64 $node").trim().toLongOrNull()
                ?: error("${file.name} 对应的分区不可读($node)")
            if (file.name == "boot.img" || (file.name == "init_boot.img" && initBootHasFooter)) {
                // 带 AVBf footer（必须严格落在物理分区最后 64 字节），要求与分区等长。
                check(file.length() == capacity) {
                    "${file.name} 长度(${file.length()} B)与分区容量($capacity B)不一致，AVB 尾部位置将错位，已停止。"
                }
            } else {
                check(file.length() <= capacity) {
                    "${file.name} 的 ${file.length()} B 超过分区 $capacity B"
                }
            }
            Entry(file, node, file.length(), capacity, sha256Of(file))
        }
        if (kpmEnabled) {
            val bootEntry = plan.first { it.file.name == "boot.img" }
            // CHAIN(boot) 始终在顶层 vbmeta.img 中；若本轮写的是 vbmeta_system.img，则用对应路径的顶层 vbmeta.img 核验
            val bootParentVbmeta = if (parentPartition == "vbmeta") {
                parentVbmeta
            } else {
                val topRel = if (expectedRoute == BuildRoute.SINGLE_STAGE_AOSP) {
                    FinalProductWorker.SRC_FACTORY_VBMETA
                } else {
                    FinalProductWorker.SRC_VBMETA
                }
                File(workspace, topRel).also {
                    check(it.isFile && it.length() > 0L) { "缺少顶层 $topRel，无法核验 KPM CHAIN(boot)。" }
                }
            }
            val chainRes = AvbTool.verifyChainedPartition(
                parentVbmeta = bootParentVbmeta,
                childImage = bootEntry.file,
                partitionName = "boot",
                expectedPublicKey = keyBlob,
                expectedPartitionSize = bootEntry.capacity,
            )
            log(app, "KPM 链式写前验收通过：boot(${chainRes.imageSize} B，${chainRes.algorithm}，rollback=${chainRes.rollbackIndex}) 与顶层 vbmeta CHAIN(boot) 完全匹配")
        }
        verifyFinalManifest(workspace, plan, expectedFinalTaskId, expectedRoute, selectedManager, kpmEnabled)
        mutable.value = mutable.value.copy(message = "整组核对通过，开始整组备份", progress = 0.05f)

        val backupDir = File(workspace, "Backup/" + slot.label)
        check(backupDir.isDirectory || backupDir.mkdirs()) { "无法创建备份目录" }
        val total = plan.size * 2
        var step = 0
        val backupRelByFile = LinkedHashMap<String, String>()
        // 第一阶段：首写之前完成全部目标分区（init_boot 与 vbmeta）的备份与完整度校验；
        // 若首次原始备份（final-<name>）已完整存在，重试时不覆盖它，另存带任务前缀的快照。
        for (entry in plan) {
            currentCoroutineContext().ensureActive()
            val part = entry.file.name.removeSuffix(".img")
            PartitionGuard.requirePower(app, part)
            mutable.value = mutable.value.copy(
                message = "正在备份 " + part + "(" + slot.label + " 槽)",
                progress = 0.05f + 0.9f * step / total,
            )
            val baseline = File(backupDir, "final-" + entry.file.name)
            val targetName = if (baseline.isFile && baseline.length() == entry.capacity) {
                "final-" + id.take(8) + "-" + entry.file.name
            } else {
                "final-" + entry.file.name
            }
            val backup = File(backupDir, targetName)
            val backupTmp = File(backupDir, "." + targetName + ".tmp")
            if (backupTmp.exists()) backupTmp.delete()
            SuShell.orThrow("dd if=" + entry.node + " of=" + backupTmp.absolutePath + " bs=1048576 conv=fsync")
            check(backupTmp.isFile && backupTmp.length() == entry.capacity) { part + " 备份不完整，已停止" }
            Files.move(backupTmp.toPath(), backup.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            backupRelByFile[entry.file.name] = "Backup/" + slot.label + "/" + targetName
            step++
            log(app, part + " 已备份到 Backup/" + slot.label + "/" + targetName)
        }

        // 首写前做最后一次整组取消、电源与源摘要复核，并落盘「写入中」标记（记录槽位、预期摘要与备份路径）；
        // 若中途掉电或进程死亡，恢复时可明确识别半写风险并引导立即重跑配齐，绝不误判安全重启。
        currentCoroutineContext().ensureActive()
        PartitionGuard.requirePower(app, "管理器镜像整组写入")
        for (entry in plan) {
            check(sha256Of(entry.file) == entry.sha) { entry.file.name + " 源文件在写入前发生变化，已停止" }
        }
        val inProgressFile = writeInProgressMarker(workspace, id, slot, plan, backupRelByFile)

        // 第二阶段：整组备份全部就绪后，连续写入 init_boot 与 vbmeta 并读回校验。
        val records = JSONArray()
        for (entry in plan) {
            val part = entry.file.name.removeSuffix(".img")
            mutable.value = mutable.value.copy(
                message = "正在写入 " + part,
                progress = 0.05f + 0.9f * step / total,
            )
            // 镜像比分区小时，先把尾部清零再写，避免分区尾残留旧数据。
            val tailZeroed = PartitionGuard.zeroTail(entry.node, entry.size, entry.capacity)
            SuShell.orThrow("dd if=" + entry.file.absolutePath + " of=" + entry.node + " bs=1048576 conv=fsync")
            val readBack = SuShell.run("head -c " + entry.size + " " + entry.node + " | sha256sum")
                .substringBefore(' ').trim()
            check(readBack == entry.sha) {
                part + " 读回不一致(期望 " + entry.sha.take(16) + "，实际 " + readBack.take(16) + ")，已停止"
            }
            step++
            records.put(JSONObject()
                .put("partition", part)
                .put("node", entry.node)
                .put("file", SRC_DIR + "/" + entry.file.name)
                .put("bytes", entry.size)
                .put("partition_bytes", entry.capacity)
                .put("sha256", entry.sha)
                .put("backup", backupRelByFile[entry.file.name] ?: ("Backup/" + slot.label + "/final-" + entry.file.name))
                .put("tail_zeroed_bytes", tailZeroed)
                .put("readback_verified", true))
            log(app, part + " 已写入并读回一致(" + entry.sha.take(16) + ")" +
                if (tailZeroed > 0) "，尾部清零 " + tailZeroed + " B" else "")
        }

        writeReport(workspace, id, slot, records)
        // 写入并读回全部成功后立刻落盘完成标记，仅在 commit 成功后再删除「写入中」标记。
        val committed = StageProgress.markStageTwoBuilt(
            app,
            singleStage = expectedRoute == BuildRoute.SINGLE_STAGE_AOSP,
            slot = slot,
            manager = selectedManager,
        )
        if (committed) inProgressFile.delete() else log(app, "警告：阶段完成标记持久化失败，保留写入中标记供恢复核对")
        val partNames = plan.joinToString("、") { it.file.name.removeSuffix(".img") }
        val message = "已把 FinalProduct 的 " + plan.size + " 个镜像写入 " + slot.label +
            " 槽($partNames)；每个分区都先备份再读回校验，重启后生效。"
        mutable.value = FinalWriteRun(id, succeeded = true, message = message, progress = 1f)
        JournalQueue.enqueue(app) { it.append(message, "WRITE2_OK") }
    }

    private fun verifyFinalManifest(
        workspace: File,
        plan: List<Entry>,
        expectedFinalTaskId: String,
        expectedRoute: BuildRoute?,
        expectedManager: String = "",
        expectedKpmEnabled: Boolean = false,
    ) {
        val reportFile = File(File(workspace, "报告"), "final-product.json")
        check(reportFile.isFile) { "缺少最终产物报告(final-product.json)，请重新执行非链式重签。" }
        val json = runCatching { JSONObject(reportFile.readText(Charsets.UTF_8)) }
            .getOrElse { error("最终产物报告(final-product.json)已损坏，请重新执行非链式重签。") }
        if (expectedFinalTaskId.isNotBlank()) {
            check(json.optString("task_id") == expectedFinalTaskId) {
                "FinalProduct 不是本轮非链式重签的产物，请重新执行上一步。"
            }
        }
        val recordedKpm = json.optBoolean("kpm_enabled", false)
        check(recordedKpm == expectedKpmEnabled) {
            "final-product.json 的 KPM 模式(${if (recordedKpm) "已开启" else "未开启"})与当前流程不一致，请重新执行处理管理器镜像。"
        }
        val expectedSpec = expectedManager.takeIf { it.isNotBlank() }?.let(ManagerCatalog::findById)
        val recordedManagerId = json.optString("manager_id")
        if (expectedSpec != null && recordedManagerId.isNotBlank()) {
            check(recordedManagerId == expectedSpec.id) {
                "FinalProduct 属于其他管理器($recordedManagerId)，与当前所选 ${expectedSpec.displayName} 不一致，请重新执行修补与非链式重签。"
            }
        }
        if (expectedRoute != null) {
            val recordedRoute = json.optString("build_route")
            check(recordedRoute == expectedRoute.wireName) {
                "FinalProduct 构建路径(${recordedRoute.ifBlank { "缺失" }})与当前流程(${expectedRoute.wireName})不一致，请重新执行非链式重签。"
            }
        }
        val outputs = json.optJSONArray("outputs") ?: error("final-product.json 缺少 outputs 清单")
        val digestMap = LinkedHashMap<String, String>()
        for (i in 0 until outputs.length()) {
            val obj = outputs.optJSONObject(i) ?: continue
            val file = obj.optString("file")
            val sha = obj.optString("sha256")
            if (file.isNotBlank() && sha.length == 64) {
                check(!digestMap.containsKey(file)) { "final-product.json 存在重复的产物条目($file)，请重新执行上一步。" }
                digestMap[file] = sha
            }
        }
        val expectedKeys = plan.map { "$SRC_DIR/${it.file.name}" }.toSet()
        check(digestMap.keys == expectedKeys) {
            "final-product.json 产物集合(${digestMap.keys.joinToString()})与本轮写入计划(${expectedKeys.joinToString()})不一致，已停止。"
        }
        for (entry in plan) {
            val key = "$SRC_DIR/${entry.file.name}"
            val expected = digestMap[key] ?: error("final-product.json 未登记 $key，请重新执行非链式重签。")
            check(expected == entry.sha) { "${entry.file.name} 与 final-product.json 摘要不一致，已停止。" }
        }
    }

    const val IN_PROGRESS_MARKER = "报告/write-final.inprogress"

    private fun writeInProgressMarker(
        workspace: File,
        id: String,
        slot: BootSlot,
        plan: List<Entry>,
        backups: Map<String, String>,
    ): File {
        val dir = File(workspace, "报告")
        check(dir.isDirectory || dir.mkdirs()) { "无法创建报告目录，拒绝开始写入。" }
        val target = File(dir, "write-final.inprogress")
        val tmp = File(dir, ".write-final.inprogress.tmp")
        val entries = JSONArray().apply {
            plan.forEach { e ->
                put(JSONObject()
                    .put("file", e.file.name)
                    .put("node", e.node)
                    .put("sha256", e.sha)
                    .put("backup", backups[e.file.name].orEmpty()))
            }
        }
        val body = JSONObject()
            .put("task_id", id)
            .put("slot", slot.label)
            .put("started_at_ms", System.currentTimeMillis())
            .put("plan", entries)
            .toString(2)
        FileOutputStream(tmp).use { out ->
            out.write(body.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        return target
    }

    private class Entry(val file: File, val node: String, val size: Long, val capacity: Long, val sha: String)

    private fun writeReport(workspace: File, id: String, slot: BootSlot, images: JSONArray) {
        runCatching {
            val dir = File(workspace, "报告")
            if (!dir.isDirectory && !dir.mkdirs()) return@runCatching
            val report = JSONObject()
                .put("format", "dashroot-write-final-v1")
                .put("task_id", id)
                .put("created_at_ms", System.currentTimeMillis())
                .put("slot", slot.label)
                .put("slot_suffix", slot.suffix)
                .put("source_dir", SRC_DIR)
                .put("images", images)
            val target = File(dir, "write-final.json")
            val tmp = File(dir, ".write-final.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(report.toString(2).toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            Files.move(tmp.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "WRITE2") }
    }
}
