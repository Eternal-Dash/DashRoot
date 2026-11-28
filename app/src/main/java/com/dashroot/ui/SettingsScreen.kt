package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 规整分组的「设置」页：
 *
 * 统一圆角(22dp)、1dp 细描边、40dp 左侧图标轨道与 inset 细分割线，
 * 按「工作环境与权限 → 外观与引导 → 恢复与维护 / 项目与支持」四组清晰排布；
 * 宽屏自动将下半区两组并列双栏展示，窄屏纵向延展。
 */
@Composable
internal fun SettingsScreen(
    dark: Boolean,
    setDark: (Boolean) -> Unit,
    reset: () -> Unit,
    restoreSummary: String,
    restoreRunning: Boolean,
    onRestoreRequest: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenSupport: () -> Unit,
    environmentCard: @Composable () -> Unit = { WorkspacePreparationCard() },
) {
    val replay = LocalReplayOnboarding.current
    val options = LocalOnboardingOptions.current
    val updateOptions = LocalUpdateOnboardingOptions.current
    var chooseDesign by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().cascadeEnter(0, travelDp = 12.dp)) {
            Text(
                "设置",
                modifier = Modifier.semantics { heading() },
                color = P.ink,
                fontSize = 30.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1).sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "管理工作环境、外观体验、恢复维护与项目支持。",
                color = P.sub,
                fontSize = 14.sp,
                lineHeight = 22.sp,
            )
        }

        Spacer(Modifier.height(20.dp))

        // 1. 工作环境与权限
        Column(Modifier.fillMaxWidth().cascadeEnter(1, travelDp = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("工作环境", "WORKSPACE")
            environmentCard()
        }

        Spacer(Modifier.height(20.dp))

        // 2. 外观与引导
        Column(Modifier.fillMaxWidth().cascadeEnter(2, travelDp = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("外观与引导", "APPEARANCE")
            SettingsGroupCard {
                SettingsSwitchRow(
                    lightIcon = R.drawable.ic_settings_light,
                    darkIcon = R.drawable.ic_settings_dark,
                    title = "深色外观",
                    subtitle = "切换极简黑白主题并平滑过渡",
                    checked = dark,
                    onCheckedChange = setDark,
                )
                SettingsInsetDivider()
                SettingsNavRow(
                    lightIcon = R.drawable.ic_overview_light,
                    darkIcon = R.drawable.ic_overview_dark,
                    title = "欢迎引导动效",
                    subtitle = "切换五页欢迎引导的转场与节奏风格",
                    badge = options.design.label,
                    onClick = { chooseDesign = true },
                )
                SettingsInsetDivider()
                SettingsSwitchRow(
                    lightIcon = R.drawable.ic_success_light,
                    darkIcon = R.drawable.ic_success_dark,
                    title = "完成页显示对勾",
                    subtitle = "适用于全部欢迎引导动效方案",
                    checked = options.showFinishCheck,
                    onCheckedChange = { updateOptions(options.copy(showFinishCheck = it)) },
                )
                SettingsInsetDivider()
                SettingsNavRow(
                    lightIcon = R.drawable.ic_info_light,
                    darkIcon = R.drawable.ic_info_dark,
                    title = "重新查看引导",
                    subtitle = "完整体验当前方案的五页欢迎引导",
                    onClick = replay,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        // 3 & 4. 恢复与维护 + 项目与支持（宽屏双栏对齐，窄屏纵向分组）
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 760.dp) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    SettingsMaintenanceSection(
                        restoreSummary = restoreSummary,
                        restoreRunning = restoreRunning,
                        onRestoreRequest = onRestoreRequest,
                        onReset = reset,
                        modifier = Modifier.weight(1f).fillMaxHeight().cascadeEnter(3, travelDp = 14.dp),
                    )
                    SettingsProjectSection(
                        onOpenSupport = onOpenSupport,
                        onOpenAbout = onOpenAbout,
                        modifier = Modifier.weight(1f).fillMaxHeight().cascadeEnter(4, travelDp = 14.dp),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    SettingsMaintenanceSection(
                        restoreSummary = restoreSummary,
                        restoreRunning = restoreRunning,
                        onRestoreRequest = onRestoreRequest,
                        onReset = reset,
                        modifier = Modifier.fillMaxWidth().cascadeEnter(3, travelDp = 14.dp),
                    )
                    SettingsProjectSection(
                        onOpenSupport = onOpenSupport,
                        onOpenAbout = onOpenAbout,
                        modifier = Modifier.fillMaxWidth().cascadeEnter(4, travelDp = 14.dp),
                    )
                }
            }
        }
    }

    if (chooseDesign) {
        OnboardingDesignDialog(
            current = options.design,
            onSelect = { updateOptions(options.copy(design = it)) },
            onDismiss = { chooseDesign = false },
        )
    }
}

