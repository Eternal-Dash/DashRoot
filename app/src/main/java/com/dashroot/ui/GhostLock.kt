package com.dashroot.ui

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * GhostLock 的 profile 处理：conf（HOCON 子集）解析 + 二进制 profile 序列化。
 *
 * 与旧 Java 原型 com.y700.oneclick 的 ConfParser / ProfileBin 同源，逐字节格式一致：
 *   u32 magic 0x0D000721
 *   u16 2, 1, 1, route(1=tcp 2=select_stack 3=multicast), releaseLen, 0
 *   release 字节
 *   u16 段数；每段 u8 名长 + 名 + u32 字段数 + (u8 键长 + 键 + i64 值)
 *
 * 纯 Kotlin，无 Android 依赖，可在单元测试里直接跑。
 */
internal class GhConf {
    val scalars = LinkedHashMap<String, Any>()
    val sections = LinkedHashMap<String, MutableMap<String, Any>>()

    fun str(key: String, fallback: String): String = scalars[key] as? String ?: fallback
    fun num(key: String): Long? = scalars[key] as? Long
    fun secNum(section: String, key: String): Long? = sections[section]?.get(key) as? Long
    fun secStr(section: String, key: String): String? = sections[section]?.get(key) as? String
    fun section(name: String): Map<String, Any>? = sections[name]
}

internal object GhConfParser {

    fun parse(text: String): GhConf {
        val doc = GhConf()
        val stack = ArrayList<String>()
        for (rawLine in text.split("\n")) {
            val line = stripComment(rawLine).trim()
            if (line.isEmpty()) continue
            if (line.startsWith("include")) continue

            val brace = line.indexOf('{')
            if (brace >= 0) {
                val name = line.substring(0, brace).trim()
                // 单行块 name { ... } 不处理：提取器不会这样输出
                if (line.indexOf('}') > brace) continue
                if (name.isNotEmpty()) {
                    stack.add(name)
                    doc.sections.getOrPut(stack.joinToString(".")) { LinkedHashMap() }
                }
                continue
            }
            if (line.startsWith("}")) {
                if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                continue
            }
            val eq = line.indexOf('=')
            if (eq < 0) continue
            val key = line.substring(0, eq).trim()
            val value = parseValue(line.substring(eq + 1).trim()) ?: continue
            if (stack.isEmpty()) doc.scalars[key] = value
            else doc.sections.getOrPut(stack.joinToString(".")) { LinkedHashMap() }[key] = value
        }
        return doc
    }

    private fun stripComment(line: String): String {
        var inString = false
        for (i in line.indices) {
            val c = line[i]
            when {
                c == '"' -> inString = !inString
                c == '#' && !inString -> return line.substring(0, i)
            }
        }
        return line
    }

    private fun parseValue(raw: String): Any? {
        if (raw.isEmpty() || raw == "null") return null
        if (raw.startsWith("\"")) {
            val end = raw.lastIndexOf('"')
            return if (end <= 0) null else raw.substring(1, end)
        }
        if (raw == "true") return 1L
        if (raw == "false") return 0L
        val lower = raw.lowercase()
        return try {
            when {
                lower.startsWith("-0x") -> -lower.substring(3).toLong(16)
                lower.startsWith("0x") -> lower.substring(2).toLong(16)
                else -> lower.toLong()
            }
        } catch (_: NumberFormatException) {
            raw
        }
    }
}

internal object GhProfileBin {

    const val MAGIC = 0x0D000721
    const val ROUTE_TCP = 1
    const val ROUTE_SELECT_STACK = 2
    const val ROUTE_MULTICAST = 3

    private val TASK_KEYS = arrayOf(
        "prio", "normal_prio", "sched_task_group", "pi_lock", "pi_waiters",
        "pi_top_task", "pi_blocked_on", "pid", "tgid", "atomic_flags",
        "real_cred", "cred", "comm", "tasks", "seccomp"
    )
    private val CRED_KEYS = arrayOf(
        "copy_size", "usage_offset", "usage_value", "caps_offset", "caps_count",
        "caps_value", "ref_count", "ref0_offset", "ref1_offset", "ref2_offset",
        "ref3_offset", "ref0_image", "ref1_image", "ref2_image", "ref3_image"
    )
    private val OFFSET_KEYS = arrayOf(
        "init_task", "init_cred", "empty_zero_page", "root_task_group",
        "selinux_enforcing", "selinux_blob_sizes", "security_hook_heads",
        "slide_nfulnl_logger", "slide_loggers_0_1", "slide_boot_id"
    )

