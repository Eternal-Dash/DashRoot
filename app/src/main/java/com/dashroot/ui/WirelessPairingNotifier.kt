package com.dashroot.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import java.util.concurrent.atomic.AtomicLong

/**
 * 无线调试配对专用通知通道（独立于 `workflow_progress` 静默保活通道）：
 *
 * 设计目标（防迷路 + 零骚扰 + 隐私安全）：
 * 1. 全程复用固定 Notification ID（4108）原地刷新，绝不堆叠多条通知，绝不狂轰滥炸；
 * 2. 捕获到 `_adb-tls-pairing._tcp` 配对端口后，原地挂载 `RemoteInput` 直接输入框，
 *    用户无需切离系统「设置」的配对码弹窗，在下拉通知栏/横幅里直接填 6 位数字即可完成配对；
 * 3. 锁屏完全隐藏（`VISIBILITY_SECRET` + `setAuthenticationRequired(true)`），绝不回显或落盘配对码；
 * 4. 仅在必要节点提醒一次（刚被设置全屏覆盖时最多一次、捕获到配对端口出现输入框时一次、最终成功时一次），
 *    其余更新全部 `setOnlyAlertOnce(true)` 静默刷新；
 * 5. 用户返回 DashRoot 或退出/完成配对后立刻清理通知，不残留。
 */
internal object WirelessPairingNotifier {
    const val CHANNEL_ID = "wireless_pairing_interactive"
    const val NOTIFICATION_ID = 4108
    const val ACTION_SUBMIT_CODE = "com.eternal.root.action.WIRELESS_PAIRING_REPLY"
    const val ACTION_DISMISS = "com.eternal.root.action.WIRELESS_PAIRING_DISMISS"
    const val KEY_PAIRING_CODE = "wireless_pairing_code"
    const val EXTRA_SESSION_ID = "wireless_pairing_session_id"

    private val alertedCoverSession = AtomicLong(-1L)
    private val alertedPortKey = AtomicLong(-1L)
    private val alertedReadySession = AtomicLong(-1L)
    private val userDismissedSession = AtomicLong(-1L)

