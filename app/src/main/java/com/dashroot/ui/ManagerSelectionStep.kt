package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

private val ManagerEntryEasing = CubicBezierEasing(0.16f, 1f, 0.30f, 1f)

@Composable
private fun Modifier.managerEntry(index: Int) = guideEntrance(
    trigger = index,
    delayMs = 50 + 55 * index,
    durationMs = 420,
    easing = ManagerEntryEasing,
    fromY = 16.dp,
    fromScale = 0.96f,
)

@Composable
internal fun ManagerSelection(manager: String, onManager: (String) -> Unit, split: Boolean) {
    val selectedSpec = remember(manager) { ManagerCatalog.findById(manager) ?: ManagerCatalog.default }
    val choices = ManagerCatalog.enabledSpecs
    val icons by rememberManagerIcons(revision = 0)

    CompositionLocalProvider(LocalManagerIcons provides icons) {
        Column(Modifier.widthIn(max = 860.dp).fillMaxWidth()) {
            Column(Modifier.managerEntry(0)) {
                BuildTitle(
                    "选择 Root 管理器",
                    "内置 KernelSU 配套，其余 KSU 系分支均支持官方云端验真获取。",
                )
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.fillMaxWidth().managerEntry(1)) { ManagerPackageCard(selectedSpec) }
                if (split) {
                    val rows = choices.chunked(2)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        rows.forEachIndexed { rowIndex, rowSpecs ->
                            Row(
                                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                rowSpecs.forEachIndexed { colIndex, spec ->
                                    val idx = rowIndex * 2 + colIndex
                                    ManagerChoice(
                                        spec = spec,
                                        selected = selectedSpec.kind == spec.kind,
                                        onClick = { onManager(spec.legacyKey) },
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .managerEntry(idx + 2),
                                    )
                                }
                                if (rowSpecs.size == 1) {
                                    Box(
                                        Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .managerEntry(choices.size + 2),
                                        contentAlignment = Alignment.BottomEnd,
                                    ) {
                                        ManagerMoreHintPopoverRow()
                                    }
                                }
                            }
                        }
                        if (choices.size % 2 == 0) {
                            Box(Modifier.fillMaxWidth().managerEntry(choices.size + 2)) {
                                ManagerMoreHintPopoverRow()
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        choices.forEachIndexed { index, spec ->
                            ManagerChoice(
                                spec = spec,
                                selected = selectedSpec.kind == spec.kind,
                                onClick = { onManager(spec.legacyKey) },
                                modifier = Modifier.managerEntry(index + 2),
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().managerEntry(choices.size + 2)) {
                        ManagerMoreHintPopoverRow()
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagerMoreHintPopoverRow() {
    val visibility = remember { MutableTransitionState(false) }
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && ValueAnimator.areAnimatorsEnabled()) 0.95f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "manager-hint-press",
    )
    val dark = P == Dark
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Row(
                Modifier
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(CircleShape)
                    .clickable(interactionSource = source, indication = null, role = Role.Button) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        visibility.targetState = !visibility.targetState
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "没有想要的？",
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium,
                )
                Box(
                    Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(P.ink),
                    contentAlignment = Alignment.Center,
                ) {
                    AssetIcon(
                        id = if (dark) R.drawable.ic_info_light else R.drawable.ic_info_dark,
                        description = "说明",
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
            if (visibility.targetState || visibility.currentState || !visibility.isIdle) {
                val yOffset = with(density) { 36.dp.roundToPx() }
                val travel = with(density) { (-6).dp.roundToPx() }
                Popup(
                    alignment = Alignment.TopEnd,
                    offset = IntOffset(0, yOffset),
                    onDismissRequest = { visibility.targetState = false },
                    properties = PopupProperties(focusable = true),
                ) {
                    val origin = TransformOrigin(1f, 0f)
                    androidx.compose.animation.AnimatedVisibility(
                        visibleState = visibility,
                        enter = fadeIn(tween(180)) +
                            scaleIn(tween(180), initialScale = 0.90f, transformOrigin = origin) +
                            slideInVertically(tween(180)) { travel },
                        exit = fadeOut(tween(140)) +
                            scaleOut(tween(140), targetScale = 0.90f, transformOrigin = origin) +
                            slideOutVertically(tween(140)) { travel },
                    ) {
                        val popShape = RoundedCornerShape(16.dp)
                        Box(
                            Modifier
                                .shadow(
                                    elevation = 8.dp,
                                    shape = popShape,
                                    ambientColor = Color.Black.copy(alpha = 0.16f),
                                    spotColor = Color.Black.copy(alpha = 0.22f),
                                )
                                .clip(popShape)
                                .background(P.card)
                                .border(1.dp, P.line, popShape)
                                .padding(horizontal = 15.dp, vertical = 11.dp),
                        ) {
                            Text(
                                text = "我也没招，等后续版本更新吧Zako～",
                                color = P.ink,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManagerChoice(spec: ManagerSpec, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val enabled = spec.enabled
    val dark = P == Dark
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val cloudState by ManagerUpdateRepository.observe(spec.kind).collectAsState()
    val cloudHasUpdate = spec.updateSpec != null &&
        spec.hasCompleteBuiltinApk &&
        cloudState.verdict == UpgradeVerdict.UPDATE_AVAILABLE &&
        cloudState.latestRelease != null

    val tagText = when {
        !enabled -> "暂未开放"
        cloudHasUpdate -> "有新版"
        spec.hasCompleteBuiltinApk -> "内置配套"
        else -> "云端获取"
    }
    val tagHighlighted = cloudHasUpdate || spec.hasCompleteBuiltinApk

    val detailCopy = when (spec.kind) {
        ManagerKind.KERNELSU -> "官方主线，唯一内置安装包，离线云端双支持"
        ManagerKind.SUKISU_NOVA -> "社区增强分支，支持 KPM、SUSFS 与随机 CLI"
        ManagerKind.KERNELSU_NEXT -> "活跃衍生分支，配套同源 LKM 与内置 ksuinit"
        ManagerKind.BAKASU -> "单包集成全系 GKI LKM 模块，轻量简洁"
        ManagerKind.FINASU -> "内置 FolkZygisk 与 Sui 引擎，云端同源同步"
    }

    val radio = when {
        selected && dark -> R.drawable.ic_radio_on_dark
        selected -> R.drawable.ic_radio_on_light
        dark -> R.drawable.ic_radio_off_dark
        else -> R.drawable.ic_radio_off_light
    }
    val shape = RoundedCornerShape(22.dp)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.985f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "choice-scale",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) P.ink else P.line,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "choice-border",
    )

    Row(
        modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.62f
            }
            .clip(shape)
            .background(P.card)
            .border(if (selected) 2.dp else 1.dp, borderColor, shape)
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ManagerEmblemTile(
            kind = spec.kind,
            size = 44.dp,
            modifier = Modifier.border(1.dp, P.line.copy(alpha = 0.6f), RoundedCornerShape(24)),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = spec.displayName,
                    color = if (enabled) P.ink else P.sub,
                    fontSize = 18.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (tagHighlighted) P.ink else P.soft)
                        .then(if (tagHighlighted) Modifier else Modifier.border(1.dp, P.line, CircleShape))
                        .padding(horizontal = 8.dp, vertical = 2.5.dp),
                ) {
                    Text(
                        text = tagText,
                        color = if (tagHighlighted) P.inverse else P.sub,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = detailCopy,
                color = P.sub,
                fontSize = 13.5.sp,
                lineHeight = 19.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AssetIcon(radio, null, Modifier.size(22.dp))
    }
}
