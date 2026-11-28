package com.dashroot.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.content.IntentSender
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit

private enum class AuthorizationDialog { AUTHORIZE, CHECKING, EXIT_CONFIRM }
internal enum class RootCheck { GRANTED, DENIED_OR_UNAVAILABLE, TIMED_OUT }

// Recreating the Activity/process must never repeat a real su invocation without a new tap.
private val safeDialogStateSaver = Saver<String, String>(
    save = { it },
    restore = ::restoredAuthorizationDialog,
)

/** Identity check for this app under an existing manager grant. */
internal suspend fun checkActualRoot(waitForUser: Boolean = false): RootCheck = withContext(Dispatchers.IO) {
    var process: Process? = null
    try {
        process = ProcessBuilder("su", "-c", "id -u").start()
        // 授权页要等用户在管理器里操作，给宽松上限；但也必须有上限，
        // 否则管理器弹窗没人处理时界面会永久停在"正在检测真实授权…"。
        val budget = if (waitForUser) TimeUnit.SECONDS.toNanos(90) else TimeUnit.SECONDS.toNanos(12)
        val deadline = System.nanoTime() + budget
        while (true) {
            currentCoroutineContext().ensureActive()
            if (process.waitFor(200, TimeUnit.MILLISECONDS)) break
            if (System.nanoTime() >= deadline) return@withContext RootCheck.TIMED_OUT
        }
        currentCoroutineContext().ensureActive()
        run {
            // id -u emits a short line. Read available bytes only so an inherited pipe cannot block us.
            val output = process.inputStream
            val bytes = ByteArray(minOf(output.available(), 4096))
            val count = if (bytes.isNotEmpty()) output.read(bytes) else 0
            val text = if (count > 0) String(bytes, 0, count, Charsets.UTF_8) else ""
            if (isRootIdentity(process.exitValue(), text)) RootCheck.GRANTED else RootCheck.DENIED_OR_UNAVAILABLE
        }
    } catch (_: IOException) {
        RootCheck.DENIED_OR_UNAVAILABLE
    } catch (_: SecurityException) {
        RootCheck.DENIED_OR_UNAVAILABLE
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        RootCheck.DENIED_OR_UNAVAILABLE
    } finally {
        process?.destroy()
    }
}

private fun recordAuthorizationEvent(context: Context, stage: Int, event: String) {
    val preferences = context.getSharedPreferences("root_authorization", Context.MODE_PRIVATE)
    preferences.edit()
        .putString("stage_${stage}_last_event", event)
        .putLong("stage_${stage}_last_time", System.currentTimeMillis())
        .apply()
    val description = when (event) {
        "manager_launch_attempt" -> "尝试打开所选管理器"
        "opened_manager" -> "已打开所选管理器，等待返回"
        "manager_launch_blocked" -> "系统阻止打开所选管理器"
        "manager_unavailable" -> "没有找到支持的管理器入口"
        "returned_from_manager" -> "已从管理器返回，等待用户确认"
        "root_uid_verified" -> "真实 su 检测确认 UID 为 0"
        "root_denied_or_unavailable" -> "真实 su 检测未确认授权"
        "root_check_timeout" -> "真实 su 检测超时"
        "flow_cancelled" -> "用户取消授权并退出流程"
        else -> "授权流程状态已更新"
    }
    // Shared single-writer queue preserves order with checkpoints without blocking Compose.
    JournalQueue.enqueue(context) { it.append("阶段 $stage · $description", "AUTH") }
}

internal fun launchRootManager(context: Context, manager: String): Boolean =
    launchFirstCandidate(managerComponents(manager)) { component ->
        try {
            context.startActivity(Intent.makeMainActivity(ComponentName(component.packageName, component.activityClass)))
            true
        } catch (_: ActivityNotFoundException) {
            // Some systems limit activity queries even for a known installed manager.
            // Ask Android for the package's public launcher entry while our app is visible.
            if (Build.VERSION.SDK_INT < 33) return@launchFirstCandidate false
            try {
                val launcher = context.packageManager.getLaunchIntentSenderForPackage(component.packageName)
                context.startIntentSender(launcher, null, 0, 0, 0)
                true
            } catch (_: IntentSender.SendIntentException) { false }
              catch (_: RuntimeException) { false }
        } catch (_: RuntimeException) { false }
    }

