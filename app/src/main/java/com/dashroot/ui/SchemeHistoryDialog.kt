package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale

/**
 * 方案更新「历史版本」竖向时间轴大弹窗：
 * - 实时经镜像链拉取官方 GitHub Releases 列表，按时间倒序以竖向时间轴节点呈现；
 * - 标出当前已安装版本与云端最新版本，点击任意节点平滑切换至该版本的更新详情页。
 */
@Composable
internal fun SchemeReleaseHistoryDialog(
    spec: ManagerSpec,
    installedVersionCode: Long?,
    installedVersionName: String?,
    latestTagName: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()

    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<ManagerReleaseHistoryItem>>(emptyList()) }
    var selectedItem by remember { mutableStateOf<ManagerReleaseHistoryItem?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(spec.kind, reloadNonce) {
        loading = true
        errorMsg = null
        val res = ManagerUpdateRepository.fetchReleaseHistory(
            context = context.applicationContext,
            kind = spec.kind,
            force = reloadNonce > 0,
        )
        res.onSuccess { list ->
            items = list
            if (list.isEmpty()) errorMsg = "暂未拉取到公开的历史版本记录"
        }.onFailure { err ->
            errorMsg = err.message?.takeIf { it.isNotBlank() } ?: "拉取历史版本失败，请检查网络连接"
        }
        loading = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = false,
        ),
    ) {
        val shape = RoundedCornerShape(28.dp)
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .heightIn(min = 420.dp, max = 560.dp)
                .dialogEnter()
                .clip(shape)
                .background(P.card)
                .border(1.dp, P.line, shape)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 顶部栏：时间轴态显示标题与刷新，详情态显示返回时间轴按钮
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (selectedItem != null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(P.soft)
                                .border(1.dp, P.line, CircleShape)
                                .clickable(role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    selectedItem = null
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp),
                        ) {
                            Text("← 返回时间轴", color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = selectedItem?.let { "${spec.displayName} ${it.tagName}" }
                                ?: "${spec.displayName} 历史版本",
                            modifier = Modifier.semantics { heading() },
                            color = P.ink,
                            fontSize = 19.sp,
                            lineHeight = 24.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = selectedItem?.publishedAt?.take(10)?.let { "发布日期 $it" }
                                ?: "按发布时间倒序展示，点击任意版本查看详细更新日志",
                            color = P.sub,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (selectedItem == null) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(P.soft)
                                .border(1.dp, P.line, CircleShape)
                                .clickable(enabled = !loading, role = Role.Button) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    reloadNonce++
                                }
                                .padding(horizontal = 11.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = if (loading) "同步中…" else "刷新",
                                color = if (loading) P.sub else P.ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    } else {
                        val url = selectedItem?.htmlUrl
                        if (!url.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(P.soft)
                                    .border(1.dp, P.line, CircleShape)
                                    .clickable(role = Role.Button) {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 5.dp),
                            ) {
                                Text("发布页 ↗", color = P.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(P.ink)
                            .clickable(role = Role.Button, onClick = onDismiss)
                            .padding(horizontal = 13.dp, vertical = 5.dp),
                    ) {
                        Text("关闭", color = P.inverse, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            HorizontalDivider(color = P.line)

            // 主内容区：时间轴 <-> 版本详情平滑切换
            AnimatedContent(
                targetState = selectedItem,
                modifier = Modifier.fillMaxWidth().weight(1f),
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else if (targetState != null) {
                        (fadeIn(tween(220)) + slideInHorizontally(tween(260, easing = WizardMotion.EnterEasing)) { it / 8 }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally(tween(180)) { -it / 10 })
                    } else {
                        (fadeIn(tween(220)) + slideInHorizontally(tween(260, easing = WizardMotion.EnterEasing)) { -it / 8 }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally(tween(180)) { it / 10 })
                    }
                },
                label = "history-timeline-detail",
            ) { detail ->
                if (detail == null) {
                    when {
                        loading && items.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.4.dp,
                                        color = P.ink,
                                    )
                                    Text("正在从官方发布通道拉取历史版本…", color = P.sub, fontSize = 13.sp)
                                }
                            }
                        }
                        errorMsg != null && items.isEmpty() -> {
                            Box(Modifier.fillMaxWidth().fillMaxHeight(), contentAlignment = Alignment.Center) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(errorMsg.orEmpty(), color = P.sub, fontSize = 13.5.sp)
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(P.ink)
                                            .clickable(role = Role.Button) { reloadNonce++ }
                                            .padding(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        Text("重新拉取", color = P.inverse, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        else -> {
                            val latestIdx = remember(items, latestTagName) {
                                val byTag = latestTagName?.takeIf { it.isNotBlank() }?.let { tag ->
                                    items.indexOfFirst { it.tagName.equals(tag, ignoreCase = true) }
                                } ?: -1
                                if (byTag >= 0) byTag
                                else items.indexOfFirst { !it.prerelease }.takeIf { it >= 0 } ?: 0
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(vertical = 2.dp),
                            ) {
                                items.forEachIndexed { idx, item ->
                                    val isInstalled = when {
                                        installedVersionCode != null && item.versionCode != null ->
                                            item.versionCode == installedVersionCode
                                        !installedVersionName.isNullOrBlank() ->
                                            item.versionName.equals(installedVersionName.trimStart('v', 'V'), ignoreCase = true)
                                        else -> false
                                    }
                                    val isLatest = idx == latestIdx
                                    TimelineReleaseRow(
                                        item = item,
                                        isFirst = idx == 0,
                                        isLast = idx == items.lastIndex,
                                        isInstalled = isInstalled,
                                        isLatest = isLatest,
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedItem = item
                                        },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    TimelineReleaseDetailView(item = detail)
                }
            }
        }
    }
}

@Composable
private fun TimelineReleaseRow(
    item: ManagerReleaseHistoryItem,
    isFirst: Boolean,
    isLast: Boolean,
    isInstalled: Boolean,
    isLatest: Boolean,
    onClick: () -> Unit,
) {
    val dateLabel = item.publishedAt?.takeIf { it.length >= 10 }?.substring(0, 10) ?: "未知日期"
    val preview = remember(item.body) {
        item.body.replace("\r\n", "\n")
            .lineSequence()
            .map { raw ->
                raw.trim()
                    .replace(Regex("""^[#>*\-•\s]+"""), "")
                    .replace("**", "")
                    .replace("__", "")
                    .replace("`", "")
                    .trim()
            }
            .filter { it.isNotEmpty() && !it.startsWith("http") }
            .take(2)
            .joinToString(" · ")
            .ifBlank { "点击查看该版本发布详情" }
    }
    val cardShape = RoundedCornerShape(16.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 左侧竖向时间轴轨道 + 节点圆点
        Box(
            modifier = Modifier
                .width(22.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val ink = P.ink
            val line = P.line
            val card = P.card
            Canvas(Modifier.width(22.dp).fillMaxHeight()) {
                val cx = size.width / 2f
                val dotY = 22.dp.toPx()
                val railW = 1.6.dp.toPx()
                if (!isFirst) {
                    drawLine(line, Offset(cx, 0f), Offset(cx, dotY - 7.dp.toPx()), strokeWidth = railW)
                }
                if (!isLast) {
                    drawLine(line, Offset(cx, dotY + 7.dp.toPx()), Offset(cx, size.height), strokeWidth = railW)
                }
                when {
                    isInstalled -> {
                        drawCircle(ink, radius = 6.5.dp.toPx(), center = Offset(cx, dotY))
                        drawCircle(card, radius = 2.6.dp.toPx(), center = Offset(cx, dotY))
                    }
                    isLatest -> {
                        drawCircle(ink, radius = 5.2.dp.toPx(), center = Offset(cx, dotY))
                    }
                    else -> {
                        drawCircle(card, radius = 4.8.dp.toPx(), center = Offset(cx, dotY))
                        drawCircle(ink.copy(alpha = 0.55f), radius = 4.8.dp.toPx(), center = Offset(cx, dotY), style = Stroke(width = 1.8.dp.toPx()))
                    }
                }
            }
        }

        // 右侧版本节点卡片
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 2.dp else 10.dp)
                .clip(cardShape)
                .background(if (isInstalled) P.soft else P.bg)
                .border(1.dp, if (isInstalled) P.ink.copy(alpha = 0.25f) else P.line, cardShape)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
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
                    Text(
                        text = buildString {
                            append("v${item.versionName}")
                            item.versionCode?.let { append(" ($it)") }
                        },
                        color = P.ink,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    if (isInstalled) {
                        HistoryNodeTag("当前已装", filled = true)
                    }
                    if (isLatest) {
                        HistoryNodeTag("最新", filled = !isInstalled)
                    }
                    if (item.prerelease) {
                        HistoryNodeTag("预发布", filled = false)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = dateLabel,
                        color = P.sub,
                        fontSize = 11.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text("详情 →", color = P.ink, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                text = preview,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HistoryNodeTag(label: String, filled: Boolean) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (filled) P.ink else P.card)
            .then(if (filled) Modifier else Modifier.border(1.dp, P.line, CircleShape))
            .padding(horizontal = 7.dp, vertical = 1.5.dp),
    ) {
        Text(
            text = label,
            color = if (filled) P.inverse else P.sub,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TimelineReleaseDetailView(item: ManagerReleaseHistoryItem) {
    val lines = remember(item.body) {
        val raw = item.body.trim()
        if (raw.isEmpty()) listOf("该版本未提供文字更新说明。")
        else raw.replace("\r\n", "\n").lineSequence().map { it.trimEnd() }.toList()
    }
    val sizeLabel = item.apkSizeBytes?.let { String.format(Locale.US, "%.1f MB", it / (1024f * 1024f)) } ?: "—"
    val shaShort = item.apkSha256Hex?.let { "${it.take(16)}…" } ?: "上游未提供"

    Column(
        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 关键元信息条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(P.soft)
                .border(1.dp, P.line, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            HistoryDetailMeta("版本标签", item.tagName, Modifier.weight(1f))
            HistoryDetailMeta("版本码", item.versionCode?.toString() ?: "—", Modifier.weight(0.8f))
            HistoryDetailMeta("安装包体积", sizeLabel, Modifier.weight(0.85f))
            HistoryDetailMeta("SHA-256", shaShort, Modifier.weight(1.35f), mono = true)
        }

        // 正文可滚更新日志区
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(P.bg)
                .border(1.dp, P.line, RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                lines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) {
                        Spacer(Modifier.height(4.dp))
                    } else {
                        val isHeading = trimmed.startsWith("#")
                        Text(
                            text = if (isHeading) trimmed.trimStart('#', ' ') else trimmed,
                            color = if (isHeading) P.ink else P.ink.copy(alpha = 0.86f),
                            fontSize = if (isHeading) 14.sp else 13.sp,
                            lineHeight = if (isHeading) 20.sp else 20.sp,
                            fontWeight = if (isHeading) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryDetailMeta(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = P.sub, fontSize = 10.5.sp)
        Text(
            text = value,
            color = P.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 方案更新页顶栏右侧「历史版本」胶囊按钮（带极简时钟矢量图标）。 */
@Composable
internal fun SchemeHistoryActionPill(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(P.card)
            .border(1.dp, P.line, CircleShape)
            .clickable(enabled = enabled, role = Role.Button) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val fg = if (enabled) P.ink else P.sub.copy(alpha = 0.55f)
        Canvas(Modifier.size(14.dp)) {
            val s = 1.5.dp.toPx()
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = (size.minDimension - s) / 2f
            drawCircle(fg, radius = r, center = c, style = Stroke(width = s))
            val hands = Path().apply {
                moveTo(c.x, c.y - r * 0.52f)
                lineTo(c.x, c.y)
                lineTo(c.x + r * 0.44f, c.y + r * 0.18f)
            }
            drawPath(hands, fg, style = Stroke(width = s, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Text(
            text = "历史版本",
            color = fg,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
