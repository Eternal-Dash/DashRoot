package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 重启前的二次确认（单色微边框自定义弹窗，覆盖第一阶段重启与最终重启）。
 *
 * 抽成独立 composable：避免增加 DashRootApp 顶层局部变量而逼近 ART 寄存器上限。
 */
@Composable
internal fun RebootConfirmDialog(
    visible: Boolean,
    stageOne: Boolean,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (!visible) return
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val dark = P == Dark
    val restartIcon = if (dark) R.drawable.ic_restart_dark else R.drawable.ic_restart_light
    val primaryIcon = if (dark) R.drawable.ic_restart_light else R.drawable.ic_restart_dark

    val stageBadge = when {
        stageOne -> "第一阶段 · 重启衔接"
        singleStage -> "单阶段直通 · 最终重启"
        else -> "第二阶段 · 最终重启"
    }
    val title = if (stageOne) "现在重启设备？" else "现在进行最终重启？"
    val lead = when {
        stageOne -> "第一阶段镜像已安全写入当前运行槽，重启后新的信任链才会生效。"
        kpmEnabled -> "最终镜像（boot、init_boot、vbmeta）已写入当前运行槽，重启后常驻 Root 与 KPatch-Next 模块将一并生效。"
        else -> "最终镜像（init_boot、vbmeta）已写入当前运行槽，重启后常驻 Root 才会生效。"
    }
    val notes = remember(stageOne, kpmEnabled) {
        if (stageOne) {
            listOf(
                "重启后回到 DashRoot 会自动衔接第二阶段，进度不会丢失。",
                "临时 Root 在重启后会失效，第二阶段将重新获取一次。",
                "开机解锁进入桌面后，建议稍等 3～5 秒待系统稳定，再打开应用。",
            )
        } else {
            buildList {
                add("重启完成后打开 DashRoot 即可核验常驻 Root 状态。")
                if (kpmEnabled) {
                    add("KPatch-Next 模块已暂存，随本次重启自动加载生效。")
                }
                add("开机解锁进入桌面后，建议稍等 3～5 秒待系统稳定，再打开应用。")
            }
        }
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
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(24.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(15.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(restartIcon, null, Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(50))
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = stageBadge,
                            color = P.sub,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Text(
                        text = title,
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 21.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = lead,
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )

            Spacer(Modifier.height(16.dp))
            val panelShape = RoundedCornerShape(18.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(panelShape)
                    .background(P.soft)
                    .border(1.dp, P.line, panelShape)
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                notes.forEach { item ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .padding(top = 7.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(P.ink.copy(alpha = 0.72f))
                        )
                        Text(
                            text = item,
                            modifier = Modifier.weight(1f),
                            color = P.ink,
                            fontSize = 12.5.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cancelSource = remember { MutableInteractionSource() }
                val cancelPressed by cancelSource.collectIsPressedAsState()
                val cancelScale by animateFloatAsState(
                    targetValue = if (cancelPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "reboot-cancel-scale",
                )
                Box(
                    Modifier
                        .weight(0.9f)
                        .height(48.dp)
                        .graphicsLayer {
                            scaleX = cancelScale
                            scaleY = cancelScale
                            alpha = if (cancelPressed) 0.76f else 1f
                        }
                        .clip(RoundedCornerShape(50))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(50))
                        .clickable(
                            interactionSource = cancelSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onDismiss,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "稍后再说",
                        color = P.ink,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                val okSource = remember { MutableInteractionSource() }
                val okPressed by okSource.collectIsPressedAsState()
                val okScale by animateFloatAsState(
                    targetValue = if (okPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "reboot-ok-scale",
                )
                Row(
                    Modifier
                        .weight(1.1f)
                        .height(48.dp)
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
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onConfirm()
                            },
                        ),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AssetIcon(primaryIcon, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "立即重启",
                        color = P.inverse,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