    /** 检查应用通知总开关及本交互渠道是否真实可用（不只看 POST_NOTIFICATIONS，还检查渠道未被手动关闭）。 */
    fun isInteractiveChannelAvailable(context: Context): Boolean {
        if (!WorkflowGuard.hasNotificationPermission(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(nm)
        val ch = nm.getNotificationChannel(CHANNEL_ID) ?: return true
        return ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** 打开系统通知设置页（优先直达应用通知开关，供未授权时一键开启）。 */
    fun openNotificationSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent); true }.getOrElse {
            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(fallback); true }.getOrDefault(false)
        }
    }

    fun markUserDismissed(sessionId: Long) {
        if (sessionId > 0L) userDismissedSession.set(sessionId)
    }

    fun resetSessionAlerts(sessionId: Long) {
        if (alertedCoverSession.get() != sessionId) alertedCoverSession.set(-1L)
        if (alertedReadySession.get() != sessionId) alertedReadySession.set(-1L)
        if (userDismissedSession.get() != sessionId) userDismissedSession.set(-1L)
        alertedPortKey.set(-1L)
    }

    fun cancel(context: Context) {
        runCatching {
            context.applicationContext.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIFICATION_ID)
        }
    }

    /**
     * 根据当前无线调试状态同步单条交互通知：
     * - 仅在交互配对会话进行中且 DashRoot 处于后台（或刚在后台完成配对等待用户切回）时显示；
     * - 5 秒静默重连期间（`pairingScreenOpen == false && !ready`）绝不发任何通知。
     */
    fun sync(context: Context, state: WirelessAdbUiState) {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return

        // 1) 已在后台通过通知配对成功：发一条「点击返回」结果通知；一旦用户回到 DashRoot 前台立即消除。
        if (state.ready) {
            if (state.hostVisible) {
                cancel(app)
                return
            }
            if (!state.notificationPairingActive || !isInteractiveChannelAvailable(app)) {
                cancel(app)
                return
            }
            val shouldAlert = alertedReadySession.getAndSet(state.sessionId) != state.sessionId
            postSimpleNotification(
                context = app,
                nm = nm,
                sessionId = state.sessionId,
                title = "无线调试已激活并授权完成",
                text = "点击立刻返回 DashRoot，继续下一步获取临时 Root。",
                ongoing = false,
                alertNow = shouldAlert,
            )
            return
        }

        // 2) 非交互配对页，或宿主已回到前台且用户直接在 App 画面操作：清理后台交互通知，避免打扰。
        if (!state.pairingScreenOpen || state.hostVisible) {
            cancel(app)
            return
        }

        // 3) 仅在「用户未手动划掉本次会话通知」且通知渠道可用时推送；
        //    但只要新捕获到了配对端口，即便前面划掉过引导，仍需要能输码，因此按 portKey 区分。
        if (!isInteractiveChannelAvailable(app)) return
        val hasPort = state.pairingPort > 0
        if (!hasPort && userDismissedSession.get() == state.sessionId) return

        ensureChannel(nm)

        when {
            state.busySubmitting -> {
                postSimpleNotification(
                    context = app,
                    nm = nm,
                    sessionId = state.sessionId,
                    title = "正在验证并激活无线调试…",
                    text = state.message.ifBlank { "请停留在当前页面稍候片刻，完成后会提醒返回。" },
                    ongoing = true,
                    alertNow = false,
                )
            }
            hasPort && (state.phase == WirelessAdbPhase.READY_FOR_CODE || state.phase == WirelessAdbPhase.ERROR) -> {
                val portKey = (state.sessionId shl 17) xor state.pairingPort.toLong()
                val shouldAlert = alertedPortKey.getAndSet(portKey) != portKey ||
                    state.phase == WirelessAdbPhase.ERROR
                val title = if (state.phase == WirelessAdbPhase.ERROR) {
                    "配对码有误 · 请重新输入 6 位数字"
                } else {
                    "已发现配对窗口 · 可输码或点我切小窗"
                }
                val text = if (state.phase == WirelessAdbPhase.ERROR) {
                    "原生通知样式可直接点「输入配对码」重试；若无输入框，点本通知回 DashRoot 切小窗即可。"
                } else {
                    "支持原生通知的系统可点下方「输入配对码」直填；若无输入框，点我回 DashRoot 看小窗教程。"
                }
                postRemoteInputNotification(
                    context = app,
                    nm = nm,
                    sessionId = state.sessionId,
                    title = title,
                    text = text,
                    alertNow = shouldAlert,
                )
            }
            state.splitCoverDetected || state.connectPort > 0 -> {
                val shouldAlert = alertedCoverSession.getAndSet(state.sessionId) != state.sessionId
                val (title, text) = if (state.connectPort > 0) {
                    "设置未分屏 · 点我返回 DashRoot 切小窗" to
                        "点击返回按 3 步把 DashRoot 拖成小窗，即可同屏对照输入配对码（原生通知样式也可点开配对码后直接在此输入）。"
                } else {
                    "设置不支持分屏 · 点我返回看小窗教程" to
                        "点击返回 DashRoot，按简单手势把 DashRoot 切成小窗，再自动为你切回「无线调试」配对。"
                }
                postSimpleNotification(
                    context = app,
                    nm = nm,
                    sessionId = state.sessionId,
                    title = title,
                    text = text,
                    // 配对进行中设 ongoing=true，防止在澎湃 OS 一键清通知时被误清；返回应用或取消时立刻清除。
                    ongoing = true,
                    alertNow = shouldAlert,
                )
            }
        }
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "无线调试配对输入",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "在系统设置不支持分屏时，于通知栏直接输入 6 位无线调试配对码。"
            lockscreenVisibility = Notification.VISIBILITY_SECRET
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildOpenAppPendingIntent(context: Context): PendingIntent {
        val open = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildDismissPendingIntent(context: Context, sessionId: Long): PendingIntent {
        val dismiss = Intent(context, WirelessPairingReplyReceiver::class.java).apply {
            action = ACTION_DISMISS
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        return PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 2,
            dismiss,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun postSimpleNotification(
        context: Context,
        nm: NotificationManager,
        sessionId: Long,
        title: String,
        text: String,
        ongoing: Boolean,
        alertNow: Boolean,
    ) {
        ensureChannel(nm)
        val openPi = buildOpenAppPendingIntent(context)
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_overview_dark)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openPi)
            .setDeleteIntent(buildDismissPendingIntent(context, sessionId))
            .setOngoing(ongoing)
            .setOnlyAlertOnce(!alertNow)
            .setAutoCancel(!ongoing)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_STATUS)
        runCatching { nm.notify(NOTIFICATION_ID, builder.build()) }
    }

    private fun postRemoteInputNotification(
        context: Context,
        nm: NotificationManager,
        sessionId: Long,
        title: String,
        text: String,
        alertNow: Boolean,
    ) {
        ensureChannel(nm)
        val openPi = buildOpenAppPendingIntent(context)
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("输入 6 位配对码")
            .build()
        val replyIntent = Intent(context, WirelessPairingReplyReceiver::class.java).apply {
            action = ACTION_SUBMIT_CODE
            putExtra(EXTRA_SESSION_ID, sessionId)
        }
        // RemoteInput 的 PendingIntent 在 Android 12+ 必须是 MUTABLE，同时显式限定为本应用组件。
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID + 1,
            replyIntent,
            replyFlags,
        )
        val replyActionBuilder = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_overview_dark),
            "输入配对码",
            replyPi,
        ).addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            replyActionBuilder.setAuthenticationRequired(true)
        }
        val openAction = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_overview_dark),
            "返回 DashRoot",
            openPi,
        ).build()

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_overview_dark)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openPi)
            .setDeleteIntent(buildDismissPendingIntent(context, sessionId))
            // 设 ongoing=true 避免一键清通知误清，切回 DashRoot 或配对完成会自动取消。
            .setOngoing(true)
            .setOnlyAlertOnce(!alertNow)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .addAction(replyActionBuilder.build())
            .addAction(openAction)
        runCatching { nm.notify(NOTIFICATION_ID, builder.build()) }
    }
}

