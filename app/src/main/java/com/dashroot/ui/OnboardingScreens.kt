package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun OnboardingStage(
    options: OnboardingOptions,
    motion: OnboardingMotionState,
    page: Int,
    accepted: Boolean,
    onAcceptedChange: (Boolean) -> Unit,
    introExpanded: Boolean,
    onIntroExpandedChange: (Boolean) -> Unit,
    introScroll: ScrollState,
    noticeScroll: ScrollState,
    doNotShowAgain: Boolean,
    onDoNotShowAgainChange: (Boolean) -> Unit,
    onCredits: () -> Unit,
    deviceVerification: OnboardingDeviceVerification,
    onVerifyDevice: () -> Unit,
    permissions: OnboardingPermissions,
    workspaceError: Boolean,
    onRefreshPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val design = options.design
    val textTravel = with(LocalDensity.current) { 18.dp.roundToPx() }
    BoxWithConstraints(modifier.clipToBounds().padding(horizontal = 22.dp), contentAlignment = Alignment.Center) {
        val availableHeight = maxHeight
        val wide = maxWidth >= 680.dp
        val short = maxHeight < 365.dp
        val split = wide && (design != OnboardingDesign.SCULPTURE || short)
        val artFirst = design != OnboardingDesign.ASSEMBLY
        val greeting = page == 0 || page == LAST_PAGE
        val artHeight = (maxHeight * if (short) .25f else .34f).coerceAtMost(if (wide) 226.dp else 204.dp)
        val artInk = P.ink
        val copy: @Composable (Modifier) -> Unit = { placement ->
            AnimatedContent(
                targetState = page,
                modifier = placement.clipToBounds(),
                contentAlignment = if (split) Alignment.CenterStart else Alignment.TopStart,
                transitionSpec = {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        val direction = if (targetState > initialState) 1 else -1
                        val incoming = fadeIn(tween(210, delayMillis = 45, easing = OnboardingSettleEasing)) +
                            slideInVertically(tween(250, delayMillis = 35, easing = OnboardingSettleEasing)) { direction * textTravel }
                        val outgoing = fadeOut(tween(105, easing = WizardMotion.ExitEasing)) +
                            slideOutVertically(tween(105, easing = WizardMotion.ExitEasing)) { -direction * (textTravel / 2) }
                        (incoming togetherWith outgoing).using(null)
                    } else {
                        (EnterTransition.None togetherWith ExitTransition.None).using(null)
                    }
                },
                label = "Onboarding copy",
            ) { copyPage ->
                val scroll = if (copyPage == 1) introScroll else rememberScrollState()
                val centered = !split && (copyPage == 0 || copyPage == LAST_PAGE)
                Column(
                    Modifier.fillMaxWidth()
                        .then(if (copyPage == 3) Modifier else Modifier.verticalScroll(scroll))
                        .padding(horizontal = if (split) 10.dp else 2.dp, vertical = 8.dp),
                    horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    when (copyPage) {
                        0 -> PageHeading("欢迎使用 DashRoot", "先了解设备、授权与两阶段构建流程。", centered, prominent = true)
                        1 -> Introduction(introExpanded) { if (copyPage == page) onIntroExpandedChange(it) }
                        2 -> {
                            PageHeading("设备与授权", "开启文件访问即可继续；通知可选，只影响后台进度提示。")
                            Spacer(Modifier.height(14.dp))
                            DeviceVerificationCard(deviceVerification) { if (copyPage == page) onVerifyDevice() }
                            Spacer(Modifier.height(10.dp))
                            OnboardingPermissionGroup(
                                permissions, workspaceError, copyPage == page,
                                onRefreshPermissions,
                            )
                        }
                        3 -> {
                            PageHeading("使用须知", "请阅读以下内容后确认。")
                            Spacer(Modifier.height(12.dp))
                            NoticeCard(
                                noticeScroll, { if (copyPage == page) onCredits() },
                                Modifier.weight(1f, fill = false).heightIn(max = 240.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            OnboardingCheck("我已阅读并了解以上内容", accepted, copyPage == page, onAcceptedChange)
                        }
                        LAST_PAGE -> {
                            PageHeading("引导已完成", "从主页查看设备和系统。设备是否就绪，以实际检查结果为准。", centered, prominent = true)
                            Spacer(Modifier.height(12.dp))
                            OnboardingCheck("不再显示", doNotShowAgain, copyPage == page, onDoNotShowAgainChange)
                        }
                    }
                }
            }
        }
        if (split) {
            // Keep the split frame fixed across all five pages so the art has one stable anchor.
            val shift = if (artFirst) 0.dp else 20.dp
            val maxFrame = if (artFirst) 980.dp else 944.dp
            Row(
                Modifier.offset(x = shift).widthIn(max = maxFrame).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val art = Modifier.weight(1f).heightIn(max = 380.dp).fillMaxHeight()
                val content = Modifier.weight(1f).heightIn(max = availableHeight)
                if (artFirst) {
                    OnboardingArt(design, motion, artInk, options.showFinishCheck, art)
                    copy(content)
                } else {
                    copy(content)
                    OnboardingArt(design, motion, artInk, options.showFinishCheck, art)
                }
            }
        } else {
            val topInset = when {
                !wide && availableHeight >= 680.dp -> (availableHeight * .09f).coerceAtMost(68.dp)
                else -> (availableHeight * .055f).coerceAtMost(30.dp)
            }
            Column(
                Modifier.fillMaxSize().padding(top = topInset),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OnboardingArt(design, motion, artInk, options.showFinishCheck, Modifier.widthIn(max = 390.dp).fillMaxWidth().height(artHeight))
                val gap = if (short) 4.dp else 12.dp
                Spacer(Modifier.height(gap))
                copy(Modifier.widthIn(max = if (greeting) 700.dp else 610.dp).fillMaxWidth()
                    .heightIn(max = (availableHeight - artHeight - gap - topInset).coerceAtLeast(0.dp)))
            }
        }
    }
}

@Composable
private fun PageHeading(title: String, subtitle: String, centered: Boolean = false, prominent: Boolean = false) {
    val alignment = if (centered) TextAlign.Center else TextAlign.Start
    val size = if (prominent) 39.sp else 31.sp
    Text(title, modifier = Modifier.fillMaxWidth().semantics { heading() }, color = P.ink,
        fontSize = size, lineHeight = size * 1.16f, fontWeight = FontWeight.SemiBold, textAlign = alignment)
    Spacer(Modifier.height(7.dp))
    Text(subtitle, modifier = Modifier.fillMaxWidth(), color = P.sub, fontSize = 15.sp, lineHeight = 23.sp, textAlign = alignment)
}

@Composable
private fun Introduction(expanded: Boolean, onExpandedChange: (Boolean) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    PageHeading("构建流程", "先核对设备，再选择管理器。需要授权时，由您在管理器中确认。")
    Spacer(Modifier.height(16.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(22.dp))
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        ReadingItem("第一阶段", "素材与信任链", "提权后提取必要镜像，重签后写入替换信任链。")
        HorizontalDivider(Modifier.padding(vertical = 13.dp), color = P.line)
        ReadingItem("第二阶段", "管理器与固化", "重启后临时提权，修补启动镜像并非链式重签，写入以固化权限。")
    }
    Spacer(Modifier.height(12.dp))
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.98f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "intro-toggle-scale",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
        label = "intro-chevron-rot",
    )
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(20.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(20.dp))
            .animateContentSize(WizardMotion.ContentSizeSpring),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button) { onExpandedChange(!expanded) }
                .padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                LocalSwap(if (expanded) "收起权限获取说明" else "权限获取说明") { label ->
                    Text(label, color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                "›",
                color = P.sub,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.graphicsLayer { rotationZ = chevronRotation },
            )
        }
        LocalReveal(expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 15.dp)) {
                HorizontalDivider(Modifier.padding(bottom = 11.dp), color = P.line)
                Text(
                    "我们需要您的 Root 权限，用于回读分区镜像、写入特定分区(覆盖原数据)，结束后自动释放，可在 Root 管理器中撤销。",
                    color = P.sub, fontSize = 14.sp, lineHeight = 22.sp,
                )
            }
        }
    }
}

