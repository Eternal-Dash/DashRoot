package com.dashroot.ui

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * 临时会话执行后端类型（三条清晰独立路线）：
 *
 * - [GHOSTLOCK]：原厂 ZUXOS A15 / A16（`43499`，`libghostlock.so` + `assets/profiles/gki_*.bin`）；
 * - [TB322_EXT]：原厂 ZUXOS A17（`98260`，`libtb322root.so`，内嵌 `6.6.139`）；
 * - [RE98260]：Y700 四代第三方已知移植 ROM（`Re98260`，`libtb322ext.so`，纯外置 C982 v4 + kallsyms，
 *   按完整 `uname -r` 精确匹配，不设哈希门禁）。
 */
internal enum class TempSessionBackendKind {
    GHOSTLOCK,
    TB322_EXT,
    RE98260,
}

/**
 * 扩展后端的命令行调用形态。
 */
internal enum class ExtCliMode {
    NATIVE_LOAD_KSU,
    EXTERNAL_C982_KSU,
}

/**
 * C982 v4（308 字节）外置二进制 Profile 轻量头部解析器（纯 Kotlin，无 Android 依赖）。
 *
 * 布局约定（与 `external_payload.h` 一致）：
 * - `[0..3]`  : ASCII 魔数 `"C982"`
 * - `[4..5]`  : uint16 little-endian 版本号 `4`
 * - `[88..215]`: NUL 终止 ASCII `release`（完整 `uname -r` 字符串，最长 128 字节）
 */
internal object C982ProfileBin {
    const val EXACT_SIZE = 308
    private const val RELEASE_OFFSET = 88
    private const val RELEASE_CAPACITY = 128

    fun isValidHeader(bytes: ByteArray): Boolean {
        if (bytes.size != EXACT_SIZE) return false
        if (bytes[0] != 'C'.code.toByte() ||
            bytes[1] != '9'.code.toByte() ||
            bytes[2] != '8'.code.toByte() ||
            bytes[3] != '2'.code.toByte()
        ) return false
        val version = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
        return version == 4
    }

    fun releaseOf(bytes: ByteArray): String {
        if (!isValidHeader(bytes)) return ""
        var end = RELEASE_OFFSET
        val limit = minOf(bytes.size, RELEASE_OFFSET + RELEASE_CAPACITY)
        while (end < limit && bytes[end].toInt() != 0) {
            end++
        }
        if (end <= RELEASE_OFFSET) return ""
        return String(bytes, RELEASE_OFFSET, end - RELEASE_OFFSET, Charsets.US_ASCII).trim()
    }
}

/**
 * 单个临时会话原生后端的静态规格描述（纯逻辑，无 Android 依赖）。
 */
internal data class TempSessionBackendSpec(
    val kind: TempSessionBackendKind,
    val displayName: String,
    /** 步骤页胶囊展示用编号：`43499` / `98260` / `Re98260`。 */
    val shortCode: String,
    val libraryName: String,
    /**
     * 可选 SHA-256 强校验摘要（64 位小写十六进制）。
     * 留空字符串表示仅检查 `.so` 文件存在且不做哈希门禁（哈希仅记录于日志留档）。
     */
    val expectedSha256: String,
    /** 是否必须匹配预设/外置 Profile 才能启动。 */
    val requiresPresetProfile: Boolean,
    /**
     * 精确匹配的 `uname -r` 内核构建串集合（当 [requiresPresetProfile] 为 `false` 时使用）。
     */
    val supportedKernelReleases: Set<String>,
    /** 单轮执行看门狗超时（毫秒）。 */
    val deadlineMs: Long,
    /** 单轮任务最多尝试次数（含首次）。 */
    val maxAttempts: Int,
    /** 执行组件启用的 CLI 形态。 */
    val cliMode: ExtCliMode = ExtCliMode.NATIVE_LOAD_KSU,
)

/** 原生 `.so` 二进制空位完整性检查结果。 */
internal sealed interface BinaryCheckResult {
    data class Ready(val file: File, val sha256: String) : BinaryCheckResult
    data class Missing(val libraryName: String, val expectedPath: String) : BinaryCheckResult
    data class ShaMismatch(
        val libraryName: String,
        val expected: String,
        val actual: String,
    ) : BinaryCheckResult
}

