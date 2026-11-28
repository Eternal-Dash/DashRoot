package com.dashroot.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/** Root is supplied by the user's manager. This adapter only reads fixed partition names. */
internal class RootPartitionSource : PartitionSource {
    override suspend fun currentSlot(): BootSlot? = readRunningSlot().slot

    override suspend fun size(name: String): Long =
        sizeOrNull(name) ?: throw IllegalStateException("无法读取 $name 的大小")

    /** by-name 下没有这个节点 = 本机没有该分区，返回 null；有节点但读不出来仍然算错误。 */
    override suspend fun sizeOrNull(name: String): Long? {
        val path = node(name)
        val output = ByteArrayOutputStream()
        pipe("if [ -e $path ]; then blockdev --getsize64 $path; else echo MISSING; fi", output, 10_000, 4096)
        val text = output.toString("UTF-8").trim()
        if (text == "MISSING") return null
        return text.toLongOrNull() ?: throw IllegalStateException("无法读取 $name 的大小")
    }

    override suspend fun copy(name: String, output: OutputStream) {
        pipe("exec cat ${node(name)}", output, 120_000, 2L * 1024 * 1024 * 1024)
    }

    private fun node(name: String): String {
        require(name in BootSlot.entries.flatMap(::selectedPartitionNames))
        return "/dev/block/by-name/$name"
    }

    private suspend fun pipe(command: String, output: OutputStream, timeout: Long, limit: Long) = withContext(Dispatchers.IO) {
        val process = ProcessBuilder("su", "-c", command).start()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout)
        val buffer = ByteArray(1024 * 1024)
        val errors = ByteArrayOutputStream()
        var copied = 0L
        try {
            while (true) {
                // Drain stdout and stderr together so neither pipe can stall the child.
                val available = process.inputStream.available()
                if (available > 0) {
                    val count = process.inputStream.read(buffer, 0, minOf(buffer.size, available))
                    if (count > 0) {
                        copied += count
                        check(copied <= limit) { "读取长度超过预期上限" }
                        output.write(buffer, 0, count)
                    }
                }
                val errorAvailable = process.errorStream.available()
                if (errorAvailable > 0) {
                    val count = process.errorStream.read(buffer, 0, minOf(buffer.size, errorAvailable))
                    if (count > 0 && errors.size() < 4096) errors.write(buffer, 0, minOf(count, 4096 - errors.size()))
                }
                if (!process.isAlive && process.inputStream.available() == 0 && process.errorStream.available() == 0) break
                check(System.nanoTime() < deadline) { "Root 读取超时，请检查授权后重试" }
                delay(if (available > 0) 1 else 15)
            }
            check(process.exitValue() == 0) { "Root 读取失败：${errors.toString("UTF-8").trim().take(200)}" }
        } finally {
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            runCatching { process.outputStream.close() }
        }
    }
}
