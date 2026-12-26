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

internal data class FinalRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * 处理管理器镜像＝非链式重签（兼容 Android 15/16 经典 `vbmeta` 布局与 Android 17 `vbmeta_system` + 无尾部布局）：
 *
 * 1) 动态探测 `HASH(init_boot)` 归属父分区（`vbmeta` 或 `vbmeta_system`）；
 * 2) 归属 `vbmeta_system` 时，强制核验顶层 `vbmeta.img` 中 `CHAIN(vbmeta_system)` 公钥与内置 testkey 全字节一致；
 * 3) 根据原厂 `init_boot.img` 形态自动分流：
 *    - 有无签名 `AVBf` 尾部（A15/A16）：抹旧尾部按原厂分区容量重打 AVB 尾部；
 *    - 无尾部纯 `ANDROID!`（A17）：走 `preserveFooterless` 路径，4096 B 对齐补零并沿用原 salt/alg 计算载荷哈希，
 *      绝不强加 `AVBf` Footer；
 * 4) 无损合并重签归属父分区（保留 `vbmeta_system` 全部 `HASHTREE`、`HASH(pvmfw)`、`PROP`、`rollbackIndexLocation`、`minor` 与原始 64 KiB 体积）；
 * 5) 互斥清理 `FinalProduct/` 中的 `vbmeta.img` 与 `vbmeta_system.img`，杜绝混刷变砖；
 * 6) 若启用 KPM，`CHAIN(boot)` 始终在顶层 `vbmeta.img` 上完成协同自检。
 */
internal object FinalProductWorker {

    const val SRC_VBMETA = "ReSignedImage/vbmeta.img"
    const val SRC_FACTORY_VBMETA = "FactoryImage/vbmeta.img"
    const val SRC_VBMETA_SYSTEM = "ReSignedImage/vbmeta_system.img"
    const val SRC_FACTORY_VBMETA_SYSTEM = "FactoryImage/vbmeta_system.img"
    const val SRC_INIT_BOOT = "PatchedImage/init_boot.img"
    const val OUT_DIR = "FinalProduct"
    const val OUT_INIT_BOOT = "init_boot.img"
    const val OUT_VBMETA = "vbmeta.img"
    const val OUT_VBMETA_SYSTEM = "vbmeta_system.img"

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
        val mainVbmetaRel = if (useFactoryVbmeta) SRC_FACTORY_VBMETA else SRC_VBMETA
        val sysVbmetaRel = if (useFactoryVbmeta) SRC_FACTORY_VBMETA_SYSTEM else SRC_VBMETA_SYSTEM
        val mainVbmetaSrc = File(workspace, mainVbmetaRel)
        val sysVbmetaSrc = File(workspace, sysVbmetaRel)
        val initBootSrc = File(workspace, SRC_INIT_BOOT)
        check(mainVbmetaSrc.isFile && mainVbmetaSrc.length() > 0L) {
            if (useFactoryVbmeta) "缺少 $mainVbmetaRel，请先完成原厂镜像提取。" else "缺少 $mainVbmetaRel，请先完成第一阶段重签。"
        }
        check(initBootSrc.isFile && initBootSrc.length() > 0L) { "缺少 $SRC_INIT_BOOT，请先完成修补。" }
        val outDir = File(workspace, OUT_DIR)
        check(outDir.isDirectory || outDir.mkdirs()) { "无法创建 FinalProduct 目录" }

        // 动态判定 HASH(init_boot) 唯一归属父分区（"vbmeta" 或 "vbmeta_system"）
        val parentPartition = AospTrustProbe.detectInitBootOwner(mainVbmetaSrc, sysVbmetaSrc.takeIf { it.isFile })
        val parentRel = if (parentPartition == "vbmeta_system") sysVbmetaRel else mainVbmetaRel
        val parentVbmetaSrc = if (parentPartition == "vbmeta_system") sysVbmetaSrc else mainVbmetaSrc
        val parentOutName = if (parentPartition == "vbmeta_system") OUT_VBMETA_SYSTEM else OUT_VBMETA
        val obsoleteOutName = if (parentPartition == "vbmeta_system") OUT_VBMETA else OUT_VBMETA_SYSTEM
        check(parentVbmetaSrc.isFile && parentVbmetaSrc.length() > 0L) {
            "缺少 $parentRel（init_boot 归属父分区），无法重签。"
        }