/**
 * 接收通知栏 RemoteInput 提交的 6 位配对码（仅限本应用内部 PendingIntent，`exported = false`）。
 * 绝不将配对码写入日志或任何持久化存储。
 */
internal class WirelessPairingReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            WirelessPairingNotifier.ACTION_DISMISS -> {
                val sid = intent.getLongExtra(WirelessPairingNotifier.EXTRA_SESSION_ID, -1L)
                WirelessPairingNotifier.markUserDismissed(sid)
            }
            WirelessPairingNotifier.ACTION_SUBMIT_CODE -> {
                val expectedSession = intent.getLongExtra(WirelessPairingNotifier.EXTRA_SESSION_ID, -1L)
                val current = WirelessAdbEngine.status.value
                // 拒绝过期会话通知的误提交
                if (expectedSession > 0L && current.sessionId != expectedSession) {
                    WirelessPairingNotifier.cancel(context)
                    return
                }
                val bundle = RemoteInput.getResultsFromIntent(intent)
                val raw = bundle?.getCharSequence(WirelessPairingNotifier.KEY_PAIRING_CODE)?.toString().orEmpty()
                val digits = raw.filter { it in '0'..'9' }
                if (digits.length != 6) {
                    WirelessAdbEngine.reportNotificationInputInvalid(context)
                } else {
                    WirelessAdbEngine.submitPairingCode(context, digits, fromNotification = true)
                }
            }
        }
    }
}
