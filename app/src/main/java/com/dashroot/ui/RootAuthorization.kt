package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

private enum class AuthorizationDialog { AUTHORIZE, CHECKING, EXIT_CONFIRM }
internal enum class RootCheck { GRANTED, DENIED_OR_UNAVAILABLE, TIMED_OUT }

// Recreating the Activity/process must never repeat a real su invocation without a new tap.
private val safeDialogStateSaver = Saver<String, String>(
    save = { it },
    restore = ::restoredAuthorizationDialog,
)

/** Identity check for this app under an existing manager grant. */
internal suspend fun checkActualRoot(waitForUser: Boolean = false): RootCheck = withContext(Dispatchers.IO) {
    var process: Process? = null
    try {
        process = ProcessBuilder("su", "-c", "id -u").start()
        // 授权页要等用户在管理器里操作，给宽松上限；但也必须有上限，
        // 否则管理器弹窗没人处理时界面会永久停在"正在检测真实授权…"。
        val budget = if (waitForUser) TimeUnit.SECONDS.toNanos(90) else TimeUnit.SECONDS.toNanos(12)
        val deadline = System.nanoTime() + budget
        while (true) {
            currentCoroutineContext().ensureActive()
            if (process.waitFor(200, TimeUnit.MILLISECONDS)) break
            if (System.nanoTime() >= deadline) return@withContext RootCheck.TIMED_OUT
        }
        currentCoroutineContext().ensureActive()
        run {
            // id -u emits a short line. Read available bytes only so an inherited pipe cannot block us.
            val output = process.inputStream
            val bytes = ByteArray(minOf(output.available(), 4096))
            val count = if (bytes.isNotEmpty()) output.read(bytes) else 0
            val text = if (count > 0) String(bytes, 0, count, Charsets.UTF_8) else ""
            if (isRootIdentity(process.exitValue(), text)) RootCheck.GRANTED else RootCheck.DENIED_OR_UNAVAILABLE
        }
    } catch (_: IOException) {
        RootCheck.DENIED_OR_UNAVAILABLE
    } catch (_: SecurityException) {
        RootCheck.DENIED_OR_UNAVAILABLE
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        RootCheck.DENIED_OR_UNAVAILABLE
    } finally {
        process?.destroy()
    }
}

private fun recordAuthorizationEvent(context: Context, stage: Int, event: String) {
    val preferences = context.getSharedPreferences("root_authorization", Context.MODE_PRIVATE)
    preferences.edit()
        .putString("stage_${stage}_last_event", event)
        .putLong("stage_${stage}_last_time", System.currentTimeMillis())
        .apply()
    val description = when (event) {
        "manager_launch_attempt" -> "尝试打开所选管理器"
        "opened_manager" -> "已打开所选管理器，等待返回"
        "manager_launch_blocked" -> "系统阻止打开所选管理器"
        "manager_unavailable" -> "没有找到支持的管理器入口"
        "returned_from_manager" -> "已从管理器返回，等待用户确认"
        "root_uid_verified" -> "真实 su 检测确认 UID 为 0"
        "root_denied_or_unavailable" -> "真实 su 检测未确认授权"
        "root_check_timeout" -> "真实 su 检测超时"
        "flow_cancelled" -> "用户取消授权并退出流程"
        else -> "授权流程状态已更新"
    }
    // Shared single-writer queue preserves order with checkpoints without blocking Compose.
    JournalQueue.enqueue(context) { it.append("阶段 $stage · $description", "AUTH") }
}

internal fun launchRootManager(context: Context, manager: String): Boolean =
    launchFirstCandidate(managerComponents(manager)) { component ->
        try {
            context.startActivity(Intent.makeMainActivity(ComponentName(component.packageName, component.activityClass)))
            true
        } catch (failure: RuntimeException) {
            if (failure !is ActivityNotFoundException && failure !is SecurityException) return@launchFirstCandidate false
            // 高版本管理器若更换入口 Activity 类名或关闭旧入口导出，先通过系统公开启动 Intent 兜底；
            // Android 13+ 下系统限制查询时再改走 getLaunchIntentSenderForPackage。
            val fallbackIntent = runCatching {
                context.packageManager.getLaunchIntentForPackage(component.packageName)
            }.getOrNull()
            if (fallbackIntent != null) {
                try {
                    context.startActivity(fallbackIntent)
                    return@launchFirstCandidate true
                } catch (_: RuntimeException) { }
            }
            if (Build.VERSION.SDK_INT < 33) return@launchFirstCandidate false
            try {
                val launcher = context.packageManager.getLaunchIntentSenderForPackage(component.packageName)
                context.startIntentSender(launcher, null, 0, 0, 0)
                true
            } catch (_: IntentSender.SendIntentException) { false }
              catch (_: RuntimeException) { false }
        }
    }

