package com.dashroot.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExportSlotTagTest {
    @get:Rule val temporary = TemporaryFolder()
    private val receipt = ExportSlotTag(BootSlot.B, "product/build:123", "task-1")

    @Test fun persistedReceiptSurvivesReopenButRequiresTheSameBootSlotBuildAndTask() {
        val root = temporary.newFolder()
        receipt.publish(root)
        assertEquals("dashroot-slot-v1\nB\nproduct/build:123\ntask-1\n", File(root, ExportSlotTag.NAME).readText())
        ExportSlotTag.requireMatch(root, receipt, BootSlot.B)
        for (slot in listOf(null, BootSlot.A)) {
            assertTrue(runCatching { ExportSlotTag.requireMatch(root, receipt, slot) }.isFailure)
        }
        for (other in listOf(receipt.copy(fingerprint = "new-build"), receipt.copy(attempt = "task-2"))) {
            assertTrue(runCatching { ExportSlotTag.requireMatch(root, other, BootSlot.B) }.isFailure)
        }
    }

    @Test fun missingPartialMalformedOrSupersededReceiptStopsTheStep() {
        val root = temporary.newFolder()
        val tag = File(root, ExportSlotTag.NAME)
        assertTrue(runCatching { ExportSlotTag.requireMatch(root, receipt, BootSlot.B) }.isFailure)
        tag.writeText("B")
        assertTrue(runCatching { ExportSlotTag.requireMatch(root, receipt, BootSlot.B) }.isFailure)
        receipt.publish(root)
        val partial = File(root, "报告/factory-backup.incomplete")
        partial.parentFile!!.mkdir()
        partial.writeText("task-1")
        assertTrue(runCatching { ExportSlotTag.requireMatch(root, receipt, BootSlot.B) }.isFailure)
        partial.delete()
        receipt.copy(attempt = "new-task").publish(root)
        assertTrue(runCatching { ExportSlotTag.requireMatch(root, receipt, BootSlot.B) }.isFailure)
    }
}
