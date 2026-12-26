package com.dashroot.ui

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream

internal fun MessageDigest.finishHex(): String = digest().joinToString("") { "%02x".format(it) }

internal data class ExtractedManagerPackage(
    val apkFile: File,
    val ksudFile: File?,
    val ksudSha256: String,
    val ksuinitFile: File?,
    val lkmFilesByKmi: Map<String, File>,
)

internal object KsuPackageExtractor {
    private const val BLOCK = 256 * 1024
    private const val CARRY = 64
    private const val SCAN_LIMIT = 48 * 1024 * 1024
    private const val ENTRY_LIMIT = 64L * 1024 * 1024
    private const val TOTAL_LIMIT = 256L * 1024 * 1024
    private val kmi = Regex("""android\d{1,3}-\d{1,3}\.\d{1,3}(?!\d)""", RegexOption.IGNORE_CASE)
    private val release = Regex(
        """(?<![\d.])(\d{1,3}\.\d{1,3})(?:\.\d{1,6})?[-_](android\d{1,3})(?!\d)""",
        RegexOption.IGNORE_CASE,
    )
    private val safeName = Regex("""[A-Za-z0-9_][A-Za-z0-9._-]*""")
    private val elf = byteArrayOf(0x7f, 0x45, 0x4c, 0x46)

    fun normalizeKmi(raw: String?): String? {
        val text = raw ?: return null
        kmi.find(text)?.let { return it.value.lowercase() }
        val match = release.find(text) ?: return null
        return "${match.groupValues[2].lowercase()}-${match.groupValues[1]}"
    }

    fun detectKmiFromBootImage(bootImg: File): String? {
        if (!bootImg.isFile) return null
        val buffer = ByteArray(BLOCK + CARRY)
        var carry = 0
        var remaining = minOf(bootImg.length(), SCAN_LIMIT.toLong()).toInt()
        bootImg.inputStream().use { input ->
            while (remaining > 0) {
                val count = input.read(buffer, carry, minOf(BLOCK, remaining))
                if (count < 0) break
                remaining -= count
                val end = carry + count
                val window = String(buffer, 0, end, Charsets.ISO_8859_1)
                // A digit at the right edge may be the first digit of a longer version.
                if (window.contains("android", ignoreCase = true)) {
                    val complete = if (remaining == 0) window else window.trimEnd { it in '0'..'9' }
                    normalizeKmi(complete)?.let { return it }
                }
                carry = minOf(CARRY, end)
                buffer.copyInto(buffer, 0, end - carry, end)
            }
        }
        return null
    }

    private fun CliNaming.accepts(name: String): Boolean = when (this) {
        is CliNaming.Fixed -> name == fileName
        is CliNaming.Randomized -> pattern.matches(name) && excludedNames.none { it.equals(name, true) }
    }

