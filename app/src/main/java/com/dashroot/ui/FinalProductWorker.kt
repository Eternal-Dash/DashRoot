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
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

internal data class FinalRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * 处理管理器镜像＝非链式重签（移植 AVB-Resign 模块的「非链式重签」）。
 *
 * 输入：ReSignedImage/vbmeta.img（已换 testkey 的父 vbmeta）、PatchedImage/init_boot.img（ksud 打过补丁、
 *      AVB 尾部已失效）。输出到 FinalProduct：init_boot.img、vbmeta.img。
 *
 * 流程与模块一致：
 *   1) init_boot 先抹掉旧 AVB 尾部，再按 avbtool 语义重打：partition_size／salt／rollback／props 照抄，
 *      算法沿用自身（NONE → 仍是不签名），换 testkey；
 *   2) vbmeta 用「原 vbmeta 的全部描述符 + 新 init_boot 的哈希描述符」重拼（同名描述符被新件覆盖），
 *      再用 testkey 整体签名；
 *   3) 产物自检：vbmeta 验签、init_boot 哈希描述符与实际内容对得上。
 */
internal object FinalProductWorker {

    const val SRC_VBMETA = "ReSignedImage/vbmeta.img"
    const val SRC_FACTORY_VBMETA = "FactoryImage/vbmeta.img"
    const val SRC_INIT_BOOT = "PatchedImage/init_boot.img"
    const val OUT_DIR = "FinalProduct"
    const val OUT_INIT_BOOT = "init_boot.img"
    const val OUT_VBMETA = "vbmeta.img"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(FinalRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(
        context: Context,
        taskId: String,
        useFactoryVbmeta: Boolean = false,
        expectedManager: String = "",
        kpmEnabled: Boolean = false,
        expectedKpmResignTaskId: String = "",
    ) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮处理仍在进行" }
        val app = context.applicationContext
        val normalizedManager = expectedManager.takeIf { it.isNotBlank() }?.let(::supportedManager).orEmpty()
        mutable.value = FinalRun(taskId, running = true, message = "正在核对输入镜像", progress = 0f)
        job = scope.launch {
            try {
                run(app, taskId, useFactoryVbmeta, normalizedManager, kpmEnabled, expectedKpmResignTaskId)
            } catch (cancelled: CancellationException) {
                mutable.value = FinalRun(taskId, message = "处理已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了管理器镜像处理。", "FINAL_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "处理失败：" + (failure.message ?: "未知原因")
                mutable.value = FinalRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "FINAL_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@FinalProductWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = FinalRun(taskId, message = "处理已停止。")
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
        useFactoryVbmeta: Boolean,
        expectedManager: String,
        kpmEnabled: Boolean,
        expectedKpmResignTaskId: String,
    ) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        // 显式按构建路径选择父 vbmeta：单阶段直通只读 FactoryImage/vbmeta.img（绝不碰可能残留的旧 ReSignedImage）；
        // 标准两阶段只读 ReSignedImage/vbmeta.img（绝不静默回退）。
        val vbmetaRel = if (useFactoryVbmeta) SRC_FACTORY_VBMETA else SRC_VBMETA
        val vbmetaSrc = File(workspace, vbmetaRel)
        val initBootSrc = File(workspace, SRC_INIT_BOOT)
        check(vbmetaSrc.isFile && vbmetaSrc.length() > 0) {
            if (useFactoryVbmeta) "缺少 $vbmetaRel，请先完成原厂镜像提取。" else "缺少 $vbmetaRel，请先完成第一阶段重签。"
        }
        check(initBootSrc.isFile && initBootSrc.length() > 0) { "缺少 " + SRC_INIT_BOOT + "，请先完成修补。" }
        val outDir = File(workspace, OUT_DIR)
        check(outDir.isDirectory || outDir.mkdirs()) { "无法创建 FinalProduct 目录" }

        val vbSha = sha256Of(vbmetaSrc)
        val ibSha = sha256Of(initBootSrc)
        val factoryInitBoot = File(workspace, "FactoryImage/init_boot.img")
        check(factoryInitBoot.isFile && factoryInitBoot.length() > 0L) { "缺少 FactoryImage/init_boot.img，请先完成原厂镜像提取。" }
        // ksud boot-patch 产物可能短于整分区（由下方 addHashFooter 按原厂容量补齐尾部），因此这里只限制不可超出分区容量。
        check(initBootSrc.length() <= factoryInitBoot.length()) {
            "PatchedImage/init_boot.img 长度(${initBootSrc.length()} B)超过原厂 init_boot(${factoryInitBoot.length()} B)，已停止。"
        }
        log(app, "构建路径         ：" + if (useFactoryVbmeta) "单阶段直通(AOSP 信任链)" else "标准两阶段")
        log(app, "输入 vbmeta      ：" + vbmetaRel + "(" + vbmetaSrc.length() + " B，sha256=" + vbSha.take(16) + ")")
        log(app, "输入 init_boot   ：" + SRC_INIT_BOOT + "(" + initBootSrc.length() + " B，sha256=" + ibSha.take(16) + ")")
        guardProducedByThisTask(workspace, vbSha, ibSha, sha256Of(factoryInitBoot), useFactoryVbmeta, expectedManager)

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keySha1 = AvbResign.sha1Hex(AvbResign.pubBlob(key))
        log(app, "testkey 公钥 sha1=" + keySha1)
        if (useFactoryVbmeta) {
            // 纵深防御：动手重拼前复核系统版本确属 183 以下早期 A16，且 FactoryImage/vbmeta.img 通过 AOSP 信任链自检。
            val detected = readDeviceFacts()
            check(BuildRoutePolicy.isVersionEligible(detected.zuxosVersion, android.os.Build.VERSION.RELEASE)) {
                "单阶段直通要求系统版本为 Android 15(ZUXOS 1.1.10.043 ~ 1.1.11.263)或 Android 16(ZUXOS 1.5.10.004 ~ 1.5.10.182)，当前系统(${detected.system})未通过单阶段版本检查，已停止。"
            }
            val trust = AospTrustProbe.evaluate(File(workspace, ExportSlotTag.FACTORY_DIR), keySha1)
            check(trust.isSingleStage) { "单阶段直通复核未通过：${trust.reason}" }
        }

        // 1) init_boot：在临时文件上抹掉旧 AVB 尾部后按原厂分区容量重打（先不发布到可见产物）
        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在重建 init_boot 的 AVB 尾部", progress = 0.2f)
        val initBootTmp = File(outDir, "." + OUT_INIT_BOOT + ".tmp")
        copyFile(initBootSrc, initBootTmp)
        val initHdr = readHeader(initBootSrc) ?: error("init_boot.img 里没有 AVB 结构，无法重签")
        val initSalt = saltOf(initBootSrc)
        val initProps = AvbTool.descriptors(initBootSrc).filter { it.tag == 0 }.map { it.raw }
        AvbTool.addHashFooter(
            initBootTmp, factoryInitBoot.length(), "init_boot", initHdr.algo, key,
            initHdr.rollback, initSalt, initProps,
        )
        val initOutSha = sha256Of(initBootTmp)
        log(app, "init_boot 重建完成(算法 " + AvbResign.algName(initHdr.algo) + "，" +
            initBootTmp.length() + " B，sha256=" + initOutSha.take(16) + ")")

        // 2) vbmeta：在临时文件上用原描述符 + 新 init_boot 的哈希描述符重拼，再整体 testkey 签名
        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在重拼 vbmeta", progress = 0.6f)
        val vbHdr = readHeader(vbmetaSrc) ?: error("$vbmetaRel 不是 AVB 镜像")
        val beforeDescs = AvbTool.descriptors(vbmetaSrc)
        val blob = AvbTool.buildVbmetaFromImages(
            listOf(vbmetaSrc, initBootTmp), key, vbHdr.algo, vbHdr.rollback, vbHdr.flags, 0, AvbTool.BLOCK,
        )
        val vbmetaTmp = File(outDir, "." + OUT_VBMETA + ".tmp")
        AvbTool.writeFile(vbmetaTmp, blob)
        val afterDescs = AvbTool.descriptors(vbmetaTmp)
        val vbOutSha = sha256Of(vbmetaTmp)
        log(app, "vbmeta 重建完成(" + vbmetaTmp.length() + " B，描述符 " + beforeDescs.size +
            " → " + afterDescs.size + "，sha256=" + vbOutSha.take(16) + ")")

        // 3) 先在暂存文件上完成全部自检，全部通过后再原子发布到 FinalProduct，避免半成品污染目录。
        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在校验产物", progress = 0.85f)
        check(AvbResign.verify(vbmetaTmp)) { "重建后的 vbmeta 验签未通过" }
        verifyHashDescriptor(vbmetaTmp, initBootTmp, "init_boot")
        verifySelfFooter(initBootTmp, "init_boot")

        val bootOutFile = File(outDir, KpmResignWorker.OUT_BOOT)
        var verifiedBootSha = ""
        var verifiedBootBytes = 0L
        var verifiedBootAlgo = ""
        if (kpmEnabled) {
            check(bootOutFile.isFile && bootOutFile.length() > 0L) {
                "缺少已链式重签的 FinalProduct/boot.img，请重新执行链式重签步骤。"
            }
            val bootSha = sha256Of(bootOutFile)
            verifyKpmResignReport(
                workspace = workspace,
                bootSha = bootSha,
                expectedTaskId = expectedKpmResignTaskId,
                expectedRoute = if (useFactoryVbmeta) BuildRoute.SINGLE_STAGE_AOSP.wireName else BuildRoute.TWO_STAGE.wireName,
            )
            val factoryBoot = File(workspace, KpmPatchWorker.SRC_BOOT)
            val expectedBootCap = factoryBoot.takeIf { it.isFile }?.length()
            val chainRes = AvbTool.verifyChainedPartition(
                parentVbmeta = vbmetaTmp,
                childImage = bootOutFile,
                partitionName = "boot",
                expectedPublicKey = AvbResign.pubBlob(key),
                expectedPartitionSize = expectedBootCap,
            )
            verifiedBootSha = bootSha
            verifiedBootBytes = bootOutFile.length()
            verifiedBootAlgo = chainRes.algorithm
            log(app, "KPM 链式协同自检通过：新 vbmeta CHAIN(boot) 与 FinalProduct/boot.img 公钥及载荷完全一致")
        } else if (bootOutFile.exists()) {
            // 跳过 KPM 模式：清理之前可能残留的 boot.img，杜绝后续误写。
            runCatching { bootOutFile.delete() }
        }
        log(app, "自检通过：vbmeta 验签 OK，init_boot 哈希描述符与内容一致")

        currentCoroutineContext().ensureActive()
        val initBootOut = File(outDir, OUT_INIT_BOOT)
        val vbmetaOut = File(outDir, OUT_VBMETA)
        moveAtomic(initBootTmp, initBootOut)
        moveAtomic(vbmetaTmp, vbmetaOut)

        val expectedSpec = expectedManager.takeIf { it.isNotBlank() }?.let(ManagerCatalog::findById)
        val report = JSONObject()
            .put("format", "dashroot-final-product-v1")
            .put("task_id", id)
            .put("created_at_ms", System.currentTimeMillis())
            .put("mode", if (kpmEnabled) "non_chained_plus_chained_boot" else "non_chained")
            .put("kpm_enabled", kpmEnabled)
            .put("kpm_resign_task_id", if (kpmEnabled) expectedKpmResignTaskId else "")
            .put("build_route", if (useFactoryVbmeta) BuildRoute.SINGLE_STAGE_AOSP.wireName else BuildRoute.TWO_STAGE.wireName)
            .apply {
                if (expectedSpec != null) {
                    put("manager_id", expectedSpec.id)
                    put("manager_name", expectedSpec.displayName)
                }
            }
            .put("vbmeta_source", vbmetaRel)
            .put("vbmeta_source_sha256", vbSha)
            .put("init_boot_source", SRC_INIT_BOOT)
            .put("init_boot_source_sha256", ibSha)
            .put("output_dir", OUT_DIR)
            .put("outputs", org.json.JSONArray().apply {
                if (kpmEnabled) {
                    put(JSONObject().put("file", OUT_DIR + "/" + KpmResignWorker.OUT_BOOT)
                        .put("bytes", verifiedBootBytes).put("sha256", verifiedBootSha)
                        .put("avb_algorithm", verifiedBootAlgo))
                }
                put(JSONObject().put("file", OUT_DIR + "/" + OUT_INIT_BOOT)
                    .put("bytes", initBootOut.length()).put("sha256", initOutSha)
                    .put("avb_algorithm", AvbResign.algName(initHdr.algo)))
                put(JSONObject().put("file", OUT_DIR + "/" + OUT_VBMETA)
                    .put("bytes", vbmetaOut.length()).put("sha256", vbOutSha)
                    .put("avb_algorithm", AvbResign.algName(vbHdr.algo)))
            })
            .put("descriptors_before", beforeDescs.size)
            .put("descriptors_after", afterDescs.size)
            .put("key_sha1", keySha1)
        writeReport(workspace, report)

        val message = if (kpmEnabled) {
            "已完成非链式重签并汇合 KPM 产物：FinalProduct 里的 boot.img(" + verifiedBootBytes +
                " B)、init_boot.img(" + initBootOut.length() + " B)与 vbmeta.img(" + vbmetaOut.length() + " B)全部通过自检。"
        } else {
            "已完成非链式重签：FinalProduct 里的 init_boot.img(" + initBootOut.length() +
                " B)与 vbmeta.img(" + vbmetaOut.length() + " B)都已用 testkey 重签并通过自检。"
        }
        mutable.value = FinalRun(id, succeeded = true, message = message, progress = 1f)
        JournalQueue.enqueue(app) { it.append(message, "FINAL_OK") }
    }

    private fun verifyKpmResignReport(
        workspace: File,
        bootSha: String,
        expectedTaskId: String,
        expectedRoute: String,
    ) {
        val file = File(File(workspace, "报告"), KpmResignWorker.REPORT_NAME)
        check(file.isFile) { "缺少链式重签报告(${KpmResignWorker.REPORT_NAME})，请重新执行链式重签步骤。" }
        val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }
            .getOrElse { error("链式重签报告已损坏，请重新执行链式重签步骤。") }
        if (expectedTaskId.isNotBlank()) {
            check(json.optString("task_id") == expectedTaskId) {
                "FinalProduct/boot.img 不是本轮链式重签的产物，请重新执行链式重签步骤。"
            }
        }
        val recordedRoute = json.optString("build_route")
        if (recordedRoute.isNotBlank()) {
            check(recordedRoute == expectedRoute) {
                "FinalProduct/boot.img 构建路径($recordedRoute)与当前流程($expectedRoute)不一致，请重新执行链式重签。"
            }
        }
        check(json.optString("output_sha256") == bootSha) {
            "FinalProduct/boot.img 与链式重签报告摘要不一致，请重新执行链式重签步骤。"
        }
    }

    /** 完整溯源校验：原厂备份 → 修补源/产物（→ 重签源/产物）必须首尾相连，杜绝新备份错配旧补丁。 */
    private fun guardProducedByThisTask(
        workspace: File,
        vbSha: String,
        ibSha: String,
        factoryInitSha: String,
        useFactoryVbmeta: Boolean,
        expectedManager: String = "",
    ) {
        val backupReport = File(File(workspace, "报告"), "factory-backup.json")
        check(backupReport.isFile) { "缺少原厂提取报告(factory-backup.json)，请重新提取镜像" }
        val backupImages = runCatching {
            val arr = JSONObject(backupReport.readText(Charsets.UTF_8)).optJSONArray("images")
            if (arr == null) emptyMap() else buildMap {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val file = obj.optString("file")
                    val sha = obj.optString("sha256")
                    if (file.isNotBlank() && sha.length == 64) put(file, sha)
                }
            }
        }.getOrElse { emptyMap() }
        val expectedFactoryInit = backupImages["FactoryImage/init_boot.img"].orEmpty()
        check(expectedFactoryInit.length == 64 && expectedFactoryInit == factoryInitSha) {
            "FactoryImage/init_boot.img 与提取报告登记的摘要不一致，请重新提取镜像"
        }

        val patchReport = File(File(workspace, "报告"), "ksu-patch.json")
        check(patchReport.isFile) { "缺少修补报告(ksu-patch.json)，请重新执行修补步骤" }
        val patchJson = runCatching { JSONObject(patchReport.readText(Charsets.UTF_8)) }
            .getOrElse { error("修补报告(ksu-patch.json)已损坏，请重新执行修补步骤") }
        val expectedPatchOut = patchJson.optString("output_sha256")
        val expectedPatchSrc = patchJson.optString("source_sha256")
        check(expectedPatchOut.length == 64 && expectedPatchOut == ibSha) {
            "PatchedImage/init_boot.img 与修补报告登记的摘要不一致，请重新执行上一步"
        }
        check(expectedPatchSrc.length == 64 && expectedPatchSrc == factoryInitSha) {
            "PatchedImage/init_boot.img 并非基于当前原厂 init_boot 修补(疑似上一轮残留)，请重新执行修补步骤"
        }
        val expectedSpec = expectedManager.takeIf { it.isNotBlank() }?.let(ManagerCatalog::findById)
        val recordedManagerId = patchJson.optString("manager_id")
        if (expectedSpec != null && recordedManagerId.isNotBlank()) {
            check(recordedManagerId == expectedSpec.id) {
                "PatchedImage/init_boot.img 属于其他管理器($recordedManagerId)，与当前所选 ${expectedSpec.displayName} 不一致，请重新执行修补步骤"
            }
        }

        val expectedFactoryVb = backupImages[SRC_FACTORY_VBMETA].orEmpty()
        if (useFactoryVbmeta) {
            check(expectedFactoryVb.length == 64 && expectedFactoryVb == vbSha) {
                "FactoryImage/vbmeta.img 与提取报告登记的摘要不一致，请重新提取镜像"
            }
            return
        }
        val resignReport = File(File(workspace, "报告"), "resign.json")
        check(resignReport.isFile) { "缺少重签报告(resign.json)，请先完成第一阶段重签" }
        val vbEntry = runCatching {
            val images = JSONObject(resignReport.readText(Charsets.UTF_8)).optJSONArray("images")
            if (images == null) null else (0 until images.length())
                .mapNotNull { images.optJSONObject(it) }
                .firstOrNull { it.optString("partition") == "vbmeta" }
        }.getOrNull()
        val expectedResign = vbEntry?.optString("sha256").orEmpty()
        val recordedResignSrc = vbEntry?.optString("source_sha256").orEmpty()
        check(expectedResign.length == 64 && expectedResign == vbSha) {
            "ReSignedImage/vbmeta.img 与重签报告登记的摘要不一致，请重新执行重签"
        }
        check(expectedFactoryVb.length == 64 && recordedResignSrc.length == 64 && recordedResignSrc == expectedFactoryVb) {
            "ReSignedImage/vbmeta.img 并非基于当前原厂 vbmeta 重签(疑似上一轮残留)，请重新执行第一阶段"
        }
    }

