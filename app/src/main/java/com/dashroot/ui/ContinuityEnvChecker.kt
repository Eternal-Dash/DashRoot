package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 四态保守 Bootloader 锁定态裁决。 */
internal enum class BootloaderLockState {
    LOCKED_CONSISTENT,
    UNLOCKED_CONFIRMED,
    CONFLICTING,
    UNVERIFIED,
}

/** 六态静默 Root 权限检测状态。 */
internal enum class ContinuityRootState {
    UNCHECKED,
    GRANTED,
    NEEDS_AUTH,
    USER_DENIED,
    TIMED_OUT,
    CHECK_FAILED,
}

internal data class BootloaderPropSnapshot(
    val flashLocked: String? = null,
    val verifiedBootState: String? = null,
    val vbmetaDeviceState: String? = null,
    val readTimedOut: Boolean = false,
    val readFailed: Boolean = false,
)

internal data class BootloaderEvaluation(
    val state: BootloaderLockState,
    val summary: String,
    val evidence: List<String>,
)

internal data class ContinuityEnvResult(
    val passed: Boolean,
    val blockedByUnlockedBl: Boolean = false,
    val needsRootAuth: Boolean = false,
    val needsStoragePermission: Boolean = false,
    val bootloader: BootloaderEvaluation,
    val rootState: ContinuityRootState,
    val slot: BootSlot?,
    val installedDisplay: String,
    val summary: String,
    val detail: String,
)

/**
 * 续态构建步骤 01：检查运行环境
 * - 核对当前管理器与工作方案；
 * - 四态保守 BL 锁定态静默检查（明确解锁直接拒绝，冲突/缺失/超时绝不默认放行）；
 * - 六态静默 Root 权限检测（真实 uid=0 校验，不以装了管理器替代）。
 */
internal object ContinuityEnvChecker {

    /**
     * 纯逻辑：将多源系统只读属性裁决为四态结果，便于单测覆盖。
     * - 至少 2 个独立信号一致指向锁定，且无任何解锁/未知异常冲突 -> LOCKED_CONSISTENT
     * - 存在明确解锁信号且无反向锁定信号 -> UNLOCKED_CONFIRMED
     * - 同时存在锁定与解锁信号 -> CONFLICTING
     * - 读取失败/超时/属性缺失/孤立或非法值 -> UNVERIFIED（绝不默认放行）
     */
    fun evaluateBootloaderState(snapshot: BootloaderPropSnapshot): BootloaderEvaluation {
        if (snapshot.readTimedOut) {
            return BootloaderEvaluation(
                state = BootloaderLockState.UNVERIFIED,
                summary = "BL 状态读取超时，无法确认锁定状态",
                evidence = listOf("系统属性采集超时"),
            )
        }
        if (snapshot.readFailed) {
            return BootloaderEvaluation(
                state = BootloaderLockState.UNVERIFIED,
                summary = "BL 状态读取失败，无法确认锁定状态",
                evidence = listOf("系统属性读取异常"),
            )
        }

        val lockedSignals = mutableListOf<String>()
        val unlockedSignals = mutableListOf<String>()
        val unknownSignals = mutableListOf<String>()

        snapshot.flashLocked?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            when (raw) {
                "1" -> lockedSignals += "ro.boot.flash.locked=1"
                "0" -> unlockedSignals += "ro.boot.flash.locked=0"
                else -> unknownSignals += "ro.boot.flash.locked=$raw"
            }
        }
        snapshot.vbmetaDeviceState?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { raw ->
            when (raw) {
                "locked" -> lockedSignals += "ro.boot.vbmeta.device_state=locked"
                "unlocked" -> unlockedSignals += "ro.boot.vbmeta.device_state=unlocked"
                else -> unknownSignals += "ro.boot.vbmeta.device_state=$raw"
            }
        }
        snapshot.verifiedBootState?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { raw ->
            when (raw) {
                "green", "yellow" -> lockedSignals += "ro.boot.verifiedbootstate=$raw"
                "orange" -> unlockedSignals += "ro.boot.verifiedbootstate=orange"
                else -> unknownSignals += "ro.boot.verifiedbootstate=$raw"
            }
        }

