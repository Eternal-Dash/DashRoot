package com.dashroot.ui

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Public export receipt. A consumer must also check this boot and its own task identity. */
internal data class ExportSlotTag(val slot: BootSlot, val fingerprint: String, val attempt: String) {
    init {
        require(fingerprint.isNotBlank() && fingerprint != "unknown" && fingerprint.length <= 512 &&
            fingerprint.none { it.isWhitespace() || it.isISOControl() })
        require(attempt.matches(Regex("[A-Za-z0-9-]{1,80}")))
    }

    fun publish(workspace: File) {
        val pending = File.createTempFile(".slot-", ".tmp", workspace)
        try {
            FileOutputStream(pending).use {
                it.write("dashroot-slot-v1\n${slot.label}\n$fingerprint\n$attempt\n".toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            Files.move(pending.toPath(), File(workspace, NAME).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { pending.delete() }
    }

    companion object {
        const val NAME = "running-slot.txt"
        const val FACTORY_DIR = "FactoryImage"
        /**
         * 只读标签本身：不核对任务 id。
         * 第二阶段可能已经重启过，任务 id 传不过来，但仍要保证"同一个槽、同一次开机"。
         */
        fun read(workspace: File): ExportSlotTag? {
            val file = File(workspace, NAME)
            if (!file.isFile) return null
            return runCatching {
                val lines = file.readText(Charsets.UTF_8).split("\n")
                if (lines.firstOrNull() != "dashroot-slot-v1") return null
                val slot = BootSlot.parse(lines.getOrNull(1)) ?: return null
                val fingerprint = lines.getOrNull(2).orEmpty()
                val attempt = lines.getOrNull(3).orEmpty()
                if (fingerprint.isEmpty() || attempt.isEmpty()) return null
                ExportSlotTag(slot, fingerprint, attempt)
            }.getOrNull()
        }

        fun requireMatch(workspace: File, expected: ExportSlotTag, live: BootSlot?) {
            check(live == expected.slot) { "当前运行槽与任务不符或无法确认" }
            check(!File(workspace, "报告/factory-backup.incomplete").exists()) { "本次导出尚未完整发布" }
            val file = File(workspace, NAME)
            val text = "dashroot-slot-v1\n${expected.slot.label}\n${expected.fingerprint}\n${expected.attempt}\n"
            val bytes = text.toByteArray(Charsets.UTF_8)
            check(file.isFile && file.length() == bytes.size.toLong() &&
                file.inputStream().buffered().use { input -> bytes.all { input.read() == (it.toInt() and 255) } && input.read() == -1 }) {
                "导出槽位标签缺失、已替换或与本次任务不符"
            }
        }
    }
}
