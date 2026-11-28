package com.dashroot.ui

import android.os.Build
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** Does not query Root, call an external command, or access device partitions. */
internal fun readDeviceFacts(): DetectedDevice = detectDevice(
    DeviceBuildFields(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        display = Build.DISPLAY,
        incremental = Build.VERSION.INCREMENTAL,
        fingerprint = Build.FINGERPRINT,
        androidRelease = Build.VERSION.RELEASE,
        kernelRelease = runCatching { Os.uname()?.release }.getOrNull(),
    ),
)

/** No su and no boot-control mutation: read the properties describing this boot only. */
internal suspend fun readRunningSlot(): RunningSlot = withContext(Dispatchers.IO) {
    fun property(name: String): String? {
        var process: Process? = null
        return try {
            process = ProcessBuilder("/system/bin/getprop", name).start()
            if (!process.waitFor(2, TimeUnit.SECONDS)) null
            else if (process.exitValue() != 0) null
            else process.inputStream.bufferedReader().use { it.readText().take(100) }
        } catch (_: Exception) { null }
        finally { process?.destroy() }
    }
    detectRunningSlot(property("ro.boot.slot_suffix"), property("ro.boot.slot"))
}
