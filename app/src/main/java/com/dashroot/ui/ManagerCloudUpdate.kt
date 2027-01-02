package com.dashroot.ui

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class ReleaseRoute(val proxyHost: String?, val connectTimeoutMs: Int, val readTimeoutMs: Int) {
    val isOfficialDirect: Boolean get() = proxyHost == null
    fun urlFor(url: String): String = if (proxyHost == null) url else "https://$proxyHost/$url"
}

internal val METADATA_ROUTES = listOf(
    "gh-proxy.org",
    "gh.nxnow.top",
    "gh.catmak.name",
    "gh-proxy.com",
    null,
    "tvv.tw",
    "hk.gh-proxy.com",
).map { ReleaseRoute(it, 5_000, 8_000) }
internal val DOWNLOAD_ROUTES = listOf(
    "gh-proxy.org",
    "gh.nxnow.top",
    "fastgit.cc",
    "ghproxy.net",
    "ghproxy.vip",
    "tvv.tw",
    "gh.catmak.name",
    "gh-proxy.com",
    "edgeone.gh-proxy.com",
    "cdn.gh-proxy.com",
    "hk.gh-proxy.com",
    null,
).map { ReleaseRoute(it, 6_000, 15_000) }

internal object ReleaseUrlPolicy {
    private val downloadHosts = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com") +
        DOWNLOAD_ROUTES.mapNotNull { it.proxyHost }
    private val unsafePath = Regex("""\.\.|%(?:2e|2f|5c|25|00|0a|0d)""", RegexOption.IGNORE_CASE)

    private fun httpsUri(url: String): URI? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host ?: return null
        if (!uri.scheme.equals("https", true) || uri.rawUserInfo != null || uri.rawFragment != null ||
            uri.rawAuthority !in setOf(host, "$host:443") || unsafePath.containsMatchIn(uri.rawPath) ||
            uri.rawPath.split('/').any { it == "." }
        ) return null
        return uri
    }

    fun isTrustedReleaseAssetUrl(url: String, repository: String): Boolean {
        val uri = httpsUri(url) ?: return false
        val prefix = "/$repository/releases/download/"
        if (!uri.host.equals("github.com", true) || uri.rawQuery != null || !uri.rawPath.startsWith(prefix)) return false
        val parts = uri.rawPath.removePrefix(prefix).split('/')
        return parts.size == 2 && parts.all { it.isNotBlank() }
    }

    fun isTrustedRedirectUrl(url: String): Boolean = httpsUri(url)?.host?.lowercase() in downloadHosts

    fun redirect(current: URI, location: String, hop: Int, metadata: Boolean, route: ReleaseRoute): URI {
        require(hop < 5 && location.isNotBlank())
        // Check before resolution too: URI.resolve normalizes relative "../" segments.
        val reference = URI(location)
        require(!unsafePath.containsMatchIn(requireNotNull(reference.rawPath)))
        val next = requireNotNull(httpsUri(current.resolve(reference).toString()))
        if (metadata) {
            require(next.host.equals(route.proxyHost ?: "api.github.com", true))
        } else {
            require(isTrustedRedirectUrl(next.toString()))
        }
        return next
    }
}

internal data class ManagerReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val digest: String?,
) {
    val sha256Hex: String? get() = digest?.matchDigest()?.substringAfter(':')
}

private val digestPattern = Regex("sha256:[0-9a-f]{64}")
private fun String.matchDigest(): String? = lowercase().takeIf { it.matches(digestPattern) }
private const val MAX_JSON_BYTES = 2 * 1024 * 1024

internal data class ManagerRelease(
    val tagName: String,
    val name: String?,
    val htmlUrl: String?,
    val publishedAt: String?,
    val versionName: String,
    val versionCode: Long,
    val apkAsset: ManagerReleaseAsset,
    val lkmAssetsByKmi: Map<String, ManagerReleaseAsset>,
    val ksuinitAsset: ManagerReleaseAsset?,
    val body: String? = null,
)

internal data class ManagerReleaseHistoryItem(
    val tagName: String,
    val title: String,
    val versionName: String,
    val versionCode: Long?,
    val publishedAt: String?,
    val htmlUrl: String?,
    val body: String,
    val apkSizeBytes: Long?,
    val apkSha256Hex: String?,
    val prerelease: Boolean = false,
)

/** Small bounded JSON reader. Reject duplicate keys, malformed escapes and trailing input. */
private class ReleaseJsonReader(private val text: String) {
    private var pos = 0
    private val number = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    fun read(): Map<*, *> {
        require(text.length <= MAX_JSON_BYTES)
        val root = value(0)
        whitespace()
        require(root is Map<*, *> && pos == text.length)
        return root
    }

