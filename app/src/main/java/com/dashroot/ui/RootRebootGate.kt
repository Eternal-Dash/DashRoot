package com.dashroot.ui

import android.animation.ValueAnimator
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 重启门禁弹窗。
 *
 * 视觉与交互刻意对齐「未安装 KernelSU」那张引导弹窗（`ManagerInstallGateCard`）：
 * 28dp 圆角 Surface + 1dp 细描边 + 44dp 图标槽 + 状态徽章 + soft 色调对照卡 + 胶囊按钮。
 * 全应用只有这一种"拦截型弹窗"语言，用户在流程里不会遇到第二种形态。
 *
 * 语义：应用在没有 root 时无法自行重启（`StageProgress.reboot()` 依赖 su），
 * 所以这里只做两件事 —— 说明原因，并用系统开机计数验证用户真的重启过。
 */
@Composable
internal fun RootRebootGateDialog(
    lastFailure: String,
    onClose: () -> Unit,
    onVerified: () -> Unit,
) {
    val context = LocalContext.current
    var notice by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 432.dp)
                .fillMaxWidth()
                .dialogEnter(),
            shape = RoundedCornerShape(28.dp),
            color = P.card,
            border = BorderStroke(1.dp, P.line),
            tonalElevation = 0.dp,
            shadowElevation = 10.dp,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 22.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp),
                ) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(P.soft)
                            .border(1.dp, P.line, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        AssetIcon(
                            if (P.bg.red < 0.5f) R.drawable.ic_restart_dark else R.drawable.ic_restart_light,
                            null,
                            Modifier.size(26.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "需要重启设备",
                            color = P.ink,
                            fontSize = 18.sp,
                            lineHeight = 23.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(P.soft)
                                    .padding(horizontal = 9.dp, vertical = 2.5.dp),
                            ) {
                                Text(
                                    text = "同一次开机",
                                    color = P.ink,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = "临时 Root · 布局门禁",
                                color = P.sub,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(16.dp))
                        .padding(horizontal = 15.dp, vertical = 11.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RootGateMetaRow("本次开机", "已尝试过，未成功")
                    HorizontalDivider(color = P.line)
                    RootGateMetaRow("放行条件", "开机计数必须前进")
                    if (lastFailure.isNotBlank()) {
                        HorizontalDivider(color = P.line)
                        RootGateMetaRow("上次结论", lastFailure)
                    }
                }

                Spacer(Modifier.height(14.dp))

                Text(
                    text = "内核地址布局在每次开机时重新随机化。同一次开机内重试，等于在同一个布局上反复撞墙" +
                        "（实测一次开机 58 次尝试 0 命中），所以这里不再空转。",
                    color = P.sub,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "请重启平板，回到本页后点下方按钮确认。没有真正重启过，按钮不会放行。",
                    color = P.sub,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )

                LocalReveal(notice.isNotBlank()) {
                    Column(Modifier.fillMaxWidth()) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(P.soft)
                                .border(1.dp, P.line, RoundedCornerShape(14.dp))
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                        ) {
                            AssetIcon(
                                if (P.bg.red < 0.5f) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                                null,
                                Modifier.padding(top = 2.dp).size(15.dp),
                            )
                            Text(
                                text = notice,
                                modifier = Modifier.weight(1f),
                                color = P.ink,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    RootGatePill(
                        label = "我已重启，继续",
                        tone = RootGatePillTone.Primary,
                        onClick = {
                            if (RootAttemptEpoch.needsReboot(context)) {
                                notice = "未检测到重启：系统开机计数没有前进。请真的重启设备后再点这里。"
                            } else {
                                onVerified()
                            }
                        },
                    )
                    RootGatePill(
                        label = "稍后再说",
                        tone = RootGatePillTone.Quiet,
                        onClick = onClose,
                    )
                }
            }
        }
    }
}

@Composable
private fun RootGateMetaRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = P.ink,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

private enum class RootGatePillTone { Primary, Tonal, Quiet }

@Composable
private fun RootGatePill(
    label: String,
    tone: RootGatePillTone,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.97f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "root-gate-pill-scale",
    )
    val background = when (tone) {
        RootGatePillTone.Primary -> if (enabled) P.ink else P.soft
        RootGatePillTone.Tonal -> P.soft
        RootGatePillTone.Quiet -> P.card
    }
    val textColor = when (tone) {
        RootGatePillTone.Primary -> if (enabled) P.inverse else P.sub
        RootGatePillTone.Tonal -> if (enabled) P.ink else P.sub
        RootGatePillTone.Quiet -> P.sub
    }
    val minHeight = when (tone) {
        RootGatePillTone.Primary -> 48.dp
        RootGatePillTone.Tonal -> 46.dp
        RootGatePillTone.Quiet -> 44.dp
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = when {
                    !enabled -> 0.55f
                    pressed && enabled -> 0.84f
                    else -> 1f
                }
            }
            .clip(CircleShape)
            .background(background)
            .then(if (tone == RootGatePillTone.Quiet) Modifier.border(1.dp, P.line, CircleShape) else Modifier)
            .clickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
            ) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = if (tone == RootGatePillTone.Quiet) FontWeight.Medium else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
