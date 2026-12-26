package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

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
    onOpenBackendConfig: () -> Unit = {},
    environmentCard: @Composable () -> Unit = { WorkspacePreparationCard() },
) {
    val replay = LocalReplayOnboarding.current
    val options = LocalOnboardingOptions.current
    val updateOptions = LocalUpdateOnboardingOptions.current
    val settingsContext = LocalContext.current
    val backendOverride by SessionBackendPrefs.state.collectAsState()
    val debugBypass by DebugBypassPrefs.state.collectAsState()
    LaunchedEffect(Unit) {
        SessionBackendPrefs.load(settingsContext)
        DebugBypassPrefs.load(settingsContext)
    }
    var chooseDesign by rememberSaveable { mutableStateOf(false) }
    var showDebugUnlock by rememberSaveable { mutableStateOf(false) }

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
            SettingsGroupCard {
                SettingsNavRow(
                    lightIcon = R.drawable.ic_settings_light,
                    darkIcon = R.drawable.ic_settings_dark,
                    title = "会话后端与 Profile",
                    subtitle = "查看自动匹配，或手动指定组件与 Profile",
                    badge = SessionBackendPrefs.badgeSummary(backendOverride),
                    badgeInverted = backendOverride.hasAnyOverride,
                    onClick = onOpenBackendConfig,
                )
                SettingsInsetDivider()
                SettingsDebugBypassRow(
                    checked = debugBypass,
                    onRequestUnlock = { showDebugUnlock = true },
                    onDisable = { DebugBypassPrefs.setEnabled(settingsContext, false) },
                )
            }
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
                    Modifier.fillMaxWidth().cascadeEnter(3, travelDp = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    SettingsMaintenanceSection(
                        restoreSummary = restoreSummary,
                        restoreRunning = restoreRunning,
                        onRestoreRequest = onRestoreRequest,
                        onReset = reset,
                        modifier = Modifier.weight(1f),
                    )
                    SettingsProjectSection(
                        onOpenSupport = onOpenSupport,
                        onOpenAbout = onOpenAbout,
                        modifier = Modifier.weight(1f),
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
        Spacer(Modifier.height(20.dp))

        // 5. 作者（独立铭牌卡片）
        Column(Modifier.fillMaxWidth().cascadeEnter(4, travelDp = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("作者", "AUTHOR")
            SettingsAuthorShowcaseCard()
        }

        Spacer(Modifier.height(20.dp))

        // 6. 贡献者（独立铭牌卡片，内部分割线区分两人）
        Column(Modifier.fillMaxWidth().cascadeEnter(5, travelDp = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SettingsSectionLabel("贡献者", "CONTRIBUTORS")
            SettingsContributorsShowcaseCard()
        }
    }

    if (chooseDesign) {
        OnboardingDesignDialog(
            current = options.design,
            onSelect = { updateOptions(options.copy(design = it)) },
            onDismiss = { chooseDesign = false },
        )
    }

    if (showDebugUnlock) {
        DebugUnlockDialog(
            onUnlocked = {
                DebugBypassPrefs.setEnabled(settingsContext, true)
                showDebugUnlock = false
            },
            onDismiss = { showDebugUnlock = false },
        )
    }
}

@Composable
private fun RingedCircleAvatar(
    @DrawableRes avatarRes: Int,
    contentDescription: String,
    size: Dp = 54.dp,
) {
    val gap = 2.5.dp
    val ringWidth = 1.45.dp
    Box(
        modifier = Modifier
            .size(size + (gap + ringWidth) * 2)
            .border(ringWidth, P.ink, CircleShape)
            .padding(gap + ringWidth),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(avatarRes),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape),
        )
    }
}

@Composable
private fun CreditTagPill(text: String, inverted: Boolean = false) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(if (inverted) P.ink else P.soft)
            .then(if (inverted) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = if (inverted) P.inverse else P.sub,
            fontSize = 10.5.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * 极简单色工程铭牌风格的「作者」独立卡片：
 * 左侧实心细标尺 + 右下角克制同心弧水印 + 清晰的姓名层级与工艺标签，零光污染。
 */
@Composable
private fun SettingsAuthorShowcaseCard() {
    val shape = RoundedCornerShape(22.dp)
    val ink = P.ink
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val pivot = Offset(size.width - 18.dp.toPx(), size.height + 10.dp.toPx())
            val thin = Stroke(width = 1.dp.toPx())
            val arc = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round)
            val r1 = 62.dp.toPx()
            val r2 = 104.dp.toPx()
            drawCircle(ink.copy(alpha = 0.045f), r1, pivot, style = thin)
            drawCircle(ink.copy(alpha = 0.030f), r2, pivot, style = thin)
            drawArc(
                color = ink.copy(alpha = 0.09f),
                startAngle = 195f,
                sweepAngle = 58f,
                useCenter = false,
                topLeft = Offset(pivot.x - r2, pivot.y - r2),
                size = Size(r2 * 2f, r2 * 2f),
                style = arc,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 左侧主理人标识细条
            Box(
                Modifier
                    .width(3.5.dp)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .clip(CircleShape)
                    .background(P.ink),
            )
            RingedCircleAvatar(
                avatarRes = R.drawable.avatar_author_eternaldash,
                contentDescription = "EternalDash 头像",
                size = 58.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(P.ink))
                        Text(
                            text = "PROJECT LEAD",
                            color = P.sub,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.0.sp,
                        )
                    }
                    CreditTagPill("主线作者", inverted = true)
                }

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "EternalDash",
                        color = P.ink,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                    )
                    Text(
                        text = "/ 恒定破折号",
                        color = P.sub,
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Text(
                    text = "项目发起人与主线负责人，主导整体架构、交互体验与全链路构建落地。",
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 19.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    Modifier.padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    CreditTagPill("整体架构")
                    CreditTagPill("交互设计")
                    CreditTagPill("主线维护")
                }
            }
        }
    }
}

