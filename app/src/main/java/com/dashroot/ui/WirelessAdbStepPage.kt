package com.dashroot.ui

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay

private tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}

/**
 * 独立 Composable 观察者：托管无线调试状态同步至流程步态，绝不增加 DashRootApp 寄存器占用。
 */
@Composable
internal fun WirelessAdbStepObserver(
    active: Boolean,
    stepState: String,
    onReady: (String) -> Unit,
    onBackToReady: () -> Unit,
) {
    val ui by WirelessAdbEngine.status.collectAsState()
    var lastHandledCancel by remember { mutableStateOf(ui.cancelSeq) }
    LaunchedEffect(active, ui.phase, ui.connectPort, ui.dashrootAuthorized, ui.cancelSeq, stepState) {
        if (!active) {
            lastHandledCancel = ui.cancelSeq
            return@LaunchedEffect
        }
        if (ui.ready) {
            onReady(
                ui.message.ifBlank {
                    "无线调试已就绪，并已为 DashRoot 自动授权。"
                },
            )
        } else if (ui.cancelSeq != lastHandledCancel) {
            lastHandledCancel = ui.cancelSeq
            if (stepState == "RUNNING") {
                onBackToReady()
            }
        }
    }
}

/**
 * 主流程中的「激活 Shizuku」步骤说明与结果还原页（严守纯黑白灰高反差主题色，绝不直接放置键盘）：
 * - 已配对设备点击「开始配对」后先在本页静默重连（最长 5 秒），成功直接切就绪态，全程不进配对页；
 * - 开发者选项未开启时不跳分屏，直接弹出简洁开启指引；
 * - 确认配对、校验 UID 2000 且自动授权后，撤掉键盘页并平滑切换回本页就绪态。
 */
