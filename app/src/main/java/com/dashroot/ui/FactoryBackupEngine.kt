package com.dashroot.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestOutputStream
import java.security.MessageDigest

internal interface PartitionSource {
    suspend fun size(name: String): Long
    /** 分区不存在时返回 null（设备没有这个分区），读取失败仍然抛异常。 */
    suspend fun sizeOrNull(name: String): Long? = size(name)
    suspend fun copy(name: String, output: OutputStream)
    suspend fun currentSlot(): BootSlot?
}

/** 这些分区在某些系统版本上可能不存在；缺它们不影响后续写入（写入按实际存在的文件走）。 */
internal val optionalFactoryPartitions = setOf("abl", "recovery")

internal data class FactoryImage(val partition: String, val filename: String, val size: Long, val sha256: String)

/** All input reads finish before replacing old images; each replacement is an atomic rename. */
internal class FactoryBackupEngine(private val source: PartitionSource) {
    suspend fun export(
        workspace: File,
        slot: BootSlot,
        taskId: String,
        onProgress: suspend (String) -> Unit,
        beforePublish: suspend () -> Unit,
    ): List<FactoryImage> {
        require(Regex("[a-zA-Z0-9-]{1,80}").matches(taskId))
        val original = File(workspace, ExportSlotTag.FACTORY_DIR)
        val staging = File(workspace, ".备份暂存/$taskId")
        check(original.isDirectory || original.mkdirs()) { "无法创建镜像素材目录 FactoryImage" }
        check(staging.mkdirs()) { "镜像提取暂存目录已存在，请重新开始此步骤" }
        try {
            checkSlot(slot)
            val names = selectedPartitionNames(slot)
            val sizes = names.mapNotNull { name -> source.sizeOrNull(name)?.let { name to it } }.toMap()
            val absent = names.filterNot { it in sizes }
            // 只有可选分区允许缺席；关键分区缺一个就不可能成功，必须停下来说清楚。
            check(absent.all { it.removeSuffix(slot.suffix) in optionalFactoryPartitions }) {
                "设备缺少必要分区：" + absent.joinToString("、") + "，已停止提取"
            }
            check(sizes.values.all { it > 0 && it <= 2L * 1024 * 1024 * 1024 }) { "分区大小异常，已停止提取" }
            check(staging.usableSpace >= sizes.values.sum() + 32L * 1024 * 1024) { "存储空间不足，无法提取整组镜像" }
            if (absent.isNotEmpty()) onProgress("本机没有这些分区，本轮跳过：" + absent.joinToString("、"))
            var done = 0
            val records = sizes.entries.map { (name, size) ->
                currentCoroutineContext().ensureActive()
                checkSlot(slot)
                val filename = name.removeSuffix(slot.suffix) + ".img"
                done++
                onProgress("正在提取 $done/${sizes.size}：$name → ${ExportSlotTag.FACTORY_DIR}/$filename")
                val pending = File(staging, filename)
                val digest = MessageDigest.getInstance("SHA-256")
                FileOutputStream(pending).use { file ->
                    val stream = DigestOutputStream(file, digest)
                    source.copy(name, stream)
                    stream.flush()
                    file.fd.sync()
                }
                check(pending.length() == size) { "$name 提取不完整，旧镜像未替换" }
                val expectedHash = digest.digest().joinToString("") { "%02x".format(it) }
                // Read the saved file again, rather than treating a successful write as verification.
                val readback = MessageDigest.getInstance("SHA-256")
                pending.inputStream().use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        readback.update(buffer, 0, count)
                    }
                }
                check(readback.digest().joinToString("") { "%02x".format(it) } == expectedHash) { "$filename 回读校验失败" }
                FactoryImage(name, filename, size, expectedHash)
            }
            checkSlot(slot)
            currentCoroutineContext().ensureActive()
            // Invalidate any prior success report before the first replacement. A crash during
            // publication therefore cannot leave an old report certifying a mixed set of files.
            beforePublish()
            records.forEach { record ->
                currentCoroutineContext().ensureActive()
                Files.move(File(staging, record.filename).toPath(), File(original, record.filename).toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
            return records
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun checkSlot(expected: BootSlot) {
        slotPauseReason(expected, source.currentSlot())?.let { throw IllegalStateException(it) }
    }
}
