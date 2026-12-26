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

private const val creditsLabel = "查看致谢详情"
private val highlighted = Regex("【([^】]+)】")

private val noticeSections = listOf(
    "适配设备与系统" to "DashRoot 面向【联想拯救者 Y700 四代(TB322FC)】，覆盖已适配的【原厂 Android 15 / 16 / 17 系统】及【部分第三方移植 ROM】。具体可用链路以设备环境检测与已收录适配范围为准，检测通过不代表运行结果得到绝对保证。",
    "构建与方案维护" to "【创生构建】用于未 Root 设备的首次固化，支持多款 KSU 系管理器；【续态构建】用于已有方案的版本同步与【SHA-256 完整性核验】；【置换构建】支持跨方案拉取、覆写修补、非链式重签与分区切换。",
    "权限与网络用途" to "【文件访问】用于读取与保存工作镜像；【通知】用于后台任务进度提示；【网络连接】用于获取云端版本与校验摘要（离线仍可使用本地功能）。涉及分区操作时需由您在管理器中主动授予【Root 权限】。",
    "操作风险与承担" to "系统版本、设备状态及第三方修改均可能影响执行结果。重要操作前请先备份个人数据并核对页面提示，超出适配范围或非原厂改动产生的风险请【自行承担】。本项目按现状提供，不附带明示或默示担保。",
    "开源引用与致谢" to "本项目直接调用或参考了多个开源项目，可点击【查看致谢详情】了解核心署名，完整开源许可请在进入应用后的「致谢」页查看。",
)

@Composable
internal fun DashRootCreditsDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogEnter(),
        containerColor = P.card,
        titleContentColor = P.ink,
        textContentColor = P.sub,
        title = { Text("致谢") },
        text = { Text(ProjectCredits.ONBOARDING_CREDITS_DESCRIPTION) },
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
