package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

internal data class SessionRun(
    val taskId: String = "",
    val running: Boolean = false,
    val succeeded: Boolean = false,
    val alreadyRoot: Boolean = false,
    val message: String = "",
    /** 0f..1f，按执行组件输出的关键节点推进；未知阶段沿用上一次的值。 */
    val progress: Float = 0f,
    /** 当前命中或手动强选的会话后端摘要（供临时 Root 页直接展示）。 */
    val backendLabel: String = "",
    val backendKind: TempSessionBackendKind? = null,
)

/**
 * 用内置 profile 跑 GhostLock，拿到高权限会话并 late-load 模块。
 *
 * 进程级任务，形态与 FactoryBackupWorker 一致：Activity 重建后靠 status 继续观察；
 * 进程死亡不会自动重跑，用户重新点一次会生成新编号。
 *
 * 只做"建立临时会话"这一步：不碰分区、不写 vbmeta、不重启设备。
 * TempFiles 及其子目录沿用 WorkspacePaths 的共用创建机制，本类不自建目录。
 *
 * profile 来源（可复现，2026-11-24 用 artifacts/ghostlock-extract.exe 重新导出对拍）：
 *   ghostlock-extract boot_a.img --xbl-config xbl_config_a.img --format conf --out profile.conf
 *   conf → GhProfileBin.build() → profiles/gki_6.6.118_ab14943902.bin
 * TB322FC 的 1.5.10.259、1.5.10.358 及同批固件共用同一颗 GKI 内核
 * （6.6.118-android15-8-g350f378eb496-ab14943902-4k），因此仅保留单份按精确内核 release 匹配的 profile；
 * 后续若固件升级换核，再新增对应新 release 的 .bin 即可，无需按系统版本号硬编码映射。
 *
 * Android 15（ZUXOS 1.1.10.043 ~ 1.1.11.120）全程共用一颗老核
 * （6.6.56-android15-8-g38447e018c92-ab12829524-4k）：2026-12-03 由 TB322FC_1.1.11.076 的 boot.img
 * 导出 profiles/gki_6.6.56_ab12829524.bin，并以同一命令复跑 043 / 120 的 boot.img，
 * 三份 conf 逐行一致，故单个 profile 覆盖该区间，同样按精确内核 release 匹配。
 *
 * 验收口径（2026-11-26 修正）：只认本轮确实发生的事 —— 执行组件的 root 自报，或**本轮** 会话脚本
 * 在会话日志里写下的模块加载结论。系统里"以前就有模块"不算本轮成功；/proc/modules 读不到时记未知，
 * 不当成失败。
 */
internal data class TempSessionEvaluation(
    /** 放行口径（Round 13 之前的行为）：拿到过中间 uid 0 即视为可放行到下一步。 */
    val succeeded: Boolean,
    /** 严格口径（Round 13 起）：只有本轮确实观察到模块加载，或已自报 root 且正常退出才算真成功。 */
    val confirmed: Boolean,
    val alreadyRoot: Boolean,
    val rootObtained: Boolean,
    val moduleByScript: Boolean,
    val moduleByExploit: Boolean,
    val moduleReported: Boolean,
    val moduleRefused: Boolean,
    val verdict: String,
    val message: String,
)

/**
 * 临时会话验收纯逻辑（无 Android 依赖，便于单元测试）：
 *
 * 严格口径：
 *   - 只有本轮确认 KernelSU 模块已加载（moduleReported && !moduleRefused），
 *     或执行组件明确自报已有可用 Root 且正常退出（alreadyRoot && exit == 0 && !stopRequested）才判成功；
 *   - 仅在中间阶段拿到过高权限会话（rootObtained），但随后被系统杀死（137）、超时（124）、
 *     用户停止（125）或模块加载失败（moduleRefused / !moduleReported）一律判失败，绝不误放行到授权页。
 */
internal object TempSessionEvaluator {
    const val TIMEOUT_EXIT = 124
    const val STOPPED_EXIT = 125
    const val SETTLED_EXIT = 126

    fun sessionLogFile(home: File, taskId: String): File {
        val safeId = taskId.replace(Regex("[^A-Za-z0-9_-]"), "").take(16)
            .ifEmpty { System.currentTimeMillis().toString() }
        val primary = File(home, "sess-$safeId.log")
        if (!primary.exists()) return primary
        return File(home, "sess-$safeId-${System.nanoTime()}.log")
    }

    fun isScriptSettled(scriptLog: String): Boolean {
        if (scriptLog.isEmpty()) return false
        return scriptLog.contains("[+] KernelSU module loaded") ||
            scriptLog.contains("[!] KernelSU module not loaded") ||
            scriptLog.contains("[!] fixup failed") ||
            scriptLog.contains("[!] ksud missing") ||
            scriptLog.contains("[!] temp su unavailable") ||
            scriptLog.contains("[!] cannot parse KMI")
    }

    fun evaluate(
        transcript: String,
        scriptLog: String,
        exit: Int,
        stopRequested: Boolean,
        managerName: String = "KernelSU",
        deadlineLabel: String = "2 分钟",
        debugBypass: Boolean = false,
    ): TempSessionEvaluation {
        val rootObtained = transcript.contains("child is root") || transcript.contains("child uid = 0")
        val alreadyRoot = transcript.contains("KernelSU already has root") ||
            scriptLog.contains("kernelsu already loaded")
        val configRejected = exit == 78 || transcript.contains("CONFIG_REJECT")
        val moduleByScript = scriptLog.contains("KernelSU module loaded")
        val moduleRefused = scriptLog.contains("KernelSU module not loaded") ||
            scriptLog.contains("ksud missing") ||
            scriptLog.contains("fixup failed") ||
            scriptLog.contains("temp su unavailable") ||
            scriptLog.contains("cannot parse KMI") ||
            transcript.contains("KernelSU module not loaded")
        val moduleByExploit = transcript.contains("KernelSU ready") ||
            transcript.contains("KernelSU module loaded") ||
            transcript.contains("[tb322ext] SUCCESS")
        val moduleReported = moduleByScript || moduleByExploit
        val blockAlreadyRoot = alreadyRoot && !debugBypass
        // 检测到已有 Root 环境时一律拒绝放行（调试绕过模式除外），防止重复写入引发分区或系统异常。
        val confirmed = if (alreadyRoot && debugBypass) true else (!blockAlreadyRoot && !configRejected && !moduleRefused && moduleReported)
        // 放行口径：若检测到已有 Root 必须拒绝继续（调试模式除外），其余维持本轮取得高权限或模块加载即放行。
        val succeeded = if (alreadyRoot && debugBypass) true else (!blockAlreadyRoot && !configRejected && (rootObtained || moduleReported))

        val verdict = when {
            alreadyRoot && debugBypass ->
                "调试模式已放行：检测到设备已存在活跃 Root 环境，直接进入下一步。"
            alreadyRoot ->
                "检测到设备已存在活跃的 Root 环境，已暂停继续构建。如需更新或切换 Root 方案，请前往「更多」页面。"
            configRejected ->
                "外置 Profile 或参数校验未通过（退出码 78 / CONFIG_REJECT），请检查 Profile 与本机内核是否一致。"
            moduleReported && !moduleRefused && rootObtained ->
                "已取得临时会话，$managerName 模块已加载。重启后失效。"
            moduleReported && !moduleRefused ->
                "$managerName 模块已加载。重启后失效。"
            scriptLog.contains("ksud missing") ->
                "已取得高权限会话，但没找到可用 $managerName 配套 ksud，模块未加载；请先安装 $managerName 后重试。"
            scriptLog.contains("fixup failed") ->
                "已取得高权限会话，但 SELinux 策略修复失败，$managerName 模块未加载，请重试。"
            scriptLog.contains("cannot parse KMI") ->
                "已取得高权限会话，但无法解析本机 KMI，模块未加载，请查看日志。"
            scriptLog.contains("KernelSU module not loaded") || transcript.contains("KernelSU module not loaded") ->
                "已取得高权限会话，但 $managerName 模块未加载(请查看日志确认失败点)，无法继续授权，请重试。"
            exit == STOPPED_EXIT ->
                "已按您的操作停止建立临时会话。"
            exit == TIMEOUT_EXIT ->
                "执行组件在 $deadlineLabel 内没有结束，已强制终止；可能有残留子进程，请重试或重启后再跑。"
            rootObtained && exit == 137 ->
                "已取得高权限会话，但执行组件在加载模块前被系统结束(退出码 137，多为子进程数或内存触发了系统限制)。请保持应用在前台后重试。"
            rootObtained ->
                "已取得高权限会话，但 $managerName 模块未加载(执行组件退出码 $exit)；未加载模块无法授权，请重试。"
            exit == SETTLED_EXIT ->
                "会话脚本已经跑完，但没有观察到模块加载成功的结论；请查看日志确认停在哪一步。"
            exit == 0 ->
                "执行组件正常结束，但没有观察到模块加载成功的迹象；请查看日志确认停在哪一阶段。"
            else ->
                "临时会话未成功：执行组件退出码 $exit，请查看日志确认失败阶段。"
        }
        val message = if (stopRequested && !succeeded) "已按您的操作停止建立临时会话。" else verdict
        return TempSessionEvaluation(
            succeeded = succeeded,
            confirmed = confirmed,
            alreadyRoot = blockAlreadyRoot,
            rootObtained = rootObtained,
            moduleByScript = moduleByScript,
            moduleByExploit = moduleByExploit,
            moduleReported = moduleReported,
            moduleRefused = moduleRefused,
            verdict = verdict,
            message = message,
        )
    }
}

