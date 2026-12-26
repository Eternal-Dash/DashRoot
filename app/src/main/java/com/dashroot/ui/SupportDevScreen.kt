package com.dashroot.ui

import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

private const val SUPPORT_REPO_URL = "https://github.com/Eternal-Dash/DashRoot"
private const val SUPPORT_WECHAT_QR_ASSET = "support/qr_wechat.png"
private const val SUPPORT_GROUP_QR_ASSET = "support/qr_group.png"
private const val SUPPORT_COMMUNITY_GROUP_NO = "861078054"

internal fun buildSupportCommentTemplate(device: DetectedDevice): String {
    val modelTag = if (device.zuxosVersion != null) {
        "${device.name}(${device.system})"
    } else {
        device.name
    }
    return "用 DashRoot 在 $modelTag 上实测顺利完成，步骤清楚、校验安心，推荐给有免解 Root 需要的机友！"
}

internal fun buildSupportShareText(device: DetectedDevice): String =
    "推荐一款简洁安心的免解 Root 工具 DashRoot（免费开源）。" +
        (if (device.zuxosVersion != null) "刚在 ${device.name} ${device.system} 上体验顺手。" else "") +
        "项目地址：$SUPPORT_REPO_URL"

/**
 * 简约克制版「支持开发」页（纯黑白灰精密画廊排版，零光污染）：
 *
 * - 宽屏采用居中下沉的双栏构图：左侧为真诚说明与互动条目（GitHub / 分享 / 开发者交流群弹窗），右侧为纯微信赞赏二维码；
 * - 二维码均从 `app/src/main/assets/support/` 自动加载，深浅模式下均维持高反差浅色扫码底板。
 */