/** 构造完成的子进程命令行与环境变量列表（`KEY=VALUE` 格式）。 */
internal data class BackendInvocation(
    val command: List<String>,
    val environment: List<String>,
)

/**
 * 临时会话可插拔后端注册表与三线策略分发器（纯 Kotlin，无 Android 依赖，便于单元测试）。
 *
 * 三线分工：
 * 1. [GHOSTLOCK]（`43499` / `libghostlock.so`）：原厂 ZUXOS A15 / A16（100% 保持原状）；
 * 2. [TB322_EXT]（`98260` / `libtb322root.so`）：原厂 ZUXOS A17（内嵌 `6.6.139`，100% 保持原状）；
 * 3. [RE98260]（`Re98260` / `libtb322ext.so`）：Y700 四代第三方移植 ROM 专用（外置 `.c982` + `kallsyms`，
 *    按完整 `uname -r` 精确匹配、不设哈希门禁、失败后同 boot 不自动重试）。
 */
internal object TempSessionBackendRegistry {

    /** 线 1：原厂 A15 / A16 内核后端规格（100% 沿用既有行为）。 */
    val GHOSTLOCK = TempSessionBackendSpec(
        kind = TempSessionBackendKind.GHOSTLOCK,
        displayName = "GhostLock",
        shortCode = "43499",
        libraryName = "libghostlock.so",
        expectedSha256 = "",
        requiresPresetProfile = true,
        supportedKernelReleases = emptySet(),
        deadlineMs = 120_000L,
        maxAttempts = 3,
        cliMode = ExtCliMode.NATIVE_LOAD_KSU,
    )

    /** 线 2：原厂 A17（`ZUXOS 2.5.10.031` / `6.6.139`）内嵌 98260 后端（保持原件与摘要不动）。 */
    val TB322_EXT = TempSessionBackendSpec(
        kind = TempSessionBackendKind.TB322_EXT,
        displayName = "TB322-Ext",
        shortCode = "98260",
        libraryName = "libtb322root.so",
        expectedSha256 = "e390e1511cc94cef44977856a1a79064b19baf760c34830005c992b29ce427e4",
        requiresPresetProfile = false,
        supportedKernelReleases = setOf(
            "6.6.139-android15-8-g5d4cdf2ffe45-ab16023396-4k",
        ),
        deadlineMs = 150_000L,
        maxAttempts = 2,
        cliMode = ExtCliMode.NATIVE_LOAD_KSU,
    )

    /**
     * 线 3：第三方已知移植 ROM 专用外置 `Re98260` 后端（`libtb322ext.so`）。
     *
     * 按用户明确要求：不以哈希作可用性门禁（`expectedSha256 = ""`，日志仅留档真实摘要），
     * 严格按完整 `uname -r` 匹配 `assets/ext_profiles/Re98260/` 或 `TempFiles/ExtProfiles/Re98260/` 下的
     * `.c982` + `kallsyms.txt` 成对文件；失败后同开机不重试（`maxAttempts = 1`）。
     */
    val RE98260 = TempSessionBackendSpec(
        kind = TempSessionBackendKind.RE98260,
        displayName = "Re98260",
        shortCode = "Re98260",
        libraryName = "libtb322ext.so",
        expectedSha256 = "",
        requiresPresetProfile = true,
        supportedKernelReleases = emptySet(),
        deadlineMs = 150_000L,
        maxAttempts = 1,
        cliMode = ExtCliMode.EXTERNAL_C982_KSU,
    )

    val all: List<TempSessionBackendSpec> = listOf(GHOSTLOCK, TB322_EXT, RE98260)

    /** 为未来新放入 `nativeLibraryDir` 的自定义后端 `.so` 构造默认扩展规格。 */
    fun customSpecFor(libraryName: String): TempSessionBackendSpec {
        val clean = libraryName.trim()
        val label = clean.removePrefix("lib").removeSuffix(".so").ifEmpty { clean }
        return TempSessionBackendSpec(
            kind = TempSessionBackendKind.TB322_EXT,
            displayName = "自定义($label)",
            shortCode = "98260",
            libraryName = clean,
            expectedSha256 = "",
            requiresPresetProfile = false,
            supportedKernelReleases = emptySet(),
            deadlineMs = 150_000L,
            maxAttempts = 2,
            cliMode = ExtCliMode.NATIVE_LOAD_KSU,
        )
    }

