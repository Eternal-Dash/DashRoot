package com.dashroot.ui

import android.animation.ValueAnimator
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch

/**
 * 主页电源菜单。
 *
 * 口径：
 *   - 点按钮直接展开菜单，展开前不做任何检测；
 *   - 选定一项后只做一次 Root 检测：有授权就执行，没授权就弹授权提示；
 *   - 授权提示里三颗胶囊按钮：去授权 / 再次检测 / 取消，都不会自动重试。
 */
@Composable
internal fun HomePowerMenu(enabled: Boolean, onSelect: suspend (HomeRebootMode) -> Boolean) {
    val palette = P
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentEnabled by rememberUpdatedState(enabled)
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<HomeRebootMode?>(null) }
    var pending by remember { mutableStateOf<HomeRebootMode?>(null) }
    var issue by remember { mutableStateOf<RootCheck?>(null) }
    var managerUnavailable by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val pressed = interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(16.dp)

    LaunchedEffect(enabled) {
        if (!enabled) {
            expanded = false
            confirmation = null
            pending = null
            issue = null
        }
    }

    fun execute(mode: HomeRebootMode) {
        if (!currentEnabled || busy) return
        busy = true
        scope.launch {
            try {
                val check = checkHomeRebootRoot()
                if (!currentEnabled) return@launch
                if (check == RootCheck.GRANTED) {
                    pending = null
                    issue = null
                    if (!onSelect(mode) && currentEnabled) {
                        Toast.makeText(context, "系统没有接受「" + mode.label + "」的请求。", Toast.LENGTH_LONG).show()
                    }
                } else {
                    pending = mode
                    managerUnavailable = false
                    issue = check
                }
            } finally {
                busy = false
            }
        }
    }

    fun pick(mode: HomeRebootMode) {
        expanded = false
        if (mode.confirmation == null) execute(mode) else confirmation = mode
    }

    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val buttonBg by animateColorAsState(
        targetValue = if (expanded) palette.ink else palette.card,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "power-bg",
    )
    val buttonScale by animateFloatAsState(
        targetValue = if (pressed.value && enabled && !reducedMotion) 0.88f else if (expanded && !reducedMotion) 1.04f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "power-scale",
    )
    val iconRotation by animateFloatAsState(
        targetValue = if (expanded && !reducedMotion) -90f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "power-rot",
    )
    val isDarkPalette = palette.bg.red < 0.5f

    Box {
        Box(
            Modifier.size(48.dp)
                .graphicsLayer {
                    scaleX = buttonScale
                    scaleY = buttonScale
                    alpha = if (!enabled) .45f else if (pressed.value) .82f else 1f
                }
                .clip(shape)
                .background(buttonBg)
                .border(1.dp, if (expanded) palette.ink else palette.line, shape)
                .clickable(interaction, indication = null, enabled = enabled && !busy, role = Role.Button) {
                    expanded = !expanded
                },
            contentAlignment = Alignment.Center,
        ) {
            // 展开时按钮底色反转成高对比 ink，图标随之反白并流畅旋转 -90°。
            val useDarkIcon = if (expanded) !isDarkPalette else isDarkPalette
            AssetIcon(
                if (useDarkIcon) R.drawable.ic_power_dark else R.drawable.ic_power_light,
                "电源菜单",
                Modifier.size(23.dp).graphicsLayer { rotationZ = iconRotation },
            )
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 208.dp),
            offset = DpOffset(0.dp, 8.dp),
            shape = RoundedCornerShape(20.dp),
            containerColor = palette.card,
            tonalElevation = 0.dp,
            shadowElevation = 6.dp,
        ) {
            HomeRebootMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(mode.label, color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium) },
                    onClick = { pick(mode) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }

    confirmation?.let { mode ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            modifier = Modifier.dialogEnter(),
            containerColor = palette.card,
            title = { Text(mode.label + "？", color = palette.ink) },
            text = { Text(mode.confirmation.orEmpty(), color = palette.sub) },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("取消", color = palette.sub) } },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    execute(mode)
                }) { Text("确认", color = palette.ink) }
            },
        )
    }

    val issueNow = issue
    if (issueNow != null) {
        Dialog(onDismissRequest = { issue = null; pending = null; managerUnavailable = false }) {
            Surface(
                modifier = Modifier.dialogEnter(),
                shape = RoundedCornerShape(28.dp),
                color = palette.card,
                tonalElevation = 0.dp,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.padding(horizontal = 22.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("需要 Root 授权", color = palette.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        when {
                            managerUnavailable -> "无法打开 Root 管理器。请手动打开已安装的管理器并给 DashRoot 授权，然后回来点「再次检测」。"
                            issueNow == RootCheck.TIMED_OUT -> "本次检测超时。确认 Root 管理器已授权后可以再检测一次。"
                            else -> "重启设备需要 Root 授权。可以跳到管理器授权，也可以稍后重试。"
                        },
                        color = palette.sub, fontSize = 13.sp, lineHeight = 20.sp,
                    )
                    pending?.let { mode ->
                        Text("待执行：" + mode.label, color = palette.sub, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    PillButton("去授权", style = PillStyle.Filled) {
                        val launched = ManagerCatalog.enabledSpecs.any { launchRootManager(context, it.legacyKey) }
                        managerUnavailable = !launched
                    }
                    PillButton("再次检测", style = PillStyle.Tonal) {
                        pending?.let { execute(it) }
                    }
                    PillButton("取消", style = PillStyle.Quiet) {
                        issue = null
                        pending = null
                        managerUnavailable = false
                    }
                }
            }
        }
    }
}

private enum class PillStyle { Filled, Tonal, Quiet }

/** 标准胶囊按钮：整宽、50% 圆角、最小 46dp 高。 */
@Composable
private fun PillButton(label: String, style: PillStyle, onClick: () -> Unit) {
    val palette = P
    val haptics = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.97f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "power-pill-scale",
    )
    val background = when (style) {
        PillStyle.Filled -> palette.ink
        PillStyle.Tonal -> palette.soft
        PillStyle.Quiet -> palette.card
    }
    val textColor = when (style) {
        PillStyle.Filled -> palette.inverse
        PillStyle.Tonal -> palette.ink
        PillStyle.Quiet -> palette.sub
    }
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = 46.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (pressed) .82f else 1f
            }
            .clip(CircleShape)
            .background(background)
            .then(if (style == PillStyle.Quiet) Modifier.border(1.dp, palette.line, CircleShape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = textColor, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
    }
}
