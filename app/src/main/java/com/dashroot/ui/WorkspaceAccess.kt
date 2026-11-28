package com.dashroot.ui

import android.animation.ValueAnimator
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object WorkspacePaths {

    /** 逐级创建，顺序即调用顺序；任何一级失败都立刻抛出，不做静默跳过。 */
    private fun createInOrder(vararg dirs: File) {
        for (dir in dirs) {
            check(dir.isDirectory || dir.mkdirs()) { "无法创建目录：" + dir.absolutePath }
        }
    }
    /** 所有步骤的日志都进这一个目录；导出只是把它只读打包一份。 */
    const val LOG_DIR = "Log"

    /** 旧版本用中文目录名存日志，prepare() 会把它整包搬到 LOG_DIR/legacy。 */
    const val LEGACY_LOG_DIR = "日志"

    @Suppress("DEPRECATION")
    fun root(): File = File(Environment.getExternalStorageDirectory(), "TempFiles")

    fun logDir(): File = File(root(), LOG_DIR)

    fun hasAccess(context: Context): Boolean = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun prepare(context: Context): File {
        check(hasAccess(context)) { "本次操作需要文件访问权限" }
        val root = root()
        // 顺序固定：根目录 → 原厂素材 → 重签产物 → 补丁产物 → 最终产物，最后是日志与报告。
        // 后续步骤按这套目录约定读写，缺一个就会让上下游对不上。
        createInOrder(
            root,
            File(root, ExportSlotTag.FACTORY_DIR),
            File(root, "ReSignedImage"),
            File(root, "PatchedImage"),
            File(root, "FinalProduct"),
            File(root, LOG_DIR),
            File(root, LOG_DIR + "/export"),
            File(root, "报告"),
        )
        migrateLegacyLogs(root)
        check(root.canWrite()) { "工作目录不可写" }
        return root
    }

    /** 老版本把日志放在 TempFiles/日志；这里整包搬进 Log/legacy，搬完删空目录。 */
    @Synchronized
    private fun migrateLegacyLogs(root: File) {
        val legacy = File(root, LEGACY_LOG_DIR)
        if (!legacy.isDirectory) return
        val moved = runCatching {
            val target = File(File(root, LOG_DIR), "legacy")
            check(target.isDirectory || target.mkdirs()) { "无法创建 Log/legacy" }
            var count = 0
            legacy.listFiles()?.forEach { child ->
                val destination = File(target, child.name)
                if (destination.exists()) return@forEach
                if (child.renameTo(destination)) count++
                else {
                    // 跨目录重命名失败时退回复制，保证旧日志不丢。
                    child.copyRecursively(destination, overwrite = false)
                    child.deleteRecursively()
                    count++
                }
            }
            count
        }.getOrElse { 0 }
        // 搬空了就把旧目录删掉，设备上只留一个 Log。
        runCatching { if (legacy.listFiles().isNullOrEmpty()) legacy.delete() }
    }
}

/** From the current action, ask Android for access and check the real grant on return. */
@Composable
internal fun rememberWorkspacePermissionRequest(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val result by rememberUpdatedState(onResult)
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        result(WorkspacePaths.hasAccess(context))
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        result(WorkspacePaths.hasAccess(context))
    }
    return {
        if (WorkspacePaths.hasAccess(context)) result(true)
        else try {
            if (Build.VERSION.SDK_INT >= 30) {
                val appUri = Uri.parse("package:${context.packageName}")
                try {
                    settings.launch(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, appUri))
                } catch (_: android.content.ActivityNotFoundException) {
                    settings.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                val prefs = context.getSharedPreferences("workspace_access", Context.MODE_PRIVATE)
                val activity = context as? android.app.Activity
                if (prefs.getBoolean("asked", false) && activity != null &&
                    !activity.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                    settings.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                } else {
                    prefs.edit().putBoolean("asked", true).apply()
                    permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
            }
        } catch (_: RuntimeException) {
            result(false)
        }
    }
}

