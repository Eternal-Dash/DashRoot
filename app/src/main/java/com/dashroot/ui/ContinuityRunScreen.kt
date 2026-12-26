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
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class ContinuityModalKind {
    NONE,
    BL_UNLOCKED_REJECT,
    ROOT_REQUEST,
    GKI_REJECT,
    MANAGER_INSTALL,
}

private data class ContinuityStepSnapshot(
    val stepIndex: Int,
    val step: ContinuityStepId,
    val phase: ContinuityStepPhase,
    val progress: Float,
    val completedSubTasks: Int,
    val detail: String,
    val metaLeftValue: String,
    val metaRightValue: String,
)

/**
 * 续态构建「执行流程页面」+ 专属「重启收尾页」：
 * 严格遵循每步四态契约（READY → RUNNING → AWAITING_CONFIRM → DONE，异常独立 FAILED / BLOCKED），
 * 接入 6 步真实后端模块，绝不自动跳过用户确认。
 */
@Composable
internal fun ContinuityRunScreen(
    request: ContinuityLaunchRequest,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val steps = remember { ContinuityStepId.entries }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val scope = rememberCoroutineScope()
    val sessionId = remember(request) { "cont-${UUID.randomUUID().toString().take(12)}" }

    val headerEnter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val bodyEnter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    var headerHeightPx by remember { mutableFloatStateOf(160f) }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            headerEnter.snapTo(1f)
            bodyEnter.snapTo(1f)
            return@LaunchedEffect
        }
        launch {
            headerEnter.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 270f),
            )
        }
        launch {
            delay(85L)
            bodyEnter.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = WizardMotion.EnterEasing),
            )
        }
    }

    var currentIdx by remember { mutableIntStateOf(0) }
    var phase by remember { mutableStateOf(ContinuityStepPhase.READY) }
    var stepProgress by remember { mutableFloatStateOf(0f) }
    var completedSubTasks by remember { mutableIntStateOf(0) }
    var stepDetail by remember { mutableStateOf(ContinuityStepId.CHECK_ENV.readyDetail) }
    var metaLeftOverride by remember { mutableStateOf<String?>(null) }
    var metaRightOverride by remember { mutableStateOf<String?>(null) }

    // 跨步骤上下文状态
    var activeSlot by remember { mutableStateOf<BootSlot?>(null) }
    var patchedBundleApk by remember { mutableStateOf<File?>(null) }
    var resolvedParentPartition by remember { mutableStateOf("") }
    var imagesFlashedThisSession by remember { mutableStateOf(false) }
    var apkVerifiedThisSession by remember { mutableStateOf(false) }
    var flashSummaryNote by remember { mutableStateOf("") }
    var installTriggeredInDialog by remember { mutableStateOf(false) }
    var installDialogNotice by remember { mutableStateOf("") }
    var installDialogBusy by remember { mutableStateOf(false) }
    var needsStorageGrant by remember { mutableStateOf(false) }

    val apkInstallLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installDialogBusy = false
        installDialogNotice = "已从系统安装界面返回，请点击「检查」核验新版管理器是否安装完成。"
    }
    val unknownSourcesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        installDialogBusy = false
        installDialogNotice = if (context.packageManager.canRequestPackageInstalls()) {
            "已开启安装未知应用权限，请再次点击「确认」唤起系统安装器。"
        } else {
            "尚未开启「允许安装未知应用」权限，请开启后再点击「确认」。"
        }
    }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var activeModal by remember { mutableStateOf(ContinuityModalKind.NONE) }
    var showExitDialog by remember { mutableStateOf(false) }
    var inRestartPage by remember { mutableStateOf(false) }
    var showRestartConfirmDialog by remember { mutableStateOf(false) }
    var rebootNotice by remember { mutableStateOf("") }
    var rebootBusy by remember { mutableStateOf(false) }

    val requestStorageAccess = rememberWorkspacePermissionRequest { granted ->
        needsStorageGrant = !granted
        if (granted) {
            phase = ContinuityStepPhase.READY
            stepDetail = "已获得存储访问权限，请点击「确认并开始检查」继续核验运行环境。"
        } else {
            stepDetail = "尚未授予所有文件访问权限，请授予后重试。"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
        }
    }

    val currentStep = steps[currentIdx]
    val totalSteps = steps.size
    val headerProgressFraction = if (inRestartPage) {
        1f
    } else {
        val slice = when (phase) {
            ContinuityStepPhase.READY -> 0.08f
            ContinuityStepPhase.RUNNING -> stepProgress.coerceIn(0.10f, 0.94f)
            ContinuityStepPhase.AWAITING_CONFIRM, ContinuityStepPhase.DONE -> 1f
            ContinuityStepPhase.FAILED, ContinuityStepPhase.BLOCKED -> 0.25f
        }
        ((currentIdx + slice) / totalSteps.toFloat()).coerceIn(0.05f, 1f)
    }

    fun launchCurrentStep(installApkOnly: Boolean = false) {
        if (phase == ContinuityStepPhase.RUNNING) return
        if (activeJob?.isActive == true) return
        needsStorageGrant = false
        activeModal = ContinuityModalKind.NONE
        phase = ContinuityStepPhase.RUNNING
        stepProgress = 0.06f
        completedSubTasks = 0
        stepDetail = "正在启动「${currentStep.title}」…"

        activeJob = scope.launch {
            try {
                when (currentStep) {
                    ContinuityStepId.CHECK_ENV -> {
                        val env = ContinuityEnvChecker.checkEnvironment(context, request) { p, done, msg ->
                            stepProgress = p
                            completedSubTasks = done
                            stepDetail = msg
                        }
                        if (env.passed) {
                            activeSlot = env.slot
                            metaLeftOverride = "已锁定（多源一致）"
                            metaRightOverride = "${env.slot?.label ?: "-"} 槽 · Root 已授权"
                            stepProgress = 1f
                            completedSubTasks = 3
                            stepDetail = env.detail
                            phase = ContinuityStepPhase.AWAITING_CONFIRM
                        } else {
                            needsStorageGrant = env.needsStoragePermission
                            metaLeftOverride = when (env.bootloader.state) {
                                BootloaderLockState.LOCKED_CONSISTENT -> "已锁定"
                                BootloaderLockState.UNLOCKED_CONFIRMED -> "已解锁（拒绝）"
                                BootloaderLockState.CONFLICTING -> "证据冲突"
                                BootloaderLockState.UNVERIFIED -> "未确认"
                            }
                            metaRightOverride = when (env.rootState) {
                                ContinuityRootState.GRANTED -> "已授权"
                                ContinuityRootState.NEEDS_AUTH, ContinuityRootState.USER_DENIED -> "待授权"
                                ContinuityRootState.TIMED_OUT -> "探测超时"
                                ContinuityRootState.CHECK_FAILED -> "探测异常"
                                ContinuityRootState.UNCHECKED -> "未核验"
                            }
                            stepDetail = env.detail
                            phase = ContinuityStepPhase.BLOCKED
                            when {
                                env.blockedByUnlockedBl -> activeModal = ContinuityModalKind.BL_UNLOCKED_REJECT
                                env.needsRootAuth -> activeModal = ContinuityModalKind.ROOT_REQUEST
                            }
                        }
                    }

                    ContinuityStepId.EXTRACT_IMAGES -> {
                        val slot = activeSlot ?: error("缺少已确认的当前活动槽位，请先完成环境检查。")
                        val result = ContinuityExtractWorker.extract(context, sessionId, slot, request) { p, done, msg ->
                            stepProgress = p
                            completedSubTasks = done
                            stepDetail = msg
                        }
                        metaLeftOverride = "InitialImage（${result.images.size} 镜像）"
                        metaRightOverride = "${result.slot.label} 槽 · FactoryImage 未改动"
                        stepProgress = 1f
                        completedSubTasks = 3
                        stepDetail = result.detail
                        phase = ContinuityStepPhase.AWAITING_CONFIRM
                    }

                    ContinuityStepId.PATCH_INIT_BOOT -> {
                        val result = ContinuityPatchWorker.patch(context, sessionId, request) { p, done, msg ->
                            stepProgress = p
                            completedSubTasks = done
                            stepDetail = msg
                        }
                        patchedBundleApk = result.bundleApkFile
                        metaLeftOverride = "cloud-ksud · ${result.kmi}"
                        metaRightOverride = "${result.outputBytes / 1024} KB · 已校验"
                        stepProgress = 1f
                        completedSubTasks = 3
                        stepDetail = result.detail
                        phase = ContinuityStepPhase.AWAITING_CONFIRM
                    }

                    ContinuityStepId.ANALYZE_REBUILD -> {
                        val result = ContinuityAnalyzeRebuildWorker.analyzeAndRebuild(context, sessionId, request) { p, done, msg ->
                            stepProgress = p
                            completedSubTasks = done
                            stepDetail = msg
                        }
                        if (result.passed) {
                            resolvedParentPartition = result.parentPartition
                            metaLeftOverride = result.parentPartition
                            metaRightOverride = when (result.kernelAssessment.mode) {
                                ContinuityKernelMode.KNOWN_KPM_PATCHED -> "LKM + KPM 已识别放行"
                                else -> "LKM 原厂内核已确认"
                            }
                            stepProgress = 1f
                            completedSubTasks = 3
                            stepDetail = result.detail
                            phase = ContinuityStepPhase.AWAITING_CONFIRM
                        } else {
                            metaLeftOverride = result.parentPartition.ifBlank { "已中止" }
                            metaRightOverride = if (result.blockedByGki) "GKI 第三方内核（拒绝）" else "来源未确认（暂停）"
                            stepDetail = result.detail
                            phase = ContinuityStepPhase.BLOCKED
                            if (result.blockedByGki) {
                                activeModal = ContinuityModalKind.GKI_REJECT
                            }
                        }
                    }

                    ContinuityStepId.FLASH_IMAGES -> {
                        val slot = activeSlot ?: error("缺少活动槽位信息，无法写入分区。")
                        val targetCode = request.targetVersionCode ?: error("缺少目标版本码。")

                        if (!installApkOnly || !imagesFlashedThisSession) {
                            val flashRes = ContinuityFlashWorker.flashImages(context, sessionId, slot, request) { p, done, msg ->
                                stepProgress = (p * 0.85f).coerceIn(0.06f, 0.85f)
                                completedSubTasks = done.coerceAtMost(2)
                                stepDetail = msg
                            }
                            imagesFlashedThisSession = flashRes.imagesFlashed
                            resolvedParentPartition = flashRes.parentPartition
                            flashSummaryNote = flashRes.detail
                        } else if (flashSummaryNote.isBlank()) {
                            flashSummaryNote = "双镜像已写入 ${slot.label} 槽并通过回读校验。"
                        }

                        // 先核验本机是否已经装好目标版本；未装则弹出专属安装弹窗，不强行后台安装、绝不卡死超时
                        val alreadyCheck = ContinuityFlashWorker.verifyInstalledManager(context, request.spec, targetCode)
                        if (alreadyCheck.state == ContinuityApkInstallState.VERIFIED_INSTALLED) {
                            apkVerifiedThisSession = true
                            metaLeftOverride = "${slot.label} 槽 · init_boot + $resolvedParentPartition"
                            metaRightOverride = "管理器已更新验真"
                            stepProgress = 1f
                            completedSubTasks = 3
                            stepDetail = "$flashSummaryNote ${alreadyCheck.message} 请确认后进入重启收尾步骤。"
                            phase = ContinuityStepPhase.AWAITING_CONFIRM
                        } else {
                            apkVerifiedThisSession = false
                            metaLeftOverride = "${slot.label} 槽双镜像已写入"
                            metaRightOverride = "等待安装新版管理器"
                            stepProgress = 0.90f
                            completedSubTasks = 2
                            stepDetail = "$flashSummaryNote 请在弹窗中点击「确认」唤起系统安装器更新 ${request.spec.displayName} ${request.toVersion}，安装完成后点击「检查」核验。"
                            installTriggeredInDialog = false
                            installDialogNotice = ""
                            installDialogBusy = false
                            phase = ContinuityStepPhase.FAILED
                            activeModal = ContinuityModalKind.MANAGER_INSTALL
                        }
                    }

                    ContinuityStepId.REBOOT_VERIFY -> {
                        stepProgress = 0.45f
                        completedSubTasks = 1
                        stepDetail = "正在核对重启验收标记与已写入状态…"
                        val pending = ContinuityRebootGate.readPending(context)
                        check(pending != null && imagesFlashedThisSession) {
                            "未检测到本轮双镜像写入与待重启验收标记，请返回确认前一步骤。"
                        }
                        val inspection = withContext(Dispatchers.IO) { inspectManager(context, request.spec) }
                        metaLeftOverride = "等待重启验收 · ${pending.expectedSlot} 槽"
                        metaRightOverride = inspection.installedDisplay
                        stepProgress = 1f
                        completedSubTasks = 3
                        stepDetail = "已登记待重启验收状态（目标槽：${pending.expectedSlot} 槽，当前管理器：${inspection.installedDisplay}）。请点击下方按钮前往重启收尾页执行重启，设备重启后再打开 DashRoot 完成最终闭环验收。"
                        phase = ContinuityStepPhase.AWAITING_CONFIRM
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                val msg = err.message ?: "执行过程中发生未知异常"
                stepDetail = "执行失败：$msg"
                phase = ContinuityStepPhase.FAILED
            }
        }
    }

    fun confirmAndAdvance() {
        if (phase != ContinuityStepPhase.AWAITING_CONFIRM) return
        if (currentIdx == steps.lastIndex) {
            phase = ContinuityStepPhase.DONE
            inRestartPage = true
        } else {
            currentIdx += 1
            val next = steps[currentIdx]
            phase = ContinuityStepPhase.READY
            stepProgress = 0f
            completedSubTasks = 0
            stepDetail = next.readyDetail
            metaLeftOverride = null
            metaRightOverride = null
            needsStorageGrant = false
        }
    }

    fun handleConfirmExit() {
        activeJob?.cancel()
        showExitDialog = false
        scope.launch(Dispatchers.IO) {
            runCatching {
                val root = WorkspacePaths.root()
                if (root.isDirectory) {
                    // 失败/中断/等待重启期间绝不自动清理 InitialImage 与 FinalImage，仅清理未提交 .staging
                    ContinuityWorkspace.cleanupByState(root, ContinuityCleanupState.ABORTED_STAGING_ONLY)
                }
            }
        }
        onExit()
    }

    BackHandler(enabled = phase != ContinuityStepPhase.RUNNING && !rebootBusy) {
        when {
            activeModal != ContinuityModalKind.NONE -> activeModal = ContinuityModalKind.NONE
            showRestartConfirmDialog -> showRestartConfirmDialog = false
            showExitDialog -> showExitDialog = false
            else -> showExitDialog = true
        }
    }

    val primaryLabel = if (inRestartPage) {
        if (rebootBusy) "正在发出重启指令…" else "立即重启设备"
    } else {
        when (phase) {
            ContinuityStepPhase.READY -> currentStep.startActionLabel
            ContinuityStepPhase.RUNNING -> "正在执行…"
            ContinuityStepPhase.AWAITING_CONFIRM -> if (currentIdx == steps.lastIndex) "前往重启收尾" else "确认结果，进入下一步"
            ContinuityStepPhase.DONE -> "前往重启收尾"
            ContinuityStepPhase.FAILED -> when {
                currentStep == ContinuityStepId.FLASH_IMAGES && imagesFlashedThisSession && !apkVerifiedThisSession ->
                    "安装新版管理器"
                else -> "重试本步"
            }
            ContinuityStepPhase.BLOCKED -> when {
                needsStorageGrant -> "前往授予存储权限"
                activeModal == ContinuityModalKind.NONE &&
                    (currentStep == ContinuityStepId.CHECK_ENV || currentStep == ContinuityStepId.ANALYZE_REBUILD) ->
                    "重新核验"
                else -> "无法继续"
            }
        }
    }

    val primaryEnabled = if (inRestartPage) {
        !rebootBusy
    } else {
        when (phase) {
            ContinuityStepPhase.READY, ContinuityStepPhase.AWAITING_CONFIRM, ContinuityStepPhase.DONE, ContinuityStepPhase.FAILED -> true
            ContinuityStepPhase.RUNNING -> false
            ContinuityStepPhase.BLOCKED -> needsStorageGrant ||
                (currentStep == ContinuityStepId.CHECK_ENV && metaLeftOverride != "已解锁（拒绝）") ||
                (currentStep == ContinuityStepId.ANALYZE_REBUILD && metaRightOverride != "GKI 第三方内核（拒绝）")
        }
    }

    val primaryAction: () -> Unit = if (inRestartPage) {
        { showRestartConfirmDialog = true }
    } else {
        when (phase) {
            ContinuityStepPhase.READY -> ({ launchCurrentStep() })
            ContinuityStepPhase.AWAITING_CONFIRM -> ::confirmAndAdvance
            ContinuityStepPhase.DONE -> ({ inRestartPage = true })
            ContinuityStepPhase.FAILED -> ({
                if (currentStep == ContinuityStepId.FLASH_IMAGES && imagesFlashedThisSession && !apkVerifiedThisSession) {
                    installDialogNotice = ""
                    installDialogBusy = false
                    activeModal = ContinuityModalKind.MANAGER_INSTALL
                } else {
                    launchCurrentStep(installApkOnly = false)
                }
            })
            ContinuityStepPhase.BLOCKED -> ({
                if (needsStorageGrant) {
                    requestStorageAccess()
                } else {
                    launchCurrentStep()
                }
            })
            ContinuityStepPhase.RUNNING -> ({})
        }
    }

    val snapshot = ContinuityStepSnapshot(
        stepIndex = currentIdx,
        step = currentStep,
        phase = phase,
        progress = stepProgress,
        completedSubTasks = completedSubTasks,
        detail = stepDetail,
        metaLeftValue = metaLeftOverride ?: currentStep.metaLeftValue,
        metaRightValue = metaRightOverride ?: currentStep.metaRightValue,
    )

    val anyOverlayOpen = activeModal != ContinuityModalKind.NONE || showExitDialog || showRestartConfirmDialog

    Box(Modifier.fillMaxSize().background(P.bg)) {
        Column(Modifier.fillMaxSize()) {
            // 顶部栏与图标从屏幕上边缘滑入
            Box(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        val h = coords.size.height.toFloat()
                        if (h > 10f) headerHeightPx = h
                    }
                    .graphicsLayer {
                        val t = headerEnter.value
                        translationY = -(1f - t) * (headerHeightPx * 1.28f)
                        alpha = (t * 2.2f).coerceIn(0f, 1f)
                    },
            ) {
                ContinuityHeader(
                    badgeLabel = if (inRestartPage) {
                        "等待重启验收"
                    } else when (phase) {
                        ContinuityStepPhase.RUNNING -> "执行中 · ${currentStep.workspaceTag}"
                        ContinuityStepPhase.AWAITING_CONFIRM -> "待确认 · ${currentStep.workspaceTag}"
                        ContinuityStepPhase.FAILED -> "需处理 · ${currentStep.workspaceTag}"
                        ContinuityStepPhase.BLOCKED -> "已阻断 · ${currentStep.workspaceTag}"
                        else -> currentStep.workspaceTag
                    },
                    rightCounter = if (inRestartPage) {
                        "镜像已写入 · ${request.toVersion}"
                    } else {
                        "${currentIdx + 1} / $totalSteps · ${request.toVersion}"
                    },
                    progressFraction = headerProgressFraction,
                    spinning = !inRestartPage && phase == ContinuityStepPhase.RUNNING,
                )
            }

            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val t = bodyEnter.value
                        alpha = t
                        translationY = (1f - t) * 24.dp.toPx()
                    },
                contentAlignment = Alignment.Center,
            ) {
                val split = maxWidth >= 730.dp && maxHeight >= 330.dp
                val horizontalPad = if (maxWidth >= 600.dp) 34.dp else 20.dp

                AnimatedContent(
                    targetState = inRestartPage,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            (fadeIn(tween(300, delayMillis = 60, easing = WizardMotion.EnterEasing)) +
                                scaleIn(tween(320, delayMillis = 60, easing = WizardMotion.EnterEasing), initialScale = 0.94f)) togetherWith
                                (fadeOut(tween(180, easing = WizardMotion.ExitEasing)) +
                                    scaleOut(tween(180, easing = WizardMotion.ExitEasing), targetScale = 0.97f))
                        }
                    },
                    label = "continuity-run-or-restart",
                ) { restartMode ->
                    if (restartMode) {
                        ContinuityRestartPage(
                            request = request,
                            wide = split,
                            notice = rebootNotice,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = horizontalPad, vertical = 12.dp),
                        )
                    } else if (split) {
                        // 横屏双栏工作台（右侧高度严格收敛不高于左轨）
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier
                                    .widthIn(max = 920.dp + horizontalPad * 2)
                                    .fillMaxWidth()
                                    .fillMaxHeight()
                                    .padding(horizontal = horizontalPad),
                                horizontalArrangement = Arrangement.spacedBy(26.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ContinuityStepperRail(
                                    steps = steps,
                                    currentIndex = currentIdx,
                                    phase = phase,
                                    schemeName = request.spec.displayName,
                                    versionSpan = "${request.fromVersion} → ${request.toVersion}",
                                    modifier = Modifier
                                        .weight(0.38f)
                                        .widthIn(max = 316.dp),
                                )

                                StepPage(
                                    pageKey = "CONT:${currentStep.name}",
                                    ordinal = currentIdx,
                                    state = snapshot,
                                    modifier = Modifier
                                        .weight(0.62f)
                                        .fillMaxHeight(),
                                ) { card ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .verticalScroll(rememberScrollState())
                                            .padding(vertical = 4.dp),
                                    ) {
                                        ContinuityStepWorkCard(
                                            card = card,
                                            totalSteps = totalSteps,
                                            request = request,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = horizontalPad, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            ContinuityCompactTrack(
                                steps = steps,
                                currentIndex = currentIdx,
                                phase = phase,
                                modifier = Modifier
                                    .widthIn(max = 640.dp)
                                    .fillMaxWidth(),
                            )
                            Spacer(Modifier.height(12.dp))
                            StepPage(
                                pageKey = "CONT:${currentStep.name}",
                                ordinal = currentIdx,
                                state = snapshot,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            ) { card ->
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState())
                                        .padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                                        ContinuityStepWorkCard(
                                            card = card,
                                            totalSteps = totalSteps,
                                            request = request,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            WizardActionBar(
                backLabel = "退出",
                onBack = { showExitDialog = true },
                backEnabled = phase != ContinuityStepPhase.RUNNING && !rebootBusy,
                nextLabel = primaryLabel,
                onNext = primaryAction,
                nextEnabled = primaryEnabled,
                acceptTaps = !anyOverlayOpen,
                busy = phase == ContinuityStepPhase.RUNNING || rebootBusy,
                forwardCue = !inRestartPage && (phase == ContinuityStepPhase.READY || phase == ContinuityStepPhase.AWAITING_CONFIRM),
            )
        }

        // 续态构建专属按步退出确认弹窗
        AnimatedVisibility(
            visible = showExitDialog,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityExitConfirmDialog(
                step = currentStep,
                inRestartPage = inRestartPage,
                stepPhase = phase,
                onDismiss = { showExitDialog = false },
                onConfirmExit = ::handleConfirmExit,
            )
        }

        // 重启确认弹窗：接入真实 StageProgress.reboot()
        AnimatedVisibility(
            visible = showRestartConfirmDialog,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityRestartConfirmDialog(
                request = request,
                onDismiss = { showRestartConfirmDialog = false },
                onConfirmRestart = {
                    showRestartConfirmDialog = false
                    rebootBusy = true
                    rebootNotice = ""
                    scope.launch {
                        val issued = withContext(Dispatchers.IO) { StageProgress.reboot() }
                        rebootBusy = false
                        if (!issued) {
                            rebootNotice = "应用未能自动触发系统重启（可能缺少权限或命令被拦截），请长按电源键手动重启设备，重启后再打开 DashRoot 完成验收。"
                        }
                    }
                },
            )
        }

        // 三套专属安全拦截与授权弹窗（全部对接真实后端事件）
        AnimatedVisibility(
            visible = activeModal == ContinuityModalKind.BL_UNLOCKED_REJECT,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityBlUnlockedDialog(
                onDismiss = {
                    activeModal = ContinuityModalKind.NONE
                    handleConfirmExit()
                },
            )
        }

        AnimatedVisibility(
            visible = activeModal == ContinuityModalKind.ROOT_REQUEST,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityRootRequestDialog(
                managerName = request.spec.displayName,
                onOpenManager = {
                    launchRootManager(context, request.spec.legacyKey)
                },
                onRecheck = {
                    activeModal = ContinuityModalKind.NONE
                    launchCurrentStep()
                },
                onDismiss = { activeModal = ContinuityModalKind.NONE },
            )
        }

        AnimatedVisibility(
            visible = activeModal == ContinuityModalKind.GKI_REJECT,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityGkiRejectDialog(
                onDismiss = {
                    activeModal = ContinuityModalKind.NONE
                    handleConfirmExit()
                },
            )
        }

        // 步骤 05 新版管理器覆盖安装弹窗：先点「确认」唤起系统安装器，点过确认后才解锁「检查」按钮
        AnimatedVisibility(
            visible = activeModal == ContinuityModalKind.MANAGER_INSTALL,
            enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
            exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
        ) {
            ContinuityManagerInstallDialog(
                request = request,
                canCheck = installTriggeredInDialog && !installDialogBusy,
                busy = installDialogBusy,
                notice = installDialogNotice,
                onConfirmInstall = {
                    if (installDialogBusy) return@ContinuityManagerInstallDialog
                    val targetCode = request.targetVersionCode ?: return@ContinuityManagerInstallDialog
                    if (!context.packageManager.canRequestPackageInstalls()) {
                        installDialogNotice = "请先允许 DashRoot 安装未知应用，开启后返回再点击「确认」。"
                        runCatching {
                            unknownSourcesLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                            )
                        }.onFailure { err ->
                            installDialogNotice = "无法打开系统安装权限设置：${err.message ?: "请手动开启安装未知应用权限"}"
                        }
                        return@ContinuityManagerInstallDialog
                    }
                    installDialogBusy = true
                    installDialogNotice = "正在校验新版安装包并唤起系统安装界面…"
                    scope.launch {
                        val apkFile = patchedBundleApk
                            ?: withContext(Dispatchers.IO) {
                                ManagerUpdateRepository.findVerifiedBundle(context, request.spec.kind, targetCode)?.apkFile
                            }
                        if (apkFile == null || !apkFile.isFile) {
                            installDialogBusy = false
                            installDialogNotice = "未找到已验真的新版 APK 缓存，请先在「方案更新」重新同步后再试。"
                            return@launch
                        }
                        val intentResult = ContinuityFlashWorker.prepareVerifiedApkIntent(
                            context = context,
                            spec = request.spec,
                            targetVersionCode = targetCode,
                            apkFile = apkFile,
                        )
                        intentResult.onSuccess { intent ->
                            installDialogBusy = false
                            installTriggeredInDialog = true
                            installDialogNotice = "已唤起系统安装界面，完成覆盖安装后返回点击「检查」。"
                            runCatching {
                                apkInstallLauncher.launch(intent)
                            }.onFailure { err ->
                                installTriggeredInDialog = false
                                installDialogNotice = "无法打开系统安装界面：${err.message ?: "未知错误"}"
                            }
                        }.onFailure { err ->
                            installDialogBusy = false
                            installDialogNotice = err.message ?: "安装包校验失败，无法启动安装器。"
                        }
                    }
                },
                onCheckInstalled = {
                    if (!installTriggeredInDialog || installDialogBusy) return@ContinuityManagerInstallDialog
                    val targetCode = request.targetVersionCode ?: return@ContinuityManagerInstallDialog
                    installDialogBusy = true
                    installDialogNotice = "正在核验已安装管理器版本与官方签名…"
                    scope.launch {
                        val outcome = ContinuityFlashWorker.verifyInstalledManager(context, request.spec, targetCode)
                        installDialogBusy = false
                        if (outcome.state == ContinuityApkInstallState.VERIFIED_INSTALLED) {
                            apkVerifiedThisSession = true
                            activeModal = ContinuityModalKind.NONE
                            metaLeftOverride = "${activeSlot?.label ?: "-"} 槽 · init_boot + $resolvedParentPartition"
                            metaRightOverride = "管理器已更新验真"
                            stepProgress = 1f
                            completedSubTasks = 3
                            stepDetail = "$flashSummaryNote ${outcome.message} 请确认后进入重启收尾步骤。"
                            phase = ContinuityStepPhase.AWAITING_CONFIRM
                        } else {
                            installDialogNotice = outcome.message
                        }
                    }
                },
                onDismiss = {
                    if (!installDialogBusy) activeModal = ContinuityModalKind.NONE
                },
            )
        }
    }
}

/**
 * 续态构建专属重启收尾页（原创视觉结构，与创生构建重启页显著区分）：
 * 顶部静谧双环呼吸徽标 + 大标题 + 三列横向续态汇总条 + 极简重启须知卡片。
 */
@Composable
private fun ContinuityRestartPage(
    request: ContinuityLaunchRequest,
    wide: Boolean,
    notice: String = "",
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val infinite = rememberInfiniteTransition(label = "cont-restart-halo")
    val haloScale by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo-scale",
    )
    val haloAlpha by infinite.animateFloat(
        initialValue = 0.24f,
        targetValue = 0.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "halo-alpha",
    )

    Box(modifier, contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 780.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 双环呼吸续态大徽标
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                val ringColor = P.ink
                Canvas(Modifier.fillMaxSize()) {
                    val scale = if (reducedMotion) 1f else haloScale
                    val alpha = if (reducedMotion) 0.14f else haloAlpha
                    drawCircle(
                        color = ringColor.copy(alpha = alpha),
                        radius = size.minDimension * 0.44f * scale,
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    drawCircle(
                        color = ringColor.copy(alpha = alpha * 0.55f),
                        radius = size.minDimension * 0.36f * scale,
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
                ContinuityMarkIcon(size = 54.dp, badgeStyle = true, spinning = false)
            }

            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.ink)
                    .padding(horizontal = 11.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "等待重启验收",
                    color = P.inverse,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "重启后核对更新结果",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = if (wide) 29.sp else 24.sp,
                lineHeight = if (wide) 36.sp else 30.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.7).sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "请在设备重启后重新打开 DashRoot，核对 ${request.spec.displayName} 的实际版本和运行状态。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 580.dp),
            )

            Spacer(Modifier.height(20.dp))
            // 三列横向摘要条（与创生构建的左右双栏重启页完全不同的版式）
            val summaryShape = RoundedCornerShape(22.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(summaryShape)
                    .background(P.card)
                    .border(1.dp, P.line, summaryShape)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                RestartMetricColumn(
                    label = "续态方案",
                    value = request.spec.displayName,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(34.dp).background(P.line).align(Alignment.CenterVertically))
                RestartMetricColumn(
                    label = "目标版本",
                    value = request.toVersion,
                    modifier = Modifier.weight(1f),
                )
                Box(Modifier.width(1.dp).height(34.dp).background(P.line).align(Alignment.CenterVertically))
                RestartMetricColumn(
                    label = "工作区快照",
                    value = "UpdateImage",
                    modifier = Modifier.weight(1f),
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(P.ink))
                Text(
                    text = notice.ifBlank {
                        "重启期间请勿断电。开机解锁进入桌面后建议稍等 3～5 秒，再打开 DashRoot 完成最终验收。"
                    },
                    color = if (notice.isNotBlank()) P.ink else P.sub,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun RestartMetricColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            color = P.sub,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = P.ink,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun ContinuityStepperRail(
    steps: List<ContinuityStepId>,
    currentIndex: Int,
    phase: ContinuityStepPhase,
    schemeName: String,
    versionSpan: String,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val density = LocalDensity.current
    val rowHeight = 46.dp
    val rowGap = 5.dp
    val rowHeightPx = with(density) { rowHeight.toPx() }
    val rowGapPx = with(density) { rowGap.toPx() }
    val stridePx = rowHeightPx + rowGapPx

    val rowTops = remember { mutableStateMapOf<Int, Float>() }
    val railScroll = rememberScrollState()

    val targetTopPx = rowTops[currentIndex] ?: (currentIndex * stridePx)
    val activeTopPx by animateFloatAsState(
        targetValue = targetTopPx,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.78f, stiffness = 310f),
        label = "cont-rail-top",
    )
    val activeCorner by animateDpAsState(
        targetValue = when (phase) {
            ContinuityStepPhase.RUNNING -> 22.dp
            ContinuityStepPhase.AWAITING_CONFIRM -> 16.dp
            else -> 14.dp
        },
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f),
        label = "cont-rail-corner",
    )

    LaunchedEffect(currentIndex, targetTopPx) {
        val desired = (targetTopPx - stridePx * 1.5f).coerceAtLeast(0f).roundToInt()
        if (reducedMotion) railScroll.scrollTo(desired) else railScroll.animateScrollTo(desired)
    }

    val shape = RoundedCornerShape(24.dp)
    val dark = P == Dark

    Column(
        modifier
            .shadow(
                elevation = if (dark) 0.dp else 5.dp,
                shape = shape,
                ambientColor = Color.Black.copy(alpha = 0.06f),
                spotColor = Color.Black.copy(alpha = 0.10f),
            )
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(18.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "$schemeName 续态",
                    color = P.ink,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = versionSpan,
                    color = P.sub,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(50))
                    .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                LocalSwap(steps[currentIndex].workspaceTag, alignment = Alignment.Center) { tag ->
                    Text(
                        text = tag,
                        color = P.ink,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
        Spacer(Modifier.height(10.dp))

        val lineColor = P.line
        val inkColor = P.ink
        val travelFrac = (abs(activeTopPx - targetTopPx) / stridePx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val stretchDp = if (reducedMotion) 0.dp else (11f * sin(travelFrac * PI).toFloat()).dp

        Box(Modifier.fillMaxWidth().verticalScroll(railScroll)) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .graphicsLayer {
                            translationY = activeTopPx
                            scaleY = 1f + stretchDp.toPx() / rowHeight.toPx()
                        }
                        .clip(RoundedCornerShape(activeCorner))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(activeCorner)),
                )

                if (steps.size > 1) {
                    val firstCenterY = (rowTops[0] ?: 0f) + rowHeightPx / 2f
                    val lastCenterY = (rowTops[steps.lastIndex] ?: (steps.lastIndex * stridePx)) + rowHeightPx / 2f
                    val activeCenterY = (activeTopPx + rowHeightPx / 2f).coerceIn(firstCenterY, lastCenterY.coerceAtLeast(firstCenterY))
                    Canvas(Modifier.matchParentSize()) {
                        val x = 22.dp.toPx()
                        if (lastCenterY > firstCenterY) {
                            drawLine(
                                color = lineColor,
                                start = Offset(x, firstCenterY),
                                end = Offset(x, lastCenterY),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            )
                            if (activeCenterY > firstCenterY + 0.5f) {
                                drawLine(
                                    color = inkColor,
                                    start = Offset(x, firstCenterY),
                                    end = Offset(x, activeCenterY),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                    }
                }

                Column(Modifier.fillMaxWidth()) {
                    steps.forEachIndexed { idx, step ->
                        val finished = idx < currentIndex || (idx == currentIndex && phase == ContinuityStepPhase.DONE)
                        val active = idx == currentIndex
                        val awaiting = active && phase == ContinuityStepPhase.AWAITING_CONFIRM
                        val running = active && phase == ContinuityStepPhase.RUNNING
                        val titleColor by animateColorAsState(
                            targetValue = when {
                                active -> P.ink
                                finished -> P.ink.copy(alpha = 0.78f)
                                else -> P.sub
                            },
                            animationSpec = tween(WizardMotion.LocalSwapMillis),
                            label = "cont-row-title-$idx",
                        )

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords -> rowTops[idx] = coords.positionInParent().y },
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                ContinuityNodeDot(
                                    number = idx + 1,
                                    finished = finished,
                                    active = active,
                                    running = running,
                                    awaitingConfirm = awaiting,
                                )
                                Text(
                                    text = step.title,
                                    color = titleColor,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (awaiting) {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(P.ink)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = "待确认",
                                            color = P.inverse,
                                            fontSize = 9.5.sp,
                                            lineHeight = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                            if (idx != steps.lastIndex) Spacer(Modifier.height(rowGap))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinuityNodeDot(
    number: Int,
    finished: Boolean,
    active: Boolean,
    running: Boolean,
    awaitingConfirm: Boolean,
) {
    val scale by animateFloatAsState(
        targetValue = when {
            running -> 1.12f
            awaitingConfirm -> 1.08f
            active -> 1.04f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 420f),
        label = "cont-dot-scale",
    )
    val bg by animateColorAsState(
        targetValue = if (finished || awaitingConfirm) P.ink else P.card,
        animationSpec = tween(180),
        label = "cont-dot-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active || finished) P.ink else P.line,
        animationSpec = tween(180),
        label = "cont-dot-border",
    )

    Box(
        Modifier
            .size(28.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(bg)
                .border(if (active) 1.8.dp else 1.2.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                running -> CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = P.ink,
                    strokeWidth = 1.8.dp,
                )
                finished || awaitingConfirm -> {
                    val checkColor = P.inverse
                    Canvas(Modifier.size(11.dp)) {
                        val p = Path().apply {
                            moveTo(size.width * 0.16f, size.height * 0.52f)
                            lineTo(size.width * 0.42f, size.height * 0.78f)
                            lineTo(size.width * 0.86f, size.height * 0.24f)
                        }
                        drawPath(p, checkColor, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                else -> Text(
                    text = "$number",
                    color = if (active) P.ink else P.sub,
                    fontSize = 11.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun ContinuityCompactTrack(
    steps: List<ContinuityStepId>,
    currentIndex: Int,
    phase: ContinuityStepPhase,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(16.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        steps.forEachIndexed { idx, _ ->
            val filled = idx < currentIndex || (idx == currentIndex &&
            (phase == ContinuityStepPhase.AWAITING_CONFIRM || phase == ContinuityStepPhase.DONE))
            val weightAnim by animateFloatAsState(
                targetValue = if (idx == currentIndex) 2.2f else 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 320f),
                label = "compact-seg-$idx",
            )
            Box(
                Modifier
                    .weight(weightAnim)
                    .height(5.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (filled) P.ink else P.line),
            )
        }
    }
}

/**
 * 右侧续态执行主工作卡（紧凑精炼，确保右侧整体高度不超过左侧 6 步轨道卡片）：
 * - 修复左上角状态胶囊高频闪烁：状态标题仅在离散 phase 变化时做 LocalSwap，百分比独立稳定刷新；
 * - 紧凑呈现子任务清单与元数据双栏，无臃肿高度撑大。
 */
@Composable
private fun ContinuityStepWorkCard(
    card: ContinuityStepSnapshot,
    totalSteps: Int,
    request: ContinuityLaunchRequest,
) {
    val step = card.step
    val phase = card.phase
    val pct = (card.progress.coerceIn(0f, 1f) * 100f).roundToInt()
    val cardCorner by animateDpAsState(
        targetValue = when (phase) {
            ContinuityStepPhase.RUNNING -> 26.dp
            ContinuityStepPhase.AWAITING_CONFIRM -> 24.dp
            else -> 22.dp
        },
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 300f),
        label = "work-card-corner",
    )
    val badgeBg by animateColorAsState(
        targetValue = when (phase) {
            ContinuityStepPhase.AWAITING_CONFIRM, ContinuityStepPhase.DONE -> P.ink
            else -> P.soft
        },
        animationSpec = tween(220),
        label = "status-badge-bg",
    )
    val badgeFg by animateColorAsState(
        targetValue = when (phase) {
            ContinuityStepPhase.AWAITING_CONFIRM, ContinuityStepPhase.DONE -> P.inverse
            else -> P.ink
        },
        animationSpec = tween(220),
        label = "status-badge-fg",
    )
    val badgeBorder by animateColorAsState(
        targetValue = if (phase == ContinuityStepPhase.AWAITING_CONFIRM || phase == ContinuityStepPhase.DONE) P.ink else P.line,
        animationSpec = tween(220),
        label = "status-badge-border",
    )
    val dark = P == Dark

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "步骤 ${card.stepIndex + 1} / $totalSteps",
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = step.title,
            modifier = Modifier.semantics { heading() },
            color = P.ink,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = step.cardBrief,
            color = P.sub,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))

        // 主状态工作卡（紧凑克制，运行中展开态高度受控不高于左轨）
        val cardShape = RoundedCornerShape(cardCorner)
        Column(
            Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (dark) 0.dp else 6.dp,
                    shape = cardShape,
                    ambientColor = Color.Black.copy(alpha = 0.07f),
                    spotColor = Color.Black.copy(alpha = 0.11f),
                )
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .animateContentSize(animationSpec = spring(dampingRatio = 0.84f, stiffness = 320f))
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            // 离散状态胶囊 + 独立无闪烁百分比数字（彻底根治 38ms 闪烁 Bug）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(badgeBg)
                        .border(1.dp, badgeBorder, RoundedCornerShape(50))
                        .animateContentSize(animationSpec = spring(dampingRatio = 0.80f, stiffness = 340f))
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (phase == ContinuityStepPhase.RUNNING) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            color = badgeFg,
                            strokeWidth = 1.7.dp,
                        )
                    } else {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(badgeFg))
                    }
                    LocalSwap(
                        targetState = when (phase) {
                            ContinuityStepPhase.READY -> "等待开始确认"
                            ContinuityStepPhase.RUNNING -> "正在推进"
                            ContinuityStepPhase.AWAITING_CONFIRM -> "本步已完成 · 请确认"
                            ContinuityStepPhase.DONE -> "已确认完成"
                            ContinuityStepPhase.BLOCKED -> "已拦截 / 暂停"
                            ContinuityStepPhase.FAILED -> "执行失败"
                        },
                        alignment = Alignment.CenterStart,
                    ) { label ->
                        Text(
                            text = label,
                            color = badgeFg,
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    AnimatedVisibility(visible = phase == ContinuityStepPhase.RUNNING) {
                        Text(
                            text = "$pct%",
                            color = badgeFg.copy(alpha = 0.82f),
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(P.soft)
                        .padding(horizontal = 9.dp, vertical = 3.5.dp),
                ) {
                    Text(
                        text = "${request.spec.displayName} ${request.toVersion}",
                        color = P.sub,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            val bodyCopy = if (phase == ContinuityStepPhase.READY) step.readyDetail else card.detail
            // 运行中高频进度/百分比原地稳态刷新不闪烁；仅在离散阶段切换时做轻柔过渡。
            if (phase == ContinuityStepPhase.RUNNING) {
                Text(
                    text = bodyCopy,
                    color = P.sub,
                    fontSize = 12.5.sp,
                    lineHeight = 18.5.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LocalSwap(bodyCopy, modifier = Modifier.fillMaxWidth()) { text ->
                    Text(
                        text = text,
                        color = P.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 18.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            // 紧凑型进度条与 3 行子任务清单（控制展开总高度不超过左侧轨道）
            AnimatedVisibility(
                visible = phase == ContinuityStepPhase.RUNNING || phase == ContinuityStepPhase.AWAITING_CONFIRM,
                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 320f)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(dampingRatio = 0.88f, stiffness = 360f)) + fadeOut(tween(140)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(10.dp))
                    val smoothP by animateFloatAsState(
                        targetValue = if (phase == ContinuityStepPhase.AWAITING_CONFIRM) 1f else card.progress,
                        animationSpec = spring(dampingRatio = 0.92f, stiffness = 220f),
                        label = "cont-bar",
                    )
                    val track = P.line
                    val fill = P.ink
                    Canvas(
                        Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(50)),
                    ) {
                        val cr = CornerRadius(size.height / 2f, size.height / 2f)
                        drawRoundRect(color = track, size = size, cornerRadius = cr)
                        val w = size.width * smoothP.coerceIn(0f, 1f)
                        if (w > 0f) drawRoundRect(color = fill, size = Size(w, size.height), cornerRadius = cr)
                    }
                    Spacer(Modifier.height(9.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(13.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        step.subTasks.forEachIndexed { idx, taskText ->
                            val done = idx < card.completedSubTasks || phase == ContinuityStepPhase.AWAITING_CONFIRM
                            val working = !done && idx == card.completedSubTasks && phase == ContinuityStepPhase.RUNNING
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(if (done) P.ink else Color.Transparent)
                                        .border(1.1.dp, if (done || working) P.ink else P.line, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (done) {
                                        val checkC = P.inverse
                                        Canvas(Modifier.size(7.dp)) {
                                            val p = Path().apply {
                                                moveTo(size.width * 0.14f, size.height * 0.54f)
                                                lineTo(size.width * 0.42f, size.height * 0.80f)
                                                lineTo(size.width * 0.86f, size.height * 0.22f)
                                            }
                                            drawPath(p, checkC, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                                        }
                                    } else if (working) {
                                        Box(Modifier.size(4.5.dp).clip(CircleShape).background(P.ink))
                                    }
                                }
                                Text(
                                    text = taskText,
                                    color = if (done || working) P.ink else P.sub,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = if (working) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
            Spacer(Modifier.height(10.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContinuityMetaTile(
                    label = step.metaLeftLabel,
                    value = card.metaLeftValue,
                    modifier = Modifier.weight(1f),
                )
                ContinuityMetaTile(
                    label = step.metaRightLabel,
                    value = card.metaRightValue,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ContinuityMetaTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(P.soft)
            .border(1.dp, P.line, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            color = P.sub,
            fontSize = 10.5.sp,
            lineHeight = 13.sp,
            maxLines = 1,
        )
        Text(
            text = value,
            color = P.ink,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/* ─────────────────────────── 续态专属退出确认弹窗（按步骤动态切换文案，与创生构建区分） ─────────────────────────── */

private data class ContinuityExitCopy(
    val badge: String,
    val strongWarn: Boolean,
    val title: String,
    val body: String,
    val noteTitle: String,
    val noteBody: String,
    val exitButton: String,
)

private fun resolveContinuityExitCopy(
    step: ContinuityStepId?,
    inRestartPage: Boolean,
    phase: ContinuityStepPhase,
): ContinuityExitCopy {
    if (phase == ContinuityStepPhase.BLOCKED && step == ContinuityStepId.CHECK_ENV) {
        return ContinuityExitCopy(
            badge = "环境门禁拦截",
            strongWarn = false,
            title = "退出续态构建？",
            body = "当前仅完成了只读环境核验，未对设备分区或 UpdateImage 执行任何写入，可安全退回方案更新页。",
            noteTitle = "设备状态",
            noteBody = "未更改设备或管理器，无需重启。",
            exitButton = "返回方案更新",
        )
    }
    if (inRestartPage) {
        return ContinuityExitCopy(
            badge = "等待重启生效",
            strongWarn = true,
            title = "暂不重启并返回？",
            body = "续态构建的更新步骤已经收尾，尚未执行设备重启。此时返回方案更新页后，仍需手动重启设备才能切入新版本。",
            noteTitle = "返页提示",
            noteBody = "退出将回到「方案更新」页面；已准备的更新产物不会自动删除。",
            exitButton = "仍要退出",
        )
    }
    return when (step) {
        null -> ContinuityExitCopy(
            badge = "尚未开始",
            strongWarn = false,
            title = "离开续态准备页？",
            body = "目前还在查看增量更新步骤，未对设备或 UpdateImage 工作区执行任何操作，随时可以退回方案更新页。",
            noteTitle = "无影响说明",
            noteBody = "现有 Root 环境与设备分区保持原样，下次点击「更新构建」可随时重新进入。",
            exitButton = "退出",
        )
        ContinuityStepId.CHECK_ENV -> ContinuityExitCopy(
            badge = "只读检测阶段",
            strongWarn = false,
            title = "退出环境检查？",
            body = "当前仅在核对管理器、BL 锁定态与 Root 授权状态，属于只读检查，现在退出不会对设备产生任何影响。",
            noteTitle = "无影响说明",
            noteBody = "退出后将返回「方案更新」页面，原系统与 Root 状态均未变动。",
            exitButton = "退出",
        )
        ContinuityStepId.EXTRACT_IMAGES -> ContinuityExitCopy(
            badge = "只读提取阶段",
            strongWarn = false,
            title = "退出设备镜像提取？",
            body = if (phase == ContinuityStepPhase.AWAITING_CONFIRM) {
                "当前仅完成了更新前镜像的只读快照，尚未改动任何设备分区，现在退出不会影响当前系统。"
            } else {
                "当前尚未写入设备分区，只读提取阶段退出不会影响当前系统与 Root 正常运行。"
            },
            noteTitle = "目录隔离说明",
            noteBody = "已写入 UpdateImage/InitialImage 的快照不会触碰原厂 FactoryImage 备份。",
            exitButton = "退出",
        )
        ContinuityStepId.PATCH_INIT_BOOT -> ContinuityExitCopy(
            badge = "本地修补阶段",
            strongWarn = false,
            title = "退出引导镜像修补？",
            body = "目前仅在本地 UpdateImage/UpdatedImage 目录内修补 init_boot.img，尚未写入设备，现在退出不影响现有系统。",
            noteTitle = "无影响说明",
            noteBody = "返回「方案更新」页面后，原系统分区与既有 Root 均完好无损。",
            exitButton = "退出",
        )
        ContinuityStepId.ANALYZE_REBUILD -> ContinuityExitCopy(
            badge = "本地分析与重建",
            strongWarn = false,
            title = "退出校验与重建？",
            body = "当前仅在本地分析描述符归属、排查内核模式并汇总 FinalImage，尚未刷入任何分区，退出不会影响设备启动。",
            noteTitle = "无影响说明",
            noteBody = "返回「方案更新」页面后可随时重新发起续态构建。",
            exitButton = "退出",
        )
        ContinuityStepId.FLASH_IMAGES -> ContinuityExitCopy(
            badge = "关键刷入环节",
            strongWarn = true,
            title = "中止刷入并返回？",
            body = "当前已进入将 FinalImage 写入活动槽的关键步骤，中途离开可能导致更新未完整登记或衔接中断，不建议现在退出。",
            noteTitle = "重要提醒",
            noteBody = "若尚未点击开始刷入，退出仍无影响；若已完成部分写入，请尽量继续完成收尾。",
            exitButton = "仍要退出",
        )
        ContinuityStepId.REBOOT_VERIFY -> ContinuityExitCopy(
            badge = "收尾核验阶段",
            strongWarn = true,
            title = "跳过核验并返回？",
            body = "续态构建已进入最后的重启与状态复核环节，退出后将跳过本次重启引导，建议直接前往重启收尾页完成闭环。",
            noteTitle = "返页提示",
            noteBody = "确认后将平滑退回「方案更新」页面。",
            exitButton = "仍要退出",
        )
    }
}

@Composable
internal fun ContinuityExitConfirmDialog(
    step: ContinuityStepId?,
    inRestartPage: Boolean,
    stepPhase: ContinuityStepPhase,
    onDismiss: () -> Unit,
    onConfirmExit: () -> Unit,
) {
    val copy = remember(step, inRestartPage, stepPhase) {
        resolveContinuityExitCopy(step, inRestartPage, stepPhase)
    }
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ContinuityMarkIcon(size = 40.dp, badgeStyle = copy.strongWarn)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (copy.strongWarn) P.ink else P.soft)
                        .then(if (copy.strongWarn) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = copy.badge,
                        color = if (copy.strongWarn) P.inverse else P.sub,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = copy.title,
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 19.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = copy.body,
            color = P.sub,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(12.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(P.soft)
                .border(1.dp, P.line, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(copy.noteTitle, color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(copy.noteBody, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ContinuityDialogButton(
                label = copy.exitButton,
                primary = false,
                onClick = onConfirmExit,
                modifier = Modifier.weight(0.95f),
            )
            ContinuityDialogButton(
                label = "留在续态",
                primary = true,
                onClick = onDismiss,
                modifier = Modifier.weight(1.1f),
            )
        }
    }
}

@Composable
private fun ContinuityRestartConfirmDialog(
    request: ContinuityLaunchRequest,
    onDismiss: () -> Unit,
    onConfirmRestart: () -> Unit,
) {
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(P.ink)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(
                text = "续态收尾 · 重启确认",
                color = P.inverse,
                fontSize = 10.5.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = "确认现在重启设备？",
            color = P.ink,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "请先保存其他应用中的工作。重启后需重新打开 DashRoot，核对 ${request.spec.displayName} 是否已更新至 ${request.toVersion}。",
            color = P.sub,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ContinuityDialogButton(
                label = "稍后再说",
                primary = false,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            ContinuityDialogButton(
                label = "确认重启",
                primary = true,
                onClick = onConfirmRestart,
                modifier = Modifier.weight(1.15f),
            )
        }
    }
}

/* ─────────────────────────── 三套专属拦截/授权弹窗 ─────────────────────────── */

@Composable
private fun ContinuityModalScaffold(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val palette = P
    val shape = RoundedCornerShape(28.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (palette == Dark) 0.66f else 0.44f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            )
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(palette.card)
                .border(1.dp, palette.line, shape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(24.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun ContinuityBlUnlockedDialog(
    onDismiss: () -> Unit,
) {
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(P.ink),
                contentAlignment = Alignment.Center,
            ) {
                val fg = P.inverse
                Canvas(Modifier.size(18.dp)) {
                    val s = size.minDimension
                    drawRoundRect(
                        color = fg,
                        topLeft = Offset(s * 0.18f, s * 0.46f),
                        size = Size(s * 0.64f, s * 0.44f),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        style = Stroke(1.8.dp.toPx()),
                    )
                    drawArc(
                        color = fg,
                        startAngle = 180f,
                        sweepAngle = 145f,
                        useCenter = false,
                        topLeft = Offset(s * 0.28f, s * 0.12f),
                        size = Size(s * 0.44f, s * 0.46f),
                        style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(P.ink)
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = "安全门禁 · 已拦截",
                        color = P.inverse,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = "检测到 Bootloader 已解锁",
                    color = P.ink,
                    fontSize = 19.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = "续态构建专用于未解锁 Bootloader 的原厂安全链环境。当前设备已处于 BL 解锁状态，请直接使用管理器内置修补或常规方式更新，本次续态流程已停止。",
            color = P.sub,
            fontSize = 13.5.sp,
            lineHeight = 21.sp,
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
            Text("判定结论：已拒绝继续执行", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text("未对当前槽位或 TempFiles/UpdateImage 执行任何读取或写入。", color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(20.dp))
        ContinuityDialogButton(
            label = "知道了，退出",
            primary = true,
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ContinuityRootRequestDialog(
    managerName: String,
    onOpenManager: () -> Unit,
    onRecheck: () -> Unit,
    onDismiss: () -> Unit,
) {
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(P.ink))
                Text("续态权限核验", color = P.ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Text(managerName, color = P.sub, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "需要为 DashRoot 授予 Root 权限",
            color = P.ink,
            fontSize = 19.sp,
            lineHeight = 25.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "静默检测发现本应用暂未获得有效 Root 权限。提取当前槽镜像与刷入更新产物前，请先在 $managerName 中允许 DashRoot 的超级用户授权。",
            color = P.sub,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("01 · 打开管理器", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text("进入 $managerName 超级用户列表，开启 DashRoot 权限。", color = P.sub, fontSize = 11.5.sp, lineHeight = 16.sp)
            }
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(13.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("02 · 返回复核", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text("返回本弹窗点击右侧按钮，重新核验真实权限。", color = P.sub, fontSize = 11.5.sp, lineHeight = 16.sp)
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ContinuityDialogButton(
                label = "打开 $managerName",
                primary = false,
                onClick = onOpenManager,
                modifier = Modifier.weight(1f),
            )
            ContinuityDialogButton(
                label = "我已授权，复核",
                primary = true,
                onClick = onRecheck,
                modifier = Modifier.weight(1.08f),
            )
        }
    }
}

@Composable
private fun ContinuityGkiRejectDialog(
    onDismiss: () -> Unit,
) {
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(P.ink)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "内核模式不兼容 · 已拦截",
                color = P.inverse,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "不支持 GKI 工作模式的升级",
            color = P.ink,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "在分析 InitialImage/boot.img 时检测到当前设备搭载了第三方内核（GKI 工作模式）。续态构建仅支持 LKM 工作模式下的增量修补与校验重建，已在写入前主动中止。",
            color = P.sub,
            fontSize = 13.5.sp,
            lineHeight = 21.sp,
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
            Text("当前保护状态", color = P.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text("FinalImage 未生成、设备分区未做任何修改，原环境保持完好。", color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        }
        Spacer(Modifier.height(20.dp))
        ContinuityDialogButton(
            label = "知道了",
            primary = true,
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ContinuityManagerInstallDialog(
    request: ContinuityLaunchRequest,
    canCheck: Boolean,
    busy: Boolean,
    notice: String,
    onConfirmInstall: () -> Unit,
    onCheckInstalled: () -> Unit,
    onDismiss: () -> Unit,
) {
    ContinuityModalScaffold(onDismiss = onDismiss) {
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(P.ink)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "双镜像已写入 · 同步新版管理器",
                color = P.inverse,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = "安装新版 ${request.spec.displayName}",
            color = P.ink,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "更新镜像已安全写入当前槽并通过回读校验。请点击「确认」唤起系统安装器覆盖安装 ${request.toVersion}，安装完毕返回后再点击「检查」完成核验。",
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
                text = "目标更新：${request.fromVersion} → ${request.toVersion}",
                color = P.ink,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = notice.ifBlank {
                    if (canCheck) "系统安装器已唤起，完成覆盖安装后点击左侧「检查」即可核验。"
                    else "请先点击右侧「确认」唤起安装；未唤起安装前「检查」不可点击。"
                },
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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

@Composable
internal fun ContinuityDialogButton(
    label: String,
    primary: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "cont-dlg-btn",
    )
    val bgColor by animateColorAsState(
        targetValue = if (primary) P.ink else P.card,
        animationSpec = tween(220),
        label = "cont-dlg-bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (primary) P.ink else P.line,
        animationSpec = tween(220),
        label = "cont-dlg-border",
    )
    val textColor by animateColorAsState(
        targetValue = if (primary) P.inverse else P.ink,
        animationSpec = tween(220),
        label = "cont-dlg-fg",
    )
    Box(
        modifier
            .heightIn(min = 46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = when {
                    !enabled -> 0.42f
                    pressed -> 0.86f
                    else -> 1f
                }
            }
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(50))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 13.5.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
