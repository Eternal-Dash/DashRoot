package com.dashroot.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class PowerReading(val percent: Int?, val plugged: Boolean) {
    val label get() = (percent?.let { "$it%" } ?: "电量未知") + if (plugged) " · 已接电" else " · 未接电"
    val modificationPause: String? get() = when {
        plugged -> null
        percent == null -> "无法读取电量，请接电后重试。"
        percent < 15 -> "当前电量为 $percent%，请接电或充至 15% 后重试。"
        else -> null
    }
}

internal fun readPower(context: Context): PowerReading {
    val data = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = data?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = data?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return PowerReading(if (scale > 0 && level in 0..scale) 100 * level / scale else null,
        (data?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) > 0)
}

internal enum class OtaState(val label: String, val pause: String? = null) {
    IDLE("更新引擎空闲"),
    BUSY("系统更新进行中", "系统更新进行中，请完成 OTA 后重试。"),
    REBOOT("更新待重启", "系统更新等待重启，请先完成 OTA 并重新核对设备。"),
    UNKNOWN("系统未提供 OTA 状态");
}

private val updateCallback = Regex("""onStatusUpdate\(\s*(?:UPDATE_STATUS_)?([A-Z_]+)\s*\(\d+\)""")
internal fun parseOtaState(output: String): OtaState = when (updateCallback.findAll(output).lastOrNull()?.groupValues?.get(1)) {
    "IDLE" -> OtaState.IDLE
    "UPDATED_NEED_REBOOT" -> OtaState.REBOOT
    "CHECKING_FOR_UPDATE", "UPDATE_AVAILABLE", "DOWNLOADING", "VERIFYING", "FINALIZING",
    "CLEANUP_PREVIOUS_UPDATE", "ATTEMPTING_ROLLBACK", "REPORTING_ERROR_EVENT" -> OtaState.BUSY
    else -> OtaState.UNKNOWN
}

/** Subscribe to the first system update-engine callback. Never starts or resets an update. */
internal suspend fun readOtaState(authorized: Boolean = false): OtaState = withContext(Dispatchers.IO) {
    val client = "/system/bin/update_engine_client"
    val bounded = listOf("/system/bin/timeout", "-s", "KILL", "3", client, "--follow")
    val args = if (authorized) listOf("su", "-c", bounded.joinToString(" ")) else bounded
    val process = try { ProcessBuilder(args).redirectErrorStream(true).start() }
        catch (_: IOException) { return@withContext OtaState.UNKNOWN }
        catch (_: SecurityException) { return@withContext OtaState.UNKNOWN }
    try {
        val deadline = System.nanoTime() + 1_500_000_000L
        val output = StringBuilder()
        val buffer = ByteArray(2048)
        val input = process.inputStream
        while (System.nanoTime() < deadline && output.length < 8192) {
            if (input.available() > 0) {
                val count = input.read(buffer, 0, minOf(buffer.size, input.available()))
                if (count > 0) output.append(String(buffer, 0, count, Charsets.UTF_8))
                val status = parseOtaState(output.toString())
                if (status != OtaState.UNKNOWN) return@withContext status
            } else if (!process.isAlive) break
            else delay(40)
        }
        OtaState.UNKNOWN
    } catch (_: IOException) { OtaState.UNKNOWN }
    finally { process.destroyForcibly(); process.inputStream.close() }
}
