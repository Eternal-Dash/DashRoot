package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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

/**
 * 极简单色「这不是我的管理器！」小巧纠正入口与点击展开询问弹窗：
 * - 平时仅呈现一行克制低调的小字提示，不抢占主视觉；
 * - 点击后弹出极简单色对话框，内部下拉选择栏默认收起，点击后才平滑展开全部 5 款 KSU 系管理器供点选。
 */
@Composable
internal fun ManagerIdentityCorrection(
    snapshot: MoreAccessSnapshot,
    modifier: Modifier = Modifier,
    darkSurface: Boolean = false,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var dialogOpen by rememberSaveable { mutableStateOf(false) }

    val currentSpec = snapshot.detectedKind?.let { ManagerCatalog.spec(it) }
    val actionLabel = if (currentSpec == null) "手动指定当前管理器" else "这不是我的管理器！"
    val isManual = snapshot.manualKind != null

    val mutedColor = if (darkSurface) Color.White.copy(alpha = 0.56f) else P.sub
    val accentBg = if (darkSurface) Color.White.copy(alpha = 0.10f) else P.soft
    val accentBorder = if (darkSurface) Color.White.copy(alpha = 0.18f) else P.line
    val accentInk = if (darkSurface) Color.White.copy(alpha = 0.90f) else P.ink

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                isManual && currentSpec != null -> "已手动指定：${currentSpec.displayName}"
                currentSpec != null -> "当前识别：${currentSpec.displayName}（${snapshot.detectionSource.label}）"
                else -> "未能唯一确认当前运行的管理器"
            },
            color = mutedColor,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )

        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(accentBg)
                .border(1.dp, accentBorder, CircleShape)
                .clickable(role = Role.Button) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    dialogOpen = true
                }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = actionLabel,
                color = accentInk,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }

    if (dialogOpen) {
        LaunchCorrectionDialog(snapshot) { dialogOpen = false }
    }
}

/**
 * 置换构建页副标题下方独立胶囊入口：
 * - 胶囊底色 + 左侧精致圆形「i」小图标 + 文案「不是你的管理器？」；
 * - 点击弹出极简单色下拉选择对话框，支持手动指定当前真实运行的管理器。
 */
