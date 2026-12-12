package com.dashroot.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import android.view.WindowInsetsController
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import java.util.UUID
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

class MainActivity : ComponentActivity() {
    private lateinit var highRefresh: HighRefreshController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        highRefresh = HighRefreshController(this)
        highRefresh.onCreate()
        setContent { DashRootEntry(savedInstanceState != null) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        highRefresh.onAttachedToWindow()
    }

    override fun onResume() {
        super.onResume()
        highRefresh.onResume()
        WorkflowGuard.syncKeepAlive(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        highRefresh.onWindowFocusChanged(hasFocus)
    }

    override fun onDestroy() {
        highRefresh.onDestroy()
        super.onDestroy()
    }
}

internal data class Palette(val bg: Color, val card: Color, val ink: Color, val sub: Color, val line: Color, val soft: Color, val inverse: Color)
internal val Light = Palette(Color(0xFFF3F3F1), Color.White, Color(0xFF181918), Color(0xFF656963), Color(0xFFE7E8E5), Color(0xFFF1F2EF), Color.White)
internal val Dark = Palette(Color(0xFF111211), Color(0xFF202220), Color(0xFFF4F5F1), Color(0xFFA6AAA4), Color(0xFF383B38), Color(0xFF2B2D2B), Color(0xFF151615))
internal val LocalPalette = staticCompositionLocalOf { Light }
internal val P: Palette @Composable get() = LocalPalette.current

// 设备检查、权限探针、提取、重签、修补、两次写分区与恢复都已接入；本文件只做状态机与派发。

private enum class Page { OVERVIEW, LOG, SETTINGS, HELP, CREDITS, SUPPORT }
private enum class HomeLink { CREDITS, ABOUT, SUPPORT }

/** 主页「了解 DashRoot」的目标页；以后换成独立介绍页时只改这里。 */
private const val ABOUT_PAGE_URL = "https://github.com/Eternal-Dash/DashRoot"

/** 用系统默认浏览器打开项目页；没有浏览器时给出提示，不抛异常。 */
private fun openProjectPage(context: android.content.Context) {
    try {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(ABOUT_PAGE_URL))
        )
    } catch (_: Exception) {
        Toast.makeText(context, "没有可用的浏览器，暂时打不开项目页面。", Toast.LENGTH_LONG).show()
    }
}
private object NoRippleIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = object : Modifier.Node() {}
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 48191
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashRootApp(restoredInstance: Boolean = false, darkOverride: Boolean? = null, onAppearanceChange: (Boolean) -> Unit = {}) {
    var deviceInfo by remember { mutableStateOf(readDeviceFacts()) }
    val owner = LocalLifecycleOwner.current
    var resumeCount by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumeCount++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(resumeCount) {
        val running = withContext(Dispatchers.IO) { readRunningSlot() }
        deviceInfo = readDeviceFacts().copy(runningSlot = running.slot, slotDescription = running.description)
    }
    var taskSlotName by rememberSaveable { mutableStateOf("") }
    var taskNotice by remember { mutableStateOf<String?>(null) }
    // 中性提示（不是错误），比如"已进入第二阶段"这种。
    var infoNotice by remember { mutableStateOf<String?>(null) }
    var operationMessage by rememberSaveable { mutableStateOf("") }
    // 对话框、单阶段标记与 7 个步骤任务标识统一由 FlowGates 托管，避免 DashRootApp 超出 ART 255 寄存器上限。
    val gates = rememberSaveable(saver = FlowGates.Saver) { FlowGates() }
    val backupRun by FactoryBackupWorker.status.collectAsState()
    var restoreConfirm by rememberSaveable { mutableStateOf(false) }
    val restoreRun by FactoryRestoreWorker.status.collectAsState()
    val restoreSummary = when {
        restoreRun.running -> "正在恢复：" + restoreRun.message
        restoreRun.message.isNotBlank() -> restoreRun.message
        else -> "把 FactoryImage 的六个镜像写回当前运行槽(会先备份)"
    }
    val resignRun by ResignWorker.status.collectAsState()
    val writeRun by FirstWriteWorker.status.collectAsState()
    val patchRun by KsuPatchWorker.status.collectAsState()
    val finalRun by FinalProductWorker.status.collectAsState()
    val finalWriteRun by FinalWriteWorker.status.collectAsState()
    // 结果页的 Root 状态：进到 COMPLETE 时静默验一次，不打断用户。
    var finalRootState by remember { mutableStateOf("未验证") }
    // 第二阶段的静默 Root 判定：不给用户看授权页，但只要不是 root 就停下来。
    var stageTwoRootOk by rememberSaveable { mutableStateOf(false) }
    // 准备页有两条路径：自动获取（跑 GhostLock）与用户手动确认环境。这个标记区分它们。
    val rootRun by TempSessionWorker.status.collectAsState()
    var flowName by rememberSaveable { mutableStateOf(Flow.HOME.name) }
    var pageName by rememberSaveable { mutableStateOf(Page.OVERVIEW.name) }
    var manager by rememberSaveable { mutableStateOf("KernelSU") }
    var version by rememberSaveable { mutableStateOf(deviceInfo.zuxosVersion ?: "未检测到") }
    val dark = darkOverride ?: isSystemInDarkTheme()
    var progress by rememberSaveable { mutableIntStateOf(0) }
    var stepState by rememberSaveable { mutableStateOf("READY") }
    var confirmReset by remember { mutableStateOf(false) }
    var gateActive by rememberSaveable { mutableStateOf(false) }
    var prepared by rememberSaveable { mutableStateOf(false) }
    var returnStep by rememberSaveable { mutableStateOf<String?>(null) }
    var gatePassed by rememberSaveable { mutableStateOf(false) }
    // 临时 Root 的重启门禁：同一次开机失败过就不再启动执行组件，等用户真的重启。
    var rootRebootGate by rememberSaveable { mutableStateOf(false) }
    var sidebarCollapsed by rememberSaveable { mutableStateOf(false) }
    val guideReveal = remember { Animatable(0f) }
    val guideClipPath = remember { Path() }
    val guideEntryProgress = remember { guideReveal.asState() }
    var guideTransitioning by remember { mutableStateOf(false) }
    var guideOrigin by remember { mutableStateOf(Offset.Zero) }
    var guideDark by rememberSaveable { mutableStateOf(dark) }
    var revealFromHome by remember { mutableStateOf(false) }
    var pendingGuardStart by rememberSaveable { mutableStateOf(false) }
    var guideJob by remember { mutableStateOf<Job?>(null) }
    var guideTopLeft by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val exportLogs = rememberJournalExporter()
    var unsupportedOrigin by remember { mutableStateOf(Offset.Zero) }
    var unsupportedDialog by remember { mutableIntStateOf(0) }
    var homeRebootPending by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(false) }
    var recovery by remember { mutableStateOf<PendingRecovery?>(null) }
    var unknownCheckpoint by remember { mutableStateOf(false) }
    var logEntries by remember { mutableStateOf(emptyList<WorkflowLogEntry>()) }
    val guardStatus by WorkflowGuard.status.collectAsState()
    var startingTask by remember { mutableStateOf(false) }
    val flow = Flow.entries.firstOrNull { it.name == flowName } ?: Flow.PREPARE1
    val page = Page.entries.firstOrNull { it.name == pageName } ?: Page.OVERVIEW
    var detailName by rememberSaveable { mutableStateOf<String?>(null) }
    val detail = detailName?.let { name -> Page.entries.firstOrNull { it.name == name } }
    val creditsTransition = remember { CreditsTransition(detail == Page.CREDITS) }
    val order = journeySteps(flow, gates.singleStage, gates.kpmEnabled)
    val currentStep = order.getOrNull(progress)
    val requestStepStorage = rememberWorkspacePermissionRequest { granted ->
        if (stepState == "WAIT_STORAGE") {
            operationMessage = if (granted) "已获得文件访问权限，继续当前步骤。" else "未获得文件访问权限，可以在此步骤重试。"
            stepState = if (granted) "RUNNING" else "FAILED"
            JournalQueue.enqueue(context) { it.append(if (granted) "已取得文件访问权限" else "用户未授予文件访问权限", "STORAGE") }
        }
    }
    val view = LocalView.current
    val currentDark = if (flow == Flow.HOME) dark else guideDark
    LaunchedEffect(view, currentDark) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val barColor = if (currentDark) android.graphics.Color.rgb(17, 18, 17) else android.graphics.Color.rgb(243, 243, 241)
            if (window.statusBarColor != barColor) window.statusBarColor = barColor
            if (window.navigationBarColor != barColor) window.navigationBarColor = barColor
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(if (currentDark) 0 else bars, bars)
            } else {
                    view.systemUiVisibility = if (currentDark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            }
        }
    }
    LaunchedEffect(context) {
        // 第一阶段写完 + 设备确实重启过：确认重启后仍落在写入槽，再进入第二阶段。
        val stageTwoDue = withContext(Dispatchers.IO) { StageProgress.stageTwoDue(context) }
        if (stageTwoDue) {
            val running = withContext(Dispatchers.IO) { readRunningSlot() }
            val writtenStageOneSlot = StageProgress.stageOneSlot(context)
            if (running.slot == null || writtenStageOneSlot == null || running.slot != writtenStageOneSlot) {
                // 写入槽或当前槽未知、或检测到切槽回退：不消费阶段一标记、不误入第二阶段，保留现场供用户核对。
                flowName = Flow.RESTART1.name
                pageName = Page.OVERVIEW.name
                taskSlotName = writtenStageOneSlot?.label.orEmpty()
                manager = supportedManager(
                    StageProgress.stageOneManager(context)
                        ?: JournalQueue.snapshot(context)?.manager
                        ?: manager
                )
                progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; stageTwoRootOk = false; returnStep = null
                operationMessage = if (running.slot != null && writtenStageOneSlot != null) {
                    "检测到设备已重启，但当前运行槽(${running.slot.label})与第一阶段写入槽(${writtenStageOneSlot.label})不一致，可能触发了自动切槽回退，已暂停进入第二阶段。"
                } else {
                    "未能确认写入槽与当前运行槽的一致性，暂未进入第二阶段，请核对后重试或重新开始。"
                }
                infoNotice = operationMessage
                initialized = true
                return@LaunchedEffect
            }
            // 第二阶段的写入仍要认"这组镜像属于哪次任务"，所以先把旧检查点里的任务标识搬过来。
            val carried = JournalQueue.snapshot(context)
            JournalQueue.enqueue(context) { it.finish("第一阶段已完成并重启，切换到第二阶段。") }
            StageProgress.consumeStageOne(context)
            gates.singleStage = false
            gates.fastTrackNote = ""
            flowName = Flow.PREPARE2.name
            pageName = Page.OVERVIEW.name
            taskSlotName = writtenStageOneSlot?.label
                ?: carried?.runningSlot?.takeIf { BootSlot.parse(it) != null }?.let { BootSlot.parse(it)!!.label }
                ?: running.slot.label
            gates.backupAttempt = carried?.backupAttemptId.orEmpty()
            version = carried?.version?.takeIf { it.isNotBlank() && it != "未检测到" }
                ?: deviceInfo.zuxosVersion ?: version
            manager = supportedManager(StageProgress.stageOneManager(context) ?: carried?.manager ?: manager)
            progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; stageTwoRootOk = false; returnStep = null
            operationMessage = ""
            initialized = true
            infoNotice = "已检测到第一阶段完成并重启过，直接进入第二阶段。"
            return@LaunchedEffect
        }
        // 固化镜像（单阶段直通或第二阶段）已写完并重启过：确认当前槽可读且未回退切槽后，再进入最终结果页。
        if (StageProgress.stageTwoComplete(context)) {
            val running = withContext(Dispatchers.IO) { readRunningSlot() }
            val savedSnap = JournalQueue.snapshot(context)
            manager = supportedManager(
                StageProgress.stageTwoManager(context)
                    ?: savedSnap?.manager
                    ?: manager
            )
            gates.kpmDecision = KpmDecision.parse(savedSnap?.kpmDecision)
            gates.singleStage = BuildRoutePolicy.isSingleStageAllowed(
                StageProgress.isStageTwoSingleStage(context),
                deviceInfo.zuxosVersion,
                Build.VERSION.RELEASE,
            )
            val writtenSlot = StageProgress.stageTwoSlot(context)
            if (running.slot == null || writtenSlot == null || running.slot != writtenSlot) {
                // 写入槽或当前槽未知、或检测到回退到另一槽：保留完成标记与证据，不误判为已完成。
                flowName = Flow.RESTART2.name
                pageName = Page.OVERVIEW.name
                taskSlotName = writtenSlot?.label ?: running.slot?.label.orEmpty()
                progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; stageTwoRootOk = false; returnStep = null
                operationMessage = if (running.slot != null && writtenSlot != null) {
                    "检测到设备已重启，但当前运行槽(${running.slot.label})与写入槽(${writtenSlot.label})不一致，可能触发了自动切槽回退；已保留记录，未标记为固化完成。"
                } else {
                    "未能确认写入槽与当前运行槽的一致性，暂未标记任务完成，请稍后重试打开应用核对。"
                }
                infoNotice = operationMessage
                initialized = true
                return@LaunchedEffect
            }
            taskSlotName = running.slot.label
            StageProgress.consumeStageTwo(context)
            JournalQueue.enqueue(context) {
                it.finish(if (gates.singleStage) "单阶段快速固化已完成并重启，任务结束。" else "第二阶段已完成并重启，任务结束。")
            }
            flowName = Flow.COMPLETE.name
            pageName = Page.OVERVIEW.name
            progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; stageTwoRootOk = false; returnStep = null
            operationMessage = ""
            initialized = true
            infoNotice = if (gates.singleStage) "已检测到单阶段快速固化完成并重启过，任务已跑完。" else "已检测到第二阶段完成并重启过，任务已跑完。"
            return@LaunchedEffect
        }
        // 固化镜像写完了但还没重启：回到最终重启页。
        if (StageProgress.stageTwoPending(context)) {
            val running = withContext(Dispatchers.IO) { readRunningSlot() }
            val savedSnap = JournalQueue.snapshot(context)
            taskSlotName = StageProgress.stageTwoSlot(context)?.label ?: running.slot?.label.orEmpty()
            manager = supportedManager(
                StageProgress.stageTwoManager(context)
                    ?: savedSnap?.manager
                    ?: manager
            )
            gates.kpmDecision = KpmDecision.parse(savedSnap?.kpmDecision)
            gates.singleStage = BuildRoutePolicy.isSingleStageAllowed(
                StageProgress.isStageTwoSingleStage(context),
                deviceInfo.zuxosVersion,
                Build.VERSION.RELEASE,
            )
            flowName = Flow.RESTART2.name
            pageName = Page.OVERVIEW.name
            progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; returnStep = null
            operationMessage = if (gates.singleStage) "单阶段直通镜像已写入，重启设备后 Root 才会常驻。" else "第二阶段已完成，重启设备后 Root 才会常驻。"
            initialized = true
            return@LaunchedEffect
        }
        // 第一阶段写完了但还没重启：回到重启页，别让用户以为进度丢了。
        if (StageProgress.stageOnePending(context)) {
            manager = supportedManager(
                StageProgress.stageOneManager(context)
                    ?: JournalQueue.snapshot(context)?.manager
                    ?: manager
            )
            gates.singleStage = false
            flowName = Flow.RESTART1.name
            pageName = Page.OVERVIEW.name
            progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; returnStep = null
            operationMessage = "第一阶段已完成，重启设备后会自动进入第二阶段。"
            initialized = true
            return@LaunchedEffect
        }
        val saved = JournalQueue.open(context, includeActiveInCurrentProcess = !restoredInstance)
        val staleHalfWrite = withContext(Dispatchers.IO) {
            runCatching { java.io.File(WorkspacePaths.root(), FinalWriteWorker.IN_PROGRESS_MARKER).isFile }.getOrDefault(false)
        }
        if (staleHalfWrite && !finalWriteRun.running) {
            infoNotice = "检测到上一次管理器镜像写入在完成前意外中断(可能只写入了部分分区，切勿立即重启设备！)。请先重新执行写入配齐 init_boot 与 vbmeta，或前往设置执行原厂恢复。"
        }
        if (saved != null) {
            val checkpoint = saved.checkpoint
            gates.singleStage = BuildRoutePolicy.isSingleStageAllowed(
                checkpoint.singleStage,
                deviceInfo.zuxosVersion,
                Build.VERSION.RELEASE,
            )
            flowName = (Flow.entries.firstOrNull { it.name == checkpoint.flowName && it != Flow.HOME && it != Flow.COMPLETE } ?: Flow.PREPARE1).name
            val restoredFlow = Flow.valueOf(flowName)
            manager = supportedManager(checkpoint.manager); version = checkpoint.version
            val parsedDecision = KpmDecision.parse(checkpoint.kpmDecision)
            gates.kpmDecision = if (
                parsedDecision == KpmDecision.UNDECIDED &&
                (checkpoint.stepKey == JourneyStep.PROCESS_IMAGE.name || checkpoint.stepKey == JourneyStep.WRITE_FINAL.name)
            ) {
                KpmDecision.SKIPPED
            } else {
                parsedDecision
            }
            progress = restoreStepIndex(restoredFlow, checkpoint.stepKey, checkpoint.step, gates.singleStage, gates.kpmEnabled)
            taskSlotName = checkpoint.runningSlot.orEmpty()
            gates.backupAttempt = checkpoint.backupAttemptId.orEmpty()
            gates.rootAttempt = checkpoint.rootAttemptId.orEmpty()
            gates.resignAttempt = checkpoint.resignAttemptId.orEmpty()
            gates.writeAttempt = checkpoint.writeAttemptId.orEmpty()
            gates.patchAttempt = checkpoint.patchAttemptId.orEmpty()
            gates.kpmPatchAttempt = checkpoint.kpmPatchAttemptId.orEmpty()
            gates.kpmResignAttempt = checkpoint.kpmResignAttemptId.orEmpty()
            gates.kpmModuleAttempt = checkpoint.kpmModuleAttemptId.orEmpty()
            gates.finalAttempt = checkpoint.finalAttemptId.orEmpty()
            gates.writeFinalAttempt = checkpoint.writeFinalAttemptId.orEmpty()
            operationMessage = if (BootSlot.parse(taskSlotName) == null) "旧检查点没有起始槽标签，请退出此任务后重新开始。" else "请确认设备状态后继续。"
            pageName = Page.OVERVIEW.name; stepState = "READY"; gateActive = false; gatePassed = false; prepared = false; stageTwoRootOk = false; returnStep = null
            val restoredStep = journeySteps(restoredFlow, gates.singleStage, gates.kpmEnabled).getOrNull(progress)
            if (restoredFlow == Flow.RUN1 && restoredStep == JourneyStep.EXPORT && backupRun.taskId == gates.backupAttempt && gates.backupAttempt.isNotBlank()) {
                stepState = if (backupRun.running) "RUNNING" else if (backupRun.succeeded) "DONE" else "READY"
                if (backupRun.succeeded) {
                    gates.singleStage = BuildRoutePolicy.isSingleStageAllowed(
                        backupRun.fastTrackAosp,
                        deviceInfo.zuxosVersion,
                        Build.VERSION.RELEASE,
                    )
                    gates.fastTrackNote = backupRun.trustSummary
                }
            }
            if (restoredFlow == Flow.RUN1 && restoredStep == JourneyStep.WRITE_FIRST && gates.writeAttempt.isNotBlank()) {
                if (writeRun.taskId == gates.writeAttempt) {
                    stepState = if (writeRun.running) "RUNNING" else if (writeRun.succeeded) "DONE" else "READY"
                } else {
                    // 检查点说在写，但进程里没有这一轮任务：结果未知，交回用户重跑，绝不自动续写。
                    stepState = "READY"
                    operationMessage = "上次写入的结果未能确认，请重新执行本步骤。"
                }
            }
            if (restoredStep == JourneyStep.WRITE_FINAL && gates.writeFinalAttempt.isNotBlank()) {
                if (finalWriteRun.taskId == gates.writeFinalAttempt) {
                    stepState = if (finalWriteRun.running) "RUNNING" else if (finalWriteRun.succeeded) "DONE" else "READY"
                } else {
                    val halfWrite = withContext(Dispatchers.IO) {
                        java.io.File(WorkspacePaths.root(), FinalWriteWorker.IN_PROGRESS_MARKER).isFile
                    }
                    stepState = "READY"
                    operationMessage = if (halfWrite) {
                        "检测到上次写入在完成前意外中断(可能只写入了部分分区，请勿现在重启设备！)。请立即重新执行本步骤完成配套写入，或前往设置执行原厂恢复。"
                    } else {
                        "上次写入的结果未能确认，请重新执行本步骤。"
                    }
                }
            }
            recovery = saved
        } else {
            if (Flow.entries.none { it.name == flowName }) { flowName = if (flowName.contains("2")) Flow.PREPARE2.name else Flow.PREPARE1.name; unknownCheckpoint = true }
            if (Page.entries.none { it.name == pageName }) pageName = Page.OVERVIEW.name
            manager = supportedManager(manager)
            val activeWorkerRunning = when (currentStep) {
                JourneyStep.EXPORT -> backupRun.running && backupRun.taskId == gates.backupAttempt
                JourneyStep.PREPARATION -> rootRun.running && rootRun.taskId == gates.rootAttempt
                JourneyStep.RESIGN_IMAGE -> resignRun.running && resignRun.taskId == gates.resignAttempt
                JourneyStep.WRITE_FIRST -> writeRun.running && writeRun.taskId == gates.writeAttempt
                JourneyStep.PREPARE_IMAGE -> patchRun.running && patchRun.taskId == gates.patchAttempt
                JourneyStep.KPM_PREPARE -> KpmPatchWorker.status.value.running && KpmPatchWorker.status.value.taskId == gates.kpmPatchAttempt
                JourneyStep.KPM_RESIGN -> KpmResignWorker.status.value.running && KpmResignWorker.status.value.taskId == gates.kpmResignAttempt
                JourneyStep.KPM_MODULE -> KpmModuleWorker.status.value.running && KpmModuleWorker.status.value.taskId == gates.kpmModuleAttempt
                JourneyStep.PROCESS_IMAGE -> finalRun.running && finalRun.taskId == gates.finalAttempt
                JourneyStep.WRITE_FINAL -> finalWriteRun.running && finalWriteRun.taskId == gates.writeFinalAttempt
                else -> false
            }
            val activeWorkerSucceeded = when (currentStep) {
                JourneyStep.EXPORT -> backupRun.succeeded && backupRun.taskId == gates.backupAttempt && gates.backupAttempt.isNotBlank()
                JourneyStep.PREPARATION -> rootRun.succeeded && rootRun.taskId == gates.rootAttempt && gates.rootAttempt.isNotBlank()
                JourneyStep.RESIGN_IMAGE -> resignRun.succeeded && resignRun.taskId == gates.resignAttempt && gates.resignAttempt.isNotBlank()
                JourneyStep.WRITE_FIRST -> writeRun.succeeded && writeRun.taskId == gates.writeAttempt && gates.writeAttempt.isNotBlank()
                JourneyStep.PREPARE_IMAGE -> patchRun.succeeded && patchRun.taskId == gates.patchAttempt && gates.patchAttempt.isNotBlank()
                JourneyStep.KPM_PREPARE -> KpmPatchWorker.status.value.succeeded && KpmPatchWorker.status.value.taskId == gates.kpmPatchAttempt && gates.kpmPatchAttempt.isNotBlank()
                JourneyStep.KPM_RESIGN -> KpmResignWorker.status.value.succeeded && KpmResignWorker.status.value.taskId == gates.kpmResignAttempt && gates.kpmResignAttempt.isNotBlank()
                JourneyStep.KPM_MODULE -> KpmModuleWorker.status.value.succeeded && KpmModuleWorker.status.value.taskId == gates.kpmModuleAttempt && gates.kpmModuleAttempt.isNotBlank()
                JourneyStep.PROCESS_IMAGE -> finalRun.succeeded && finalRun.taskId == gates.finalAttempt && gates.finalAttempt.isNotBlank()
                JourneyStep.WRITE_FINAL -> finalWriteRun.succeeded && finalWriteRun.taskId == gates.writeFinalAttempt && gates.writeFinalAttempt.isNotBlank()
                else -> false
            }
            if (stepState == "RUNNING" && activeWorkerSucceeded) {
                if (currentStep == JourneyStep.EXPORT) {
                    gates.singleStage = BuildRoutePolicy.isSingleStageAllowed(
                        backupRun.fastTrackAosp,
                        deviceInfo.zuxosVersion,
                        Build.VERSION.RELEASE,
                    )
                    gates.fastTrackNote = backupRun.trustSummary
                }
                if (currentStep == JourneyStep.PREPARATION) prepared = true
                stepState = "DONE"
            } else if ((stepState == "RUNNING" && !activeWorkerRunning) || (stepState == "WAIT_AUTH" && !gateActive)) {
                stepState = "READY"
            }
        }
        initialized = true
    }
    val liveCheckpoint = if (initialized && recovery == null && flow != Flow.HOME && flow != Flow.COMPLETE) {
        WorkflowCheckpoint(
            flowName, manager, version, progress, gateActive,
            taskSlotName.takeIf { it.isNotBlank() }, gates.backupAttempt.takeIf { it.isNotBlank() }, currentStep?.name,
            gates.rootAttempt.takeIf { it.isNotBlank() }, gates.resignAttempt.takeIf { it.isNotBlank() },
            gates.writeAttempt.takeIf { it.isNotBlank() }, gates.patchAttempt.takeIf { it.isNotBlank() },
            gates.finalAttempt.takeIf { it.isNotBlank() }, gates.writeFinalAttempt.takeIf { it.isNotBlank() },
            gates.singleStage,
            gates.kpmDecision.name,
            gates.kpmPatchAttempt.takeIf { it.isNotBlank() },
            gates.kpmResignAttempt.takeIf { it.isNotBlank() },
            gates.kpmModuleAttempt.takeIf { it.isNotBlank() },
        )
    } else null
    LaunchedEffect(liveCheckpoint) {
        if (liveCheckpoint != null) {
            JournalQueue.enqueue(context) { it.saveCheckpoint(liveCheckpoint, "流程检查点：${liveCheckpoint.flowName} · 步骤 ${liveCheckpoint.step + 1}") }
        }
    }
    LaunchedEffect(initialized, flow) {
        // Load the log preview off the navigation path, including when it's an intermediate tab.
        if (initialized && flow == Flow.HOME) logEntries = JournalQueue.entries(context).takeLast(30)
        if (initialized && flow == Flow.COMPLETE) {
            finalRootState = when (checkActualRoot()) {
                RootCheck.GRANTED -> "已获得(当前可用)"
                RootCheck.DENIED_OR_UNAVAILABLE -> "未检测到"
                RootCheck.TIMED_OUT -> "检测超时"
            }
            JournalQueue.enqueue(context) { it.append("任务结束，最终 Root 状态：" + finalRootState, "FINAL_STATE") }
        }
    }
    LaunchedEffect(guardStatus) {
        if (guardStatus == WorkflowGuardStatus.UNAVAILABLE) Toast.makeText(context, "后台服务启动受限；检查点仍会保存。", Toast.LENGTH_LONG).show()
    }
    fun startGuard() {
        WorkflowGuard.start(context)

    }
    fun advance(event: FlowEvent) {
        val nextFlow = transition(Flow.entries.firstOrNull { it.name == flowName } ?: Flow.PREPARE1, event, gates.singleStage)
        flowName = nextFlow.name
        if (event != FlowEvent.FINISH) pageName = Page.OVERVIEW.name
        if (nextFlow == Flow.RESTART1) {
            // 第一阶段镜像已写完：记下"等用户重启"。重启后再打开应用直接落在第二阶段。
            val selectedManager = supportedManager(manager)
            BootSlot.parse(taskSlotName)?.let { slot ->
                scope.launch {
                    withContext(Dispatchers.IO) { StageProgress.markStageOneBuilt(context, slot, selectedManager) }
                    JournalQueue.enqueue(context) { it.append("第一阶段镜像已写入，等待重启设备", "STAGE1") }
                }
            }
        }
        if (nextFlow == Flow.RESTART2) {
            // 固化镜像（单阶段直通或第二阶段）已写完：记下"等用户重启"，重启后打开应用直接看最终结果。
            val isSingle = gates.singleStage
            val slot = BootSlot.parse(taskSlotName)
            val selectedManager = supportedManager(manager)
            scope.launch {
                withContext(Dispatchers.IO) { StageProgress.markStageTwoBuilt(context, isSingle, slot, selectedManager) }
                JournalQueue.enqueue(context) {
                    it.append(if (isSingle) "单阶段固化镜像已写入，等待重启设备" else "第二阶段镜像已写入，等待重启设备", "STAGE2")
                }
            }
        }
        if (nextFlow == Flow.COMPLETE) {
            // 标记留到真正重启之后：没重启就再打开应用，仍会回到重启页提醒一次。
            val isSingle = gates.singleStage
            JournalQueue.enqueue(context) { it.finish(if (isSingle) "单阶段流程已完成。" else "两阶段流程已完成。") }
            WorkflowGuard.downgradeOrStop(context)
        }
    }
    fun reset() {
        if (flow != Flow.HOME) JournalQueue.enqueue(context) { it.finish("用户退出流程。") }
        pendingGuardStart = false
        FactoryBackupWorker.cancel()
        TempSessionWorker.cancel()
        ResignWorker.cancel()
        FactoryRestoreWorker.cancel()
        FirstWriteWorker.cancel()
        KsuPatchWorker.cancel()
        KpmPatchWorker.cancel()
        KpmResignWorker.cancel()
        KpmModuleWorker.cancel()
        FinalProductWorker.cancel()
        FinalWriteWorker.cancel()
        taskSlotName = ""; operationMessage = ""
        prepared = false; stageTwoRootOk = false; returnStep = null
        gates.clearAll()
        scope.launch { withContext(Dispatchers.IO) { StageProgress.clearAll(context) } }
        WorkflowGuard.downgradeOrStop(context)
        progress = 0; stepState = "READY"; gateActive = false; gatePassed = false; advance(FlowEvent.RESET)
    }
    fun rebootNow() {
        val stageOneRestart = flow == Flow.RESTART1
        val singleRestart = !stageOneRestart && gates.singleStage
        JournalQueue.enqueue(context) {
            val desc = when {
                stageOneRestart -> "用户在第一阶段完成后重启设备"
                singleRestart -> "用户在单阶段固化完成后重启设备"
                else -> "用户在第二阶段完成后重启设备"
            }
            it.append(desc, "RESTART")
        }
        scope.launch {
            val issued = withContext(Dispatchers.IO) { StageProgress.reboot() }
            if (!issued) {
                val hint = if (stageOneRestart) {
                    "系统没有允许直接重启。请手动重启设备，重启后再打开 DashRoot 会自动进入第二阶段。"
                } else {
                    "系统没有允许直接重启。请手动重启设备，重启后再打开 DashRoot 即可查看固化结果。"
                }
                Toast.makeText(context, hint, Toast.LENGTH_LONG).show()
            }
        }
    }
    fun transitionGuide(change: () -> Unit) {
        // 仅从主页进入流程时走全屏圆形扩散；流程内部的步骤/阶段切换完全交由 StepPage 接管，
        // 避免与纵向 Staggered 打架、也避免每次切页把底栏黑按钮锁成灰色闪一下。
        if (guideTransitioning) return
        val enteringFromHome = flow == Flow.HOME
        if (!enteringFromHome) {
            revealFromHome = false
            change()
            return
        }
        guideJob?.cancel()
        guideJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            guideReveal.snapTo(0f)
            revealFromHome = true
            guideDark = dark
            val animated = ValueAnimator.areAnimatorsEnabled()
            guideTransitioning = animated
            change()
            if (animated) {
                // 先让流程首帧完成组合与布局，再启动 780ms 电影感圆形光环扩散，消除首帧跳切感。
                withFrameNanos { }
                guideReveal.animateTo(1f, tween(WizardMotion.HomeRevealMillis, easing = WizardMotion.HomeRevealEasing))
                guideTransitioning = false
                revealFromHome = false
            }
        }
    }
    /**
     * 开始构建前先确认管理器状态：已安装且版本/签名与内置配套一致直接进入；
     * 未安装、版本不匹配、签名不同或 PR 测试版打开安装/兼容性引导弹窗；
     * 系统限制查询时不让流程卡住，只记一条日志。
     */
    fun continueFromSelect() {
        if (gates.checking) return
        gates.checking = true
        val selectedAtClick = supportedManager(manager)
        scope.launch {
            try {
                val spec = ManagerCatalog.findById(selectedAtClick) ?: ManagerCatalog.default
                val inspection = withContext(Dispatchers.IO) { inspectManager(context, spec) }
                // 查询期间若用户切换了管理器或离开了选择页，丢弃过期检查结果，防止用 A 的结果放行 B。
                if (flowName != Flow.SELECT.name || supportedManager(manager) != spec.legacyKey) return@launch
                when {
                    inspection.requiresGate -> gates.managerGate = true
                    else -> {
                        if (inspection.status == ManagerInstallStatus.QUERY_RESTRICTED) {
                            JournalQueue.enqueue(context) { it.append("系统限制了安装信息查询，跳过管理器安装检查", "MANAGER_CHECK") }
                        }
                        transitionGuide { advance(FlowEvent.NEXT) }
                    }
                }
            } finally { gates.checking = false }
        }
    }
    fun startStage() = transitionGuide {
        if (flow == Flow.PREPARE1) {
            gates.singleStage = BuildRoutePolicy.isVersionEligible(deviceInfo.zuxosVersion, Build.VERSION.RELEASE)
            gates.fastTrackNote = ""
        }
        gates.kpmDecision = KpmDecision.UNDECIDED
        gates.clearKpmAttempts()
        prepared = false; stageTwoRootOk = false; returnStep = null; operationMessage = ""
        progress = 0; stepState = "READY"; gateActive = false; gatePassed = false
        advance(FlowEvent.NEXT)
    }
    fun beginStep() {
        if (!guideTransitioning && (stepState == "READY" || stepState == "FAILED")) {
            if (currentStep == JourneyStep.KPM_PREPARE) {
                when (gates.kpmDecision) {
                    KpmDecision.UNDECIDED -> return
                    KpmDecision.SKIPPED -> {
                        // 跳过 KPM：不插入条件步骤，直接切到「处理管理器镜像」。
                        JournalQueue.enqueue(context) { it.append("用户选择跳过 KPM 支持，按常规流程继续。", "KPM_SKIP") }
                        transitionGuide {
                            val targetIdx = order.indexOf(JourneyStep.PROCESS_IMAGE)
                            if (targetIdx >= 0) {
                                progress = targetIdx
                                operationMessage = ""
                                stepState = "READY"
                            }
                        }
                        return
                    }
                    KpmDecision.ENABLED -> {
                        gates.kpmPatchAttempt = UUID.randomUUID().toString()
                        gates.kpmResignAttempt = ""
                        gates.kpmModuleAttempt = ""
                        gates.finalAttempt = ""
                        gates.writeFinalAttempt = ""
                    }
                }
            }
            // 获取临时 Root：底部按钮直接开跑内置方案，页面里不再有第二条岔路。
            if (currentStep == JourneyStep.PREPARATION) gates.rootAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.EXPORT && gatePassed) {
                gates.fastTrackNote = ""
                gates.backupAttempt = UUID.randomUUID().toString()
            }
            if (currentStep == JourneyStep.RESIGN_IMAGE) gates.resignAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.WRITE_FIRST) gates.writeAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.PREPARE_IMAGE) gates.patchAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.KPM_RESIGN) gates.kpmResignAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.KPM_MODULE) gates.kpmModuleAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.PROCESS_IMAGE) gates.finalAttempt = UUID.randomUUID().toString()
            if (currentStep == JourneyStep.WRITE_FINAL) gates.writeFinalAttempt = UUID.randomUUID().toString()
            operationMessage = "正在检查任务标签与设备状态…"
            val stageLabel = if (gates.singleStage && flow == Flow.RUN1) "单阶段" else "阶段 ${if (flow == Flow.RUN1) 1 else 2}"
            JournalQueue.enqueue(context) { it.append("用户开始$stageLabel · 步骤 ${progress + 1}。") }
            stepState = "RUNNING"
        }
    }
    fun nextStep() {
        if (stepState != "DONE") return
        transitionGuide {
            if (progress < order.lastIndex) {
                // 被"前置步骤"挡回来时（取 Root / 授权），下一步要回到原来那一步，而不是只前进一格。
                val destination = order.indexOfFirst { it.name == returnStep }
                progress = if (destination > progress) destination else progress + 1
                returnStep = null
                operationMessage = ""
                stepState = "READY"
            }
            else { stepState = "READY"; advance(FlowEvent.FINISH) }
        }
    }
    fun beginGuide(origin: Offset) {
        if (flow != Flow.HOME || guideTransitioning || startingTask) return
        startingTask = true
        gates.singleStage = BuildRoutePolicy.isVersionEligible(deviceInfo.zuxosVersion, Build.VERSION.RELEASE)
        gates.fastTrackNote = ""
        manager = ManagerCatalog.default.legacyKey
        guideOrigin = origin
        pendingGuardStart = true
        // 先把画面推进去：点击后立刻看到过渡动画，设备读取留在后台完成，避免点击后停顿。
        transitionGuide { advance(FlowEvent.NEXT) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { StageProgress.clearAll(context) }
                val running = withContext(Dispatchers.IO) { readRunningSlot() }
                deviceInfo = readDeviceFacts().copy(runningSlot = running.slot, slotDescription = running.description)
                gates.singleStage = BuildRoutePolicy.isVersionEligible(deviceInfo.zuxosVersion, Build.VERSION.RELEASE)
                if (!deviceInfo.matchesPlannedRange) {
                    taskNotice = "当前设备未通过适配检查。支持联想拯救者 Y700 四代(TB322FC)的 Android 15 全系正式版(ZUXOS 1.1.10.043 ~ 1.1.11.263)及 Android 16 全系正式版(ZUXOS 1.5.10.004 ~ 1.5.10.358)。您仍可查看设备信息和导出日志。"
                    return@launch
                }
                if (running.slot == null) { taskSlotName = ""; taskNotice = running.description; return@launch }
                taskSlotName = running.slot.label
                version = deviceInfo.zuxosVersion ?: "未检测到"
                val initial = WorkflowCheckpoint(Flow.SELECT.name, supportedManager(manager), version, 0, false, taskSlotName)
                JournalQueue.enqueue(context) { it.saveCheckpoint(initial, "开始任务：运行槽 $taskSlotName。") }
            } finally { startingTask = false }
        }
    }
    // 流程内系统返回键一律吞掉：既不能退回上一页，也不会把应用整个退出去。
    BackHandler(enabled = flow != Flow.HOME) { }
    BackHandler(enabled = flow == Flow.HOME && page != Page.OVERVIEW) { pageName = Page.OVERVIEW.name }
    BackHandler(enabled = flow == Flow.HOME && (detail != null || creditsTransition.displayed)) { detailName = null }
    LaunchedEffect(pendingGuardStart, guideTransitioning, flow, recovery) {
        // Draw the opening screen before starting a service or requesting notification access.
        if (pendingGuardStart && !guideTransitioning && flow != Flow.HOME && recovery == null) {
            pendingGuardStart = false
            startGuard()
        }
    }
    LaunchedEffect(initialized, flow, progress, stepState, confirmReset, gateActive, recovery) {
        if (initialized && recovery == null && !confirmReset && !gateActive && stepState == "RUNNING" && (flow == Flow.RUN1 || flow == Flow.RUN2)) {
            try {
                val running = withContext(Dispatchers.IO) { readRunningSlot() }
                deviceInfo = readDeviceFacts().copy(runningSlot = running.slot, slotDescription = running.description)
                val taggedSlot = BootSlot.parse(taskSlotName)
                slotPauseReason(taggedSlot, running.slot)?.let { throw IllegalStateException(it) }
                check(deviceInfo.matchesPlannedRange && deviceInfo.zuxosVersion == version) { "设备型号或系统版本与任务不一致，任务已暂停。" }
                val step = checkNotNull(currentStep)
                if (step == JourneyStep.EXPORT && backupRun.running && backupRun.taskId == gates.backupAttempt) return@LaunchedEffect
                if (step == JourneyStep.PREPARATION && rootRun.running && rootRun.taskId == gates.rootAttempt) return@LaunchedEffect
                if (step == JourneyStep.RESIGN_IMAGE && resignRun.running && resignRun.taskId == gates.resignAttempt) return@LaunchedEffect
                if (step == JourneyStep.WRITE_FIRST && writeRun.running && writeRun.taskId == gates.writeAttempt) return@LaunchedEffect
                if (step == JourneyStep.PREPARE_IMAGE && patchRun.running && patchRun.taskId == gates.patchAttempt) return@LaunchedEffect
                if (step == JourneyStep.KPM_PREPARE && KpmPatchWorker.status.value.running && KpmPatchWorker.status.value.taskId == gates.kpmPatchAttempt) return@LaunchedEffect
                if (step == JourneyStep.KPM_RESIGN && KpmResignWorker.status.value.running && KpmResignWorker.status.value.taskId == gates.kpmResignAttempt) return@LaunchedEffect
                if (step == JourneyStep.KPM_MODULE && KpmModuleWorker.status.value.running && KpmModuleWorker.status.value.taskId == gates.kpmModuleAttempt) return@LaunchedEffect
                if (step == JourneyStep.PROCESS_IMAGE && finalRun.running && finalRun.taskId == gates.finalAttempt) return@LaunchedEffect
                if (step == JourneyStep.WRITE_FINAL && finalWriteRun.running && finalWriteRun.taskId == gates.writeFinalAttempt) return@LaunchedEffect
                val power = readPower(context)
                if (step == JourneyStep.WRITE_FIRST || step == JourneyStep.WRITE_FINAL) power.modificationPause?.let { error(it) }
                val earlier = requiredEarlierStep(flow, step, prepared, gatePassed, gates.singleStage, gates.kpmEnabled)
                if (earlier != null) {
                    returnStep = step.name
                    progress = order.indexOf(earlier)
                    stepState = "READY"
                    operationMessage = "请在当前阶段重新确认环境和授权。"
                    return@LaunchedEffect
                }
                if (step.needsStorage && !WorkspacePaths.hasAccess(context)) {
                    stepState = "WAIT_STORAGE"
                    operationMessage = "等待系统文件访问授权。"
                    requestStepStorage()
                    return@LaunchedEffect
                }
                // 第二阶段没有授权页：这里静默验一次 su，没 root 就停下，不弹任何授权界面。
                if (flow == Flow.RUN2 && step != JourneyStep.PREPARATION && !stageTwoRootOk) {
                    if (checkActualRoot() != RootCheck.GRANTED) {
                        throw IllegalStateException("本阶段没有检测到可用的 Root 权限，请回到上一步重新获取临时 Root。")
                    }
                    stageTwoRootOk = true
                    JournalQueue.enqueue(context) { it.append("阶段 2 静默 Root 检测通过(未打断用户)", "ROOT_CHECK") }
                }
                when (step) {
                    JourneyStep.DEVICE -> {
                        withContext(Dispatchers.IO) { WorkspacePaths.prepare(context) }
                        operationMessage = "设备、版本、运行槽和工作目录已核对。电源：${power.label}。"
                        stepState = "DONE"
                    }
                    JourneyStep.PREPARATION -> {
                        // 同一次开机只赌一次：布局类失败（W1 未落地 / 被系统杀）之后必须先重启，
                        // 用系统开机计数验证用户真的重启过，再放行新的尝试。
                        val blocked = withContext(Dispatchers.IO) { RootAttemptEpoch.needsReboot(context) }
                        if (blocked) {
                            operationMessage = "本次开机已尝试过临时 Root 但未成功，请重启设备后再试。"
                            stepState = "FAILED"
                            rootRebootGate = true
                            JournalQueue.enqueue(context) {
                                it.append("临时 Root 重启门禁：同一次开机内不再重试", "ROOT_GATE")
                            }
                            return@LaunchedEffect
                        }
                        // 进程级任务，结果由下面的 rootRun 观察者落到本步骤状态上；系统版本决定用哪份内置 profile。
                        TempSessionWorker.start(
                            context,
                            gates.rootAttempt,
                            version,
                            ManagerCatalog.findById(manager) ?: ManagerCatalog.default,
                        )
                    }
                    JourneyStep.APP_GRANT -> {
                        operationMessage = "等待管理器授予 DashRoot 权限。"
                        stepState = "WAIT_AUTH"
                        gateActive = true
                    }
                    JourneyStep.EXPORT -> {
                        if (checkActualRoot() != RootCheck.GRANTED) {
                            gatePassed = false
                            returnStep = step.name
                            progress = order.indexOf(JourneyStep.APP_GRANT)
                            operationMessage = "本应用的授权已失效，可以重新请求。"
                            stepState = "READY"
                        } else {
                            FactoryBackupWorker.start(context, gates.backupAttempt, checkNotNull(taggedSlot), version)
                        }
                    }
                    JourneyStep.RESIGN_IMAGE -> {
                        // 只读 FactoryImage、产物写 ReSignedImage；由 ResignWorker 承担，结果落到本步骤状态。
                        ResignWorker.start(context, gates.resignAttempt, version)
                    }
                    JourneyStep.PREPARE_IMAGE -> {
                        // 只读 FactoryImage/init_boot.img，产物写 PatchedImage/init_boot.img。
                        KsuPatchWorker.start(
                            context,
                            gates.patchAttempt,
                            ManagerCatalog.findById(manager) ?: ManagerCatalog.default,
                        )
                    }
                    JourneyStep.KPM_PREPARE -> {
                        // 只读 FactoryImage/boot.img，产物写 PatchedImage/boot.img。
                        KpmPatchWorker.start(context, gates.kpmPatchAttempt)
                    }
                    JourneyStep.KPM_RESIGN -> {
                        // 链式重签 PatchedImage/boot.img → FinalProduct/boot.img，并做父子 CHAIN(boot) 验收。
                        KpmResignWorker.start(
                            context,
                            gates.kpmResignAttempt,
                            useFactoryVbmeta = gates.singleStage && flow == Flow.RUN1,
                            expectedPatchTaskId = gates.kpmPatchAttempt,
                        )
                    }
                    JourneyStep.KPM_MODULE -> {
                        // 通过所选管理器对应的 ksud 安装内置 KPatch-Next 模块。
                        KpmModuleWorker.start(
                            context,
                            gates.kpmModuleAttempt,
                            ManagerCatalog.findById(manager) ?: ManagerCatalog.default,
                        )
                    }
                    JourneyStep.PROCESS_IMAGE -> {
                        // 非链式重签：单阶段直通读 FactoryImage/vbmeta.img，两阶段读 ReSignedImage/vbmeta.img。
                        FinalProductWorker.start(
                            context,
                            gates.finalAttempt,
                            useFactoryVbmeta = gates.singleStage && flow == Flow.RUN1,
                            expectedManager = supportedManager(manager),
                            kpmEnabled = gates.kpmEnabled,
                            expectedKpmResignTaskId = gates.kpmResignAttempt,
                        )
                    }
                    JourneyStep.WRITE_FIRST -> {
                        check(gates.resignAttempt.isNotBlank()) { "缺少本轮重签任务标识，请先重新执行重签步骤。" }
                        val expected = ExportSlotTag(checkNotNull(taggedSlot), android.os.Build.FINGERPRINT, gates.backupAttempt)
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            ExportSlotTag.requireMatch(WorkspacePaths.root(), expected, readRunningSlot().slot)
                        }
                        // 整组写入 ReSignedImage → 当前运行槽；过程中的每条都进日志，结果由观察者落到本步骤状态。
                        FirstWriteWorker.start(
                            context,
                            gates.writeAttempt,
                            expectedResignTaskId = gates.resignAttempt,
                            manager = supportedManager(manager),
                        )
                    }
                    JourneyStep.WRITE_FINAL -> {
                        check(gates.finalAttempt.isNotBlank()) { "缺少本轮非链式重签任务标识，请先重新执行上一步。" }
                        val isSingleRoute = gates.singleStage && flow == Flow.RUN1
                        if (isSingleRoute) {
                            // 单阶段直通未经历重启：必须有本轮任务 id，绝不回退弱校验。
                            check(gates.backupAttempt.isNotBlank()) { "缺少本轮镜像提取任务标识，请重新提取镜像后再写入。" }
                            val expected = ExportSlotTag(checkNotNull(taggedSlot), android.os.Build.FINGERPRINT, gates.backupAttempt)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                ExportSlotTag.requireMatch(WorkspacePaths.root(), expected, readRunningSlot().slot)
                            }
                        } else {
                            // 第二阶段经过重启：若检查点带回了第一阶段提取任务 id 则一并核对；同时核对槽位与系统指纹。
                            val tag = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                ExportSlotTag.read(WorkspacePaths.root())
                            }
                            check(tag != null) { "缺少导出槽位标签，请回到第一阶段重新提取镜像。" }
                            check(tag.slot == taggedSlot && tag.fingerprint == android.os.Build.FINGERPRINT) {
                                "这组镜像不属于当前运行槽或本次系统版本，已停止。"
                            }
                            if (gates.backupAttempt.isNotBlank()) {
                                check(tag.attempt == gates.backupAttempt) { "导出槽位标签与本轮任务标识不一致，已停止。" }
                            }
                        }
                        FinalWriteWorker.start(
                            context,
                            gates.writeFinalAttempt,
                            expectedFinalTaskId = gates.finalAttempt,
                            expectedRoute = if (isSingleRoute) BuildRoute.SINGLE_STAGE_AOSP else BuildRoute.TWO_STAGE,
                            manager = supportedManager(manager),
                            kpmEnabled = gates.kpmEnabled,
                        )
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                operationMessage = failure.message ?: "设备检查失败，请重试。"
                JournalQueue.enqueue(context) { it.append(operationMessage, "PAUSED") }
                stepState = "FAILED"
            }
        }
    }
    LaunchedEffect(backupRun, gates.backupAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && flow == Flow.RUN1 && currentStep == JourneyStep.EXPORT && backupRun.taskId == gates.backupAttempt && gates.backupAttempt.isNotBlank()) {
            operationMessage = backupRun.message
            if (stepState == "RUNNING" && !backupRun.running) {
                if (backupRun.succeeded) {
                    val wasSingle = gates.singleStage
                    val verifiedSingle = BuildRoutePolicy.isSingleStageAllowed(
                        backupRun.fastTrackAosp,
                        deviceInfo.zuxosVersion,
                        Build.VERSION.RELEASE,
                    )
                    gates.singleStage = verifiedSingle
                    gates.fastTrackNote = backupRun.trustSummary
                    if (wasSingle && !verifiedSingle) {
                        infoNotice = "已提取原厂镜像，但检测到当前 vbmeta 未采用原厂 AOSP 签名，为保证安全已自动切换为标准两阶段流程。"
                    }
                    stepState = "DONE"
                } else {
                    gates.fastTrackNote = ""
                    stepState = "FAILED"
                }
            }
        }
    }
    LaunchedEffect(resignRun, gates.resignAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.RESIGN_IMAGE &&
            resignRun.taskId == gates.resignAttempt && gates.resignAttempt.isNotBlank()) {
            operationMessage = resignRun.message
            if (stepState == "RUNNING" && !resignRun.running) {
                stepState = if (resignRun.succeeded) "DONE" else "FAILED"
            }
        }
    }
    LaunchedEffect(finalWriteRun, gates.writeFinalAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.WRITE_FINAL &&
            finalWriteRun.taskId == gates.writeFinalAttempt && gates.writeFinalAttempt.isNotBlank()) {
            operationMessage = finalWriteRun.message
            if (stepState == "RUNNING" && !finalWriteRun.running) {
                stepState = if (finalWriteRun.succeeded) "DONE" else "FAILED"
            }
        }
    }
    LaunchedEffect(finalRun, gates.finalAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.PROCESS_IMAGE &&
            finalRun.taskId == gates.finalAttempt && gates.finalAttempt.isNotBlank()) {
            operationMessage = finalRun.message
            if (stepState == "RUNNING" && !finalRun.running) stepState = if (finalRun.succeeded) "DONE" else "FAILED"
        }
    }
    LaunchedEffect(patchRun, gates.patchAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.PREPARE_IMAGE &&
            patchRun.taskId == gates.patchAttempt && gates.patchAttempt.isNotBlank()) {
            operationMessage = patchRun.message
            if (stepState == "RUNNING" && !patchRun.running) stepState = if (patchRun.succeeded) "DONE" else "FAILED"
        }
    }
    LaunchedEffect(writeRun, gates.writeAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.WRITE_FIRST &&
            writeRun.taskId == gates.writeAttempt && gates.writeAttempt.isNotBlank()) {
            operationMessage = writeRun.message
            if (stepState == "RUNNING" && !writeRun.running) stepState = if (writeRun.succeeded) "DONE" else "FAILED"
        }
    }
    LaunchedEffect(rootRun, gates.rootAttempt, flow, progress, initialized, recovery) {
        if (initialized && recovery == null && currentStep == JourneyStep.PREPARATION &&
            rootRun.taskId == gates.rootAttempt && gates.rootAttempt.isNotBlank()) {
            operationMessage = rootRun.message
            if (stepState == "RUNNING" && !rootRun.running) {
                if (rootRun.succeeded) {
                    prepared = true
                    stepState = "DONE"
                    // 这里不再自动跳转任何界面：拿到临时 Root 后停在授权页，等用户自己点「跳转至KSU」。
                    JournalQueue.enqueue(context) {
                        val readyMsg = if (flow == Flow.RUN2) {
                            "临时 Root 已就绪，下一步将核验已有授权"
                        } else {
                            "临时 Root 已就绪，等待用户确认授权"
                        }
                        it.append(readyMsg, "ROOT")
                    }
                } else stepState = "FAILED"
            }
        }
    }
    LaunchedEffect(resumeCount, initialized, recovery) {
        // 只有真正在跑的阶段才需要核对槽位；重启页/结果页没有设备动作，不该被拦。
        if (initialized && recovery == null && (flow == Flow.RUN1 || flow == Flow.RUN2)) {
            val running = withContext(Dispatchers.IO) { readRunningSlot() }
            val reason = slotPauseReason(BootSlot.parse(taskSlotName), running.slot)
            if (reason != null) {
                FactoryBackupWorker.cancel()
                gateActive = false; gatePassed = false; prepared = false
                operationMessage = reason
                stepState = "FAILED"
                taskNotice = reason
            }
        }
    }
    KpmStepObserver(
        initialized = initialized,
        hasRecovery = recovery != null,
        currentStep = currentStep,
        stepState = stepState,
        gates = gates,
        onMessage = { operationMessage = it },
        onState = { stepState = it },
    )
    val homeRebootEnabled = initialized && recovery == null && !startingTask &&
        !restoreRun.running && !backupRun.running && !rootRun.running && !resignRun.running &&
        !writeRun.running && !patchRun.running && !gates.kpmRunning && !finalRun.running && !finalWriteRun.running
    val palette = animatedPalette(if (currentDark) Dark else Light)
    val materialColors = (if (currentDark) darkColorScheme() else lightColorScheme()).copy(
        primary = palette.ink, onPrimary = palette.inverse, surface = palette.card,
        onSurface = palette.ink, onSurfaceVariant = palette.sub, surfaceContainerHigh = palette.card,
    )
    CompositionLocalProvider(LocalPalette provides palette, LocalIndication provides NoRippleIndication, LocalRippleConfiguration provides null) {
        MaterialTheme(colorScheme = materialColors) {
            val inGuide = flow != Flow.HOME
            Surface(color = palette.bg, modifier = Modifier.fillMaxSize()) {
                BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
                    val wide = usesNavigationRail(maxWidth, maxHeight)
                    val renderPage: @Composable (Page) -> Unit = { selected ->
                        MainContent(
                            selected, dark, wide, logEntries, deviceInfo, exportLogs,
                            start = { origin ->
                                if (!homeRebootPending) {
                                    if (deviceInfo.matchesPlannedRange) beginGuide(origin)
                                    else { unsupportedOrigin = origin; unsupportedDialog = 1 }
                                }
                            },
                            onHomeLink = { link ->
                                when (link) {
                                    HomeLink.ABOUT -> openProjectPage(context)
                                    HomeLink.CREDITS -> if (detail == null && !creditsTransition.displayed) {
                                        creditsTransition.capture()
                                        detailName = Page.CREDITS.name
                                    }
                                    HomeLink.SUPPORT -> detailName = Page.SUPPORT.name
                                }
                            },
                            onOpenAbout = { detailName = Page.HELP.name },
                            onOpenSupport = { detailName = Page.SUPPORT.name },
                            setDark = onAppearanceChange,
                            reset = { confirmReset = true },
                            restoreSummary = restoreSummary,
                            restoreRunning = restoreRun.running,
                            onRestoreRequest = { if (!homeRebootPending) restoreConfirm = true },
                            rebootEnabled = homeRebootEnabled && page == Page.OVERVIEW,
                            onHomeReboot = { mode ->
                                if (homeRebootEnabled && !homeRebootPending) {
                                    homeRebootPending = true
                                    try {
                                        requestHomeReboot(mode)
                                    } finally {
                                        homeRebootPending = false
                                    }
                                } else false
                            },
                            creditsTransition = creditsTransition,
                            homeActive = !inGuide && detail == null && page == Page.OVERVIEW,
                        )
                    }
                    if (!inGuide || (guideTransitioning && revealFromHome)) {
                        if (detail == Page.SUPPORT && !inGuide) {
                            SupportDevScreen(
                                device = deviceInfo,
                                onBack = { detailName = null },
                            )
                        } else if (detail != null && detail != Page.CREDITS && !inGuide) {
                            DetailPage(
                                page = detail,
                                device = deviceInfo,
                                onBack = { detailName = null },
                                onOpenCredits = {
                                    creditsTransition.capture()
                                    detailName = Page.CREDITS.name
                                },
                            )
                        } else {
                            Box(
                                Modifier.fillMaxSize().graphicsLayer {
                                    if (inGuide && guideTransitioning && revealFromHome) {
                                        val t = guideReveal.value
                                        val recede = 1f - 0.055f * t
                                        scaleX = recede
                                        scaleY = recede
                                        alpha = (1f - 0.85f * t).coerceIn(0f, 1f)
                                    }
                                },
                            ) {
                                CreditsRoute(detail == Page.CREDITS && !inGuide, creditsTransition, onBack = { detailName = null }) {
                                    DashRootPageNavigation(
                                        selectedIndex = page.ordinal,
                                        onSelect = { pageName = Page.entries[it].name },
                                        dark = dark,
                                        rail = wide,
                                        railCollapsed = sidebarCollapsed,
                                        onToggleRail = { sidebarCollapsed = !sidebarCollapsed },
                                        railPageWidth = this@BoxWithConstraints.maxWidth - ExpandedRailWidth,
                                    ) { renderPage(Page.entries[it]) }
                                }
                            }
                        }
                    }
                    if (inGuide) {
                        Box(Modifier.fillMaxSize().navigationBarsPadding().onGloballyPositioned { guideTopLeft = it.boundsInRoot().topLeft }) {
                            CompositionLocalProvider(
                                LocalGuideEntryProgress provides if (guideTransitioning) guideEntryProgress else null
                            ) {
                                Box(Modifier.fillMaxSize().graphicsLayer {
                                    if (guideTransitioning && revealFromHome) {
                                        val t = guideReveal.value
                                        val s = 0.965f + 0.035f * t
                                        scaleX = s
                                        scaleY = s
                                    }
                                }.drawWithContent {
                                    if (!guideTransitioning || !revealFromHome) drawContent() else {
                                        val center = guideOrigin - guideTopLeft
                                        val farX = maxOf(center.x, size.width - center.x)
                                        val farY = maxOf(center.y, size.height - center.y)
                                        val t = guideReveal.value
                                        val radius = hypot(farX, farY) * t
                                        guideClipPath.reset()
                                        guideClipPath.addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius))
                                        clipPath(guideClipPath) {
                                            drawRect(palette.bg)
                                            this@drawWithContent.drawContent()
                                        }
                                        // 圆形扩散前沿双层光环：从「开始构建」按钮清晰向外铺开。
                                        val ringAlpha = ((1f - t) * 0.56f).coerceIn(0f, 0.56f)
                                        if (ringAlpha > 0.01f && radius > 2f) {
                                            drawCircle(
                                                color = palette.ink.copy(alpha = ringAlpha),
                                                radius = radius,
                                                center = center,
                                                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.4.dp.toPx()),
                                            )
                                            if (radius > 14.dp.toPx()) {
                                                drawCircle(
                                                    color = palette.ink.copy(alpha = ringAlpha * 0.35f),
                                                    radius = radius - 10.dp.toPx(),
                                                    center = center,
                                                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                                                )
                                            }
                                        }
                                    }
                                }) {
                                    BuildJourney(
                                        flow, deviceInfo, manager, progress, stepState,
                                        onManager = { manager = supportedManager(it) },
                                        onContinue = {
                                            if (flow == Flow.SELECT) continueFromSelect()
                                            else transitionGuide { advance(FlowEvent.NEXT) }
                                        },
                                        onStartStage = ::startStage,
                                        onPreviewStep = ::beginStep,
                                        onNextStep = ::nextStep,
                                        onExit = { confirmReset = true },
                                        onHome = ::reset,
                                        transitionActive = guideTransitioning && revealFromHome,
                                        operationMessage = operationMessage,
                                        taskSlot = taskSlotName,
                                        rootProgress = when (currentStep) {
                                            JourneyStep.PREPARATION -> rootRun.progress
                                            JourneyStep.RESIGN_IMAGE -> resignRun.progress
                                            JourneyStep.WRITE_FIRST -> writeRun.progress
                                            JourneyStep.PREPARE_IMAGE -> patchRun.progress
                                            JourneyStep.KPM_PREPARE, JourneyStep.KPM_RESIGN, JourneyStep.KPM_MODULE -> gates.kpmProgress
                                            JourneyStep.PROCESS_IMAGE -> finalRun.progress
                                            JourneyStep.WRITE_FINAL -> finalWriteRun.progress
                                            else -> 0f
                                        },
                                        onReboot = { gates.rebootConfirm = true },
                                        finalRootState = finalRootState,
                                        singleStage = gates.singleStage,
                                        kpmDecision = gates.kpmDecision,
                                        onKpmDecision = { decision ->
                                            if (currentStep == JourneyStep.KPM_PREPARE && stepState != "RUNNING") {
                                                val previous = gates.kpmDecision
                                                gates.kpmDecision = decision
                                                if (decision == KpmDecision.SKIPPED && previous == KpmDecision.ENABLED) {
                                                    KpmPatchWorker.cancel()
                                                    KpmResignWorker.cancel()
                                                    KpmModuleWorker.cancel()
                                                    gates.clearKpmAttempts()
                                                    gates.finalAttempt = ""
                                                    gates.writeFinalAttempt = ""
                                                    stepState = "READY"
                                                    operationMessage = ""
                                                    scope.launch(Dispatchers.IO) {
                                                        runCatching {
                                                            java.io.File(WorkspacePaths.root(), "${FinalProductWorker.OUT_DIR}/${KpmResignWorker.OUT_BOOT}").delete()
                                                        }
                                                    }
                                                } else if (decision == KpmDecision.ENABLED && previous != KpmDecision.ENABLED) {
                                                    stepState = "READY"
                                                    operationMessage = ""
                                                }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (!initialized) Box(Modifier.fillMaxSize().background(P.bg).clickable { }, contentAlignment = Alignment.Center) { CircularProgressIndicator(color = P.ink) }
                }
            }
            if (initialized && recovery == null && preparationSatisfied(flow, prepared, gates.singleStage) && gateActive && currentStep == JourneyStep.APP_GRANT && (flow == Flow.RUN1 || flow == Flow.RUN2)) {
                AuthorizationGate(manager, if (flow == Flow.RUN1) 1 else 2, guideDark,
                    onAuthorized = {
                        // Run in the dialog's effect so leaving this gate cancels the final check.
                        val reason = slotPauseReason(BootSlot.parse(taskSlotName), readRunningSlot().slot)
                        gatePassed = reason == null
                        gateActive = false
                        stepState = if (reason == null) "DONE" else "FAILED"
                        operationMessage = reason ?: "已确认 DashRoot 获得本阶段的 Root 授权。"
                    }, onExit = ::reset)
            }
            recovery?.let { pending ->
                AlertDialog(onDismissRequest = { }, modifier = Modifier.dialogEnter(), containerColor = P.card, titleContentColor = P.ink, textContentColor = P.sub,
                    title = { Text(if (pending.interrupted) "已恢复上次进度" else "返回上次进度") },
                    text = { Text(when {
                        pending.restartedDevice -> "系统开机计数已增加，设备已经重启。将从原检查点重新核对当前槽位和授权。"
                        pending.interrupted -> "上次流程未正常结束，已返回最近检查点。请确认后继续，授权检测不会自动执行。"
                        else -> "已返回最近检查点。请确认后继续，授权检测不会自动执行。"
                    }) },
                    dismissButton = { TextButton(onClick = { recovery = null; reset() }) { Text("退出流程", color = P.sub) } },
                    confirmButton = { TextButton(onClick = { recovery = null; startGuard() }) { Text("继续", color = P.ink) } })
            }
            taskNotice?.let { message ->
                AlertDialog(onDismissRequest = { taskNotice = null }, modifier = Modifier.dialogEnter(), title = { Text("任务已暂停") },
                    text = { Text(message) }, confirmButton = { TextButton(onClick = { taskNotice = null }) { Text("知道了") } })
            }
            infoNotice?.let { message ->
                AlertDialog(onDismissRequest = { infoNotice = null }, modifier = Modifier.dialogEnter(), containerColor = palette.card,
                    titleContentColor = palette.ink, textContentColor = palette.sub,
                    title = { Text("提示") }, text = { Text(message) },
                    confirmButton = { TextButton(onClick = { infoNotice = null }) { Text("知道了", color = palette.ink) } })
            }
            if (restoreConfirm) {
                AlertDialog(
                    onDismissRequest = { restoreConfirm = false },
                    modifier = Modifier.dialogEnter(),
                    containerColor = palette.card, titleContentColor = palette.ink, textContentColor = palette.sub,
                    title = { Text("恢复原厂镜像？") },
                    text = { Text("将把 TempFiles/FactoryImage 里的六个镜像写回当前运行槽的分区，并先把现有分区备份到 TempFiles/Backup。写入会覆盖分区内容，过程中不要断电或退出应用。") },
                    dismissButton = { TextButton(onClick = { restoreConfirm = false }) { Text("取消", color = palette.sub) } },
                    confirmButton = {
                        TextButton(onClick = {
                            restoreConfirm = false
                            startGuard()
                            FactoryRestoreWorker.start(context)
                        }) { Text("开始恢复", color = palette.ink) }
                    })
            }
            if (unknownCheckpoint) AlertDialog(onDismissRequest = { unknownCheckpoint = false }, modifier = Modifier.dialogEnter(), title = { Text("已返回安全步骤") }, text = { Text("上次保存的页面无法识别，已返回阶段准备页。") }, confirmButton = { TextButton(onClick = { unknownCheckpoint = false }) { Text("知道了") } })
            RebootConfirmDialog(
                visible = gates.rebootConfirm,
                stageOne = flow == Flow.RESTART1,
                singleStage = gates.singleStage,
                kpmEnabled = gates.kpmEnabled,
                onDismiss = { gates.rebootConfirm = false },
                onConfirm = { gates.rebootConfirm = false; rebootNow() },
            )
            if (rootRebootGate) {
                RootRebootGateDialog(
                    lastFailure = RootAttemptEpoch.lastFailureMessage(context),
                    onClose = { rootRebootGate = false },
                    onVerified = {
                        rootRebootGate = false
                        stepState = "READY"
                        operationMessage = "已确认重启，可以重新开始获取临时 Root。"
                    },
                )
            }
            if (gates.managerGate) {
                ManagerInstallGate(
                    dark = currentDark,
                    spec = ManagerCatalog.findById(manager) ?: ManagerCatalog.default,
                    onProceed = { gates.managerGate = false; transitionGuide { advance(FlowEvent.NEXT) } },
                    onDismiss = { gates.managerGate = false },
                )
            }
            if (confirmReset) {
                val fromSettings = flow == Flow.HOME
                AlertDialog(
                    onDismissRequest = { confirmReset = false },
                    modifier = Modifier.dialogEnter(),
                    containerColor = P.card,
                    titleContentColor = P.ink,
                    textContentColor = P.sub,
                    title = { Text(if (fromSettings) "重置流程状态？" else "退出当前流程？") },
                    text = {
                        Text(
                            if (fromSettings) "将清除残留的任务进度并停止仍在运行的后台操作，已保存的镜像与日志会保留。"
                            else "将结束当前任务并返回主页，正在进行的步骤会停止；已保存的镜像与日志会保留。"
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { confirmReset = false; reset() }) {
                            Text(if (fromSettings) "确认重置" else "退出并返回主页", color = P.ink)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { confirmReset = false }) {
                            Text(if (fromSettings) "取消" else "继续流程", color = P.sub)
                        }
                    },
                )
            }
            if (unsupportedDialog == 1) AlertDialog(onDismissRequest = { unsupportedDialog = 0 }, modifier = Modifier.dialogEnter(), title = { Text("设备兼容性未确认") },
                text = { Text("本工具支持联想拯救者 Y700 四代(TB322FC)的 Android 15 全系正式版(ZUXOS 1.1.10.043 ~ 1.1.11.263)及 Android 16 全系正式版(ZUXOS 1.5.10.004 ~ 1.5.10.358)。部分非正式版可能兼容，但尚未经过充分验证；当前设备兼容性未确认，请先核对设备型号、系统版本和内核构建串。\n\n您执意继续吗？") },
                dismissButton = { TextButton(onClick = { unsupportedDialog = 0 }) { Text("否") } },
                confirmButton = { TextButton(onClick = { unsupportedDialog = 2 }) { Text("是") } })
            if (unsupportedDialog == 2) AlertDialog(onDismissRequest = { unsupportedDialog = 0 }, modifier = Modifier.dialogEnter(), title = { Text("继续前请确认") },
                text = { Text("接下来的步骤将获取临时 Root、写入分区镜像并重启设备。授权检测会调用 su，请自行确认设备和授权风险。") },
                dismissButton = { TextButton(onClick = { unsupportedDialog = 0 }) { Text("否") } },
                confirmButton = { TextButton(onClick = { unsupportedDialog = 0; beginGuide(unsupportedOrigin) }) { Text("是，继续") } })
        }
    }
}

@Composable
private fun MainContent(
    page: Page,
    dark: Boolean,
    wide: Boolean,
    logEntries: List<WorkflowLogEntry>,
    device: DetectedDevice,
    exportLogs: () -> Unit,
    start: (Offset) -> Unit,
    onHomeLink: (HomeLink) -> Unit,
    setDark: (Boolean) -> Unit,
    reset: () -> Unit,
    restoreSummary: String,
    onRestoreRequest: () -> Unit,
    restoreRunning: Boolean = false,
    rebootEnabled: Boolean = true,
    onHomeReboot: suspend (HomeRebootMode) -> Boolean = { false },
    creditsTransition: CreditsTransition? = null,
    onOpenAbout: () -> Unit = {},
    onOpenSupport: () -> Unit = {},
    homeActive: Boolean = true,
) {
    if (page == Page.LOG) {
        Logs(logEntries, exportLogs, wide)
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1050.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 38.dp else 20.dp, vertical = if (wide) 24.dp else 18.dp)
        ) {
            when (page) {
                Page.OVERVIEW -> Home(device, start, onHomeLink, wide, rebootEnabled, onHomeReboot, creditsTransition, homeActive)
                Page.SETTINGS -> SettingsScreen(
                    dark = dark,
                    setDark = setDark,
                    reset = reset,
                    restoreSummary = restoreSummary,
                    restoreRunning = restoreRunning,
                    onRestoreRequest = onRestoreRequest,
                    onOpenAbout = onOpenAbout,
                    onOpenSupport = onOpenSupport,
                )
                Page.HELP, Page.CREDITS, Page.SUPPORT -> Unit
                Page.LOG -> Unit
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

/**
 * 主页公告位：版本更新说明、重大缺陷警告等。
 *
 * 没有公告时**完全不占位**（不预留空白），有公告时才插入这一条；
 * 以后要发公告，只要给 [notice] 传值即可。
 */
@Composable
private fun WarningBanner(notice: String? = null) {
    if (notice == null) return
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp)).background(Color(0xFF151615))
            .padding(horizontal = 17.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(10.dp))
        Text(notice, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
    }
}
@Composable private fun Heading(title: String, subtitle: String, detail: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = P.ink, fontSize = 30.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp, modifier = Modifier.weight(1f, fill = false))
        if (detail != null) { Spacer(Modifier.width(8.dp)); GuideInfo(detail, P == Dark, P.ink, P.card, P.sub) }
    }
    Spacer(Modifier.height(7.dp)); Text(subtitle, color = P.sub, fontSize = 14.sp, lineHeight = 22.sp)
}
@Composable private fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) { Column(modifier.clip(RoundedCornerShape(24.dp)).background(P.card).padding(22.dp), content = content) }
@Composable
private fun Primary(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "primary-btn-scale",
    )
    Box(
        modifier.heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (pressed) .84f else 1f
            }
            .clip(RoundedCornerShape(50)).background(P.ink)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable private fun Rule() { Spacer(Modifier.height(17.dp)); Box(Modifier.fillMaxWidth().height(1.dp).background(P.line)); Spacer(Modifier.height(17.dp)) }