    private class Section(val name: String) {
        val keys = ArrayList<String>()
        val values = ArrayList<Long>()
        fun put(key: String, value: Long): Section { keys.add(key); values.add(value); return this }
    }

    fun build(doc: GhConf): ByteArray {
        val release = doc.str("release", "")
        require(release.isNotEmpty()) { "profile 缺少 release" }

        var routeType = ROUTE_SELECT_STACK
        var routeSection = "route.select_stack"
        if (doc.section("route.select_stack") == null) {
            if (doc.section("route.tcp_zerocopy") != null) {
                routeType = ROUTE_TCP
                routeSection = "route.tcp_zerocopy"
            } else if (doc.section("route.multicast_waiter") != null) {
                routeType = ROUTE_MULTICAST
                routeSection = "route.multicast_waiter"
            }
        }

        val kernelMajor = doc.num("kernel_major")?.toInt()
            ?: release.substringBefore('.').toIntOrNull() ?: 6

        val sections = ArrayList<Section>()
        sections.add(Section("meta")
            .put("kernel_major", kernelMajor.toLong())
            .put("recommend_shizuku", doc.num("recommend_shizuku") ?: 0L)
            .put("fallback_route", fallbackRoute(doc.secStr("fallback", "to")))
            .put("safe_mode", doc.num("safe_mode") ?: 0L))

        sections.add(Section("task_struct").also { s ->
            TASK_KEYS.forEach { s.put(it, doc.secNum("task_struct", it) ?: 0L) }
        })
        sections.add(Section("cred").also { s ->
            CRED_KEYS.forEach { s.put(it, doc.secNum("cred", it) ?: defaultCred(it)) }
        })
        sections.add(Section("offset").also { s ->
            OFFSET_KEYS.forEach { key ->
                // empty_zero_page 官方内置 profile 一律写 0，由利用体自行推导
                s.put(key, if (key == "empty_zero_page") 0L else doc.secNum("offset", key) ?: 0L)
            }
        })

        val kernel = Section("kernel")
        val physLoad = doc.num("kernel_phys_load")
        if (physLoad != null && physLoad > 0) kernel.put("kernel_phys_load", physLoad)
        val compact = doc.secNum("route.tcp_zerocopy", "compact_waiter")
        if (routeType == ROUTE_TCP && compact != null) kernel.put("compact_waiter", compact)
        kernel.put("kernelsnitch_collisions", doc.secNum("kernelsnitch", "collisions") ?: 4L)
        val mmSize = doc.secNum("kernelsnitch", "mm_struct_sz")
        if (mmSize != null && mmSize > 0) kernel.put("mm_struct_sz", mmSize)
        sections.add(kernel)

        sections.add(Section("execution.recommended_cpus").put("main", 0).put("consumer", 1))
        sections.add(Section("execution.heap")
            .put("prepare_max_attempts", 4)
            .put("prepare_timeout_ms", 240000)
            .put("kernelsnitch_timeout_ms", 60000))
        sections.add(Section("execution.race")
            .put("route_wait_ms", 1000)
            .put("route_done_timeout_ms", 300000)
            .put("setup_settle_us", 50000)
            .put("state_poll_interval_us", 1000))
        sections.add(Section("execution.stages")
            .put("w1_attempts", 15)
            .put("w1_settle_us", 100000)
            .put("w1_scratch_repair_attempts", 3)
            .put("w2_attempts", 15)
            .put("w2_settle_us", 100000)
            .put("w3_chain_rounds", 3)
            .put("w3_attempts", 6)
            .put("w3_settle_us", 50000))
        sections.add(Section("execution.handoff")
            .put("pre_dispatch_settle_ms", 2000)
            .put("module_poll_attempts", 30)
            .put("module_poll_interval_ms", 100)
            .put("enforce_poll_attempts", 200)
            .put("enforce_poll_interval_ms", 100))
        sections.add(Section("execution.consumer").put("max_calls", 1).put("burst_calls", 1))

        val tcpAttempts = doc.secNum("route.tcp_zerocopy", "attempts") ?: 2000L
        val tcpArmSequence = doc.secNum("route.tcp_zerocopy", "arm_sequence") ?: 16L
        val tcpHoldIterations = doc.secNum("route.tcp_zerocopy", "post_receive_hold_iterations") ?: 20000L
        val waiterShift = doc.secNum(routeSection, "waiter_shift") ?: 0L
        val enterDelayUs = doc.secNum(routeSection, "enter_delay_us") ?: 50000L
        val routeTimeoutUs = doc.secNum(routeSection, "timeout_us") ?: 200000L

        if (routeType == ROUTE_TCP) {
            sections.add(Section("route.tcp_zerocopy")
                .put("attempts", tcpAttempts)
                .put("arm_sequence", tcpArmSequence)
                .put("post_receive_hold_iterations", tcpHoldIterations))
        } else {
            sections.add(Section(routeSection)
                .put("waiter_shift", waiterShift)
                .put("enter_delay_us", enterDelayUs)
                .put("timeout_us", routeTimeoutUs))
        }

        // 上游 schema 的路由段名是 `routes.*`（复数，见 LSPrivilege docs/kernel_profiles/defaults.md），
        // 而历史实现一直写 `route.*`（单数）；两套都写，参数才不会在某一版二进制里被静默忽略。
        // consumer 调用数在上游属于路由段（routes.<route>.consumer_max_calls），不再单独放 execution.consumer。
        val upstreamRouteSection = "routes." + routeSection.removePrefix("route.")
        if (routeType == ROUTE_TCP) {
            sections.add(Section(upstreamRouteSection)
                .put("attempts", tcpAttempts)
                .put("arm_sequence", tcpArmSequence)
                .put("post_receive_hold_iterations", tcpHoldIterations)
                .put("consumer_max_calls", 1)
                .put("consumer_burst_calls", 1))
        } else {
            sections.add(Section(upstreamRouteSection)
                .put("waiter_shift", waiterShift)
                .put("enter_delay_us", enterDelayUs)
                .put("timeout_us", routeTimeoutUs)
                .put("consumer_max_calls", 1)
                .put("consumer_burst_calls", 1))
        }

        val releaseBytes = release.toByteArray(StandardCharsets.UTF_8)
        require(releaseBytes.size <= 65535) { "release 太长" }

        val out = ByteArrayOutputStream(4096)
        out.putInt(MAGIC)
        out.putShort(2); out.putShort(1); out.putShort(1)
        out.putShort(routeType)
        out.putShort(releaseBytes.size); out.putShort(0)
        out.write(releaseBytes, 0, releaseBytes.size)
        out.putShort(sections.size)
        for (section in sections) {
            val nameBytes = section.name.toByteArray(StandardCharsets.UTF_8)
            out.write(nameBytes.size)
            out.write(nameBytes, 0, nameBytes.size)
            out.putInt(section.keys.size)
            for (i in section.keys.indices) {
                val keyBytes = section.keys[i].toByteArray(StandardCharsets.UTF_8)
                out.write(keyBytes.size)
                out.write(keyBytes, 0, keyBytes.size)
                out.putLong(section.values[i])
            }
        }
        return out.toByteArray()
    }