internal object TempSessionWorker {

    /** 与真实退出码不冲突的超时标记。 */
    private const val TIMEOUT_EXIT = TempSessionEvaluator.TIMEOUT_EXIT
    /** 用户在流程里点停止（不是进程真实退出码）。 */
    private const val STOPPED_EXIT = TempSessionEvaluator.STOPPED_EXIT
    /** 会话脚本已写出终态行，提前结束等待（不是进程真实退出码）。 */
    private const val SETTLED_EXIT = TempSessionEvaluator.SETTLED_EXIT

    /** 重试退避基数：第 2 次等 800ms，第 3 次等 1600ms，给系统回收线程与内存留时间。 */
    private const val RETRY_BASE_DELAY_MS = 800L

    /** 被系统杀过一次后的长退避：立即重跑会撞同一堵墙（现场日志里第 2 次只活了 5 秒）。 */
    private const val KILLED_RETRY_DELAY_MS = 10_000L

    /**
     * 会话脚本是不是已经写出终态行。
     *
     * 这些行是脚本最后才写的：[+] KernelSU module loaded，或失败分支的
     * [!] KernelSU module not loaded / [!] fixup failed / [!] ksud missing 等。
     * 只有脚本真正跑完才会出现，所以拿它当收工信号是安全的。
     */
    private fun sessionScriptSettled(log: File): Boolean {
        val text = runCatching { if (log.isFile) log.readText(Charsets.UTF_8) else "" }.getOrDefault("")
        return TempSessionEvaluator.isScriptSettled(text)
    }

