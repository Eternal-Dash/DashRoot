package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * profile 段名与上游 schema 对齐测试。
 *
 * 上游（LSPosed/LSPrivilege）docs/kernel_profiles/defaults.md 的路径是 `routes.select_stack.*`（复数），
 * 而 DashRoot 一直写 `route.select_stack`（单数），因此 route 时序参数从未生效（只是恰好等于默认值）。
 * 修复要求：新段用上游名字，同时保留旧段以兼容老二进制。
 */
class GhostLockRouteAliasesTest {

    private val conf = """
        release = "6.6.118-android15-8-g350f378eb496-ab14943902-4k"
        kernel_major = 6
        route {
          select_stack {
            waiter_shift = -2
            enter_delay_us = 50000
            timeout_us = 200000
          }
        }
    """.trimIndent()

    @Test
    fun builtProfileCarriesUpstreamRouteSectionName() {
        val bin = GhProfileBin.build(GhConfParser.parse(conf))
        val sections = sectionsOf(bin)
        val routes = sections["routes.select_stack"]
            ?: error("缺少上游段名 routes.select_stack，实际段：${sections.keys}")
        assertEquals(50000L, routes["enter_delay_us"])
        assertEquals(200000L, routes["timeout_us"])
    }

    @Test
    fun consumerCallsLiveUnderTheRouteSection() {
        val bin = GhProfileBin.build(GhConfParser.parse(conf))
        val routes = sectionsOf(bin)["routes.select_stack"] ?: error("缺少 routes.select_stack")
        assertEquals(1L, routes["consumer_max_calls"])
        assertEquals(1L, routes["consumer_burst_calls"])
    }

    @Test
    fun legacySingularSectionIsStillEmittedForOlderBinaries() {
        val bin = GhProfileBin.build(GhConfParser.parse(conf))
        val legacy = sectionsOf(bin)["route.select_stack"]
            ?: error("旧段名 route.select_stack 被移除了，老二进制会读不到参数")
        assertEquals(50000L, legacy["enter_delay_us"])
    }

    @Test
    fun stageAndHandoffSectionsKeepTheirUpstreamNames() {
        val sections = sectionsOf(GhProfileBin.build(GhConfParser.parse(conf)))
        assertTrue(sections.containsKey("execution.stages"))
        assertTrue(sections.containsKey("execution.handoff"))
        assertEquals(15L, sections.getValue("execution.stages")["w1_attempts"])
    }

    /** 最小 profile 解析器（与 GhostLock 的 u16/u32/i64 小端格式一致），仅测试使用。 */
    private fun sectionsOf(bin: ByteArray): Map<String, Map<String, Long>> {
        fun u16(offset: Int): Int = (bin[offset].toInt() and 0xFF) or ((bin[offset + 1].toInt() and 0xFF) shl 8)
        fun u32(offset: Int): Int =
            (bin[offset].toInt() and 0xFF) or
                ((bin[offset + 1].toInt() and 0xFF) shl 8) or
                ((bin[offset + 2].toInt() and 0xFF) shl 16) or
                ((bin[offset + 3].toInt() and 0xFF) shl 24)
        fun i64(offset: Int): Long {
            var value = 0L
            for (i in 7 downTo 0) value = (value shl 8) or (bin[offset + i].toLong() and 0xFF)
            return value
        }

        var cursor = 4
        cursor += 2 // version
        cursor += 2 // a
        cursor += 2 // b
        cursor += 2 // route
        val releaseLength = u16(cursor)
        cursor += 2
        cursor += 2 // reserved
        cursor += releaseLength

        val sectionCount = u16(cursor)
        cursor += 2
        val out = LinkedHashMap<String, Map<String, Long>>()
        repeat(sectionCount) {
            val nameLength = bin[cursor].toInt() and 0xFF
            cursor += 1
            val name = String(bin, cursor, nameLength, Charsets.UTF_8)
            cursor += nameLength
            val fieldCount = u32(cursor)
            cursor += 4
            val fields = LinkedHashMap<String, Long>()
            repeat(fieldCount) {
                val keyLength = bin[cursor].toInt() and 0xFF
                cursor += 1
                val key = String(bin, cursor, keyLength, Charsets.UTF_8)
                cursor += keyLength
                fields[key] = i64(cursor)
                cursor += 8
            }
            out[name] = fields
        }
        return out
    }
}
