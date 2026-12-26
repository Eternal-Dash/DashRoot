package com.dashroot.ui

import android.animation.ValueAnimator
import android.os.SystemClock
import android.system.Os
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * 建立临时会话这一页只负责展示。动作统一走底部那颗黑底按钮，
 * 页面里不再放第二条岔路：默认按"设备还没有 Root"来处理。
 *
 * 进度条采用 20 秒时间节奏曲线（脱离底层日志的突然跳变）：
 *   - 0 → 20 秒平滑推进，20 秒整正好停在 94%；
 *   - 若 20 秒内提前完成，从当前位置疾速推满至 100% 再优雅收起；
 *   - 若超过 20 秒尚未完成，稳稳停在 94%（保持流光呼吸），完成瞬间疾速冲线 100%。
 */
@Composable
internal fun TempSessionPage(
    manager: String,
    stage: Int,
    state: String,
    message: String,
    progress: Float,
    stepNumber: Int = if (stage == 1) 2 else 1,
    totalSteps: Int = if (stage == 1) 6 else 4,
    taskSlot: String = "",
    plannedCode: String = "",
    needsShizuku: Boolean = false,
) {
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }

    // 实时感知本机命中的后端方案（自动匹配或设置页手动强选），用于展示与适配进度条节奏。
    val overrideState by SessionBackendPrefs.state.collectAsState()
    val liveSessionRun by TempSessionWorker.status.collectAsState()
    var resolvedPlan by remember { mutableStateOf<ResolvedSessionPlan?>(null) }
    LaunchedEffect(overrideState) {
        resolvedPlan = withContext(Dispatchers.IO) {
            val loaded = SessionBackendPrefs.load(context)
            val uname = runCatching { Os.uname()?.release.orEmpty() }.getOrDefault("")
            val isPortedRom = SessionProfileCatalog.isPortedTargetDevice(readDeviceFacts(context))
            val backends = SessionProfileCatalog.discoverBackends(File(context.applicationInfo.nativeLibraryDir))
            val profiles = SessionProfileCatalog.scanAllProfiles(context)
            SessionProfileCatalog.resolvePlan(
                uname = uname,
                backends = backends,
                profiles = profiles,
                override = loaded,
                securityPatch = android.os.Build.VERSION.SECURITY_PATCH,
                isPortedRom = isPortedRom,
            )
        }
    }
    val activeBackendKind = liveSessionRun.backendKind ?: resolvedPlan?.backend?.kind
    val resolvedCode = plannedCode.ifBlank { resolvedPlan?.planCode.orEmpty() }.ifBlank { "43499" }
    val usesWireless = needsShizuku || activeBackendKind == TempSessionBackendKind.TB322_EXT || activeBackendKind == TempSessionBackendKind.RE98260
    val wirelessState by WirelessAdbEngine.status.collectAsState()
    val pacingMillis = TempSessionBackendRegistry.pacingMillisOf(activeBackendKind)
    val latestTelemetryProgress by rememberUpdatedState(progress)

    val initialPreviewProgress = if (state == "RUNNING" && progress > 0.005f) {
        progress.coerceIn(0f, WizardMotion.TempRootHoldProgress)
    } else 0f
    val paced = remember(stage) { Animatable(initialPreviewProgress) }
    var wasRunning by remember(stage) { mutableStateOf(state == "RUNNING") }
    var finishSprinting by remember(stage) { mutableStateOf(false) }
    var elapsedSec by remember(stage) {
        mutableIntStateOf(
            if (state == "RUNNING" && initialPreviewProgress > 0f) {
                (initialPreviewProgress / WizardMotion.TempRootHoldProgress * (pacingMillis / 1000f)).roundToInt()
            } else 0
        )
    }

    LaunchedEffect(state, pacingMillis) {
        val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
        when (state) {
            "RUNNING" -> {
                finishSprinting = false
                val startFraction = if (wasRunning) paced.value else 0f
                if (!wasRunning) {
                    paced.snapTo(0f)
                    elapsedSec = 0
                }
                wasRunning = true
                val startTime = SystemClock.elapsedRealtime() -
                    (startFraction / WizardMotion.TempRootHoldProgress * pacingMillis).toLong()
                // GhostLock 沿用 20s 曲线；扩展后端（如 libtb322root.so）使用 45s 曲线并与真实 stdout 遥测里程碑取大融合，
                // 保持相同的平滑流光与 94% 呼吸停驻体验，完成瞬间疾速冲线 100%。
                while (true) {
                    val elapsed = (SystemClock.elapsedRealtime() - startTime).coerceAtLeast(0L)
                    elapsedSec = (elapsed / 1000L).toInt()
                    val scaledElapsed = if (pacingMillis > 0L) {
                        (elapsed * WizardMotion.TempRootPacedMillis / pacingMillis).coerceAtMost(WizardMotion.TempRootPacedMillis)
                    } else elapsed
                    val timeTarget = WizardMotion.tempRootPacedProgress(scaledElapsed)
                    val telemetryTarget = if (activeBackendKind == TempSessionBackendKind.TB322_EXT || activeBackendKind == TempSessionBackendKind.RE98260) {
                        latestTelemetryProgress.coerceIn(0f, WizardMotion.TempRootHoldProgress)
                    } else 0f
                    val target = maxOf(timeTarget, telemetryTarget)
                    if (target > paced.value) paced.snapTo(target)
                    delay(
                        if (paced.value >= WizardMotion.TempRootHoldProgress && elapsed >= pacingMillis) 1000L
                        else if (reducedMotion) 250L
                        else 120L,
                    )
                }
            }
            "DONE" -> {
                if (wasRunning) {
                    wasRunning = false
                    finishSprinting = true
                    if (reducedMotion) {
                        paced.snapTo(1f)
                    } else {
                        paced.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = WizardMotion.TempRootFinishSprintMillis,
                                easing = WizardMotion.EnterEasing,
                            ),
                        )
                        delay(WizardMotion.TempRootFinishHoldMillis)
                    }
                    finishSprinting = false
                } else {
                    paced.snapTo(1f)
                    finishSprinting = false
                }
            }
            else -> {
                wasRunning = false
                finishSprinting = false
                paced.snapTo(0f)
            }
        }
    }

    val showProgress = state == "RUNNING" || finishSprinting
    val displayedProgress = paced.value.coerceIn(0f, 1f)
    val percent = if (finishSprinting && displayedProgress >= 0.995f) 100
    else (displayedProgress * 100f).roundToInt().coerceIn(0, if (finishSprinting) 100 else 94)

    val bodyCopy = when (state) {
        "DONE" -> when {
            message.contains("已有 Root") -> message
            stage == 1 -> "临时 Root 已就绪，下一步为 DashRoot 授予权限。"
            else -> "临时 Root 已就绪，下一步开始修补管理器镜像。"
        }
        "RUNNING" -> if (message.isNotBlank()) message else "正在建立临时会话…"
        "WAIT_STORAGE" -> "等待文件访问授权后继续。"
        "FAILED" -> message.ifBlank { "临时 Root 未完成，请重试。" }
        else -> if (stage == 2) {
            "重启后临时 Root 已失效，点击下方按钮重新获取后即可继续。"
        } else {
            "准备就绪，点击下方按钮开始获取 $manager 临时 Root。"
        }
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
            text = "获取临时 Root",
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            color = P.ink,
            fontSize = 30.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.7).sp,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "等待本阶段的 Root 环境就绪",
            modifier = Modifier.fillMaxWidth(),
            color = P.sub,
            fontSize = 14.sp,
            lineHeight = 22.sp,
        )
        Spacer(Modifier.height(18.dp))

        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .animateContentSize(animationSpec = WizardMotion.ContentSizeSpring)
                .padding(22.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                StatusBadgePill(state)
                if (showProgress) {
                    val mins = elapsedSec / 60
                    val secs = elapsedSec % 60
                    val timerText = "%02d:%02d".format(mins, secs)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!finishSprinting) {
                            Text(
                                text = timerText,
                                color = P.sub,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        Text(
                            text = if (finishSprinting) "$percent%" else "约 $percent%",
                            color = P.ink,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))

            val planDisplay = buildString {
                append(resolvedCode)
                if (resolvedPlan?.backendForced == true) append(" · 手动")
            }
            val channelDisplay = when {
                !usesWireless -> "内置直连"
                wirelessState.ready -> "无线调试已就绪"
                else -> "待激活无线调试"
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SlotMetaPill(
                    label = "选用方案",
                    value = planDisplay,
                    modifier = Modifier.weight(1f),
                )
                SlotMetaPill(
                    label = "执行通道",
                    value = channelDisplay,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(14.dp))

            LocalSwap(bodyCopy, modifier = Modifier.fillMaxWidth()) { text ->
                Text(text, color = P.ink.copy(alpha = 0.85f), fontSize = 14.sp, lineHeight = 22.sp)
            }
            Spacer(Modifier.height(14.dp))

            // 仅 KernelSU 流程在模块加载时可能自动拉起管理器；SukiSU Nova 实测不会自动跳转，隐藏该提示条。
            val showAutoJumpNotice = remember(manager) {
                ManagerCatalog.findById(manager)?.kind != ManagerKind.SUKISU_NOVA
            }
            if (showAutoJumpNotice) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(P.soft)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssetIcon(
                        id = if (P == Dark) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                        description = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "完成后会跳转 $manager，跳转后请切回本应用。",
                        color = P.ink,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // 进度区只在自己那块地方平滑撑开与收起；完成时会先疾速推满 100% 再柔和收起。
            LocalReveal(showProgress) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(18.dp))
                    SmoothProgressBar(
                        progress = displayedProgress.coerceAtLeast(0.01f),
                        running = state == "RUNNING",
                        done = finishSprinting && displayedProgress >= 0.995f,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (finishSprinting) {
                            "临时 Root 已就绪 · 100%"
                        } else {
                            "已完成约 $percent% · 过程中请保持屏幕常亮、不要切走"
                        },
                        color = P.sub,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }

            LocalReveal(state == "READY" || state == "FAILED") {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = if (stage == 1) {
                            "完成时间在 20 秒左右。临时 Root 就绪后，下一步可为 DashRoot 授予权限。"
                        } else {
                            "完成时间在 20 秒左右。临时 Root 就绪后，随后直接进入下一步。"
                        },
                        color = P.sub,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                    )
                }
            }

            if (taskSlot.isNotBlank()) {
                Spacer(Modifier.height(16.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(P.line))
                Spacer(Modifier.height(12.dp))
                SlotMetaPill(
                    label = "目标运行槽",
                    value = if (taskSlot == "A" || taskSlot == "B") "$taskSlot 槽" else taskSlot,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
