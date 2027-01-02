package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 「更多」页统一 Root / 授权门禁弹窗（方案更新与方案切换共用）：
 * - NO_ACTIVE_ROOT：提示先完成 Root 构建 +「前往主页」按钮；
 * - UNAUTHORIZED：提示前往管理器为 DashRoot 授权 +「前往管理器」按钮（若未找到管理器则展示手动说明与重新检测）；
 * - UNVERIFIED：提示检查未完成 +「重新检查」按钮；
 * - UNSUPPORTED：说明当前活跃管理器暂未纳入维护范围。
 */
@Composable
internal fun MoreAccessGateDialog(
    access: MoreAccess,
    featureTitle: String,
    noManagerFoundNotice: Boolean,
    onDismiss: () -> Unit,
    onGoHome: () -> Unit,
    onOpenManagers: () -> Unit,
    onRecheck: () -> Unit,
    onManualOverride: (() -> Unit)? = null,
) {
    val isDark = P.bg.red < 0.5f
    val title = when {
        noManagerFoundNotice -> "未找到可打开的管理器"
        access == MoreAccess.NO_ACTIVE_ROOT -> "未检测到活跃 Root / 未被授权"
        access == MoreAccess.UNAUTHORIZED -> "需要 Root 授权"
        access == MoreAccess.UNVERIFIED -> "暂时无法确认 Root 状态"
        access == MoreAccess.UNSUPPORTED -> "当前管理器待确认"
        else -> "正在检查运行状态"
    }
    val message = when {
        noManagerFoundNotice ->
            "未能检测到已安装的已知 Root 管理器。如果您使用了隐藏或更名的管理器，请手动打开并为 DashRoot 开启授权，返回后将自动重新检查。"
        access == MoreAccess.NO_ACTIVE_ROOT ->
            "可能处于以下两种情况之一：\n1. 设备尚未 Root：请点击「前往主页」完成创生构建，随后即可使用「$featureTitle」；\n2. 设备已有 Root 但尚未给 DashRoot 授权：请点击「前往管理器」为 DashRoot 开启 Root 授权，返回后将自动重新检测。"
        access == MoreAccess.UNAUTHORIZED ->
            "检测到设备可能已存在 Root 环境，但 DashRoot 尚未获得授权。请在 Root 管理器中为 DashRoot 开启授权，返回后将自动重新检查。"
        access == MoreAccess.UNVERIFIED ->
            "本次 Root 权限与运行态检查未能完成，请稍后重新检查。"
        access == MoreAccess.UNSUPPORTED ->
            "已获得 Root 授权，但未能唯一确定当前运行的管理器分支。你可以直接手动确认当前管理器后继续。"
        else -> "正在核对设备活跃 Root 与 DashRoot 授权，请稍候。"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(26.dp)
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(
                        id = if (isDark) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                        description = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = title,
                    modifier = Modifier.weight(1f).semantics { heading() },
                    color = P.ink,
                    fontSize = 18.sp,
                    lineHeight = 24.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Text(
                text = message,
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 21.sp,
            )

            Spacer(Modifier.height(2.dp))

            when {
                noManagerFoundNotice -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GateActionButton("取消", primary = false, Modifier.weight(1f), onClick = onDismiss)
                        GateActionButton("重新检测", primary = true, Modifier.weight(1.25f), onClick = onRecheck)
                    }
                }
                access == MoreAccess.NO_ACTIVE_ROOT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            GateActionButton("前往管理器", primary = false, Modifier.weight(1f), onClick = onOpenManagers)
                            GateActionButton("前往主页", primary = true, Modifier.weight(1.2f), showArrow = true, onClick = onGoHome)
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(38.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("暂不处理", color = P.sub, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                access == MoreAccess.UNAUTHORIZED -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GateActionButton("取消", primary = false, Modifier.weight(0.9f), onClick = onDismiss)
                        GateActionButton("前往管理器", primary = true, Modifier.weight(1.3f), showArrow = true, onClick = onOpenManagers)
                    }
                }
                access == MoreAccess.UNVERIFIED -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GateActionButton("取消", primary = false, Modifier.weight(1f), onClick = onDismiss)
                        GateActionButton("重新检查", primary = true, Modifier.weight(1.25f), onClick = onRecheck)
                    }
                }
                access == MoreAccess.UNSUPPORTED && onManualOverride != null -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GateActionButton("取消", primary = false, Modifier.weight(0.9f), onClick = onDismiss)
                        GateActionButton("手动确认管理器", primary = true, Modifier.weight(1.4f), onClick = onManualOverride)
                    }
                }
                else -> {
                    GateActionButton("知道了", primary = true, Modifier.fillMaxWidth(), onClick = onDismiss)
                }
            }
        }
    }
}

/**
 * 检测到 2 个及以上已安装 Root 管理器时的二级选择弹窗（带真实应用图标、名称与包名）。
 */
@Composable
internal fun ManagerPickerSecondaryDialog(
    managers: List<InstalledRootManager>,
    onSelect: (InstalledRootManager) -> Unit,
    onDismiss: () -> Unit,
) {
    val isDark = P.bg.red < 0.5f
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(26.dp)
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "选择要打开的 Root 管理器",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "检测到本机安装了 ${managers.size} 个管理器，请选择当前正在使用的管理器为 DashRoot 授权。",
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }

            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                managers.forEach { item ->
                    ManagerPickerRow(item = item, isDark = isDark, onClick = { onSelect(item) })
                }
            }

            GateActionButton("取消", primary = false, Modifier.fillMaxWidth(), onClick = onDismiss)
        }
    }
}

@Composable
private fun ManagerPickerRow(
    item: InstalledRootManager,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.98f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "mgr-picker-row",
    )
    val rowShape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(rowShape)
            .background(if (pressed) P.line.copy(alpha = 0.55f) else P.soft)
            .border(1.dp, P.line, rowShape)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (item.icon != null) {
                Image(
                    bitmap = item.icon,
                    contentDescription = item.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(34.dp),
                )
            } else {
                AssetIcon(
                    id = if (isDark) R.drawable.ic_kernelsu_dark else R.drawable.ic_kernelsu_light,
                    description = item.label,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.label,
                color = P.ink,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.packageName,
                color = P.sub,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AssetIcon(
            id = if (isDark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            description = null,
            modifier = Modifier.size(15.dp),
        )
    }
}

@Composable
private fun GateActionButton(
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    showArrow: Boolean = false,
    onClick: () -> Unit,
) {
    val isDark = P.bg.red < 0.5f
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "gate-btn-scale",
    )
    Row(
        modifier
            .height(44.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (primary) P.ink else P.soft)
            .then(if (primary) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = if (primary) P.inverse else P.ink,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        if (showArrow) {
            Spacer(Modifier.width(5.dp))
            val useDarkArrow = if (primary) !isDark else isDark
            AssetIcon(
                id = if (useDarkArrow) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
                description = null,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
