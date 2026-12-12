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
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom

internal data class KpmResignRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * KPM 步骤 2（链式重签启动镜像）：
 *
 * 严格遵循 AOSP AVB 2.0 链式分区语义：
 *   1) 读取 FactoryImage/boot.img 的原厂 AVB 元数据（partition_size、algorithm、rollback_index、salt、hash_algorithm、props）；
 *   2) 校验父 vbmeta（单阶段读 FactoryImage/vbmeta.img，两阶段读 ReSignedImage/vbmeta.img）中唯一 CHAIN(boot) 公钥与 testkey_rsa4096 全字节一致；
 *   3) 流式读取 PatchedImage/boot.img 净载荷输出至 FinalProduct/boot.img 并打上 testkey_rsa4096 链式签名尾部；
 *   4) 调用 AvbTool.verifyChainedPartition 做父子全字节公钥 + 签名 + 流式载荷摘要验收；
 *   5) 绝不改动父 vbmeta（父 vbmeta 在后续「处理管理器镜像」中照常仅合并原父描述符与 init_boot 描述符）。
 */
internal object KpmResignWorker {

    const val SRC_PATCHED_BOOT = "PatchedImage/boot.img"
    const val SRC_FACTORY_BOOT = "FactoryImage/boot.img"
    const val OUT_DIR = FinalProductWorker.OUT_DIR
    const val OUT_BOOT = "boot.img"
    const val REPORT_NAME = "kpm-resign.json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(KpmResignRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(
        context: Context,
        taskId: String,
        useFactoryVbmeta: Boolean,
        expectedPatchTaskId: String = "",
    ) {
        if (mutable.value.taskId == taskId) return
        check(!mutable.value.running) { "上一轮链式重签仍在进行" }
        val app = context.applicationContext
        mutable.value = KpmResignRun(taskId, running = true, message = "正在核对修补后的 boot.img 与原厂元数据", progress = 0.05f)
        job = scope.launch {
            try {
                run(app, taskId, useFactoryVbmeta, expectedPatchTaskId)
            } catch (cancelled: CancellationException) {
                mutable.value = KpmResignRun(taskId, message = "链式重签已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了启动镜像链式重签。", "KPM_RESIGN_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "链式重签失败：" + (failure.message ?: "未知原因")
                mutable.value = KpmResignRun(taskId, message = message)
                JournalQueue.enqueue(app) { it.append(message, "KPM_RESIGN_FAILED") }
            }
        }
        job?.invokeOnCompletion { cause ->
            synchronized(this@KpmResignWorker) {
                if (cause is CancellationException && mutable.value.taskId == taskId && mutable.value.running) {
                    mutable.value = KpmResignRun(taskId, message = "链式重签已停止。")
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
        expectedPatchTaskId: String,
    ) = withContext(Dispatchers.IO) {
        val workspace = WorkspacePaths.prepare(app)
        val patchedBoot = File(workspace, SRC_PATCHED_BOOT)
        val factoryBoot = File(workspace, SRC_FACTORY_BOOT)
        val parentRel = if (useFactoryVbmeta) FinalProductWorker.SRC_FACTORY_VBMETA else FinalProductWorker.SRC_VBMETA
        val parentVbmeta = File(workspace, parentRel)

        check(patchedBoot.isFile && patchedBoot.length() > 0L) { "缺少 $SRC_PATCHED_BOOT，请先完成 KPM 内核修补。" }
        check(factoryBoot.isFile && factoryBoot.length() > 0L) { "缺少 $SRC_FACTORY_BOOT，请先完成原厂镜像提取。" }
        check(parentVbmeta.isFile && parentVbmeta.length() > 0L) { "缺少父校验镜像($parentRel)，无法执行链式重签。" }

        val patchedSha = sha256Of(patchedBoot)
        val factorySha = sha256Of(factoryBoot)
        val parentSha = sha256Of(parentVbmeta)
        verifyPatchReport(workspace, patchedSha, factorySha, expectedPatchTaskId)

        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在读取原厂 boot AVB 元数据并核对父链", progress = 0.2f)

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val keySha1 = AvbResign.sha1Hex(keyBlob)

        // 先验父 vbmeta 的 CHAIN(boot) 公钥确为本轮 testkey_rsa4096
        val parentDescs = AvbTool.descriptors(parentVbmeta)
        val chainBoot = parentDescs.filter { it.tag == 4 && it.partitionName == "boot" }
        check(chainBoot.size == 1) { "父 $parentRel 中缺少唯一的 CHAIN(boot) 描述符(${chainBoot.size})，无法链式重签。" }
        check(MessageDigest.isEqual(chainBoot.single().publicKey, keyBlob)) {
            "父 $parentRel 的 CHAIN(boot) 公钥与内置 testkey 不一致，请确认构建路径或回到上一步跳过 KPM。"
        }

        // 从原厂 FactoryImage/boot.img 读取原厂元数据（不从 magiskboot 重打包产物读取）
        val factoryHdr = readHeader(factoryBoot) ?: error("原厂 boot.img 缺少 AVB 结构，无法提取链式重签参数")
        check(factoryHdr.algo != 0) { "原厂 boot.img 未带签名算法(NONE)，不是链式签名分区" }
        val factoryDescs = AvbTool.descriptors(factoryBoot)
        val factoryHashDesc = factoryDescs.firstOrNull { it.tag == 2 && it.partitionName == "boot" }
            ?: error("原厂 boot.img 缺少 HASH(boot) 描述符")
        val salt = factoryHashDesc.salt.takeIf { it.isNotEmpty() } ?: ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hashAlg = factoryHashDesc.hashAlgorithm.ifBlank { "sha256" }
        val propsRaw = factoryDescs.filter { it.tag == 0 }.map { it.raw }
        val partitionSize = factoryBoot.length()

        log(
            app,
            "链式重签参数：partition_size=$partitionSize, algo=${AvbResign.algName(factoryHdr.algo)}, " +
                "hash=$hashAlg, rollback_index=${factoryHdr.rollback}, props=${propsRaw.size}, parent=$parentRel",
        )

        currentCoroutineContext().ensureActive()
        mutable.value = mutable.value.copy(message = "正在流式为 boot.img 添加链式签名尾部", progress = 0.48f)

        val outDir = File(workspace, OUT_DIR)
        check(outDir.isDirectory || outDir.mkdirs()) { "无法创建 $OUT_DIR 目录" }
        val tmpOut = File(outDir, ".$OUT_BOOT.tmp")
        val finalOut = File(outDir, OUT_BOOT)

        try {
            AvbTool.addHashFooterToCopy(
                src = patchedBoot,
                dst = tmpOut,
                partitionSize = partitionSize,
                partitionName = "boot",
                algId = factoryHdr.algo,
                key = key,
                rollbackIndex = factoryHdr.rollback,
                salt = salt,
                propsRaw = propsRaw,
                hashAlgorithm = hashAlg,
                headerFlags = 0,
                rollbackIndexLocation = 0,
            )

            currentCoroutineContext().ensureActive()
            mutable.value = mutable.value.copy(message = "正在执行父子 CHAIN(boot) 全字节公钥与载荷验收", progress = 0.8f)
            val verified = AvbTool.verifyChainedPartition(
                parentVbmeta = parentVbmeta,
                childImage = tmpOut,
                partitionName = "boot",
                expectedPublicKey = keyBlob,
                expectedPartitionSize = partitionSize,
                expectedRollbackIndex = factoryHdr.rollback,
            )

            val outSha = sha256Of(tmpOut)
            moveAtomic(tmpOut, finalOut)

            val report = JSONObject()
                .put("format", "dashroot-kpm-resign-v1")
                .put("task_id", id)
                .put("patch_task_id", expectedPatchTaskId)
                .put("created_at_ms", System.currentTimeMillis())
                .put("mode", "chained")
                .put("build_route", if (useFactoryVbmeta) BuildRoute.SINGLE_STAGE_AOSP.wireName else BuildRoute.TWO_STAGE.wireName)
                .put("parent_vbmeta", parentRel)
                .put("parent_vbmeta_sha256", parentSha)
                .put("factory_boot", SRC_FACTORY_BOOT)
                .put("factory_boot_sha256", factorySha)
                .put("source", SRC_PATCHED_BOOT)
                .put("source_sha256", patchedSha)
                .put("output", "$OUT_DIR/$OUT_BOOT")
                .put("output_sha256", outSha)
                .put("bytes", finalOut.length())
                .put("payload_bytes", verified.imageSize)
                .put("avb_algorithm", verified.algorithm)
                .put("hash_algorithm", verified.hashAlgorithm)
                .put("rollback_index", verified.rollbackIndex)
                .put("parent_rollback_location", verified.parentRollbackLocation)
                .put("key_sha1", keySha1)
            writeReport(workspace, report)

            val msg = "已完成 boot.img 链式重签(${finalOut.length()} B，${verified.algorithm}，rollback=${verified.rollbackIndex})，父子 CHAIN(boot) 全字节验收通过。"
            log(app, msg)
            mutable.value = KpmResignRun(id, succeeded = true, message = msg, progress = 1f)
        } finally {
            if (tmpOut.exists()) runCatching { tmpOut.delete() }
        }
    }

    private fun verifyPatchReport(
        workspace: File,
        patchedSha: String,
        factorySha: String,
        expectedPatchTaskId: String,
    ) {
        val file = File(File(workspace, "报告"), KpmPatchWorker.REPORT_NAME)
        check(file.isFile) { "缺少 KPM 修补报告(${KpmPatchWorker.REPORT_NAME})，请先完成上一步修补。" }
        val json = runCatching { JSONObject(file.readText(Charsets.UTF_8)) }
            .getOrElse { error("KPM 修补报告已损坏，请重新执行上一步修补。") }
        if (expectedPatchTaskId.isNotBlank()) {
            check(json.optString("task_id") == expectedPatchTaskId) {
                "PatchedImage/boot.img 不是本轮 KPM 修补的产物，请重新执行上一步。"
            }
        }
        check(json.optString("output_sha256") == patchedSha) {
            "PatchedImage/boot.img 与修补报告摘要不一致，请重新执行上一步。"
        }
        check(json.optString("source_sha256") == factorySha) {
            "PatchedImage/boot.img 并非基于当前原厂 boot.img 修补，请重新执行上一步。"
        }
    }

    private fun readHeader(file: File): AvbResign.Hdr? = RandomAccessFile(file, "r").use { rf ->
        val loc = AvbResign.locate(rf) ?: return null
        AvbResign.Hdr.parse(AvbResign.read(rf, loc.voff, 256))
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
        JournalQueue.enqueue(app) { it.append(line, "KPM_RESIGN") }
    }
}