@Composable
private fun ReadingItem(stage: String, title: String, body: String) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(stage, color = P.ink, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium)
            }
            Text(title, color = P.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
        }
        Spacer(Modifier.height(7.dp))
        Text(body, color = P.sub, fontSize = 14.sp, lineHeight = 22.sp)
    }
}

@Composable
private fun OnboardingCheck(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val rowScale by animateFloatAsState(
        targetValue = if (pressed && enabled && !reducedMotion) 0.975f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "check-row-scale",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (checked || reducedMotion) 1.06f else 0.90f,
        animationSpec = WizardMotion.PressSpring,
        label = "check-icon-scale",
    )
    val dark = P.bg.red < 0.5f
    val icon = when {
        checked && dark -> R.drawable.ic_checkbox_on_dark
        checked -> R.drawable.ic_checkbox_on_light
        dark -> R.drawable.ic_checkbox_off_dark
        else -> R.drawable.ic_checkbox_off_light
    }
    Row(
        Modifier.heightIn(min = 48.dp)
            .graphicsLayer { scaleX = rowScale; scaleY = rowScale }
            .clip(RoundedCornerShape(14.dp))
            .toggleable(checked, source, null, enabled, Role.Checkbox, onChange)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        AssetIcon(icon, null, Modifier.size(23.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
        Text(label, color = P.ink, fontSize = 14.sp, lineHeight = 21.sp)
    }
}


@Composable
internal fun OnboardingHeader(page: Int) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AssetIcon(if (P.bg.red < 0.5f) R.drawable.ic_brand_dark else R.drawable.ic_brand_light, null, Modifier.size(24.dp))
            Text("DashRoot", modifier = Modifier.weight(1f), color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            LocalSwap(
                targetState = "${page + 1} / ${LAST_PAGE + 1}",
                alignment = Alignment.CenterEnd,
                verticalDrift = 4.dp,
            ) { counter ->
                Text(counter, color = P.sub, fontSize = 13.sp, style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
    }
}

@Composable
internal fun OnboardingActionBar(page: Int, nextEnabled: Boolean, onBack: () -> Unit, onNext: () -> Unit) {
    val label = when (page) {
        0 -> "开始了解"
        1 -> "查看设备"
        2 -> "阅读须知"
        3 -> "继续"
        else -> "进入 DashRoot"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 712.dp).fillMaxWidth().padding(top = 4.dp).semantics {
                progressBarRangeInfo = ProgressBarRangeInfo((page + 1).toFloat(), 1f..(LAST_PAGE + 1).toFloat(), LAST_PAGE - 1)
            },
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
            repeat(LAST_PAGE + 1) { index ->
                val isCurrent = index == page
                val segWeight by animateFloatAsState(
                    targetValue = if (isCurrent) 2.4f else 1f,
                    animationSpec = if (reducedMotion) tween(0) else WizardMotion.RailSpring,
                    label = "onboarding-seg-w-$index",
                )
                val segColor by animateColorAsState(
                    targetValue = when {
                        isCurrent -> P.ink
                        index < page -> P.ink.copy(alpha = 0.55f)
                        else -> P.line
                    },
                    animationSpec = tween(220, easing = WizardMotion.EnterEasing),
                    label = "onboarding-seg-$index",
                )
                Box(Modifier.weight(segWeight).height(5.dp).clip(CircleShape).background(segColor))
            }
        }
        WizardActionBar(
            backLabel = if (page > 0) "返回" else null,
            onBack = onBack,
            nextLabel = label,
            onNext = onNext,
            nextEnabled = nextEnabled,
            horizontalPadding = 0.dp,
            showDivider = false,
            forwardCue = page < LAST_PAGE,
        )
    }
}
