package com.dashroot.ui

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class SwapDirInitReport(
    val swapRoot: File,
    val created: List<String>,
    val skippedExisting: List<String>,
) {
    val summary: String
        get() = when {
            created.isEmpty() -> "目录均已存在，已按规则保留"
            skippedExisting.isEmpty() -> "已新建 ${created.size} 级目录"
            else -> "新建 ${created.size} 项 · 已有保留 ${skippedExisting.size} 项"
        }
}

internal data class SwapImageEntry(
    val partition: String,
    val fileName: String,
    val size: Long,
    val sha256: String,
)

internal data class SwapManifest(
    val sessionId: String,
    val slot: String,
    val fromManagerId: String,
    val targetManagerId: String,
    val targetVersionName: String = "",
    val targetVersionCode: Long = -1L,
    val kmi: String = "",
    val targetApkPath: String = "",
    val targetKsudPath: String = "",
    val targetKsudSha256: String = "",
    val targetLkmPath: String = "",
    val targetKsuinitPath: String = "",
    val outdatedImages: List<SwapImageEntry> = emptyList(),
    val parentVbmetaPartition: String = "",
    val initBootHasFooter: Boolean = true,
    val ablStatus: String = "",
    val vbmetaKeySha1: String = "",
    val overwriteInitBootSha256: String = "",
    val overwriteInitBootBytes: Long = 0L,
    val overwriteParentFileName: String = "",
    val overwriteParentSha256: String = "",
    val productImages: List<SwapImageEntry> = emptyList(),
    val writeReportPath: String = "",
    val imagesFlashed: Boolean = false,
) {
    fun toJsonString(): String = buildString {
        append("{\n")
        append("  \"format\": ").append(quoteJson(FORMAT)).append(",\n")
        append("  \"session_id\": ").append(quoteJson(sessionId)).append(",\n")
        append("  \"slot\": ").append(quoteJson(slot)).append(",\n")
        append("  \"from_manager_id\": ").append(quoteJson(fromManagerId)).append(",\n")
        append("  \"target_manager_id\": ").append(quoteJson(targetManagerId)).append(",\n")
        append("  \"target_version_name\": ").append(quoteJson(targetVersionName)).append(",\n")
        append("  \"target_version_code\": ").append(targetVersionCode).append(",\n")
        append("  \"kmi\": ").append(quoteJson(kmi)).append(",\n")
        append("  \"target_apk_path\": ").append(quoteJson(targetApkPath)).append(",\n")
        append("  \"target_ksud_path\": ").append(quoteJson(targetKsudPath)).append(",\n")
        append("  \"target_ksud_sha256\": ").append(quoteJson(targetKsudSha256)).append(",\n")
        append("  \"target_lkm_path\": ").append(quoteJson(targetLkmPath)).append(",\n")
        append("  \"target_ksuinit_path\": ").append(quoteJson(targetKsuinitPath)).append(",\n")
        append("  \"outdated_images\": ").append(encodeImages(outdatedImages)).append(",\n")
        append("  \"parent_vbmeta_partition\": ").append(quoteJson(parentVbmetaPartition)).append(",\n")
        append("  \"init_boot_has_footer\": ").append(initBootHasFooter).append(",\n")
        append("  \"abl_status\": ").append(quoteJson(ablStatus)).append(",\n")
        append("  \"vbmeta_key_sha1\": ").append(quoteJson(vbmetaKeySha1)).append(",\n")
        append("  \"overwrite_init_boot_sha256\": ").append(quoteJson(overwriteInitBootSha256)).append(",\n")
        append("  \"overwrite_init_boot_bytes\": ").append(overwriteInitBootBytes).append(",\n")
        append("  \"overwrite_parent_file_name\": ").append(quoteJson(overwriteParentFileName)).append(",\n")
        append("  \"overwrite_parent_sha256\": ").append(quoteJson(overwriteParentSha256)).append(",\n")
        append("  \"product_images\": ").append(encodeImages(productImages)).append(",\n")
        append("  \"write_report_path\": ").append(quoteJson(writeReportPath)).append(",\n")
        append("  \"images_flashed\": ").append(imagesFlashed).append("\n")
        append("}")
    }

    companion object {
        const val FORMAT = "dashroot-swap-manifest-v1"

        private fun quoteJson(value: String): String = buildString(value.length + 2) {
            append('"')
            for (c in value) {
                when (c) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
                }
            }
            append('"')
        }

        private fun encodeImages(list: List<SwapImageEntry>): String {
            if (list.isEmpty()) return "[]"
            return list.joinToString(prefix = "[\n    ", separator = ",\n    ", postfix = "\n  ]") { item ->
                "{\"partition\":${quoteJson(item.partition)},\"file\":${quoteJson(item.fileName)},\"bytes\":${item.size},\"sha256\":${quoteJson(item.sha256)}}"
            }
        }

        private fun decodeImages(raw: Any?): List<SwapImageEntry> {
            val arr = raw as? List<*> ?: return emptyList()
            return buildList {
                for (el in arr) {
                    val obj = el as? Map<*, *> ?: continue
                    val file = (obj["file"] as? String)?.trim().orEmpty()
                    val sha = (obj["sha256"] as? String)?.trim().orEmpty()
                    val bytes = (obj["bytes"] as? Number)?.toLong() ?: -1L
                    if (file.isNotEmpty() && sha.length == 64 && bytes > 0L) {
                        add(
                            SwapImageEntry(
                                partition = (obj["partition"] as? String)?.trim().orEmpty(),
                                fileName = file,
                                size = bytes,
                                sha256 = sha,
                            ),
                        )
                    }
                }
            }
        }

        fun fromJson(raw: String): SwapManifest? = runCatching {
            val obj = SwapJsonParser(raw).parseObject()
            if (obj["format"] != FORMAT) return null
            val sessionId = (obj["session_id"] as? String)?.trim().orEmpty()
            val slot = (obj["slot"] as? String)?.trim().orEmpty()
            val targetId = (obj["target_manager_id"] as? String)?.trim().orEmpty()
            if (sessionId.isEmpty() || slot.isEmpty() || targetId.isEmpty()) return null
            SwapManifest(
                sessionId = sessionId,
                slot = slot,
                fromManagerId = (obj["from_manager_id"] as? String)?.trim().orEmpty(),
                targetManagerId = targetId,
                targetVersionName = (obj["target_version_name"] as? String)?.trim().orEmpty(),
                targetVersionCode = (obj["target_version_code"] as? Number)?.toLong() ?: -1L,
                kmi = (obj["kmi"] as? String)?.trim().orEmpty(),
                targetApkPath = (obj["target_apk_path"] as? String)?.trim().orEmpty(),
                targetKsudPath = (obj["target_ksud_path"] as? String)?.trim().orEmpty(),
                targetKsudSha256 = (obj["target_ksud_sha256"] as? String)?.trim().orEmpty(),
                targetLkmPath = (obj["target_lkm_path"] as? String)?.trim().orEmpty(),
                targetKsuinitPath = (obj["target_ksuinit_path"] as? String)?.trim().orEmpty(),
                outdatedImages = decodeImages(obj["outdated_images"]),
                parentVbmetaPartition = (obj["parent_vbmeta_partition"] as? String)?.trim().orEmpty(),
                initBootHasFooter = obj["init_boot_has_footer"] as? Boolean ?: true,
                ablStatus = (obj["abl_status"] as? String)?.trim().orEmpty(),
                vbmetaKeySha1 = (obj["vbmeta_key_sha1"] as? String)?.trim().orEmpty(),
                overwriteInitBootSha256 = (obj["overwrite_init_boot_sha256"] as? String)?.trim().orEmpty(),
                overwriteInitBootBytes = (obj["overwrite_init_boot_bytes"] as? Number)?.toLong() ?: 0L,
                overwriteParentFileName = (obj["overwrite_parent_file_name"] as? String)?.trim().orEmpty(),
                overwriteParentSha256 = (obj["overwrite_parent_sha256"] as? String)?.trim().orEmpty(),
                productImages = decodeImages(obj["product_images"]),
                writeReportPath = (obj["write_report_path"] as? String)?.trim().orEmpty(),
                imagesFlashed = obj["images_flashed"] as? Boolean ?: false,
            )
        }.getOrNull()
    }
}

