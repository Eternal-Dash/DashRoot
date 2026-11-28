package com.dashroot.ui

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

internal data class MaterialRecord(val partition: String, val file: String, val bytes: Long, val digest: String)

/**
 * 整组素材的独立回读校验：大小、SHA-256、槽位标签、文件名全部对得上才算通过。
 *
 * 提取流程在发布前后各有一次读回；这里是发布完成后再从磁盘读一遍，
 * 保证完成页那句"大小和 SHA-256 回读校验均通过"有实际依据。
 */
internal suspend fun verifyMaterialFiles(
    workspace: File,
    slot: BootSlot,
    records: List<MaterialRecord>,
    allowMissingOptional: Boolean = false,
) {
    val allNames = factoryPartitionBases.map { "$it.img" }.toSet()
    val requiredNames = if (allowMissingOptional) {
        factoryPartitionBases.filterNot { it in optionalFactoryPartitions }.map { "$it.img" }.toSet()
    } else {
        allNames
    }
    val actualNames = records.map { it.file }.toSet()
    check(
        records.size == actualNames.size &&
            actualNames.all { it in allNames } &&
            requiredNames.all { it in actualNames },
    ) { "素材文件不完整或重名" }
    val buffer = ByteArray(256 * 1024)
    records.forEach { item ->
        check(item.partition == item.file.removeSuffix(".img") + slot.suffix) { "素材源槽或名称不符" }
        check(item.digest.matches(Regex("[a-f0-9]{64}"))) { "报告中的 SHA-256 无效" }
        val path = File(File(workspace, ExportSlotTag.FACTORY_DIR), item.file)
        check(Files.isRegularFile(path.toPath(), LinkOption.NOFOLLOW_LINKS) && item.bytes in 1..2147483648L && path.length() == item.bytes) {
            "${item.file} 缺失或大小与报告不符"
        }
        val md = MessageDigest.getInstance("SHA-256")
        var total = 0L
        path.inputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                check(total <= item.bytes) { "${item.file} 在校验期间发生变化" }
                md.update(buffer, 0, count)
            }
        }
        check(total == item.bytes && md.digest().hexDigest() == item.digest) { "${item.file} 内容与报告不符" }
    }
}
