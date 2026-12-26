package com.dashroot.ui

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class Page { OVERVIEW, MORE, LOG, SETTINGS, HELP, CREDITS, SUPPORT, BACKEND_CONFIG }

@Composable
internal fun MainContent(
    page: Page,
    dark: Boolean,
    wide: Boolean,
    logEntries: List<WorkflowLogEntry>,
    device: DetectedDevice,
    exportLogs: () -> Unit,
    start: (Offset) -> Unit,
    onHomeLink: (HomeLink) -> Unit,
    setDark: (Boolean) -> Unit,
    reset: () -> Unit,
    restoreSummary: String,
    onRestoreRequest: () -> Unit,
    restoreRunning: Boolean = false,
    rebootEnabled: Boolean = true,
    onHomeReboot: suspend (HomeRebootMode) -> Boolean = { false },
    creditsTransition: CreditsTransition? = null,
    onOpenAbout: () -> Unit = {},
    onOpenSupport: () -> Unit = {},
    onOpenBackendConfig: () -> Unit = {},
    homeActive: Boolean = true,
) {
    if (page == Page.LOG) {
        Logs(logEntries, exportLogs, wide)
        return
    }
    if (page == Page.MORE) {
        MoreScreen(device = device, wide = wide)
        return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1050.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = if (wide) 38.dp else 20.dp, vertical = if (wide) 24.dp else 18.dp)
        ) {
            when (page) {
                Page.OVERVIEW -> Home(device, start, onHomeLink, wide, rebootEnabled, onHomeReboot, creditsTransition, homeActive)
                Page.MORE -> Unit
                Page.SETTINGS -> SettingsScreen(
                    dark = dark,
                    setDark = setDark,
                    reset = reset,
                    restoreSummary = restoreSummary,
                    restoreRunning = restoreRunning,
                    onRestoreRequest = onRestoreRequest,
                    onOpenAbout = onOpenAbout,
                    onOpenSupport = onOpenSupport,
                    onOpenBackendConfig = onOpenBackendConfig,
                )
                Page.HELP, Page.CREDITS, Page.SUPPORT, Page.BACKEND_CONFIG -> Unit
                Page.LOG -> Unit
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}

/** 详情页：从主页卡片或设置进入的独立页面，不占底部页签。 */
@Composable
internal fun DetailPage(
    page: Page,
    device: DetectedDevice,
    onBack: () -> Unit,
    onOpenCredits: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val enter = remember(page) { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(page) {
        if (enter.value < 1f) enter.animateTo(1f, tween(300, easing = WizardMotion.EnterEasing))
    }
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().graphicsLayer {
            val t = enter.value
            alpha = t
            translationX = (1f - t) * 36.dp.toPx()
            val s = 0.96f + 0.04f * t
            scaleX = s
            scaleY = s
        }
    ) {
        val source = remember { MutableInteractionSource() }
        val backPressed by source.collectIsPressedAsState()
        val backScale by animateFloatAsState(
            targetValue = if (backPressed && !reducedMotion) 0.92f else 1f,
            animationSpec = WizardMotion.PressSpring,
            label = "detail-back-scale",
        )
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 20.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.heightIn(min = 48.dp)
                    .graphicsLayer { scaleX = backScale; scaleY = backScale; alpha = if (backPressed) .72f else 1f }
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onBack)
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AssetIcon(if (isDark) R.drawable.ic_back_dark else R.drawable.ic_back_light, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("返回", color = P.ink, fontSize = 14.sp)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 980.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                when (page) {
                    Page.HELP -> AboutDashRootScreen(device = device, onOpenCredits = onOpenCredits)
                    else -> Unit
                }
                Spacer(Modifier.height(28.dp))
            }
        }
    }
}