    fun readArray(): List<*> {
        require(text.length <= MAX_JSON_BYTES)
        val root = value(0)
        whitespace()
        require(root is List<*> && pos == text.length)
        return root
    }

    private fun whitespace() {
        while (pos < text.length && text[pos] in " \t\r\n") pos++
    }

    private fun take(char: Char): Boolean {
        whitespace()
        if (text.getOrNull(pos) != char) return false
        pos++
        return true
    }

    private fun value(depth: Int): Any? {
        require(depth <= 64)
        whitespace()
        return when (text.getOrNull(pos)) {
            '{' -> {
                pos++
                val obj = mutableMapOf<String, Any?>()
                if (!take('}')) {
                    do {
                        val key = string()
                        require(key !in obj && take(':'))
                        obj[key] = value(depth + 1)
                    } while (take(','))
                    require(take('}'))
                }
                obj
            }
            '[' -> {
                pos++
                val array = mutableListOf<Any?>()
                if (!take(']')) {
                    do {
                        array.add(value(depth + 1))
                    } while (take(','))
                    require(take(']'))
                }
                array
            }
            '"' -> string()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> {
                val token = requireNotNull(number.matchAt(text, pos)).value
                pos += token.length
                token.toLongOrNull() ?: token.toDouble()
            }
        }
    }

    private fun literal(token: String, result: Boolean?): Boolean? {
        require(text.startsWith(token, pos))
        pos += token.length
        return result
    }

    private fun string(): String {
        require(take('"'))
        val out = StringBuilder()
        while (pos < text.length) {
            when (val c = text[pos++]) {
                '"' -> return out.toString()
                '\\' -> {
                    require(pos < text.length)
                    out.append(when (val escaped = text[pos++]) {
                        '"', '\\', '/' -> escaped
                        'b' -> '\b'
                        'f' -> '\u000c'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            require(pos + 4 <= text.length)
                            val hex = text.substring(pos, pos + 4)
                            require(hex.all { it in "0123456789abcdefABCDEF" })
                            pos += 4
                            hex.toInt(16).toChar()
                        }
                        else -> throw IllegalArgumentException("Invalid JSON escape")
                    })
                }
                else -> {
                    require(c >= ' ')
                    out.append(c)
                }
            }
        }
        throw IllegalArgumentException("Unterminated JSON string")
    }
}