@Composable private fun Meta(label: String, value: String) { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(label, color = P.sub, fontSize = 13.sp); Spacer(Modifier.width(14.dp)); Text(value, color = P.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End) } }

@Composable
private fun Home(
    device: DetectedDevice,
    start: (Offset) -> Unit,
    onLink: (HomeLink) -> Unit,
    wide: Boolean,
    rebootEnabled: Boolean,
    onHomeReboot: suspend (HomeRebootMode) -> Boolean,
    creditsTransition: CreditsTransition?,
    active: Boolean,
) {
    // 与左侧栏的品牌标题对齐：主标题整体下移一档。
    Spacer(Modifier.height(28.dp))
    Row(
        Modifier.fillMaxWidth().cascadeEnter(0, travelDp = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "DashRoot",
            modifier = Modifier.weight(1f).semantics { heading() },
            color = P.ink,
            fontSize = 42.sp,
            lineHeight = 49.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-1.4).sp,
        )
        HomePowerMenu(rebootEnabled, onHomeReboot)
    }
    Spacer(Modifier.height(10.dp))
    Text(
        "欢迎使用 DashRoot，确认无误后点击开始构建即可",
        modifier = Modifier.cascadeEnter(0, travelDp = 12.dp),
        color = P.sub,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    )
    WarningBanner()
    Spacer(Modifier.height(14.dp))
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (wide && maxWidth >= 720.dp) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Hero(Modifier.weight(1.18f).fillMaxHeight().cascadeEnter(1), device.matchesPlannedRange, active, start)
                Device(Modifier.weight(1f).fillMaxHeight().cascadeEnter(2), device)
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Hero(Modifier.fillMaxWidth().cascadeEnter(1), device.matchesPlannedRange, active, start)
                Device(Modifier.fillMaxWidth().cascadeEnter(2), device)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HomeLinkCard("致谢", "开源项目与贡献者", R.drawable.ic_credits_light, R.drawable.ic_credits_dark, creditsTransition, Modifier.cascadeEnter(3)) {
            onLink(HomeLink.CREDITS)
        }
        HomeLinkCard("了解 DashRoot", "在浏览器中打开项目主页", R.drawable.ic_info_light, R.drawable.ic_info_dark, null, Modifier.cascadeEnter(4)) { onLink(HomeLink.ABOUT) }
        HomeLinkCard("支持开发", "查看项目支持渠道", R.drawable.ic_support_light, R.drawable.ic_support_dark, null, Modifier.cascadeEnter(5)) { onLink(HomeLink.SUPPORT) }
    }
}

