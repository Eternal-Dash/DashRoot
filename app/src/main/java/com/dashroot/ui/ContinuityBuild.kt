package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot

/**
 * 续态构建启动请求（与主构建完全解耦，零侵入 DashRootApp 顶层状态与寄存器）。
 */
internal data class ContinuityLaunchRequest(
    val spec: ManagerSpec,
    val fromVersion: String,
    val toVersion: String,
    val targetVersionCode: Long?,
    val originInRoot: Offset,
)

/** 在应用根层挂载的全屏续态构建启动通道（直接在「更新构建」按钮中心触发主构建同款全屏涟漪转场）。 */
internal val LocalRequestContinuityBuild = staticCompositionLocalOf<(ContinuityLaunchRequest) -> Unit> { {} }

/** 告知应用其余模块（如赞助提示弹窗）当前是否正处于续态构建会话中。 */
internal val LocalContinuitySessionActive = staticCompositionLocalOf { false }

private enum class ContinuityStage {
    PREP,
    EXITING_PREP_TO_RUN,
    RUN,
}

/**
 * 续态构建根宿主：
 * 1. 接收「方案更新 → 更新构建」启动请求，不再弹确认窗，直接以「更新构建」按钮中心为圆心触发与主构建 100% 同源的全屏揭幕转场：
 *    - 时长与缓动：`WizardMotion.HomeRevealMillis (780ms)` + `WizardMotion.HomeRevealEasing`；
 *    - 底层页面退场视差：`scale = 1 - 0.055t`，`alpha = 1 - 0.85t`；
 *    - 续态新页入场：`scale = 0.965 + 0.035t` + 圆形 `clipPath` 揭幕；
 *    - 前沿双层细环：`2.4dp / 0.56*(1-t)` 与 `1dp / 0.35x`；
 * 2. 先进入左右交错对冲滑入 + 顺序动态连线的「续态构建准备页」；
 * 3. 在准备页点击「查看状态」后，整页向上完整移出视野，随后执行页顶部图标与顶栏自上滑入；
 * 4. 退出时平滑退场返回上一级「更多 → 方案更新」页面（不跳回主页），带自然过渡动画。
 */
