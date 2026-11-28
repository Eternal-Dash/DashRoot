package com.dashroot.ui

import java.io.Closeable
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

/** Shared storage lacks flock on this tablet. Use a stable directory on the local filesystem. */
internal suspend fun acquireExportLock(): Closeable {
    val command = """
        d=/data/local/tmp/dashroot-factory.lock
        umask 077
        mkdir -p "${'$'}d" && [ ! -L "${'$'}d" ] || exit 1
        exec 9<"${'$'}d" || exit 1
        /system/bin/toybox flock -n 0 <&9 || exit 1
        echo locked
        read -r ignored
    """.trimIndent()
    val child = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
    try {
        withTimeout(15_000) {
            while (child.isAlive && child.inputStream.available() == 0) delay(25)
            check(child.inputStream.bufferedReader().readLine() == "locked") {
                "工作区正被使用，或未获授权锁定导出目录"
            }
        }
    } catch (failure: Throwable) {
        child.outputStream.close()
        child.destroy()
        throw failure
    }
    return Closeable {
        try { child.outputStream.close() } finally {
            if (!child.waitFor(2, TimeUnit.SECONDS)) child.destroyForcibly()
        }
    }
}