@Composable
internal fun ManagerIdentityCorrectionPill(
    snapshot: MoreAccessSnapshot,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    var dialogOpen by rememberSaveable { mutableStateOf(false) }

    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "identity-pill-scale",
    )

    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(P.soft)
            .border(1.dp, P.line, CircleShape)
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                dialogOpen = true
            }
            .padding(horizontal = 11.dp, vertical = 4.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val iconInk = P.ink
        Canvas(Modifier.size(14.dp)) {
            val stroke = 1.4.dp.toPx()
            val r = (size.minDimension - stroke) / 2f
            val c = Offset(size.width / 2f, size.height / 2f)
            drawCircle(color = iconInk.copy(alpha = 0.72f), radius = r, center = c, style = Stroke(width = stroke))
            drawCircle(color = iconInk.copy(alpha = 0.88f), radius = 1.05.dp.toPx(), center = Offset(c.x, c.y - 3.0.dp.toPx()))
            drawLine(
                color = iconInk.copy(alpha = 0.88f),
                start = Offset(c.x, c.y - 0.6.dp.toPx()),
                end = Offset(c.x, c.y + 3.4.dp.toPx()),
                strokeWidth = 1.45.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        Text(
            text = "不是你的管理器？",
            color = P.ink,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }

    if (dialogOpen) {
        LaunchCorrectionDialog(snapshot) { dialogOpen = false }
    }
}

@Composable
internal fun LaunchCorrectionDialog(
    snapshot: MoreAccessSnapshot,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val installedPackageMap = remember(snapshot.inspectionsByKind) {
        snapshot.inspectionsByKind.mapValues { it.value.installedPackage }
    }
    val icons by rememberManagerIcons(snapshot.inspectionsByKind.hashCode(), installedPackageMap)
    CompositionLocalProvider(LocalManagerIcons provides icons) {
        ManagerIdentityCorrectionDialog(
            snapshot = snapshot,
            onConfirm = { picked ->
                ManagerIdentityOverridePrefs.setManualOverride(
                    context = context.applicationContext,
                    kind = picked,
                    currentSuVersionCode = snapshot.suVersionCode,
                )
                onDismiss()
            },
            onResetAuto = {
                ManagerIdentityOverridePrefs.clearManualOverride(context.applicationContext)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun ManagerIdentityCorrectionDialog(
    snapshot: MoreAccessSnapshot,
    onConfirm: (ManagerKind) -> Unit,
    onResetAuto: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    var selectedKind by rememberSaveable(snapshot.detectedKind, snapshot.manualKind) {
        mutableStateOf(snapshot.manualKind ?: snapshot.detectedKind)
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (reducedMotion) tween(0) else tween(220, easing = WizardMotion.EnterEasing),
        label = "mgr-corr-chevron",
    )

    val selectedSpec = selectedKind?.let { ManagerCatalog.spec(it) }
    val selectedIns = selectedKind?.let { snapshot.inspectionsByKind[it] }
    val canConfirm = selectedKind != null

    val shape = RoundedCornerShape(28.dp)
    val selectorShape = RoundedCornerShape(18.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .dialogEnter(),
            shape = shape,
            color = P.card,
            tonalElevation = 0.dp,
            shadowElevation = 20.dp,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, P.line, shape)
                    .padding(horizontal = 22.dp, vertical = 22.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 标题区
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "你真正使用的管理器是什么？",
                        color = P.ink,
                        fontSize = 18.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "若卸载管理器或系统残留组件导致识别异常，点击下方选择栏展开并指定当前实际运行的方案。",
                        color = P.sub,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                    )
                }

                // 点击后才展开的折叠选择器
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(selectorShape)
                        .background(P.soft)
                        .border(1.dp, if (expanded) P.ink else P.line, selectorShape),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                expanded = !expanded
                            }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (selectedKind != null) {
                            ManagerEmblemTile(
                                kind = selectedKind!!,
                                size = 34.dp,
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(P.card)
                                    .border(1.dp, P.line, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("?", color = P.sub, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = selectedSpec?.displayName ?: "请选择当前运行的管理器",
                                color = P.ink,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    selectedIns != null && SchemeSwitchRepository.isManagerPresent(selectedIns) ->
                                        "已安装 · ${selectedIns.installedDisplay}"
                                    selectedSpec != null -> "当前未安装 APK（支持作为切出起点）"
                                    else -> "点击此处展开 5 款 KSU 系管理器列表"
                                },
                                color = P.sub,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = if (expanded) "收起" else "展开",
                                color = P.sub,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            MonochromeChevronDown(
                                tint = P.ink,
                                modifier = Modifier
                                    .size(15.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = expanded,
                        enter = expandVertically(
                            animationSpec = tween(if (reducedMotion) 0 else 240, easing = WizardMotion.EnterEasing),
                        ) + fadeIn(tween(if (reducedMotion) 0 else 180)),
                        exit = shrinkVertically(
                            animationSpec = tween(if (reducedMotion) 0 else 200, easing = WizardMotion.ExitEasing),
                        ) + fadeOut(tween(if (reducedMotion) 0 else 140)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(P.card),
                        ) {
                            HorizontalDivider(color = P.line, thickness = 1.dp)
                            ManagerCatalog.enabledSpecs.forEachIndexed { idx, spec ->
                                val picked = selectedKind == spec.kind
                                val ins = snapshot.inspectionsByKind[spec.kind]
                                val installed = SchemeSwitchRepository.isManagerPresent(ins)
                                val rowBg by animateColorAsState(
                                    targetValue = if (picked) P.soft else Color.Transparent,
                                    animationSpec = tween(150),
                                    label = "mgr-item-bg",
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(rowBg)
                                        .clickable(role = Role.RadioButton) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedKind = spec.kind
                                            expanded = false
                                        }
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                                ) {
                                    ManagerEmblemTile(kind = spec.kind, size = 30.dp)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text(
                                            text = spec.displayName,
                                            color = P.ink,
                                            fontSize = 14.sp,
                                            fontWeight = if (picked) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = if (installed) {
                                                ins?.installedDisplay ?: "已安装"
                                            } else {
                                                "未安装 APK"
                                            },
                                            color = P.sub,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .border(if (picked) 5.dp else 1.5.dp, if (picked) P.ink else P.line, CircleShape),
                                    )
                                }
                                if (idx < ManagerCatalog.enabledSpecs.lastIndex) {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 55.dp, end = 14.dp),
                                        color = P.line.copy(alpha = 0.6f),
                                        thickness = 0.8.dp,
                                    )
                                }
                            }
                        }
                    }
                }

                // 已手动覆写时允许一键恢复自动检测
                if (snapshot.manualKind != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onResetAuto()
                            }
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "恢复自动识别",
                            color = P.sub,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // 底部取消 / 确认按钮
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cancelSource = remember { MutableInteractionSource() }
                    val cancelPressed by cancelSource.collectIsPressedAsState()
                    val cancelScale by animateFloatAsState(
                        targetValue = if (cancelPressed && !reducedMotion) 0.968f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "corr-cancel-scale",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(45.dp)
                            .graphicsLayer { scaleX = cancelScale; scaleY = cancelScale }
                            .clip(CircleShape)
                            .background(P.soft)
                            .border(1.dp, P.line, CircleShape)
                            .clickable(
                                interactionSource = cancelSource,
                                indication = null,
                                role = Role.Button,
                                onClick = onDismiss,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("取消", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }

                    val okSource = remember { MutableInteractionSource() }
                    val okPressed by okSource.collectIsPressedAsState()
                    val okScale by animateFloatAsState(
                        targetValue = if (okPressed && canConfirm && !reducedMotion) 0.968f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "corr-ok-scale",
                    )
                    Box(
                        Modifier
                            .weight(1.25f)
                            .height(45.dp)
                            .graphicsLayer {
                                scaleX = okScale
                                scaleY = okScale
                                alpha = if (canConfirm) 1f else 0.42f
                            }
                            .clip(CircleShape)
                            .background(P.ink)
                            .clickable(
                                enabled = canConfirm,
                                interactionSource = okSource,
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    selectedKind?.let {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onConfirm(it)
                                    }
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("确认指定", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonochromeChevronDown(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawPath(
            path = Path().apply {
                moveTo(w * 0.22f, h * 0.36f)
                lineTo(w * 0.50f, h * 0.66f)
                lineTo(w * 0.78f, h * 0.36f)
            },
            color = tint,
            style = stroke,
        )
    }
}
