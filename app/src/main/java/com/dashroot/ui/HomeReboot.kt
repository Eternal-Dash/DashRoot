package com.dashroot.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

internal enum class HomeRebootMode(
    val label: String,
    private val target: String? = null,
    val confirmation: String? = null,
) {
    SYSTEM("重启"),
    SOFT("软重启"),
    RECOVERY(
        "重启到 Recovery",
        "recovery",
        "设备将离开 Android 并进入恢复环境。要返回 Android，请在 Recovery 中选择重启系统。",
    ),
    BOOTLOADER("重启到 Bootloader", "bootloader"),
    EDL(
        "重启到 EDL",
        "edl",
        "设备将进入高通紧急下载模式。屏幕会变黑，ADB 会断开。要退出，可长按电源键重启。",
    );

    fun command(): String? = when (this) {
        SYSTEM -> null
        // Android 15+ init rejects the old "reboot,userspace" target.
        SOFT -> "/system/bin/setprop ctl.restart zygote"
        else -> "/system/bin/setprop sys.powerctl reboot,$target"
    }
}

internal suspend fun checkHomeRebootRoot(): RootCheck =
    withTimeoutOrNull(1_200L) { checkActualRoot() } ?: RootCheck.TIMED_OUT

internal suspend fun requestHomeReboot(mode: HomeRebootMode): Boolean = withContext(Dispatchers.IO) {
    val command = mode.command() ?: return@withContext StageProgress.reboot()
    val process = try {
        ProcessBuilder("su", "-c", command)
            .redirectErrorStream(true)
            .redirectOutput(File("/dev/null"))
            .start()
    } catch (_: IOException) {
        return@withContext false
    } catch (_: SecurityException) {
        return@withContext false
    }
    try {
        process.waitFor(12, TimeUnit.SECONDS) && process.exitValue() == 0
    } finally {
        if (process.isAlive) process.destroyForcibly()
    }
}