        val parentSha = sha256Of(parentVbmetaSrc)
        val ibSha = sha256Of(initBootSrc)
        val factoryInitBoot = File(workspace, "FactoryImage/init_boot.img")
        check(factoryInitBoot.isFile && factoryInitBoot.length() > 0L) { "缺少 FactoryImage/init_boot.img，请先完成原厂镜像提取。" }
        check(initBootSrc.length() <= factoryInitBoot.length()) {
            "PatchedImage/init_boot.img 长度(${initBootSrc.length()} B)超过原厂 init_boot(${factoryInitBoot.length()} B)，已停止。"
        }

        log(app, "构建路径         ：" + if (useFactoryVbmeta) "单阶段直通(AOSP 信任链)" else "标准两阶段")
        log(app, "init_boot 父分区 ：$parentPartition ($parentRel，${parentVbmetaSrc.length()} B，sha256=${parentSha.take(16)})")
        log(app, "输入 init_boot   ：$SRC_INIT_BOOT(${initBootSrc.length()} B，sha256=${ibSha.take(16)})")
        guardProducedByThisTask(
            workspace = workspace,
            parentPartition = parentPartition,
            parentSha = parentSha,
            ibSha = ibSha,
            factoryInitSha = sha256Of(factoryInitBoot),
            useFactoryVbmeta = useFactoryVbmeta,
            expectedManager = expectedManager,
        )

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val keySha1 = AvbResign.sha1Hex(keyBlob)
        log(app, "testkey 公钥 sha1=$keySha1")