/** Shared by settings; returning from system settings refreshes real grant state. */
@Composable
internal fun WorkspacePreparationCard() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var refresh by remember { mutableIntStateOf(0) }
    var storage by remember { mutableStateOf(WorkspacePaths.hasAccess(context)) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var notifications by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refresh) {
        storage = WorkspacePaths.hasAccess(context)
        notifications = (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        if (notifications) WorkflowGuard.syncKeepAlive(context)
        ready = false
        error = ""
        if (storage) {
            val result = withContext(Dispatchers.IO) { runCatching { WorkspacePaths.prepare(context) } }
            ready = result.isSuccess
            error = result.exceptionOrNull()?.message.orEmpty()
        }
    }
    val openStorage = rememberWorkspacePermissionRequest { refresh++ }
    val openNotificationSettings = {
        try {
            settings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        } catch (_: RuntimeException) {
            error = "无法打开通知设置，请稍后从系统设置中开启。"
        }
    }
    val requestNotifications = {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    WorkspaceEnvironmentCardContent(
        storageGranted = storage,
        workspaceReady = ready,
        workspacePath = WorkspacePaths.root().absolutePath,
        workspaceError = error,
        notificationsEnabled = notifications,
        onStorageAction = { if (!storage) openStorage() else refresh++ },
        onEnableNotifications = requestNotifications,
        onOpenNotificationSettings = openNotificationSettings,
    )
}

@Composable
internal fun WorkspaceEnvironmentCardContent(
    storageGranted: Boolean,
    workspaceReady: Boolean,
    workspacePath: String,
    workspaceError: String,
    notificationsEnabled: Boolean,
    onStorageAction: () -> Unit,
    onEnableNotifications: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val allReady = storageGranted && workspaceReady && notificationsEnabled
    val cardShape = RoundedCornerShape(22.dp)
    val summaryBg by animateColorAsState(
        targetValue = if (allReady) P.ink else P.soft,
        animationSpec = tween(220),
        label = "env-summary-bg",
    )
    val summaryFg by animateColorAsState(
        targetValue = if (allReady) P.inverse else P.ink,
        animationSpec = tween(220),
        label = "env-summary-fg",
    )

    Column(
        modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(P.card)
            .border(1.dp, P.line, cardShape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("权限与工作目录", color = P.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("管理镜像存储目录与后台保活状态", color = P.sub, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(summaryBg)
                    .border(1.dp, if (allReady) P.ink else P.line, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (allReady) P.inverse else P.sub),
                )
                Text(
                    if (allReady) "环境就绪" else "待完善",
                    color = summaryFg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 560.dp
            if (sideBySide) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WorkspaceStorageTile(
                        storageGranted = storageGranted,
                        workspaceReady = workspaceReady,
                        workspacePath = workspacePath,
                        workspaceError = workspaceError,
                        onAction = onStorageAction,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    WorkspaceNotificationTile(
                        notificationsEnabled = notificationsEnabled,
                        onEnable = onEnableNotifications,
                        onOpenSettings = onOpenNotificationSettings,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    WorkspaceStorageTile(
                        storageGranted = storageGranted,
                        workspaceReady = workspaceReady,
                        workspacePath = workspacePath,
                        workspaceError = workspaceError,
                        onAction = onStorageAction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    WorkspaceNotificationTile(
                        notificationsEnabled = notificationsEnabled,
                        onEnable = onEnableNotifications,
                        onOpenSettings = onOpenNotificationSettings,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceStorageTile(
    storageGranted: Boolean,
    workspaceReady: Boolean,
    workspacePath: String,
    workspaceError: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileShape = RoundedCornerShape(16.dp)
    val badgeText = when {
        !storageGranted -> "未授权"
        workspaceReady -> "已就绪"
        workspaceError.isNotEmpty() -> "异常"
        else -> "检查中"
    }
    Column(
        modifier
            .clip(tileShape)
            .background(P.soft)
            .border(1.dp, P.line, tileShape)
            .padding(15.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("文件访问与目录", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                WorkspaceStatusTag(text = badgeText, active = storageGranted && workspaceReady)
            }
            Text(
                when {
                    !storageGranted -> "开启文件访问后，将自动创建镜像素材、报告与日志目录；原厂镜像存放在 FactoryImage。"
                    workspaceError.isNotEmpty() -> workspaceError
                    workspaceReady -> "镜像素材、原厂备份与导出日志均保存在以下目录："
                    else -> "正在核对工作目录结构…"
                },
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.5.sp,
            )
            if (storageGranted && workspaceReady) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text(
                        workspacePath,
                        color = P.ink,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        WorkspacePillButton(
            label = if (!storageGranted) "开启文件访问" else "重新检查目录",
            primary = !storageGranted,
            onClick = onAction,
        )
    }
}

@Composable
private fun WorkspaceNotificationTile(
    notificationsEnabled: Boolean,
    onEnable: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileShape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(tileShape)
            .background(P.soft)
            .border(1.dp, P.line, tileShape)
            .padding(15.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("通知与后台保活", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                WorkspaceStatusTag(text = if (notificationsEnabled) "常驻中" else "未开启", active = notificationsEnabled)
            }
            Text(
                if (notificationsEnabled) {
                    "后台保活通知已常驻运行，切出应用或息屏时可有效降低被系统回收的风险。"
                } else {
                    "开启通知后可挂起常态后台保活通知，避免提取或写入阶段切出时被系统回收。"
                },
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.5.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        if (notificationsEnabled) {
            WorkspacePillButton(
                label = "管理通知设置",
                primary = false,
                onClick = onOpenSettings,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                WorkspacePillButton(label = "开启通知", primary = true, onClick = onEnable)
                WorkspacePillButton(label = "通知设置", primary = false, onClick = onOpenSettings)
            }
        }
    }
}

@Composable
private fun WorkspaceStatusTag(text: String, active: Boolean) {
    val bg = if (active) P.ink else P.card
    val fg = if (active) P.inverse else P.sub
    val borderColor = if (active) P.ink else P.line
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            Modifier
                .size(5.dp)
                .clip(CircleShape)
                .background(if (active) P.inverse else P.sub.copy(alpha = 0.7f)),
        )
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun WorkspacePillButton(
    label: String,
    primary: Boolean,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.955f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "workspace-pill-scale",
    )
    val bg = if (primary) P.ink else P.card
    val fg = if (primary) P.inverse else P.ink
    val borderColor = if (primary) P.ink else P.line
    Box(
        Modifier
            .heightIn(min = 36.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (pressed) 0.86f else 1f
            }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, borderColor, CircleShape)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
    }
}
