package com.dashroot.ui

import android.content.Context
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal enum class ContinuityCleanupState {
    ABORTED_STAGING_ONLY,
    FAILED_OR_AWAITING_REBOOT,
    VERIFIED_COMPLETE,
}

internal data class ContinuityImageEntry(
    val partition: String,
    val fileName: String,
    val size: Long,
    val sha256: String,
)

internal data class ContinuityManifest(
    val sessionId: String,
    val slot: String,
    val managerId: String,
    val fromVersion: String,
    val toVersion: String,
    val targetVersionCode: Long,
    val createdAtMs: Long = System.currentTimeMillis(),
    val initialImages: List<ContinuityImageEntry> = emptyList(),
    val patchedInitBootSha256: String = "",
    val patchedInitBootBytes: Long = 0L,
    val kmi: String = "",
    val cloudKsudSha256: String = "",
    val parentVbmetaPartition: String = "",
    val kernelModeVerdict: String = "",
    val initBootHasFooter: Boolean = true,
    val finalImages: List<ContinuityImageEntry> = emptyList(),
    val writeReportPath: String = "",
    val imagesFlashed: Boolean = false,
    val apkInstalledVerified: Boolean = false,
) {
    fun toJsonString(): String = buildString {
        append("{\n")
        append("  \"format\": ").append(quoteJson(FORMAT)).append(",\n")
        append("  \"session_id\": ").append(quoteJson(sessionId)).append(",\n")
        append("  \"slot\": ").append(quoteJson(slot)).append(",\n")
        append("  \"manager_id\": ").append(quoteJson(managerId)).append(",\n")
        append("  \"from_version\": ").append(quoteJson(fromVersion)).append(",\n")
        append("  \"to_version\": ").append(quoteJson(toVersion)).append(",\n")
        append("  \"target_version_code\": ").append(targetVersionCode).append(",\n")
        append("  \"created_at_ms\": ").append(createdAtMs).append(",\n")
        append("  \"initial_images\": ").append(encodeImages(initialImages)).append(",\n")
        append("  \"patched_init_boot_sha256\": ").append(quoteJson(patchedInitBootSha256)).append(",\n")
        append("  \"patched_init_boot_bytes\": ").append(patchedInitBootBytes).append(",\n")
        append("  \"kmi\": ").append(quoteJson(kmi)).append(",\n")
        append("  \"cloud_ksud_sha256\": ").append(quoteJson(cloudKsudSha256)).append(",\n")
        append("  \"parent_vbmeta_partition\": ").append(quoteJson(parentVbmetaPartition)).append(",\n")
        append("  \"kernel_mode_verdict\": ").append(quoteJson(kernelModeVerdict)).append(",\n")
        append("  \"init_boot_has_footer\": ").append(initBootHasFooter).append(",\n")
        append("  \"final_images\": ").append(encodeImages(finalImages)).append(",\n")
        append("  \"write_report_path\": ").append(quoteJson(writeReportPath)).append(",\n")
        append("  \"images_flashed\": ").append(imagesFlashed).append(",\n")
        append("  \"apk_installed_verified\": ").append(apkInstalledVerified).append("\n")
        append("}")
    }

    companion object {
        const val FORMAT = "dashroot-continuity-manifest-v1"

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

        private fun encodeImages(list: List<ContinuityImageEntry>): String {
            if (list.isEmpty()) return "[]"
            return list.joinToString(prefix = "[\n    ", separator = ",\n    ", postfix = "\n  ]") { item ->
                "{\"partition\":${quoteJson(item.partition)},\"file\":${quoteJson(item.fileName)},\"bytes\":${item.size},\"sha256\":${quoteJson(item.sha256)}}"
            }
        }

        private fun decodeImages(raw: Any?): List<ContinuityImageEntry> {
            val arr = raw as? List<*> ?: return emptyList()
            return buildList {
                for (el in arr) {
                    val obj = el as? Map<*, *> ?: continue
                    val file = (obj["file"] as? String)?.trim().orEmpty()
                    val sha = (obj["sha256"] as? String)?.trim().orEmpty()
                    val bytes = (obj["bytes"] as? Number)?.toLong() ?: -1L
                    if (file.isNotEmpty() && sha.length == 64 && bytes > 0L) {
                        add(
                            ContinuityImageEntry(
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

        fun fromJson(raw: String): ContinuityManifest? = runCatching {
            val obj = SimpleJsonParser(raw).parseObject()
            if (obj["format"] != FORMAT) return null
            val sessionId = (obj["session_id"] as? String)?.trim().orEmpty()
            val slot = (obj["slot"] as? String)?.trim().orEmpty()
            val managerId = (obj["manager_id"] as? String)?.trim().orEmpty()
            if (sessionId.isEmpty() || slot.isEmpty() || managerId.isEmpty()) return null
            ContinuityManifest(
                sessionId = sessionId,
                slot = slot,
                managerId = managerId,
                fromVersion = obj["from_version"] as? String ?: "",
                toVersion = obj["to_version"] as? String ?: "",
                targetVersionCode = (obj["target_version_code"] as? Number)?.toLong() ?: -1L,
                createdAtMs = (obj["created_at_ms"] as? Number)?.toLong() ?: 0L,
                initialImages = decodeImages(obj["initial_images"]),
                patchedInitBootSha256 = obj["patched_init_boot_sha256"] as? String ?: "",
                patchedInitBootBytes = (obj["patched_init_boot_bytes"] as? Number)?.toLong() ?: 0L,
                kmi = obj["kmi"] as? String ?: "",
                cloudKsudSha256 = obj["cloud_ksud_sha256"] as? String ?: "",
                parentVbmetaPartition = obj["parent_vbmeta_partition"] as? String ?: "",
                kernelModeVerdict = obj["kernel_mode_verdict"] as? String ?: "",
                initBootHasFooter = obj["init_boot_has_footer"] as? Boolean ?: true,
                finalImages = decodeImages(obj["final_images"]),
                writeReportPath = obj["write_report_path"] as? String ?: "",
                imagesFlashed = obj["images_flashed"] as? Boolean ?: false,
                apkInstalledVerified = obj["apk_installed_verified"] as? Boolean ?: false,
            )
        }.getOrNull()
    }
}

private class SimpleJsonParser(private val text: String) {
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
 * 续态构建专属隔离工作区：
 * - 严格隔离在 TempFiles/UpdateImage/{InitialImage,UpdatedImage,FinalImage}、.staging/<sessionId>/ 与 update-manifest.json；
 * - 绝不读写、覆写或清理创生构建的 TempFiles/FactoryImage；
 * - 严格路径穿越防线 + 不可静默降级的原子文件替换。
 */
internal object ContinuityWorkspace {
    const val UPDATE_DIR = "UpdateImage"
    const val INITIAL_DIR = "InitialImage"
    const val UPDATED_DIR = "UpdatedImage"
    const val FINAL_DIR = "FinalImage"
    const val STAGING_DIR = ".staging"
    const val MANIFEST_FILE = "update-manifest.json"
    const val WRITE_REPORT_NAME = "continuity-write.json"

    private val SESSION_ID_REGEX = Regex("[a-zA-Z0-9_-]{1,80}")

    fun updateRoot(tempFilesRoot: File): File = File(tempFilesRoot, UPDATE_DIR)
    fun initialDir(tempFilesRoot: File): File = resolveInsideUpdate(tempFilesRoot, INITIAL_DIR)
    fun updatedDir(tempFilesRoot: File): File = resolveInsideUpdate(tempFilesRoot, UPDATED_DIR)
    fun finalDir(tempFilesRoot: File): File = resolveInsideUpdate(tempFilesRoot, FINAL_DIR)
    fun stagingRoot(tempFilesRoot: File): File = resolveInsideUpdate(tempFilesRoot, STAGING_DIR)
    fun manifestFile(tempFilesRoot: File): File = resolveInsideUpdate(tempFilesRoot, MANIFEST_FILE)

    fun sessionStagingDir(tempFilesRoot: File, sessionId: String): File {
        require(SESSION_ID_REGEX.matches(sessionId)) { "非法续态会话标识：$sessionId" }
        return resolveInsideUpdate(tempFilesRoot, "$STAGING_DIR/$sessionId")
    }

    /** 严格防御路径穿越与误触 FactoryImage。 */
    fun resolveInsideUpdate(tempFilesRoot: File, relativePath: String): File {
        require(relativePath.isNotBlank()) { "目标路径不能为空" }
        require(!relativePath.startsWith("/") && !relativePath.startsWith("\\")) { "拒绝绝对路径：$relativePath" }
        val normalized = relativePath.replace('\\', '/')
        val segments = normalized.split('/')
        require(segments.none { it == ".." || it.equals(ExportSlotTag.FACTORY_DIR, ignoreCase = true) }) {
            "路径越界或触及受保护目录：$relativePath"
        }
        val root = updateRoot(tempFilesRoot).canonicalFile
        val candidate = File(root, normalized).canonicalFile
        val rootPath = root.path
        val candidatePath = candidate.path
        check(candidatePath == rootPath || candidatePath.startsWith(rootPath + File.separator)) {
            "路径超出 UpdateImage 隔离边界：$relativePath"
        }
        return candidate
    }

    fun prepareDirectories(tempFilesRoot: File) {
        val dirs = listOf(
            updateRoot(tempFilesRoot),
            initialDir(tempFilesRoot),
            updatedDir(tempFilesRoot),
            finalDir(tempFilesRoot),
            stagingRoot(tempFilesRoot),
        )
        dirs.forEach { dir ->
            check(!Files.isSymbolicLink(dir.toPath())) { "工作区目录异常（符号链接）：${dir.name}" }
            check(dir.isDirectory || dir.mkdirs()) { "无法创建续态工作区目录：${dir.name}" }
        }
    }

    /** 事务化原子替换，绝不静默降级为非原子拷贝。 */
    fun publishAtomically(stagedSource: File, destination: File) {
        require(stagedSource.isFile) { "待发布暂存文件不存在：${stagedSource.name}" }
        val parent = requireNotNull(destination.parentFile) { "目标缺少父目录：${destination.path}" }
        check(parent.isDirectory || parent.mkdirs()) { "无法创建发布父目录：${parent.path}" }
        Files.move(
            stagedSource.toPath(),
            destination.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    fun writeManifest(tempFilesRoot: File, manifest: ContinuityManifest) {
        prepareDirectories(tempFilesRoot)
        val target = manifestFile(tempFilesRoot)
        val tmp = resolveInsideUpdate(tempFilesRoot, ".${MANIFEST_FILE}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(manifest.toJsonString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        publishAtomically(tmp, target)
    }

    fun readManifest(tempFilesRoot: File): ContinuityManifest? {
        val file = manifestFile(tempFilesRoot)
        if (!file.isFile) return null
        return runCatching { ContinuityManifest.fromJson(file.readText(Charsets.UTF_8)) }.getOrNull()
    }

    /**
     * 按状态清理策略：
     * - 未提交的 .staging 可清理；
     * - 失败/中断/等待重启验收期间严禁自动清理 InitialImage 与 FinalImage；
     * - 仅在重启验收闭环完成后清理暂存与中间 UpdatedImage（保留 InitialImage 留档直至下一轮覆盖）。
     */
    fun cleanupByState(tempFilesRoot: File, state: ContinuityCleanupState) {
        val staging = stagingRoot(tempFilesRoot)
        if (staging.isDirectory) {
            staging.listFiles()?.forEach { it.deleteRecursively() }
        }
        when (state) {
            ContinuityCleanupState.ABORTED_STAGING_ONLY -> Unit
            ContinuityCleanupState.FAILED_OR_AWAITING_REBOOT -> Unit
            ContinuityCleanupState.VERIFIED_COMPLETE -> {
                val updated = updatedDir(tempFilesRoot)
                if (updated.isDirectory) {
                    updated.listFiles()?.forEach { if (it.isFile) it.delete() }
                }
            }
        }
    }
}

internal data class ContinuityPendingReboot(
    val sessionId: String,
    val expectedSlot: String,
    val managerId: String,
    val managerDisplayName: String,
    val targetPackage: String,
    val fromVersion: String,
    val toVersion: String,
    val targetVersionCode: Long,
    val expectedSignerSha256: String,
    val parentPartition: String,
    val writeReportPath: String,
    val markedBootCount: Int,
    val markedAtMs: Long,
)

/**
 * 续态构建跨重启持久化验收门禁：
 * 明确区分「镜像已写入·等待重启验收」与「重启后验收通过」。
 */
internal object ContinuityRebootGate {
    private const val PREFS = "continuity_reboot_gate"

    /** 纯逻辑：仅当存在待验收标记且开机计数严格前进时，才判定设备已重启待验收。 */
    fun isRebootVerificationDue(pending: Boolean, markedBootCount: Int, currentBootCount: Int): Boolean =
        pending && markedBootCount >= 0 && currentBootCount >= 0 && currentBootCount > markedBootCount

    fun bootCount(context: Context): Int = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: RuntimeException) {
        -1
    }

    fun markPending(
        context: Context,
        sessionId: String,
        slot: BootSlot,
        spec: ManagerSpec,
        fromVersion: String,
        toVersion: String,
        targetVersionCode: Long,
        parentPartition: String,
        writeReportPath: String,
    ): Boolean {
        val currentBoot = bootCount(context)
        return context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("pending", true)
            .putString("session_id", sessionId)
            .putString("expected_slot", slot.label)
            .putString("manager_id", spec.id)
            .putString("manager_display_name", spec.displayName)
            .putString("target_package", spec.officialPackage)
            .putString("from_version", fromVersion)
            .putString("to_version", toVersion)
            .putLong("target_version_code", targetVersionCode)
            .putString("expected_signer_sha256", spec.builtinSignerSha256)
            .putString("parent_partition", parentPartition)
            .putString("write_report_path", writeReportPath)
            .putInt("marked_boot_count", currentBoot)
            .putLong("marked_at_ms", System.currentTimeMillis())
            .commit()
    }

    fun readPending(context: Context): ContinuityPendingReboot? {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean("pending", false)) return null
        val slot = p.getString("expected_slot", null)?.takeIf { it.isNotBlank() } ?: return null
        val managerId = p.getString("manager_id", null)?.takeIf { it.isNotBlank() } ?: return null
        val targetPkg = p.getString("target_package", null)?.takeIf { it.isNotBlank() } ?: return null
        return ContinuityPendingReboot(
            sessionId = p.getString("session_id", "").orEmpty(),
            expectedSlot = slot,
            managerId = managerId,
            managerDisplayName = p.getString("manager_display_name", managerId).orEmpty(),
            targetPackage = targetPkg,
            fromVersion = p.getString("from_version", "").orEmpty(),
            toVersion = p.getString("to_version", "").orEmpty(),
            targetVersionCode = p.getLong("target_version_code", -1L),
            expectedSignerSha256 = p.getString("expected_signer_sha256", "").orEmpty(),
            parentPartition = p.getString("parent_partition", "vbmeta").orEmpty(),
            writeReportPath = p.getString("write_report_path", "").orEmpty(),
            markedBootCount = p.getInt("marked_boot_count", -1),
            markedAtMs = p.getLong("marked_at_ms", 0L),
        )
    }

    fun isVerificationDue(context: Context): Boolean {
        val pending = readPending(context) ?: return false
        return isRebootVerificationDue(true, pending.markedBootCount, bootCount(context))
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .clear()
            .commit()
    }
}