        // 单阶段直通纵深防御：彻底去除版本号白名单，直接用 9 道密码学探针复核
        if (useFactoryVbmeta) {
            val bundledAblSha256 = runCatching {
                app.assets.open("abl/abl_259_aosp.img").use { stream ->
                    val md = MessageDigest.getInstance("SHA-256")
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                    }
                    md.digest().joinToString("") { "%02x".format(it) }
                }
            }.getOrNull()
            val trust = AospTrustProbe.evaluate(
                factoryDir = File(workspace, ExportSlotTag.FACTORY_DIR),
                expectedTestkeySha1 = keySha1,
                expectedPublicKeyBlob = keyBlob,
                bundledAospAblSha256 = bundledAblSha256,
                requireAblCheck = true,
            )
            check(trust.isSingleStage) { "单阶段直通密码学复核未通过：${trust.reason}" }
        }

        // 若 init_boot 归属 vbmeta_system，强制核验顶层 vbmeta.img 中 CHAIN(vbmeta_system) 公钥与 testkey 全字节一致
        if (parentPartition == "vbmeta_system") {
            val sysChains = AvbTool.descriptors(mainVbmetaSrc).filter { it.tag == 4 && it.partitionName == "vbmeta_system" }
            check(sysChains.size == 1) { "顶层 $mainVbmetaRel 中 CHAIN(vbmeta_system) 数量异常(${sysChains.size})，已停止。" }
            check(MessageDigest.isEqual(sysChains.single().publicKey, keyBlob)) {
                "顶层 $mainVbmetaRel 中 CHAIN(vbmeta_system) 公钥与内置 testkey 不一致，已停止。"
            }
            log(app, "父子链门禁通过：顶层 vbmeta CHAIN(vbmeta_system) 与内置 testkey 全字节一致")
        }

        val factoryHasFooter = AvbTool.readFooter(factoryInitBoot) != null
        val patchedHasFooter = AvbTool.readFooter(initBootSrc) != null
        val preserveFooterless = !factoryHasFooter && !patchedHasFooter

        // 1) init_boot 处理：A15/16 重打无签名 AVBf 尾部；A17 无尾部镜像走 preserveFooterless 路径
        currentCoroutineContext().ensureActive()
        val initBootTmp = File(outDir, ".$OUT_INIT_BOOT.tmp")
        val initOutAlgoName: String
        val overrideInitDescs: List<AvbTool.Desc>
        val parentDescsBefore = AvbTool.descriptors(parentVbmetaSrc)
        val origParentInitDesc = parentDescsBefore.firstOrNull { it.tag == 2 && it.partitionName == "init_boot" }
            ?: error("$parentRel 缺少原始 HASH(init_boot) 描述符")

        if (preserveFooterless) {
            mutable.value = mutable.value.copy(message = "正在整理无尾部 init_boot 并重算哈希(A17 拓扑)", progress = 0.25f)
            val alignedLen = AvbTool.prepareFooterlessImage(initBootSrc, initBootTmp, factoryInitBoot.length())
            val hashAlg = origParentInitDesc.hashAlgorithm.ifBlank { "sha256" }
            val salt = if (origParentInitDesc.salt.isNotEmpty()) origParentInitDesc.salt else ByteArray(32).also { SecureRandom().nextBytes(it) }
            val newDigest = AvbTool.streamDigest(initBootTmp, alignedLen, hashAlg, salt)
            val newRaw = AvbTool.encodeHashDescriptor("init_boot", alignedLen, hashAlg, salt, newDigest)
            val newDesc = AvbTool.Desc().apply {
                tag = 2
                raw = newRaw
                partitionName = "init_boot"
                imageSize = alignedLen
                this.salt = salt
                digest = newDigest
                hashAlgorithm = hashAlg
            }
            overrideInitDescs = listOf(newDesc)
            initOutAlgoName = "NONE(footerless)"
            log(
                app,
                "init_boot 无尾部整理完成(preserveFooterless，对齐载荷 $alignedLen B，hash=$hashAlg，sha256=${sha256Of(initBootTmp).take(16)})",
            )
        } else {
            mutable.value = mutable.value.copy(message = "正在重建 init_boot 的 AVB 尾部", progress = 0.2f)
            copyFile(initBootSrc, initBootTmp)
            val initHdr = readHeader(initBootSrc) ?: readHeader(factoryInitBoot)
                ?: error("init_boot.img 里没有 AVB 结构，无法重签")
            val initSalt = saltOf(initBootSrc, origParentInitDesc.salt)
            val initProps = AvbTool.descriptors(initBootSrc).filter { it.tag == 0 }.map { it.raw }
            AvbTool.addHashFooter(
                initBootTmp, factoryInitBoot.length(), "init_boot", initHdr.algo, key,
                initHdr.rollback, initSalt, initProps,
            )
            overrideInitDescs = AvbTool.descriptors(initBootTmp).filter { it.tag == 2 && it.partitionName == "init_boot" }
            initOutAlgoName = AvbResign.algName(initHdr.algo)
            log(
                app,
                "init_boot 重建完成(算法 $initOutAlgoName，${initBootTmp.length()} B，sha256=${sha256Of(initBootTmp).take(16)})",
            )
        }
        val initOutSha = sha256Of(initBootTmp)

        // 2) 无损合并重签归属父分区（vbmeta.img 或 vbmeta_system.img），原样保留所有其他描述符、rollbackIndexLocation 与原大小
        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在重拼 $parentPartition", progress = 0.6f)
        val parentHdr = readHeader(parentVbmetaSrc) ?: error("$parentRel 不是 AVB 镜像")
        val minPadSize = parentVbmetaSrc.length().coerceIn(AvbTool.BLOCK.toLong(), 1024L * 1024L).toInt()
        val blob = AvbTool.buildVbmetaMergingDescriptors(
            baseVbmeta = parentVbmetaSrc,
            overrideDescriptors = overrideInitDescs,
            key = key,
            algId = parentHdr.algo,
            rollbackIndex = parentHdr.rollback,
            flags = parentHdr.flags,
            rollbackIndexLocation = parentHdr.rollbackIndexLocation,
            requiredMinor = parentHdr.requiredMinor,
            minPaddedSize = minPadSize,
        )
        val parentTmp = File(outDir, ".$parentOutName.tmp")
        AvbTool.writeFile(parentTmp, blob)
        val parentDescsAfter = AvbTool.descriptors(parentTmp)
        val parentOutSha = sha256Of(parentTmp)
        log(
            app,
            "$parentPartition 重建完成(${parentTmp.length()} B，rloc=${parentHdr.rollbackIndexLocation}，" +
                "描述符 ${parentDescsBefore.size} → ${parentDescsAfter.size}，sha256=${parentOutSha.take(16)})",
        )

        // 3) 暂存文件全部自检通过后再原子发布
        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在校验产物", progress = 0.85f)
        check(AvbResign.verify(parentTmp)) { "重建后的 $parentOutName 验签未通过" }
        verifyHashDescriptor(parentTmp, initBootTmp, "init_boot")
        if (!preserveFooterless) {
            verifySelfFooter(initBootTmp, "init_boot")
        }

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
            // CHAIN(boot) 始终位于顶层 vbmeta.img：当父分区为 vbmeta_system 时，从顶层 mainVbmetaSrc 核验 CHAIN(boot)
            val bootParentVbmeta = if (parentPartition == "vbmeta") parentTmp else mainVbmetaSrc
            val chainRes = AvbTool.verifyChainedPartition(
                parentVbmeta = bootParentVbmeta,
                childImage = bootOutFile,
                partitionName = "boot",
                expectedPublicKey = keyBlob,
                expectedPartitionSize = expectedBootCap,
            )
            verifiedBootSha = bootSha
            verifiedBootBytes = bootOutFile.length()
            verifiedBootAlgo = chainRes.algorithm
            log(app, "KPM 链式协同自检通过：顶层 vbmeta CHAIN(boot) 与 FinalProduct/boot.img 公钥及载荷完全一致")
        } else if (bootOutFile.exists()) {
            runCatching { bootOutFile.delete() }
        }
        log(app, "自检通过：$parentOutName 验签 OK，init_boot 哈希描述符与内容一致")

        currentCoroutineContext().ensureActive()
        val initBootOut = File(outDir, OUT_INIT_BOOT)
        val parentOut = File(outDir, parentOutName)
        val obsoleteOut = File(outDir, obsoleteOutName)
        if (obsoleteOut.exists()) {
            runCatching { obsoleteOut.delete() }
        }
        moveAtomic(initBootTmp, initBootOut)
        moveAtomic(parentTmp, parentOut)

        val expectedSpec = expectedManager.takeIf { it.isNotBlank() }?.let(ManagerCatalog::findById)
        val report = JSONObject()
            .put("format", "dashroot-final-product-v1")
            .put("task_id", id)
            .put("created_at_ms", System.currentTimeMillis())
            .put("mode", if (kpmEnabled) "non_chained_plus_chained_boot" else "non_chained")
            .put("kpm_enabled", kpmEnabled)
            .put("kpm_resign_task_id", if (kpmEnabled) expectedKpmResignTaskId else "")
            .put("build_route", if (useFactoryVbmeta) BuildRoute.SINGLE_STAGE_AOSP.wireName else BuildRoute.TWO_STAGE.wireName)
            .put("parent_vbmeta_partition", parentPartition)
            .put("init_boot_has_footer", !preserveFooterless)
            .apply {
                if (expectedSpec != null) {
                    put("manager_id", expectedSpec.id)
                    put("manager_name", expectedSpec.displayName)
                }
            }
            .put("vbmeta_source", parentRel)
            .put("vbmeta_source_sha256", parentSha)
            .put("init_boot_source", SRC_INIT_BOOT)
            .put("init_boot_source_sha256", ibSha)
            .put("output_dir", OUT_DIR)
            .put("outputs", org.json.JSONArray().apply {
                if (kpmEnabled) {
                    put(JSONObject().put("file", "$OUT_DIR/${KpmResignWorker.OUT_BOOT}")
                        .put("bytes", verifiedBootBytes).put("sha256", verifiedBootSha)
                        .put("avb_algorithm", verifiedBootAlgo))
                }
                put(JSONObject().put("file", "$OUT_DIR/$OUT_INIT_BOOT")
                    .put("bytes", initBootOut.length()).put("sha256", initOutSha)
                    .put("avb_algorithm", initOutAlgoName))
                put(JSONObject().put("file", "$OUT_DIR/$parentOutName")
                    .put("bytes", parentOut.length()).put("sha256", parentOutSha)
                    .put("avb_algorithm", AvbResign.algName(parentHdr.algo)))
            })
            .put("descriptors_before", parentDescsBefore.size)
            .put("descriptors_after", parentDescsAfter.size)
            .put("key_sha1", keySha1)
        writeReport(workspace, report)

        val message = if (kpmEnabled) {
            "已完成非链式重签并汇合 KPM 产物：FinalProduct 里的 boot.img($verifiedBootBytes B)、" +
                "init_boot.img(${initBootOut.length()} B)与 $parentOutName(${parentOut.length()} B)全部通过自检。"
        } else {
            "已完成非链式重签：FinalProduct 里的 init_boot.img(${initBootOut.length()} B)与 " +
                "$parentOutName(${parentOut.length()} B)都已用 testkey 重签并通过自检。"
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

    /** 完整溯源校验：原厂备份 → 修补源/产物（→ 重签源/产物）必须首尾相连，支持 `vbmeta` 与 `vbmeta_system`。 */
    private fun guardProducedByThisTask(
        workspace: File,
        parentPartition: String,
        parentSha: String,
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

        val factoryParentRel = "FactoryImage/$parentPartition.img"
        val expectedFactoryParent = backupImages[factoryParentRel].orEmpty()
        if (useFactoryVbmeta) {
            check(expectedFactoryParent.length == 64 && expectedFactoryParent == parentSha) {
                "$factoryParentRel 与提取报告登记的摘要不一致，请重新提取镜像"
            }
            return
        }
        val resignReport = File(File(workspace, "报告"), "resign.json")
        check(resignReport.isFile) { "缺少重签报告(resign.json)，请先完成第一阶段重签" }
        val parentEntry = runCatching {
            val images = JSONObject(resignReport.readText(Charsets.UTF_8)).optJSONArray("images")
            if (images == null) null else (0 until images.length())
                .mapNotNull { images.optJSONObject(it) }
                .firstOrNull { it.optString("partition") == parentPartition }
        }.getOrNull()
        val expectedResign = parentEntry?.optString("sha256").orEmpty()
        val recordedResignSrc = parentEntry?.optString("source_sha256").orEmpty()
        check(expectedResign.length == 64 && expectedResign == parentSha) {
            "ReSignedImage/$parentPartition.img 与重签报告登记的摘要不一致，请重新执行重签"
        }
        check(expectedFactoryParent.length == 64 && recordedResignSrc.length == 64 && recordedResignSrc == expectedFactoryParent) {
            "ReSignedImage/$parentPartition.img 并非基于当前原厂 $parentPartition 重签(疑似上一轮残留)，请重新执行第一阶段"
        }
    }

    /** 校验父镜像里名为 partition 的哈希描述符：image_size + sha256(salt||data) 都要对得上。 */
    private fun verifyHashDescriptor(parentVbmeta: File, data: File, partition: String) {
        val desc = AvbTool.descriptors(parentVbmeta).firstOrNull { it.tag == 2 && it.partitionName == partition }
            ?: error("重建后的 ${parentVbmeta.name} 里没有 $partition 的哈希描述符")
        val size = desc.imageSize
        check(size > 0 && size <= data.length()) { "$partition 的描述符长度超出文件" }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(data, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = size
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) error("$partition 读取中断")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        val actual = md.digest()
        check(MessageDigest.isEqual(actual, desc.digest)) {
            "$partition 的哈希描述符与内容不一致"
        }
    }

    /** 校验尾部自带的 vbmeta（add_hash_footer 写进去的那份）也自洽。 */
    private fun verifySelfFooter(image: File, partition: String) {
        val desc = AvbTool.descriptors(image).firstOrNull { it.tag == 2 && it.partitionName == partition }
            ?: error("${image.name} 里没有 $partition 的哈希描述符")
        val md = MessageDigest.getInstance("SHA-256")
        md.update(desc.salt)
        RandomAccessFile(image, "r").use { rf ->
            val buffer = ByteArray(1 shl 20)
            var left = desc.imageSize
            while (left > 0) {
                val read = rf.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (read <= 0) error("${image.name} 读取中断")
                md.update(buffer, 0, read)
                left -= read
            }
        }
        check(MessageDigest.isEqual(md.digest(), desc.digest)) { "${image.name} 自带尾部摘要不一致" }
    }

    private fun saltOf(image: File, fallbackSalt: ByteArray = ByteArray(0)): ByteArray {
        AvbTool.descriptors(image).firstOrNull { it.tag == 2 && it.salt.isNotEmpty() }?.let { return it.salt }
        if (fallbackSalt.isNotEmpty()) return fallbackSalt
        val salt = ByteArray(32)
        SecureRandom().nextBytes(salt)
        return salt
    }

    private class Hdr(
        val algo: Int,
        val rollback: Long,
        val flags: Int,
        val rollbackIndexLocation: Int,
        val requiredMinor: Int,
    )

    private fun readHeader(file: File): Hdr? = runCatching {
        RandomAccessFile(file, "r").use { rf ->
            val loc = AvbResign.locate(rf) ?: return null
            val h = AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
            Hdr(h.algo, h.rollback, h.flags, h.rollbackIndexLocation, h.requiredMinor)
        }
    }.getOrNull()

    private fun copyFile(src: File, dst: File) {
        if (dst.exists() && !dst.delete()) error("输出文件被占用：${dst.name}")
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