@Composable
private fun SettingsMaintenanceSection(
    restoreSummary: String,
    restoreRunning: Boolean,
    onRestoreRequest: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel("恢复与维护", "MAINTENANCE")
        SettingsGroupCard(Modifier.fillMaxHeight()) {
            SettingsNavRow(
                lightIcon = R.drawable.ic_restart_light,
                darkIcon = R.drawable.ic_restart_dark,
                title = "一键恢复原厂",
                subtitle = restoreSummary,
                badge = if (restoreRunning) "恢复中" else null,
                badgeInverted = restoreRunning,
                onClick = onRestoreRequest,
            )
            SettingsInsetDivider()
            SettingsNavRow(
                lightIcon = R.drawable.ic_warning_light,
                darkIcon = R.drawable.ic_warning_dark,
                title = "重置流程状态",
                subtitle = "清除当前任务进度，保留已有镜像与日志",
                onClick = onReset,
            )
        }
    }
}

@Composable
private fun SettingsProjectSection(
    onOpenSupport: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel("项目与支持", "PROJECT")
        SettingsGroupCard(Modifier.fillMaxHeight()) {
            SettingsNavRow(
                lightIcon = R.drawable.ic_support_light,
                darkIcon = R.drawable.ic_support_dark,
                title = "支持开发",
                subtitle = "查看项目支持渠道",
                onClick = onOpenSupport,
            )
            SettingsInsetDivider()
            SettingsNavRow(
                lightIcon = R.drawable.ic_help_light,
                darkIcon = R.drawable.ic_help_dark,
                title = "关于 DashRoot",
                subtitle = "版本规格、适配范围与开源溯源",
                badge = "v${BuildConfig.VERSION_NAME}",
                onClick = onOpenAbout,
            )
        }
    }
}

@Composable
private fun SettingsSectionLabel(title: String, tag: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            color = P.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.2.sp,
        )
        Text(
            tag,
            color = P.sub.copy(alpha = 0.65f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.1.sp,
        )
    }
}

@Composable
private fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape),
        content = content,
    )
}

@Composable
private fun SettingsInsetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 70.dp, end = 16.dp),
        thickness = 1.dp,
        color = P.line,
    )
}

@Composable
private fun SettingsNavRow(
    @DrawableRes lightIcon: Int,
    @DrawableRes darkIcon: Int,
    title: String,
    subtitle: String,
    badge: String? = null,
    badgeInverted: Boolean = false,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val iconScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "settings-nav-icon",
    )
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 4f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "settings-nav-arrow",
    )
    val rowBg by animateColorAsState(
        targetValue = if (pressed) P.soft else Color.Transparent,
        animationSpec = tween(120),
        label = "settings-nav-bg",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .background(rowBg)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                .clip(RoundedCornerShape(13.dp))
                .background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(if (isDark) darkIcon else lightIcon, null, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = P.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badge != null) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (badgeInverted) P.ink else P.soft)
                    .border(1.dp, if (badgeInverted) P.ink else P.line, CircleShape)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                Text(
                    badge,
                    color = if (badgeInverted) P.inverse else P.ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
        }
        AssetIcon(
            if (isDark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null,
            Modifier.size(15.dp).graphicsLayer {
                alpha = if (pressed) 1f else 0.62f
                translationX = arrowNudge.dp.toPx()
            },
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    @DrawableRes lightIcon: Int,
    @DrawableRes darkIcon: Int,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val iconScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "settings-sw-icon",
    )
    val rowBg by animateColorAsState(
        targetValue = if (pressed) P.soft else Color.Transparent,
        animationSpec = tween(120),
        label = "settings-sw-bg",
    )

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .background(rowBg)
            .toggleable(
                value = checked,
                interactionSource = source,
                indication = null,
                role = Role.Switch,
                onValueChange = { next ->
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onCheckedChange(next)
                },
            )
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .graphicsLayer { scaleX = iconScale; scaleY = iconScale }
                .clip(RoundedCornerShape(13.dp))
                .background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            AssetIcon(if (isDark) darkIcon else lightIcon, null, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = P.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }
        MonochromeSwitch(checked = checked, pressed = pressed)
    }
}

/**
 * 定制单色弹簧开关：与 DashRoot 极简工业风统一，带阻尼滑动、按压微拉伸与平滑色彩过渡。
 */
@Composable
private fun MonochromeSwitch(checked: Boolean, pressed: Boolean) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val trackColor by animateColorAsState(
        targetValue = if (checked) P.ink else P.soft,
        animationSpec = if (reducedMotion) tween(0) else tween(200, easing = WizardMotion.EnterEasing),
        label = "mono-sw-track",
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) P.ink else P.line,
        animationSpec = if (reducedMotion) tween(0) else tween(200),
        label = "mono-sw-border",
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) P.inverse else P.sub,
        animationSpec = if (reducedMotion) tween(0) else tween(200),
        label = "mono-sw-thumb",
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (pressed && !reducedMotion) 24.dp else 20.dp,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.68f, stiffness = 560f),
        label = "mono-sw-w",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) (48.dp - thumbWidth - 4.dp) else 4.dp,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.72f, stiffness = 520f),
        label = "mono-sw-x",
    )

    Box(
        Modifier
            .width(48.dp)
            .height(28.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(1.dp, borderColor, CircleShape),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .width(thumbWidth)
                .height(20.dp)
                .clip(CircleShape)
                .background(thumbColor),
        )
    }
}

