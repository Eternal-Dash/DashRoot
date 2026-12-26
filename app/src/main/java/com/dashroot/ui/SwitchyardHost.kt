package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

private val morphEase = CubicBezierEasing(.77f, 0f, .175f, 1f)
private val lineEase = CubicBezierEasing(.42f, 0f, .20f, 1f)
internal fun segment(t: Float, start: Float, end: Float) = ((t - start) / (end - start)).coerceIn(0f, 1f)

private enum class Phase { ARRIVING, READY, CONFIRMING, RUNNING, DONE, ABORTING }

internal val LocalSchemeSwitchBridge = compositionLocalOf<SwitchyardClockState?> { null }

// Only discrete actions change composition. Time is read in layer, draw or placement blocks.
@Stable
internal class SwitchyardClockState(
    private val motionEnabled: () -> Boolean = { ValueAnimator.areAnimatorsEnabled() },
) {
    var timeMs by mutableFloatStateOf(760f)
        private set
    var exit by mutableFloatStateOf(0f)
        private set
    private var departingFrom = 0f
    private var leaving by mutableStateOf(false)
    val workbenchDepartP: Float get() = if (!leaving) enter(760f, 1540f) else {
        val remaining = 1f - exit
        departingFrom * remaining * remaining * kotlin.math.cos(exit * 4f)
    }
    val morph by derivedStateOf { morphEase.transform(segment(timeMs, 5050f, 5850f)) }
    val route by derivedStateOf { lineEase.transform(segment(timeMs, 2440f, 3880f)) }
    val track by derivedStateOf { lineEase.transform(segment(timeMs, 1820f, 2180f)) }
    val blade by derivedStateOf { morphEase.transform(segment(timeMs, 2300f, 2660f)) }
    private var parked by mutableFloatStateOf(-1f)
    val overall by derivedStateOf { if (parked >= 0f) parked else segment(timeMs, 6050f, 8850f) }

    fun parkAt(index: Int) {
        parked = SwitchyardGeometry.stops[index.coerceIn(0, SwitchyardGeometry.stops.lastIndex)]
    }

    suspend fun advanceTo(index: Int, durationMs: Float = 480f) {
        val origin = overall
        val stop = SwitchyardGeometry.stops[index.coerceIn(0, SwitchyardGeometry.stops.lastIndex)]
        frames(durationMs) { p ->
            parked = SwitchyardGeometry.lerp(origin, stop, morphEase.transform(p))
        }
        parked = stop
    }

    suspend fun review(index: Int) {
        val origin = overall
        val stop = SwitchyardGeometry.stops[index.coerceIn(0, SwitchyardGeometry.stops.lastIndex)]
        frames(300f) { parked = SwitchyardGeometry.lerp(origin, stop, WizardMotion.EnterEasing.transform(it)) }
        parked = stop
    }

    suspend fun abort() {
        parked = overall
        play(minOf(timeMs, 6000f), 4250f, 360f)
        parked = -1f
    }

    val confirm by derivedStateOf { segment(timeMs, 4720f, 5040f) }
    fun enter(start: Float, end: Float) = WizardMotion.EnterEasing.transform(segment(timeMs, start, end))
    fun arrival(index: Int): Float {
        val wake = SwitchyardGeometry.wake[index]
        return WizardMotion.EnterEasing.transform(segment(route, wake, minOf(1f, wake + .14f)))
    }

    private suspend fun frames(duration: Float, update: (Float) -> Unit) {
        if (!motionEnabled() || duration <= 0f) {
            update(1f)
            return
        }
        var previous = withFrameNanos { it }
        var elapsed = 0f
        while (elapsed < duration) {
            val now = withFrameNanos { it }
            elapsed = if (motionEnabled())
                minOf(duration, elapsed + ((now - previous) / 1_000_000f).coerceIn(0f, 32f))
            else duration
            previous = now
            update(elapsed / duration)
        }
    }

    suspend fun play(start: Float, end: Float, duration: Float = end - start, onFrame: () -> Unit = {}) {
        timeMs = start
        frames(duration) { p ->
            timeMs = SwitchyardGeometry.lerp(start, end, p)
            onFrame()
        }
    }

    suspend fun dismiss() {
        departingFrom = minOf(.28f, workbenchDepartP)
        leaving = true
        frames(320f) { exit = it }
    }
}

@Composable
internal fun SwitchyardHost(dark: Boolean, content: @Composable () -> Unit) {
    var request by remember { mutableStateOf<SwitchyardLaunchRequest?>(null) }
    val clock = remember(request) { if (request == null) null else SwitchyardClockState() }
    val launch: (SwitchyardLaunchRequest) -> Unit = remember { { if (request == null) request = it } }
    CompositionLocalProvider(
        LocalRequestSchemeSwitch provides launch,
        LocalSchemeSwitchActive provides (request != null),
        LocalSchemeSwitchBridge provides clock,
    ) {
        Box(Modifier.fillMaxSize()) {
            content()
            request?.let { current ->
                CompositionLocalProvider(
                    LocalPalette provides if (dark) Dark else Light,
                    LocalTextStyle provides LocalTextStyle.current.copy(lineHeight = TextUnit.Unspecified),
                ) {
                    SwitchyardOverlay(current, requireNotNull(clock), dark) { request = null }
                }
            }
        }
    }
}