/**
 * 授权页：一张常驻弹窗，等用户主动操作。
 *
 * 离开应用去 KernelSU、再回到应用，都不算授权成功；只有点「已授权」才跑一次真实的 su 检测。
 * 检测没过就留在这一页，用户可以再跳一次或再点一次。
 */
@Composable
internal fun AuthorizationGate(
    manager: String,
    stage: Int,
    dark: Boolean,
    onAuthorized: suspend () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    var dialogName by rememberSaveable(manager, stage, stateSaver = safeDialogStateSaver) {
        mutableStateOf(AuthorizationDialog.AUTHORIZE.name)
    }
    var notice by rememberSaveable(manager, stage) { mutableStateOf("") }
    val dialog = AuthorizationDialog.valueOf(dialogName)
    val card = if (dark) Color(0xFF202220) else Color.White
    val ink = if (dark) Color(0xFFF4F5F1) else Color(0xFF181918)
    val sub = if (dark) Color(0xFFA6AAA4) else Color(0xFF626662)

    fun openManager() {
        recordAuthorizationEvent(context, stage, "manager_launch_attempt")
        if (launchRootManager(context, manager)) {
            recordAuthorizationEvent(context, stage, "opened_manager")
            notice = ""
        } else {
            recordAuthorizationEvent(context, stage, "manager_unavailable")
            notice = "系统没有允许直接跳转，请从桌面或最近任务手动打开 $manager。"
        }
    }

    LaunchedEffect(dialog) {
        if (dialog != AuthorizationDialog.CHECKING) return@LaunchedEffect
        when (checkActualRoot(waitForUser = true)) {
            RootCheck.GRANTED -> {
                recordAuthorizationEvent(context, stage, "root_uid_verified")
                onAuthorized()
            }
            RootCheck.DENIED_OR_UNAVAILABLE -> {
                recordAuthorizationEvent(context, stage, "root_denied_or_unavailable")
                notice = "未验证到本应用的 Root 权限。请在 $manager 中允许 DashRoot 后重试。"
                dialogName = AuthorizationDialog.AUTHORIZE.name
            }
            RootCheck.TIMED_OUT -> {
                recordAuthorizationEvent(context, stage, "root_check_timeout")
                notice = "权限检测超时。请确认管理器中的授权请求已处理，然后重试。"
                dialogName = AuthorizationDialog.AUTHORIZE.name
            }
        }
    }

    val exiting = dialog == AuthorizationDialog.EXIT_CONFIRM
    AlertDialog(
        onDismissRequest = { dialogName = AuthorizationDialog.EXIT_CONFIRM.name },
        modifier = Modifier.dialogEnter(),
        containerColor = card, titleContentColor = ink, textContentColor = sub,
        title = { Text(if (exiting) "退出 Root 流程？" else "请在 KernelSU 中完成授权") },
        text = {
            if (exiting) {
                Text("此时取消将退出当前任务。已保存的文件会保留。")
            } else {
                Column {
                    Text(
                        "我们需要 Root 来执行必要操作，请手动进入 KernelSU 给予本应用权限：\n" +
                            "1. 点击跳转或回到桌面手动打开 KernelSU\n" +
                            "2. 切换至超级用户页面\n" +
                            "3. 找到 DashRoot ，点击后勾选超级用户\n" +
                            "4. 执行完上述操作后回到本应用，点击已授权"
                    )
                    if (dialog == AuthorizationDialog.CHECKING) {
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = ink, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("正在检测真实授权…", color = sub, fontSize = 13.sp)
                        }
                    }
                    if (notice.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(notice, color = sub, fontSize = 13.sp)
                    }
                }
            }
        },
        dismissButton = {
            if (exiting) {
                TextButton(onClick = { dialogName = AuthorizationDialog.AUTHORIZE.name }) { Text("继续授权", color = sub) }
            } else {
                TextButton(enabled = dialog != AuthorizationDialog.CHECKING, onClick = ::openManager) {
                    Text("跳转至KSU", color = sub)
                }
            }
        },
        confirmButton = {
            if (exiting) {
                TextButton(onClick = { recordAuthorizationEvent(context, stage, "flow_cancelled"); onExit() }) {
                    Text("退出流程", color = ink)
                }
            } else {
                TextButton(
                    enabled = dialog != AuthorizationDialog.CHECKING,
                    onClick = { notice = ""; dialogName = AuthorizationDialog.CHECKING.name },
                ) { Text("已授权", color = ink) }
            }
        },
    )
}