    /** 不同后端在临时 Root 页上的平滑进度条时间节奏基线（毫秒）。 */
    fun pacingMillisOf(kind: TempSessionBackendKind?): Long = when (kind) {
        TempSessionBackendKind.TB322_EXT -> 45_000L
        TempSessionBackendKind.RE98260 -> 20_000L
        else -> 20_000L
    }

    private val PATCH_DATE_PATTERN = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")

    /** 安全补丁分界线：2026-11-05 及以后默认选用原厂 A17 方案 `98260`（需先激活内置无线调试）。 */
    const val EXT_SECURITY_PATCH_CUTOFF = "2026-11-05"

    fun isSecurityPatchAtLeastCutoff(
        securityPatch: String?,
        cutoff: String = EXT_SECURITY_PATCH_CUTOFF,
    ): Boolean {
        val current = parsePatchDate(securityPatch) ?: return false
        val target = parsePatchDate(cutoff) ?: return false
        if (current.first != target.first) return current.first > target.first
        if (current.second != target.second) return current.second > target.second
        return current.third >= target.third
    }

    private fun parsePatchDate(raw: String?): Triple<Int, Int, Int>? {
        val m = PATCH_DATE_PATTERN.matchEntire(raw?.trim().orEmpty()) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = m.groupValues[2].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
        val d = m.groupValues[3].toIntOrNull()?.takeIf { it in 1..31 } ?: return null
        return Triple(y, mo, d)
    }

    /**
     * 三线路由裁决：
     * 1. 若判定为 Y700 四代第三方移植 ROM（`isPortedRom = true`）：
     *    - 命中外置 `Re98260` Profile 对 → 选用 [RE98260]；
     *    - 未命中 → 返回 `null`（不误套旧 43499 或旧 6.6.139 内嵌 98260，提示放入对应 Profile 或手动指定）；
     * 2. 原厂 ZUXOS：
     *    - 安全补丁 `>= 2026-11-05` → [TB322_EXT]（`98260`）；
     *    - 命中内置 GhostLock Profile → [GHOSTLOCK]（`43499`）；
     *    - 精确命中已登记原厂高版本内核串 → [TB322_EXT]（`98260`）。
     */
    fun resolveForKernel(
        uname: String,
        hasGhostLockPreset: Boolean,
        securityPatch: String? = null,
        isPortedRom: Boolean = false,
        hasRe98260Profile: Boolean = false,
    ): TempSessionBackendSpec? {
        if (isPortedRom) {
            return if (hasRe98260Profile) RE98260 else null
        }
        if (isSecurityPatchAtLeastCutoff(securityPatch)) return TB322_EXT
        if (hasGhostLockPreset) return GHOSTLOCK
        val clean = uname.trim()
        if (clean.isEmpty()) return null
        return all.firstOrNull { !it.requiresPresetProfile && clean in it.supportedKernelReleases }
    }

    /** 检查目标 `.so` 是否存在，并在配置了 [TempSessionBackendSpec.expectedSha256] 时强制校验摘要。 */
    fun verifyBinaryIntegrity(
        runnerFile: File,
        spec: TempSessionBackendSpec,
    ): BinaryCheckResult {
        if (!runnerFile.isFile) {
            return BinaryCheckResult.Missing(
                libraryName = spec.libraryName,
                expectedPath = runnerFile.absolutePath,
            )
        }
        val actual = sha256Of(runnerFile)
        val expected = spec.expectedSha256.trim().lowercase()
        if (expected.isNotEmpty() && actual != expected) {
            return BinaryCheckResult.ShaMismatch(
                libraryName = spec.libraryName,
                expected = expected,
                actual = actual,
            )
        }
        return BinaryCheckResult.Ready(file = runnerFile, sha256 = actual)
    }