    /**
     * 与 Manifest 的 <queries> 保持一致：只能看到这几个管理器包。
     * 名单与 GhostLock 自带会话脚本里的 find 名单同源（KernelSU / SukiSU / ReSukiSU / BakaSU / KowSU）。
     */
    private val MANAGERS = arrayOf(
        "me.weishu.kernelsu",
        "me.weishu.kernelsu.pr",
        "com.sukisu.ultra",
        "com.sukisu.ultra.pr",
        "com.resukisu.resukisu",
        "org.bakasu.bakasu",
        "com.kowx712.supermanager",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(SessionRun())
    val status = mutable.asStateFlow()
    private var job: kotlinx.coroutines.Job? = null

    /** 当前正在跑的执行组件进程；用户点停止时要能直接结束它。 */
    @Volatile
    private var process: Process? = null

    /** 用户要求停止；执行组件是阻塞 IO，只能靠这个标志 + destroy() 让它退出来。 */
    @Volatile
    private var stopRequested = false

    @Synchronized
    fun start(
        context: Context,
        id: String,
        version: String,
        spec: ManagerSpec = ManagerCatalog.default,
    ) {
        if (mutable.value.taskId == id) return
        check(!mutable.value.running) { "上一轮临时会话 获取仍在收尾，请稍后重试" }
        val app = context.applicationContext
        stopRequested = false
        mutable.value = SessionRun(id, running = true, message = "正在准备为 ${spec.displayName} 建立临时会话", progress = 0.02f)
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { run(app, id, version, spec) }
                mutable.value = SessionRun(
                    taskId = id,
                    succeeded = result.succeeded,
                    alreadyRoot = result.alreadyRoot,
                    message = result.message,
                    progress = if (result.succeeded) 1f else mutable.value.progress.coerceAtLeast(0.02f),
                    backendLabel = mutable.value.backendLabel,
                    backendKind = mutable.value.backendKind,
                )
                JournalQueue.enqueue(app) {
                    it.append(result.message, if (result.succeeded) "ROOT_OK" else "ROOT_FAILED")
                }
            } catch (failure: Exception) {
                val message = "临时会话 获取失败：${failure.message ?: "未知原因"}"
                mutable.value = SessionRun(id, message = message)
                JournalQueue.enqueue(app) { it.append(message, "ROOT_FAILED") }
            } finally {
                process = null
            }
        }
    }

    /**
     * 停止：只置标志并结束执行组件进程，**不取消协程**。
     * 取消协程会让 withContext 丢掉刚算出来的 Outcome，界面就只能报"已停止"——
     * 哪怕那一刻 root 已经拿到、模块已经加载。
     */
    @Synchronized
    fun cancel() {
        stopRequested = true
        runCatching { process?.destroy() }
        WirelessAdbEngine.cancelRunningCommand()
    }

    private data class Outcome(
        val succeeded: Boolean,
        val message: String,
        val alreadyRoot: Boolean = false,
        /** 归一化后的退出码：124=本机超时，125=用户停止，126=脚本已给终态，137=外部强杀。 */
        val exit: Int? = null,
        /** 失败分型，决定"重试 / 停下 / 要求重启"。 */
        val failure: SessionFailure = SessionFailure.NONE,
        /** 是否由本机 2 分钟截止时间强制结束（此时 exit 一定是 124，不会是 137）。 */
        val timedOut: Boolean = false,
    )

    /** 内核里到底有没有 kernelsu：LOADED / ABSENT / UNKNOWN（读不到就是未知，不当失败）。 */
    private enum class ModuleState { LOADED, ABSENT, UNKNOWN }

    private fun kernelModuleState(): ModuleState {
        val output = capture(listOf("/system/bin/sh", "-c", "cat /proc/modules 2>&1"))
        if (output.contains("kernelsu")) return ModuleState.LOADED
        if (output.isBlank() || output.contains("Permission denied") || output.contains("No such file")) {
            return ModuleState.UNKNOWN
        }
        return ModuleState.ABSENT
    }

    private val ROOT_UID_PATTERN = Regex("""\buid=0\b""")

    private fun hasActiveSuRoot(): Boolean = runCatching {
        val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val finished = proc.waitFor(2, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            return false
        }
        val out = proc.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        proc.exitValue() == 0 && ROOT_UID_PATTERN.containsMatchIn(out)
    }.getOrDefault(false)

    private fun run(app: Context, id: String, version: String, spec: ManagerSpec): Outcome {
        val home = app.filesDir
        val uname = uname()
        val debugBypass = DebugBypassPrefs.isEnabled(app)
        log(app, "目标管理器: ${spec.displayName} (${spec.officialPackage})")
        log(app, "本机内核: $uname")

        // 检测到已有 Root（内核已加载模块或 su 已可用）时拒绝继续构建；调试模式开启时允许强行放行测试。
        if (kernelModuleState() == ModuleState.LOADED || hasActiveSuRoot()) {
            if (debugBypass) {
                log(app, "调试模式已开启：检测到设备已存在活跃的 Root 环境，已绕过停止拦截直接放行下一步(所选管理器：${spec.displayName})")
                return Outcome(
                    succeeded = true,
                    message = "调试模式已放行：检测到设备已存在活跃 Root 环境，直接进入下一步。",
                    alreadyRoot = false,
                    failure = SessionFailure.NONE,
                )
            }
            log(app, "检测到设备已存在活跃的 Root 环境，已拒绝继续下一步并暂停构建(所选管理器：${spec.displayName})")
            return Outcome(
                succeeded = false,
                message = "检测到设备已存在活跃的 Root 环境，已暂停继续构建。如需更新或切换 Root 方案，请前往「更多」页面。",
                alreadyRoot = true,
                failure = SessionFailure.ALREADY_ROOT,
            )
        }

        // 共用目录机制：TempFiles 与 FactoryImage / 日志 / 报告 由 WorkspacePaths 统一创建。
        // 没有文件访问权限时不阻断建立会话，只是把报告落到应用私有目录。
        val workspace = runCatching { WorkspacePaths.prepare(app) }.getOrNull()
        log(app, if (workspace == null) "工作目录不可用，报告写入应用私有目录" else "工作目录已就绪: ${workspace.absolutePath}")

        val nativeLibDir = File(app.applicationInfo.nativeLibraryDir)
        val deviceFacts = readDeviceFacts(app)
        val isPortedRom = SessionProfileCatalog.isPortedTargetDevice(deviceFacts)
        val override = SessionBackendPrefs.load(app)
        val discoveredBackends = SessionProfileCatalog.discoverBackends(nativeLibDir)
        val allProfiles = SessionProfileCatalog.scanAllProfiles(app)
        val plan = SessionProfileCatalog.resolvePlan(
            uname = uname,
            backends = discoveredBackends,
            profiles = allProfiles,
            override = override,
            securityPatch = android.os.Build.VERSION.SECURITY_PATCH,
            isPortedRom = isPortedRom,
        )
        val backend = plan.backend ?: return Outcome(
            false,
            if (isPortedRom) {
                "当前移植 ROM 内核($uname)尚未匹配到 Re98260 外置 Profile（.c982 + kallsyms.txt）；请放入 /storage/emulated/0/TempFiles/ExtProfiles/Re98260/ 或在「设置 → 会话后端与 Profile」手动指定。"
            } else {
                "内置预设与扩展后端均未匹配本机内核，无法自动获取。当前系统 $version、内核 $uname 暂无可用执行配置；如需调试可在「设置 → 会话后端与 Profile」手动指定。"
            }
        )
        mutable.value = mutable.value.copy(
            backendLabel = plan.summary,
            backendKind = backend.kind,
        )
        log(
            app,
            "临时会话方案: ${plan.summary} (ported=$isPortedRom, backendForced=${plan.backendForced}, profileForced=${plan.profileForced})",
        )

        val profileEntry = plan.profile
        val preset: Preset? = profileEntry?.let { entry ->
            val bytes = SessionProfileCatalog.readProfileBytes(app, entry)
            if (bytes != null && bytes.isNotEmpty()) {
                val release = entry.kernelRelease.ifEmpty {
                    if (entry.assetOrPath.endsWith(".c982", ignoreCase = true)) C982ProfileBin.releaseOf(bytes)
                    else GhProfileBin.releaseOf(bytes)
                }
                Preset(
                    name = entry.displayName,
                    bytes = bytes,
                    release = release,
                    sourceLabel = entry.source.label,
                )
            } else null
        } ?: if (!plan.backendForced && backend.kind == TempSessionBackendKind.GHOSTLOCK) {
            pickPreset(app, uname, version)
        } else null

        if (backend.kind == TempSessionBackendKind.GHOSTLOCK && preset == null) {
            return Outcome(
                false,
                "GhostLock 后端需要有效的内核 Profile，当前未找到可用配置。请在「设置 → 会话后端与 Profile」中选择对应 Profile 或切换自动匹配。",
            )
        }
        if (backend.kind == TempSessionBackendKind.RE98260) {
            if (profileEntry == null || preset == null || profileEntry.kallsymsAssetOrPath.isBlank()) {
                return Outcome(
                    false,
                    "Re98260 后端需要成对的外置 C982 Profile 与 kallsyms.txt，当前未找到匹配内核($uname)的成对文件。",
                )
            }
        }

        val runner = File(nativeLibDir, backend.libraryName)
        when (val check = TempSessionBackendRegistry.verifyBinaryIntegrity(runner, backend)) {
            is BinaryCheckResult.Missing -> {
                val msg = if (backend.kind == TempSessionBackendKind.GHOSTLOCK) {
                    "执行组件缺失(${check.libraryName})，安装包不完整，已停止。"
                } else {
                    "当前方案已选定 ${backend.displayName}，但安装包尚未内置 ${check.libraryName}，暂无法建立临时会话。"
                }
                log(app, "会话后端校验未通过: $msg")
                return Outcome(false, msg)
            }
            is BinaryCheckResult.ShaMismatch -> {
                val msg = "执行组件校验失败(${check.libraryName})：SHA-256 不一致，已停止。"
                log(app, "会话后端 SHA-256 校验失败: expected=${check.expected}, actual=${check.actual}")
                return Outcome(false, msg)
            }
            is BinaryCheckResult.Ready -> {
                log(
                    app,
                    "会话后端: ${backend.displayName} (${backend.libraryName}, cli=${backend.cliMode.name}, " +
                        "deadline=${backend.deadlineMs / 1000L}s, sha256=${check.sha256.take(16)})",
                )
            }
        }

        val maxAttempts = backend.maxAttempts.coerceAtLeast(1)
        var attempts = 0
        var last: Outcome? = null
        var requireReboot = false
        while (attempts < maxAttempts) {
            attempts++
            if (attempts > 1) {
                // 被杀过一次可以换一次；换之前先等久一点，给系统回收线程/内存留时间。
                val delayMs = when (last?.failure) {
                    SessionFailure.KILLED -> KILLED_RETRY_DELAY_MS
                    else -> RETRY_BASE_DELAY_MS * (attempts - 1)
                }
                if (!waitBeforeRetry(app, attempts, maxAttempts, delayMs)) break
            }
            val outcome = runOnce(app, id, attempts, home, runner, backend, uname, workspace, preset, profileEntry, spec, debugBypass)
            last = outcome
            if (stopRequested) break
            when (TempSessionBackendRegistry.nextRetry(backend.kind, outcome.failure, attempts)) {
                RetryAction.RETRY -> Unit
                RetryAction.STOP -> break
                RetryAction.STOP_AND_REQUIRE_REBOOT -> {
                    requireReboot = true
                    break
                }
            }
        }

        val outcome = last ?: Outcome(false, "已按您的操作停止建立临时会话。")
        // 门禁记录必须落在"最终结论"上：调试模式开启或 CONFIG_REJECT（无副作用）时不锁重启门禁。
        if (!debugBypass && outcome.failure != SessionFailure.CONFIG_REJECT) {
            RootAttemptEpoch.recordFailure(
                context = app,
                failure = outcome.failure,
                message = outcome.message,
                forceRequireReboot = requireReboot,
            )
        }
        return outcome.copy(
            succeeded = if (requireReboot) false else outcome.succeeded,
            message = sessionOutcomeMessage(
                base = outcome.message,
                failure = outcome.failure,
                attempts = attempts,
                requireReboot = requireReboot,
            ),
        )
    }

    /**
     * 被系统回收后的退避等待。
     *
     * 137 是外部 SIGKILL，通常来自内存水位或子进程配额；立刻重跑会撞同一堵墙，
     * 所以按尝试次数递增等待，并让用户在等待期间仍可点停止。
     *
     * @return false 表示用户在等待期间点了停止。
     */
    private fun waitBeforeRetry(app: Context, nextAttempt: Int, maxAttempts: Int, delayMs: Long): Boolean {
        log(app, "上一次尝试未成功，${delayMs}ms 后自动重试（第 $nextAttempt/$maxAttempts 次）")
        mutable.value = mutable.value.copy(
            running = true,
            message = "第 $nextAttempt/$maxAttempts 次尝试，正在等待系统回收资源…",
        )
        var waited = 0L
        while (waited < delayMs && !stopRequested) {
            Thread.sleep(100)
            waited += 100
        }
        return !stopRequested
    }

    /**
     * 单轮执行：一次完整的会话建立尝试。
     *
     * 每轮使用独立的脚本日志文件名（带 r<attempt> 后缀），避免上一轮残留被误判成本轮终态。
     */
    private fun runOnce(
        app: Context,
        id: String,
        attempt: Int,
        home: File,
        runner: File,
        backend: TempSessionBackendSpec,
        uname: String,
        workspace: File?,
        preset: Preset?,
        profileEntry: ProfileEntry?,
        spec: ManagerSpec,
        debugBypass: Boolean,
    ): Outcome {
        val profileBin: File? = if (preset != null) {
            log(
                app,
                "使用 Profile: ${preset.name}(来源=${preset.sourceLabel}，release=${preset.release.ifEmpty { "未声明" }}，${preset.bytes.size} 字节)",
            )
            val fileName = when (backend.kind) {
                TempSessionBackendKind.GHOSTLOCK -> "profile.bin"
                TempSessionBackendKind.RE98260 -> "re98260-profile.c982"
                TempSessionBackendKind.TB322_EXT -> "ext-profile.bin"
            }
            File(home, fileName).also { target ->
                FileOutputStream(target).use { it.write(preset.bytes); it.fd.sync() }
            }
        } else {
            null
        }

        // Re98260 需经无线调试 shell (uid 2000) 读取成对外部 .c982 与 kallsyms.txt：
        // 先暂存到共享存储 /storage/emulated/0/TempFiles/ExtProfiles/.staged/，再由无线 shell 拷入 /data/local/tmp/dashroot-re98260/ (0600)。
        var stagedReProfile: File? = null
        var stagedReKallsyms: File? = null
        if (backend.kind == TempSessionBackendKind.RE98260) {
            if (preset == null || profileEntry == null || profileEntry.kallsymsAssetOrPath.isBlank()) {
                return Outcome(
                    succeeded = false,
                    message = "Re98260 缺少成对的外部 C982 Profile 与 kallsyms.txt，已停止。",
                    failure = SessionFailure.CONFIG_REJECT,
                )
            }
            val stageDir = File(SessionProfileCatalog.externalExtProfilesDir(), ".staged")
            if (!stageDir.isDirectory) stageDir.mkdirs()
            val profTarget = File(stageDir, "re98260-profile.c982")
            val ksTarget = File(stageDir, "re98260-kallsyms.txt")
            val profOk = runCatching {
                FileOutputStream(profTarget).use { it.write(preset.bytes); it.fd.sync() }
                profTarget.isFile && profTarget.length() == C982ProfileBin.EXACT_SIZE.toLong()
            }.getOrDefault(false)
            val ksOk = SessionProfileCatalog.copyKallsymsTo(app, profileEntry, ksTarget)
            if (!profOk || !ksOk) {
                return Outcome(
                    succeeded = false,
                    message = "无法准备 Re98260 外置 payload（请确认已授予「所有文件访问权限」且 kallsyms 文件可读）。",
                    failure = SessionFailure.CONFIG_REJECT,
                )
            }
            stagedReProfile = profTarget
            stagedReKallsyms = ksTarget
            log(
                app,
                "Re98260 外置 payload 已就绪: profile=${profTarget.length()}B, kallsyms=${ksTarget.length()}B, release=${preset.release}",
            )
        }

        val ksudResolution = resolveTempSessionKsud(app, home, spec, debugBypass)
        val ksud = when (ksudResolution) {
            is TempSessionKsudResult.Ready -> {
                ksudResolution.diagnostics.forEach { log(app, it) }
                log(app, ksudResolution.summaryLog)
                ksudResolution.file
            }
            is TempSessionKsudResult.Blocked -> {
                ksudResolution.diagnostics.forEach { log(app, it) }
                return Outcome(
                    succeeded = false,
                    message = ksudResolution.message,
                    failure = SessionFailure.MODULE_BLOCKED,
                )
            }
            is TempSessionKsudResult.FallbackToScript -> {
                ksudResolution.diagnostics.forEach { log(app, it) }
                null
            }
        }
        // 每轮使用独立会话日志文件名，避免上一轮遗留日志删不掉导致 0ms 误触发终态或误读旧成功日志。
        cleanupStaleSessionLogs(home)
        val sessionLog = TempSessionEvaluator.sessionLogFile(home, if (attempt > 1) "$id-r$attempt" else id)
        // 仅旧 libtb322root.so 拒绝路径中的 '~' 与 '='；新 Re98260 (libtb322ext.so) 原生允许并经无线 shell 复制到 /data/local/tmp/dashroot-ksud。
        val effectiveKsud = if (backend.kind == TempSessionBackendKind.TB322_EXT && ksud != null) {
            stageSafeKsudForExt(home, ksud, app)
        } else {
            ksud
        }
        log(app, "ksud: ${effectiveKsud?.absolutePath ?: "未找到（将由会话脚本尝试兜底查找）"}")
        log(app, "本轮脚本日志: ${sessionLog.name}")

        val invocation = TempSessionBackendRegistry.buildInvocation(
            spec = backend,
            runner = runner,
            home = home,
            sessionLog = sessionLog,
            ksud = effectiveKsud,
            profileBin = if (backend.kind == TempSessionBackendKind.RE98260) stagedReProfile else profileBin,
            managerSpec = spec,
            kallsymsFile = stagedReKallsyms,
        )
        val deadlineLabel = TempSessionBackendRegistry.formatDeadlineLabel(backend.deadlineMs)

        val useWirelessChannel = backend.kind == TempSessionBackendKind.TB322_EXT || backend.kind == TempSessionBackendKind.RE98260
        if (useWirelessChannel && !WirelessAdbEngine.status.value.ready) {
            return Outcome(
                succeeded = false,
                message = "方案 ${backend.shortCode} 需要先激活内置无线调试通道，请返回上一步「激活 Shizuku」完成后重试。",
                failure = SessionFailure.MODULE_BLOCKED,
            )
        }

        val transcript = StringBuffer()
        val lineLock = Any()
        var lastUiEmitMs = 0L
        var journaledLines = 0
        val lineHandler: (String) -> Unit = { line ->
            transcript.append(line).append('\n')
            val progressHit = TempSessionBackendRegistry.progressOf(backend.kind, line, 0f)
            var shouldJournal = false
            var nextUiState: SessionRun? = null
            synchronized(lineLock) {
                if (journaledLines < 40 && isImportantRunnerLine(line, progressHit)) {
                    journaledLines++
                    shouldJournal = true
                }
                val now = System.currentTimeMillis()
                val currentProgress = mutable.value.progress
                val nextProgress = maxOf(currentProgress, progressHit)
                if (nextProgress > currentProgress || now - lastUiEmitMs >= 350L) {
                    lastUiEmitMs = now
                    val displayLine = formatRunnerLineForUi(line, spec)
                    nextUiState = SessionRun(
                        id,
                        running = true,
                        message = displayLine,
                        progress = nextProgress,
                        backendLabel = mutable.value.backendLabel,
                        backendKind = backend.kind,
                    )
                }
            }
            if (shouldJournal) log(app, line)
            nextUiState?.let { mutable.value = it }
        }

        val exec = if (useWirelessChannel) {
            val remoteKsud = "/data/local/tmp/dashroot-ksud"
            // 每轮使用绑定 taskId 的独立远端日志名，并提前清理历史残留，
            // 彻底杜绝重启后遗留的旧 dashroot-sess.log 被首轮 0ms 轮询误判为“已终态(exit 126)”。
            val remoteSessLog = "/data/local/tmp/dashroot-${sessionLog.name}"
            val remoteProfile = if (profileBin != null) "/data/local/tmp/dashroot-ext-profile.bin" else null
            WirelessAdbEngine.readSmallCommand(app, "rm -f /data/local/tmp/dashroot-sess*.log 2>/dev/null")
            val shellCmd = if (backend.kind == TempSessionBackendKind.RE98260) {
                buildWirelessRe98260ShellCommand(
                    runner = runner,
                    originalKsud = ksud,
                    remoteKsud = remoteKsud,
                    remoteSessLog = remoteSessLog,
                    stagedProfile = checkNotNull(stagedReProfile),
                    stagedKallsyms = checkNotNull(stagedReKallsyms),
                    managerSpec = spec,
                )
            } else {
                buildWirelessExtShellCommand(
                    runner = runner,
                    originalKsud = ksud,
                    remoteKsud = remoteKsud,
                    remoteSessLog = remoteSessLog,
                    profileBin = profileBin,
                    remoteProfile = remoteProfile,
                    managerSpec = spec,
                )
            }
            log(app, "执行通道: 内置无线调试 (UID 2000 / shell 域，port=${WirelessAdbEngine.status.value.connectPort})")
            // 初始设为当前时间：启动后至少间隔 1.5s 再轮询远端日志，避免与子进程拉起抢占连接。
            var lastRemotePollMs = System.currentTimeMillis()
            val settledRemoteLogSnapshot = java.util.concurrent.atomic.AtomicReference("")
            val res = WirelessAdbEngine.execStreamingCommand(
                context = app,
                shellCommand = shellCmd,
                deadlineMs = backend.deadlineMs,
                stopRequested = { stopRequested },
                settled = {
                    val now = System.currentTimeMillis()
                    if (now - lastRemotePollMs < 1500L) false
                    else {
                        lastRemotePollMs = now
                        val txt = WirelessAdbEngine.readSmallCommand(app, "cat ${shellQuote(remoteSessLog)} 2>/dev/null")
                        if (TempSessionEvaluator.isScriptSettled(txt)) {
                            settledRemoteLogSnapshot.set(txt)
                            true
                        } else {
                            false
                        }
                    }
                },
                onLine = lineHandler,
            )
            // 回读远端 shell 域脚本日志落盘至 sessionLog，便于统一体检与验收（若二次拉取失败则兜底用终态快照）
            val remoteLogText = WirelessAdbEngine.readSmallCommand(app, "cat ${shellQuote(remoteSessLog)} 2>/dev/null")
                .ifEmpty { settledRemoteLogSnapshot.get() }
            if (remoteLogText.isNotEmpty()) {
                runCatching { sessionLog.writeText(remoteLogText, Charsets.UTF_8) }
            }
            ExecResult(res.exitCode, timedOut = res.timedOut)
        } else {
            execStreaming(
                command = invocation.command,
                dir = home,
                environment = invocation.environment,
                deadlineMs = backend.deadlineMs,
                settled = { sessionScriptSettled(sessionLog) },
                onLine = lineHandler,
            )
        }
        val exit = exec.exit
        log(app, "执行组件退出码: $exit" + when {
            exec.timedOut -> "(本机 $deadlineLabel 截止，已强制结束)"
            exit == STOPPED_EXIT -> "(用户停止)"
            exit == SETTLED_EXIT -> "(会话脚本已给出终态，结束等待)"
            exit == 137 -> "(SIGKILL：多为子进程数、内存或切后台触发系统限制)"
            else -> ""
        })

        val transcriptText = transcript.toString()
        val scriptLog = runCatching { if (sessionLog.isFile) sessionLog.readText(Charsets.UTF_8) else "" }.getOrDefault("")
        val moduleState = kernelModuleState()
        val eval = TempSessionEvaluator.evaluate(
            transcript = transcriptText,
            scriptLog = scriptLog,
            exit = exit,
            stopRequested = stopRequested,
            managerName = spec.displayName,
            deadlineLabel = deadlineLabel,
            debugBypass = debugBypass,
        )
        val failure = TempSessionBackendRegistry.classifyFailure(
            kind = backend.kind,
            transcript = transcriptText,
            scriptLog = scriptLog,
            exit = exit,
            timedOut = exec.timedOut,
            stopRequested = stopRequested,
        )

        val dossier = buildString {
            appendLine("---------- 临时会话体检 ----------")
            appendLine("会话后端  : ${backend.displayName} (${backend.libraryName})")
            appendLine("本机内核  : $uname")
            appendLine("预设来源  : ${preset?.name ?: "无（扩展后端模式）"}")
            appendLine("预设内核  : ${preset?.release ?: "按精确内核串直配"}")
            appendLine("内核接口  : ${if (backend.kind == TempSessionBackendKind.GHOSTLOCK && preset != null) routeLabel(GhProfileBin.routeOf(preset.bytes)) else "cli=${backend.cliMode.name}"}")
            if (backend.kind == TempSessionBackendKind.RE98260) {
                appendLine("外置载荷  : profile=${stagedReProfile?.length() ?: 0}B / kallsyms=${stagedReKallsyms?.length() ?: 0}B")
            }
            appendLine("执行组件  : 退出码 $exit")
            appendLine("会话已建立 : ${eval.rootObtained}")
            appendLine("本轮加载模块 : ${eval.moduleReported}(脚本日志=${eval.moduleByScript} / 执行组件自报=${eval.moduleByExploit})")
            appendLine("脚本拒绝加载 : ${eval.moduleRefused}")
            appendLine("内核模块表   : ${moduleState.name}(读不到即 UNKNOWN，不代表失败)")
            appendLine("跳过(已就绪) : ${eval.alreadyRoot}")
            appendLine("严格判定     : ${eval.confirmed}(放行口径=${eval.succeeded})")
            appendLine("脚本日志名   : ${sessionLog.name}(${scriptLog.length} 字符)")
            appendLine("失败类型  : ${failure.name}")
            appendLine("本机超时  : ${exec.timedOut}")
            appendLine("结论      : ${eval.verdict}")
            append("------------------------------")
        }
        writeDossier(workspace, uname, dossier, transcriptText, scriptLog)
        log(app, dossier)

        return Outcome(eval.succeeded, eval.message, eval.alreadyRoot, exit, failure, exec.timedOut)
    }

    private fun shellQuote(raw: String): String = "'" + raw.replace("'", "'\"'\"'") + "'"

    /**
     * 构造经由内置无线调试（UID 2000 / `u:r:shell:s0`）执行的扩展后端完整 Shell 命令：
     * - 在 `shell` 域下将 `/data/app/.../libksud.so`（或 Nova 随机名 ksud）复制到 `/data/local/tmp/dashroot-ksud`
     *   并 `chmod 755`，既避开 Android 11+ 目录名中的 `~` / `=` 字符校验，又保证 `shell` 域可直接读写执行；
     * - 将会话脚本日志落到 `/data/local/tmp/dashroot-sess.log` 供执行完毕后回读。
     */
    /**
     * 构造 Re98260（`libtb322ext.so`）经由内置无线调试（UID 2000 / `u:r:shell:s0`）执行的完整 Shell 命令：
     * - 严格按交接契约通过 CLI `--profile` 与 `--kallsyms` 成对传入（绝不靠 `TB322_PROFILE` 环境变量）；
     * - 先将暂存于共享目录的 `.c982` 与 `kallsyms.txt` 复制到 `0700` 专属 `/data/local/tmp/dashroot-re98260/`（文件 `0600`）
     *   以确保满足 `O_NOFOLLOW` regular-file 安全校验；
     * - 原 `buildWirelessExtShellCommand`（旧 6.6.139 内嵌 `libtb322root.so`）保持完全独立不动。
     */
    internal fun buildWirelessRe98260ShellCommand(
        runner: File,
        originalKsud: File?,
        remoteKsud: String,
        remoteSessLog: String,
        stagedProfile: File,
        stagedKallsyms: File,
        managerSpec: ManagerSpec,
    ): String {
        val isNova = managerSpec.kind == ManagerKind.SUKISU_NOVA
        val modeFlag = if (isNova) "--load-nova" else "--load-ksu"
        val mgrTag = if (isNova) "nova" else "ksu"
        val targetKmi = "android15-6.6"
        val remoteDir = "/data/local/tmp/dashroot-re98260"
        val remoteProf = "$remoteDir/profile.c982"
        val remoteKsym = "$remoteDir/kallsyms.txt"
        val parts = ArrayList<String>()
        parts.add("rm -f ${shellQuote(remoteSessLog)}")
        parts.add("mkdir -p ${shellQuote(remoteDir)} && chmod 700 ${shellQuote(remoteDir)}")
        parts.add("cp ${shellQuote(stagedProfile.absolutePath)} ${shellQuote(remoteProf)} && chmod 600 ${shellQuote(remoteProf)}")
        parts.add("cp ${shellQuote(stagedKallsyms.absolutePath)} ${shellQuote(remoteKsym)} && chmod 600 ${shellQuote(remoteKsym)}")
        val ksudArg = if (originalKsud != null) {
            parts.add("cp ${shellQuote(originalKsud.absolutePath)} ${shellQuote(remoteKsud)} && chmod 755 ${shellQuote(remoteKsud)}")
            "--ksud ${shellQuote(remoteKsud)}"
        } else ""
        val envPrefix = buildString {
            append("HOME=/data/local/tmp TMPDIR=/data/local/tmp ")
            append("TB322_KSU_LOG=${shellQuote(remoteSessLog)} ")
            if (originalKsud != null) append("TB322_KSUD=${shellQuote(remoteKsud)} ")
            append("TB322_MANAGER=$mgrTag ")
            append("TB322_PACKAGE=${shellQuote(managerSpec.officialPackage)} ")
            append("TB322_KMI=${shellQuote(targetKmi)} ")
            append("DASHROOT_MANAGER_KIND=${shellQuote(managerSpec.id)} ")
        }
        val execLine = buildString {
            append(envPrefix)
            append(shellQuote(runner.absolutePath))
            append(' ').append(modeFlag)
            if (ksudArg.isNotEmpty()) append(' ').append(ksudArg)
            append(" --package-name ").append(shellQuote(managerSpec.officialPackage))
            append(" --kmi ").append(shellQuote(targetKmi))
            append(" --profile ").append(shellQuote(remoteProf))
            append(" --kallsyms ").append(shellQuote(remoteKsym))
        }
        parts.add(execLine)
        return parts.joinToString("; ")
    }

    private fun buildWirelessExtShellCommand(
        runner: File,
        originalKsud: File?,
        remoteKsud: String,
        remoteSessLog: String,
        profileBin: File?,
        remoteProfile: String?,
        managerSpec: ManagerSpec,
    ): String {
        val isNova = managerSpec.kind == ManagerKind.SUKISU_NOVA
        val modeFlag = if (isNova) "--load-nova" else "--load-ksu"
        val mgrTag = if (isNova) "nova" else "ksu"
        val targetKmi = detectDeviceKmiQuick() ?: "android15-6.6"
        val parts = ArrayList<String>()
        parts.add("rm -f ${shellQuote(remoteSessLog)}")
        val ksudArg = if (originalKsud != null) {
            parts.add("cp ${shellQuote(originalKsud.absolutePath)} ${shellQuote(remoteKsud)} && chmod 755 ${shellQuote(remoteKsud)}")
            "--ksud ${shellQuote(remoteKsud)}"
        } else ""
        val envPrefix = buildString {
            append("HOME=/data/local/tmp TMPDIR=/data/local/tmp ")
            append("TB322_KSU_LOG=${shellQuote(remoteSessLog)} ")
            if (originalKsud != null) append("TB322_KSUD=${shellQuote(remoteKsud)} ")
            append("TB322_MANAGER=$mgrTag ")
            append("TB322_PACKAGE=${shellQuote(managerSpec.officialPackage)} ")
            append("TB322_KMI=${shellQuote(targetKmi)} ")
            append("DASHROOT_MANAGER_KIND=${shellQuote(managerSpec.id)} ")
            if (profileBin != null && remoteProfile != null) {
                append("TB322_PROFILE=${shellQuote(remoteProfile)} ")
            }
        }
        val execLine = buildString {
            append(envPrefix)
            append(shellQuote(runner.absolutePath))
            append(' ').append(modeFlag)
            if (ksudArg.isNotEmpty()) append(' ').append(ksudArg)
            append(" --package-name ").append(shellQuote(managerSpec.officialPackage))
            append(" --kmi ").append(shellQuote(targetKmi))
        }
        parts.add(execLine)
        return parts.joinToString("; ")
    }

    private val SAFE_EXT_PATH = Regex("""^[A-Za-z0-9_./-]+$""")

    /**
     * 当 `ksud` 路径含 Android 11+ 随机目录自带的 `~` 或 `=` 时，复制到 `home/tb322-ksud`（纯安全字符路径并设 0755），
     * 避免 `libtb322root.so` 入口字符白名单校验拒绝参数（退出码 2）。
     */
    private sealed interface TempSessionKsudResult {
        data class Ready(val file: File, val summaryLog: String, val diagnostics: List<String>) : TempSessionKsudResult
        data class Blocked(val message: String, val diagnostics: List<String>) : TempSessionKsudResult
        data class FallbackToScript(val diagnostics: List<String>) : TempSessionKsudResult
    }

    /**
     * 为临时 Root 精准解析与当前已装管理器 100% 同源的 ksud：
     * 1. 优先直接读取已安装管理器的 nativeLibraryDir 配套 ksud；
     * 2. 若因 extractNativeLibs=false 或读取受限拿不到，查找同版本已验真云端包并单趟流式解包 libksud.so；
     * 3. 若手机已安装高于内置版本的管理器却既读不到已装 ksud 也无匹配云端包，明确阻断而不静默回退旧版 ksud；
     * 4. 其余场景（KernelSU 内置同版）正常回退内置 ksud。
     */
    private fun resolveTempSessionKsud(
        app: Context,
        home: File,
        spec: ManagerSpec,
        debugBypass: Boolean = false,
    ): TempSessionKsudResult {
        val diagnostics = mutableListOf<String>()
        val installed = inspectManager(app, spec)

        // 1. 优先已安装管理器自带 ksud（不先回退内置，确保拿到真正同源版本）
        when (
            val installedRes = AndroidKsudLocator.locate(
                context = app,
                spec = spec,
                policy = KsudPolicy.INSTALLED_ONLY,
                allowPrAndCustomSigner = true,
            )
        ) {
            is KsudResolution.Found -> {
                diagnostics += installedRes.diagnostics
                val located = installedRes.located
                return TempSessionKsudResult.Ready(
                    file = located.file,
                    summaryLog = "目标 ${spec.displayName} ksud: ${located.file.absolutePath}" +
                        " (source=INSTALLED, pkg=${located.managerPackage}, versionCode=${located.managerVersionCode}," +
                        " sha256=${located.sha256.take(16)})",
                    diagnostics = diagnostics,
                )
            }
            is KsudResolution.NotFound -> {
                diagnostics += installedRes.reasons.map { "已装 ksud 定位诊断: $it" }
            }
        }

        // 2. 若命中同版本已验真云端包，优先使用下载时自动解包并按版本隔离命名的 cloud-ksud-<id>-<versionCode>
        val installedCode = installed.installedVersionCode
        val cloudBundle = if (installedCode != null && installed.signerTrusted == true) {
            ManagerUpdateRepository.findVerifiedBundle(app, spec.kind, expectedVersionCode = installedCode)
        } else null
        if (cloudBundle != null) {
            val preExtracted = cloudBundle.extractedKsudFile?.takeIf { it.isFile && it.canRead() }
            if (preExtracted != null) {
                preExtracted.setReadable(true, false)
                preExtracted.setExecutable(true, false)
                return TempSessionKsudResult.Ready(
                    file = preExtracted,
                    summaryLog = "目标 ${spec.displayName} ksud: ${preExtracted.absolutePath}" +
                        " (source=CLOUD_VERIFIED_ISOLATED, tag=${cloudBundle.release.tagName}," +
                        " versionCode=${cloudBundle.release.versionCode}, sha256=${cloudBundle.extractedKsudSha256?.take(16) ?: "verified"})",
                    diagnostics = diagnostics,
                )
            }
            val extractDir = File(home, "cloud-ksud/${spec.id}-${cloudBundle.release.versionCode}")
            val extracted = runCatching {
                KsuPackageExtractor.extractFromApk(cloudBundle.apkFile, extractDir, spec.cliNaming)
            }.onFailure { err ->
                diagnostics += "云端已验真包解包 ksud 失败: ${err.message}"
            }.getOrNull()
            val extractedKsud = extracted?.ksudFile
            if (extractedKsud != null && extractedKsud.isFile) {
                extractedKsud.setReadable(true, false)
                extractedKsud.setExecutable(true, false)
                return TempSessionKsudResult.Ready(
                    file = extractedKsud,
                    summaryLog = "目标 ${spec.displayName} ksud: ${extractedKsud.absolutePath}" +
                        " (source=CLOUD_VERIFIED_APK, tag=${cloudBundle.release.tagName}," +
                        " versionCode=${cloudBundle.release.versionCode}, sha256=${extracted.ksudSha256.take(16)})",
                    diagnostics = diagnostics,
                )
            }
        }

        // 3. 若手机已安装高于内置版本的管理器却找不到同源 ksud，禁止静默降级旧版（调试模式下允许回退继续）
        if (installed.status == ManagerInstallStatus.VERSION_NEWER && !debugBypass) {
            return TempSessionKsudResult.Blocked(
                message = "已安装高版本 ${installed.installedDisplay}，但无法读取其配套 ksud 且本地无同版本验真安装包。" +
                    "请先在「更多 → 方案更新」下载匹配版本，或改用内置正式版后重试。",
                diagnostics = diagnostics,
            )
        }

        // 4. 非 KernelSU 不允许回退 KernelSU 内置 ksud
        if (spec.kind != ManagerKind.KERNELSU) {
            return TempSessionKsudResult.Blocked(
                message = "未找到已安装的 ${spec.displayName} 配套组件，请先安装 ${spec.displayName} 后重试。",
                diagnostics = diagnostics,
            )
        }

        // 5. KernelSU 内置同版 / 低版 / 查询受限：安全回退内置 libksud.so
        return when (
            val bundledRes = AndroidKsudLocator.locate(
                context = app,
                spec = spec,
                policy = KsudPolicy.BUNDLED_ONLY,
                allowPrAndCustomSigner = true,
            )
        ) {
            is KsudResolution.Found -> {
                diagnostics += bundledRes.diagnostics
                val located = bundledRes.located
                TempSessionKsudResult.Ready(
                    file = located.file,
                    summaryLog = "目标 ${spec.displayName} ksud: ${located.file.absolutePath}" +
                        " (source=BUNDLED, sha256=${located.sha256.take(16)})",
                    diagnostics = diagnostics,
                )
            }
            is KsudResolution.NotFound -> {
                diagnostics += bundledRes.reasons.map { "内置 ksud 定位诊断: $it" }
                TempSessionKsudResult.FallbackToScript(diagnostics)
            }
        }
    }

    private fun stageSafeKsudForExt(home: File, source: File, app: Context): File {
        if (SAFE_EXT_PATH.matches(source.absolutePath)) return source
        val staged = File(home, "tb322-ksud")
        val tmp = File(home, "tb322-ksud.tmp")
        return runCatching {
            FileOutputStream(tmp).use { out ->
                source.inputStream().use { input ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                out.fd.sync()
            }
            if (staged.exists()) staged.delete()
            check(tmp.renameTo(staged)) { "rename tb322-ksud failed" }
            staged.setReadable(true, false)
            staged.setExecutable(true, false)
            log(app, "已将 ksud 暂存至安全路径: ${staged.absolutePath} (${staged.length()} B)")
            staged
        }.getOrElse { err ->
            log(app, "ksud 安全路径暂存失败，回退原路径: ${err.message}")
            source
        }
    }

    private fun isImportantRunnerLine(line: String, progressHit: Float): Boolean {
        if (progressHit > 0f) return true
        val lower = line.lowercase()
        return lower.contains("[worker]") ||
            lower.contains("error") ||
            lower.contains("fail") ||
            lower.contains("kernelsu") ||
            lower.contains("child is root") ||
            lower.contains("child uid = 0") ||
            lower.contains("handoff") ||
            lower.contains("seccomp") ||
            lower.contains("outside the direct map") ||
            lower.contains("cannot place")
    }

    /**
     * 每轮开始前清掉上一轮留下的会话日志。
     *
     * 命名兼容两代：sess.log / sess-*.log 是当前命名；ksu.log / ksu-*.log 是历史遗留，
     * 一并清掉，否则旧轮次的成功行会被当成本轮终态，造成 0ms 误判。
     */
    private fun cleanupStaleSessionLogs(home: File) {
        runCatching {
            home.listFiles()?.forEach { file ->
                val name = file.name
                val current = name == "sess.log" || (name.startsWith("sess-") && name.endsWith(".log"))
                val legacy = name == "ksu.log" || (name.startsWith("ksu-") && name.endsWith(".log"))
                if (file.isFile && (current || legacy)) file.delete()
            }
        }
    }

    private fun routeLabel(route: Int): String = when (route) {
        GhProfileBin.ROUTE_TCP -> "tcp_zerocopy"
        GhProfileBin.ROUTE_SELECT_STACK -> "select_stack"
        GhProfileBin.ROUTE_MULTICAST -> "multicast_waiter"
        else -> "未知($route)"
    }

    private class Preset(
        val name: String,
        val bytes: ByteArray,
        val release: String,
        val sourceLabel: String = "内置 GhostLock",
    )

    /** 内置 A16 (ZUXOS 1.5.10) 全系三颗与 A15 (ZUXOS 1.1.10) 老核一颗 GKI 内核的 profile 资产清单（按精确 uname -r 自动匹配）。 */
    internal val BUNDLED_PROFILES = listOf(
        "gki_6.6.56_ab12829524.bin",
        "gki_6.6.89_ab13680582.bin",
        "gki_6.6.102_ab14559830.bin",
        "gki_6.6.118_ab14943902.bin",
    )

    /**
     * 扫描 assets/profiles/ 下全部 .bin，逐个解析文件头里的 release 字符串，
     * 只挑 release 与本机 uname -r 一字不差的那份；不一致宁可拒绝执行，也绝不冒险跑错内核偏移。
     */
    private fun pickPreset(app: Context, uname: String, version: String): Preset? {
        val candidates = runCatching {
            app.assets.list("profiles")?.filter { it.endsWith(".bin") }?.sorted()
        }.getOrNull().orEmpty().ifEmpty { BUNDLED_PROFILES }
        for (fileName in candidates) {
            val bytes = runCatching {
                app.assets.open("profiles/$fileName").use { readAll(it) }
            }.getOrNull() ?: continue
            val release = GhProfileBin.releaseOf(bytes)
            if (release == uname) return Preset(fileName.removeSuffix(".bin"), bytes, release)
        }
        return null
    }

    private fun findKsud(app: Context): File? {
        val pm = app.packageManager
        for (pkg in MANAGERS) {
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
            val directory = info.nativeLibraryDir ?: continue
            val candidate = File(directory, "libksud.so")
            if (candidate.isFile) return candidate
        }
        return null
    }

    private fun uname(): String = capture(listOf("/system/bin/uname", "-r")).trim()

    private fun capture(command: List<String>): String = runCatching {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val text = InputStreamReader(process.inputStream, Charsets.UTF_8).use { it.readText() }
        process.waitFor(15, TimeUnit.SECONDS)
        text
    }.getOrDefault("")

    /**
     * 逐行把执行组件输出交给回调。
     *
     * 关键点：执行组件会 fork 出很多子进程，主子进程退出后孤儿进程仍握着管道，单纯读到 EOF 会挂住，
     * 所以这里按进程存活判断，到截止时间强制结束，并用 124 表示超时。
     * 完成判据**不看**任何系统探针（历史上就是探针把一个成功的轮次提前掐断了），
     * 只等执行组件自己退出；用户点停止则立刻结束并记 125。
     */
    private class ExecResult(val exit: Int, val timedOut: Boolean)

    private fun execStreaming(
        command: List<String>,
        dir: File,
        environment: List<String>,
        deadlineMs: Long,
        settled: () -> Boolean,
        onLine: (String) -> Unit,
    ): ExecResult {
        val builder = ProcessBuilder(command).redirectErrorStream(true).directory(dir)
        builder.environment().putAll(environment.associate { it.substringBefore('=') to it.substringAfter('=') })
        val started = builder.start()
        process = started
        val reader = Thread {
            runCatching {
                InputStreamReader(started.inputStream, Charsets.UTF_8).use { stream ->
                    stream.forEachLine { line -> if (line.isNotEmpty()) onLine(line) }
                }
            }
        }.apply { isDaemon = true; start() }

        val deadline = System.currentTimeMillis() + deadlineMs
        var settledEarly = false
        var deadlineHit = false
        while (true) {
            // 谁先到算谁：执行组件自己退出，或者会话脚本写出终态行。
            // 终态行只有脚本真正跑完才会出现，所以不会被系统探针在第 1 秒误触发。
            if (settled()) {
                settledEarly = true
                onLine("[worker] 会话脚本已给出终态，结束等待")
                break
            }
            if (stopRequested) {
                runCatching { started.destroy() }
                runCatching { started.waitFor(2, TimeUnit.SECONDS) }
                reader.join(1000)
                runCatching { started.inputStream.close() }
                process = null
                return ExecResult(STOPPED_EXIT, timedOut = false)
            }
            if (!started.isAlive) break
            if (System.currentTimeMillis() >= deadline) {
                deadlineHit = true
                break
            }
            Thread.sleep(200)
        }
        if (started.isAlive) {
            // 终态已确认时先给脚本短暂宽限（让 EXIT trap 清理 .ghostlock_policy.* 与恢复 enforcing），
            // 未自然退出再正常结束；超时才强杀。
            if (settledEarly) {
                runCatching { started.waitFor(2500, TimeUnit.MILLISECONDS) }
                if (started.isAlive) {
                    runCatching { started.destroy() }
                    runCatching { started.waitFor(2, TimeUnit.SECONDS) }
                }
            } else {
                started.destroyForcibly()
                runCatching { started.waitFor(3, TimeUnit.SECONDS) }
            }
        }
        reader.join(1500)
        runCatching { started.inputStream.close() }
        process = null
        // 必须在强杀前就知道"这是超时"，否则 destroyForcibly 之后 exitValue() 恒为 137，
        // 我们自己的 2 分钟截止会被误记成"被系统杀"，还会触发 137 的自动重试路径。
        val rawExit = runCatching { started.exitValue() }.getOrDefault(-1)
        val exit = sessionExitCode(
            stopRequested = stopRequested,
            settledEarly = settledEarly,
            timedOut = deadlineHit,
            rawExit = rawExit,
        )
        return ExecResult(exit, timedOut = deadlineHit)
    }

    private fun readAll(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 13)
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    internal fun formatRunnerLineForUi(line: String, spec: ManagerSpec): String {
        val trimmed = line.trim()
        return when {
            trimmed.contains("KernelSU module loaded") -> "${spec.displayName} 模块已加载"
            trimmed.contains("KernelSU module not loaded") -> "${spec.displayName} 模块未加载"
            trimmed.contains("KernelSU ready") -> "临时 Root 已就绪"
            spec.kind != ManagerKind.KERNELSU && trimmed.contains("KernelSU", ignoreCase = true) ->
                trimmed.replace(Regex("KernelSU", RegexOption.IGNORE_CASE), spec.displayName).take(160)
            else -> trimmed.take(160)
        }
    }

    private fun log(app: Context, line: String) {
        JournalQueue.enqueue(app) { it.append(line, "ROOT") }
    }

    /** 体检报告与完整输出写进共用的 报告/ 目录；只追加，不覆盖既有存档。 */
    private fun writeDossier(
        workspace: File?,
        release: String,
        text: String,
        transcript: String = "",
        scriptLog: String = "",
    ) {
        runCatching {
            val base = workspace ?: return
            val dir = File(base, "报告")
            if (!dir.isDirectory && !dir.mkdirs()) return
            val name = release.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "unknown" }
            val extra = buildString {
                if (scriptLog.isNotBlank()) {
                    appendLine("[session.log]")
                    appendLine(scriptLog.trimEnd().takeLast(4000))
                }
                if (transcript.isNotBlank()) {
                    appendLine("[native-tail]")
                    appendLine(transcript.trimEnd().takeLast(4000))
                }
            }
            File(dir, "temp-session-$name.txt").appendText(
                "# ${System.currentTimeMillis()}\n$text\n$extra\n", Charsets.UTF_8
            )
        }
    }
}