@Composable
private fun HomeLinkCard(
    title: String, summary: String, lightIcon: Int, darkIcon: Int, onClick: () -> Unit,
) = HomeLinkCard(title, summary, lightIcon, darkIcon, credits = null, modifier = Modifier, onClick = onClick)

@Composable
private fun HomeLinkCard(
    title: String, summary: String, lightIcon: Int, darkIcon: Int, credits: CreditsTransition?, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val dark = P.bg.red < 0.5f
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) .968f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "home-card-press",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 5f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "home-card-arrow",
    )
    val cardMotion = Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (credits != null) Modifier.onGloballyPositioned { credits.cardBounds = it.boundsInRoot() } else Modifier)
    val starMotion = if (credits != null) Modifier
        .onGloballyPositioned { credits.starBounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (credits.replacingSource) 0f else 1f } else Modifier
    val titleMotion = if (credits != null) Modifier
        .onGloballyPositioned { credits.titleBounds = it.boundsInRoot() }
        .graphicsLayer { alpha = if (credits.replacingSource) 0f else 1f } else Modifier
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = 66.dp)
            .then(cardMotion)
            .clip(shape).background(if (pressed) P.soft else P.card)
            .border(1.dp, P.line, shape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(if (dark) darkIcon else lightIcon, null, Modifier.size(21.dp).then(starMotion))
        }
        Column(Modifier.weight(1f)) {
            Text(title, titleMotion, color = P.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(summary, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
        AssetIcon(
            if (dark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null,
            Modifier.size(16.dp).graphicsLayer {
                alpha = if (pressed) 1f else .68f
                translationX = arrowNudge.dp.toPx()
            },
        )
    }
}

@Composable
private fun Hero(modifier: Modifier, supported: Boolean, active: Boolean, start: (Offset) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val animateAmbient = active && !reducedMotion
    val darkTheme = P.bg.red < 0.5f
    val statusIcon = when {
        supported && darkTheme -> R.drawable.ic_hero_status_match_black
        supported -> R.drawable.ic_hero_status_match_white
        darkTheme -> R.drawable.ic_hero_status_unavailable_black
        else -> R.drawable.ic_hero_status_unavailable_white
    }
    val orbitState = if (animateAmbient) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "hero-orbit")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(22_000, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "hero-orbit-deg",
        )
    } else null
    val pulseState = if (animateAmbient && supported) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "hero-pulse")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(2200, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "hero-pulse-wave",
        )
    } else null

    val inverseColor = P.inverse
    val shape = RoundedCornerShape(26.dp)
    Box(modifier.clip(shape).background(P.ink)) {
        // 精密工业感背景轨道：围绕右下角徽标缓慢运转的极简黑白同心弧，状态仅在绘制阶段读取，零重组开销。
        Canvas(Modifier.matchParentSize()) {
            val orbit = orbitState?.value ?: 0f
            val pivot = Offset(size.width - 36.dp.toPx(), size.height - 24.dp.toPx())
            val strokeThin = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx())
            val strokeArc = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 1.25.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
            val r1 = 84.dp.toPx()
            val r2 = 132.dp.toPx()
            val r3 = 186.dp.toPx()
            drawCircle(inverseColor.copy(alpha = 0.06f), radius = r1, center = pivot, style = strokeThin)
            drawCircle(inverseColor.copy(alpha = 0.045f), radius = r2, center = pivot, style = strokeThin)
            drawCircle(inverseColor.copy(alpha = 0.03f), radius = r3, center = pivot, style = strokeThin)
            drawArc(
                color = inverseColor.copy(alpha = 0.14f),
                startAngle = orbit,
                sweepAngle = 72f,
                useCenter = false,
                topLeft = Offset(pivot.x - r2, pivot.y - r2),
                size = androidx.compose.ui.geometry.Size(r2 * 2f, r2 * 2f),
                style = strokeArc,
            )
            drawArc(
                color = inverseColor.copy(alpha = 0.10f),
                startAngle = -orbit * 0.7f + 160f,
                sweepAngle = 54f,
                useCenter = false,
                topLeft = Offset(pivot.x - r3, pivot.y - r3),
                size = androidx.compose.ui.geometry.Size(r3 * 2f, r3 * 2f),
                style = strokeArc,
            )
        }
        AssetIcon(
            statusIcon,
            if (supported) "设备标识匹配" else "设备兼容性未确认",
            Modifier.align(Alignment.BottomEnd).offset(x = 20.dp, y = 26.dp).size(112.dp)
        )
        Column(Modifier.fillMaxWidth().padding(25.dp)) {
            Text("让复杂步骤\n变得清晰。", color = P.inverse, fontSize = 29.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text("以此处作为起点，构建属于您的 Root。", color = P.inverse.copy(alpha = .72f), fontSize = 13.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(12.dp))
            // 呼吸状态胶囊：一眼辨识设备是否已匹配。
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(P.inverse.copy(alpha = 0.12f))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Canvas(Modifier.size(10.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val pulse = pulseState?.value
                    if (supported && pulse != null) {
                        drawCircle(
                            color = inverseColor.copy(alpha = (1f - pulse) * 0.5f),
                            radius = 2.6.dp.toPx() + 3.dp.toPx() * pulse,
                            center = c,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )
                    }
                    drawCircle(color = inverseColor.copy(alpha = if (supported) 0.92f else 0.55f), radius = 2.8.dp.toPx(), center = c)
                }
                Text(
                    if (supported) "设备标识匹配" else "兼容性未确认",
                    color = P.inverse.copy(alpha = .86f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().padding(end = 67.dp), contentAlignment = Alignment.CenterStart) {
                HeroAction(supported, animateAmbient, start)
            }
        }
    }
}

@Composable
private fun HeroAction(supported: Boolean, animateAmbient: Boolean, start: (Offset) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "hero-cta-scale",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 5f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "hero-cta-arrow",
    )
    // 每 4.2 秒在按钮表面掠过一道极克制的单色流光，仅在绘制层读取，零重组开销。
    val sheenState = if (supported && animateAmbient) {
        val inf = androidx.compose.animation.core.rememberInfiniteTransition(label = "cta-sheen")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(4200, easing = LinearEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Restart,
            ),
            label = "cta-sheen-t",
        )
    } else null
    val sheenColor = P.ink.copy(alpha = 0.11f)
    val isDark = P.bg.red < 0.5f

    Row(
        Modifier.onGloballyPositioned { origin = it.boundsInRoot().center }
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (pressed) .88f else 1f
            }
            .clip(RoundedCornerShape(15.dp))
            .background(if (supported) P.inverse else Color(0xFF626562))
            .drawWithContent {
                drawContent()
                val sheen = sheenState?.value
                if (supported && sheen != null && sheen < 0.24f) {
                    val phase = sheen / 0.24f
                    val band = size.width * 0.45f
                    val x = -band + (size.width + band * 2f) * phase
                    drawRect(
                        brush = androidx.compose.ui.graphics.Brush.linearGradient(
                            colors = listOf(Color.Transparent, sheenColor, Color.Transparent),
                            start = Offset(x - band * 0.5f, 0f),
                            end = Offset(x + band * 0.5f, size.height),
                        ),
                    )
                }
            }
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                start(origin)
            }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            if (supported) "开始构建" else "暂不支持",
            modifier = Modifier.weight(1f, fill = false),
            color = if (supported) P.ink else Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Spacer(Modifier.width(8.dp))
        val icon = if (!supported) R.drawable.ic_prohibited_dark else if (isDark) R.drawable.ic_arrow_out_dark else R.drawable.ic_arrow_out_light
        AssetIcon(icon, null, Modifier.size(16.dp).graphicsLayer { translationX = arrowNudge.dp.toPx() })
    }
}
@Composable
private fun Device(modifier: Modifier, device: DetectedDevice) {
    val isDark = P.bg.red < 0.5f
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(22.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(43.dp).clip(RoundedCornerShape(14.dp)).background(P.soft), contentAlignment = Alignment.Center) {
                AssetIcon(if (isDark) R.drawable.ic_device_dark else R.drawable.ic_device_light, null, Modifier.size(25.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("当前设备", color = P.sub, fontSize = 11.sp)
                Text(device.name, color = P.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
            device.runningSlot?.let { slot ->
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(P.soft)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(P.ink))
                    Text("${slot.label} 槽", color = P.ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(14.dp))
        Meta("型号", device.model + (device.runningSlot?.let { " · ${it.label} 槽" } ?: " · 槽位待确认"))
        Spacer(Modifier.height(10.dp))
        Meta("系统", device.system)
        Spacer(Modifier.height(10.dp))
        Meta("内核", shortKernelRelease(device.kernelRelease))
        Spacer(Modifier.height(10.dp))
        Meta("设备状态", when (device.support) {
            DeviceSupport.IN_PLANNED_RANGE -> "标识匹配 · 支持范围内"
            DeviceSupport.OUTSIDE_PLANNED_RANGE -> "未通过适配检查"
            DeviceSupport.UNDETERMINED -> "未检测到"
        })
    }
}
@Composable private fun SectionTitle(title: String, aside: String = "") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text(title, color = P.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold); Text(aside, color = P.sub, fontSize = 11.sp) } }
@Composable
private fun Logs(entries: List<WorkflowLogEntry>, exportLogs: () -> Unit, wide: Boolean) {
    val recent = remember(entries) { entries.asReversed() }
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val topShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val bottomShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
    val sidePadding = if (wide) 38.dp else 20.dp
    val verticalPadding = if (wide) 30.dp else 24.dp
    Box(Modifier.fillMaxSize().padding(horizontal = sidePadding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 1050.dp).fillMaxSize(),
            contentPadding = PaddingValues(top = verticalPadding, bottom = verticalPadding + 38.dp)
        ) {
            item(key = "heading") {
                Heading("日志", "所有步骤的日志都写在 TempFiles/Log；导出是把该目录只读打包成 ZIP，不改动原件。")
                Spacer(Modifier.height(20.dp))
                Primary("导出日志", exportLogs)
                Spacer(Modifier.height(8.dp))
                Text("导出文件包含设备信息、事件时间和可能包含敏感信息的系统退出原因；分享前请检查。", color = P.sub, fontSize = 12.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(24.dp))
            }
            item(key = "card-header") {
                Column(Modifier.fillMaxWidth().background(P.card, topShape).padding(start = 22.dp, end = 22.dp, top = 22.dp)) {
                    SectionTitle("最近记录", "最近 30 条")
                    Spacer(Modifier.height(20.dp))
                    if (recent.isEmpty()) Text("还没有流程记录。", color = P.sub, fontSize = 14.sp)
                }
            }
            itemsIndexed(recent) { index, entry ->
                val isLast = index == recent.lastIndex
                val lineColor = P.line
                val dotColor = if (entry.kind == "INTERRUPTED" || entry.kind.contains("FAILED") || entry.kind == "PAUSED") P.ink else P.sub
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(P.card)
                        .cascadeEnter(index.coerceAtMost(6), key = entry.timestamp, travelDp = 12.dp)
                        .padding(horizontal = 22.dp)
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.Top,
                ) {
                    // 审计时间轴脊线：让日志页具备系统级精密时间线质感。
                    Box(Modifier.width(20.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                        if (!isLast) {
                            Box(
                                Modifier
                                    .padding(top = 14.dp)
                                    .width(1.5.dp)
                                    .fillMaxHeight()
                                    .background(lineColor)
                            )
                        }
                        Box(
                            Modifier
                                .padding(top = 5.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).padding(bottom = if (isLast) 4.dp else 18.dp)) {
                        Text(entry.message, color = P.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        if (entry.kind == "INTERRUPTED") {
                            val reason = if (entry.reasonCode == null) "系统未提供退出原因" else "系统原因码 ${entry.reasonCode}${entry.reasonDescription?.let { ": $it" } ?: ""}"
                            Text(reason, color = P.sub, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                formatter.format(Date(entry.timestamp)),
                                color = P.sub,
                                fontSize = 11.sp,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (entry.kind.isNotBlank()) {
                                Text(
                                    text = entry.kind,
                                    color = P.sub,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(P.soft)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            item(key = "card-footer") {
                Spacer(Modifier.fillMaxWidth().height(22.dp).background(P.card, bottomShape))
            }
        }
    }
}
/** 详情页：从主页卡片或设置进入的独立页面，不占底部页签。 */
@Composable
private fun DetailPage(
    page: Page,
    device: DetectedDevice,
    onBack: () -> Unit,
    onOpenCredits: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val enter = remember(page) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(page) {
        if (enter.value < 1f) enter.animateTo(1f, tween(300, easing = WizardMotion.EnterEasing))
    }
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().graphicsLayer {
            val t = enter.value
            alpha = t
            translationX = (1f - t) * 36.dp.toPx()
            val s = 0.96f + 0.04f * t
            scaleX = s
            scaleY = s
        }
    ) {
        val source = remember { MutableInteractionSource() }
        val backPressed by source.collectIsPressedAsState()
        val backScale by animateFloatAsState(
            targetValue = if (backPressed && !reducedMotion) 0.92f else 1f,
            animationSpec = WizardMotion.PressSpring,
            label = "detail-back-scale",
        )
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.heightIn(min = 48.dp)
                    .graphicsLayer { scaleX = backScale; scaleY = backScale; alpha = if (backPressed) .72f else 1f }
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssetIcon(if (isDark) R.drawable.ic_back_dark else R.drawable.ic_back_light, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("返回", color = P.ink, fontSize = 14.sp)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 980.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                when (page) {
                    Page.HELP -> AboutDashRootScreen(device = device, onOpenCredits = onOpenCredits)
                    else -> Unit
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "首页 · 手机", widthDp = 390, heightDp = 844, showBackground = true)
@Composable private fun PhoneHomePreview() { DashRootApp() }
@androidx.compose.ui.tooling.preview.Preview(name = "首页 · 平板横屏", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable private fun TabletHomePreview() { DashRootApp() }

/**
 * 整页预览（PhoneHomePreview / TabletHomePreview）在 layoutlib 里会因为权限探测拿到空的
 * PackageManager 而渲染白屏，所以另留一组"内容级"预览：只渲染主页内容 + 底栏，预览渲染器能出图，
 * 用来核对 Y700 竖屏（800dp 宽）的排版、深浅图标与底栏手势区避让。
 */
private val homePreviewDevice = DetectedDevice(
    "拯救者 Y700 四代", "TB322FC", "ZUXOS 1.5.10.259", "1.5.10.259",
    DeviceSupport.IN_PLANNED_RANGE, BootSlot.A, "当前运行槽 A",
    kernelRelease = "6.6.118-android15-8-g350f378eb496-ab14943902-4k",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContentPreview(dark: Boolean) {
    val palette = if (dark) Dark else Light
    CompositionLocalProvider(
        LocalPalette provides palette, LocalIndication provides NoRippleIndication, LocalRippleConfiguration provides null,
    ) {
        MaterialTheme {
            Column(Modifier.fillMaxSize().background(palette.bg)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    MainContent(Page.OVERVIEW, dark, false, emptyList(), homePreviewDevice, {}, {}, {}, {}, {}, "", {})
                }
                DashRootBottomNavigation(0, {}, dark) { 0f }
            }
        }
    }
}

@Composable
private fun KpmStepObserver(
    initialized: Boolean,
    hasRecovery: Boolean,
    currentStep: JourneyStep?,
    stepState: String,
    gates: FlowGates,
    onMessage: (String) -> Unit,
    onState: (String) -> Unit,
) {
    val patchRun by KpmPatchWorker.status.collectAsState()
    val resignRun by KpmResignWorker.status.collectAsState()
    val moduleRun by KpmModuleWorker.status.collectAsState()

    LaunchedEffect(patchRun.running, resignRun.running, moduleRun.running) {
        gates.kpmRunning = patchRun.running || resignRun.running || moduleRun.running
    }
    LaunchedEffect(patchRun, gates.kpmPatchAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_PREPARE &&
            patchRun.taskId == gates.kpmPatchAttempt && gates.kpmPatchAttempt.isNotBlank()
        ) {
            gates.kpmProgress = patchRun.progress
            onMessage(patchRun.message)
            if (stepState == "RUNNING" && !patchRun.running) {
                onState(if (patchRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
    LaunchedEffect(resignRun, gates.kpmResignAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_RESIGN &&
            resignRun.taskId == gates.kpmResignAttempt && gates.kpmResignAttempt.isNotBlank()
        ) {
            gates.kpmProgress = resignRun.progress
            onMessage(resignRun.message)
            if (stepState == "RUNNING" && !resignRun.running) {
                onState(if (resignRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
    LaunchedEffect(moduleRun, gates.kpmModuleAttempt, currentStep, initialized, hasRecovery) {
        if (initialized && !hasRecovery && currentStep == JourneyStep.KPM_MODULE &&
            moduleRun.taskId == gates.kpmModuleAttempt && gates.kpmModuleAttempt.isNotBlank()
        ) {
            gates.kpmProgress = moduleRun.progress
            onMessage(moduleRun.message)
            if (stepState == "RUNNING" && !moduleRun.running) {
                onState(if (moduleRun.succeeded) "DONE" else "FAILED")
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "主页内容 · Y700 竖屏", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable private fun HomeContentLightPreview() { HomeContentPreview(false) }

@androidx.compose.ui.tooling.preview.Preview(name = "主页内容 · Y700 竖屏 · 深色", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable private fun HomeContentDarkPreview() { HomeContentPreview(true) }