@Composable
private fun SwitchyardOverlay(
    request: SwitchyardLaunchRequest,
    clock: SwitchyardClockState,
    dark: Boolean,
    dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val sessionId = remember(request) { "swap-${UUID.randomUUID().toString().take(12)}" }

    var phase by remember { mutableStateOf(Phase.ARRIVING) }
    var exec by remember { mutableStateOf(SwitchyardExecutionReducer.reset()) }
    var closing by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    // 跨步骤上下文数据
    var activeSlot by remember { mutableStateOf(request.env.slot) }
    var needsStorageGrant by remember { mutableStateOf(false) }
    var step2ApkFile by remember { mutableStateOf<File?>(null) }
    var step2VersionName by remember { mutableStateOf(request.target.versionShort) }
    var step2VersionCode by remember { mutableLongStateOf(request.target.versionCode ?: -1L) }
    var resolvedParentPartition by remember { mutableStateOf("") }
    var flashedSummary by remember { mutableStateOf("") }

    // 步骤 02 推送安装弹窗状态（严格遵循：未点「确认」唤起安装前「检查」不可点）
    var showInstallDialog by remember { mutableStateOf(false) }
    var installTriggeredInDialog by remember { mutableStateOf(false) }
    var installDialogBusy by remember { mutableStateOf(false) }
    var installDialogNotice by remember { mutableStateOf("") }

    // 重启收尾弹窗状态
    var showRebootConfirmDialog by remember { mutableStateOf(false) }
    var rebootBusy by remember { mutableStateOf(false) }
    var rebootNotice by remember { mutableStateOf("") }

    // 每步实测展示数据覆盖表
    val stepOverrides = remember { mutableStateMapOf<Int, SwitchyardStepOverride>() }
    val steps = remember(request) { SchemeSwitchRepository.buildSwitchyardSteps(request.env, request.target) }

    val requestStorageAccess = rememberWorkspacePermissionRequest { granted ->
        needsStorageGrant = !granted
        if (granted) {
            exec = exec.copy(stepStatus = SwapStepRunStatus.READY, stepError = null)
            stepOverrides[0] = SwitchyardStepOverride(
                description = "已获得存储访问权限，请点击右侧按钮继续环境核验并建立 SwapFile。",
                metric2Value = "存储权限已就绪",
            )
        } else {
            stepOverrides[0] = SwitchyardStepOverride(
                description = "尚未授予所有文件访问权限，请授予后重试。",
            )
        }
    }

    val apkInstallLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installDialogBusy = false
        installDialogNotice = "已从系统安装界面返回，请点击左侧「检查」核验 ${request.target.spec.displayName} 安装状态。"
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installDialogBusy = false
        installDialogNotice = if (context.packageManager.canRequestPackageInstalls()) {
            "已开启安装未知应用权限，请再次点击「确认」唤起系统安装器。"
        } else {
            "尚未开启「允许安装未知应用」权限，请开启后再点击「确认」。"
        }
    }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    val done = phase == Phase.DONE
    val executing = phase == Phase.CONFIRMING || phase == Phase.RUNNING
    val index = exec.stepIndex

    val current = remember(index, exec.stepStatus, exec.stepError, exec.progressMessage, stepOverrides[index]) {
        val base = steps[index]
        val ov = stepOverrides[index]
        val desc = when (exec.stepStatus) {
            SwapStepRunStatus.RUNNING -> exec.progressMessage ?: "正在执行「${base.title}」…"
            SwapStepRunStatus.FAILED -> exec.stepError ?: ov?.description ?: "当前步骤执行未通过，请排查后重试。"
            else -> ov?.description ?: base.description
        }
        base.copy(
            description = desc,
            metric1Value = ov?.metric1Value ?: base.metric1Value,
            metric2Value = ov?.metric2Value ?: base.metric2Value,
            metric3Value = ov?.metric3Value ?: base.metric3Value,
        )
    }

    fun runStep(stepIdx: Int) {
        if (closing || activeJob?.isActive == true) return
        if (exec.stepIndex != stepIdx || !exec.canRunCurrentStep) return
        needsStorageGrant = false
        exec = SwitchyardExecutionReducer.beginStepRun(exec, "正在启动「${steps[stepIdx].title}」…")

        activeJob = scope.launch {
            try {
                when (stepIdx) {
                    0 -> {
                        val res = SwapWorkers.step1CheckAndPrepare(appContext, sessionId, request) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        stepOverrides[0] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        if (res.passed) {
                            activeSlot = res.slot
                            exec = SwitchyardExecutionReducer.onStepPassed(exec)
                        } else {
                            needsStorageGrant = res.needsStoragePermission
                            exec = SwitchyardExecutionReducer.onStepFailed(exec, res.detail)
                        }
                    }

                    1 -> {
                        val res = SwapWorkers.step2FetchAndAnalyzeManager(appContext, sessionId, request) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        step2ApkFile = res.apkFile
                        step2VersionName = res.targetVersionName
                        step2VersionCode = res.targetVersionCode
                        stepOverrides[1] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        if (res.alreadyInstalled) {
                            exec = SwitchyardExecutionReducer.onStepPassed(exec)
                        } else {
                            installTriggeredInDialog = false
                            installDialogBusy = false
                            installDialogNotice = ""
                            exec = SwitchyardExecutionReducer.onStepWaitingInstall(exec)
                            showInstallDialog = true
                        }
                    }

                    2 -> {
                        val slot = activeSlot ?: error("缺少活动槽位信息，请返回重新执行步骤 01。")
                        val res = SwapWorkers.step3ExtractAndAnalyzeTrust(appContext, sessionId, slot) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        resolvedParentPartition = res.parentPartition
                        stepOverrides[2] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        exec = SwitchyardExecutionReducer.onStepPassed(exec)
                    }

                    3 -> {
                        val res = SwapWorkers.step4OverwritePatch(appContext, sessionId, request) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        stepOverrides[3] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        exec = SwitchyardExecutionReducer.onStepPassed(exec)
                    }

                    4 -> {
                        val res = SwapWorkers.step5NonChainedResign(appContext, sessionId) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        resolvedParentPartition = res.parentPartition
                        stepOverrides[4] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        exec = SwitchyardExecutionReducer.onStepPassed(exec)
                    }

                    5 -> {
                        val slot = activeSlot ?: error("缺少活动槽位信息，无法执行写入。")
                        val res = SwapWorkers.step6FlashAndPrepareReboot(appContext, sessionId, slot, request) { msg ->
                            exec = SwitchyardExecutionReducer.onProgress(exec, msg)
                        }
                        resolvedParentPartition = res.parentPartition
                        flashedSummary = res.detail
                        stepOverrides[5] = SwitchyardStepOverride(
                            description = res.detail,
                            metric1Value = res.metric1Value,
                            metric2Value = res.metric2Value,
                            metric3Value = res.metric3Value,
                        )
                        exec = SwitchyardExecutionReducer.onStepPassed(exec)
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val msg = error.message ?: "步骤执行失败"
                stepOverrides[stepIdx] = (stepOverrides[stepIdx] ?: SwitchyardStepOverride()).copy(description = msg)
                exec = SwitchyardExecutionReducer.onStepFailed(exec, msg)
            }
        }
    }

    fun triggerPrimaryAction() {
        if (closing || phase == Phase.ABORTING || rebootBusy) return
        when (phase) {
            Phase.READY -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                phase = Phase.CONFIRMING
            }
            Phase.RUNNING -> {
                when {
                    needsStorageGrant && exec.stepIndex == 0 && exec.stepStatus == SwapStepRunStatus.FAILED -> {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        requestStorageAccess()
                    }
                    exec.canOpenInstallDialog -> {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showInstallDialog = true
                    }
                    exec.canRunCurrentStep -> {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        runStep(exec.stepIndex)
                    }
                    exec.canAdvance -> {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val (nextExec, nextIndex) = SwitchyardExecutionReducer.beginAdvance(exec)
                        exec = nextExec
                        if (nextExec.completed) {
                            phase = Phase.DONE
                        } else if (nextIndex != null) {
                            scope.launch {
                                try {
                                    clock.advanceTo(nextIndex, durationMs = 480f)
                                } finally {
                                    exec = SwitchyardExecutionReducer.finishTransition(exec)
                                }
                            }
                        }
                    }
                }
            }
            Phase.DONE -> {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                showRebootConfirmDialog = true
            }
            else -> Unit
        }
    }

    LaunchedEffect(phase, clock, closing) {
        if (closing) {
            clock.dismiss()
            dismiss()
            return@LaunchedEffect
        }
        when (phase) {
            Phase.ARRIVING -> {
                clock.play(760f, 4250f)
                phase = Phase.READY
            }
            Phase.CONFIRMING -> {
                clock.play(4720f, 6050f)
                clock.parkAt(0)
                stepOverrides.clear()
                exec = SwitchyardExecutionReducer.reset()
                phase = Phase.RUNNING
                runStep(0)
            }
            Phase.ABORTING -> {
                activeJob?.cancel()
                showInstallDialog = false
                clock.abort()
                stepOverrides.clear()
                exec = SwitchyardExecutionReducer.reset()
                phase = Phase.READY
            }
            else -> Unit
        }
    }

    fun back() {
        if (closing || phase == Phase.ABORTING || rebootBusy) return
        if (showInstallDialog) {
            showInstallDialog = false
            return
        }
        if (showRebootConfirmDialog) {
            showRebootConfirmDialog = false
            return
        }
        // 步骤 06 刷入分区过程中禁止中途退出
        if (phase == Phase.RUNNING && exec.stepIndex == 5 && exec.stepStatus == SwapStepRunStatus.RUNNING) return
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (executing) phase = Phase.ABORTING else closing = true
    }

    BackHandler { back() }

    val pair = "${request.env.activeSpec.displayName} → ${request.target.spec.displayName}"
    val bg = P.bg
    Box(
        Modifier
            .fillMaxSize()
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
            .graphicsLayer {
                alpha = 1f - clock.exit
                scaleX = 1f - .022f * clock.exit
                scaleY = scaleX
            }
            .drawBehind { drawRect(bg, alpha = clock.enter(860f, 1540f)) }
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            YardHeader(dark, clock, pair, phase, exec, current)
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val s = SwitchyardGeometry.viewport(maxWidth.value, maxHeight.value).scale
                val wide = s >= .51f && LocalDensity.current.fontScale <= 1.16f
                AnimatedContent(
                    targetState = done,
                    transitionSpec = {
                        if (!ValueAnimator.areAnimatorsEnabled()) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            (fadeIn(tween(300, delayMillis = 60, easing = WizardMotion.EnterEasing)) +
                                scaleIn(tween(320, delayMillis = 60, easing = WizardMotion.EnterEasing), initialScale = 0.95f)) togetherWith
                                (fadeOut(tween(180, easing = WizardMotion.ExitEasing)) +
                                    scaleOut(tween(180, easing = WizardMotion.ExitEasing), targetScale = 0.98f))
                        }
                    },
                    label = "swap-stage-or-restart",
                ) { isRestartPage ->
                    if (isRestartPage) {
                        SwapRestartPage(
                            request = request,
                            slot = activeSlot,
                            parentPartition = resolvedParentPartition.ifBlank { "vbmeta" },
                            targetVersion = step2VersionName,
                            notice = rebootNotice,
                            wide = wide,
                        )
                    } else if (wide) {
                        WideStage(clock, request, steps, current, exec, done, s)
                    } else {
                        CompactStage(clock, steps, current, exec, done, executing, request)
                    }
                }
            }
            YardFooter(
                clock = clock,
                phase = phase,
                exec = exec,
                current = current,
                needsStorageGrant = needsStorageGrant,
                rebootBusy = rebootBusy,
                back = ::back,
                primaryAction = ::triggerPrimaryAction,
            )
        }

        // 步骤 02：目标管理器推送安装弹窗（确认唤起安装 -> 返回后解锁检查）
        AnimatedVisibility(
            visible = showInstallDialog,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            SwapTargetInstallDialog(
                targetSpec = request.target.spec,
                targetVersion = step2VersionName,
                canCheck = installTriggeredInDialog,
                busy = installDialogBusy,
                notice = installDialogNotice,
                onConfirmInstall = {
                    val apk = step2ApkFile
                    if (apk == null || !apk.isFile) {
                        installDialogNotice = "未找到已验真的目标 APK，请关闭弹窗并重新执行步骤 02。"
                        return@SwapTargetInstallDialog
                    }
                    if (!context.packageManager.canRequestPackageInstalls()) {
                        installDialogBusy = true
                        installDialogNotice = "请先在系统设置中开启「允许安装未知应用」权限。"
                        try {
                            unknownSourcesLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                            )
                        } catch (_: Exception) {
                            installDialogBusy = false
                            installDialogNotice = "系统安装授权页不可用，请手动前往设置开启权限。"
                        }
                        return@SwapTargetInstallDialog
                    }
                    installDialogBusy = true
                    installDialogNotice = "正在校验安装包并唤起系统安装器…"
                    scope.launch {
                        val intentRes = ContinuityFlashWorker.prepareVerifiedApkIntent(
                            context = appContext,
                            spec = request.target.spec,
                            targetVersionCode = step2VersionCode,
                            apkFile = apk,
                        )
                        intentRes.onSuccess { intent ->
                            installTriggeredInDialog = true
                            try {
                                apkInstallLauncher.launch(intent)
                            } catch (err: Exception) {
                                installDialogBusy = false
                                installDialogNotice = "无法唤起系统安装器：${err.message ?: "未知异常"}"
                            }
                        }.onFailure { err ->
                            installDialogBusy = false
                            installDialogNotice = err.message ?: "安装包校验未通过，已拒绝安装。"
                        }
                    }
                },
                onCheckInstalled = {
                    if (!installTriggeredInDialog || installDialogBusy) return@SwapTargetInstallDialog
                    installDialogBusy = true
                    installDialogNotice = "正在复核已安装管理器包名、官方签名与版本…"
                    scope.launch {
                        val outcome = SwapWorkers.verifyTargetManagerInstalled(
                            context = appContext,
                            spec = request.target.spec,
                            targetVersionCode = step2VersionCode,
                        )
                        installDialogBusy = false
                        if (outcome.state == ContinuityApkInstallState.VERIFIED_INSTALLED) {
                            showInstallDialog = false
                            stepOverrides[1] = (stepOverrides[1] ?: SwitchyardStepOverride()).copy(
                                description = "${outcome.message} 请点击下方按钮进入步骤 03。",
                                metric3Value = "已安装并验真",
                            )
                            exec = SwitchyardExecutionReducer.onStepPassed(exec)
                        } else {
                            installDialogNotice = outcome.message
                        }
                    }
                },
                onDismiss = {
                    if (!installDialogBusy) showInstallDialog = false
                },
            )
        }

        // 重启确认弹窗
        AnimatedVisibility(
            visible = showRebootConfirmDialog,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            SwapRebootConfirmDialog(
                targetName = request.target.spec.displayName,
                slotLabel = activeSlot?.let { "${it.label} 槽" } ?: "当前活动槽",
                onDismiss = { showRebootConfirmDialog = false },
                onConfirmRestart = {
                    showRebootConfirmDialog = false
                    rebootBusy = true
                    rebootNotice = ""
                    scope.launch {
                        val issued = withContext(Dispatchers.IO) { StageProgress.reboot() }
                        rebootBusy = false
                        if (!issued) {
                            rebootNotice = "应用未能自动触发系统重启，请长按电源键手动重启设备，重启后打开 ${request.target.spec.displayName} 确认激活。"
                        }
                    }
                },
            )
        }
    }
}

