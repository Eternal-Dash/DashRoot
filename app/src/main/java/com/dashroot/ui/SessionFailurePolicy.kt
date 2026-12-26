package com.dashroot.ui

/**
 * 临时会话失败分型与重试策略（纯逻辑，无 Android 依赖）。
 *
 * 为什么需要这一层：
 *  1. `exit == 137` 有两个来源 —— 外部 SIGKILL（内存/进程配额）与**我们自己的 120s 超时**
 *     （`execStreaming` 先 destroyForcibly 再读 exitValue，读到的就是 137）。两者处置完全不同。
 *  2. `exit == 1` + `Write N failed` 是 exploit 自己跑满 W1 15 轮后放弃，不是被杀；
 *     它的原因是"这一次开机的内核布局不利于 W1 写入"，在同一次开机内重试没有意义
 *     （现场那次开机 W1 累计 58 次 0 命中，重启一次即通过）。
 *  3. 管理器侧问题（ksud 缺失 / SELinux fixup 失败 / KMI 解析失败）与内核布局无关，
 *     既不该重试，也不该要求重启。
 *
 * 因此策略是：**同一次开机只赌一次；只有"布局类"失败才要求重启。**
 */
internal enum class SessionFailure {
    /** 本轮确实拿到了模块加载证据，不是失败。 */
    NONE,

    /** 设备已有 KernelSU 在运行，本轮未执行会话建立。 */
    ALREADY_ROOT,

    /** 用户主动停止。 */
    STOPPED,

    /** 我们自己的 2 分钟截止时间到，强制结束（可能被误读成 exit 137）。 */
    TIMEOUT,

    /** 外部 SIGKILL（内存水位 / 进程配额 / 切后台），日志在 heap spray 处截断。 */
    KILLED,

    /** exploit 自己放弃：`Write N failed`，即 W1 的 SELinux 写始终没落地。 */
    W1_WRITE_FAILED,

    /** 拿到了高权限会话，但管理器侧不满足（ksud 缺失 / fixup 失败 / KMI 无法解析）。 */
    MODULE_BLOCKED,

    /** 扩展后端干净未命中，可在同开机热重试一次。 */
    CLEAN_MISS,

    /** 外置后端配置/参数/release 校验被拒（退出码 78 / CONFIG_REJECT），无利用副作用，不重试且不锁重启门禁。 */
    CONFIG_REJECT,

    /** 进程正常结束，但没有任何模块加载迹象。 */
    MODULE_NOT_LOADED,
}

/** 一次尝试结束后的下一步动作。 */
internal enum class RetryAction {
    RETRY,
    STOP,

    /** 停下，并且在下一次尝试前要求用户重启设备（开机计数必须前进）。 */
    STOP_AND_REQUIRE_REBOOT,
}

private val WRITE_STAGE_FAILURE = Regex("""Write \d+ failed""")

/**
 * 退出码归一化：先按"我们自己的判定"给码，再退回进程真实退出码。
 *
 * 顺序不能反：`destroyForcibly()` 之后进程已死（SIGKILL），`exitValue()` 恒为 137，
 * 直接用它会把自己的超时记成"被系统杀"。
 */
internal fun sessionExitCode(
    stopRequested: Boolean,
    settledEarly: Boolean,
    timedOut: Boolean,
    rawExit: Int,
): Int = when {
    stopRequested -> TempSessionEvaluator.STOPPED_EXIT
    settledEarly -> TempSessionEvaluator.SETTLED_EXIT
    timedOut -> TempSessionEvaluator.TIMEOUT_EXIT
    else -> rawExit
}

private val MODULE_BLOCK_EVIDENCE = listOf(
    "KernelSU module not loaded",
    "ksud missing",
    "fixup failed",
    "temp su unavailable",
    "cannot parse KMI",
)