/**
 * 重构后的单色卡片式「欢迎引导动效」选择器，与应用内统一弹窗设计对齐。
 */
@Composable
private fun OnboardingDesignDialog(
    current: OnboardingDesign,
    onSelect: (OnboardingDesign) -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(28.dp)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .widthIn(max = 460.dp)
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
                            if (isDark) R.drawable.ic_overview_dark else R.drawable.ic_overview_light,
                            null,
                            Modifier.size(22.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("欢迎引导动效", color = P.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text("选择五页欢迎引导的转场风格", color = P.sub, fontSize = 12.5.sp)
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OnboardingDesign.entries.forEach { candidate ->
                        val selected = candidate == current
                        val optionSource = remember { MutableInteractionSource() }
                        val optionPressed by optionSource.collectIsPressedAsState()
                        val optionScale by animateFloatAsState(
                            targetValue = if (optionPressed && !reducedMotion) 0.975f else 1f,
                            animationSpec = WizardMotion.PressSpring,
                            label = "design-opt-scale",
                        )
                        val optionBg by animateColorAsState(
                            targetValue = if (selected) P.soft else P.card,
                            animationSpec = tween(180),
                            label = "design-opt-bg",
                        )
                        val optionBorder by animateColorAsState(
                            targetValue = if (selected) P.ink else P.line,
                            animationSpec = tween(180),
                            label = "design-opt-border",
                        )
                        val optShape = RoundedCornerShape(16.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .graphicsLayer { scaleX = optionScale; scaleY = optionScale }
                                .clip(optShape)
                                .background(optionBg)
                                .border(if (selected) 1.4.dp else 1.dp, optionBorder, optShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = optionSource,
                                    indication = null,
                                    role = Role.RadioButton,
                                ) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(candidate)
                                }
                                .padding(horizontal = 14.dp, vertical = 13.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val marker = when {
                                selected && isDark -> R.drawable.ic_radio_on_dark
                                selected -> R.drawable.ic_radio_on_light
                                isDark -> R.drawable.ic_radio_off_dark
                                else -> R.drawable.ic_radio_off_light
                            }
                            AssetIcon(marker, null, Modifier.size(20.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(candidate.label, color = P.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                                    if (selected) {
                                        Box(
                                            Modifier
                                                .clip(CircleShape)
                                                .background(P.ink)
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        ) {
                                            Text("当前", color = P.inverse, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                                Text(candidate.description, color = P.sub, fontSize = 12.5.sp, lineHeight = 18.5.sp)
                            }
                        }
                    }
                }

                val doneSource = remember { MutableInteractionSource() }
                val donePressed by doneSource.collectIsPressedAsState()
                val doneScale by animateFloatAsState(
                    targetValue = if (donePressed && !reducedMotion) 0.968f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "design-done-scale",
                )
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .graphicsLayer { scaleX = doneScale; scaleY = doneScale }
                        .clip(CircleShape)
                        .background(P.ink)
                        .clickable(interactionSource = doneSource, indication = null, role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("完成", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun SettingsPreviewFrame(dark: Boolean, allReady: Boolean = true) {
    val palette = if (dark) Dark else Light
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(palette.bg)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 22.dp),
            ) {
                SettingsScreen(
                    dark = dark,
                    setDark = {},
                    reset = {},
                    restoreSummary = "把 FactoryImage 的六个镜像写回当前运行槽(会先备份)",
                    restoreRunning = false,
                    onRestoreRequest = {},
                    onOpenAbout = {},
                    onOpenSupport = {},
                    environmentCard = {
                        WorkspaceEnvironmentCardContent(
                            storageGranted = true,
                            workspaceReady = true,
                            workspacePath = "/storage/emulated/0/TempFiles",
                            workspaceError = "",
                            notificationsEnabled = allReady,
                            onStorageAction = {},
                            onEnableNotifications = {},
                            onOpenNotificationSettings = {},
                        )
                    },
                )
            }
        }
    }
}

@Preview(name = "设置 · 竖屏浅色", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable
private fun SettingsPortraitLightPreview() { SettingsPreviewFrame(dark = false, allReady = true) }

@Preview(name = "设置 · 竖屏深色待授权", widthDp = 800, heightDp = 1280, showBackground = true)
@Composable
private fun SettingsPortraitDarkPreview() { SettingsPreviewFrame(dark = true, allReady = false) }