    /** 构造子进程启动命令与环境变量。 */
    fun buildInvocation(
        spec: TempSessionBackendSpec,
        runner: File,
        home: File,
        sessionLog: File,
        ksud: File?,
        profileBin: File?,
        managerSpec: ManagerSpec,
        kallsymsFile: File? = null,
    ): BackendInvocation {
        return when (spec.kind) {
            TempSessionBackendKind.GHOSTLOCK -> {
                val requiredProfile = requireNotNull(profileBin) {
                    "GhostLock 后端需要有效的预构建 profile 文件"
                }
                BackendInvocation(
                    command = listOf(
                        runner.absolutePath,
                        "--load-prebuilt-profile",
                        requiredProfile.absolutePath,
                    ),
                    environment = buildList {
                        add("GHOSTLOCK_HOME=${home.absolutePath}")
                        add("HOME=${home.absolutePath}")
                        add("TMPDIR=${home.absolutePath}")
                        add("GHOSTLOCK_KSU_LOG=${sessionLog.absolutePath}")
                        if (ksud != null) add("GHOSTLOCK_KSUD=${ksud.absolutePath}")
                    },
                )
            }

            TempSessionBackendKind.TB322_EXT -> {
                val isNova = managerSpec.kind == ManagerKind.SUKISU_NOVA
                BackendInvocation(
                    command = buildList {
                        add(runner.absolutePath)
                        add(if (isNova) "--load-nova" else "--load-ksu")
                        if (ksud != null) {
                            add("--ksud")
                            add(ksud.absolutePath)
                        }
                        add("--package-name")
                        add(managerSpec.officialPackage)
                        add("--kmi")
                        add("android15-6.6")
                    },
                    environment = buildList {
                        add("HOME=${home.absolutePath}")
                        add("TMPDIR=${home.absolutePath}")
                        add("TB322_KSU_LOG=${sessionLog.absolutePath}")
                        if (ksud != null) add("TB322_KSUD=${ksud.absolutePath}")
                        add("TB322_MANAGER=${if (isNova) "nova" else "ksu"}")
                        add("TB322_PACKAGE=${managerSpec.officialPackage}")
                        add("TB322_KMI=android15-6.6")
                        add("DASHROOT_MANAGER_KIND=${managerSpec.id}")
                        if (profileBin != null) add("TB322_PROFILE=${profileBin.absolutePath}")
                    },
                )
            }

            TempSessionBackendKind.RE98260 -> {
                val requiredProfile = requireNotNull(profileBin) {
                    "Re98260 后端需要成对的外置 C982 profile 文件"
                }
                val requiredKallsyms = requireNotNull(kallsymsFile) {
                    "Re98260 后端需要成对的外置 kallsyms 文本文件"
                }
                val isNova = managerSpec.kind == ManagerKind.SUKISU_NOVA
                BackendInvocation(
                    command = buildList {
                        add(runner.absolutePath)
                        add(if (isNova) "--load-nova" else "--load-ksu")
                        if (ksud != null) {
                            add("--ksud")
                            add(ksud.absolutePath)
                        }
                        add("--package-name")
                        add(managerSpec.officialPackage)
                        add("--kmi")
                        add("android15-6.6")
                        add("--profile")
                        add(requiredProfile.absolutePath)
                        add("--kallsyms")
                        add(requiredKallsyms.absolutePath)
                    },
                    environment = buildList {
                        add("HOME=${home.absolutePath}")
                        add("TMPDIR=${home.absolutePath}")
                        add("TB322_KSU_LOG=${sessionLog.absolutePath}")
                        if (ksud != null) add("TB322_KSUD=${ksud.absolutePath}")
                        add("TB322_MANAGER=${if (isNova) "nova" else "ksu"}")
                        add("TB322_PACKAGE=${managerSpec.officialPackage}")
                        add("TB322_KMI=android15-6.6")
                        add("DASHROOT_MANAGER_KIND=${managerSpec.id}")
                    },
                )
            }
        }
    }

