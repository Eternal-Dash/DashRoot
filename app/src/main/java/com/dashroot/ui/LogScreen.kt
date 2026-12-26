package com.dashroot.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable private fun SectionTitle(title: String, aside: String = "") { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { Text(title, color = P.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold); Text(aside, color = P.sub, fontSize = 11.sp) } }
@Composable
internal fun Logs(entries: List<WorkflowLogEntry>, exportLogs: () -> Unit, wide: Boolean) {
    val recent = remember(entries) { entries.asReversed() }
    val formatter = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    val topShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    val bottomShape = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
    val sidePadding = if (wide) 38.dp else 20.dp
    val verticalPadding = if (wide) 30.dp else 24.dp
    Box(Modifier.fillMaxSize().padding(horizontal = sidePadding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 1050.dp).fillMaxSize(),
            contentPadding = PaddingValues(top = verticalPadding, bottom = verticalPadding + 38.dp)
        ) {
            item(key = "heading") {
                Text(
                    text = "日志",
                    modifier = Modifier.semantics { heading() }.cascadeEnter(0, travelDp = 12.dp),
                    color = P.ink,
                    fontSize = 30.sp,
                    lineHeight = 38.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-1).sp,
                )
                Spacer(Modifier.height(16.dp))
                val archiveShape = RoundedCornerShape(22.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .cascadeEnter(1, travelDp = 12.dp)
                        .clip(archiveShape)
                        .background(P.card)
                        .border(1.dp, P.line, archiveShape)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "本地审计归档",
                                color = P.ink,
                                fontSize = 15.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .background(P.soft)
                                    .border(1.dp, P.line, CircleShape)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = "TempFiles/Log",
                                    color = P.sub,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Text(
                            text = "只读打包为 ZIP，含设备特征与事件记录，分享前请自行核对。",
                            color = P.sub,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(P.ink)
                            .clickable(role = Role.Button, onClick = exportLogs)
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "导出日志",
                            color = P.inverse,
                            fontSize = 13.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            item(key = "card-header") {
                Column(Modifier.fillMaxWidth().background(P.card, topShape).padding(start = 22.dp, end = 22.dp, top = 22.dp)) {
                    SectionTitle("最近记录", "最近 30 条")
                    Spacer(Modifier.height(20.dp))
                    if (recent.isEmpty()) Text("还没有流程记录。", color = P.sub, fontSize = 14.sp)
                }
            }
            itemsIndexed(recent) { index, entry ->
                val isLast = index == recent.lastIndex
                val lineColor = P.line
                val dotColor = if (entry.kind == "INTERRUPTED" || entry.kind.contains("FAILED") || entry.kind == "PAUSED") P.ink else P.sub
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(P.card)
                        .cascadeEnter(index.coerceAtMost(6), key = entry.timestamp, travelDp = 12.dp)
                        .padding(horizontal = 22.dp)
                        .height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.Top,
                ) {
                    // 审计时间轴脊线：让日志页具备系统级精密时间线质感。
                    Box(Modifier.width(20.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                        if (!isLast) {
                            Box(
                                Modifier
                                    .padding(top = 14.dp)
                                    .width(1.5.dp)
                                    .fillMaxHeight()
                                    .background(lineColor)
                            )
                        }
                        Box(
                            Modifier
                                .padding(top = 5.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f).padding(bottom = if (isLast) 4.dp else 18.dp)) {
                        Text(entry.message, color = P.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                        if (entry.kind == "INTERRUPTED") {
                            val reason = if (entry.reasonCode == null) "系统未提供退出原因" else "系统原因码 ${entry.reasonCode}${entry.reasonDescription?.let { ": $it" } ?: ""}"
                            Text(reason, color = P.sub, fontSize = 12.sp, lineHeight = 18.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                formatter.format(Date(entry.timestamp)),
                                color = P.sub,
                                fontSize = 11.sp,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (entry.kind.isNotBlank()) {
                                Text(
                                    text = entry.kind,
                                    color = P.sub,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(P.soft)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            item(key = "card-footer") {
                Spacer(Modifier.fillMaxWidth().height(22.dp).background(P.card, bottomShape))
            }
        }
    }
}
