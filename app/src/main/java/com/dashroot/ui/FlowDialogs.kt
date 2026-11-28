package com.dashroot.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 重启前的二次确认。
 *
 * 抽成独立 composable：DashRootApp 已经很大，继续往里塞内容会触发 ART 的字节码校验上限。
 */
@Composable
internal fun RebootConfirmDialog(
    visible: Boolean,
    stageOne: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (!visible) return
    val palette = P
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.dialogEnter(),
        containerColor = palette.card, titleContentColor = palette.ink, textContentColor = palette.sub,
        title = { Text(if (stageOne) "现在重启设备？" else "现在进行最终重启？") },
        text = {
            Text(
                if (stageOne) "重启完成后需要回到 DashRoot 继续剩余的流程；重新打开应用会自动跳转到当前进度，不会丢失。"
                else "重启后会加载已写入的镜像，Root 才会常驻。重启完成后重新打开 DashRoot 即可看到结果。"
            )
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = palette.sub) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text("重启设备", color = palette.ink) } },
    )
}