internal object ManagerReleaseParser {
    fun parseLatest(rawJson: String, spec: ManagerSpec): ManagerRelease {
        val config = requireNotNull(spec.updateSpec)
        require(spec.enabled && config.enabled)
        val json = ReleaseJsonReader(rawJson).read()
        for (flag in listOf("draft", "prerelease")) require(flag !in json || json[flag] == false)
        val tag = requireNotNull(json["tag_name"] as? String).also { require(it.isNotBlank()) }
        val assets = requireNotNull(json["assets"] as? List<*>)
        val names = mutableSetOf<String>()
        val modules = linkedMapOf<String, ManagerReleaseAsset>()
        var apk: ManagerReleaseAsset? = null
        var init: ManagerReleaseAsset? = null
        for (item in assets) {
            require(item is Map<*, *>)
            val name = requireNotNull(item["name"] as? String)
            val url = requireNotNull(item["browser_download_url"] as? String)
            val size = requireNotNull(item["size"] as? Long)
            require(names.add(name) && size >= 0 && ReleaseUrlPolicy.isTrustedReleaseAssetUrl(url, config.repository))
            require(URI(url).path == "/${config.repository}/releases/download/$tag/$name")
            val asset = ManagerReleaseAsset(name, url, size, (item["digest"] as? String)?.matchDigest())
            val module = config.lkmAssetPattern?.matchEntire(name)
            when {
                config.releaseApkPattern.matches(name) -> {
                    require(apk == null) { "Ambiguous release APK" }
                    apk = asset
                }
                module != null -> require(modules.put(module.groupValues[1], asset) == null)
                name == config.ksuinitAssetName -> init = asset
            }
        }
        val main = requireNotNull(apk) { "Missing release APK" }
        val match = requireNotNull(config.releaseApkPattern.matchEntire(main.name))
        val code = match.groupValues[2].toLong()
        require(code > 0)
        return ManagerRelease(
            tag, json["name"] as? String, json["html_url"] as? String, json["published_at"] as? String,
            match.groupValues[1], code, main, modules.toMap(), init,
            body = (json["body"] as? String)?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** 解析 GitHub `/releases?per_page=N` 历史发布时间轴列表（跳过 draft，宽容提取版本号与 APK 摘要）。 */
    fun parseHistory(rawJson: String, spec: ManagerSpec): List<ManagerReleaseHistoryItem> {
        val config = spec.updateSpec ?: return emptyList()
        if (!spec.enabled || !config.enabled) return emptyList()
        val arr = ReleaseJsonReader(rawJson).readArray()
        return arr.mapNotNull { entry ->
            val obj = entry as? Map<*, *> ?: return@mapNotNull null
            if (obj["draft"] == true) return@mapNotNull null
            val tag = (obj["tag_name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = (obj["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: tag
            val publishedAt = (obj["published_at"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val htmlUrl = (obj["html_url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            val body = (obj["body"] as? String)?.trim().orEmpty()
            val prerelease = obj["prerelease"] == true

            var matchedVerName: String? = null
            var matchedVerCode: Long? = null
            var apkSize: Long? = null
            var apkSha: String? = null
            val assets = obj["assets"] as? List<*>
            if (assets != null) {
                for (a in assets) {
                    val map = a as? Map<*, *> ?: continue
                    val name = map["name"] as? String ?: continue
                    val m = config.releaseApkPattern.matchEntire(name)
                    if (m != null) {
                        matchedVerName = m.groupValues.getOrNull(1)?.takeIf { it.isNotBlank() }
                        matchedVerCode = m.groupValues.getOrNull(2)?.toLongOrNull()
                        apkSize = (map["size"] as? Long)?.takeIf { it > 0L }
                        apkSha = (map["digest"] as? String)?.matchDigest()?.substringAfter(':')
                        break
                    }
                }
            }
            val cleanVer = matchedVerName ?: tag.trimStart('v', 'V')
            ManagerReleaseHistoryItem(
                tagName = tag,
                title = title,
                versionName = cleanVer,
                versionCode = matchedVerCode,
                publishedAt = publishedAt,
                htmlUrl = htmlUrl,
                body = body,
                apkSizeBytes = apkSize,
                apkSha256Hex = apkSha,
                prerelease = prerelease,
            )
        }
    }
}

internal enum class UpgradeVerdict {
    UP_TO_DATE, UPDATE_AVAILABLE, DOWNGRADE_BLOCKED, VERSION_CONFLICT, UNVERIFIED_ASSET,
}

internal object ManagerVersionComparator {
    private val versionPattern = Regex("""[vV]?\d+(?:\.\d+)*""")

    /** Release versions are dotted numeric components, optionally prefixed with v. */
    fun compareSemver(a: String, b: String): Int {
        fun parts(s: String): List<String> {
            val version = s.trim()
            require(versionPattern.matches(version))
            return version.trimStart('v', 'V').split('.').map { it.trimStart('0') }
        }
        val left = parts(a)
        val right = parts(b)
        for (index in 0 until maxOf(left.size, right.size)) {
            val x = left.getOrNull(index).orEmpty()
            val y = right.getOrNull(index).orEmpty()
            if (x.length != y.length) return x.length.compareTo(y.length)
            if (x != y) return x.compareTo(y).coerceIn(-1, 1)
        }
        return 0
    }

    fun evaluateUpgrade(
        remote: ManagerRelease,
        builtinCode: Long?,
        builtinVersion: String?,
        installedCode: Long?,
    ): UpgradeVerdict {
        val code = remote.versionCode
        val floor = listOfNotNull(builtinCode, installedCode).maxOrNull()
        val byName = builtinVersion?.takeIf { versionPattern.matches(it) }
            ?.let { compareSemver(remote.versionName, it) }
        return when {
            remote.apkAsset.sha256Hex == null || remote.apkAsset.sizeBytes <= 0 -> UpgradeVerdict.UNVERIFIED_ASSET
            floor != null && code < floor -> UpgradeVerdict.DOWNGRADE_BLOCKED
            versionPattern.matches(remote.tagName) && compareSemver(remote.tagName, remote.versionName) != 0 ->
                UpgradeVerdict.VERSION_CONFLICT
            builtinCode == null && byName == -1 -> UpgradeVerdict.DOWNGRADE_BLOCKED
            byName == -1 || (code == builtinCode && byName == 1) -> UpgradeVerdict.VERSION_CONFLICT
            code == floor || (floor == null && byName == 0) -> UpgradeVerdict.UP_TO_DATE
            else -> UpgradeVerdict.UPDATE_AVAILABLE
        }
    }
}

internal data class ReleaseCacheEntry(
    val rawJson: String,
    val release: ManagerRelease,
    val checkedAtMs: Long,
    val etag: String?,
)

internal data class ReleaseLookup(val entry: ReleaseCacheEntry?, val checkFailed: Boolean) {
    val staleCache: Boolean get() = checkFailed && entry != null
}

internal class ReleaseCachePolicy(private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val CACHE_TTL_MS = 6L * 60L * 60L * 1000L
    }

    fun read(
        spec: ManagerSpec,
        rawJson: String?,
        checkedAtMs: Long?,
        etag: String?,
        clear: () -> Unit,
    ): ReleaseCacheEntry? {
        if (rawJson != null && checkedAtMs != null && checkedAtMs in 0..clock()) {
            val release = runCatching { ManagerReleaseParser.parseLatest(rawJson, spec) }.getOrNull()
            if (release != null) return ReleaseCacheEntry(rawJson, release, checkedAtMs, etag)
        }
        if (rawJson != null || checkedAtMs != null || etag != null) clear()
        return null
    }

    fun isFresh(entry: ReleaseCacheEntry): Boolean = clock() - entry.checkedAtMs in 0 until CACHE_TTL_MS

    fun ifNoneMatch(route: ReleaseRoute, entry: ReleaseCacheEntry?): String? =
        entry?.etag?.takeIf {
            route.isOfficialDirect && clock() >= entry.checkedAtMs && it.isNotBlank() && '\r' !in it && '\n' !in it
        }

    suspend fun lookup(
        cached: ReleaseCacheEntry?,
        force: Boolean,
        previousCheckFailed: Boolean = false,
        fetch: (ReleaseRoute, String?) -> ReleaseCacheEntry,
    ): ReleaseLookup {
        if (!force && !previousCheckFailed && cached != null && isFresh(cached)) {
            return ReleaseLookup(cached, checkFailed = false)
        }
        return try {
            val entry = withFallback(METADATA_ROUTES) { route -> fetch(route, ifNoneMatch(route, cached)) }
            ReleaseLookup(entry, checkFailed = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ReleaseLookup(cached, checkFailed = true)
        }
    }

    fun onResponse(
        spec: ManagerSpec,
        route: ReleaseRoute,
        previous: ReleaseCacheEntry?,
        status: Int,
        body: String?,
        etag: String?,
    ): ReleaseCacheEntry {
        if (status == 304) {
            require(previous != null && ifNoneMatch(route, previous) != null && clock() >= previous.checkedAtMs)
            return previous.copy(checkedAtMs = clock())
        }
        require(status == 200 && body != null)
        val release = ManagerReleaseParser.parseLatest(body, spec)
        return ReleaseCacheEntry(body, release, clock(), etag.takeIf { route.isOfficialDirect })
    }
}

@Suppress("DEPRECATION")
private fun PackageInfo.actualVersionCode(): Long =
    if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

private object InstalledManagerReader {
    @Suppress("DEPRECATION")
    fun versionCode(context: Context, spec: ManagerSpec): Long? = try {
        context.packageManager.getPackageInfo(spec.officialPackage, 0).actualVersionCode()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}

internal object ApkIdentityVerifier {
    fun matches(
        spec: ManagerSpec,
        packageName: String,
        currentSigners: List<String>,
        actualVersionCode: Long,
        expectedVersionCode: Long?,
    ): Boolean = packageName == spec.officialPackage &&
        spec.updateSpec?.trustedSignerSha256?.contains(currentSigners.singleOrNull()) == true &&
        (expectedVersionCode == null || actualVersionCode == expectedVersionCode)

    @Suppress("DEPRECATION")
    fun verify(context: Context, apkFile: File, spec: ManagerSpec, expectedVersionCode: Long? = null): Boolean {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val info = context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags) ?: return false
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            val infoSigners = info.signingInfo ?: return false
            if (infoSigners.hasMultipleSigners()) return false
            infoSigners.apkContentsSigners
        } else info.signatures
        val signer = signatures?.singleOrNull() ?: return false
        val fingerprint = MessageDigest.getInstance("SHA-256").apply { update(signer.toByteArray()) }.finishHex()
        return matches(spec, info.packageName, listOf(fingerprint), info.actualVersionCode(), expectedVersionCode)
    }
}

internal data class ManagerUpdateState(
    val kind: ManagerKind,
    val latestRelease: ManagerRelease? = null,
    val verdict: UpgradeVerdict? = null,
    val checking: Boolean = false,
    val checkedAtMs: Long = 0,
    val staleCache: Boolean = false,
    val checkFailed: Boolean = false,
) {
    val hasCloudNewerThanBuiltin: Boolean
        get() = latestRelease != null && verdict != UpgradeVerdict.UNVERIFIED_ASSET &&
            verdict != UpgradeVerdict.VERSION_CONFLICT &&
            (ManagerCatalog.spec(kind).builtinVersionCode?.let { latestRelease.versionCode > it } ?: true)

    val autoFetchFailed: Boolean get() = checkFailed && latestRelease == null
}

internal data class VerifiedManagerBundle(
    val kind: ManagerKind,
    val release: ManagerRelease,
    val apkFile: File,
    val kmi: String?,
    val lkmFile: File?,
    val ksuinitFile: File?,
    val extractedKsudFile: File? = null,
    val extractedKsudSha256: String? = null,
)

private inline fun <T> request(
    route: ReleaseRoute,
    url: String,
    metadata: Boolean,
    etag: String? = null,
    consume: (HttpURLConnection) -> T,
): T {
    var uri = URI(route.urlFor(url))
    var hops = 0
    while (true) {
        val connection = uri.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = route.connectTimeoutMs
            connection.readTimeout = route.readTimeoutMs
            connection.setRequestProperty("User-Agent", "DashRoot")
            connection.setRequestProperty("Accept-Encoding", "identity")
            if (metadata && route.isOfficialDirect && etag != null) {
                connection.setRequestProperty("If-None-Match", etag)
            }
            when (connection.responseCode) {
                301, 302, 303, 307, 308 -> uri = ReleaseUrlPolicy.redirect(
                    uri, requireNotNull(connection.getHeaderField("Location")), hops++, metadata, route,
                )
                else -> {
                    require(connection.contentType?.contains("text/html", ignoreCase = true) != true)
                    return consume(connection)
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}

private fun InputStream.readMetadata(): String {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        require(output.size() + count <= MAX_JSON_BYTES)
        output.write(buffer, 0, count)
    }
    return output.toByteArray().decodeToString(throwOnInvalidSequence = true)
}

private suspend inline fun <T> withFallback(routes: List<ReleaseRoute>, fetch: (ReleaseRoute) -> T): T {
    var lastFailure: Exception? = null
    for (route in routes) {
        currentCoroutineContext().ensureActive()
        try {
            return fetch(route)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastFailure = e
        }
    }
    throw checkNotNull(lastFailure)
}

/** Names from the network never become local path components. */
internal object VerifiedAssetStore {
    fun key(text: String): String =
        MessageDigest.getInstance("SHA-256").apply { update(text.toByteArray()) }.finishHex().take(16)

    fun file(dir: File, asset: ManagerReleaseAsset): File {
        val suffix = when {
            asset.name.endsWith(".apk") -> ".apk"
            asset.name.endsWith(".ko") -> ".ko"
            else -> ".bin"
        }
        return File(dir, key(asset.name) + suffix)
    }

    fun valid(file: File, asset: ManagerReleaseAsset, identity: (File) -> Boolean): Boolean =
        asset.sizeBytes > 0 && asset.sha256Hex != null && file.isFile && file.length() == asset.sizeBytes &&
            sha256Of(file) == asset.sha256Hex && identity(file)

    fun moveVerified(source: File, target: File) {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    fun publish(target: File, writeAndVerify: (File) -> Unit) {
        val temp = File.createTempFile(".part-", ".${target.extension}", target.parentFile)
        try {
            writeAndVerify(temp)
            moveVerified(temp, target)
        } finally {
            temp.delete()
        }
    }

    fun save(
        input: InputStream,
        target: File,
        asset: ManagerReleaseAsset,
        identity: (File) -> Boolean,
        enforceMinSpeed: Boolean = false,
        progress: (Long) -> Unit,
    ) {
        val expected = requireNotNull(asset.sha256Hex)
        require(asset.sizeBytes > 0)
        publish(target) { temp ->
            val hash = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val startedNs = System.nanoTime()
            var windowStartNs = startedNs
            var windowBytes = 0L
            FileOutputStream(temp).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    windowBytes += count
                    require(total <= asset.sizeBytes)
                    out.write(buffer, 0, count)
                    hash.update(buffer, 0, count)
                    progress(total)
                    if (enforceMinSpeed) {
                        val nowNs = System.nanoTime()
                        val totalSec = (nowNs - startedNs) / 1_000_000_000.0
                        val windowSec = (nowNs - windowStartNs) / 1_000_000_000.0
                        // 单线路总时长超 65 秒或 8 秒预热后连续 4 秒窗口均速低于 24 KB/s，主动熔断切换下一镜像
                        if (totalSec > 65.0) {
                            throw java.io.IOException("Download exceeded per-route deadline (${totalSec.toInt()}s)")
                        }
                        if (totalSec >= 8.0 && windowSec >= 4.0) {
                            val bytesPerSec = windowBytes / windowSec
                            if (bytesPerSec < 24.0 * 1024.0) {
                                throw java.io.IOException("Download stalled (${(bytesPerSec / 1024.0).toInt()} KB/s)")
                            }
                            windowStartNs = nowNs
                            windowBytes = 0L
                        }
                    }
                }
                out.fd.sync()
            }
            require(total == asset.sizeBytes && hash.finishHex() == expected) { "Asset integrity failure" }
            require(identity(temp)) { "APK identity mismatch" }
        }
    }
}

/** Both download and lookup can unpack the same APK. Only call after verifying its assets and signer. */
internal object CloudKsudStore {
    @Synchronized
    fun attach(bundle: VerifiedManagerBundle, reuseExisting: Boolean): VerifiedManagerBundle {
        val spec = ManagerCatalog.spec(bundle.kind)
        val dir = File(bundle.apkFile.parentFile, "extracted")
        require(!Files.isSymbolicLink(dir.toPath()))
        val target = File(dir, "cloud-ksud-${spec.id}-${bundle.release.versionCode}")
        val receipt = File(dir, "${target.name}.sha256")
        val apkHash = requireNotNull(bundle.release.apkAsset.sha256Hex)
        if (reuseExisting && target.isFile && !Files.isSymbolicLink(target.toPath()) &&
            KsudLocator.isValidElf64LittleEndian(target) && receipt.isFile && !Files.isSymbolicLink(receipt.toPath())
        ) {
            val hash = sha256Of(target)
            val expected = "$apkHash:$hash"
            if (receipt.length() == expected.length.toLong() && receipt.readText() == expected) {
                setPermissions(target)
                return bundle.copy(extractedKsudFile = target, extractedKsudSha256 = hash)
            }
        }

        val extracted = KsuPackageExtractor.extractFromApk(bundle.apkFile, dir, spec.cliNaming)
        val source = extracted.ksudFile ?: return bundle.copy(extractedKsudFile = null, extractedKsudSha256 = null)
        try {
            require(KsudLocator.isValidElf64LittleEndian(source)) { "Invalid cloud ksud ELF" }
            setPermissions(source)
            VerifiedAssetStore.moveVerified(source, target)
        } finally {
            source.delete()
        }
        VerifiedAssetStore.publish(receipt) { it.writeText("$apkHash:${extracted.ksudSha256}") }
        return bundle.copy(extractedKsudFile = target, extractedKsudSha256 = extracted.ksudSha256)
    }

    private fun setPermissions(file: File) {
        check(file.setReadable(true, false) || file.canRead())
        check(file.setExecutable(true, false) || file.canExecute())
    }
}

internal object ManagerUpdateRepository {
    private class Slot(kind: ManagerKind) {
        val mutex = Mutex()
        val state = MutableStateFlow(ManagerUpdateState(kind))
        val observable = state.asStateFlow()
    }

    private val slots = ManagerKind.entries.associateWith { Slot(it) }
    private val policy = ReleaseCachePolicy()

    fun observe(kind: ManagerKind): StateFlow<ManagerUpdateState> = slots.getValue(kind).observable

    private fun verdict(context: Context, spec: ManagerSpec, release: ManagerRelease): UpgradeVerdict {
        val installed = InstalledManagerReader.versionCode(context, spec)
        return ManagerVersionComparator.evaluateUpgrade(release, spec.builtinVersionCode, spec.builtinVersionName, installed)
    }

    suspend fun checkLatest(context: Context, kind: ManagerKind, force: Boolean = false): ManagerUpdateState =
        withContext(Dispatchers.IO) {
            val slot = slots.getValue(kind)
            slot.mutex.withLock {
                refresh(context, ManagerCatalog.spec(kind), slot, force)
                slot.state.value
            }
        }

    // Caller holds this manager's mutex. Download can check on demand without recursive locking.
    private suspend fun refresh(
        context: Context,
        spec: ManagerSpec,
        slot: Slot,
        force: Boolean,
    ): ReleaseCacheEntry? {
        val config = spec.updateSpec?.takeIf { spec.enabled && it.enabled } ?: return null
        val previousState = slot.state.value
        slot.state.value = previousState.copy(checking = true)
        try {
            // Local cache errors must not short-circuit the metadata routes.
            val prefs = runCatching {
                context.getSharedPreferences("manager_update_${spec.id}", Context.MODE_PRIVATE)
            }.getOrNull()
            val values = runCatching { prefs?.all }.getOrNull().orEmpty()
            val cached = runCatching {
                fun clear() {
                    prefs?.edit()?.run { remove("latest_json").remove("etag").remove("checked_at_ms").apply() }
                }
                val raw = values["latest_json"]
                val checkedAt = values["checked_at_ms"]
                val etag = values["etag"]
                if (raw is String && checkedAt is Long && (etag == null || etag is String)) {
                    policy.read(spec, raw, checkedAt, etag as? String, ::clear)
                } else {
                    if (values.isNotEmpty()) clear()
                    null
                }
            }.getOrNull()
            val url = "https://api.github.com/repos/${config.repository}/releases/latest"
            val retry = previousState.checkFailed || values["check_failed"] == true
            val lookup = policy.lookup(cached, force, previousCheckFailed = retry) { route, etag ->
                request(route, url, metadata = true, etag = etag) { connection ->
                    val status = connection.responseCode
                    val body = if (status == 200) connection.inputStream.use { it.readMetadata() } else null
                    policy.onResponse(spec, route, cached, status, body, connection.getHeaderField("ETag"))
                }
            }
            val entry = lookup.entry
            if (prefs != null && entry != null) {
                runCatching {
                    if (lookup.checkFailed) {
                        prefs.edit().putBoolean("check_failed", true).apply()
                    } else if (entry !== cached) {
                        prefs.edit().putString("latest_json", entry.rawJson).putString("etag", entry.etag)
                            .putLong("checked_at_ms", entry.checkedAtMs).remove("check_failed").apply()
                    }
                }
            }
            slot.state.value = ManagerUpdateState(
                spec.kind, entry?.release, entry?.let { runCatching { verdict(context, spec, it.release) }.getOrNull() },
                checkedAtMs = entry?.checkedAtMs ?: 0, staleCache = lookup.staleCache, checkFailed = lookup.checkFailed,
            )
            return entry
        } catch (e: CancellationException) {
            slot.state.value = previousState
            throw e
        }
    }

    private fun root(context: Context, spec: ManagerSpec) = File(context.filesDir, "manager_verified/${spec.id}")

    /** 仅供诊断，不代表已验真。损坏或缺少收据的 APK 也应显示实际摘要。 */
    fun apkForInspection(context: Context, spec: ManagerSpec, release: ManagerRelease): File =
        VerifiedAssetStore.file(File(root(context, spec), VerifiedAssetStore.key(release.tagName)), release.apkAsset)

    private fun bundle(spec: ManagerSpec, release: ManagerRelease, dir: File, kmi: String?): VerifiedManagerBundle {
        val config = spec.updateSpec
        val module = kmi?.let { release.lkmAssetsByKmi[it] }
        val init = release.ksuinitAsset
        val needsInit = config?.ksuinitAssetName != null
        val paired = module != null && (!needsInit || init != null)
        return VerifiedManagerBundle(
            spec.kind,
            release,
            VerifiedAssetStore.file(dir, release.apkAsset),
            kmi.takeIf { paired },
            module?.takeIf { paired }?.let { VerifiedAssetStore.file(dir, it) },
            init?.takeIf { paired && needsInit }?.let { VerifiedAssetStore.file(dir, it) },
        )
    }

    private fun VerifiedManagerBundle.files(): List<Pair<ManagerReleaseAsset, File>> = buildList {
        add(release.apkAsset to apkFile)
        if (kmi != null) {
            lkmFile?.let { f -> add(release.lkmAssetsByKmi.getValue(kmi) to f) }
            ksuinitFile?.let { f -> add(requireNotNull(release.ksuinitAsset) to f) }
        }
    }

    suspend fun downloadVerifiedBundle(
        context: Context,
        kind: ManagerKind,
        targetKmi: String? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> },
    ): Result<VerifiedManagerBundle> = withContext(Dispatchers.IO) {
        val spec = ManagerCatalog.spec(kind)
        val slot = slots.getValue(kind)
        slot.mutex.withLock {
            try {
                val entry = checkNotNull(refresh(context, spec, slot, force = false)) { "Release unavailable" }
                val release = entry.release
                val verdict = slot.state.value.verdict
                check(verdict == UpgradeVerdict.UPDATE_AVAILABLE || verdict == UpgradeVerdict.UP_TO_DATE) {
                    "Release blocked: $verdict"
                }
                val dir = File(root(context, spec), VerifiedAssetStore.key(release.tagName))
                check(dir.isDirectory || dir.mkdirs())
                val result = bundle(spec, release, dir, KsuPackageExtractor.normalizeKmi(targetKmi))
                val files = result.files()
                val repo = requireNotNull(spec.updateSpec).repository
                for ((asset, _) in files) {
                    require(asset.sha256Hex != null && asset.sizeBytes > 0)
                    require(ReleaseUrlPolicy.isTrustedReleaseAssetUrl(asset.downloadUrl, repo))
                }
                files.forEachIndexed { index, (asset, target) ->
                    val identity = { file: File ->
                        target != result.apkFile || ApkIdentityVerifier.verify(context, file, spec, release.versionCode)
                    }
                    if (!VerifiedAssetStore.valid(target, asset, identity)) {
                        withFallback(DOWNLOAD_ROUTES) { route ->
                            request(route, asset.downloadUrl, metadata = false) { connection ->
                                check(connection.responseCode == 200)
                                val job = currentCoroutineContext()
                                connection.inputStream.use { input ->
                                    VerifiedAssetStore.save(
                                        input = input,
                                        target = target,
                                        asset = asset,
                                        identity = identity,
                                        progress = { bytes ->
                                            job.ensureActive()
                                            onProgress((index + bytes.toFloat() / asset.sizeBytes) / files.size, asset.name)
                                        },
                                        enforceMinSpeed = !route.isOfficialDirect,
                                    )
                                }
                            }
                        }
                    }
                    onProgress((index + 1f) / files.size, asset.name)
                }
                val verified = CloudKsudStore.attach(result, reuseExisting = false)
                // Publish a separate receipt last. Renewing or evicting the latest cache cannot orphan a bundle.
                VerifiedAssetStore.publish(File(dir, "bundle.meta")) { temp ->
                    FileOutputStream(temp).use { out ->
                        out.write("${result.kmi.orEmpty()}\n".toByteArray())
                        out.write(entry.rawJson.toByteArray())
                        out.fd.sync()
                    }
                }
                Result.success(verified)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private data class HistoryCache(
        val items: List<ManagerReleaseHistoryItem>,
        val fetchedAtMs: Long,
    )

    private val historyCache = java.util.concurrent.ConcurrentHashMap<ManagerKind, HistoryCache>()

    /** 获取指定管理器的官方历史 Release 列表（复用镜像链回退，内存缓存 15 分钟）。 */
    suspend fun fetchReleaseHistory(
        context: Context,
        kind: ManagerKind,
        force: Boolean = false,
    ): Result<List<ManagerReleaseHistoryItem>> = withContext(Dispatchers.IO) {
        val spec = ManagerCatalog.spec(kind)
        val config = spec.updateSpec
        if (!spec.enabled || config == null || !config.enabled) {
            return@withContext Result.failure(IllegalStateException("当前方案暂未接入云端发布记录"))
        }
        val now = System.currentTimeMillis()
        val cached = historyCache[kind]
        if (!force && cached != null && now - cached.fetchedAtMs in 0L..(15L * 60L * 1000L)) {
            return@withContext Result.success(cached.items)
        }
        val url = "https://api.github.com/repos/${config.repository}/releases?per_page=15"
        try {
            val items = withFallback(METADATA_ROUTES) { route ->
                request(route, url, metadata = true) { connection ->
                    check(connection.responseCode == 200) { "HTTP ${connection.responseCode}" }
                    val raw = connection.inputStream.use { it.readMetadata() }
                    ManagerReleaseParser.parseHistory(raw, spec)
                }
            }
            historyCache[kind] = HistoryCache(items, now)
            Result.success(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (cached != null) Result.success(cached.items) else Result.failure(e)
        }
    }

    /** Blocking disk and package-manager reads. Call from an IO dispatcher. */
    fun findVerifiedBundle(
        context: Context,
        kind: ManagerKind,
        expectedVersionCode: Long? = null,
    ): VerifiedManagerBundle? {
        val spec = ManagerCatalog.spec(kind)
        if (!spec.enabled || spec.updateSpec?.enabled != true) return null
        return root(context, spec).listFiles().orEmpty().mapNotNull { dir ->
            runCatching {
                val receipt = File(dir, "bundle.meta")
                require(receipt.length() in 1L..(MAX_JSON_BYTES + 256L))
                val raw = receipt.readText()
                val kmi = raw.substringBefore('\n').ifEmpty { null }
                val release = ManagerReleaseParser.parseLatest(raw.substringAfter('\n'), spec)
                require(dir.name == VerifiedAssetStore.key(release.tagName))
                require(expectedVersionCode == null || expectedVersionCode == release.versionCode)
                bundle(spec, release, dir, kmi).also { require(it.kmi == kmi) }
            }.getOrNull()
        }.sortedByDescending { it.release.versionCode }.firstNotNullOfOrNull { candidate ->
            runCatching {
                val valid = candidate.files().all { (asset, file) ->
                    VerifiedAssetStore.valid(file, asset) {
                        file != candidate.apkFile || ApkIdentityVerifier.verify(context, it, spec, candidate.release.versionCode)
                    }
                }
                if (valid) CloudKsudStore.attach(candidate, reuseExisting = true) else null
            }.getOrNull()
        }
    }
}
