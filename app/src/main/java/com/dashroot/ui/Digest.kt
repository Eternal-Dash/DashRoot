package com.dashroot.ui

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** 统一的文件摘要口径：小写十六进制 sha256。 */
internal fun sha256Of(file: File): String = file.inputStream().use { sha256Of(it) }

/** 流的生命周期由调用方管理，适用于 APK 资产和文件。 */
internal fun sha256Of(input: InputStream): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(1 shl 20)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        md.update(buffer, 0, read)
    }
    return md.finishHex()
}