@Composable
internal fun SupportDevScreen(
    device: DetectedDevice,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val inspection = LocalInspectionMode.current
    val reducedMotion = inspection || !ValueAnimator.areAnimatorsEnabled()
    val palette = P
    val isDark = palette.bg.red < 0.5f

    var copiedRepo by remember { mutableStateOf(false) }
    var showGroupDialog by remember { mutableStateOf(false) }

    val pageEnter = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            pageEnter.snapTo(1f)
        } else {
            pageEnter.animateTo(1f, tween(300, easing = WizardMotion.EnterEasing))
        }
    }
    LaunchedEffect(copiedRepo) {
        if (copiedRepo) {
            delay(2200)
            copiedRepo = false
        }
    }

    val wechatQrBitmap: ImageBitmap? = remember(context, inspection) {
        if (inspection) null
        else runCatching {
            context.assets.open(SUPPORT_WECHAT_QR_ASSET).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }

    val groupQrBitmap: ImageBitmap? = remember(context, inspection) {
        if (inspection) null
        else runCatching {
            context.assets.open(SUPPORT_GROUP_QR_ASSET).use { stream ->
                BitmapFactory.decodeStream(stream)?.asImageBitmap()
            }
        }.getOrNull()
    }

    fun openRepo() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SUPPORT_REPO_URL)))
        } catch (_: Exception) {
            Toast.makeText(context, "未找到可用浏览器，已复制仓库地址。", Toast.LENGTH_SHORT).show()
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DashRoot 项目地址", SUPPORT_REPO_URL))
            copiedRepo = true
        }
    }

    fun shareProject() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "DashRoot")
            putExtra(Intent.EXTRA_TEXT, buildSupportShareText(device))
        }
        try {
            context.startActivity(Intent.createChooser(shareIntent, "分享 DashRoot"))
        } catch (_: Exception) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DashRoot 推荐语", buildSupportShareText(device)))
            copiedRepo = true
            Toast.makeText(context, "已复制推荐文案。", Toast.LENGTH_SHORT).show()
        }
    }

    fun openCommunityDialog() {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        showGroupDialog = true
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(palette.bg)
            .navigationBarsPadding()
            .graphicsLayer {
                val t = pageEnter.value
                alpha = t
                translationY = (1f - t) * 12.dp.toPx()
                val s = 0.98f + 0.02f * t
                scaleX = s
                scaleY = s
            },
    ) {
        SupportTopBar(isDark = isDark, reducedMotion = reducedMotion, onBack = onBack)

        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val wide = maxWidth >= 740.dp
            val horizontalPad = if (wide) 36.dp else 20.dp
            val topPad = if (wide) ((maxHeight - 440.dp) / 2f).coerceIn(52.dp, 112.dp) else 18.dp
            Column(
                Modifier
                    .widthIn(max = 940.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = horizontalPad, end = horizontalPad, top = topPad, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (wide) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        SupportIntroColumn(
                            copiedRepo = copiedRepo,
                            onOpenRepo = ::openRepo,
                            onShare = ::shareProject,
                            onJoinGroup = ::openCommunityDialog,
                            modifier = Modifier.weight(1.08f).cascadeEnter(0, travelDp = 12.dp),
                        )
                        SupportWechatQrCard(
                            bitmap = wechatQrBitmap,
                            modifier = Modifier.weight(0.92f).cascadeEnter(1, travelDp = 14.dp),
                        )
                    }
                } else {
                    SupportIntroHeader(Modifier.cascadeEnter(0, travelDp = 12.dp))
                    SupportWechatQrCard(
                        bitmap = wechatQrBitmap,
                        modifier = Modifier.fillMaxWidth().cascadeEnter(1, travelDp = 14.dp),
                    )
                    SupportSecondaryCard(
                        copiedRepo = copiedRepo,
                        onOpenRepo = ::openRepo,
                        onShare = ::shareProject,
                        onJoinGroup = ::openCommunityDialog,
                        modifier = Modifier.fillMaxWidth().cascadeEnter(2, travelDp = 14.dp),
                    )
                    SupportQuietFooter(Modifier.cascadeEnter(3, travelDp = 10.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showGroupDialog) {
        CommunityGroupDialog(
            groupNumber = SUPPORT_COMMUNITY_GROUP_NO,
            qrBitmap = groupQrBitmap,
            onCopyNumber = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("DashRoot 开发者交流群", SUPPORT_COMMUNITY_GROUP_NO))
                Toast.makeText(context, "已复制群号：$SUPPORT_COMMUNITY_GROUP_NO", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showGroupDialog = false },
        )
    }
}

/** 开发者交流群单色弹窗：简明文字 + QQ 群二维码 + 群号 861078054 与一键复制按钮。 */
@Composable
private fun CommunityGroupDialog(
    groupNumber: String,
    qrBitmap: ImageBitmap?,
    onCopyNumber: () -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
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
                .widthIn(max = 416.dp)
                .fillMaxWidth()
                .dialogEnter()
                .clip(cardShape)
                .background(P.card)
                .border(1.dp, P.line, cardShape)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(P.soft)
                        .border(1.dp, P.line, RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    CommunityGroupGlyph(tint = P.ink)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "加入开发者交流群",
                        modifier = Modifier.semantics { heading() },
                        color = P.ink,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "获取开发动向、内部消息与问题互助",
                        color = P.sub,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            val qrPlateShape = RoundedCornerShape(20.dp)
            Box(
                Modifier
                    .size(204.dp)
                    .clip(qrPlateShape)
                    .background(Color(0xFFFAFAFA))
                    .border(1.dp, P.line, qrPlateShape)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap,
                        contentDescription = "开发者交流群二维码",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp)),
                    )
                } else {
                    SupportQrPlaceholder(label = "QQ 交流群")
                }
            }

            Spacer(Modifier.height(16.dp))

            // 群号与复制按钮行
            val rowShape = RoundedCornerShape(16.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(rowShape)
                    .background(P.soft)
                    .border(1.dp, P.line, rowShape)
                    .padding(start = 15.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "QQ 群号",
                        color = P.sub,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                    )
                    Text(
                        text = groupNumber,
                        color = P.ink,
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                val copySource = remember { MutableInteractionSource() }
                val copyPressed by copySource.collectIsPressedAsState()
                val copyScale by animateFloatAsState(
                    targetValue = if (copyPressed && !reducedMotion) 0.94f else 1f,
                    animationSpec = WizardMotion.PressSpring,
                    label = "group-copy-scale",
                )
                Box(
                    Modifier
                        .graphicsLayer { scaleX = copyScale; scaleY = copyScale }
                        .clip(CircleShape)
                        .background(P.ink)
                        .clickable(
                            interactionSource = copySource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            copied = true
                            onCopyNumber()
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (copied) "已复制" else "复制",
                        color = P.inverse,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            val closeSource = remember { MutableInteractionSource() }
            val closePressed by closeSource.collectIsPressedAsState()
            val closeScale by animateFloatAsState(
                targetValue = if (closePressed && !reducedMotion) 0.97f else 1f,
                animationSpec = WizardMotion.PressSpring,
                label = "group-close-scale",
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .graphicsLayer { scaleX = closeScale; scaleY = closeScale }
                    .clip(CircleShape)
                    .background(P.soft)
                    .border(1.dp, P.line, CircleShape)
                    .clickable(
                        interactionSource = closeSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onDismiss,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "关闭",
                    color = P.ink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun SupportTopBar(
    isDark: Boolean,
    reducedMotion: Boolean,
    onBack: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = WizardMotion.PressSpring,
        label = "support-top-back",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier
                .height(44.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (pressed) 0.72f else 1f }
                .clip(RoundedCornerShape(12.dp))
                .clickable(
                    interactionSource = source,
                    indication = null,
                    role = Role.Button,
                ) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onBack()
                }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AssetIcon(if (isDark) R.drawable.ic_back_dark else R.drawable.ic_back_light, "返回", Modifier.size(18.dp))
            Text("返回", color = P.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
        Text(
            text = "SUPPORT",
            color = P.sub.copy(alpha = 0.6f),
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.4.sp,
            modifier = Modifier.padding(end = 6.dp),
        )
    }
}

@Composable
private fun SupportIntroColumn(
    copiedRepo: Boolean,
    onOpenRepo: () -> Unit,
    onShare: () -> Unit,
    onJoinGroup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SupportIntroHeader()
        SupportSecondaryCard(
            copiedRepo = copiedRepo,
            onOpenRepo = onOpenRepo,
            onShare = onShare,
            onJoinGroup = onJoinGroup,
            modifier = Modifier.fillMaxWidth(),
        )
        SupportQuietFooter()
    }
}

@Composable
private fun SupportIntroHeader(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "支持开发",
            modifier = Modifier.semantics { heading() },
            color = P.ink,
            fontSize = 30.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.9).sp,
        )
        Text(
            text = "DashRoot 保持开源且免费使用。如果它帮你省下了折腾时间，欢迎请作者吃顿饭，继续支持后续机型与新系统适配。",
            color = P.sub,
            fontSize = 14.sp,
            lineHeight = 22.sp,
        )
    }
}

@Composable
private fun SupportWechatQrCard(
    bitmap: ImageBitmap?,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape)
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "微信赞赏",
                color = P.ink,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "WECHAT PAY",
                color = P.sub.copy(alpha = 0.65f),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 1.1.sp,
            )
        }

        val qrPlateShape = RoundedCornerShape(20.dp)
        Box(
            Modifier
                .size(220.dp)
                .clip(qrPlateShape)
                .background(Color(0xFFFAFAFA))
                .border(1.dp, P.line, qrPlateShape)
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "微信赞赏二维码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                SupportQrPlaceholder(label = "微信赞赏")
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (bitmap != null) "使用微信扫一扫赞赏支持" else "微信赞赏二维码暂未就绪",
                color = P.ink,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = "自愿赞赏，所有核心功能均免费开放",
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SupportQrPlaceholder(label: String) {
    val frameInk = Color(0xFF181918)
    val frameMuted = Color(0xFF656963)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
            val corner = 18.dp.toPx()
            val inset = 4.dp.toPx()
            val w = size.width
            val h = size.height

            val bracketColor = frameInk.copy(alpha = 0.72f)
            drawLine(bracketColor, Offset(inset, inset + corner), Offset(inset, inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(inset, inset), Offset(inset + corner, inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(w - inset - corner, inset), Offset(w - inset, inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(w - inset, inset), Offset(w - inset, inset + corner), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(inset, h - inset - corner), Offset(inset, h - inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(inset, h - inset), Offset(inset + corner, h - inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(w - inset - corner, h - inset), Offset(w - inset, h - inset), stroke.width, StrokeCap.Round)
            drawLine(bracketColor, Offset(w - inset, h - inset - corner), Offset(w - inset, h - inset), stroke.width, StrokeCap.Round)

            val finderSize = 26.dp.toPx()
            val finderInset = 22.dp.toPx()
            val finderColor = frameInk.copy(alpha = 0.14f)
            val finderStroke = Stroke(width = 2.dp.toPx())
            listOf(
                Offset(finderInset, finderInset),
                Offset(w - finderInset - finderSize, finderInset),
                Offset(finderInset, h - finderInset - finderSize),
            ).forEach { topLeft ->
                drawRoundRect(
                    color = finderColor,
                    topLeft = topLeft,
                    size = Size(finderSize, finderSize),
                    cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
                    style = finderStroke,
                )
                val inner = finderSize * 0.42f
                val innerOff = (finderSize - inner) / 2f
                drawRoundRect(
                    color = finderColor,
                    topLeft = Offset(topLeft.x + innerOff, topLeft.y + innerOff),
                    size = Size(inner, inner),
                    cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
                )
            }
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 16.dp),
        ) {
            Text(
                text = "QR",
                color = frameInk.copy(alpha = 0.82f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Text(
                text = label,
                color = frameMuted,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun SupportSecondaryCard(
    copiedRepo: Boolean,
    onOpenRepo: () -> Unit,
    onShare: () -> Unit,
    onJoinGroup: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(22.dp)
    val isDark = P.bg.red < 0.5f
    Column(
        modifier
            .clip(shape)
            .background(P.card)
            .border(1.dp, P.line, shape),
    ) {
        SupportActionRow(
            icon = { AssetIcon(if (isDark) R.drawable.ic_credits_dark else R.drawable.ic_credits_light, null, Modifier.size(19.dp)) },
            title = "GitHub 点亮星标",
            subtitle = "开源仓库查看更新或反馈建议",
            trailingTag = if (copiedRepo) "已复制" else null,
            onClick = onOpenRepo,
        )
        HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), thickness = 1.dp, color = P.line)
        SupportActionRow(
            icon = { AssetIcon(if (isDark) R.drawable.ic_info_dark else R.drawable.ic_info_light, null, Modifier.size(19.dp)) },
            title = "分享给需要的朋友",
            subtitle = "口碑相传同样是对维护者的鼓励",
            onClick = onShare,
        )
        HorizontalDivider(Modifier.padding(start = 68.dp, end = 16.dp), thickness = 1.dp, color = P.line)
        SupportActionRow(
            icon = { CommunityGroupGlyph(tint = P.ink) },
            title = "加入开发者交流群",
            subtitle = "获取开发动向、内部消息与问题互助",
            onClick = onJoinGroup,
        )
    }
}

@Composable
private fun CommunityGroupGlyph(tint: Color) {
    Canvas(Modifier.size(19.dp)) {
        val stroke = Stroke(width = 1.65.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        drawCircle(color = tint, radius = w * 0.16f, center = Offset(w * 0.39f, h * 0.34f), style = stroke)
        val primaryShoulder = Path().apply {
            moveTo(w * 0.14f, h * 0.80f)
            cubicTo(w * 0.16f, h * 0.57f, w * 0.62f, h * 0.57f, w * 0.64f, h * 0.80f)
        }
        drawPath(primaryShoulder, tint, style = stroke)
        drawCircle(color = tint.copy(alpha = 0.78f), radius = w * 0.13f, center = Offset(w * 0.69f, h * 0.39f), style = stroke)
        val secondShoulder = Path().apply {
            moveTo(w * 0.62f, h * 0.60f)
            cubicTo(w * 0.74f, h * 0.59f, w * 0.86f, h * 0.66f, w * 0.87f, h * 0.80f)
        }
        drawPath(secondShoulder, tint.copy(alpha = 0.78f), style = stroke)
    }
}

@Composable
private fun SupportActionRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    trailingTag: String? = null,
    onClick: () -> Unit,
) {
    val reducedMotion = !ValueAnimator.areAnimatorsEnabled()
    val isDark = P.bg.red < 0.5f
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val arrowNudge by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 4f else 0f,
        animationSpec = WizardMotion.PressSpring,
        label = "support-row-arrow",
    )
    val rowBg by animateColorAsState(
        targetValue = if (pressed) P.soft else Color.Transparent,
        animationSpec = tween(120),
        label = "support-row-bg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(P.soft),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = P.ink,
                fontSize = 14.5.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                color = P.sub,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailingTag != null) {
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(P.soft)
                    .border(1.dp, P.line, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(trailingTag, color = P.ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
        AssetIcon(
            if (isDark) R.drawable.ic_forward_dark else R.drawable.ic_forward_light,
            null,
            Modifier.size(15.dp).graphicsLayer {
                alpha = if (pressed) 1f else 0.6f
                translationX = arrowNudge.dp.toPx()
            },
        )
    }
}

@Composable
private fun SupportQuietFooter(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = P.line)
        Text(
            text = "${ProjectCredits.SUPPORT_FOOTER_LINE} · GNU GPL-3.0",
            color = P.sub.copy(alpha = 0.78f),
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
}

@Preview(name = "支持开发 · 横屏深色", widthDp = 960, heightDp = 640, showBackground = true)
@Composable
private fun SupportLandscapeDarkPreview() {
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides Dark) {
        SupportDevScreen(
            device = DetectedDevice("拯救者 Y700 四代", "TB322FC", "ZUXOS 2.5.10.031", "2.5.10.031", DeviceSupport.IN_PLANNED_RANGE),
            onBack = {},
        )
    }
}

@Preview(name = "支持开发 · 竖屏浅色", widthDp = 412, heightDp = 892, showBackground = true)
@Composable
private fun SupportPortraitLightPreview() {
    androidx.compose.runtime.CompositionLocalProvider(LocalPalette provides Light) {
        SupportDevScreen(
            device = DetectedDevice("拯救者 Y700 四代", "TB322FC", "ZUXOS 2.5.10.031", "2.5.10.031", DeviceSupport.IN_PLANNED_RANGE),
            onBack = {},
        )
    }
}