/**
 * 极简单色铭牌风格的「贡献者」独立卡片：
 * 顶栏标注成员数 + 编号编排 + 精细分割线，完整保留微距黑环头像与两处删除线彩蛋。
 */
@Composable
private fun SettingsContributorsShowcaseCard() {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape),
    ) {
        // 卡片轻质感眉栏
        Row(
            Modifier
                .fillMaxWidth()
                .background(P.soft)
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(P.ink))
                Text(
                    text = "CORE CONTRIBUTORS",
                    color = P.sub,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.0.sp,
                )
            }
            Text(
                text = "02 MEMBERS",
                color = P.sub.copy(alpha = 0.72f),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.8.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        HorizontalDivider(color = P.line)

        SettingsContributorRow(
            index = "01",
            avatarRes = R.drawable.avatar_contrib_endlessq,
            avatarDescription = "EndlessQ 头像",
            name = "EndlessQ",
            roleBadge = "主线 · DashRoot Relay",
            struckTag = "劳模",
            bio = "主线核心开发与维护者，同时担任支线 DashRoot Relay 的主要开发者，为项目演进贡献良多。",
            struckFootnote = "主线其实借鉴了很多的支线设计…",
        )
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = P.line)
        SettingsContributorRow(
            index = "02",
            avatarRes = R.drawable.avatar_contrib_analytical,
            avatarDescription = "Analytical_CN 头像",
            name = "Analytical_CN",
            roleBadge = "原始版本构想",
            bio = "原始版本构想提出者，极早期的想法与探讨为作者开启这个项目提供了最初的契机。",
        )
    }
}