    /** 校验镜像里名为 partition 的哈希描述符：image_size + sha256(salt||data) 都要对得上。 */
    private fun verifyHashDescriptor(vbmeta: File, data: File, partition: String) {
        val desc = AvbTool.descriptors(vbmeta).firstOrNull { it.tag == 2 && it.partitionName == partition }
            ?: error("重建后的 vbmeta 里没有 " + partition + " 的哈希描述符")
        val size = desc.imageSize
        check(size > 0 && size <= data.length()) { partition + " 的描述符长度超出文件" }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(data, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) error(partition + " 读取中断")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        val actual = md.digest()
        check(MessageDigest.isEqual(actual, desc.digest)) {
            partition + " 的哈希描述符与内容不一致"
        }
    }

    /** 校验尾部自带的 vbmeta（add_hash_footer 写进去的那份）也自洽。 */
    private fun verifySelfFooter(image: File, partition: String) {
        val desc = AvbTool.descriptors(image).firstOrNull { it.tag == 2 && it.partitionName == partition }
            ?: error(image.name + " 里没有 " + partition + " 的哈希描述符")
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(image, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = desc.imageSize
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) error(image.name + " 读取中断")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        check(MessageDigest.isEqual(md.digest(), desc.digest)) { image.name + " 自带尾部摘要不一致" }
    }

