package com.dashroot.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class OnboardingDeviceVerification(val device: DetectedDevice, val checking: Boolean = true) {
    val passed get() = !checking && device.matchesPlannedRange && device.runningSlot != null
    val failure get() = when {
        checking || passed -> null
        device.support == DeviceSupport.OUTSIDE_PLANNED_RANGE -> "当前设备未通过适配检查。支持 TB322FC 的 Android 15 全系正式版(ZUXOS 1.1.10.043 ~ 1.1.11.263)及 Android 16 全系正式版(ZUXOS 1.5.10.004 ~ 1.5.10.358)，请核对设备型号、系统版本与内核构建串。"
        device.support == DeviceSupport.UNDETERMINED -> "未能确认设备型号或系统版本。"
        else -> "未能确认运行槽。"
    }
}

@Composable
internal fun DeviceVerificationCard(verification: OnboardingDeviceVerification, onRetry: () -> Unit) {
    val device = verification.device
    val statusText = when {
        verification.checking -> "正在校验"
        verification.passed -> "校验通过"
        else -> "校验未通过"
    }
    val badgeBg by animateColorAsState(
        targetValue = if (verification.passed) P.ink else P.soft,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "verify-badge-bg",
    )
    val badgeFg by animateColorAsState(
        targetValue = if (verification.passed) P.inverse else P.ink,
        animationSpec = tween(WizardMotion.LocalSwapMillis),
        label = "verify-badge-fg",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(P.card)
            .border(1.dp, P.line, RoundedCornerShape(22.dp))
            .animateContentSize(WizardMotion.ContentSizeSpring)
            .padding(horizontal = 15.dp, vertical = 11.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AssetIcon(if (P.bg.red < 0.5f) R.drawable.ic_device_dark else R.drawable.ic_device_light, null, Modifier.size(21.dp))
            Text(device.name, Modifier.weight(1f), color = P.ink, fontSize = 15.sp,
                lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(badgeBg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                LocalSwap(statusText, alignment = Alignment.Center) { label ->
                    Text(label, color = badgeFg, fontSize = 11.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        SmoothProgressBar(
            progress = null,
            running = verification.checking,
            done = false,
            height = 2.5.dp,
        )
        Spacer(Modifier.height(4.dp))
        DeviceCheckRow("型号", device.model)
        DeviceCheckRow("系统", device.system)
        DeviceCheckRow("运行槽", device.runningSlot?.label ?: if (verification.checking) "读取中" else "未确认")
        HorizontalDivider(color = P.line)
        Text("分区与 Root 状态待确认", Modifier.padding(top = 7.dp),
            color = P.sub, fontSize = 11.sp, lineHeight = 16.sp)
        LocalReveal(verification.failure != null) {
            val message = verification.failure.orEmpty()
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), color = P.ink, fontSize = 12.sp, lineHeight = 17.sp)
                    TextButton(onClick = onRetry) { Text("重新校验", color = P.ink, fontSize = 12.sp) }
                }
                // 只警告、不拦截：用户仍可进入查看设备信息和日志，任务入口另有拦截。
                Text(
                    "可以继续进入，但开始任务会被拦下；设备信息与日志仍可使用。",
                    Modifier.padding(bottom = 6.dp), color = P.sub, fontSize = 11.sp, lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun DeviceCheckRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(.37f), color = P.sub, fontSize = 12.sp, lineHeight = 17.sp)
        Text(value, Modifier.weight(.63f), color = P.ink, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.End)
    }
}