@Composable
private fun SettingsContributorRow(
    index: String,
    @DrawableRes avatarRes: Int,
    avatarDescription: String,
    name: String,
    roleBadge: String,
    bio: String,
    struckTag: String? = null,
    struckFootnote: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 17.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        RingedCircleAvatar(
            avatarRes = avatarRes,
            contentDescription = avatarDescription,
            size = 54.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Text(
                        text = name,
                        color = P.ink,
                        fontSize = 16.5.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!struckTag.isNullOrBlank()) {
                        Text(
                            text = struckTag,
                            color = P.sub.copy(alpha = 0.72f),
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.LineThrough,
                            maxLines = 1,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    CreditTagPill(roleBadge)
                    Text(
                        text = index,
                        color = P.sub.copy(alpha = 0.55f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
            Text(
                text = bio,
                color = P.sub,
                fontSize = 13.sp,
                lineHeight = 19.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!struckFootnote.isNullOrBlank()) {
                Text(
                    text = struckFootnote,
                    color = P.sub.copy(alpha = 0.58f),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    textDecoration = TextDecoration.LineThrough,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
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
        SettingsGroupCard {
            SettingsNavRow(
                lightIcon = R.drawable.ic_restart_light,
                darkIcon = R.drawable.ic_restart_dark,
                title = "一键还原",
                subtitle = restoreSummary,
                badge = if (restoreRunning) "还原中" else null,
                badgeInverted = restoreRunning,
                iconYOffset = 0.5.dp,
                singleLineSubtitle = true,
                onClick = onRestoreRequest,
            )
            SettingsInsetDivider()
            SettingsNavRow(
                lightIcon = R.drawable.ic_warning_light,
                darkIcon = R.drawable.ic_warning_dark,
                title = "重置流程状态",
                subtitle = "清除进度，保留镜像与日志",
                iconYOffset = (-1.1).dp,
                singleLineSubtitle = true,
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
        SettingsGroupCard {
            SettingsNavRow(
                lightIcon = R.drawable.ic_support_light,
                darkIcon = R.drawable.ic_support_dark,
                title = "支持开发",
                subtitle = "查看项目支持渠道",
                iconYOffset = 1.2.dp,
                singleLineSubtitle = true,
                onClick = onOpenSupport,
            )
            SettingsInsetDivider()
            SettingsNavRow(
                lightIcon = R.drawable.ic_help_light,
                darkIcon = R.drawable.ic_help_dark,
                title = "关于 DashRoot",
                subtitle = "版本、适配与开源信息",
                badge = "v${BuildConfig.VERSION_NAME}",
                singleLineSubtitle = true,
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
    iconYOffset: androidx.compose.ui.unit.Dp = 0.dp,
    singleLineSubtitle: Boolean = false,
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
            .heightIn(min = 74.dp)
            .background(rowBg)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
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
            AssetIcon(
                if (isDark) darkIcon else lightIcon,
                null,
                Modifier.size(20.dp).offset(y = iconYOffset),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                color = P.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                maxLines = if (singleLineSubtitle) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
 * 极简单色挂锁图形（Canvas 矢量绘制，零额外图片资源依赖）：
 * locked = true 时显示闭锁，locked = false 时锁梁微抬表示已解锁。
 */
@Composable
private fun MonochromePadlockIcon(
    locked: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val strokePx = (w * 0.125f).coerceAtLeast(1.3f)
        val stroke = Stroke(width = strokePx, cap = StrokeCap.Round)
        val bodyTop = h * 0.45f
        val bodyHeight = h * 0.47f
        val bodyLeft = w * 0.16f
        val bodyWidth = w * 0.68f
        val corner = w * 0.14f

        // 锁梁（解锁态略向右抬起）
        val shackleW = w * 0.42f
        val shackleH = h * 0.36f
        val shackleLeft = (w - shackleW) / 2f + if (locked) 0f else w * 0.08f
        val shackleTop = h * (if (locked) 0.14f else 0.09f)
        drawArc(
            color = tint,
            startAngle = 180f,
            sweepAngle = if (locked) 180f else 150f,
            useCenter = false,
            topLeft = Offset(shackleLeft, shackleTop),
            size = Size(shackleW, shackleH),
            style = stroke,
        )
        drawLine(
            color = tint,
            start = Offset(shackleLeft, shackleTop + shackleH / 2f),
            end = Offset(shackleLeft, bodyTop),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
        )
        if (locked) {
            drawLine(
                color = tint,
                start = Offset(shackleLeft + shackleW, shackleTop + shackleH / 2f),
                end = Offset(shackleLeft + shackleW, bodyTop),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
            )
        }

        // 锁体
        drawRoundRect(
            color = tint,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(corner, corner),
            style = stroke,
        )

        // 中心锁孔点
        drawCircle(
            color = tint,
            radius = (w * 0.07f).coerceAtLeast(1.2f),
            center = Offset(w / 2f, bodyTop + bodyHeight * 0.48f),
        )
    }
}

/**
 * 带密码锁门禁的「调试模式 · 跳过前置拦截」设置行：
 * 未开启时显示闭锁标识，点击后唤起密码解锁弹窗；开启后再次点击可直接关闭并重新上锁。
 */
@Composable
private fun SettingsDebugBypassRow(
    checked: Boolean,
    onRequestUnlock: () -> Unit,
    onDisable: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val iconScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "settings-debug-icon",
    )
    val rowBg by animateColorAsState(
        targetValue = if (pressed) P.soft else Color.Transparent,
        animationSpec = tween(120),
        label = "settings-debug-bg",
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
                    if (next) onRequestUnlock() else onDisable()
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
            AssetIcon(
                if (isDark) R.drawable.ic_warning_dark else R.drawable.ic_warning_light,
                null,
                Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    text = "调试模式 · 跳过前置拦截",
                    color = P.ink,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (checked) P.ink else P.soft)
                        .border(1.dp, if (checked) P.ink else P.line, CircleShape)
                        .padding(horizontal = 7.dp, vertical = 2.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    MonochromePadlockIcon(
                        locked = !checked,
                        tint = if (checked) P.inverse else P.sub,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = if (checked) "已解锁" else "已锁定",
                        color = if (checked) P.inverse else P.sub,
                        fontSize = 10.sp,
                        lineHeight = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = if (checked) {
                    "已解锁：跳过旧版管理器、已有 Root、重启门禁及兼容/BL 限制（关闭后自动重锁）"
                } else {
                    "开发验收用：点击后输入解锁密码方可启用，防止日常使用误触"
                },
                color = P.sub,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
            )
        }
        MonochromeSwitch(checked = checked, pressed = pressed)
    }
}

/**
 * 极简单色「解锁调试模式」密码验证弹窗：
 * 需输入口令 `114514` 方可启用调试模式，错误时提供轻量摇晃与提示。
 */
@Composable
private fun DebugUnlockDialog(
    onUnlocked: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val shakeOffset = remember { Animatable(0f) }

    var passcode by rememberSaveable { mutableStateOf("") }
    var revealText by rememberSaveable { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    fun submit() {
        if (DebugBypassPrefs.verifyUnlockPasscode(passcode)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onUnlocked()
        } else {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            errorText = "密码不正确，无法解锁调试模式"
            if (!reducedMotion) {
                scope.launch {
                    shakeOffset.snapTo(0f)
                    for (dx in listOf(-8f, 8f, -5f, 5f, 0f)) {
                        shakeOffset.animateTo(dx, tween(45))
                    }
                }
            }
        }
    }

    val shape = RoundedCornerShape(28.dp)
    val fieldShape = RoundedCornerShape(16.dp)
    val canSubmit = passcode.isNotBlank()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .padding(horizontal = 22.dp)
                .widthIn(max = 430.dp)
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
                    .padding(horizontal = 22.dp, vertical = 22.dp),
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
                        MonochromePadlockIcon(
                            locked = true,
                            tint = P.ink,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "解锁调试模式",
                            color = P.ink,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "请输入开发者解锁密码以跳过前置拦截",
                            color = P.sub,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationX = shakeOffset.value.dp.toPx() }
                            .clip(fieldShape)
                            .background(P.soft)
                            .border(
                                width = if (errorText != null) 1.5.dp else 1.dp,
                                color = if (errorText != null) P.ink else P.line,
                                shape = fieldShape,
                            )
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (passcode.isEmpty()) {
                                Text(
                                    text = "输入解锁密码",
                                    color = P.sub.copy(alpha = 0.65f),
                                    fontSize = 15.sp,
                                )
                            }
                            BasicTextField(
                                value = passcode,
                                onValueChange = { raw ->
                                    val filtered = raw.filter { it.isDigit() }.take(16)
                                    passcode = filtered
                                    if (errorText != null) errorText = null
                                },
                                singleLine = true,
                                cursorBrush = SolidColor(P.ink),
                                textStyle = TextStyle(
                                    color = P.ink,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = if (revealText) 1.6.sp else 3.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                visualTransformation = if (revealText) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.NumberPassword,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(onDone = { if (canSubmit) submit() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester),
                            )
                        }
                        Text(
                            text = if (revealText) "隐藏" else "显示",
                            color = P.sub,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { revealText = !revealText }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }

                    if (errorText != null) {
                        Text(
                            text = errorText.orEmpty(),
                            color = P.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    } else {
                        Text(
                            text = "关闭调试模式开关后将自动重新上锁。",
                            color = P.sub,
                            fontSize = 11.5.sp,
                            lineHeight = 16.5.sp,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val cancelSource = remember { MutableInteractionSource() }
                    val cancelPressed by cancelSource.collectIsPressedAsState()
                    val cancelScale by animateFloatAsState(
                        targetValue = if (cancelPressed && !reducedMotion) 0.968f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "debug-cancel-scale",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(46.dp)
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

                    val confirmSource = remember { MutableInteractionSource() }
                    val confirmPressed by confirmSource.collectIsPressedAsState()
                    val confirmScale by animateFloatAsState(
                        targetValue = if (confirmPressed && canSubmit && !reducedMotion) 0.968f else 1f,
                        animationSpec = WizardMotion.PressSpring,
                        label = "debug-confirm-scale",
                    )
                    Box(
                        Modifier
                            .weight(1.25f)
                            .height(46.dp)
                            .graphicsLayer {
                                scaleX = confirmScale
                                scaleY = confirmScale
                                alpha = if (canSubmit) 1f else 0.42f
                            }
                            .clip(CircleShape)
                            .background(P.ink)
                            .clickable(
                                enabled = canSubmit,
                                interactionSource = confirmSource,
                                indication = null,
                                role = Role.Button,
                                onClick = ::submit,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("确认解锁", color = P.inverse, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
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
                    restoreSummary = "还原流程前镜像，不保证为原厂",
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