/** 把一次运行的证据折算成唯一失败类型；判定顺序即优先级。 */internal fun classifySessionFailure(
    transcript: String,
    scriptLog: String,
    exit: Int,
    timedOut: Boolean,
    stopRequested: Boolean,
): SessionFailure {
    if (stopRequested || exit == TempSessionEvaluator.STOPPED_EXIT) return SessionFailure.STOPPED
    if (timedOut || exit == TempSessionEvaluator.TIMEOUT_EXIT) return SessionFailure.TIMEOUT

    val combined = transcript + "\n" + scriptLog
    if (exit == 78 || combined.contains("CONFIG_REJECT")) return SessionFailure.CONFIG_REJECT
    val killedBySystem = exit == 137
    val moduleRefused = MODULE_BLOCK_EVIDENCE.any { combined.contains(it) }
    val moduleReported = combined.contains("KernelSU module loaded") || combined.contains("KernelSU ready")

    if (!killedBySystem && moduleReported && !moduleRefused) return SessionFailure.NONE
    if (!killedBySystem && combined.contains("KernelSU already has root")) return SessionFailure.ALREADY_ROOT
    if (WRITE_STAGE_FAILURE.containsMatchIn(combined)) return SessionFailure.W1_WRITE_FAILED
    if (moduleRefused) return SessionFailure.MODULE_BLOCKED
    if (killedBySystem) return SessionFailure.KILLED
    return SessionFailure.MODULE_NOT_LOADED
}

/** 这一次失败是否值得让用户重启设备再试（只有布局类与外部杀进程才值得）。 */
internal fun rebootWorthy(failure: SessionFailure): Boolean = when (failure) {
    SessionFailure.W1_WRITE_FAILED, SessionFailure.KILLED -> true
    else -> false
}

/**
 * 把"结论"补成"下一步做什么"。
 *
 * 只为两类信息追加后缀：跑过多次要说清次数；需要重启要给明确指引。
 * 管理器侧问题（ksud 缺失等）不追加任何东西，避免把用户引去重启。
 */
internal fun sessionOutcomeMessage(
    base: String,
    failure: SessionFailure,
    attempts: Int,
    requireReboot: Boolean,
): String {
    val notes = buildList {
        if (attempts > 1) add("本轮共尝试 $attempts 次")
        if (requireReboot) add("本次开机的内核布局不利于临时会话，请重启设备后再试")
    }
    return if (notes.isEmpty()) base else base + "（" + notes.joinToString("；") + "）"
}

/**
 * 下一次动作。
 *
 * @param attemptsDone 已经跑完的尝试次数（含刚结束这一次）。
 */
internal fun nextRetryAction(failure: SessionFailure, attemptsDone: Int): RetryAction = when (failure) {
    // 布局问题在同一次开机内重试无益，直接要求重启换 KASLR slide。
    SessionFailure.W1_WRITE_FAILED -> RetryAction.STOP_AND_REQUIRE_REBOOT
    // 被杀过一次可以换一次；第二次仍被杀说明内存压力持续，重启是唯一可行手段。
    SessionFailure.KILLED -> if (attemptsDone < 2) RetryAction.RETRY else RetryAction.STOP_AND_REQUIRE_REBOOT
    // 卡死多为偶发，允许原地再来一次。
    SessionFailure.TIMEOUT -> if (attemptsDone < 2) RetryAction.RETRY else RetryAction.STOP
    else -> RetryAction.STOP
}

private val W1_ATTEMPT_LINE = Regex("""W1: SELinux attempt (\d+)/(\d+)""")

/**
 * 会话进度映射：W1 的轮次驱动进度，整个 W1 区间压在 0.70 以下。
 *
 * 旧实现把 `futex collisions found` 当作 0.78，于是界面第 1 秒跳到 78%、随后 40~55 秒不动，
 * 看起来像"卡死"。新实现让每一次 W1 重试都可见地推进。
 */
internal fun sessionProgressOf(line: String, current: Float): Float {
    val hit = when {
        line.contains("KernelSU ready") || line.contains("KernelSU module loaded") -> 0.95f
        line.contains("module loaded") || line.contains("temporary root ready") -> 0.92f
        line.contains("child is root") || line.contains("child uid = 0") -> 0.78f
        line.contains("W3") -> 0.74f
        else -> W1_ATTEMPT_LINE.find(line)?.let { match ->
            val round = match.groupValues[1].toIntOrNull() ?: 0
            val total = match.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: 15
            (0.12f + 0.55f * (round.toFloat() / total)).coerceAtMost(0.70f)
        } ?: when {
            line.contains("pselect route done") -> 0.10f
            line.contains("pselect post-select") -> 0.08f
            line.contains("[route] creating waiter") -> 0.06f
            line.contains("prepare_kernel_page") -> 0.04f
            else -> 0f
        }
    }
    return maxOf(current, hit)
}