private fun Modifier.chrome(clock: SwitchyardClockState, direction: Int) = graphicsLayer {
    val p = clock.enter(1520f, 2020f)
    alpha = p
    translationY = direction * 12.dp.toPx() * (1f - p)
}

@Composable
private fun YardHeader(
    dark: Boolean,
    clock: SwitchyardClockState,
    pair: String,
    phase: Phase,
    exec: SwitchyardExecutionSnapshot,
    current: SwitchyardStep,
) {
    val ink = P.ink
    val line = P.line
    val running = phase == Phase.RUNNING || phase == Phase.DONE
    val stageTag = when (phase) {
        Phase.DONE -> "待重启生效"
        Phase.RUNNING -> when (exec.stepStatus) {
            SwapStepRunStatus.FAILED -> "步骤受阻"
            SwapStepRunStatus.RUNNING -> "正在执行"
            SwapStepRunStatus.WAITING_INSTALL -> "等待安装"
            SwapStepRunStatus.PASSED -> "步骤已通过"
            SwapStepRunStatus.READY -> current.tag
        }
        else -> "准备阶段"
    }
    val rightText = if (phase == Phase.DONE) "刷入完成 · 重启生效" else if (running) "步骤 ${current.orderLabel} / 06" else pair
    val stops = SwitchyardGeometry.stops
    val normProgress = if (phase == Phase.DONE) {
        1f
    } else if (phase == Phase.RUNNING) {
        val ratio = ((clock.overall - stops.first()) / (stops.last() - stops.first())).coerceIn(0f, 1f)
        0.16f + 0.84f * ratio
    } else {
        0.14f
    }

    Column(
        Modifier.fillMaxWidth().chrome(clock, -1),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            Modifier.widthIn(max = 920.dp).fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AssetIcon(if (dark) R.drawable.ic_brand_dark else R.drawable.ic_brand_light, "DashRoot", Modifier.size(24.dp))
            Text("置换构建", color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .border(1.dp, line, CircleShape)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                LocalSwap(stageTag, alignment = Alignment.Center) { label ->
                    Text(label, color = P.sub, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            LocalSwap(rightText, alignment = Alignment.CenterEnd, verticalDrift = 4.dp) { text ->
                Text(
                    text = text,
                    color = P.sub,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Canvas(
            Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth()
                .height(2.5.dp)
                .clip(RoundedCornerShape(50)),
        ) {
            val cr = CornerRadius(size.height / 2f, size.height / 2f)
            drawRoundRect(line, size = size, cornerRadius = cr)
            val width = size.width * normProgress
            if (width > 0f) {
                drawRoundRect(ink, size = Size(width, size.height), cornerRadius = cr)
            }
        }
    }
}

@Composable
private fun WideStage(
    clock: SwitchyardClockState,
    request: SwitchyardLaunchRequest,
    steps: List<SwitchyardStep>,
    current: SwitchyardStep,
    exec: SwitchyardExecutionSnapshot,
    done: Boolean,
    s: Float,
) {
    Box(Modifier.size((1264 * s).dp, (760 * s).dp)) {
        PrepTracks(clock, request)
        Column(
            Modifier.fillMaxWidth().height((202 * s).dp).graphicsLayer {
                val p = clock.enter(1650f, 2120f)
                val out = WizardMotion.ExitEasing.transform(segment(clock.timeMs, 5050f, 5480f))
                alpha = p * (1f - out)
                translationY = (12 * (1f - p) - 16 * out).dp.toPx()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val env = request.env
            val target = request.target
            Text(
                "${env.activeSpec.displayName} ${env.activeVersionShort} → ${target.spec.displayName} ${target.versionShort} · 共 6 步",
                Modifier.background(P.line.copy(.62f), CircleShape).padding(horizontal = 11.dp, vertical = 3.dp),
                color = P.sub,
                fontSize = 11.sp,
                maxLines = 1,
            )
            Spacer(Modifier.height((10 * s).dp))
            Text(
                "准备开始置换构建",
                color = P.ink,
                fontSize = (36 * s).coerceIn(22f, 28f).sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-.6).sp,
            )
            Spacer(Modifier.height((7 * s).dp))
            Text(
                "按步骤在 TempFiles/SwapFile 中完成拉取、提取、覆写修补、非链式重签与分区刷入。",
                color = P.sub,
                fontSize = 12.sp,
                maxLines = 1,
            )
        }
        DispatchPanel(
            clock = clock,
            request = request,
            step = current,
            stepStatus = exec.stepStatus,
            done = done,
            s = s,
            modifier = Modifier.fillMaxWidth().offset(y = (150 * s).dp).height((560 * s).dp),
        )
        StationLayout(clock, steps, current.order - 1, exec.maxReachedIndex, done, s)
    }
}

@Composable
private fun StationLayout(
    clock: SwitchyardClockState,
    steps: List<SwitchyardStep>,
    index: Int,
    maxReachedIndex: Int,
    done: Boolean,
    s: Float,
) {
    val palette = P
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    Layout(
        content = {
            steps.forEachIndexed { i, step ->
                val active = i == index
                val past = done || i < index || (i <= maxReachedIndex && i < index)
                val initial = when (i) {
                    0, 1 -> if (palette == Dark) palette.soft else Color(0xFFECEDEB)
                    5 -> Color(0xFF181918)
                    else -> palette.card
                }
                val finalTarget = if (active) palette.ink else if (past) palette.soft else palette.card
                val finalColor by animateColorAsState(
                    targetValue = finalTarget,
                    animationSpec = if (reducedMotion) tween(0) else tween(280, easing = WizardMotion.EnterEasing),
                    label = "station-bg-$i",
                )
                Box(
                    Modifier
                        .graphicsLayer {
                            val p = clock.arrival(i)
                            alpha = p
                            translationX = (-16).dp.toPx() * (1f - p)
                        }
                        .clip(RoundedCornerShape((19 * s).dp))
                        .drawBehind {
                            drawRect(androidx.compose.ui.graphics.lerp(initial, finalColor, segment(clock.morph, .12f, .8f)))
                        }
                        .border(1.dp, palette.line.copy(alpha = .58f), RoundedCornerShape((19 * s).dp)),
                ) {
                    StationLabels(step, clock, s, i, active, past)
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val vp = SwitchyardGeometry.viewport(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val p = clock.morph
        val bounds = Array(6) { vp.map(SwitchyardGeometry.stationRect(it, p)) }
        val children = measurables.mapIndexed { i, m ->
            val r = bounds[i]
            m.measure(
                Constraints.fixed(
                    r.right.roundToInt() - r.left.roundToInt(),
                    r.bottom.roundToInt() - r.top.roundToInt(),
                ),
            )
        }
        layout(constraints.maxWidth, constraints.maxHeight) {
            children.forEachIndexed { i, child ->
                child.place(bounds[i].left.roundToInt(), bounds[i].top.roundToInt())
            }
        }
    }
}

@Composable
private fun StationLabels(
    step: SwitchyardStep,
    clock: SwitchyardClockState,
    s: Float,
    index: Int,
    active: Boolean,
    past: Boolean,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val prepInk = if (index == 5) Color.White else P.ink
    val execInk by animateColorAsState(
        targetValue = if (active) P.inverse else if (past) P.sub else P.ink,
        animationSpec = if (reducedMotion) tween(0) else tween(260, easing = WizardMotion.EnterEasing),
        label = "station-ink-$index",
    )
    val badgeFg by animateColorAsState(
        targetValue = if (active) P.ink else P.inverse,
        animationSpec = if (reducedMotion) tween(0) else tween(260, easing = WizardMotion.EnterEasing),
        label = "station-badge-fg-$index",
    )
    val badge = (36 * s).coerceIn(21f, 30f).dp
    Layout(
        modifier = Modifier.fillMaxSize(),
        content = {
            Row(
                Modifier
                    .graphicsLayer { alpha = 1f - segment(clock.morph, .03f, .35f) }
                    .padding(horizontal = (15 * s).dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy((12 * s).dp),
            ) {
                Text(
                    step.orderLabel,
                    Modifier.size(badge).background(prepInk, RoundedCornerShape(7.dp)).wrapContentSize(),
                    color = if (index == 5) Color(0xFF181918) else P.inverse,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            step.title,
                            color = prepInk,
                            fontSize = (16 * s).coerceIn(11.5f, 14f).sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            step.tag,
                            Modifier.background(prepInk.copy(.08f), CircleShape).padding(horizontal = 5.dp, vertical = 1.dp),
                            color = prepInk.copy(.72f),
                            fontSize = (13 * s).coerceIn(9f, 11f).sp,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        step.description,
                        color = prepInk.copy(.74f),
                        fontSize = (14 * s).coerceIn(10f, 12f).sp,
                        lineHeight = (18 * s).coerceIn(12.5f, 16f).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                Modifier
                    .graphicsLayer { alpha = segment(clock.morph, .22f, .68f) }
                    .clearAndSetSemantics { },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Text(
                    if (past && !active) "✓" else step.orderLabel,
                    Modifier.size((29 * s).coerceAtLeast(17f).dp).background(execInk, RoundedCornerShape(5.dp)).wrapContentSize(),
                    color = badgeFg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width((8 * s).dp))
                Text(
                    step.title,
                    color = execInk,
                    fontSize = (15 * s).coerceIn(10f, 12.5f).sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { children, constraints ->
        val r = SwitchyardGeometry.prep[index]
        val expanded = children[0].measure(Constraints.fixed((r.width * s).dp.roundToPx(), (110 * s).dp.roundToPx()))
        val compact = children[1].measure(Constraints.fixed((1204f / 6f * s).dp.roundToPx(), (66 * s).dp.roundToPx()))
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        layout(w, h) {
            expanded.placeWithLayer((w - expanded.width) / 2, (h - expanded.height) / 2) {
                scaleX = w.toFloat() / expanded.width
                scaleY = minOf(1f, h.toFloat() / expanded.height)
            }
            compact.place((w - compact.width) / 2, (h - compact.height) / 2)
        }
    }
}

@Composable
private fun CompactStage(
    clock: SwitchyardClockState,
    steps: List<SwitchyardStep>,
    current: SwitchyardStep,
    exec: SwitchyardExecutionSnapshot,
    done: Boolean,
    executing: Boolean,
    request: SwitchyardLaunchRequest,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val scroll = rememberScrollState()
    LaunchedEffect(executing, done, current.order) {
        if ((executing && current.order == 1) || done) scroll.animateScrollTo(0)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (executing) "置换构建 · 步骤 ${current.orderLabel} / 06" else "准备开始置换构建",
            Modifier.graphicsLayer { alpha = clock.enter(1650f, 2120f) },
            color = P.ink,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
        )
        DispatchPanel(
            clock = clock,
            request = request,
            step = current,
            stepStatus = exec.stepStatus,
            done = done,
            s = .58f,
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                    val panel = measurable.measure(constraints)
                    layout(panel.width, (panel.height * clock.morph).roundToInt()) { panel.place(0, 0) }
                }
                .height(312.dp),
        )
        steps.forEachIndexed { i, step ->
            val active = (executing || done) && current.order == step.order
            val bgColor by animateColorAsState(
                targetValue = if (active) P.ink else P.card,
                animationSpec = if (reducedMotion) tween(0) else tween(240, easing = WizardMotion.EnterEasing),
                label = "compact-step-bg-$i",
            )
            val fgColor by animateColorAsState(
                targetValue = if (active) P.inverse else P.ink,
                animationSpec = if (reducedMotion) tween(0) else tween(240, easing = WizardMotion.EnterEasing),
                label = "compact-step-fg-$i",
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val p = clock.arrival(i)
                        alpha = p
                        translationX = (-16).dp.toPx() * (1f - p)
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgColor)
                    .padding(14.dp),
            ) {
                Text("${step.orderLabel}  ${step.title}", color = fgColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(step.description, color = fgColor.copy(.76f), fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
private fun SwapRestartPage(
    request: SwitchyardLaunchRequest,
    slot: BootSlot?,
    parentPartition: String,
    targetVersion: String,
    notice: String,
    wide: Boolean,
) {
    val slotText = slot?.let { "${it.label} 槽" } ?: "当前活动槽"
    val maxW = if (wide) 760.dp else 560.dp
    Column(
        Modifier
            .widthIn(max = maxW)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 双环圆底对勾完成徽标（与创生构建、续态构建重启收尾页统一风格）
        Box(Modifier.size(88.dp), contentAlignment = Alignment.Center) {
            val ringColor = P.ink
            val checkColor = P.inverse
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    color = ringColor.copy(alpha = 0.14f),
                    radius = size.minDimension * 0.46f,
                    style = Stroke(width = 1.4.dp.toPx()),
                )
                drawCircle(
                    color = ringColor.copy(alpha = 0.08f),
                    radius = size.minDimension * 0.38f,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(ringColor),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(26.dp)) {
                    val path = Path().apply {
                        moveTo(size.width * 0.16f, size.height * 0.52f)
                        lineTo(size.width * 0.40f, size.height * 0.76f)
                        lineTo(size.width * 0.84f, size.height * 0.26f)
                    }
                    drawPath(
                        path = path,
                        color = checkColor,
                        style = Stroke(
                            width = 2.8.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
        Box(
            Modifier
                .clip(CircleShape)
                .background(P.ink)
                .padding(horizontal = 14.dp, vertical = 5.dp),
        ) {
            Text(
                "置换写入与回读校验完成",
                color = P.inverse,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = "请重启设备以切换至 ${request.target.spec.displayName}",
            color = P.ink,
            fontSize = if (wide) 28.sp else 23.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            letterSpacing = (-0.5).sp,
        )
        Text(
            text = "SwapFile/Product 中的最终产物已写入 $slotText 并通过全段 SHA-256 回读校验。重启后将由新方案接管，请在 ${request.target.spec.displayName} 中确认激活并按需授予 Root 权限。",
            color = P.sub,
            fontSize = 14.sp,
            lineHeight = 22.sp,
            textAlign = TextAlign.Center,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(22.dp))
                .padding(horizontal = 22.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SwapSummaryLine("置换路径", "${request.env.activeSpec.displayName} → ${request.target.spec.displayName} $targetVersion")
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
            SwapSummaryLine("刷入目标", "$slotText · init_boot + $parentPartition")
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
            SwapSummaryLine("工作产物", "TempFiles/SwapFile/Product · 已落盘写入报告")
        }
        if (notice.isNotBlank()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(notice, color = P.ink, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
    }
}

@Composable
private fun SwapSummaryLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = P.sub, fontSize = 13.sp)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = P.ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SwapTargetInstallDialog(
    targetSpec: ManagerSpec,
    targetVersion: String,
    canCheck: Boolean,
    busy: Boolean,
    notice: String,
    onConfirmInstall: () -> Unit,
    onCheckInstalled: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(24.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.ink)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    "步骤 02 · 推送安装目标管理器",
                    color = P.inverse,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "安装 ${targetSpec.displayName} $targetVersion",
                color = P.ink,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "已从官方渠道拉取并解包出 ${targetSpec.displayName} 所需的 ksud 与同源组件。请先点击右侧「确认」唤起系统安装器完成安装，返回后再点击左侧「检查」复核包名与官方签名。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "目标包名：${targetSpec.officialPackage}",
                    color = P.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = notice.ifBlank {
                        if (canCheck) "系统安装器已唤起，完成安装后点击左侧「检查」即可核验。"
                        else "未点击「确认」唤起安装前，「检查」按钮不可点击。"
                    },
                    color = P.sub,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ContinuityDialogButton(
                    label = "检查",
                    primary = canCheck,
                    enabled = canCheck && !busy,
                    onClick = onCheckInstalled,
                    modifier = Modifier.weight(if (canCheck) 1.1f else 1f),
                )
                ContinuityDialogButton(
                    label = when {
                        busy -> "处理中…"
                        canCheck -> "重新安装"
                        else -> "确认"
                    },
                    primary = !canCheck,
                    enabled = !busy,
                    onClick = onConfirmInstall,
                    modifier = Modifier.weight(if (canCheck) 1f else 1.1f),
                )
            }
        }
    }
}

@Composable
private fun SwapRebootConfirmDialog(
    targetName: String,
    slotLabel: String,
    onDismiss: () -> Unit,
    onConfirmRestart: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(24.dp),
        ) {
            Text("立即重启设备？", color = P.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text(
                "已将 $targetName 置换产物刷入 $slotLabel 并通过回读校验。重启后系统将载入新方案，请确认已保存其他应用中的未完成内容。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ContinuityDialogButton(
                    label = "取消",
                    primary = false,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                )
                ContinuityDialogButton(
                    label = "确认重启",
                    primary = true,
                    onClick = onConfirmRestart,
                    modifier = Modifier.weight(1.1f),
                )
            }
        }
    }
}

@Composable
private fun YardFooter(
    clock: SwitchyardClockState,
    phase: Phase,
    exec: SwitchyardExecutionSnapshot,
    current: SwitchyardStep,
    needsStorageGrant: Boolean,
    rebootBusy: Boolean,
    back: () -> Unit,
    primaryAction: () -> Unit,
) {
    val running = phase == Phase.RUNNING || phase == Phase.CONFIRMING
    val line = P.line
    val primaryLabel = when (phase) {
        Phase.READY, Phase.ARRIVING -> "开始置换"
        Phase.CONFIRMING -> "准备中…"
        Phase.RUNNING -> if (needsStorageGrant && exec.stepIndex == 0 && exec.stepStatus == SwapStepRunStatus.FAILED) {
            "授予存储权限"
        } else {
            exec.primaryButtonLabel
        }
        Phase.DONE -> if (rebootBusy) "正在重启…" else "重启设备"
        Phase.ABORTING -> "返回中…"
    }
    val primaryEnabled = when (phase) {
        Phase.READY -> true
        Phase.RUNNING -> !exec.isBusy && (exec.canRunCurrentStep || exec.canOpenInstallDialog || exec.canAdvance)
        Phase.DONE -> !rebootBusy
        else -> false
    }
    val backEnabled = phase != Phase.ABORTING && !rebootBusy &&
        !(phase == Phase.RUNNING && exec.stepIndex == 5 && exec.stepStatus == SwapStepRunStatus.RUNNING)

    val statusText = when (phase) {
        Phase.DONE -> "置换产物已刷入并回读通过 · 重启设备以生效"
        Phase.RUNNING -> when (exec.stepStatus) {
            SwapStepRunStatus.RUNNING -> "步骤 ${current.orderLabel} 正在执行，请勿中途退出…"
            SwapStepRunStatus.FAILED -> "步骤 ${current.orderLabel} 未通过 · 处理后可点击右侧重试"
            SwapStepRunStatus.WAITING_INSTALL -> "等待推送安装目标管理器并点击「检查」完成核验"
            SwapStepRunStatus.PASSED -> "步骤 ${current.orderLabel} 已通过 · 点击右侧进入下一步"
            SwapStepRunStatus.READY -> "步骤 ${current.orderLabel} · ${current.title} · 确认后点击右侧执行"
        }
        Phase.ABORTING -> "正在返回置换构建准备页"
        else -> "共 6 步真实置换流程 · 每步手动确认执行，绝不跳过安全核验"
    }

    Box(
        Modifier.fillMaxWidth().chrome(clock, 1),
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = 920.dp).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(line))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                FooterPill(
                    label = when {
                        phase == Phase.DONE -> "稍后重启"
                        running -> "中止"
                        else -> "退出"
                    },
                    primary = false,
                    enabled = backEnabled,
                    clock = clock,
                ) {
                    if (clock.timeMs >= 1520f) back()
                }
                Box(
                    Modifier.weight(1f).graphicsLayer { alpha = clock.enter(3850f, 4150f) },
                    contentAlignment = Alignment.Center,
                ) {
                    LocalSwap(statusText, alignment = Alignment.Center, verticalDrift = 4.dp) { tip ->
                        Text(
                            text = tip,
                            color = P.sub,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                FooterPill(
                    label = primaryLabel,
                    primary = true,
                    enabled = primaryEnabled,
                    clock = clock,
                    confirming = phase == Phase.CONFIRMING,
                    click = primaryAction,
                )
            }
        }
    }
}

@Composable
private fun FooterPill(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    clock: SwitchyardClockState,
    confirming: Boolean = false,
    click: () -> Unit,
) {
    val palette = P
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) .95f else 1f, WizardMotion.PressSpring, label = "yard-press")
    val darkIcon = if (primary) palette == Light else palette == Dark
    Row(
        Modifier
            .height(48.dp)
            .widthIn(min = 128.dp)
            .graphicsLayer {
                val p = if (confirming) clock.confirm else 0f
                scaleX = press * (1f - .055f * sin(PI * p).toFloat())
                scaleY = scaleX
                alpha = if (enabled || confirming && p < 1f) 1f else .52f
            }
            .drawBehind {
                if (confirming) {
                    val p = clock.confirm
                    if (p > 0f && p < 1f) {
                        val d = 11.dp.toPx() * p
                        drawRoundRect(
                            palette.ink.copy(alpha = .4f * (1f - p)),
                            Offset(-d, -d),
                            Size(size.width + 2 * d, size.height + 2 * d),
                            CornerRadius(size.height / 2f + d),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
            .clip(CircleShape)
            .background(if (primary) palette.ink else palette.card)
            .border(1.dp, if (primary) palette.ink else palette.line, CircleShape)
            .clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = click)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        if (!primary) AssetIcon(
            if (darkIcon) R.drawable.ic_back_dark else R.drawable.ic_back_light,
            null,
            Modifier.size(16.dp),
        )
        LocalSwap(label, alignment = Alignment.Center, verticalDrift = 4.dp) { text ->
            Text(
                text,
                color = if (primary) palette.inverse else palette.ink,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.5.sp,
                maxLines = 1,
            )
        }
        if (primary) AssetIcon(
            if (darkIcon) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null,
            Modifier.size(16.dp),
        )
    }
}
