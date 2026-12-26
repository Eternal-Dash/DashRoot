package com.dashroot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun CenteredMilestone(
    kind: MilestoneEmblemKind,
    title: String,
    message: String,
    restartIcon: Int = 0,
) {
    Column(
        Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MilestoneEmblem(kind = kind, restartIcon = restartIcon)
        Spacer(Modifier.height(14.dp))
        BuildTitle(title, message, center = true)
    }
}

@Composable
internal fun StageSummary(stage: Int, singleStage: Boolean = false) {
    CenteredMilestone(
        kind = MilestoneEmblemKind.SUCCESS,
        title = if (singleStage && stage == 2) "单阶段写入已完成" else "阶段 $stage 已完成",
        message = when {
            singleStage && stage == 2 -> "已跳过换 ABL 与中间重启，管理器镜像已写入当前运行槽，接下来只需一次重启即可完成固化。"
            stage == 1 -> "您已完成第 1 阶段，请跟随指引完成第二阶段。"
            else -> "您已到达流程尾声，请完成剩余环节，完成固化。"
        },
    )
}

/**
 * 重启页：两阶段与单阶段直通各自清晰说明写入范围。
 */
@Composable
internal fun RestartPage(
    stage: Int,
    singleStage: Boolean = false,
    manager: String = "KernelSU",
    kpmEnabled: Boolean = false,
) {
    val restartIcon = if (P == Dark) R.drawable.ic_restart_dark else R.drawable.ic_restart_light
    if (stage == 1) {
        Column(
            Modifier.widthIn(max = 580.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CenteredMilestone(
                kind = MilestoneEmblemKind.RESTART,
                title = "重启设备",
                message = "镜像已经写入当前运行槽，需要重启才会生效。",
                restartIcon = restartIcon,
            )
            Spacer(Modifier.height(22.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(P.card)
                    .border(1.dp, P.line, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("重启后请回到 DashRoot", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "重启后回到本应用时，会自动跳转到当前进度，您无需顾虑丢失进度。\n" +
                        "重启后临时 Root 将会失效，第二阶段会再次获取。\n" +
                        "开机解锁进入桌面后，建议稍等 3～5 秒待系统稳定，再打开本应用。",
                    color = P.sub,
                    fontSize = 13.sp,
                    lineHeight = 21.sp,
                )
            }
        }
        return
    }

    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MilestoneEmblem(kind = MilestoneEmblemKind.RESTART, restartIcon = restartIcon)
            Column(Modifier.weight(1f)) {
                Text(
                    "重启让 Root 常驻",
                    modifier = Modifier.semantics { heading() },
                    color = P.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 30.sp,
                    lineHeight = 38.sp,
                    letterSpacing = (-0.7).sp,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    when {
                        singleStage && kpmEnabled -> "单阶段直通已完成 boot、init_boot 与 vbmeta 写入(未改动 ABL 与其余分区)，重启一次即可常驻 Root 并启用 KPM。"
                        singleStage -> "单阶段直通已完成 init_boot 与 vbmeta 写入(未改动 ABL 与其余分区)，重启一次即可常驻 Root。"
                        kpmEnabled -> "已完成 boot、init_boot 与 vbmeta 的写入并暂存 KPatch-Next 模块，请您进行最终重启。"
                        else -> "已完成所有镜像的写入，请您进行最终重启。"
                    },
                    color = P.sub,
                    fontSize = 14.sp,
                    lineHeight = 22.sp,
                )
            }
        }
        Spacer(Modifier.height(22.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            Text("本步骤写入内容", color = P.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(12.dp))
            buildList {
                if (kpmEnabled) {
                    add("boot：KPatch-Next 内核补丁 + testkey 链式 AVB 签名尾部")
                }
                add("init_boot：$manager 补丁 + 重新打好的 AVB 尾部")
                add(
                    if (singleStage) "vbmeta：基于原厂 AOSP 描述符非链式重拼并签名(未替换 ABL)"
                    else "vbmeta：非链式重拼并用 testkey 重新签名"
                )
                add(
                    if (kpmEnabled) "三个分区都做了整份备份与写后读回校验，KPatch-Next 模块将在重启后生效"
                    else "两个分区都做了整份备份与写后读回校验"
                )
                add("开机解锁进入桌面后，建议稍等 3～5 秒待系统稳定，再打开应用查看结果")
            }.forEach { line ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.padding(top = 7.dp).size(5.dp).clip(CircleShape).background(P.ink))
                    Text(line, modifier = Modifier.weight(1f), color = P.ink, fontSize = 14.sp, lineHeight = 21.sp)
                }
            }
        }
    }
}

@Composable
internal fun FinalSummary(
    device: DetectedDevice,
    manager: String,
    rootState: String,
    singleStage: Boolean = false,
    kpmEnabled: Boolean = false,
) {
    Column(
        Modifier.widthIn(max = 620.dp).fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CenteredMilestone(
            kind = MilestoneEmblemKind.SUCCESS,
            title = if (singleStage) "单阶段流程已完成" else "两阶段流程已完成",
            message = "每一步的执行结果都记录在 TempFiles/Log；镜像已写入当前运行槽，重启后 Root 才会常驻。",
        )
        Spacer(Modifier.height(22.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(P.card)
                .border(1.dp, P.line, RoundedCornerShape(24.dp))
                .padding(20.dp)
        ) {
            ResultLine("设备", "${device.model} · ${device.system}")
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("构建路径", if (singleStage) "单阶段直通(原厂已信任 AOSP)" else "标准两阶段")
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("所选管理器", manager)
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("KPM 支持", if (kpmEnabled) "已启用 (KPatch-Next)" else "未启用")
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(P.line))
            ResultLine("最终 Root 状态", rootState)
        }
    }
}

@Composable
private fun ResultLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(label, modifier = Modifier.weight(.36f), color = P.sub, fontSize = 13.sp, lineHeight = 19.sp)
        Text(
            text = value,
            modifier = Modifier.weight(.64f),
            color = P.ink,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
        )
    }
}