/**
 * 授权页：单色极简常驻弹窗，等用户主动操作。
 *
 * 离开应用去管理器、再回到应用，都不算授权成功；只有点「已授权」才跑一次真实的 su 检测。
 * 检测没过就留在这一页，用户可以再跳一次或再点一次。
 */
@Composable
internal fun AuthorizationGate(
    manager: String,
    stage: Int,
    dark: Boolean,
    onAuthorized: suspend () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val displayName = remember(manager) { ManagerCatalog.findById(manager)?.displayName ?: manager }
    var dialogName by rememberSaveable(manager, stage, stateSaver = safeDialogStateSaver) {
        mutableStateOf(AuthorizationDialog.AUTHORIZE.name)
    }
    var notice by rememberSaveable(manager, stage) { mutableStateOf("") }
    val dialog = AuthorizationDialog.valueOf(dialogName)

    fun openManager() {
        recordAuthorizationEvent(context, stage, "manager_launch_attempt")
        if (launchRootManager(context, manager)) {
            recordAuthorizationEvent(context, stage, "opened_manager")
            notice = ""
        } else {
            recordAuthorizationEvent(context, stage, "manager_unavailable")
            notice = "未能打开 $displayName，请从桌面或最近任务手动打开。"
        }
    }

    LaunchedEffect(dialog) {
        if (dialog != AuthorizationDialog.CHECKING) return@LaunchedEffect
        when (checkActualRoot(waitForUser = true)) {
            RootCheck.GRANTED -> {
                recordAuthorizationEvent(context, stage, "root_uid_verified")
                onAuthorized()
            }
            RootCheck.DENIED_OR_UNAVAILABLE -> {
                recordAuthorizationEvent(context, stage, "root_denied_or_unavailable")
                notice = "未验证到本应用的 Root 权限。请在 $displayName 中允许 DashRoot 后重试。"
                dialogName = AuthorizationDialog.AUTHORIZE.name
            }
            RootCheck.TIMED_OUT -> {
                recordAuthorizationEvent(context, stage, "root_check_timeout")
                notice = "权限检测超时。请确认管理器中的授权请求已处理，然后重试。"
                dialogName = AuthorizationDialog.AUTHORIZE.name
            }
        }
    }

    val exiting = dialog == AuthorizationDialog.EXIT_CONFIRM
    val checking = dialog == AuthorizationDialog.CHECKING

    Dialog(
        onDismissRequest = {
            if (!checking) {
                dialogName = if (exiting) AuthorizationDialog.AUTHORIZE.name else AuthorizationDialog.EXIT_CONFIRM.name
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = !checking,
            dismissOnClickOutside = !checking,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardModifier = Modifier
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .dialogEnter()
        if (exiting) {
            AuthorizationExitCard(
                onContinue = { dialogName = AuthorizationDialog.AUTHORIZE.name },
                onExit = {
                    recordAuthorizationEvent(context, stage, "flow_cancelled")
                    onExit()
                },
                modifier = cardModifier,
            )
        } else {
            AuthorizationGateCard(
                displayName = displayName,
                stage = stage,
                dark = dark,
                checking = checking,
                notice = notice,
                onOpenManager = ::openManager,
                onConfirmAuthorized = {
                    notice = ""
                    dialogName = AuthorizationDialog.CHECKING.name
                },
                modifier = cardModifier,
            )
        }
    }
}

private data class AuthGuideStep(val index: String, val headline: String, val detail: String)

@Composable
private fun AuthorizationGateCard(
    displayName: String,
    stage: Int,
    dark: Boolean,
    checking: Boolean,
    notice: String,
    onOpenManager: () -> Unit,
    onConfirmAuthorized: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = P
    val steps = remember(displayName) {
        listOf(
            AuthGuideStep("1", "打开 $displayName", "点下方按钮跳转，或从桌面手动进入"),
            AuthGuideStep("2", "切换至超级用户页面", "在管理器底部导航进入授权列表"),
            AuthGuideStep("3", "授予 DashRoot 权限", "找到 DashRoot，点击并勾选超级用户"),
            AuthGuideStep("4", "返回并点击「已授权」", "回到本应用后由系统核验真实权限"),
        )
    }
    val openButtonLabel = "打开 $displayName"

    Surface(
        modifier = modifier
            .widthIn(max = 428.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line),
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            // 顶部紧凑状态眉栏：阶段胶囊 + 目标管理器标识，不照抄 ManagerGate 的大图标并排头
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(if (checking) palette.ink else palette.soft)
                        .border(1.dp, if (checking) palette.ink else palette.line, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (checking) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            color = palette.inverse,
                            strokeWidth = 1.6.dp,
                        )
                    } else {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(palette.ink))
                    }
                    Text(
                        text = if (checking) "正在核验授权" else "阶段 $stage · 权限核验",
                        color = if (checking) palette.inverse else palette.ink,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = displayName,
                    color = palette.sub,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(14.dp))

            Text(
                text = "请在 $displayName 中完成授权",
                color = palette.ink,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = "后续镜像读取与写入需要 Root 权限，请按以下顺序操作后返回验证。",
                color = palette.sub,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )

            Spacer(Modifier.height(16.dp))

            // 竖向轻节点时间轴步骤卡：一眼扫清 4 步动作
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.soft)
                    .border(1.dp, palette.line, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                steps.forEachIndexed { i, item ->
                    val isLast = i == steps.lastIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(
                            Modifier.fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(21.dp)
                                    .clip(CircleShape)
                                    .background(palette.card)
                                    .border(1.dp, palette.line, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = item.index,
                                    color = palette.ink,
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            if (!isLast) {
                                Box(
                                    Modifier
                                        .width(1.dp)
                                        .weight(1f)
                                        .padding(vertical = 3.dp)
                                        .background(palette.line),
                                )
                            }
                        }
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(bottom = if (isLast) 0.dp else 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = item.headline,
                                color = palette.ink,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = item.detail,
                                color = palette.sub,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
            }

            // 检测态或失败提示条（柔和展开，不顶乱主布局）
            LocalReveal(checking || notice.isNotBlank()) {
                Column(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(palette.soft)
                            .border(1.dp, palette.line, RoundedCornerShape(14.dp))
                            .padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        if (checking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                color = palette.ink,
                                strokeWidth = 1.8.dp,
                            )
                            Text(
                                text = "正在检测真实授权，请稍候…",
                                color = palette.ink,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        } else {
                            AssetIcon(
                                if (dark) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                                null,
                                Modifier.size(15.dp),
                            )
                            Text(
                                text = notice,
                                modifier = Modifier.weight(1f),
                                color = palette.ink,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            // 底部并排双药丸按钮（左：跳管理器，右：确认已授权）
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuthActionPill(
                    label = openButtonLabel,
                    primary = false,
                    enabled = !checking,
                    busy = false,
                    onClick = onOpenManager,
                    modifier = Modifier.weight(1f),
                )
                AuthActionPill(
                    label = if (checking) "检测中…" else "已授权",
                    primary = true,
                    enabled = !checking,
                    busy = checking,
                    onClick = onConfirmAuthorized,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AuthorizationExitCard(
    onContinue: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = P
    Surface(
        modifier = modifier
            .widthIn(max = 400.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.line),
        tonalElevation = 0.dp,
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(palette.soft)
                    .border(1.dp, palette.line, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 3.5.dp),
            ) {
                Text(
                    text = "中断确认",
                    color = palette.ink,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = "退出 Root 流程？",
                color = palette.ink,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(7.dp))
            Text(
                text = "此时取消将退出当前任务，已保存的备份与中间文件会保留。",
                color = palette.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AuthActionPill(
                    label = "继续授权",
                    primary = false,
                    enabled = true,
                    busy = false,
                    onClick = onContinue,
                    modifier = Modifier.weight(1f),
                )
                AuthActionPill(
                    label = "退出流程",
                    primary = true,
                    enabled = true,
                    busy = false,
                    onClick = onExit,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun AuthActionPill(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = P
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (!reducedMotion && pressed && enabled) 0.972f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "auth-pill-scale",
    )
    val bg = if (primary) palette.ink else palette.soft
    val fg = if (primary) palette.inverse else palette.ink
    val borderMod = if (primary) Modifier else Modifier.border(1.dp, palette.line, CircleShape)

    Box(
        modifier = modifier
            .heightIn(min = 46.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (enabled || busy) 1f else 0.48f
            }
            .clip(CircleShape)
            .background(bg)
            .then(borderMod)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                },
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = fg,
                    strokeWidth = 1.8.dp,
                )
            }
            Text(
                text = label,
                color = fg,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
