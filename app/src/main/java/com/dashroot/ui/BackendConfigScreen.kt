package com.dashroot.ui

import android.animation.ValueAnimator
import android.system.Os
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 「设置 → 会话后端与 Profile」独立子页：
 *
 * 极简克制的文案与统一弹簧动效（整页平滑入场、分区错峰、单选圆点与标签颜色平滑过渡、扩展目录可折叠）。
 */
@Composable
internal fun BackendConfigScreen(
    device: DetectedDevice,
    onBack: () -> Unit,
) {
    BackHandler { onBack() }
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val override by SessionBackendPrefs.state.collectAsState()
    var refreshTick by remember { mutableIntStateOf(0) }
    var uname by remember { mutableStateOf(device.kernelRelease.orEmpty()) }
    var backends by remember { mutableStateOf<List<DiscoveredBackend>>(emptyList()) }
    var profiles by remember { mutableStateOf<List<ProfileEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var showExtDirGuide by remember { mutableStateOf(false) }

    val pageEnter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (pageEnter.value < 1f) {
            pageEnter.animateTo(1f, tween(280, easing = WizardMotion.EnterEasing))
        }
    }

    LaunchedEffect(refreshTick) {
        loading = true
        withContext(Dispatchers.IO) {
            SessionBackendPrefs.load(context)
            val kernel = device.kernelRelease?.takeIf { it.isNotBlank() }
                ?: runCatching { Os.uname()?.release.orEmpty() }.getOrDefault("")
            val foundBackends = SessionProfileCatalog.discoverBackends(File(context.applicationInfo.nativeLibraryDir))
            val foundProfiles = SessionProfileCatalog.scanAllProfiles(context)
            uname = kernel
            backends = foundBackends
            profiles = foundProfiles
        }
        loading = false
    }

    val isPortedRom = remember(device) { SessionProfileCatalog.isPortedTargetDevice(device) }
    val plan = remember(uname, backends, profiles, override, device.securityPatch, isPortedRom) {
        SessionProfileCatalog.resolvePlan(uname, backends, profiles, override, device.securityPatch, isPortedRom)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(P.bg)
            .statusBarsPadding()
            .graphicsLayer {
                val t = pageEnter.value
                alpha = t
                translationY = (1f - t) * 12.dp.toPx()
                val s = 0.975f + 0.025f * t
                scaleX = s
                scaleY = s
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 860.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 顶部导航条
            Row(
                Modifier.fillMaxWidth().cascadeEnter(0, travelDp = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                BackendActionPill(
                    label = "‹ 返回设置",
                    inverted = false,
                    onClick = onBack,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BackendActionPill(
                        label = if (loading) "扫描中…" else "重新扫描",
                        inverted = false,
                        enabled = !loading,
                        onClick = { refreshTick++ },
                    )
                    if (override.hasAnyOverride) {
                        BackendActionPill(
                            label = "恢复自动",
                            inverted = true,
                            onClick = { SessionBackendPrefs.clear(context) },
                        )
                    }
                }
            }

            // 标题区
            Column(
                Modifier.cascadeEnter(0, travelDp = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    "会话后端与 Profile",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontSize = 28.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.8).sp,
                )
                Text(
                    "默认自动匹配，也可手动指定。",
                    color = P.sub,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                )
            }

            // 1. 当前方案卡
            val modeBadgeBg by animateColorAsState(
                targetValue = if (override.hasAnyOverride) P.ink else P.soft,
                animationSpec = tween(160),
                label = "backend-mode-bg",
            )
            val modeBadgeFg by animateColorAsState(
                targetValue = if (override.hasAnyOverride) P.inverse else P.sub,
                animationSpec = tween(160),
                label = "backend-mode-fg",
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .cascadeEnter(1, travelDp = 14.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(P.card)
                    .border(1.dp, P.line, RoundedCornerShape(22.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("当前方案", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(modeBadgeBg)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = if (override.hasAnyOverride) "手动指定" else "自动匹配",
                            color = modeBadgeFg,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                LocalSwap(if (loading) "扫描中…" else plan.summary) { summaryText ->
                    Text(
                        text = summaryText,
                        color = P.ink,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                HorizontalDivider(color = P.line)
                Text(
                    text = "${device.name} (${device.model}) · ${shortKernelRelease(uname.ifBlank { null })}",
                    color = P.sub,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            // 2. 执行组件 (.so) 强选区
            Column(
                Modifier.cascadeEnter(2, travelDp = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BackendConfigSectionHeader("执行组件", "NATIVE BACKEND")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(22.dp))
                        .selectableGroup(),
                ) {
                    BackendOptionRow(
                        title = "自动匹配",
                        subtitle = "按当前内核与补丁自动选择",
                        badge = if (!override.hasBackendOverride) "推荐" else null,
                        selected = !override.hasBackendOverride,
                        enabled = true,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            SessionBackendPrefs.update(context, override.copy(forcedBackendLibrary = ""))
                        },
                    )
                    backends.forEach { item ->
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = P.line)
                        val statusTag = when {
                            !item.exists -> "未内置"
                            !item.shaMatches -> "校验不符"
                            item.dynamicCustom -> "扩展"
                            else -> "已就绪"
                        }
                        val sub = if (item.sha256.isNotEmpty()) {
                            "${item.spec.libraryName} · ${item.sha256.take(8)}"
                        } else {
                            item.spec.libraryName
                        }
                        BackendOptionRow(
                            title = item.spec.displayName,
                            subtitle = sub,
                            badge = statusTag,
                            selected = override.forcedBackendLibrary == item.spec.libraryName,
                            enabled = item.ready,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                SessionBackendPrefs.update(
                                    context,
                                    override.copy(forcedBackendLibrary = item.spec.libraryName),
                                )
                            },
                        )
                    }
                }
            }

            // 3. Profile 配置强选区
            Column(
                Modifier.cascadeEnter(3, travelDp = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BackendConfigSectionHeader("Profile", "PROFILES")
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(P.card)
                        .border(1.dp, P.line, RoundedCornerShape(22.dp))
                        .selectableGroup(),
                ) {
                    BackendOptionRow(
                        title = "自动匹配",
                        subtitle = "使用适用的内置或扩展配置",
                        badge = if (!override.hasProfileOverride) "推荐" else null,
                        selected = !override.hasProfileOverride,
                        enabled = true,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            SessionBackendPrefs.update(context, override.copy(forcedProfileId = ""))
                        },
                    )
                    profiles.forEach { entry ->
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = P.line)
                        val matchedKernel = uname.isNotBlank() && entry.kernelRelease == uname
                        val sub = buildString {
                            append(entry.source.label)
                            if (entry.kernelRelease.isNotBlank()) {
                                append(" · ")
                                append(shortKernelRelease(entry.kernelRelease))
                            }
                        }
                        BackendOptionRow(
                            title = entry.displayName,
                            subtitle = sub,
                            badge = if (matchedKernel) "匹配本机" else null,
                            selected = override.forcedProfileId == entry.id,
                            enabled = true,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                SessionBackendPrefs.update(
                                    context,
                                    override.copy(forcedProfileId = entry.id),
                                )
                            },
                        )
                    }
                }

                // 可折叠的扩展目录说明（默认收起保持页面呼吸感）
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(18.dp)),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showExtDirGuide = !showExtDirGuide
                            }
                            .padding(horizontal = 15.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("扩展目录", color = P.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (showExtDirGuide) "收起" else "展开",
                            color = P.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    LocalReveal(showExtDirGuide) {
                        Column(
                            Modifier.padding(start = 15.dp, end = 15.dp, bottom = 13.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "原厂 98260 目录：assets/ext_profiles/98260/",
                                color = P.sub,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            Text(
                                "移植 ROM Re98260 目录：assets/ext_profiles/Re98260/",
                                color = P.sub,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            Text(
                                "设备热加载：${SessionProfileCatalog.externalExtProfilesDir().absolutePath}/Re98260/",
                                color = P.sub,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                            Text(
                                "添加文件后，点击右上角「重新扫描」。",
                                color = P.sub,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun BackendActionPill(
    label: String,
    inverted: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.96f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "backend-pill-scale",
    )
    Box(
        Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = if (!enabled) 0.55f else if (pressed) 0.85f else 1f
            }
            .clip(RoundedCornerShape(14.dp))
            .background(if (inverted) P.ink else P.card)
            .border(1.dp, if (inverted) P.ink else P.line, RoundedCornerShape(14.dp))
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 9.dp),
    ) {
        Text(
            text = label,
            color = if (inverted) P.inverse else P.ink,
            fontSize = 13.sp,
            fontWeight = if (inverted) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun BackendConfigSectionHeader(title: String, tag: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = P.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        Text(tag, color = P.sub.copy(alpha = 0.65f), fontSize = 10.5.sp, letterSpacing = 1.sp)
    }
}

@Composable
private fun BackendOptionRow(
    title: String,
    subtitle: String,
    badge: String?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val rowBg by animateColorAsState(
        targetValue = if (pressed && enabled) P.soft else Color.Transparent,
        animationSpec = tween(120),
        label = "backend-opt-bg",
    )
    val ringWidth by animateDpAsState(
        targetValue = if (selected) 6.dp else 1.5.dp,
        animationSpec = tween(160),
        label = "backend-opt-ring",
    )
    val ringColor by animateColorAsState(
        targetValue = if (selected) P.ink else P.line,
        animationSpec = tween(160),
        label = "backend-opt-ring-color",
    )
    val badgeBg by animateColorAsState(
        targetValue = if (selected) P.ink else P.soft,
        animationSpec = tween(160),
        label = "backend-opt-badge-bg",
    )
    val badgeFg by animateColorAsState(
        targetValue = if (selected) P.inverse else P.sub,
        animationSpec = tween(160),
        label = "backend-opt-badge-fg",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .background(rowBg)
            .graphicsLayer { alpha = if (enabled) 1f else 0.48f }
            .selectable(
                selected = selected,
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.RadioButton,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(20.dp)
                .clip(CircleShape)
                .border(ringWidth, ringColor, CircleShape),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    color = P.ink,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (!badge.isNullOrBlank()) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(badgeBg)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = badge,
                            color = badgeFg,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
            Text(
                text = subtitle,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
