package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import kotlinx.coroutines.delay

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

/**
 * 临时 Root 步骤检测到设备已存在活跃 Root 环境时弹出的纯单色拦截提示弹窗：
 * 阻止继续构建以防重复写入导致异常，并引导用户前往「更多」页面进行续态构建或置换构建。
 */
@Composable
internal fun AlreadyRootedGuardDialog(
    visible: Boolean,
    onDismiss: () -> Unit,
    onGoMore: () -> Unit,
) {
    if (!visible) return
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current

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
                .widthIn(max = 440.dp)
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
                    text = "已检测到 Root 环境",
                    color = P.inverse,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "当前设备已具备 Root 权限",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "检测到本机已存在活跃的 Root 环境。为避免重复写入导致分区或系统异常，构建流程已暂停。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 21.sp,
            )
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(P.soft)
                    .border(1.dp, P.line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Text(
                    text = "如需更新当前 Root 或切换其他 Root 方案，请前往主页左侧的「更多」页面操作。",
                    color = P.ink,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(20.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val closeSource = remember { MutableInteractionSource() }
                val closePressed by closeSource.collectIsPressedAsState()
                val closeScale by animateFloatAsState(
                    targetValue = if (closePressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "already-root-close-scale",
                )
                Box(
                    Modifier
                        .weight(1f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = closeScale
                            scaleY = closeScale
                            alpha = if (closePressed) 0.84f else 1f
                        }
                        .clip(RoundedCornerShape(50))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(50))
                        .clickable(
                            interactionSource = closeSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "知道了",
                        color = P.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                val moreSource = remember { MutableInteractionSource() }
                val morePressed by moreSource.collectIsPressedAsState()
                val moreScale by animateFloatAsState(
                    targetValue = if (morePressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "already-root-more-scale",
                )
                Box(
                    Modifier
                        .weight(1.15f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = moreScale
                            scaleY = moreScale
                            alpha = if (morePressed) 0.86f else 1f
                        }
                        .clip(RoundedCornerShape(50))
                        .background(P.ink)
                        .clickable(
                            interactionSource = moreSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onGoMore()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "前往「更多」",
                        color = P.inverse,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun RecoveryCheckpointDialog(pending: PendingRecovery, onExit: () -> Unit, onContinue: () -> Unit) {
    val (badge, message) = when {
        pending.restartedDevice -> "重启衔接恢复" to "设备已重启。确认后，将从上次保存的检查点继续。"
        pending.interrupted -> "中断进度恢复" to "上次流程意外中断，已为您找回最近的检查点。"
        else -> "检查点恢复" to "已找到上次保存的检查点。您可以继续流程，也可以退出并返回首页。"
    }
    val haptics = LocalHapticFeedback.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            Modifier.padding(horizontal = 24.dp, vertical = 20.dp).widthIn(max = 448.dp).fillMaxWidth()
                .dialogEnter().clip(shape).background(P.card).border(1.dp, P.line, shape).padding(24.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    val iconShape = RoundedCornerShape(14.dp)
                    val ink = P.ink
                    Box(
                        Modifier.size(46.dp).background(P.soft, iconShape).border(1.dp, P.line, iconShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(24.dp)) {
                            val w = size.width
                            val line = 1.8.dp.toPx()
                            drawArc(ink, 180f, 310f, false, Offset(w * .1f, w * .1f), size * .8f,
                                style = Stroke(line, cap = StrokeCap.Round))
                            fun segment(x: Float, y: Float, endX: Float, endY: Float) =
                                drawLine(ink, Offset(w * x, w * y), Offset(w * endX, w * endY), line, StrokeCap.Round)
                            segment(.02f, .36f, .1f, .5f)
                            segment(.1f, .5f, .24f, .42f)
                            segment(.5f, .29f, .5f, .51f)
                            segment(.5f, .51f, .65f, .60f)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(badge, Modifier.background(P.ink, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp),
                            color = P.inverse, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (pending.interrupted) "已恢复上次进度" else "返回上次进度",
                            Modifier.semantics { heading() }, color = P.ink, fontSize = 21.sp,
                            lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(message, color = P.sub, fontSize = 14.sp, lineHeight = 21.sp)
                Column(
                    Modifier.fillMaxWidth().background(P.soft, RoundedCornerShape(16.dp)).padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    listOf("授权检测不会自动执行，需您手动确认。", "继续前会重新核对运行槽位与环境状态。").forEach { note ->
                        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            Box(Modifier.padding(top = 8.dp).size(4.dp).background(P.sub, CircleShape))
                            Text(note, color = P.ink, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Primary("退出流程", {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onExit()
                }, Modifier.weight(1f), secondary = true)
                Primary("继续流程", {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onContinue()
                }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
internal fun SingleStageNoticeDialog(
    visible: Boolean,
    trustSummary: String = "",
    onAcknowledge: () -> Unit,
) {
    if (!visible) return
    val haptics = LocalHapticFeedback.current
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(28.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .widthIn(max = 448.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(24.dp),
        ) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val iconShape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier.size(46.dp).background(P.soft, iconShape).border(1.dp, P.line, iconShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        AssetIcon(
                            if (P == Dark) R.drawable.ic_info_dark else R.drawable.ic_info_light,
                            null, Modifier.size(21.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "流程已自动简化",
                            modifier = Modifier.background(P.ink, CircleShape)
                                .padding(horizontal = 9.dp, vertical = 2.5.dp),
                            color = P.inverse,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "已切换为单阶段直通",
                            modifier = Modifier.semantics { heading() },
                            color = P.ink,
                            fontSize = 20.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.4).sp,
                        )
                    }
                }
                Text(
                    text = "检测到当前设备已信任 AOSP 签名，已自动跳过第一阶段的镜像重签、写入和中间重启。" +
                        "接下来请按提示继续修补并固化 Root，完成后只需重启一次即可生效。",
                    color = P.sub,
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
                if (trustSummary.isNotBlank()) {
                    Text(
                        text = trustSummary,
                        modifier = Modifier.fillMaxWidth().background(P.soft, RoundedCornerShape(16.dp))
                            .padding(horizontal = 15.dp, vertical = 12.dp),
                        color = P.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            Primary("确定", modifier = Modifier.fillMaxWidth(), onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onAcknowledge()
            })
        }
    }
}

@Composable
private fun Primary(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, secondary: Boolean = false) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.965f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "primary-btn-scale",
    )
    Box(
        modifier.heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
                alpha = if (pressed) .84f else 1f
            }
            .clip(CircleShape).background(if (secondary) P.soft else P.ink)
            .then(if (secondary) Modifier.border(1.dp, P.line, CircleShape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (secondary) P.ink else P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

private data class CreationExitCopy(
    val badge: String,
    val badgeStrong: Boolean,
    val title: String,
    val body: String,
    val noteTitle: String,
    val noteBody: String,
    val exitButton: String,
)

private fun resolveCreationExitCopy(
    fromSettings: Boolean,
    flow: Flow,
    currentStep: JourneyStep?,
    stepState: String,
): CreationExitCopy {
    if (fromSettings) {
        return CreationExitCopy(
            badge = "流程状态重置",
            badgeStrong = true,
            title = "重置流程状态？",
            body = "将清除残留的任务进度并停止仍在运行的后台操作，已保存的原厂镜像与日志会保留。",
            noteTitle = "说明",
            noteBody = "仅清理流程状态记录，不会改动设备分区或删除已提取的镜像与日志。",
            exitButton = "确认重置",
        )
    }
    return when (flow) {
        Flow.SELECT -> CreationExitCopy(
            badge = "随时可退",
            badgeStrong = false,
            title = "退出创生构建？",
            body = "当前仅在挑选 Root 管理器，尚未对设备进行任何读写，现在退出不会留下任何改动。",
            noteTitle = "退出说明",
            noteBody = "确认后将直接返回主页，随时可以重新开始创生构建。",
            exitButton = "退出",
        )
        Flow.PREPARE1 -> CreationExitCopy(
            badge = "尚未开始操作",
            badgeStrong = false,
            title = "离开准备页面？",
            body = "第一阶段尚未启动，设备分区与本地工作区均未产生变化，现在退出完全安全。",
            noteTitle = "退出说明",
            noteBody = "返回主页后不会保留本次临时向导进度。",
            exitButton = "退出",
        )
        Flow.PREPARE2 -> CreationExitCopy(
            badge = "第一阶段已完成",
            badgeStrong = true,
            title = "暂停进入第二阶段？",
            body = "第一阶段已写入并重启到位，此时退出会清除第二阶段引导记录，后续需重新核对流程衔接。",
            noteTitle = "退出提示",
            noteBody = "已保存的原厂镜像与日志仍会保留，建议尽量继续完成第二阶段固化。",
            exitButton = "仍要退出",
        )
        Flow.DONE1, Flow.RESTART1 -> CreationExitCopy(
            badge = "等待首次重启",
            badgeStrong = true,
            title = "跳过当前重启引导？",
            body = "第一阶段重签镜像已写入当前槽位，需要重启设备才能让信任链生效并衔接第二阶段。",
            noteTitle = "退出提示",
            noteBody = "退出会清除阶段自动衔接标记，但不会撤销已经写入分区的镜像，建议直接完成重启。",
            exitButton = "仍要退出",
        )
        Flow.DONE2, Flow.RESTART2 -> CreationExitCopy(
            badge = "固化镜像已写入",
            badgeStrong = true,
            title = "不重启直接退出？",
            body = "最终修补与校验镜像已经写入目标槽位，只需重启设备即可完成创生构建。",
            noteTitle = "退出提示",
            noteBody = "即使现在退出，设备重启后依然会按新镜像启动；建议保留在此页直接重启核验。",
            exitButton = "仍要退出",
        )
        Flow.RUN1, Flow.RUN2 -> when (currentStep) {
            JourneyStep.DEVICE -> CreationExitCopy(
                badge = "仅只读检测",
                badgeStrong = false,
                title = "退出创生构建？",
                body = "当前处于设备环境与方案预检步骤，仅读取系统基础信息，尚未触碰分区，现在退出无影响。",
                noteTitle = "退出说明",
                noteBody = "退出后将返回主页，设备状态与原有文件均保持不变。",
                exitButton = "退出",
            )
            JourneyStep.SHIZUKU_ACTIVATE -> CreationExitCopy(
                badge = "仅通道准备",
                badgeStrong = false,
                title = "退出无线调试激活？",
                body = "当前仅在准备无线调试配对通道，尚未获取临时权限或读写任何镜像，退出不影响系统。",
                noteTitle = "退出说明",
                noteBody = "返回主页后可随时重新进入，已配对的无线调试无需重复配置。",
                exitButton = "退出",
            )
            JourneyStep.PREPARATION -> CreationExitCopy(
                badge = "仅临时会话",
                badgeStrong = false,
                title = "退出创生构建？",
                body = if (stepState == "DONE") {
                    "当前仅取得了内存态临时 Root，尚未写入任何系统分区；退出后若不再使用，重启即可自然失效。"
                } else {
                    "临时 Root 尚未完成，也未改动任何分区数据，现在退出不会影响设备。"
                },
                noteTitle = "退出说明",
                noteBody = "退出将返回主页，不会修改系统分区或原厂备份。",
                exitButton = "退出",
            )
            JourneyStep.APP_GRANT -> CreationExitCopy(
                badge = "权限核验阶段",
                badgeStrong = false,
                title = "中止授权并退出？",
                body = "当前仅在确认 DashRoot 的超级用户授权，尚未提取或写入任何分区镜像，退出不会改动系统。",
                noteTitle = "退出说明",
                noteBody = "确认后将返回主页，下次可随时重新发起创生构建。",
                exitButton = "退出",
            )
            JourneyStep.EXPORT -> CreationExitCopy(
                badge = "只读备份步骤",
                badgeStrong = false,
                title = "退出原厂镜像提取？",
                body = if (stepState == "DONE") {
                    "原厂分区镜像已只读提取完成，尚未改写任何设备分区，现在退出不会对系统产生影响。"
                } else {
                    "当前仅在进行只读镜像提取，尚未改动任何设备分区，现在退出不会损坏系统。"
                },
                noteTitle = "退出说明",
                noteBody = "已保存的备份与日志将保留在本地工作区，返回主页后可随时继续。",
                exitButton = "退出",
            )
            JourneyStep.RESIGN_IMAGE -> CreationExitCopy(
                badge = "仅本地重签",
                badgeStrong = false,
                title = "退出重签准备？",
                body = "当前仅在本地生成换钥重签产物，尚未写入设备任何分区，退出不会影响当前启动环境。",
                noteTitle = "退出说明",
                noteBody = "已提取的原厂镜像和日志仍会保留在工作区中。",
                exitButton = "退出",
            )
            JourneyStep.PREPARE_IMAGE -> CreationExitCopy(
                badge = "仅本地修补",
                badgeStrong = false,
                title = "退出镜像修补？",
                body = "当前仅在本地工作区修补管理器引导镜像，未对设备分区执行写入，退出后原系统完好无损。",
                noteTitle = "退出说明",
                noteBody = "工作区内的原厂备份与日志会保留，后续可从主页重新开始。",
                exitButton = "退出",
            )
            JourneyStep.KPM_PREPARE, JourneyStep.KPM_RESIGN -> CreationExitCopy(
                badge = "仅本地 KPM 处理",
                badgeStrong = false,
                title = "退出 KPM 配置？",
                body = "当前仅在本地准备或链式重签 KPM 启动镜像，尚未写入设备分区，退出不会影响现有系统。",
                noteTitle = "退出说明",
                noteBody = "已提取的原厂镜像与日志会继续保留，随时可重新配置。",
                exitButton = "退出",
            )
            JourneyStep.KPM_MODULE -> CreationExitCopy(
                badge = "模块部署环节",
                badgeStrong = true,
                title = "退出模块部署流程？",
                body = "KPatch-Next 模块属于固化链路的一环，此时中途退出会导致后续镜像写入未完成衔接。",
                noteTitle = "退出提示",
                noteBody = "建议继续完成最终镜像汇总与写入；若仍要退出，已提取备份会继续保留。",
                exitButton = "仍要退出",
            )
            JourneyStep.PROCESS_IMAGE -> CreationExitCopy(
                badge = "仅本地校验汇总",
                badgeStrong = false,
                title = "退出最终镜像重签？",
                body = "当前仅在本地汇总并校验最终产物，尚未向设备写入任何分区，现在退出不影响系统启动。",
                noteTitle = "退出说明",
                noteBody = "已提取的原厂镜像与修补文件仍会保留在工作区。",
                exitButton = "退出",
            )
            JourneyStep.WRITE_FIRST, JourneyStep.WRITE_FINAL -> CreationExitCopy(
                badge = "不建议现在退出",
                badgeStrong = true,
                title = "中止写入阶段并退出？",
                body = "当前处于分区写入关键环节，中途退出会打断创生构建的阶段衔接，建议尽量等待完成并按提示重启。",
                noteTitle = "退出提示",
                noteBody = "确认退出后将返回主页，已提取的镜像与日志会保留，但已写入的分区不会自动撤销。",
                exitButton = "仍要退出",
            )
            null -> CreationExitCopy(
                badge = "退出确认",
                badgeStrong = false,
                title = "退出创生构建？",
                body = "确认后将退出当前创生构建并返回主页，已保存的镜像与日志会保留。",
                noteTitle = "退出说明",
                noteBody = "后续可随时从主页重新开始。",
                exitButton = "退出",
            )
        }
        else -> CreationExitCopy(
            badge = "退出确认",
            badgeStrong = false,
            title = "退出创生构建？",
            body = "确认后将退出当前流程并返回主页，已保存的原厂镜像与日志会保留。",
            noteTitle = "退出说明",
            noteBody = "后续可随时从主页重新开始。",
            exitButton = "退出",
        )
    }
}

/**
 * 「退出创生构建 / 重置流程状态」单色自定义弹窗（按当前步骤动态切换文案）：
 * - 尚未操作或只读/本地离线阶段给予温和说明；
 * - 分区写入与待重启衔接阶段切换为高对比强调警示，降低误触退出风险。
 */
@Composable
internal fun ExitFlowConfirmDialog(
    visible: Boolean,
    fromSettings: Boolean,
    flow: Flow = Flow.HOME,
    currentStep: JourneyStep? = null,
    stepState: String = "READY",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (!visible) return
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val dark = P == Dark
    val copy = remember(fromSettings, flow, currentStep, stepState) {
        resolveCreationExitCopy(fromSettings, flow, currentStep, stepState)
    }
    val iconRes = if (copy.badgeStrong) {
        if (dark) R.drawable.ic_warning_dark else R.drawable.ic_warning_light
    } else {
        if (dark) R.drawable.ic_info_dark else R.drawable.ic_info_light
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
                .widthIn(max = 448.dp)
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
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(iconRes, null, Modifier.size(21.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (copy.badgeStrong) P.ink else P.soft)
                            .then(if (copy.badgeStrong) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                            .padding(horizontal = 9.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = copy.badge,
                            color = if (copy.badgeStrong) P.inverse else P.sub,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = copy.title,
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 20.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = copy.body,
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )

            Spacer(Modifier.height(14.dp))
            val noteShape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(noteShape)
                    .background(P.soft)
                    .border(1.dp, P.line, noteShape)
                    .padding(horizontal = 15.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = copy.noteTitle,
                    color = P.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = copy.noteBody,
                    color = P.sub,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val exitSource = remember { MutableInteractionSource() }
                val exitPressed by exitSource.collectIsPressedAsState()
                val exitScale by animateFloatAsState(
                    targetValue = if (exitPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "exit-confirm-scale",
                )
                Box(
                    Modifier
                        .weight(0.95f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = exitScale
                            scaleY = exitScale
                            alpha = if (exitPressed) 0.76f else 1f
                        }
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .clickable(
                            interactionSource = exitSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onConfirm()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = copy.exitButton,
                        color = P.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                val staySource = remember { MutableInteractionSource() }
                val stayPressed by staySource.collectIsPressedAsState()
                val stayScale by animateFloatAsState(
                    targetValue = if (stayPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "exit-stay-scale",
                )
                Box(
                    Modifier
                        .weight(1.1f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = stayScale
                            scaleY = stayScale
                            alpha = if (stayPressed) 0.86f else 1f
                        }
                        .clip(CircleShape)
                        .background(P.ink)
                        .clickable(
                            interactionSource = staySource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (fromSettings) "取消" else "继续构建",
                        color = P.inverse,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/**
 * 第三方移植 ROM 特征命中确认弹窗：
 * 当系统标识与原厂不符，但屏幕比例与内核特征均吻合联想拯救者 Y700 第四代时弹出，
 * 严正提示本工具仅适配 Y700 第四代，绝不适用于其他机型或除四代外的其他 Y700 机型。
 */
@Composable
internal fun PortedDeviceConfirmDialog(
    visible: Boolean,
    device: DetectedDevice,
    onConfirmTarget: () -> Unit,
    onRejectTarget: () -> Unit,
) {
    if (!visible) return
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val dark = P == Dark
    val infoIcon = if (dark) R.drawable.ic_info_dark else R.drawable.ic_info_light

    Dialog(
        onDismissRequest = onRejectTarget,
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
                .widthIn(max = 468.dp)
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
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(infoIcon, null, Modifier.size(21.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(P.ink)
                            .padding(horizontal = 9.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = "移植系统特征核验",
                            color = P.inverse,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "确认本机为拯救者 Y700 第四代？",
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 19.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.4).sp,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "当前系统的机型标识与原厂不符（运行第三方移植 ROM），但屏幕比例符合拯救者 Y700 第四代特征，且本机内核已命中 Re98260 专属 Profile。",
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )

            Spacer(Modifier.height(14.dp))
            val specShape = RoundedCornerShape(16.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(specShape)
                    .background(P.soft)
                    .border(1.dp, P.line, specShape)
                    .padding(horizontal = 15.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("屏幕比例特征", color = P.sub, fontSize = 12.sp)
                    Text("符合 Y700 第四代", color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("内核与 Profile", color = P.sub, fontSize = 12.sp)
                    Text("${shortKernelRelease(device.kernelRelease)} · Re98260 已命中", color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "重要提醒：DashRoot 仅适配联想拯救者 Y700 第四代（原厂系统及部分已收录移植 ROM），移植系统将严格走 Re98260 线路。若实际硬件并非 Y700 第四代，请勿继续。",
                    color = P.ink,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Spacer(Modifier.height(20.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val noSource = remember { MutableInteractionSource() }
                val noPressed by noSource.collectIsPressedAsState()
                val noScale by animateFloatAsState(
                    targetValue = if (noPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "ported-no-scale",
                )
                Box(
                    Modifier
                        .weight(0.9f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = noScale
                            scaleY = noScale
                            alpha = if (noPressed) 0.76f else 1f
                        }
                        .clip(CircleShape)
                        .background(P.soft)
                        .border(1.dp, P.line, CircleShape)
                        .clickable(
                            interactionSource = noSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onRejectTarget()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("不是该机型", color = P.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }

                val yesSource = remember { MutableInteractionSource() }
                val yesPressed by yesSource.collectIsPressedAsState()
                val yesScale by animateFloatAsState(
                    targetValue = if (yesPressed && !reducedMotion) 0.965f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "ported-yes-scale",
                )
                Box(
                    Modifier
                        .weight(1.2f)
                        .height(46.dp)
                        .graphicsLayer {
                            scaleX = yesScale
                            scaleY = yesScale
                            alpha = if (yesPressed) 0.86f else 1f
                        }
                        .clip(CircleShape)
                        .background(P.ink)
                        .clickable(
                            interactionSource = yesSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onConfirmTarget()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("确认是 Y700 第四代", color = P.inverse, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * 未收录移植包延迟 2 秒自动弹出控制器：
 * 独立封装在 FlowDialogs.kt 内，避免增加 DashRootApp 顶层寄存器开销。
 */
@Composable
internal fun UnmatchedPortedRomDialogHost(
    canAutoTrigger: Boolean,
    manualVisible: Boolean,
    device: DetectedDevice,
    onManualDismiss: () -> Unit,
    onGoMore: () -> Unit,
) {
    var autoShown by rememberSaveable { mutableStateOf(false) }
    var autoVisible by remember { mutableStateOf(false) }

    LaunchedEffect(canAutoTrigger, autoShown) {
        if (canAutoTrigger && !autoShown) {
            delay(2000L)
            autoShown = true
            autoVisible = true
        }
    }

    val visible = manualVisible || autoVisible
    if (!visible) return

    UnmatchedPortedRomDialog(
        device = device,
        onDismiss = {
            autoVisible = false
            onManualDismiss()
        },
        onGoMore = {
            autoVisible = false
            onManualDismiss()
            onGoMore()
        },
    )
}

/**
 * 第三方移植 ROM 缺少对应 Re98260 Profile 时的专属说明大弹窗：
 * 采用上下双段式黑白工业铭牌布局（深黑精密诊断头 + 洁白双段结构化说明卡），
 * 与常规提示弹窗明显区隔，但全程保持克制无光污染。
 */
@Composable
internal fun UnmatchedPortedRomDialog(
    device: DetectedDevice,
    onDismiss: () -> Unit,
    onGoMore: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val inverse = P.inverse

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val cardShape = RoundedCornerShape(30.dp)
        Column(
            Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 532.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape),
        ) {
            // 顶部深黑精密诊断头
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(P.ink),
            ) {
                Canvas(Modifier.matchParentSize()) {
                    val pivot = Offset(size.width - 28.dp.toPx(), size.height * 0.42f)
                    val thin = Stroke(width = 1.dp.toPx())
                    val accent = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round)
                    val r1 = 56.dp.toPx()
                    val r2 = 96.dp.toPx()
                    val r3 = 142.dp.toPx()
                    drawCircle(inverse.copy(alpha = 0.06f), r1, pivot, style = thin)
                    drawCircle(inverse.copy(alpha = 0.045f), r2, pivot, style = thin)
                    drawCircle(inverse.copy(alpha = 0.03f), r3, pivot, style = thin)
                    drawArc(
                        color = inverse.copy(alpha = 0.16f),
                        startAngle = 145f,
                        sweepAngle = 74f,
                        useCenter = false,
                        topLeft = Offset(pivot.x - r2, pivot.y - r2),
                        size = Size(r2 * 2f, r2 * 2f),
                        style = accent,
                    )
                    drawArc(
                        color = inverse.copy(alpha = 0.10f),
                        startAngle = 215f,
                        sweepAngle = 48f,
                        useCenter = false,
                        topLeft = Offset(pivot.x - r3, pivot.y - r3),
                        size = Size(r3 * 2f, r3 * 2f),
                        style = accent,
                    )
                }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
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
                                .background(inverse.copy(alpha = 0.12f))
                                .border(1.dp, inverse.copy(alpha = 0.22f), RoundedCornerShape(15.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(Modifier.size(24.dp)) {
                                val w = size.minDimension
                                val q = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(w * 0.30f, w * 0.34f)
                                    cubicTo(w * 0.30f, w * 0.14f, w * 0.70f, w * 0.14f, w * 0.70f, w * 0.34f)
                                    cubicTo(w * 0.70f, w * 0.48f, w * 0.50f, w * 0.50f, w * 0.50f, w * 0.62f)
                                }
                                drawPath(
                                    path = q,
                                    color = inverse,
                                    style = Stroke(
                                        width = 2.4.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = androidx.compose.ui.graphics.StrokeJoin.Round,
                                    ),
                                )
                                drawCircle(
                                    color = inverse,
                                    radius = 1.7.dp.toPx(),
                                    center = Offset(w * 0.50f, w * 0.80f),
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(inverse.copy(alpha = 0.14f))
                                    .border(1.dp, inverse.copy(alpha = 0.20f), CircleShape)
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = "移植 ROM · 缺少 Re98260 Profile",
                                    color = inverse.copy(alpha = 0.92f),
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = "为什么无法使用创生构建？",
                                modifier = Modifier.semantics { heading() },
                                color = inverse,
                                fontSize = 21.sp,
                                lineHeight = 27.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = (-0.4).sp,
                            )
                        }
                    }

                    // 宿主机内核实时诊断条
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(inverse.copy(alpha = 0.09f))
                            .border(1.dp, inverse.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("当前宿主机内核", color = inverse.copy(alpha = 0.66f), fontSize = 11.5.sp)
                            Text(
                                text = device.kernelRelease?.trim()?.ifEmpty { "未检测到" } ?: "未检测到",
                                color = inverse.copy(alpha = 0.95f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Re98260 适配状态", color = inverse.copy(alpha = 0.66f), fontSize = 11.5.sp)
                            Text(
                                text = "未收录对应 Profile · 已禁止创生构建",
                                color = inverse.copy(alpha = 0.90f),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            // 下部洁白双段结构化说明区
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                UnmatchedPortedSectionCard(
                    index = "01",
                    title = "缺少该移植包的 Re98260 Profile",
                    body = "第三方移植 ROM 只能走专属的 Re98260 路线，不能混用原厂 43499 或 98260 方案。由于当前内核没有对应的 Re98260 Profile，前置「临时 Root」步骤必然会失败；而临时 Root 是一切提取、修补与固化流程的前提，因此无法进入创生构建。",
                )
                UnmatchedPortedSectionCard(
                    index = "02",
                    title = "已有 Root 仍可使用「更多」页面",
                    body = "如果这台设备目前已经具备常驻 Root 权限，只需在你的 Root 管理器中授权给 DashRoot，依然可以正常使用「更多」页面中的方案更新（续态构建）与方案切换（置换构建）功能。",
                )

                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val closeSource = remember { MutableInteractionSource() }
                    val closePressed by closeSource.collectIsPressedAsState()
                    val closeScale by animateFloatAsState(
                        targetValue = if (closePressed && !reducedMotion) 0.965f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "unmatched-close-scale",
                    )
                    Box(
                        Modifier
                            .weight(0.95f)
                            .height(48.dp)
                            .graphicsLayer {
                                scaleX = closeScale
                                scaleY = closeScale
                                alpha = if (closePressed) 0.78f else 1f
                            }
                            .clip(CircleShape)
                            .background(P.soft)
                            .border(1.dp, P.line, CircleShape)
                            .clickable(
                                interactionSource = closeSource,
                                indication = null,
                                role = Role.Button,
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onDismiss()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("我知道了", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }

                    val moreSource = remember { MutableInteractionSource() }
                    val morePressed by moreSource.collectIsPressedAsState()
                    val moreScale by animateFloatAsState(
                        targetValue = if (morePressed && !reducedMotion) 0.965f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "unmatched-more-scale",
                    )
                    Box(
                        Modifier
                            .weight(1.15f)
                            .height(48.dp)
                            .graphicsLayer {
                                scaleX = moreScale
                                scaleY = moreScale
                                alpha = if (morePressed) 0.86f else 1f
                            }
                            .clip(CircleShape)
                            .background(P.ink)
                            .clickable(
                                interactionSource = moreSource,
                                indication = null,
                                role = Role.Button,
                            ) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onGoMore()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("前往「更多」", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun UnmatchedPortedSectionCard(
    index: String,
    title: String,
    body: String,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.soft)
            .border(1.dp, P.line, shape)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.ink)
                    .padding(horizontal = 8.dp, vertical = 2.5.dp),
            ) {
                Text(
                    text = index,
                    color = P.inverse,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
            Text(
                text = title,
                color = P.ink,
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Text(
            text = body,
            color = P.sub,
            fontSize = 13.sp,
            lineHeight = 20.sp,
        )
    }
}
