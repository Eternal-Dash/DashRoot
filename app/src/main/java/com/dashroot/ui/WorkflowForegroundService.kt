package com.dashroot.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 常态后台保活 & 构建流程守护前台服务（纯进程保活与状态提醒，不执行 su 或写分区操作）。
 *
 * 两种模式共用同一条静默常驻通知（不刷屏、不弹窗）：
 *  - 常态保活（MODE_KEEP_ALIVE）：开启通知权限后即挂起，避免切换 Root 管理器或退后台时被系统回收；
 *  - 任务进行中（MODE_ACTIVE_TASK）：进入两阶段构建或恢复原厂时升级文案为实时任务状态。
 *
 * 当没有进行中的构建任务且用户从最近任务显式划掉应用时，自动退出服务释放通知栏。
 */
internal class WorkflowForegroundService : Service() {
    companion object {
        private const val CHANNEL = "workflow_progress"
        private const val NOTIFICATION = 4101
        internal const val EXTRA_ACTIVE_TASK = "extra_active_task"
        internal const val EXTRA_TITLE = "extra_title"
        internal const val EXTRA_TEXT = "extra_text"
    }

    private var activeTask = false

    private var foregroundStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeTask = intent?.getBooleanExtra(EXTRA_ACTIVE_TASK, false) ?: false
        val title = intent?.getStringExtra(EXTRA_TITLE)
            ?: if (activeTask) "DashRoot · 构建流程进行中" else "DashRoot · 后台保活运行中"
        val text = intent?.getStringExtra(EXTRA_TEXT)
            ?: if (activeTask) "点击返回任务，查看设备检查或镜像处理进度。" else "保持进程常驻，切换至 Root 管理器时不易被系统回收 · 点击返回"
        startForegroundWithCurrentState(title = title, text = text, startId = startId)
        // Never silently restart work after process death; the user resumes from a checkpoint.
        return START_NOT_STICKY
    }

    private fun startForegroundWithCurrentState(title: String, text: String, startId: Int) {
        try {
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(
                NotificationChannel(CHANNEL, "DashRoot 后台保活", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "保持 DashRoot 后台运行并提示构建流程状态，静默不打扰。"
                    setShowBadge(false)
                }
            )
            val open = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val contentIntent = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_overview_dark)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(if (activeTask) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_SERVICE)
            if (Build.VERSION.SDK_INT >= 31) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            val notification = builder.build()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION, notification)
            }
            foregroundStarted = true
            WorkflowGuard.markRunning(activeTask)
        } catch (_: RuntimeException) {
            foregroundStarted = false
            WorkflowGuard.markUnavailable()
            if (activeTask) {
                WorkflowJournal(this).append("前台服务未能启动；流程仍可从检查点恢复。", "SERVICE")
            }
            stopSelf(startId)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 没有进行中的刷写/构建任务时，用户划掉最近任务即释放常态保活通知。
        if (!activeTask) {
            WorkflowGuard.markStoppedIfRunning()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        foregroundStarted = false
        WorkflowGuard.markStoppedIfRunning()
        super.onDestroy()
    }
}

internal enum class WorkflowGuardStatus { STOPPED, STARTING, RUNNING, UNAVAILABLE }

internal object WorkflowGuard {
    private val mutableStatus = MutableStateFlow(WorkflowGuardStatus.STOPPED)
    val status: StateFlow<WorkflowGuardStatus> = mutableStatus.asStateFlow()

    @Volatile
    private var activeTaskRunning = false

    fun hasNotificationPermission(context: Context): Boolean {
        val runtimeGranted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val nm = context.getSystemService(NotificationManager::class.java)
        return runtimeGranted && nm?.areNotificationsEnabled() == true
    }

    /**
     * 前台可见时调用：若已授予通知权限且当前不在活动构建任务中，自动挂起常态后台保活通知。
     */
    fun syncKeepAlive(context: Context): Boolean {
        if (!hasNotificationPermission(context)) {
            if (!activeTaskRunning && mutableStatus.value == WorkflowGuardStatus.RUNNING) {
                stop(context)
            }
            return false
        }
        if (activeTaskRunning) return true
        return launchService(
            context = context,
            activeTask = false,
            title = "DashRoot · 后台保活运行中",
            text = "保持进程常驻，切换至 Root 管理器时不易被系统回收 · 点击返回",
            logFailure = false,
        )
    }

    /** Invoke while the activity is visible, when the user starts or resumes an active build/restore flow. */
    fun start(
        context: Context,
        title: String = "DashRoot · 构建流程进行中",
        text: String = "点击返回任务，查看设备检查或镜像处理进度。",
    ): Boolean = launchService(context, activeTask = true, title = title, text = text, logFailure = true)

    /** 退出或完成构建流程后：若有通知权限则平滑切回常态保活通知，否则停止服务。 */
    fun downgradeOrStop(context: Context) {
        activeTaskRunning = false
        if (hasNotificationPermission(context)) {
            syncKeepAlive(context)
        } else {
            stop(context)
        }
    }

    fun stop(context: Context) {
        activeTaskRunning = false
        mutableStatus.value = WorkflowGuardStatus.STOPPED
        context.stopService(Intent(context, WorkflowForegroundService::class.java))
    }

    private fun launchService(
        context: Context,
        activeTask: Boolean,
        title: String,
        text: String,
        logFailure: Boolean,
    ): Boolean = try {
        activeTaskRunning = activeTask
        if (mutableStatus.value != WorkflowGuardStatus.RUNNING) {
            mutableStatus.value = WorkflowGuardStatus.STARTING
        }
        val intent = Intent(context, WorkflowForegroundService::class.java)
            .putExtra(WorkflowForegroundService.EXTRA_ACTIVE_TASK, activeTask)
            .putExtra(WorkflowForegroundService.EXTRA_TITLE, title)
            .putExtra(WorkflowForegroundService.EXTRA_TEXT, text)
        context.startForegroundService(intent)
        true
    } catch (_: RuntimeException) {
        activeTaskRunning = false
        mutableStatus.value = WorkflowGuardStatus.UNAVAILABLE
        if (logFailure) {
            WorkflowJournal(context).append("系统拒绝启动前台服务；检查点仍会保存。", "SERVICE")
        }
        false
    }

    internal fun markRunning(activeTask: Boolean = activeTaskRunning) {
        activeTaskRunning = activeTask
        mutableStatus.value = WorkflowGuardStatus.RUNNING
    }

    internal fun markUnavailable() {
        activeTaskRunning = false
        mutableStatus.value = WorkflowGuardStatus.UNAVAILABLE
    }

    internal fun markStoppedIfRunning() {
        activeTaskRunning = false
        if (mutableStatus.value == WorkflowGuardStatus.RUNNING) mutableStatus.value = WorkflowGuardStatus.STOPPED
    }
}
