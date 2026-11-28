package com.dashroot.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest

class FactoryBackupEngineTest {
    @get:Rule val temporary = TemporaryFolder()

    private class Source(
        val slot: BootSlot? = BootSlot.B,
        val truncated: Boolean = false,
        val changedSlot: Boolean = false,
        val cancelled: Boolean = false,
    ) : PartitionSource {
        val reads = mutableListOf<String>()
        private var checks = 0
        override suspend fun currentSlot(): BootSlot? {
            checks++
            return if (changedSlot && checks > 1) BootSlot.A else slot
        }
        override suspend fun size(name: String): Long = 4
        override suspend fun copy(name: String, output: OutputStream) {
            reads += name
            if (cancelled && name == "vbmeta_system_b") throw CancellationException("cancel")
            output.write(if (truncated && name == "vbmeta_system_b") byteArrayOf(1) else byteArrayOf(1, 2, 3, 4))
        }
    }

    private fun oldBackup(workspace: File) {
        val original = File(workspace, "FactoryImage").apply { mkdirs() }
        factoryPartitionBases.forEach { File(original, "$it.img").writeText("old-$it") }
    }

    private fun assertOldBackup(workspace: File) {
        factoryPartitionBases.forEach { assertEquals("old-$it", File(workspace, "FactoryImage/$it.img").readText()) }
    }

    @Test fun backsUpOnlyBAndOverwritesFlatImagesAfterReadback() = runBlocking {
        val workspace = temporary.newFolder()
        oldBackup(workspace)
        val source = Source()
        var published = false
        val result = FactoryBackupEngine(source).export(workspace, BootSlot.B, "task-ok", {}, { published = true })
        assertTrue(published)
        assertEquals(listOf("abl_b", "boot_b", "init_boot_b", "recovery_b", "vbmeta_b", "vbmeta_system_b"), source.reads)
        assertEquals(6, result.size)
        assertEquals(factoryPartitionBases.map { "$it.img" }.toSet(), File(workspace, "FactoryImage").list()!!.toSet())
        val hash = MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3, 4)).joinToString("") { "%02x".format(it) }
        result.forEach {
            assertArrayEquals(byteArrayOf(1, 2, 3, 4), File(workspace, "FactoryImage/${it.filename}").readBytes())
            assertEquals(hash, it.sha256)
            assertEquals(4L, it.size)
        }
        assertFalse(File(workspace, "FactoryImage/A").exists())
        assertFalse(File(workspace, "FactoryImage/B").exists())
    }

    @Test fun onlyAIsReadOnSlotA() = runBlocking {
        val workspace = temporary.newFolder()
        val source = Source(slot = BootSlot.A)
        FactoryBackupEngine(source).export(workspace, BootSlot.A, "slot-A", {}, {})
        assertEquals(selectedPartitionNames(BootSlot.A), source.reads)
    }

    @Test fun unknownSlotDoesNotReadAnything() = runBlocking {
        val workspace = temporary.newFolder()
        val source = Source(slot = null)
        val result = runCatching { FactoryBackupEngine(source).export(workspace, BootSlot.A, "unknown", {}, {}) }
        assertTrue(result.isFailure)
        assertTrue(source.reads.isEmpty())
    }

    @Test fun truncatedLastPartitionDoesNotReplaceAnyOldImage() = runBlocking {
        val workspace = temporary.newFolder()
        oldBackup(workspace)
        var published = false
        try {
            FactoryBackupEngine(Source(truncated = true)).export(workspace, BootSlot.B, "task-short", {}, { published = true })
            fail("Expected an incomplete backup to fail")
        } catch (_: IllegalStateException) { }
        assertFalse(published)
        assertOldBackup(workspace)
        assertFalse(File(workspace, ".备份暂存/task-short").exists())
    }

    @Test fun slotChangeStopsBeforeAnyPartitionIsRead() = runBlocking {
        val workspace = temporary.newFolder()
        oldBackup(workspace)
        val source = Source(changedSlot = true)
        try {
            FactoryBackupEngine(source).export(workspace, BootSlot.B, "task-slot", {}, {})
            fail("Expected slot change to pause")
        } catch (_: IllegalStateException) { }
        assertTrue(source.reads.isEmpty())
        assertOldBackup(workspace)
    }

    @Test fun cancellationLeavesNoPartialImageOrSuccessPublication() = runBlocking {
        val workspace = temporary.newFolder()
        oldBackup(workspace)
        var published = false
        try {
            FactoryBackupEngine(Source(cancelled = true)).export(workspace, BootSlot.B, "task-cancel", {}, { published = true })
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertFalse(published)
        assertOldBackup(workspace)
        assertFalse(File(workspace, ".备份暂存/task-cancel").exists())
    }
}