    /** 取镜像里第一个哈希描述符的 salt；没有就现造 32 字节（与模块行为一致）。 */
    private fun saltOf(image: File): ByteArray {
        AvbTool.descriptors(image).firstOrNull { it.tag == 2 && it.salt.isNotEmpty() }?.let { return it.salt }
        val salt = ByteArray(32)
        SecureRandom().nextBytes(salt)
        return salt
    }

    private class Hdr(val algo: Int, val rollback: Long, val flags: Int)

    private fun readHeader(file: File): Hdr? = runCatching {
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return null
            val h = AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
            Hdr(h.algo, h.rollback, h.flags)
        }
    }.getOrNull()

    private fun copyFile(src: File, dst: File) {
        if (dst.exists() && !dst.delete()) error("输出文件被占用：" + dst.name)
        FileOutputStream(dst).use { out ->
            src.inputStream().use { input ->
                val buffer = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                }
            }
            out.fd.sync()
        }
    }

    private fun moveAtomic(src: File, dst: File) {
        Files.move(src.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun writeReport(workspace: File, report: JSONObject) {
        val dir = File(workspace, "报告")
        check(dir.isDirectory || dir.mkdirs()) { "无法创建报告目录，无法登记 final-product.json" }
        val target = File(dir, "final-product.json")
        val tmp = File(dir, ".final-product.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(report.toString(2).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(
            tmp.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "FINAL") }
    }
}
