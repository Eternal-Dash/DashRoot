package com.dashroot.ui

import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

internal enum class KsudPolicy { BUNDLED_ONLY, INSTALLED_THEN_BUNDLED, INSTALLED_ONLY }
internal enum class KsudSource { BUNDLED, INSTALLED }

internal data class InstalledNativeDirSnapshot(
    val packageName: String,
    val versionCode: Long,
    val signerSha256List: List<String>?,
    val nativeLibraryDir: File?,
)

internal data class LocatedKsud(
    val file: File,
    val source: KsudSource,
    val sha256: String,
    val managerPackage: String?,
    val managerVersionCode: Long?,
)

internal data class KsudRequest(
    val spec: ManagerSpec = ManagerCatalog.default,
    val policy: KsudPolicy = KsudPolicy.BUNDLED_ONLY,
    val bundledDir: File,
    val bundledFileName: String = "libksud.so",
    val installedSnapshot: InstalledNativeDirSnapshot? = null,
    val expectedElfMachine: Int = KsudLocator.ELF_MACHINE_AARCH64,
    /** 允许匹配 spec 下的 PR 变体或用户显式放行的非官方签名同包名实例（绝不跨管理器匹配）。 */
    val allowPrAndCustomSigner: Boolean = false,
)

internal sealed interface KsudResolution {
    data class Found(val located: LocatedKsud, val diagnostics: List<String> = emptyList()) : KsudResolution
    data class NotFound(val reasons: List<String>) : KsudResolution
}

internal fun interface KsudProbe {
    fun verify(candidate: File): Boolean
}

internal object KsudLocator {
    const val ELF_MACHINE_AARCH64 = 183
    private val KSUD_MARKER = "userspace/ksud/src".toByteArray(Charsets.US_ASCII)

    fun isValidElf64LittleEndian(file: File, expectedMachine: Int = ELF_MACHINE_AARCH64): Boolean = try {
        val header = ByteArray(20)
        DataInputStream(file.inputStream()).use { it.readFully(header) }
        val machine = (header[18].toInt() and 0xff) or ((header[19].toInt() and 0xff) shl 8)
        header[0] == 0x7f.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0x4c.toByte() && header[3] == 0x46.toByte() &&
            header[4] == 2.toByte() && header[5] == 1.toByte() && machine == expectedMachine
    } catch (_: Exception) {
        false
    }

