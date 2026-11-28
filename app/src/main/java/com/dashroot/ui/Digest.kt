package com.dashroot.ui

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** 统一的文件摘要口径：小写十六进制 sha256。 */
internal fun sha256Of(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input: InputStream ->
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            md.update(buffer, 0, read)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}
