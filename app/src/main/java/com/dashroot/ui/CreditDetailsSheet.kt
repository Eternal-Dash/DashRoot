package com.dashroot.ui

import android.animation.ValueAnimator
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 项目详情：紧凑悬浮式右侧检查卡片。
 *
 * 高度随内容自然贴合（上限保留上下留白），彻底消除整屏抽屉底部的大片无效空白；
 * 头部用角色徽章 + 紧凑关闭按钮，底部用并排来源/许可动作卡片，信息密度恰到好处。
 */
@Composable
internal fun CreditDetailsSheet(
    project: CreditProject,
    reveal: State<Float>,
    open: Boolean,
    onBackgroundTap: (Offset) -> Unit,
    onClose: () -> Unit,
) {
    val palette = P
    val scope = rememberCoroutineScope()
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val dragX = remember { Animatable(0f) }
    var origin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(open, project) {
        if (open && dragX.value != 0f) {
            if (reducedMotion) dragX.snapTo(0f)
            else dragX.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 520f))
        }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .onGloballyPositioned { origin = it.positionInRoot() }
                .drawBehind {
                    val dragDim = (1f - (dragX.value / 420.dp.toPx()).coerceIn(0f, 0.7f))
                    drawRect(Color.Black, alpha = .28f * reveal.value * dragDim)
                }
                .then(
                    if (!open) Modifier else Modifier.pointerInput(Unit) {
                        val slop = viewConfiguration.touchSlop
                        awaitPointerEventScope {
                            var down: Offset? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                val pressed = event.changes.any { it.pressed }
                                event.changes.forEach { it.consume() }
                                if (pressed) {
                                    if (down == null) down = change.position
                                } else {
                                    val start = down
                                    down = null
                                    if (start == null || (change.position - start).getDistance() > slop) onClose()
                                    else onBackgroundTap(origin + start)
                                }
                            }
                        }
                    },
                ),
        )
        BoxWithConstraints(
            Modifier.fillMaxSize().navigationBarsPadding(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val panelWidth = creditPanelWidth(maxWidth).coerceAtMost(452.dp)
            val maxCardHeight = (maxHeight - 36.dp).coerceAtLeast(320.dp)
            val cardShape = RoundedCornerShape(26.dp)
            Column(
                Modifier
                    .padding(end = 18.dp, top = 18.dp, bottom = 18.dp, start = 18.dp)
                    .width(panelWidth)
                    .heightIn(max = maxCardHeight)
                    .graphicsLayer {
                        val widthPx = panelWidth.toPx()
                        val dragFrac = if (widthPx > 0f) (dragX.value / widthPx).coerceIn(0f, 1f) else 0f
                        val dismissScale = 1f - 0.045f * dragFrac
                        translationX = (1f - reveal.value) * (widthPx + 32.dp.toPx()) + dragX.value
                        scaleX = dismissScale
                        scaleY = dismissScale
                        alpha = (0.35f + 0.65f * reveal.value).coerceIn(0f, 1f)
                    }
                    // 拦截面板内部的纯点击事件，防止点文字/空白处穿透到底层遮罩误关面板。
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    )
                    .then(
                        if (!open) Modifier else Modifier.pointerInput(project) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    val threshold = 92.dp.toPx()
                                    if (dragX.value > threshold) {
                                        onClose()
                                    } else {
                                        scope.launch {
                                            if (reducedMotion) dragX.snapTo(0f)
                                            else dragX.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 520f))
                                        }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch {
                                        if (reducedMotion) dragX.snapTo(0f)
                                        else dragX.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 520f))
                                    }
                                },
                            ) { _, amount ->
                                scope.launch { dragX.snapTo((dragX.value + amount).coerceAtLeast(0f)) }
                            }
                        },
                    )
                    .clip(cardShape)
                    .background(palette.card)
                    .border(1.dp, palette.line, cardShape),
            ) {
                LocalSwap(project, modifier = Modifier.fillMaxWidth(), verticalDrift = 12.dp) { activeProject ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 22.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // 顶部：角色徽章 + 紧凑关闭按钮
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(palette.ink)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        activeProject.roleTag,
                                        color = palette.inverse,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(palette.soft)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        activeProject.license,
                                        color = palette.ink,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            CompactCloseButton(onClose)
                        }

                        // 标题 + 作者
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                activeProject.projectName,
                                Modifier.semantics { heading() },
                                color = palette.ink,
                                fontSize = 25.sp,
                                lineHeight = 31.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                activeProject.author,
                                color = palette.sub,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            )
                        }

                        // 紧凑元信息摘要卡（使用关系 + 对应制品/实现）
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(palette.soft)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            CreditMetaLine("使用关系", activeProject.relationship)
                            HorizontalDivider(color = palette.line.copy(alpha = 0.7f))
                            CreditMetaLine("对应实现", activeProject.artifactSummary)
                        }

                        // 精炼且具体的两段溯源说明（克制排版，不铺满堆砌）
                        CreditParagraph("上游贡献", activeProject.contribution)
                        CreditParagraph("DashRoot 接入方式", activeProject.use)

                        // 底部来源仓库与许可链接
                        if (activeProject.source != null || activeProject.licenseUrl != null) {
                            HorizontalDivider(color = palette.line)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                activeProject.source?.let { url ->
                                    CreditLinkCard(
                                        label = "项目仓库",
                                        subtitle = activeProject.repoLabel ?: url,
                                        url = url,
                                        primary = true,
                                    )
                                }
                                activeProject.licenseUrl?.let { url ->
                                    CreditLinkCard(
                                        label = "开源许可全文",
                                        subtitle = activeProject.license,
                                        url = url,
                                        primary = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactCloseButton(onClick: () -> Unit) {
    val palette = P
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.90f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "sheet-close-btn",
    )
    Box(
        Modifier
            .size(34.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .background(if (pressed) palette.line else palette.soft)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text("×", color = palette.ink, fontSize = 18.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CreditMetaLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(label, color = P.sub, fontSize = 12.sp, lineHeight = 18.sp, modifier = Modifier.width(56.dp))
        Text(
            value,
            color = P.ink,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CreditParagraph(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = P.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = P.sub, fontSize = 13.5.sp, lineHeight = 21.sp)
    }
}

@Composable
private fun CreditLinkCard(label: String, subtitle: String, url: String, primary: Boolean) {
    val browser = LocalUriHandler.current
    val context = LocalContext.current
    val palette = P
    val dark = palette.bg.red < 0.5f
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.98f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "credit-link-scale",
    )
    val shape = RoundedCornerShape(14.dp)
    val bg = when {
        primary -> palette.ink
        pressed -> palette.line
        else -> palette.soft
    }
    val fg = if (primary) palette.inverse else palette.ink
    val subFg = if (primary) palette.inverse.copy(alpha = 0.72f) else palette.sub
    val arrowIcon = when {
        primary && dark -> R.drawable.ic_arrow_out_light
        primary -> R.drawable.ic_arrow_out_dark
        dark -> R.drawable.ic_arrow_out_dark
        else -> R.drawable.ic_arrow_out_light
    }
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed && primary) 0.88f else 1f }
            .clip(shape)
            .background(bg)
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                try {
                    browser.openUri(url)
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, "无法打开链接。", Toast.LENGTH_SHORT).show()
                }
            }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = fg, fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                color = subFg,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        AssetIcon(arrowIcon, null, Modifier.size(15.dp))
    }
}