    /** 流式检测二进制内是否带有 ksud 源码路径标记，用于在随机库名目录中精准识别真正的 ksud。 */
    fun containsKsudMarker(file: File): Boolean {
        return try {
            val needle = KSUD_MARKER
            val overlap = needle.size - 1
            val buffer = ByteArray(64 * 1024 + overlap)
            var carry = 0
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer, carry, buffer.size - carry)
                    if (read <= 0) return false
                    val total = carry + read
                    val limit = total - needle.size
                    var i = 0
                    while (i <= limit) {
                        var j = 0
                        while (j < needle.size && buffer[i + j] == needle[j]) j++
                        if (j == needle.size) return true
                        i++
                    }
                    carry = minOf(overlap, total)
                    if (carry > 0) {
                        System.arraycopy(buffer, total - carry, buffer, 0, carry)
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun locate(request: KsudRequest, probe: KsudProbe? = null): KsudResolution {
        val reasons = mutableListOf<String>()
        if (request.policy == KsudPolicy.INSTALLED_THEN_BUNDLED || request.policy == KsudPolicy.INSTALLED_ONLY) {
            try {
                locateInstalled(request, probe, reasons)?.let { return KsudResolution.Found(it, reasons) }
            } catch (failure: Exception) {
                reasons += "Installed ksud lookup failed (${failure.javaClass.simpleName})"
            }
        }
        if (request.policy == KsudPolicy.INSTALLED_ONLY) {
            return KsudResolution.NotFound(reasons)
        }

        val bundled = File(request.bundledDir, request.bundledFileName)
        try {
            if (bundled.isFile && bundled.canRead()) {
                return KsudResolution.Found(
                    LocatedKsud(bundled, KsudSource.BUNDLED, sha256(bundled), null, null),
                    reasons,
                )
            }
            reasons += "Bundled ksud is missing or unreadable (${bundled.absolutePath})"
        } catch (failure: Exception) {
            reasons += "Bundled ksud could not be read (${bundled.absolutePath}, ${failure.javaClass.simpleName})"
        }
        return KsudResolution.NotFound(reasons)
    }

    private fun locateInstalled(
        request: KsudRequest,
        probe: KsudProbe?,
        reasons: MutableList<String>,
    ): LocatedKsud? {
        val spec = request.spec
        val snapshot = request.installedSnapshot
        val signers = snapshot?.signerSha256List
        val dir = snapshot?.nativeLibraryDir
        val allowedPackages = if (request.allowPrAndCustomSigner) spec.candidatePackages else listOf(spec.officialPackage)
        val rejection = when {
            snapshot == null -> "Installed package snapshot unavailable for ${spec.officialPackage}"
            snapshot.packageName !in allowedPackages ->
                "Installed package mismatch (${snapshot.packageName}, expected ${allowedPackages.joinToString()})"
            !request.allowPrAndCustomSigner && signers.isNullOrEmpty() -> "Installed package signing certificate missing"
            !request.allowPrAndCustomSigner && signers!!.size != 1 -> "Installed package must have exactly one signing certificate"
            !request.allowPrAndCustomSigner && !signers!!.single().equals(spec.builtinSignerSha256, ignoreCase = true) ->
                "Installed package signing certificate mismatch"
            dir == null || !dir.isDirectory -> "Installed native library directory missing or invalid"
            else -> null
        }
        if (rejection != null) {
            reasons += rejection
            return null
        }

        val nativeDir = checkNotNull(dir).canonicalFile
        val rawCandidates = when (val naming = spec.cliNaming) {
            is CliNaming.Fixed -> {
                val fixed = listOf(File(nativeDir, naming.fileName))
                    .filter { isCandidate(it, nativeDir, request.expectedElfMachine) }
                if (fixed.isNotEmpty()) {
                    fixed
                } else {
                    // 高版本若变更标准文件名，回退扫描目录下全部 .so 并强制要求命中 userspace/ksud/src 指纹。
                    val children = nativeDir.listFiles().orEmpty()
                    children.asSequence()
                        .filter { it.name.endsWith(".so", ignoreCase = true) }
                        .filter { isCandidate(it, nativeDir, request.expectedElfMachine) }
                        .filter(::containsKsudMarker)
                        .sortedWith(compareByDescending<File> { it.length() }.thenBy { it.name })
                        .toList()
                }
            }
            is CliNaming.Randomized -> {
                val children = nativeDir.listFiles()
                if (children == null) {
                    reasons += "Installed native library directory could not be listed ($nativeDir)"
                    return null
                }
                val patternMatches = children.asSequence()
                    .filter { file ->
                        naming.pattern.matches(file.name) &&
                            naming.excludedNames.none { it.equals(file.name, ignoreCase = true) }
                    }
                    .filter { isCandidate(it, nativeDir, request.expectedElfMachine) }
                    .map { it to it.length() }
                    .filter { (_, size) -> size >= naming.minBytes }
                    .sortedWith(compareByDescending<Pair<File, Long>> { it.second }.thenBy { it.first.name })
                    .map { it.first }
                    .toList()
                val markedPattern = patternMatches.filter(::containsKsudMarker)
                if (markedPattern.isNotEmpty()) {
                    markedPattern
                } else {
                    // 即使存在无关的随机名库，也继续扫描非标准名称 .so 中带 userspace/ksud/src 指纹的真实 ksud。
                    val markedAny = children.asSequence()
                        .filter { file ->
                            file.name.endsWith(".so", ignoreCase = true) &&
                                naming.excludedNames.none { it.equals(file.name, ignoreCase = true) }
                        }
                        .filter { isCandidate(it, nativeDir, request.expectedElfMachine) }
                        .map { it to it.length() }
                        .filter { (_, size) -> size >= naming.minBytes }
                        .filter { (file, _) -> containsKsudMarker(file) }
                        .sortedWith(compareByDescending<Pair<File, Long>> { it.second }.thenBy { it.first.name })
                        .map { it.first }
                        .toList()
                    if (markedAny.isNotEmpty()) markedAny else patternMatches
                }
            }
        }
        if (rawCandidates.isEmpty()) {
            reasons += "No eligible installed ksud candidate in $nativeDir"
            return null
        }
        val candidates = rawCandidates
        if (probe == null && candidates.size > 1) {
            reasons += "Ambiguous installed ksud candidates (${candidates.joinToString { it.name }})"
            return null
        }
        val candidate = if (probe == null) candidates.single() else candidates.firstOrNull { file ->
            try {
                probe.verify(file)
            } catch (failure: Exception) {
                reasons += "Installed ksud probe failed for ${file.name} (${failure.javaClass.simpleName})"
                false
            }
        }
        if (candidate == null) {
            reasons += "Installed ksud probe rejected all candidates"
            return null
        }

        val installed = checkNotNull(snapshot)
        return LocatedKsud(candidate, KsudSource.INSTALLED, sha256(candidate), installed.packageName, installed.versionCode)
    }

    private fun isCandidate(file: File, dir: File, machine: Int): Boolean = try {
        file.parentFile == dir && !Files.isSymbolicLink(file.toPath()) &&
            file.canonicalFile.parentFile == dir && file.isFile && file.canRead() &&
            isValidElf64LittleEndian(file, machine)
    } catch (_: Exception) {
        false
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