private class SwapJsonParser(private val text: String) {
    private var pos = 0

    fun parseObject(): Map<String, Any?> {
        val v = parseValue()
        skipWs()
        require(v is Map<*, *> && pos == text.length)
        @Suppress("UNCHECKED_CAST")
        return v as Map<String, Any?>
    }

    private fun skipWs() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    private fun consume(c: Char): Boolean {
        skipWs()
        if (pos < text.length && text[pos] == c) {
            pos++
            return true
        }
        return false
    }

    private fun parseValue(): Any? {
        skipWs()
        require(pos < text.length)
        return when (text[pos]) {
            '{' -> {
                pos++
                val map = LinkedHashMap<String, Any?>()
                if (!consume('}')) {
                    do {
                        val key = parseString()
                        require(consume(':'))
                        map[key] = parseValue()
                    } while (consume(','))
                    require(consume('}'))
                }
                map
            }
            '[' -> {
                pos++
                val list = ArrayList<Any?>()
                if (!consume(']')) {
                    do {
                        list += parseValue()
                    } while (consume(','))
                    require(consume(']'))
                }
                list
            }
            '"' -> parseString()
            't' -> { require(text.startsWith("true", pos)); pos += 4; true }
            'f' -> { require(text.startsWith("false", pos)); pos += 5; false }
            'n' -> { require(text.startsWith("null", pos)); pos += 4; null }
            else -> {
                val start = pos
                if (text[pos] == '-') pos++
                while (pos < text.length && text[pos] in '0'..'9') pos++
                var isDouble = false
                if (pos < text.length && text[pos] == '.') {
                    isDouble = true
                    pos++
                    while (pos < text.length && text[pos] in '0'..'9') pos++
                }
                val token = text.substring(start, pos)
                if (isDouble) token.toDouble() else token.toLong()
            }
        }
    }