        val allEvidence = lockedSignals + unlockedSignals + unknownSignals

        if (unlockedSignals.isNotEmpty() && lockedSignals.isEmpty()) {
            return BootloaderEvaluation(
                state = BootloaderLockState.UNLOCKED_CONFIRMED,
                summary = "检测到 Bootloader 已解锁（${unlockedSignals.joinToString("，")}）",
                evidence = allEvidence,
            )
        }
        if (unlockedSignals.isNotEmpty() && lockedSignals.isNotEmpty()) {
            return BootloaderEvaluation(
                state = BootloaderLockState.CONFLICTING,
                summary = "Bootloader 锁定状态证据冲突（锁定：${lockedSignals.joinToString()}；解锁：${unlockedSignals.joinToString()}）",
                evidence = allEvidence,
            )
        }
        if (unknownSignals.isNotEmpty()) {
            return BootloaderEvaluation(
                state = BootloaderLockState.UNVERIFIED,
                summary = "Bootloader 属性包含未识别值（${unknownSignals.joinToString()}），已暂停放行",
                evidence = allEvidence,
            )
        }
        if (lockedSignals.size >= 2) {
            return BootloaderEvaluation(
                state = BootloaderLockState.LOCKED_CONSISTENT,
                summary = "Bootloader 已锁定且多源证据一致（${lockedSignals.joinToString(" · ")}）",
                evidence = allEvidence,
            )
        }
        return BootloaderEvaluation(
            state = BootloaderLockState.UNVERIFIED,
            summary = if (lockedSignals.isEmpty()) {
                "未能读取到 Bootloader 锁定属性，禁止默认视作已锁定"
            } else {
                "仅采集到单源锁定信号（${lockedSignals.single()}），证据不足以确认已锁定"
            },
            evidence = allEvidence,
        )
    }

    /** 将底层 su 退出码、输出与状态映射为六态 Root 模型（纯逻辑，便于单测）。 */
    fun classifyRootProbe(
        executed: Boolean,
        exitCode: Int,
        stdout: String,
        timedOut: Boolean,
        ioFailed: Boolean,
    ): ContinuityRootState = when {
        timedOut -> ContinuityRootState.TIMED_OUT
        ioFailed -> ContinuityRootState.CHECK_FAILED
        !executed -> ContinuityRootState.NEEDS_AUTH
        isRootIdentity(exitCode, stdout) -> ContinuityRootState.GRANTED
        exitCode == 1 || exitCode == 13 || exitCode == 126 -> ContinuityRootState.NEEDS_AUTH
        else -> ContinuityRootState.USER_DENIED
    }

    suspend fun collectBootloaderProps(): BootloaderPropSnapshot = withContext(Dispatchers.IO) {
        val flashLocked = readPropQuiet("ro.boot.flash.locked")
        val verifiedState = readPropQuiet("ro.boot.verifiedbootstate")
        val deviceState = readPropQuiet("ro.boot.vbmeta.device_state")
        val anyTimeout = flashLocked.timedOut || verifiedState.timedOut || deviceState.timedOut
        val allFailed = flashLocked.failed && verifiedState.failed && deviceState.failed
        BootloaderPropSnapshot(
            flashLocked = flashLocked.value,
            verifiedBootState = verifiedState.value,
            vbmetaDeviceState = deviceState.value,
            readTimedOut = anyTimeout,
            readFailed = allFailed,
        )
    }

    /**
     * 静默 Root 检测（短超时快速核验真实 uid=0）：
     * 绝不以“已安装管理器”或“存在 su 路径”冒充本应用真实可用 Root 权限。
     */
    suspend fun probeSilentRoot(timeoutMs: Long = 2_500L): ContinuityRootState = withContext(Dispatchers.IO) {
        var process: Process? = null
        try {
            process = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (true) {
                currentCoroutineContext().ensureActive()
                if (process.waitFor(80, TimeUnit.MILLISECONDS)) break
                if (System.nanoTime() >= deadline) {
                    return@withContext ContinuityRootState.TIMED_OUT
                }
            }
            val output = process.inputStream
            val bytes = ByteArray(minOf(output.available().coerceAtLeast(0), 1024))
            val count = if (bytes.isNotEmpty()) output.read(bytes) else 0
            val text = if (count > 0) String(bytes, 0, count, Charsets.UTF_8) else ""
            classifyRootProbe(
                executed = true,
                exitCode = process.exitValue(),
                stdout = text,
                timedOut = false,
                ioFailed = false,
            )
        } catch (_: IOException) {
            ContinuityRootState.NEEDS_AUTH
        } catch (_: SecurityException) {
            ContinuityRootState.NEEDS_AUTH
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ContinuityRootState.CHECK_FAILED
        } finally {
            process?.destroy()
            if (process?.isAlive == true) process.destroyForcibly()
        }
    }

    suspend fun checkEnvironment(
        context: Context,
        request: ContinuityLaunchRequest,
        onStage: suspend (Float, Int, String) -> Unit = { _, _, _ -> },
    ): ContinuityEnvResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val debugBypass = DebugBypassPrefs.isEnabled(app)
        onStage(0.18f, 0, "正在核对当前已安装管理器与活跃 Root 方案…")
        val inspection = inspectManager(app, request.spec)
        val installedDisplay = inspection.installedDisplay

        if (!WorkspacePaths.hasAccess(app)) {
            return@withContext ContinuityEnvResult(
                passed = false,
                needsStoragePermission = true,
                bootloader = BootloaderEvaluation(BootloaderLockState.UNVERIFIED, "待存储权限就绪后继续", emptyList()),
                rootState = ContinuityRootState.UNCHECKED,
                slot = null,
                installedDisplay = installedDisplay,
                summary = "缺少外部存储管理权限",
                detail = "续态构建需要在 /storage/emulated/0/TempFiles/UpdateImage 下读写隔离工作区，请先授予「所有文件访问权限」后重试。",
            )
        }

        if (inspection.status == ManagerInstallStatus.MISSING) {
            return@withContext ContinuityEnvResult(
                passed = false,
                bootloader = BootloaderEvaluation(BootloaderLockState.UNVERIFIED, "未检测到已装管理器", emptyList()),
                rootState = ContinuityRootState.UNCHECKED,
                slot = null,
                installedDisplay = installedDisplay,
                summary = "未检测到已安装的 ${request.spec.displayName}",
                detail = "续态构建面向已建立常驻 Root 的设备。当前未检测到 ${request.spec.displayName}，请先完成创生构建或安装管理器。",
            )
        }
        if (inspection.status == ManagerInstallStatus.SIGNATURE_MISMATCH && !debugBypass) {
            return@withContext ContinuityEnvResult(
                passed = false,
                bootloader = BootloaderEvaluation(BootloaderLockState.UNVERIFIED, "管理器签名异常", emptyList()),
                rootState = ContinuityRootState.UNCHECKED,
                slot = null,
                installedDisplay = installedDisplay,
                summary = "当前管理器签名与官方不匹配",
                detail = "当前已装 ${inspection.installedDisplay} 签名不可信，无法安全覆盖升级至官方新版 ${request.toVersion}。",
            )
        }

        onStage(0.52f, 1, "正在静默核验 Bootloader 锁定状态…")
        val props = collectBootloaderProps()
        val blEval = evaluateBootloaderState(props)
        when (blEval.state) {
            BootloaderLockState.UNLOCKED_CONFIRMED -> if (!debugBypass) {
                return@withContext ContinuityEnvResult(
                    passed = false,
                    blockedByUnlockedBl = true,
                    bootloader = blEval,
                    rootState = ContinuityRootState.UNCHECKED,
                    slot = null,
                    installedDisplay = installedDisplay,
                    summary = "检测到 Bootloader 已解锁",
                    detail = blEval.summary,
                )
            }
            BootloaderLockState.CONFLICTING, BootloaderLockState.UNVERIFIED -> if (!debugBypass) {
                return@withContext ContinuityEnvResult(
                    passed = false,
                    bootloader = blEval,
                    rootState = ContinuityRootState.UNCHECKED,
                    slot = null,
                    installedDisplay = installedDisplay,
                    summary = "Bootloader 锁定状态未确认",
                    detail = "${blEval.summary}。出于安全策略，已暂停推进，请确认设备环境后重试。",
                )
            }
            BootloaderLockState.LOCKED_CONSISTENT -> Unit
        }

        onStage(0.84f, 2, "正在静默探测 DashRoot 真实 Root 权限…")
        val rootState = probeSilentRoot()
        if (rootState != ContinuityRootState.GRANTED) {
            val needsAuth = rootState == ContinuityRootState.NEEDS_AUTH ||
                rootState == ContinuityRootState.USER_DENIED ||
                rootState == ContinuityRootState.TIMED_OUT
            val detail = when (rootState) {
                ContinuityRootState.TIMED_OUT -> "静默 Root 权限探测超时，请在 ${request.spec.displayName} 中确认是否已允许 DashRoot 授权后点击复核。"
                ContinuityRootState.CHECK_FAILED -> "Root 权限探测执行异常，请确认当前设备已处于活跃 Root 状态后重试。"
                else -> "静默检测确认 DashRoot 暂未获得 uid=0 权限。请在 ${request.spec.displayName} 中开启 DashRoot 授权后复核。"
            }
            return@withContext ContinuityEnvResult(
                passed = false,
                needsRootAuth = needsAuth,
                bootloader = blEval,
                rootState = rootState,
                slot = null,
                installedDisplay = installedDisplay,
                summary = "尚未获得 DashRoot Root 授权",
                detail = detail,
            )
        }

        val slot = readRunningSlot().slot
        if (slot == null) {
            return@withContext ContinuityEnvResult(
                passed = false,
                bootloader = blEval,
                rootState = rootState,
                slot = null,
                installedDisplay = installedDisplay,
                summary = "无法确认当前活动运行槽",
                detail = "未能识别设备当前 A/B 活动槽位，已停止继续以防写错槽位。",
            )
        }

        onStage(1f, 3, "运行环境全部核验通过")
        ContinuityEnvResult(
            passed = true,
            bootloader = blEval,
            rootState = rootState,
            slot = slot,
            installedDisplay = installedDisplay,
            summary = "已确认 ${slot.label} 槽 · BL 已锁定 · Root 已授权",
            detail = "当前方案：$installedDisplay → 目标 ${request.toVersion}；活动槽：${slot.label} 槽；${blEval.summary}；DashRoot 真实 uid=0 权限已验证通过。请确认后进入提取镜像步骤。",
        )
    }

    private data class PropRead(val value: String?, val timedOut: Boolean = false, val failed: Boolean = false)

    private fun readPropQuiet(name: String): PropRead {
        // 先走 Android SystemProperties 反射只读，零进程开销且绝不挂起
        val viaReflection = runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val method = clazz.getMethod("get", String::class.java, String::class.java)
            (method.invoke(null, name, "") as? String)?.trim().orEmpty()
        }.getOrNull()
        if (!viaReflection.isNullOrEmpty()) return PropRead(viaReflection)

        var process: Process? = null
        return try {
            process = ProcessBuilder("getprop", name).redirectErrorStream(true).start()
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return PropRead(null, timedOut = true)
            }
            val text = process.inputStream.bufferedReader().use { it.readText() }.trim()
            if (process.exitValue() == 0) PropRead(text.ifEmpty { null }) else PropRead(null, failed = true)
        } catch (_: Exception) {
            PropRead(null, failed = true)
        } finally {
            process?.destroy()
        }
    }
}
