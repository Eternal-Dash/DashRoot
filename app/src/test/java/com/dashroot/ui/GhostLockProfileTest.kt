package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** conf 解析与 profile 序列化的行为锁：格式一旦改动，这里先红。 */
class GhostLockProfileTest {

    private val conf = """
        # extractor 输出示例（截取）
        release = "6.6.118-android15-8-g350f378eb496-ab14943902-4k"
        kernel_major = 6
        recommend_shizuku = false
        route {
          select_stack {
            waiter_shift = -2
            enter_delay_us = 50000
          }
        }
        cred {
          copy_size = 136
          caps_offset = 48
          caps_count = 5
          caps_value = -1
        }
        task_struct {
          cred = 240
          real_cred = 248
        }
        fallback {
          to = "select_stack"
        }
    """.trimIndent()

    @Test
    fun parse_reads_scalars_sections_and_negatives() {
        val doc = GhConfParser.parse(conf)
        assertEquals("6.6.118-android15-8-g350f378eb496-ab14943902-4k", doc.str("release", ""))
        assertEquals(6L, doc.num("kernel_major"))
        assertEquals(0L, doc.num("recommend_shizuku"))
        assertEquals(-2L, doc.secNum("route.select_stack", "waiter_shift"))
        assertEquals(136L, doc.secNum("cred", "copy_size"))
        assertEquals(240L, doc.secNum("task_struct", "cred"))
        assertEquals("select_stack", doc.secStr("fallback", "to"))
    }

    @Test
    fun build_writes_expected_header_and_release() {
        val doc = GhConfParser.parse(conf)
        val bin = GhProfileBin.build(doc)

        // magic 0x0D000721 小端
        assertEquals(0x21, bin[0].toInt() and 0xFF)
        assertEquals(0x07, bin[1].toInt() and 0xFF)
        assertEquals(0x00, bin[2].toInt() and 0xFF)
        assertEquals(0x0D, bin[3].toInt() and 0xFF)
        // route = select_stack(2)
        assertEquals(GhProfileBin.ROUTE_SELECT_STACK, GhProfileBin.routeOf(bin))
        // release 圆回
        assertEquals(doc.str("release", ""), GhProfileBin.releaseOf(bin))
        // 段数 > 0 且长度合理
        assertTrue(bin.size > 200)
    }

    @Test
    fun build_requires_release() {
        val doc = GhConfParser.parse("kernel_major = 6")
        var failed = false
        try {
            GhProfileBin.build(doc)
        } catch (expected: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    /** 内置四份 profile（A15 的 6.6.56 与 A16 的 6.6.89 / 6.6.102 / 6.6.118）均必须携带精确内核串与 select_stack 路由。 */
    @Test
    fun bundledProfilesCarryTheTabletKernelRelease() {
        val expectedByFile = mapOf(
            "gki_6.6.56_ab12829524.bin" to "6.6.56-android15-8-g38447e018c92-ab12829524-4k",
            "gki_6.6.89_ab13680582.bin" to "6.6.89-android15-8-g14220ae4ce65-ab13680582-4k",
            "gki_6.6.102_ab14559830.bin" to "6.6.102-android15-8-g06bc416365ef-ab14559830-4k",
            "gki_6.6.118_ab14943902.bin" to "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
        )
        val dir = File("src/main/assets/profiles")
        if (!dir.isDirectory) return // 工作目录不是 app 模块时跳过，不影响常规构建
        val bins = dir.listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.sortedBy { it.name }.orEmpty()
        assertEquals(expectedByFile.keys.sorted(), bins.map { it.name })
        for (file in bins) {
            val bytes = file.readBytes()
            assertEquals(expectedByFile[file.name], GhProfileBin.releaseOf(bytes))
            assertEquals(GhProfileBin.ROUTE_SELECT_STACK, GhProfileBin.routeOf(bytes))
        }
    }

    @Test
    fun shortKernelRelease_trimsToMainAndKmiPrefix() {
        assertEquals(
            "6.6.118-android15-8",
            shortKernelRelease("6.6.118-android15-8-g350f378eb496-ab14943902-4k"),
        )
        assertEquals("未检测到", shortKernelRelease(null))
        assertEquals("未检测到", shortKernelRelease("   "))
    }

    @Test
    fun release_matches_only_for_matching_kernel() {
        val bin = GhProfileBin.build(GhConfParser.parse(conf))
        val release = GhProfileBin.releaseOf(bin)
        assertEquals(true, release == "6.6.118-android15-8-g350f378eb496-ab14943902-4k")
        assertEquals(false, release == "6.6.118-android15-8-g350f378eb496-ab14943902-5k")
        assertEquals("", GhProfileBin.releaseOf(ByteArray(4)))
    }
}
