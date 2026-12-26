package com.dashroot.ui

import android.animation.ValueAnimator
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class OnboardingPermissions(val files: Boolean, val notifications: Boolean) {
    /**
     * 只有文件访问是硬前置：没有它连工作目录都建不出来。
     * 通知是可选项——拒绝通知只影响后台进度提示，不该把用户挡在引导页。
     */
    val complete get() = files
}

private fun onboardingNotificationsEnabled(context: Context): Boolean =
    (Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true

internal fun readOnboardingPermissions(context: Context) =
    OnboardingPermissions(WorkspacePaths.hasAccess(context), onboardingNotificationsEnabled(context))

@Composable
internal fun OnboardingPermissionGroup(
    permissions: OnboardingPermissions,
    networkStatus: OnboardingNetworkStatus,
    workspaceError: Boolean,
    actionsEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    var notificationRequested by rememberSaveable { mutableStateOf(false) }
    var notificationError by rememberSaveable { mutableStateOf(false) }
    var networkSettingsError by rememberSaveable { mutableStateOf(false) }
    val askFiles = rememberWorkspacePermissionRequest { onRefresh() }
    val notificationSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { onRefresh() }
    val notificationRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onRefresh() }

    fun askNotifications() {
        notificationError = false
        try {
            if (!notificationRequested && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationRequested = true
                notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                notificationSettings.launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }
        } catch (_: RuntimeException) {
            notificationError = true
            onRefresh()
        }
    }

    fun askWifi() {
        networkSettingsError = !OnboardingNetworkChecker.openWifiSettings(context)
        onRefresh()
    }

    Column(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(20.dp))
                .padding(horizontal = 15.dp, vertical = 2.dp),
        ) {
            PermissionRow("文件访问", "读取镜像并写入工作目录", "开启访问", permissions.files,
                actionsEnabled, onClick = askFiles)
            HorizontalDivider(color = P.line)
            PermissionRow("通知", "显示后台任务进度（可选）", "开启通知", permissions.notifications,
                actionsEnabled, onClick = ::askNotifications)
            HorizontalDivider(color = P.line)
            PermissionRow(
                title = "网络连接",
                description = "用于方案更新与云端校验（可选）",
                action = "开启 Wi-Fi",
                granted = networkStatus.isConnected,
                available = actionsEnabled,
                grantedLabel = networkStatus.statusBadge,
                onClick = ::askWifi,
            )
        }
        // 错误优先级高于普通可选提示，避免工作目录异常被通知提示掩盖。
        val note = when {
            permissions.files && workspaceError -> "工作目录准备失败，可在设置中重试。"
            !permissions.notifications && notificationError -> "无法打开通知设置，请从系统设置开启。"
            !networkStatus.isConnected && networkSettingsError -> "无法打开网络设置，请手动开启 Wi-Fi。"
            !networkStatus.isConnected -> networkStatus.offlineHint
            networkStatus == OnboardingNetworkStatus.UNVALIDATED -> networkStatus.offlineHint
            !permissions.notifications -> "通知与网络均为可选项：不开启仍可继续进入，仅影响对应提醒或云端功能。"
            else -> null
        }
        note?.let {
            Text(it, Modifier.padding(start = 2.dp, top = 6.dp), color = P.sub,
                fontSize = 11.5.sp, lineHeight = 16.5.sp)
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    description: String,
    action: String,
    granted: Boolean,
    available: Boolean,
    grantedLabel: String = "已开启",
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = P.ink, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(description, color = P.sub, fontSize = 11.5.sp, lineHeight = 16.sp)
        }
        LocalSwap(if (granted) "GRANTED" else if (!available) "PENDING" else "ACTION", alignment = Alignment.CenterEnd) { mode ->
            if (mode != "ACTION") {
                Text(if (mode == "GRANTED") grantedLabel else "待校验", color = P.sub, fontSize = 12.sp,
                    lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp))
            } else {
                val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed && !reducedMotion) 0.96f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "perm-btn-scale",
                )
                Box(
                    Modifier.heightIn(min = 40.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed) .82f else 1f }
                        .clip(CircleShape).background(Color.Black)
                        .then(if (P.bg.red < 0.5f) Modifier.border(1.dp, P.sub, CircleShape) else Modifier)
                        .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(action, color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