    /** 从二进制 profile 头里取 release（magic 4 + 6×u16 之后从偏移 16 开始）。 */
    fun releaseOf(bin: ByteArray): String {
        if (bin.size < 18) return ""
        val length = (bin[12].toInt() and 0xFF) or ((bin[13].toInt() and 0xFF) shl 8)
        if (length <= 0 || 16 + length > bin.size) return ""
        return String(bin, 16, length, StandardCharsets.UTF_8)
    }

    fun routeOf(bin: ByteArray): Int {
        if (bin.size < 12) return 0
        return (bin[10].toInt() and 0xFF) or ((bin[11].toInt() and 0xFF) shl 8)
    }

    private fun defaultCred(key: String): Long = when (key) {
        "copy_size" -> 136
        "usage_value" -> 1
        "caps_offset" -> 48
        "caps_count" -> 5
        "caps_value" -> -1
        else -> 0
    }

    private fun fallbackRoute(to: String?): Long = when (to) {
        "select_stack" -> ROUTE_SELECT_STACK.toLong()
        "tcp_zerocopy" -> ROUTE_TCP.toLong()
        "multicast_waiter" -> ROUTE_MULTICAST.toLong()
        else -> 0
    }

    private fun ByteArrayOutputStream.putInt(value: Int) {
        write(value and 0xFF); write((value ushr 8) and 0xFF); write((value ushr 16) and 0xFF); write((value ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.putShort(value: Int) {
        write(value and 0xFF); write((value ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.putLong(value: Long) {
        for (i in 0 until 8) write(((value ushr (8 * i)) and 0xFF).toInt())
    }
}