    /**
     * 按后端类型把 stdout 单行遥测映射为单调进度（`0f..1f`）。
     */
    fun progressOf(
        kind: TempSessionBackendKind,
        line: String,
        current: Float,
    ): Float {
        if (kind == TempSessionBackendKind.GHOSTLOCK) {
            return sessionProgressOf(line, current)
        }
        val hit = when {
            line.contains("[tb322ext] SUCCESS") || line.contains("KernelSU ready") || line.contains("KernelSU module loaded") -> 0.95f
            line.contains("module loaded") || line.contains("temporary root ready") -> 0.92f
            line.contains("child is root") || line.contains("child uid = 0") -> 0.82f
            line.contains("PAYLOAD_VALID") -> 0.14f
            line.contains("calib_a") -> 0.28f
            line.contains("calib_b") -> 0.48f
            line.contains("inject") -> 0.68f
            else -> 0f
        }
        return maxOf(current, hit)
    }

    /**
     * 按后端类型归一化单轮失败分型。
     */
    fun classifyFailure(
        kind: TempSessionBackendKind,
        transcript: String,
        scriptLog: String,
        exit: Int,
        timedOut: Boolean,
        stopRequested: Boolean,
    ): SessionFailure {
        if (kind == TempSessionBackendKind.RE98260) {
            if (stopRequested || exit == TempSessionEvaluator.STOPPED_EXIT) return SessionFailure.STOPPED
            if (timedOut || exit == TempSessionEvaluator.TIMEOUT_EXIT) return SessionFailure.TIMEOUT
            val combined = transcript + "\n" + scriptLog
            if (exit == 78 || combined.contains("CONFIG_REJECT")) return SessionFailure.CONFIG_REJECT
            val base = classifySessionFailure(transcript, scriptLog, exit, timedOut, stopRequested)
            if (base == SessionFailure.NONE || base == SessionFailure.ALREADY_ROOT) return base
            if (exit == 7) return SessionFailure.MODULE_BLOCKED
            if (exit in setOf(4, 5, 6)) return SessionFailure.W1_WRITE_FAILED
            return base
        }
        return classifySessionFailure(
            transcript = transcript,
            scriptLog = scriptLog,
            exit = exit,
            timedOut = timedOut,
            stopRequested = stopRequested,
        )
    }

    /**
     * 按后端类型决定一次失败后的下一步动作。
     */
    fun nextRetry(
        kind: TempSessionBackendKind,
        failure: SessionFailure,
        attemptsDone: Int,
    ): RetryAction {
        if (kind == TempSessionBackendKind.GHOSTLOCK) {
            return nextRetryAction(failure, attemptsDone)
        }
        if (kind == TempSessionBackendKind.RE98260) {
            return when (failure) {
                SessionFailure.CONFIG_REJECT,
                SessionFailure.MODULE_BLOCKED,
                SessionFailure.STOPPED,
                SessionFailure.ALREADY_ROOT,
                SessionFailure.NONE,
                -> RetryAction.STOP
                // Re98260 阶段失败 / 超时 / 被杀：同开机绝不重试，要求重启以清干净内核态
                SessionFailure.W1_WRITE_FAILED,
                SessionFailure.TIMEOUT,
                SessionFailure.KILLED,
                SessionFailure.CLEAN_MISS,
                SessionFailure.MODULE_NOT_LOADED,
                -> RetryAction.STOP_AND_REQUIRE_REBOOT
            }
        }
        return when (failure) {
            SessionFailure.CONFIG_REJECT -> RetryAction.STOP
            SessionFailure.CLEAN_MISS ->
                if (attemptsDone < 2) RetryAction.RETRY else RetryAction.STOP_AND_REQUIRE_REBOOT
            SessionFailure.TIMEOUT -> RetryAction.STOP_AND_REQUIRE_REBOOT
            SessionFailure.KILLED ->
                if (attemptsDone < 2) RetryAction.RETRY else RetryAction.STOP_AND_REQUIRE_REBOOT
            SessionFailure.W1_WRITE_FAILED -> RetryAction.STOP_AND_REQUIRE_REBOOT
            else -> RetryAction.STOP
        }
    }

    /** 格式化看门狗超时时长（120 秒沿用既有“2 分钟”措辞以保持完全兼容）。 */
    fun formatDeadlineLabel(deadlineMs: Long): String {
        val sec = (deadlineMs / 1000L).coerceAtLeast(1L)
        return if (sec == 120L) "2 分钟" else "$sec 秒"
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 14)
        FileInputStream(file).use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
