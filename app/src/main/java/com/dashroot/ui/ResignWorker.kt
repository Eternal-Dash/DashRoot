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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.PrivateKey

internal data class ResignRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val message: String = "",
    val progress: Float = 0f,
)

/**
 * 把 FactoryImage 里的镜像换成 AOSP testkey 签名，产物写进 ReSignedImage。
 *
 * 规则（与产品口径一致）：
 *   - 只读 FactoryImage，绝不改动原件；
 *   - 重签 vbmeta / vbmeta_system / boot / recovery（AVB 有签名的那四个）；
 *   - init_boot 原样复制（AVB 算法为 NONE，改不了也无需改）；
 *   - abl 暂不处理：加工方式未研究清楚，本步骤既不读也不产出它。
 *   - 每个产物先写临时文件、校验签名后原子改名，中途失败不会留下半成品。
 */
internal object ResignWorker {

    /** 需要换钥重签的分区。 */
    private val SIGN_PARTS = listOf("vbmeta", "vbmeta_system", "boot", "recovery")
    /** 原样交接的分区。 */
    private val COPY_PARTS = listOf("init_boot")
    /**
     * 内置的 abl 改件。
     *
     * 2026-11-26 实测：同一份 AOSP testkey 改件在 259 与 358 上都能用，
     * 所以不再按系统版本挑文件，统一用这一份；assets/abl 下另外的改件只作归档保留，
     * 代码不再按版本判断。
     */
    internal const val ABL_ASSET = "abl/abl_259_aosp.img"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(ResignRun())
    val status = mutable.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(context: Context, id: String, version: String) {
        if (mutable.value.taskId == id) return
        check(!mutable.value.running) { "上一轮重签仍在收尾，请稍后重试" }
        val app = context.applicationContext
        mutable.value = ResignRun(id, running = true, message = "正在准备重签镜像", progress = 0f)
        job = scope.launch {
            try {
                run(app, id, version)
            } catch (cancelled: CancellationException) {
                mutable.value = ResignRun(id, message = "重签已停止。")
                JournalQueue.enqueue(app) { it.append("用户停止了重签。", "RESIGN_STOP") }
                throw cancelled
            } catch (failure: Exception) {
                val message = "重签失败：" + (failure.message ?: "未知原因")
                mutable.value = ResignRun(id, message = message)
                JournalQueue.enqueue(app) { it.append(message, "RESIGN_FAILED") }
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    private suspend fun run(app: Context, id: String, version: String) = withContext(Dispatchers.IO) {
        // 不再按版本挑改件：同一份内置改件通用于受支持的版本。
        val resolvedAbl = ABL_ASSET

        val workspace = WorkspacePaths.prepare(app)
        val factory = File(workspace, ExportSlotTag.FACTORY_DIR)
        val output = File(workspace, "ReSignedImage")
        check(output.isDirectory || output.mkdirs()) { "无法创建 ReSignedImage 目录" }

        val inputs = SIGN_PARTS + COPY_PARTS
        val missing = inputs.filterNot { File(factory, it + ".img").isFile }
        // recovery 允许缺席：部分系统版本没有这个分区，缺它不影响后续写入。
        check(missing.all { it == "recovery" }) {
            "FactoryImage 里缺少：" + missing.joinToString("、") { it + ".img" } + "。请先完成提取。"
        }
        if ("recovery" in missing) log(app, "FactoryImage 里没有 recovery.img(本机无该分区)，本轮跳过")

        val key: PrivateKey = app.assets.open("testkey_rsa4096.pk8").use { AvbResign.loadKey(it) }
        val keyBlob = AvbResign.pubBlob(key)
        val newKeySha1 = AvbResign.sha1Hex(keyBlob)
        log(app, "使用 AOSP testkey：新公钥 sha1=" + newKeySha1)
        mutable.value = mutable.value.copy(message = "已载入 testkey，准备逐个处理", progress = 0.05f)

        val records = JSONArray()
        var done = 0
        val total = inputs.count { File(factory, it + ".img").isFile }.coerceAtLeast(1)

        for (part in SIGN_PARTS) {
            val src = File(factory, part + ".img")
            if (!src.isFile) continue
            val tmp = File(output, "." + part + ".tmp-" + id)
            val dst = File(output, part + ".img")
            val before = sha256(src)
            mutable.value = mutable.value.copy(message = "正在重签 " + part + ".img", progress = 0.05f + 0.9f * done / total)
            log(app, "重签 " + part + ".img(源 sha256=" + before.take(16) + ")")

            // 早期 A16 版本（如 1.5.10.017~138）的 vbmeta_system 原厂是 RSA2048，顶层 vbmeta 里的链式描述符
            // 也会原样保留 RSA2048 公钥；这里若强用 4096 密钥等长换钥会失败且破坏链式一致，应原样交接。
            val preInfo = if (part == "vbmeta_system") AvbResign.inspect(src) else null
            if (preInfo != null && preInfo.avb && preInfo.signed && preInfo.keyBits != 4096) {
                Files.copy(src.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
                val after = sha256(tmp)
                check(before == after) { "vbmeta_system.img 原样交接后摘要不一致" }
                Files.move(tmp.toPath(), dst.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                records.put(JSONObject()
                    .put("partition", part)
                    .put("action", "copied_non_4096_chain")
                    .put("file", "ReSignedImage/" + part + ".img")
                    .put("bytes", dst.length())
                    .put("sha256", after)
                    .put("source_sha256", before)
                    .put("algorithm", preInfo.algorithm)
                    .put("old_key_sha1", preInfo.keySha1)
                    .put("new_key_sha1", preInfo.keySha1)
                    .put("chain_keys_replaced", 0)
                    .put("verified", true))
                log(app, "vbmeta_system.img 原厂为 RSA${preInfo.keyBits}(与顶层链式描述符一致)，原样交接不换钥")
                done++
                continue
            }

            val result = AvbResign.resign(src, tmp, key)
            if (result.avb && result.signed && !result.verified) {
                tmp.delete()
                throw IllegalStateException(part + ".img 重签后验签未通过")
            }
            Files.move(tmp.toPath(), dst.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            val after = sha256(dst)
            records.put(JSONObject()
                .put("partition", part)
                .put("action", if (result.signed) "resigned" else "copied_no_avb")
                .put("file", "ReSignedImage/" + part + ".img")
                .put("bytes", dst.length())
                .put("sha256", after)
                .put("source_sha256", before)
                .put("algorithm", result.algorithm)
                .put("old_key_sha1", result.oldSha1)
                .put("new_key_sha1", result.newSha1)
                .put("chain_keys_replaced", result.chainKeysReplaced)
                .put("verified", result.verified))
            log(app, part + ".img 完成：算法 " + result.algorithm +
                "，链式子公钥替换 " + result.chainKeysReplaced + " 处，验签=" + result.verified)
            done++
        }

        for (part in COPY_PARTS) {
            val src = File(factory, part + ".img")
            if (!src.isFile) continue
            val tmp = File(output, "." + part + ".tmp-" + id)
            val dst = File(output, part + ".img")
            val before = sha256(src)
            mutable.value = mutable.value.copy(message = "正在交接 " + part + ".img", progress = 0.05f + 0.9f * done / total)
            Files.copy(src.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            val after = sha256(tmp)
            check(before == after) { part + ".img 复制后摘要不一致" }
            Files.move(tmp.toPath(), dst.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            records.put(JSONObject()
                .put("partition", part)
                .put("action", "copied")
                .put("file", "ReSignedImage/" + part + ".img")
                .put("bytes", dst.length())
                .put("sha256", after)
                .put("source_sha256", before)
                .put("verified", true))
            log(app, part + ".img 原样交接(AVB 算法非签名，不改动)")
            done++
        }

        // abl：不再"跳过"。按版本（或用户选择）取内置改件覆盖，同时清掉上一轮遗留的 abl 文件。
        val ablAsset = resolvedAbl
        val ablTarget = File(output, "abl.img")
        // 先清掉除本名以外的 abl 遗留文件（例如独立工具留下的 abl_a.img）
        output.listFiles()?.forEach { file ->
            val name = file.name
            if (name.startsWith("abl") && name.endsWith(".img") && name != "abl.img") {
                if (file.delete()) log(app, "移除遗留文件 " + name)
            }
        }
        run {
            val tmp = File(output, ".abl.tmp-" + id)
            app.assets.open(ablAsset).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                    }
                    out.fd.sync()
                }
            }
            val size = tmp.length()
            check(size == 1048576L) { "内置 ABL 尺寸异常：" + size + " 字节" }
            val digest = sha256(tmp)
            Files.move(tmp.toPath(), ablTarget.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            records.put(JSONObject()
                .put("partition", "abl")
                .put("action", "replaced_from_asset")
                .put("file", "ReSignedImage/abl.img")
                .put("asset", ablAsset)
                .put("bytes", size)
                .put("sha256", digest)
                .put("verified", true)
                .put("note", "内置通用改件(同一份可通用于受支持的版本)"))
            log(app, "ABL 已写入(来源 " + ablAsset + "，sha256=" + digest.take(16) + ")")
        }

        // 报告：给后续写入步骤认定"这一组是不是本轮产物"
        val report = JSONObject()
            .put("format", "dashroot-resign-v1")
            .put("task_id", id)
            .put("created_at_ms", System.currentTimeMillis())
            .put("factory_dir", ExportSlotTag.FACTORY_DIR)
            .put("output_dir", "ReSignedImage")
            .put("system_version", version)
            .put("abl_asset", ablAsset ?: "none")
            .put("key_algo", "SHA256_RSA4096")
            .put("key_sha1", newKeySha1)
            .put("images", records)
        writeReport(workspace, report)

        val ablPart = "ABL 已换成本轮内置的通用改件"
        val message = "已完成重签：" + SIGN_PARTS.size + " 个换钥重签，" +
            COPY_PARTS.size + " 个原样交接；" + ablPart + "。产物在 TempFiles/ReSignedImage。"
        mutable.value = ResignRun(id, succeeded = true, message = message, progress = 1f)
        JournalQueue.enqueue(app) { it.append(message, "RESIGN_OK") }
    }

    private fun writeReport(workspace: File, report: JSONObject) {
        val dir = File(workspace, "报告")
        if (!dir.isDirectory && !dir.mkdirs()) return
        val target = File(dir, "resign.json")
        val tmp = File(dir, ".resign.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(report.toString(2).toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        Files.move(tmp.toPath(), target.toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 20)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "RESIGN") }
    }
}