@Composable
internal fun ContinuityBuildHost(
    dark: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val palette = if (dark) Dark else Light
    var activeSession by remember { mutableStateOf<ContinuityLaunchRequest?>(null) }
    var stage by remember { mutableStateOf(ContinuityStage.PREP) }
    var prepExitDialogVisible by remember { mutableStateOf(false) }

    // 续态构建重启返回后的自动冷启动闭环验收（不占 DashRootApp 顶层寄存器）
    var pendingPostReboot by remember { mutableStateOf<ContinuityPendingReboot?>(null) }
    var postRebootCheck by remember { mutableStateOf<ContinuityPostRebootCheck?>(null) }
    var postRebootChecking by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ContinuityRebootGate.isVerificationDue(context)) {
            val pending = ContinuityRebootGate.readPending(context)
            if (pending != null) {
                pendingPostReboot = pending
                postRebootChecking = true
                postRebootCheck = ContinuityFlashWorker.verifyPostReboot(context, pending)
                postRebootChecking = false
            }
        }
    }

    // 与主构建 MainActivity.kt 完全一致的圆形光环揭幕状态
    var guideTopLeft by remember { mutableStateOf(Offset.Zero) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    var revealTransitioning by remember { mutableStateOf(false) }
    var prepRevealReady by remember { mutableStateOf(false) }
    val guideReveal = remember { Animatable(0f) }
    val guideClipPath = remember { Path() }
    var revealJob by remember { mutableStateOf<Job?>(null) }

    // 退回上一级「方案更新」页的平滑过渡动画状态
    var closingTransition by remember { mutableStateOf(false) }
    val closeProgress = remember { Animatable(0f) }

    // 准备页整页向上移出视野的过渡进度
    val prepExitProgress = remember { Animatable(0f) }
    var stageHeightPx by remember { mutableFloatStateOf(1600f) }

    val scope = rememberCoroutineScope()

    fun launchWithExactHomeReveal(req: ContinuityLaunchRequest) {
        if (revealTransitioning || closingTransition || activeSession != null) return
        revealOrigin = req.originInRoot
        stage = ContinuityStage.PREP
        prepExitDialogVisible = false
        revealJob?.cancel()
        revealJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            prepExitProgress.snapTo(0f)
            closeProgress.snapTo(0f)
            guideReveal.snapTo(0f)
            val animated = ValueAnimator.areAnimatorsEnabled()
            revealTransitioning = animated
            prepRevealReady = !animated
            activeSession = req
            if (animated) {
                // 与 MainActivity.kt L600 完全一致：等首帧完成组合与布局后启动 780ms 圆形光环扩散
                withFrameNanos { }
                // 扩散推进至中段时顺势唤起准备页左右交错对冲滑入
                launch {
                    delay(320L)
                    prepRevealReady = true
                }
                guideReveal.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = WizardMotion.HomeRevealMillis,
                        easing = WizardMotion.HomeRevealEasing,
                    ),
                )
                revealTransitioning = false
                prepRevealReady = true
            }
        }
    }

    fun transitionPrepToRun() {
        if (stage != ContinuityStage.PREP || closingTransition) return
        prepExitDialogVisible = false
        if (!ValueAnimator.areAnimatorsEnabled()) {
            stage = ContinuityStage.RUN
            return
        }
        scope.launch {
            stage = ContinuityStage.EXITING_PREP_TO_RUN
            prepExitProgress.snapTo(0f)
            // 整个准备页面完整向上滑移，确保 100% 移出屏幕上边缘
            prepExitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 420,
                    easing = CubicBezierEasing(0.34f, 0.02f, 0.22f, 1f),
                ),
            )
            stage = ContinuityStage.RUN
        }
    }

    fun closeSessionWithTransition() {
        if (closingTransition || activeSession == null) return
        prepExitDialogVisible = false
        revealJob?.cancel()
        revealTransitioning = false
        if (!ValueAnimator.areAnimatorsEnabled()) {
            prepRevealReady = false
            activeSession = null
            stage = ContinuityStage.PREP
            return
        }
        scope.launch {
            closingTransition = true
            closeProgress.snapTo(0f)
            closeProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 300,
                    easing = CubicBezierEasing(0.26f, 0.04f, 0.22f, 1f),
                ),
            )
            closingTransition = false
            prepRevealReady = false
            activeSession = null
            stage = ContinuityStage.PREP
            closeProgress.snapTo(0f)
        }
    }

    CompositionLocalProvider(
        LocalRequestContinuityBuild provides ::launchWithExactHomeReveal,
        LocalContinuitySessionActive provides (activeSession != null || pendingPostReboot != null),
    ) {
        Box(Modifier.fillMaxSize()) {
            // 底层主应用始终保持挂载存活（绝不卸载），确保退出续态构建时原位平滑返回「更多 → 方案更新」上一级！
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (activeSession != null && revealTransitioning) {
                            val t = guideReveal.value
                            val recede = 1f - 0.055f * t
                            scaleX = recede
                            scaleY = recede
                            alpha = (1f - 0.85f * t).coerceIn(0f, 1f)
                        } else if (activeSession != null && closingTransition) {
                            val c = closeProgress.value
                            val emerge = 0.968f + 0.032f * c
                            scaleX = emerge
                            scaleY = emerge
                            alpha = (0.35f + 0.65f * c).coerceIn(0f, 1f)
                        } else if (activeSession != null) {
                            alpha = 0f
                        }
                    },
            ) {
                content()
            }

            CompositionLocalProvider(LocalPalette provides palette) {
                val session = activeSession
                if (session != null) {
                    BackHandler(enabled = !revealTransitioning && !closingTransition && stage == ContinuityStage.PREP) {
                        prepExitDialogVisible = true
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                guideTopLeft = coords.boundsInRoot().topLeft
                                val h = coords.size.height.toFloat()
                                if (h > 100f) stageHeightPx = h
                            },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (revealTransitioning) {
                                        val t = guideReveal.value
                                        val s = 0.965f + 0.035f * t
                                        scaleX = s
                                        scaleY = s
                                    } else if (closingTransition) {
                                        val c = closeProgress.value
                                        val s = 1f - 0.035f * c
                                        scaleX = s
                                        scaleY = s
                                        translationY = 26.dp.toPx() * c
                                        alpha = (1f - c).coerceIn(0f, 1f)
                                    }
                                }
                                .drawWithContent {
                                    if (!revealTransitioning) {
                                        drawContent()
                                    } else {
                                        val center = revealOrigin - guideTopLeft
                                        val farX = maxOf(center.x, size.width - center.x)
                                        val farY = maxOf(center.y, size.height - center.y)
                                        val t = guideReveal.value
                                        val radius = hypot(farX, farY) * t
                                        guideClipPath.reset()
                                        guideClipPath.addOval(
                                            Rect(
                                                center.x - radius,
                                                center.y - radius,
                                                center.x + radius,
                                                center.y + radius,
                                            ),
                                        )
                                        clipPath(guideClipPath) {
                                            drawRect(palette.bg)
                                            this@drawWithContent.drawContent()
                                        }
                                        // 与主构建 MainActivity.kt L1218-1234 完全一致的双层光环边缘
                                        val ringAlpha = ((1f - t) * 0.56f).coerceIn(0f, 0.56f)
                                        if (ringAlpha > 0.01f && radius > 2f) {
                                            drawCircle(
                                                color = palette.ink.copy(alpha = ringAlpha),
                                                radius = radius,
                                                center = center,
                                                style = Stroke(width = 2.4.dp.toPx()),
                                            )
                                            if (radius > 14.dp.toPx()) {
                                                drawCircle(
                                                    color = palette.ink.copy(alpha = ringAlpha * 0.35f),
                                                    radius = radius - 10.dp.toPx(),
                                                    center = center,
                                                    style = Stroke(width = 1.dp.toPx()),
                                                )
                                            }
                                        }
                                    }
                                },
                        ) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(palette.bg)
                                    .statusBarsPadding()
                                    .navigationBarsPadding(),
                            ) {
                                val showRun = stage == ContinuityStage.RUN ||
                                    (stage == ContinuityStage.EXITING_PREP_TO_RUN && prepExitProgress.value >= 0.58f)
                                if (showRun) {
                                    ContinuityRunScreen(
                                        request = session,
                                        onExit = ::closeSessionWithTransition,
                                    )
                                }

                                if (stage == ContinuityStage.PREP || stage == ContinuityStage.EXITING_PREP_TO_RUN) {
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                val p = prepExitProgress.value
                                                if (p > 0.0001f) {
                                                    translationY = -stageHeightPx * 1.14f * p
                                                    alpha = (1f - p * 0.65f).coerceIn(0f, 1f)
                                                }
                                            },
                                    ) {
                                        ContinuityPrepScreen(
                                            request = session,
                                            revealReady = prepRevealReady,
                                            exiting = stage == ContinuityStage.EXITING_PREP_TO_RUN || closingTransition,
                                            onExit = { prepExitDialogVisible = true },
                                            onConfirmStart = ::transitionPrepToRun,
                                        )
                                    }
                                }

                                // 准备页点击左下角「退出」或返回键时弹出按阶段定制的续态退出确认弹窗
                                AnimatedVisibility(
                                    visible = prepExitDialogVisible && stage == ContinuityStage.PREP,
                                    enter = fadeIn(tween(180)) + scaleIn(tween(220, easing = WizardMotion.EnterEasing), initialScale = 0.94f),
                                    exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = 0.96f),
                                ) {
                                    ContinuityExitConfirmDialog(
                                        step = null,
                                        inRestartPage = false,
                                        stepPhase = ContinuityStepPhase.READY,
                                        onDismiss = { prepExitDialogVisible = false },
                                        onConfirmExit = ::closeSessionWithTransition,
                                    )
                                }
                            }
                        }
                    }
                }

                // 重启返回后的自动闭环验收弹窗
                val pendingVerify = pendingPostReboot
                if (pendingVerify != null && activeSession == null) {
                    ContinuityPostRebootVerifyDialog(
                        pending = pendingVerify,
                        checking = postRebootChecking,
                        result = postRebootCheck,
                        onRecheck = {
                            scope.launch {
                                postRebootChecking = true
                                postRebootCheck = ContinuityFlashWorker.verifyPostReboot(context, pendingVerify)
                                postRebootChecking = false
                            }
                        },
                        onConfirmDone = {
                            ContinuityFlashWorker.completePostRebootClosure(context)
                            pendingPostReboot = null
                            postRebootCheck = null
                        },
                        onDismissLater = {
                            pendingPostReboot = null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ContinuityPostRebootVerifyDialog(
    pending: ContinuityPendingReboot,
    checking: Boolean,
    result: ContinuityPostRebootCheck?,
    onRecheck: () -> Unit,
    onConfirmDone: () -> Unit,
    onDismissLater: () -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!checking) onDismissLater() },
        properties = DialogProperties(
            dismissOnBackPress = !checking,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(24.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ContinuityMarkIcon(size = 34.dp, badgeStyle = true, spinning = checking)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (result?.passed == true) P.ink else P.soft)
                            .border(1.dp, if (result?.passed == true) P.ink else P.line, CircleShape)
                            .padding(horizontal = 9.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = when {
                                checking -> "重启后核验中"
                                result?.passed == true -> "续态验收通过"
                                else -> "待核查项"
                            },
                            color = if (result?.passed == true) P.inverse else P.sub,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = if (result?.passed == true) "续态构建已完成" else "续态构建重启核验",
                        color = P.ink,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            if (checking || result == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(16.dp))
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = P.ink, strokeWidth = 2.dp)
                    Text(
                        text = "正在核对活动槽位、${pending.managerDisplayName} 版本签名及真实 Root 能力…",
                        color = P.sub,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            } else {
                Text(
                    text = result.detail,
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
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    VerifyCheckLine("运行槽位", "${result.currentSlotLabel} 槽（预期 ${pending.expectedSlot} 槽）", result.slotMatched)
                    VerifyCheckLine("管理器", result.installedDisplay, result.managerMatched)
                    VerifyCheckLine("Root 能力", if (result.rootGranted) "uid=0 已验证" else "未确认授权", result.rootGranted)
                }
            }

            Spacer(Modifier.height(18.dp))
            if (result?.passed == true) {
                ContinuityDialogButton(
                    label = "确认完成",
                    primary = true,
                    onClick = onConfirmDone,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ContinuityDialogButton(
                        label = "稍后处理",
                        primary = false,
                        onClick = onDismissLater,
                        modifier = Modifier.weight(1f),
                    )
                    ContinuityDialogButton(
                        label = if (checking) "核验中…" else "重新复核",
                        primary = true,
                        onClick = { if (!checking) onRecheck() },
                        modifier = Modifier.weight(1.1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun VerifyCheckLine(label: String, value: String, ok: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = P.sub, fontSize = 12.sp)
        Text(
            text = "${if (ok) "✓" else "×"} $value",
            color = if (ok) P.ink else P.sub,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
