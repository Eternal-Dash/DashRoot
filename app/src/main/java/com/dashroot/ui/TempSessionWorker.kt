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
    ): TempSessionEvaluation {
        val rootObtained = transcript.contains("child is root") || transcript.contains("child uid = 0")
        val moduleByScript = scriptLog.contains("KernelSU module loaded") || scriptLog.contains("kernelsu already loaded")
        val moduleRefused = scriptLog.contains("KernelSU module not loaded") ||
            scriptLog.contains("ksud missing") ||
            scriptLog.contains("fixup failed") ||
            scriptLog.contains("temp su unavailable") ||
            scriptLog.contains("cannot parse KMI") ||
            transcript.contains("KernelSU module not loaded")
        val moduleByExploit = transcript.contains("KernelSU ready") || transcript.contains("KernelSU module loaded")
        val alreadyRoot = transcript.contains("KernelSU already has root")
        val moduleReported = moduleByScript || moduleByExploit
        // 严格口径：本轮必须看到模块加载，或已自报 root 且干净退出。
        val confirmed = !moduleRefused && (moduleReported || (alreadyRoot && exit == 0 && !stopRequested))
        // 放行口径（临时回滚到 Round 13 之前）：拿到过中间 uid 0 就放行，用于对照实验。
        val succeeded = rootObtained || moduleReported

        val verdict = when {
            alreadyRoot && confirmed ->
                "设备当前已有 Root($managerName 已在运行)，本轮未执行会话建立。重启后仍需重跑。"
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
                "执行组件在 2 分钟内没有结束，已强制终止；可能有残留子进程，请重试或重启后再跑。"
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
            alreadyRoot = alreadyRoot,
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

    /** 单轮最多尝试次数（含首次）。被系统强杀时自动重来，用户无需手动点。 */
    private const val MAX_ATTEMPTS = 3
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
     * 把执行组件的关键日志映射成粗粒度进度，规则见 [sessionProgressOf]。
     *
     * 旧实现在这里把 `collisions` 映射成 0.78，而 W1 是 15 轮重试循环、进度又单调取大，
     * 于是界面第 1 秒跳到 78%、随后 40~55 秒不动，观感等同"卡死"。现改由 W1 轮次驱动。
     */
    private fun progressOf(line: String): Float = sessionProgressOf(line, 0f)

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

    private fun run(app: Context, id: String, version: String, spec: ManagerSpec): Outcome {
        val home = app.filesDir
        val runner = File(app.applicationInfo.nativeLibraryDir, "libghostlock.so")
        val uname = uname()
        log(app, "目标管理器: ${spec.displayName} (${spec.officialPackage})")
        log(app, "本机内核: $uname")

        if (!runner.isFile) {
            return Outcome(false, "执行组件缺失(libghostlock.so)，安装包不完整，已停止。")
        }

        // 已经有 Root 时不跑执行组件：既没必要，也会触发 ksud 重新拉起管理器。
        // 只认内核模块表（读不到就按未知处理，继续正常会话建立）。
        if (kernelModuleState() == ModuleState.LOADED) {
            log(app, "检测到内核中已有 Root 模块在运行，已跳过本轮临时会话(所选管理器：${spec.displayName})")
            return Outcome(true, "设备当前已有 Root 模块在运行，本轮未执行会话建立。重启后仍需重跑。", alreadyRoot = true)
        }

        // 共用目录机制：TempFiles 与 FactoryImage / 日志 / 报告 由 WorkspacePaths 统一创建。
        // 没有文件访问权限时不阻断建立会话，只是把报告落到应用私有目录。
        val workspace = runCatching { WorkspacePaths.prepare(app) }.getOrNull()
        log(app, if (workspace == null) "工作目录不可用，报告写入应用私有目录" else "工作目录已就绪: ${workspace.absolutePath}")

        val preset = pickPreset(app, uname, version)
            ?: return Outcome(
                false,
                "内置预设与本机内核不一致，无法自动获取。当前系统 $version、内核 $uname 都没有匹配的 profile，" +
                    "请用与本机内核一致的 boot.img 重新导出 profile。"
            )

        var attempts = 0
        var last: Outcome? = null
        var requireReboot = false
        while (attempts < MAX_ATTEMPTS) {
            attempts++
            if (attempts > 1) {
                // 被杀过一次可以换一次；换之前先等久一点，给系统回收线程/内存留时间。
                val delayMs = when (last?.failure) {
                    SessionFailure.KILLED -> KILLED_RETRY_DELAY_MS
                    else -> RETRY_BASE_DELAY_MS * (attempts - 1)
                }
                if (!waitBeforeRetry(app, attempts, delayMs)) break
            }
            val outcome = runOnce(app, id, attempts, home, runner, uname, workspace, preset, spec)
            last = outcome
            if (stopRequested) break
            when (nextRetryAction(outcome.failure, attempts)) {
                RetryAction.RETRY -> Unit
                RetryAction.STOP -> break
                RetryAction.STOP_AND_REQUIRE_REBOOT -> {
                    requireReboot = true
                    break
                }
            }
        }

        val outcome = last ?: Outcome(false, "已按您的操作停止建立临时会话。")
        // 门禁记录必须落在"最终结论"上：只有布局类/被杀这类失败才会挡住下一次同开机尝试。
        RootAttemptEpoch.recordFailure(app, outcome.failure, outcome.message)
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
    private fun waitBeforeRetry(app: Context, nextAttempt: Int, delayMs: Long): Boolean {
        log(app, "上一次尝试未成功，${delayMs}ms 后自动重试（第 $nextAttempt/$MAX_ATTEMPTS 次）")
        mutable.value = mutable.value.copy(
            running = true,
            message = "第 $nextAttempt/$MAX_ATTEMPTS 次尝试，正在等待系统回收资源…",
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
        uname: String,
        workspace: File?,
        preset: Preset,
        spec: ManagerSpec,
    ): Outcome {
        log(app, "使用预设 profile: ${preset.name}(按内核 release 精确匹配，release=${preset.release}，${preset.bytes.size} 字节)")

        val profileBin = File(home, "profile.bin")
        FileOutputStream(profileBin).use { it.write(preset.bytes); it.fd.sync() }

        val ksudPolicy = if (spec.kind == ManagerKind.KERNELSU) {
            KsudPolicy.INSTALLED_THEN_BUNDLED
        } else {
            KsudPolicy.INSTALLED_ONLY
        }
        val ksudResolution = AndroidKsudLocator.locate(
            context = app,
            spec = spec,
            policy = ksudPolicy,
            allowPrAndCustomSigner = true,
        )
        val ksud = when (ksudResolution) {
            is KsudResolution.Found -> {
                ksudResolution.diagnostics.forEach { log(app, it) }
                val located = ksudResolution.located
                log(
                    app,
                    "目标 ${spec.displayName} ksud: ${located.file.absolutePath}" +
                        " (source=${located.source}, pkg=${located.managerPackage ?: "bundled"}," +
                        " versionCode=${located.managerVersionCode ?: "bundled"}, sha256=${located.sha256.take(16)})",
                )
                located.file
            }
            is KsudResolution.NotFound -> {
                ksudResolution.reasons.forEach { log(app, "ksud 定位诊断: $it") }
                if (spec.kind == ManagerKind.SUKISU_NOVA) {
                    return Outcome(
                        succeeded = false,
                        message = "未找到已安装的 ${spec.displayName} 配套组件，请先安装 ${spec.displayName} 后重试。",
                        failure = SessionFailure.MODULE_BLOCKED,
                    )
                }
                null
            }
        }
        // 每轮使用独立会话日志文件名，避免上一轮遗留日志删不掉导致 0ms 误触发终态或误读旧成功日志。
        cleanupStaleSessionLogs(home)
        val sessionLog = TempSessionEvaluator.sessionLogFile(home, if (attempt > 1) "$id-r$attempt" else id)
        log(app, "ksud: ${ksud?.absolutePath ?: "未找到（将由会话脚本尝试兜底查找）"}")
        log(app, "本轮脚本日志: ${sessionLog.name}")

        val transcript = StringBuffer()
        val lineLock = Any()
        var lastUiEmitMs = 0L
        var journaledLines = 0
        val exec = execStreaming(
            command = buildList {
                add(runner.absolutePath)
                add("--load-prebuilt-profile")
                add(profileBin.absolutePath)
            },
            dir = home,
            environment = buildList {
                add("GHOSTLOCK_HOME=${home.absolutePath}")
                add("HOME=${home.absolutePath}")
                add("TMPDIR=${home.absolutePath}")
                add("GHOSTLOCK_KSU_LOG=${sessionLog.absolutePath}")
                if (ksud != null) add("GHOSTLOCK_KSUD=${ksud.absolutePath}")
            },
            deadlineMs = 2 * 60 * 1000L,
            settled = { sessionScriptSettled(sessionLog) },
            onLine = { line ->
                transcript.append(line).append('\n')
                val progressHit = progressOf(line)
                var shouldJournal = false
                var nextUiState: SessionRun? = null
                // 会话期间避免每行触发 SharedPreferences.commit + SQLite + 顶层 UI 重组：
                // 仅把关键里程碑/错误行实时入队，UI 状态按节流间隔或进度跃迁刷新；完整输出在结束时一并落盘。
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
                        )
                    }
                }
                if (shouldJournal) log(app, line)
                nextUiState?.let { mutable.value = it }
            }
        )
        val exit = exec.exit
        log(app, "执行组件退出码: $exit" + when {
            exec.timedOut -> "(本机 2 分钟截止，已强制结束)"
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
        )
        val failure = classifySessionFailure(
            transcript = transcriptText,
            scriptLog = scriptLog,
            exit = exit,
            timedOut = exec.timedOut,
            stopRequested = stopRequested,
        )

        val dossier = buildString {
            appendLine("---------- 临时会话体检 ----------")
            appendLine("本机内核  : $uname")
            appendLine("预设来源  : ${preset.name}")
            appendLine("预设内核  : ${preset.release}")
            appendLine("内核接口  : ${routeLabel(GhProfileBin.routeOf(preset.bytes))}")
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

    private class Preset(val name: String, val bytes: ByteArray, val release: String)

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