@Composable
internal fun WirelessAdbStepPage(
    stepNumber: Int,
    totalSteps: Int,
    state: String,
    message: String,
    plannedCode: String,
    onRetryStartPairing: () -> Unit = {},
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by WirelessAdbEngine.status.collectAsState()
    val plan = plannedCode.ifBlank { "98260" }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()

    var resumeTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // 仅在未配对过的非分屏竖屏态轻提醒建议横屏，避免打断已配对设备的静默自动重连。
    var portraitHintDismissed by rememberSaveable { mutableStateOf(false) }
    var notifTick by remember { mutableIntStateOf(0) }
    val requestNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifTick++
        if (granted) {
            WorkflowGuard.syncKeepAlive(context)
        } else {
            WirelessPairingNotifier.openNotificationSettings(context)
        }
    }
    val notifAvailable = remember(context, resumeTick, notifTick) {
        WirelessPairingNotifier.isInteractiveChannelAvailable(context)
    }
    val hostWindow by WirelessWindowTracker.state.collectAsState()
    val inMultiWindow = remember(context, configuration, resumeTick, hostWindow.inMultiWindow) {
        hostWindow.inMultiWindow || context.findActivityOrNull()?.isInMultiWindowMode == true
    }
    LaunchedEffect(inMultiWindow) {
        WirelessAdbEngine.updateMultiWindowState(inMultiWindow)
    }
    val isPortrait = configuration.orientation == Configuration.ORIENTATION_PORTRAIT && !inMultiWindow
    val showPortraitHint = isPortrait &&
        !portraitHintDismissed &&
        !ui.ready &&
        !ui.hasPairedBefore &&
        !ui.pairingScreenOpen &&
        !ui.developerOptionsGuideVisible

    if (showPortraitHint) {
        PortraitOrientationHintDialog(onDismiss = { portraitHintDismissed = true })
    }

    if (ui.developerOptionsGuideVisible && !ui.ready) {
        DeveloperOptionsGuideDialog(
            resumeTick = resumeTick,
            onDismiss = { WirelessAdbEngine.dismissDeveloperOptionsGuide() },
            onConfirmedEnabled = {
                WirelessAdbEngine.dismissDeveloperOptionsGuide()
                onRetryStartPairing()
            },
        )
    }

    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "步骤 $stepNumber / $totalSteps",
            color = P.sub,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "激活 Shizuku",
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            color = P.ink,
            fontSize = 30.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.7).sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "内置无线调试通道，无需额外安装应用。",
            modifier = Modifier.fillMaxWidth(),
            color = P.sub,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        )
        Spacer(Modifier.height(16.dp))

        AnimatedContent(
            targetState = ui.ready,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    (fadeIn(tween(240, easing = WizardMotion.EnterEasing)) +
                        scaleIn(tween(240, easing = WizardMotion.EnterEasing), initialScale = 0.97f)) togetherWith
                        fadeOut(tween(150, easing = WizardMotion.ExitEasing))
                }
            },
            label = "wireless-step-card-swap",
        ) { isReady ->
            if (isReady) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(24.dp))
                        .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(P.ink)
                            .padding(horizontal = 15.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(P.inverse))
                        Text(
                            text = "无线调试已就绪",
                            color = P.inverse,
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(P.inverse.copy(alpha = 0.16f))
                                .padding(horizontal = 9.dp, vertical = 3.dp),
                        ) {
                            Text(
                                text = "已授权",
                                color = P.inverse,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    Text(
                        text = "已自动为 DashRoot 授予通道权限，可点击「下一步」获取临时 Root。",
                        color = P.sub,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SlotMetaPill(
                            label = "通道身份",
                            value = ui.uidSummary.ifBlank { "uid=2000" },
                            modifier = Modifier.weight(1f),
                        )
                        SlotMetaPill(
                            label = "静默恢复",
                            value = if (ui.hasWriteSecureSettings) "已授权" else "待授权",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (inMultiWindow) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .background(P.ink)
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(P.inverse)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "最后一步",
                                        color = P.ink,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                Text(
                                    text = "请把 DashRoot 切回全屏",
                                    color = P.inverse,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Text(
                                text = "配对已经完成！点击小窗顶部的放大/全屏按钮（或按住小窗底部横条向下拉开），恢复全屏后点击「下一步」即可继续。",
                                color = P.inverse.copy(alpha = 0.84f),
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            } else {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(24.dp))
                        .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val checking = ui.phase == WirelessAdbPhase.CHECKING || state == "RUNNING"
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(P.ink)
                            .padding(horizontal = 15.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = P.inverse,
                            )
                        } else {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(P.inverse)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "方案 $plan",
                                    color = P.ink,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        LocalSwap(
                            targetState = if (checking) {
                                "正在连接无线调试，连接成功后将自动继续"
                            } else {
                                "已配对设备将自动重连，首次配对支持分屏、小窗或通知栏"
                            },
                            modifier = Modifier.weight(1f),
                        ) { bannerCopy ->
                            Text(
                                text = bannerCopy,
                                color = P.inverse,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "操作步骤",
                            color = P.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        GuideStepItem(index = "1", text = "点击「开始配对」，已配对设备会自动静默重连")
                        GuideStepItem(index = "2", text = "若系统不支持设置分屏，切回 DashRoot 按提示拖成小窗")
                        GuideStepItem(index = "3", text = "打开「无线调试」并点配对码，填入 6 位数字即完成")
                    }

                    // 事前轻提示：开启通知便于切走后一键回跳，原生通知样式也支持直接输码（不拦截流程）
                    if (!checking && !notifAvailable) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(P.soft)
                                .border(1.dp, P.line, RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "建议开启通知（防迷路提醒）",
                                    color = P.ink,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "若设置全屏覆盖，可点通知直接回来看小窗教程；原生通知样式还可直接输码。",
                                    color = P.sub,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.5.sp,
                                )
                            }
                            PairingChipButton(
                                label = "开启通知",
                                enabled = true,
                                filled = false,
                                inverted = true,
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= 33 && !WorkflowGuard.hasNotificationPermission(context)) {
                                        requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        WirelessPairingNotifier.openNotificationSettings(context)
                                    }
                                },
                            )
                        }
                    }

                    if (message.isNotBlank() && state == "FAILED") {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(P.soft)
                                .border(1.5.dp, P.ink, RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(P.ink),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("!", color = P.inverse, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Text(
                                text = message,
                                color = P.ink,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideStepItem(index: String, text: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(P.ink),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                color = P.inverse,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Text(
            text = text,
            color = P.sub,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 独立键盘配对页面（自适应 50% 左右分屏、系统自由小窗 Freeform 与全屏防迷路引导）：
 * - 纯黑白灰单色高反差设计，带输入槽弹性动画与错误轻微横向提示；
 * - 宿主处于 RESUMED 且首帧布局完成后，发起一次分屏启动并由 WirelessWindowTracker 监测结果；
 * - 若检测到设置不支持分屏被全屏覆盖（`splitCoverDetected`），回退前台时绝不死循环再拉分屏，
 *   而是清晰提供「通知栏直输」与「系统小窗手势」两套傻瓜级指引。
 */
@Composable
internal fun WirelessAdbPairingScreen(
    plannedCode: String,
    onBackToIntro: () -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivityOrNull() }
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val ui by WirelessAdbEngine.status.collectAsState()
    val hostWindow by WirelessWindowTracker.state.collectAsState()
    var code by remember { mutableStateOf("") }
    var resumeTick by remember { mutableIntStateOf(0) }
    var notifTick by remember { mutableIntStateOf(0) }
    var showNotifOption by rememberSaveable { mutableStateOf(false) }
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val errorShake = remember { Animatable(0f) }

    val requestNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifTick++
        if (granted) {
            WorkflowGuard.syncKeepAlive(context)
        } else {
            WirelessPairingNotifier.openNotificationSettings(context)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val notifAvailable = remember(context, resumeTick, notifTick) {
        WirelessPairingNotifier.isInteractiveChannelAvailable(context)
    }
    val inMultiWindow = remember(activity, configuration, resumeTick, hostWindow.inMultiWindow) {
        hostWindow.inMultiWindow || activity?.isInMultiWindowMode == true
    }
    LaunchedEffect(inMultiWindow) {
        WirelessAdbEngine.updateMultiWindowState(inMultiWindow)
    }

    // 确认宿主处于前台 RESUMED 且首帧布局完成后，再消费一次启动事件（并记录相邻窗口基准）
    LaunchedEffect(ui.pendingSettingsLaunchSessionId, activity, resumeTick) {
        val sessionToLaunch = ui.pendingSettingsLaunchSessionId
        val isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (sessionToLaunch > 0L && isResumed) {
            withFrameNanos { }
            if (WirelessAdbEngine.consumePendingSettingsLaunch(sessionToLaunch)) {
                WirelessAdbEngine.openWirelessSettingsSplit(activity ?: context, preferAdjacent = true)
            }
        }
    }

    // 关键闭环：用户按小窗教程把 DashRoot 拖成小窗松手后，自动等动画落位再切回底层「无线调试」页面
    LaunchedEffect(inMultiWindow, ui.awaitingFreeformAutoOpen, ui.sessionId, ui.ready) {
        if (inMultiWindow && ui.awaitingFreeformAutoOpen && ui.pairingScreenOpen && !ui.ready) {
            delay(460L)
            if (WirelessAdbEngine.consumeFreeformAutoOpen(ui.sessionId)) {
                WirelessAdbEngine.openWirelessSettingsSplit(activity ?: context, preferAdjacent = false)
            }
        }
    }

    LaunchedEffect(ui.phase, ui.sessionId) {
        if (ui.phase == WirelessAdbPhase.ERROR || ui.phase == WirelessAdbPhase.READY) {
            code = ""
        }
        if (ui.phase == WirelessAdbPhase.ERROR && !reducedMotion) {
            errorShake.snapTo(0f)
            for (target in listOf(-8f, 7f, -4f, 0f)) {
                errorShake.animateTo(target, tween(45))
            }
        }
    }

    val inputBusy = ui.busySubmitting
    val canAcceptDigits = !inputBusy && ui.pairingPort > 0
    // 检测到系统设置不支持分屏、且当前用户仍处于全屏时，优先呈现清爽的「3 步切小窗教程」主画面，避免满屏灰键盘干扰
    val showFreeformTutorial = ui.splitCoverDetected && !inMultiWindow && !ui.ready && !inputBusy && ui.pairingPort <= 0
    val invertedBanner = ui.phase == WirelessAdbPhase.READY_FOR_CODE ||
        ui.phase == WirelessAdbPhase.ERROR ||
        inputBusy

    val bannerBg by animateColorAsState(
        targetValue = if (invertedBanner) P.ink else P.soft,
        animationSpec = tween(200),
        label = "pairing-banner-bg",
    )
    val bannerFg by animateColorAsState(
        targetValue = if (invertedBanner) P.inverse else P.ink,
        animationSpec = tween(200),
        label = "pairing-banner-fg",
    )
    val bannerSubFg by animateColorAsState(
        targetValue = if (invertedBanner) P.inverse.copy(alpha = 0.78f) else P.sub,
        animationSpec = tween(200),
        label = "pairing-banner-sub",
    )

    val badgeLabel = when {
        ui.phase == WirelessAdbPhase.NEED_ENABLE_WIFI_ADB -> "第 1 步"
        ui.phase == WirelessAdbPhase.NEED_TAP_PAIR -> "第 2 步"
        ui.phase == WirelessAdbPhase.READY_FOR_CODE -> "可输入"
        ui.phase == WirelessAdbPhase.PAIRING -> "验证中"
        ui.phase == WirelessAdbPhase.CONNECTING -> "连接中"
        ui.phase == WirelessAdbPhase.AUTHORIZING -> "授权中"
        ui.phase == WirelessAdbPhase.ERROR -> "请重试"
        else -> "等待中"
    }

    val bannerTitle = when {
        ui.phase == WirelessAdbPhase.NEED_ENABLE_WIFI_ADB -> "在底层设置打开「无线调试」"
        ui.phase == WirelessAdbPhase.NEED_TAP_PAIR -> "点「使用配对码配对设备」"
        ui.phase == WirelessAdbPhase.READY_FOR_CODE -> "输入看到的 6 位配对码"
        ui.phase == WirelessAdbPhase.PAIRING -> "正在验证配对码"
        ui.phase == WirelessAdbPhase.CONNECTING -> "正在建立连接"
        ui.phase == WirelessAdbPhase.AUTHORIZING -> "正在确认权限"
        ui.phase == WirelessAdbPhase.ERROR -> if (ui.hasPairedBefore && ui.connectPort > 0) "连接未完成，请重试" else "配对码有误，请重新输入"
        else -> "正在监听无线调试"
    }

    val detailText = when {
        ui.phase == WirelessAdbPhase.NEED_ENABLE_WIFI_ADB -> "若弹出网络信任框，请勾选始终允许。"
        ui.phase == WirelessAdbPhase.NEED_TAP_PAIR -> "无线调试已开，在设置里点配对码项继续。"
        ui.phase == WirelessAdbPhase.READY_FOR_CODE -> "端口 ${ui.pairingPort} 已就绪，输满 6 位自动提交。"
        ui.phase == WirelessAdbPhase.ERROR -> ui.message.ifBlank { "请核对当前 6 位数字后重新输入。" }
        else -> ui.message.ifBlank { "等待系统「无线调试」响应…" }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(P.bg),
    ) {
        // 自由小窗 / 极矮窗口下自动启用紧凑排版，确保 6 位输入槽与完整 3×4 键盘一屏可见不裁切
        val compact = maxHeight < 540.dp || maxWidth < 340.dp
        val hPad = if (compact) 11.dp else 16.dp
        val vPad = if (compact) 6.dp else 10.dp
        val blockGap = if (compact) 8.dp else 12.dp
        val slotHeight = if (compact) 40.dp else 48.dp
        val keyHeight = if (compact) 39.dp else 48.dp
        val keyGap = if (compact) 6.dp else 8.dp

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = hPad, vertical = vPad),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PairingChipButton(
                    label = if (compact) "← 返回" else "← 返回说明",
                    enabled = !inputBusy,
                    filled = false,
                    onClick = {
                        code = ""
                        onBackToIntro()
                    },
                )
                PairingChipButton(
                    label = when {
                        ui.splitCoverDetected || inMultiWindow -> if (compact) "打开设置" else "打开无线调试"
                        compact -> "分屏设置"
                        else -> "分屏打开设置"
                    },
                    enabled = !inputBusy,
                    filled = false,
                    onClick = {
                        WirelessAdbEngine.openWirelessSettingsSplit(
                            activity ?: context,
                            preferAdjacent = !ui.splitCoverDetected && !inMultiWindow,
                        )
                    },
                )
            }

            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = if (compact) 4.dp else 8.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showFreeformTutorial) {
                    FreeformSetupTutorial(
                        notifAvailable = notifAvailable,
                        showNotifOption = showNotifOption,
                        onToggleNotifOption = { showNotifOption = !showNotifOption },
                        onEnableNotif = {
                            if (Build.VERSION.SDK_INT >= 33 && !WorkflowGuard.hasNotificationPermission(context)) {
                                requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                WirelessPairingNotifier.openNotificationSettings(context)
                            }
                        },
                        onOpenSettingsForNotif = {
                            WirelessAdbEngine.openWirelessSettingsSplit(activity ?: context, preferAdjacent = false)
                        },
                    )
                } else {
                    Column(
                        Modifier
                            .widthIn(max = 460.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(blockGap),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                text = if (inMultiWindow) "小窗 / 同屏配对" else "无线调试配对",
                                modifier = Modifier.semantics { heading() },
                                color = P.ink,
                                fontSize = if (compact) 17.sp else 21.sp,
                                lineHeight = if (compact) 22.sp else 26.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.4).sp,
                            )
                            Text(
                                text = "方案 ${plannedCode.ifBlank { "98260" }}",
                                color = P.sub,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }

                        val bannerShape = RoundedCornerShape(if (compact) 14.dp else 16.dp)
                        val bannerBorderWidth = if (ui.phase == WirelessAdbPhase.ERROR) 2.dp else 1.5.dp
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(bannerShape)
                                .background(bannerBg)
                                .border(bannerBorderWidth, P.ink, bannerShape)
                                .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                                .padding(horizontal = if (compact) 11.dp else 13.dp, vertical = if (compact) 8.dp else 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (inputBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = bannerFg,
                                    )
                                } else {
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(if (invertedBanner) P.inverse else P.ink)
                                            .padding(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            text = badgeLabel,
                                            color = if (invertedBanner) P.ink else P.inverse,
                                            fontSize = 10.5.sp,
                                            lineHeight = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                LocalSwap(bannerTitle, modifier = Modifier.weight(1f)) { titleText ->
                                    Text(
                                        text = titleText,
                                        color = bannerFg,
                                        fontSize = if (compact) 12.5.sp else 13.sp,
                                        lineHeight = 17.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = detailText,
                                color = bannerSubFg,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                            )
                            if (ui.phase == WirelessAdbPhase.ERROR && ui.hasPairedBefore && ui.connectPort > 0) {
                                Spacer(Modifier.height(2.dp))
                                PairingChipButton(
                                    label = "重试建立连接",
                                    enabled = true,
                                    filled = true,
                                    onClick = { WirelessAdbEngine.retryConnectOnly(context) },
                                )
                            }
                        }

                        // 6 位数字输入槽（焦点描边过渡 + 落字弹性缩放 + 校验失败微抖动）
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .graphicsLayer { translationX = errorShake.value.dp.toPx() },
                            horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp),
                        ) {
                            repeat(6) { idx ->
                                val ch = code.getOrNull(idx)?.toString().orEmpty()
                                val filled = ch.isNotEmpty()
                                val focused = idx == code.length && canAcceptDigits
                                val slotShape = RoundedCornerShape(if (compact) 11.dp else 13.dp)
                                val slotBg by animateColorAsState(
                                    targetValue = if (filled) P.card else P.soft,
                                    animationSpec = tween(150),
                                    label = "slot-bg-$idx",
                                )
                                val slotBorder by animateColorAsState(
                                    targetValue = if (focused || filled) P.ink else P.line,
                                    animationSpec = tween(150),
                                    label = "slot-border-$idx",
                                )
                                val borderW by animateDpAsState(
                                    targetValue = if (focused || filled) 1.75.dp else 1.dp,
                                    animationSpec = tween(150),
                                    label = "slot-bw-$idx",
                                )
                                val digitScale by animateFloatAsState(
                                    targetValue = if (filled) 1f else 0.72f,
                                    animationSpec = if (reducedMotion) tween(0) else WizardMotion.PressSpring,
                                    label = "slot-digit-$idx",
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(slotHeight)
                                        .clip(slotShape)
                                        .background(slotBg)
                                        .border(borderW, slotBorder, slotShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (filled) {
                                        Text(
                                            text = ch,
                                            modifier = Modifier.graphicsLayer { scaleX = digitScale; scaleY = digitScale },
                                            color = P.ink,
                                            fontSize = if (compact) 17.sp else 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                    } else if (focused) {
                                        Box(
                                            Modifier
                                                .align(Alignment.BottomCenter)
                                                .padding(bottom = if (compact) 7.dp else 9.dp)
                                                .width(14.dp)
                                                .height(2.5.dp)
                                                .clip(RoundedCornerShape(50))
                                                .background(P.ink),
                                        )
                                    }
                                }
                            }
                        }

                        // 自绘 3×4 大号数字键盘（未发现配对端口时自然弱化提示，避免敲完无法提交）
                        val rows = listOf(
                            listOf("1", "2", "3"),
                            listOf("4", "5", "6"),
                            listOf("7", "8", "9"),
                            listOf("清空", "0", "退格"),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(keyGap)) {
                            rows.forEach { rowKeys ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(keyGap),
                                ) {
                                    rowKeys.forEach { key ->
                                        val isAction = key == "清空" || key == "退格"
                                        val keyEnabled = if (isAction) !inputBusy && code.isNotEmpty() else canAcceptDigits
                                        val keySource = remember { MutableInteractionSource() }
                                        val keyPressed by keySource.collectIsPressedAsState()
                                        val keyScale by animateFloatAsState(
                                            targetValue = if (keyPressed && keyEnabled && !reducedMotion) 0.96f else 1f,
                                            animationSpec = WizardMotion.PressSpring,
                                            label = "keypad-scale",
                                        )
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .height(keyHeight)
                                                .graphicsLayer {
                                                    scaleX = keyScale
                                                    scaleY = keyScale
                                                    alpha = if (keyEnabled) 1f else 0.45f
                                                }
                                                .clip(RoundedCornerShape(if (compact) 11.dp else 13.dp))
                                                .background(
                                                    when {
                                                        keyPressed && keyEnabled -> P.ink
                                                        isAction -> P.soft
                                                        else -> P.card
                                                    },
                                                )
                                                .border(1.dp, P.line, RoundedCornerShape(if (compact) 11.dp else 13.dp))
                                                .clickable(
                                                    enabled = keyEnabled,
                                                    interactionSource = keySource,
                                                    indication = null,
                                                    role = Role.Button,
                                                ) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    when (key) {
                                                        "清空" -> code = ""
                                                        "退格" -> if (code.isNotEmpty()) code = code.dropLast(1)
                                                        else -> if (code.length < 6) {
                                                            val next = code + key
                                                            code = next
                                                            if (next.length == 6) {
                                                                WirelessAdbEngine.submitPairingCode(context, next)
                                                            }
                                                        }
                                                    }
                                                },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = key,
                                                color = when {
                                                    keyPressed && keyEnabled -> P.inverse
                                                    isAction -> P.sub
                                                    else -> P.ink
                                                },
                                                fontSize = if (isAction) (if (compact) 12.sp else 13.sp) else (if (compact) 16.5.sp else 19.sp),
                                                fontWeight = if (isAction) FontWeight.Medium else FontWeight.SemiBold,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (!showFreeformTutorial) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = if (compact) 5.dp else 7.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (ui.pairingPort > 0) "配对端口 ${ui.pairingPort}" else if (ui.connectPort > 0) "调试端口 ${ui.connectPort}" else "等待无线调试端口…",
                        color = P.sub,
                        fontSize = 11.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "输满 6 位自动提交",
                        color = P.sub,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * 「先把 DashRoot 变成小窗」傻瓜级 3 步手势教程视图：
 * - 专为澎湃 OS 等系统设置不支持分屏的场景设计；
 * - 极简单色线框手势示意图 + 大白话 3 步编号；
 * - 一旦用户照做松手进入小窗，宿主自动感知并自动切回「无线调试」页面；
 * - 底部保留折叠的「通知栏直接输码（需原生通知样式）」备选入口。
 */
@Composable
private fun FreeformSetupTutorial(
    notifAvailable: Boolean,
    showNotifOption: Boolean,
    onToggleNotifOption: () -> Unit,
    onEnableNotif: () -> Unit,
    onOpenSettingsForNotif: () -> Unit,
) {
    val ink = P.ink
    val sub = P.sub
    val line = P.line
    val cardShape = RoundedCornerShape(24.dp)

    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(horizontal = 22.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(P.ink)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "设置不支持分屏 · 改用小窗",
                            color = P.inverse,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "先把 DashRoot 变成小窗",
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 22.sp,
                        lineHeight = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                    )
                    Text(
                        text = "变成小窗松手后，会自动帮你切回「无线调试」页面，直接敲 6 位数字即可。",
                        color = P.sub,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }

                // 极简单色线框手势示意：底边长滑至高处 → 往右拖进变大的小窗框
                Box(
                    Modifier
                        .size(width = 112.dp, height = 78.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(14.dp)),
                ) {
                    Canvas(Modifier.fillMaxSize().padding(8.dp)) {
                        val w = size.width
                        val h = size.height
                        // 底部手势横条
                        drawLine(
                            color = ink.copy(alpha = 0.45f),
                            start = Offset(w * 0.30f, h * 0.94f),
                            end = Offset(w * 0.70f, h * 0.94f),
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        // 右侧小窗目标虚线框
                        drawRoundRect(
                            color = ink.copy(alpha = 0.75f),
                            topLeft = Offset(w * 0.58f, h * 0.12f),
                            size = Size(w * 0.36f, h * 0.56f),
                            cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                            style = Stroke(
                                width = 1.6.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
                            ),
                        )
                        // 轨迹：从底边向上滑到高处再向右折入小窗
                        val path = androidx.compose.ui.graphics.Path().apply {
                            moveTo(w * 0.44f, h * 0.88f)
                            lineTo(w * 0.44f, h * 0.28f)
                            quadraticTo(w * 0.44f, h * 0.20f, w * 0.54f, h * 0.20f)
                            lineTo(w * 0.72f, h * 0.20f)
                        }
                        drawPath(
                            path = path,
                            color = ink,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                        )
                        // 终点圆点（手指松手处）
                        drawCircle(color = ink, radius = 3.2.dp.toPx(), center = Offset(w * 0.74f, h * 0.20f))
                        // 起点圆点
                        drawCircle(color = sub.copy(alpha = 0.7f), radius = 2.4.dp.toPx(), center = Offset(w * 0.44f, h * 0.88f))
                        // 小窗内横线示意
                        drawLine(
                            color = line,
                            start = Offset(w * 0.65f, h * 0.36f),
                            end = Offset(w * 0.87f, h * 0.36f),
                            strokeWidth = 1.5.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                FreeformTutorialStep(
                    index = "1",
                    title = "从屏幕最底端一直往上滑",
                    detail = "像切后台一样从底部边缘（手势条处）向上长滑到屏幕较高处，手指不要松开。",
                )
                FreeformTutorialStep(
                    index = "2",
                    title = "按住往右拖，等右侧小窗提示变大",
                    detail = "滑高后右侧会出现小窗提示，继续按住往右边拖，看到小窗提示明显变大。",
                )
                FreeformTutorialStep(
                    index = "3",
                    title = "松手进入小窗，自动跳回无线调试",
                    detail = "松手后本页会变成小窗并自动切回「无线调试」，点配对码后在小窗敲 6 位数字；配对完再放大回全屏即可。",
                )
            }
        }

        // 保留的通知栏方式备选入口（默认折叠，不干扰主线小窗引导）
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(18.dp))
                .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onToggleNotifOption),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "其他方式：通知栏直接输入配对码",
                    color = P.sub,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (showNotifOption) "收起" else "展开 ›",
                    color = P.sub,
                    fontSize = 12.sp,
                )
            }
            if (showNotifOption) {
                Text(
                    text = "适用于支持原生通知栏输入框的系统（澎湃 OS 默认通知样式不支持输入，需在系统设置改为原生通知样式后才可用）。",
                    color = P.sub,
                    fontSize = 11.5.sp,
                    lineHeight = 17.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!notifAvailable) {
                        PairingChipButton(
                            label = "开启通知",
                            enabled = true,
                            filled = false,
                            inverted = true,
                            onClick = onEnableNotif,
                        )
                    }
                    PairingChipButton(
                        label = "打开无线调试（走通知栏）",
                        enabled = true,
                        filled = false,
                        inverted = notifAvailable,
                        onClick = onOpenSettingsForNotif,
                    )
                }
            }
        }
    }
}

@Composable
private fun FreeformTutorialStep(index: String, title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(P.ink),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = index,
                color = P.inverse,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = P.ink,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = detail,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.5.sp,
            )
        }
    }
}

@Composable
private fun PairingChipButton(
    label: String,
    enabled: Boolean,
    filled: Boolean,
    inverted: Boolean = false,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.95f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "pairing-chip-scale",
    )
    val bgColor = when {
        inverted -> P.ink
        filled -> P.inverse
        else -> P.card
    }
    val borderColor = when {
        inverted -> P.ink
        filled -> P.inverse
        else -> P.line
    }
    val textColor = if (inverted) P.inverse else P.ink
    Box(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (!enabled) 0.5f else if (pressed) 0.86f else 1f
            }
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(50))
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (filled || inverted) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

/**
 * 静默检测到「开发者选项」未开启时弹出的极简教学弹窗（纯黑白灰高反差风格）。
 */
@Composable
private fun DeveloperOptionsGuideDialog(
    resumeTick: Int,
    onDismiss: () -> Unit,
    onConfirmedEnabled: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    var checkTick by remember { mutableIntStateOf(0) }
    var showStillOffHint by remember { mutableStateOf(false) }

    val devEnabled = remember(resumeTick, checkTick) {
        isDeveloperOptionsEnabled(context)
    }
    LaunchedEffect(devEnabled) {
        if (devEnabled) showStillOffHint = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 450.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                .padding(24.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.ink)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (devEnabled) "已检测到开启" else "前置步骤",
                    color = P.inverse,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (devEnabled) "开发者选项已开启" else "请先开启开发者选项",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
            )
            Spacer(Modifier.height(6.dp))
                Text(
                    text = if (devEnabled) {
                        "已检测到本机开发者选项开启，点下方即可继续配对。"
                    } else {
                        "未开启时无法打开「无线调试」，请按 3 步开启："
                    },
                    color = P.sub,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )

            LocalReveal(!devEnabled) {
                Column(Modifier.padding(top = 14.dp)) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(18.dp))
                            .padding(horizontal = 15.dp, vertical = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        GuideStepItem(index = "1", text = "点下方「前往关于本机」（或设置 → 关于平板）")
                        GuideStepItem(index = "2", text = "找到「软件版本 / 版本号」，连续点击 7 次")
                        GuideStepItem(index = "3", text = "看到「处于开发者模式」后返回，点「继续配对」")
                    }
                }
            }

            LocalReveal(showStillOffHint && !devEnabled) {
                Row(
                    Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(P.soft)
                        .border(1.5.dp, P.ink, RoundedCornerShape(14.dp))
                        .padding(horizontal = 13.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(P.ink),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("!", color = P.inverse, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        text = "暂未检测到开启，请先连点「软件版本」7 次后再试。",
                        color = P.ink,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!devEnabled) {
                    val goSource = remember { MutableInteractionSource() }
                    val goPressed by goSource.collectIsPressedAsState()
                    val goScale by animateFloatAsState(
                        targetValue = if (goPressed && !reducedMotion) 0.965f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "dev-guide-go-scale",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
                            .graphicsLayer {
                                scaleX = goScale
                                scaleY = goScale
                                alpha = if (goPressed) 0.86f else 1f
                            }
                            .clip(RoundedCornerShape(50))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(50))
                            .clickable(
                                interactionSource = goSource,
                                indication = null,
                                role = Role.Button,
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                openDeviceInfoSettings(context)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "前往关于本机",
                            color = P.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                val okSource = remember { MutableInteractionSource() }
                val okPressed by okSource.collectIsPressedAsState()
                val okScale by animateFloatAsState(
                    targetValue = if (okPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "dev-guide-ok-scale",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = okScale
                            scaleY = okScale
                            alpha = if (okPressed) 0.86f else 1f
                        }
                        .clip(RoundedCornerShape(50))
                        .background(P.ink)
                        .clickable(
                            interactionSource = okSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            checkTick++
                            if (isDeveloperOptionsEnabled(context)) {
                                showStillOffHint = false
                                onConfirmedEnabled()
                            } else {
                                showStillOffHint = true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (devEnabled) "继续配对" else "已开启，继续配对",
                        color = P.inverse,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .clickable(role = Role.Button) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDismiss()
                    }
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂不开启",
                    color = P.sub,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/**
 * 抵达「激活 Shizuku」页面时检测到竖屏所弹出的建议横屏弹窗（纯黑白灰单色风格，点击「好的」即关闭）。
 */
@Composable
private fun PortraitOrientationHintDialog(onDismiss: () -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(24.dp),
        ) {
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(P.ink)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "横屏建议",
                    color = P.inverse,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "建议旋转至横屏再配对",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "横屏下分屏或小窗对照输码更顺手，也可继续竖屏或通过通知栏操作。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(18.dp))

            val okSource = remember { MutableInteractionSource() }
            val okPressed by okSource.collectIsPressedAsState()
            val okScale by animateFloatAsState(
                targetValue = if (okPressed && !reducedMotion) 0.965f else 1f,
                animationSpec = WizardMotion.PressSpring,
                label = "portrait-hint-ok-scale",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .graphicsLayer {
                        scaleX = okScale
                        scaleY = okScale
                        alpha = if (okPressed) 0.86f else 1f
                    }
                    .clip(RoundedCornerShape(50))
                    .background(P.ink)
                    .clickable(
                        interactionSource = okSource,
                        indication = null,
                        role = Role.Button,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "好的",
                    color = P.inverse,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