    private fun parseString(): String {
        require(consume('"'))
        val sb = StringBuilder()
        while (pos < text.length) {
            when (val c = text[pos++]) {
                '"' -> return sb.toString()
                '\\' -> {
                    require(pos < text.length)
                    when (val e = text[pos++]) {
                        '"', '\\', '/' -> sb.append(e)
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val hex = text.substring(pos, pos + 4)
                            pos += 4
                            sb.append(hex.toInt(16).toChar())
                        }
                        else -> throw IllegalArgumentException("Bad escape: $e")
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("Unterminated string")
    }
}

/**
 * 置换构建专属隔离文件体系：
 * - 位于 TempFiles/SwapFile/{Outdated, Overwrite, Product}；
 * - 绝不触碰创生构建的 TempFiles/FactoryImage 与续态构建的 TempFiles/UpdateImage；
 * - 目录创建严格遵循“如果已有，则放弃”（幂等跳过不报错）；
 * - 清单存于应用私有目录 filesDir/swap-runtime/swap-manifest.json，保持 SwapFile 下整洁仅有三子目录。
 */
internal object SwapWorkspace {
    const val SWAP_DIR = "SwapFile"
    const val OUTDATED_DIR = "Outdated"
    const val OVERWRITE_DIR = "Overwrite"
    const val PRODUCT_DIR = "Product"
    const val WRITE_REPORT_NAME = "swap-write.json"
    private const val STAGING_DIR = ".staging"
    private const val RUNTIME_DIR = "swap-runtime"
    private const val MANIFEST_FILE = "swap-manifest.json"
    private val SESSION_ID_REGEX = Regex("[a-zA-Z0-9_-]{1,80}")

    fun swapRoot(tempFilesRoot: File): File = File(tempFilesRoot, SWAP_DIR)
    fun outdatedDir(tempFilesRoot: File): File = resolveInsideSwap(tempFilesRoot, OUTDATED_DIR)
    fun overwriteDir(tempFilesRoot: File): File = resolveInsideSwap(tempFilesRoot, OVERWRITE_DIR)
    fun productDir(tempFilesRoot: File): File = resolveInsideSwap(tempFilesRoot, PRODUCT_DIR)

    fun sessionStagingDir(tempFilesRoot: File, sessionId: String): File {
        require(SESSION_ID_REGEX.matches(sessionId)) { "非法置换会话标识：$sessionId" }
        return resolveInsideSwap(tempFilesRoot, "$STAGING_DIR/$sessionId")
    }

    /** 严格防御路径穿越与误触 FactoryImage / UpdateImage。 */
    fun resolveInsideSwap(tempFilesRoot: File, relativePath: String): File {
        require(relativePath.isNotBlank()) { "目标路径不能为空" }
        require(!relativePath.startsWith("/") && !relativePath.startsWith("\\")) { "拒绝绝对路径：$relativePath" }
        val normalized = relativePath.replace('\\', '/')
        val segments = normalized.split('/')
        require(
            segments.none {
                it == ".." ||
                    it.equals(ExportSlotTag.FACTORY_DIR, ignoreCase = true) ||
                    it.equals(ContinuityWorkspace.UPDATE_DIR, ignoreCase = true)
            },
        ) { "路径越界或触及受保护目录：$relativePath" }
        val root = swapRoot(tempFilesRoot).canonicalFile
        val candidate = File(root, normalized).canonicalFile
        val rootPath = root.path
        val candidatePath = candidate.path
        check(candidatePath == rootPath || candidatePath.startsWith(rootPath + File.separator)) {
            "路径超出 SwapFile 隔离边界：$relativePath"
        }
        return candidate
    }

    /**
     * 在 TempFiles 下创建 SwapFile 及其子目录 Outdated、Overwrite、Product。
     * 规则：如果对应目录已存在，则放弃创建并保留现有目录。
     */
    fun ensureDirectoriesIfAbsent(tempFilesRoot: File): SwapDirInitReport {
        val root = swapRoot(tempFilesRoot)
        val targets = listOf(
            SWAP_DIR to root,
            "$SWAP_DIR/$OUTDATED_DIR" to outdatedDir(tempFilesRoot),
            "$SWAP_DIR/$OVERWRITE_DIR" to overwriteDir(tempFilesRoot),
            "$SWAP_DIR/$PRODUCT_DIR" to productDir(tempFilesRoot),
        )
        val created = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        for ((label, dir) in targets) {
            when {
                dir.isDirectory -> skipped += label
                dir.exists() -> error("目标路径已存在同名非目录文件，无法建立工作区：$label")
                else -> {
                    check(dir.mkdirs() || dir.isDirectory) { "无法创建置换目录：$label" }
                    created += label
                }
            }
        }
        return SwapDirInitReport(
            swapRoot = root,
            created = created,
            skippedExisting = skipped,
        )
    }

    /** 同文件系统优先原子移动，跨分区兜底临时文件 fsync 替换。 */
    fun publishAtomically(source: File, destination: File) {
        check(source.isFile) { "待发布文件不存在：${source.name}" }
        val parent = destination.parentFile ?: error("目标缺少父目录：${destination.path}")
        check(parent.isDirectory || parent.mkdirs()) { "无法创建目标父目录：${parent.name}" }
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            return
        } catch (_: Exception) {
            // 跨卷或文件系统不支持 ATOMIC_MOVE 时走同目录临时文件 + fsync + replace
        }
        val tmp = File(parent, ".${destination.name}.swap.tmp")
        try {
            source.inputStream().use { input ->
                FileOutputStream(tmp).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                    out.fd.sync()
                }
            }
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            source.delete()
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** 互斥删除另一不归属父分区文件，杜绝混刷变砖。 */
    fun removeObsoleteParent(dir: File, activeParentPartition: String) {
        val obsolete = if (activeParentPartition == "vbmeta_system") "vbmeta.img" else "vbmeta_system.img"
        val file = File(dir, obsolete)
        if (file.exists()) {
            check(file.delete()) { "无法清理互斥旧父分区文件：${dir.name}/$obsolete" }
        }
    }

    fun manifestFile(context: Context): File {
        val dir = File(context.applicationContext.filesDir, RUNTIME_DIR)
        if (!dir.isDirectory) dir.mkdirs()
        return File(dir, MANIFEST_FILE)
    }

    fun writeManifest(context: Context, manifest: SwapManifest) {
        val dst = manifestFile(context)
        val tmp = File(dst.parentFile, ".$MANIFEST_FILE.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                out.write(manifest.toJsonString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            publishAtomically(tmp, dst)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun readManifest(context: Context): SwapManifest? {
        val file = manifestFile(context)
        if (!file.isFile) return null
        return runCatching { SwapManifest.fromJson(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    fun clearStaging(tempFilesRoot: File) {
        runCatching {
            val dir = resolveInsideSwap(tempFilesRoot, STAGING_DIR)
            if (dir.exists()) dir.deleteRecursively()
        }
    }
}
