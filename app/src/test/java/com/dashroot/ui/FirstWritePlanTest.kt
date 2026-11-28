package com.dashroot.ui

import org.junit.Assert.*
import org.junit.Test

class FirstWritePlanTest {

    /** 目录列表顺序不可信：要按固定顺序写，abl 永远第一个。 */
    @Test fun writesInFixedOrderWhateverTheListingSays() {
        assertEquals(
            listOf("abl", "vbmeta", "boot", "init_boot", "recovery"),
            FirstWritePlan.build(listOf("recovery.img", "boot.img", "abl.img", "init_boot.img", "vbmeta.img")),
        )
        // vbmeta 必须先于 vbmeta_system。
        assertEquals(listOf("vbmeta", "vbmeta_system"),
            FirstWritePlan.build(listOf("vbmeta_system.img", "vbmeta.img")))
    }

    /** 用户选了"不替换 abl"时目录里没有 abl.img：只写其余分区，不报错。 */
    @Test fun missingAblIsAllowed() {
        assertEquals(
            listOf("vbmeta", "vbmeta_system", "boot", "init_boot", "recovery"),
            FirstWritePlan.build(listOf("vbmeta.img", "vbmeta_system.img", "boot.img", "init_boot.img", "recovery.img")),
        )
    }

    /** 混进别的东西就整组拒绝，绝不"挑认识的那几个写"。 */
    @Test fun unknownFilesRejectTheWholeGroup() {
        val unknown = assertThrows(IllegalStateException::class.java) {
            FirstWritePlan.build(listOf("boot.img", "system.img"))
        }
        assertTrue(unknown.message.orEmpty().contains("system.img"))

        val notImage = assertThrows(IllegalStateException::class.java) {
            FirstWritePlan.build(listOf("boot.img", "notes.txt"))
        }
        assertTrue(notImage.message.orEmpty().contains("notes.txt"))
    }

    @Test fun emptyDirectoryAndDotFilesAreNotAWritableGroup() {
        assertThrows(IllegalStateException::class.java) { FirstWritePlan.build(emptyList()) }
        // 只留临时文件（重签中断留下的 .boot.tmp-xxx）时也不许开写。
        assertThrows(IllegalStateException::class.java) { FirstWritePlan.build(listOf(".boot.tmp-abc")) }
    }

    /** 日志目录契约：一个 Log 目录，旧的中文目录只作为迁移来源。 */
    @Test fun logDirectoryIsOnePlace() {
        assertEquals("Log", WorkspacePaths.LOG_DIR)
        assertEquals("日志", WorkspacePaths.LEGACY_LOG_DIR)
    }
}