    fun extractFromApk(
        apkFile: File,
        destDir: File,
        cliNaming: CliNaming = CliNaming.Fixed("libksud.so"),
    ): ExtractedManagerPackage {
        require(apkFile.isFile && apkFile.length() > 0)
        require(destDir.isDirectory || destDir.mkdirs())
        val source = apkFile.canonicalFile
        val root = destDir.canonicalFile
        val staged = mutableMapOf<File, File>()
        val modules = linkedMapOf<String, File>()
        var cli: File? = null
        var cliHash = ""
        var init: File? = null
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        var entries = 0
        try {
            ZipInputStream(apkFile.inputStream().buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = entry.name
                    require(++entries <= 100_000 && entry.size <= ENTRY_LIMIT)
                    require(".." !in path && !path.startsWith('/') && '\\' !in path && ':' !in path && '\u0000' !in path)
                    val name = path.substringAfterLast('/')
                    val isCli = path == "lib/arm64-v8a/$name" && cliNaming.accepts(name)
                    val isInit = path == "assets/ksuinit"
                    val module = if (path == "assets/$name" && name.endsWith(".ko")) normalizeKmi(name) else null
                    val selected = !entry.isDirectory && (isCli || isInit || module != null)
                    val target = File(root, name)
                    val temp = if (selected) {
                        require(safeName.matches(name) && target.canonicalFile == target && target != source)
                        require(target !in staged) { "Duplicate ZIP output" }
                        File.createTempFile(".extract-", ".tmp", root).also { staged[target] = it }
                    } else null

                    // Drain even ignored entries here. nextEntry() would inflate them without a bound.
                    val digest = if (isCli) MessageDigest.getInstance("SHA-256") else null
                    val header = ByteArray(elf.size)
                    var size = 0L
                    temp?.outputStream().use { output ->
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            if (isCli && size < header.size) {
                                buffer.copyInto(header, size.toInt(), 0, minOf(count, header.size - size.toInt()))
                            }
                            size += count
                            total += count
                            require(size <= ENTRY_LIMIT && total <= TOTAL_LIMIT) { "ZIP size limit exceeded" }
                            output?.write(buffer, 0, count)
                            digest?.update(buffer, 0, count)
                        }
                        output?.fd?.sync()
                    }
                    if (temp == null) continue
                    when {
                        isCli -> {
                            val minimum = (cliNaming as? CliNaming.Randomized)?.minBytes ?: 0L
                            if (size < minimum || !header.contentEquals(elf)) {
                                require(cliNaming is CliNaming.Randomized) { "Invalid CLI ELF" }
                                check(temp.delete())
                                staged.remove(target)
                                continue
                            }
                            require(cli == null) { "Ambiguous CLI candidates" }
                            cli = target
                            cliHash = checkNotNull(digest).finishHex()
                        }
                        isInit -> init = target
                        module != null -> require(modules.put(module, target) == null) { "Duplicate KMI" }
                    }
                }
            }
            require(entries > 0) { "Empty or invalid APK" }
            for ((target, temp) in staged) check(temp.renameTo(target)) { "Cannot publish ${target.name}" }
            return ExtractedManagerPackage(apkFile, cli, cliHash, init, modules.toMap())
        } finally {
            staged.values.forEach { it.delete() }
        }
    }

    /**
     * 部分管理器（如 BakaSU）将全套 `<kmi>_kernelsu.ko` 以 ZIP 尾部归档形式封装在 `libksud.so` 末尾。
     * 此方法安全只读解析尾部 ZIP，按 KMI 提取对应 `.ko`（供 W^X 宿主代理修补或校验使用）。
     */
    fun extractRepackedLkmFromKsud(ksudFile: File, targetKmi: String, destDir: File): File? {
        val normKmi = normalizeKmi(targetKmi) ?: return null
        if (!ksudFile.isFile || ksudFile.length() <= 0L) return null
        if (!destDir.isDirectory && !destDir.mkdirs()) return null
        val root = destDir.canonicalFile
        return runCatching {
            java.util.zip.ZipFile(ksudFile).use { zf ->
                val entries = zf.entries()
                var matched: java.util.zip.ZipEntry? = null
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    val name = entry.name.substringAfterLast('/')
                    if (name.endsWith("_kernelsu.ko", ignoreCase = true) && normalizeKmi(name) == normKmi) {
                        matched = entry
                        break
                    }
                }
                val hit = matched ?: return@runCatching null
                val outName = "${normKmi}_repacked_kernelsu.ko"
                val outFile = File(root, outName)
                require(outFile.canonicalFile == outFile)
                val tmp = File.createTempFile(".repack-lkm-", ".tmp", root)
                try {
                    var total = 0L
                    zf.getInputStream(hit).use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                require(total <= ENTRY_LIMIT)
                                out.write(buf, 0, n)
                            }
                            out.fd.sync()
                        }
                    }
                    require(total > 0L)
                    if (outFile.exists()) outFile.delete()
                    check(tmp.renameTo(outFile))
                    outFile
                } finally {
                    tmp.delete()
                }
            }
        }.getOrNull()
    }
}
