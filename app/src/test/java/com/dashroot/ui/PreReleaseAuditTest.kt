package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PreReleaseAuditTest {

    @Test
    fun novaRunnerOutputNeverLeaksKernelSuBranding() {
        val nova = ManagerCatalog.SUKISU_NOVA
        assertEquals(
            "SukiSU Nova 模块已加载",
            TempSessionWorker.formatRunnerLineForUi("[ok] KernelSU module loaded", nova),
        )
        assertEquals(
            "SukiSU Nova 模块未加载",
            TempSessionWorker.formatRunnerLineForUi("[err] KernelSU module not loaded", nova),
        )
        assertEquals(
            "临时 Root 已就绪",
            TempSessionWorker.formatRunnerLineForUi("KernelSU ready", nova),
        )
        val mapped = TempSessionWorker.formatRunnerLineForUi("waiting for KernelSU daemon", nova)
        assertFalse("Nova 输出不应包含 KernelSU: $mapped", mapped.contains("KernelSU", ignoreCase = true))
        assertTrue(mapped.contains("SukiSU Nova"))
    }

    @Test
    fun supportedManagerPreservesBothEnabledManagersAndNormalizesUnknown() {
        assertEquals("KernelSU", supportedManager("KernelSU"))
        assertEquals("SukiSU Nova", supportedManager("SukiSU Nova"))
        assertEquals("SukiSU Nova", supportedManager("sukisu-nova"))
        assertEquals("KernelSU", supportedManager("unknown-manager"))
    }

    @Test
    fun stageTwoDueHandlesBootCountUnknownAndAdvancement() {
        assertFalse(StageProgress.stageTwoDue(marked = true, markedBootCount = -1, currentBootCount = 5))
        assertFalse(StageProgress.stageTwoDue(marked = true, markedBootCount = 5, currentBootCount = -1))
        assertFalse(StageProgress.stageTwoDue(marked = true, markedBootCount = 5, currentBootCount = 5))
        assertTrue(StageProgress.stageTwoDue(marked = true, markedBootCount = 5, currentBootCount = 6))
        assertFalse(StageProgress.stageTwoDue(marked = false, markedBootCount = 5, currentBootCount = 6))
    }
}
