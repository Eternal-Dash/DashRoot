package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

internal data class ContinuityExtractResult(
    val slot: BootSlot,
    val images: List<ContinuityImageEntry>,
    val skippedOptional: List<String>,
    val summary: String,
    val detail: String,
)

/**
 * 续态构建步骤 02：提取设备当前活动槽更新前镜像至 TempFiles/UpdateImage/InitialImage。
 * - 与创生构建共用 ExportLock 全局互斥锁；
 * - 绝不触碰 TempFiles/FactoryImage；
 * - 先落 .staging/<sessionId>/，逐文件 fsync + SHA-256 整文件回读校验，全过后再原子发布并落盘 update-manifest.json。
 */
internal object ContinuityExtractWorker {

    suspend fun extract(
        context: Context,
        sessionId: String,
        expectedSlot: BootSlot,
        request: ContinuityLaunchRequest,
        onProgress: suspend (Float, Int, String) -> Unit,
    ): ContinuityExtractResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val workspace = WorkspacePaths.prepare(app)
        val source = RootPartitionSource()

        onProgress(0.04f, 0, "正在申请工作区互斥锁并建立 UpdateImage 目录…")
        acquireExportLock().use {
            ContinuityWorkspace.prepareDirectories(workspace)
            val initialDir = ContinuityWorkspace.initialDir(workspace)
            val stagingDir = ContinuityWorkspace.sessionStagingDir(workspace, sessionId)
            if (stagingDir.exists()) stagingDir.deleteRecursively()
            check(stagingDir.mkdirs()) { "无法创建提取暂存目录：${stagingDir.name}" }

            try {
                slotPauseReason(expectedSlot, source.currentSlot())?.let { error(it) }
                val names = selectedPartitionNames(expectedSlot)
                val sizes = names.mapNotNull { name -> source.sizeOrNull(name)?.let { name to it } }.toMap()
                val absent = names.filterNot { it in sizes }
                check(absent.all { it.removeSuffix(expectedSlot.suffix) in optionalFactoryPartitions }) {
                    "当前槽缺少关键分区：${absent.joinToString("、")}，已停止提取"
                }
                check(sizes.values.all { it > 0L && it <= 2L * 1024L * 1024L * 1024L }) {
                    "检测到分区大小异常，已停止提取"
                }
                check(stagingDir.usableSpace >= sizes.values.sum() + 32L * 1024L * 1024L) {
                    "内部存储可用空间不足，无法完整提取更新前镜像快照"
                }

                onProgress(0.10f, 1, "工作区已就绪，开始提取 ${expectedSlot.label} 槽 ${sizes.size} 个分区…")
                val entries = mutableListOf<ContinuityImageEntry>()
                var idx = 0
                for ((partition, size) in sizes) {
                    currentCoroutineContext().ensureActive()
                    slotPauseReason(expectedSlot, source.currentSlot())?.let { error(it) }
                    val fileName = partition.removeSuffix(expectedSlot.suffix) + ".img"
                    idx++
                    val baseP = 0.10f + 0.72f * ((idx - 1).toFloat() / sizes.size.coerceAtLeast(1))
                    onProgress(baseP, 1, "正在提取 $idx/${sizes.size}：$partition → UpdateImage/InitialImage/$fileName")

                    val pending = File(stagingDir, fileName)
                    val digest = MessageDigest.getInstance("SHA-256")
                    FileOutputStream(pending).use { out ->
                        val dos = DigestOutputStream(out, digest)
                        source.copy(partition, dos)
                        dos.flush()
                        out.fd.sync()
                    }
                    check(pending.length() == size) { "$partition 提取长度不完整（期望 $size B，实际 ${pending.length()} B）" }
                    val expectedSha = digest.digest().joinToString("") { "%02x".format(it) }

                    // 整文件回读二次校验
                    val readBack = sha256Of(pending)
                    check(readBack == expectedSha) { "$fileName 回读 SHA-256 校验失败" }

                    entries += ContinuityImageEntry(
                        partition = partition,
                        fileName = fileName,
                        size = size,
                        sha256 = expectedSha,
                    )
                }

                currentCoroutineContext().ensureActive()
                slotPauseReason(expectedSlot, source.currentSlot())?.let { error(it) }
                onProgress(0.88f, 2, "全部镜像回读核验通过，正在原子发布至 InitialImage…")

                // 清理 InitialImage 中不在本轮快照的旧 .img，避免旧槽位残留干扰分析
                val currentFileNames = entries.map { it.fileName }.toSet()
                initialDir.listFiles()?.forEach { stale ->
                    if (stale.isFile && stale.name.endsWith(".img") && stale.name !in currentFileNames) {
                        stale.delete()
                    }
                }
                entries.forEach { item ->
                    currentCoroutineContext().ensureActive()
                    val src = File(stagingDir, item.fileName)
                    val dst = ContinuityWorkspace.resolveInsideUpdate(workspace, "${ContinuityWorkspace.INITIAL_DIR}/${item.fileName}")
                    ContinuityWorkspace.publishAtomically(src, dst)
                }

                val targetCode = request.targetVersionCode
                    ?: error("缺少目标版本号（targetVersionCode），无法建立续态清单")
                val manifest = ContinuityManifest(
                    sessionId = sessionId,
                    slot = expectedSlot.label,
                    managerId = request.spec.id,
                    fromVersion = request.fromVersion,
                    toVersion = request.toVersion,
                    targetVersionCode = targetCode,
                    initialImages = entries,
                )
                ContinuityWorkspace.writeManifest(workspace, manifest)

                val totalMb = entries.sumOf { it.size } / (1024.0 * 1024.0)
                val skipNote = if (absent.isEmpty()) "" else "（跳过本机不存在的可选分区：${absent.joinToString("、")}）"
                val detail = "已提取 ${expectedSlot.label} 槽共 ${entries.size} 个更新前镜像至 TempFiles/UpdateImage/InitialImage（总计 ${"%.1f".format(totalMb)} MB，全量 SHA-256 回读一致），FactoryImage 未被改动$skipNote。请确认后进入修补步骤。"
                JournalQueue.enqueue(app) { it.append("续态提取完成：${expectedSlot.label} 槽 ${entries.size} 个镜像写入 UpdateImage/InitialImage", "CONT_EXTRACT_OK") }
                onProgress(1f, 3, "提取与回读校验全部完成")
                ContinuityExtractResult(
                    slot = expectedSlot,
                    images = entries,
                    skippedOptional = absent,
                    summary = "已提取 ${entries.size} 个镜像至 InitialImage",
                    detail = detail,
                )
            } finally {
                stagingDir.deleteRecursively()
            }
        }
    }
}
