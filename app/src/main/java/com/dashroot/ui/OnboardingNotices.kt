package com.dashroot.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val creditsLabel = "查看完整清单"
private val highlighted = Regex("【([^】]+)】")

private val noticeSections = listOf(
    "适配设备与版本" to "支持【联想拯救者 Y700 四代(TB322FC)】的【Android 15 全系正式版(ZUXOS 1.1.10.043 ~ 1.1.11.263)】及【Android 16 全系正式版(ZUXOS 1.5.10.004 ~ 1.5.10.358)】，并要求【内核构建串已收录】、【分区未被修改】、【设备未 Root】。部分非正式版可能兼容，但尚未经过充分验证，实际兼容性以设备环境检测结果为参考，检测通过不代表运行结果得到保证。请勿用于【其他机型、超出适配区间或已改动过分区的设备】。",
    "权限用途" to "本应用申请的权限用于以下操作：【创建并写入工作目录】、【读写与处理文件】；【在应用被切到后台时维持其运行、避免被系统回收】；【从您的设备回读所需的分区镜像】；【向指定分区写入数据】。",
    "风险承担" to "我们已在符合原厂状态前置条件的联想拯救者 Y700 四代样机上完成验证。实际兼容性以设备环境检测结果为参考，检测通过不代表运行结果得到保证；若您的设备为其他系统版本或在此之外还有别的改动，期间出现的风险请【自行承担】。本项目按现状提供，不附带任何明示或默示担保。",
    "第三方引用与致谢" to "本项目直接引用并间接分析了多个【第三方项目】，大致清单见【[点我看看]】，完整条目可在主页“致谢”中查看。感谢这些开发者的贡献。",
)

private const val creditsDescription = "DashRoot 由 EternalDash(恒定破折号) 开发与维护(项目构想由 Analytical_CN 发起)。\n\n" +
    "感谢 GhostLock、KernelSU、SukiSU 和 AndroidX Compose 的开源贡献者，以及参与设备测试和反馈的用户。"

@Composable
internal fun DashRootCreditsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogEnter(),
        containerColor = P.card,
        titleContentColor = P.ink,
        textContentColor = P.sub,
        title = { Text("致谢") },
        text = { Text(creditsDescription) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭", color = P.ink) } },
    )
}

@Composable
internal fun NoticeCard(scroll: ScrollState, onCredits: () -> Unit, modifier: Modifier = Modifier) {
    val dark = P.bg.red < 0.5f
    val thumb = if (dark) Color(0xFF777B75) else Color(0xFFAAAEA8)
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(22.dp))
            .drawWithContent {
                drawContent()
                val range = scroll.maxValue
                if (range <= 0 || range == Int.MAX_VALUE) return@drawWithContent
                val inset = 11.dp.toPx()
                val track = (size.height - inset * 2).coerceAtLeast(0f)
                val thumbWidth = 3.dp.toPx()
                val thumbHeight = (track * size.height / (size.height + range))
                    .coerceIn(minOf(20.dp.toPx(), track), minOf(42.dp.toPx(), track))
                val y = inset + (track - thumbHeight) * (scroll.value.toFloat() / range).coerceIn(0f, 1f)
                drawRoundRect(thumb, Offset(size.width - 8.dp.toPx(), y), Size(thumbWidth, thumbHeight),
                    CornerRadius(thumbWidth / 2))
            },
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll).padding(start = 16.dp, top = 13.dp, end = 20.dp, bottom = 13.dp)
        ) {
            noticeSections.forEachIndexed { index, (title, body) ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp), color = P.line)
                Text(title, color = P.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 19.sp)
                Spacer(Modifier.height(4.dp))
                NoticeParagraph(body, onCredits)
            }
        }
    }
}

@Composable
private fun NoticeParagraph(body: String, onCredits: () -> Unit) {
    val openCredits by rememberUpdatedState(onCredits)
    val emphasize = SpanStyle(color = P.ink, background = P.soft, fontWeight = FontWeight.SemiBold)
    val text = remember(body, emphasize) {
        buildAnnotatedString {
            var offset = 0
            for (span in highlighted.findAll(body)) {
                append(body.substring(offset, span.range.first))
                val words = span.groupValues[1]
                if (words == creditsLabel) {
                    withLink(LinkAnnotation.Clickable(
                        "dashroot-credits",
                        styles = TextLinkStyles(emphasize.copy(textDecoration = TextDecoration.Underline)),
                        linkInteractionListener = { openCredits() },
                    )) { append(words) }
                } else {
                    withStyle(emphasize) { append(words) }
                }
                offset = span.range.last + 1
            }
            append(body.substring(offset))
        }
    }
    Text(text, color = P.sub, fontSize = 13.sp, lineHeight = 20.sp)
}
