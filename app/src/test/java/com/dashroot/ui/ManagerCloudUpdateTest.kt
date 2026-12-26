package com.dashroot.ui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ManagerCloudUpdateTest {
    @get:Rule val temp = TemporaryFolder()
    private val spec = ManagerCatalog.KERNELSU
    private val repo = "tiann/KernelSU"
    private val prefix = "https://github.com/$repo/releases/download/v3.4.0"
    private val apk = "KernelSU_v3.4.0_33000-release.apk"
    private val module = "lkm-aarch64-android15-6.6_kernelsu.ko"
    private val hash = "a1".repeat(32)
    private val official = METADATA_ROUTES.single { it.isOfficialDirect }
    private val proxy = METADATA_ROUTES.first()

    private fun asset(name: String, digest: String? = "sha256:$hash", url: String = "$prefix/$name"): String {
        val field = digest?.let { ""","digest":"$it"""" }.orEmpty()
        return """{"name":"$name","browser_download_url":"$url","size":1234$field}"""
    }

    private fun json(vararg assets: String): String = """
        {
          "tag_name":"v3.4.0","name":"K\u0053U \"stable\"","draft":false,"prerelease":false,
          "html_url":"https://github.com/$repo/releases/tag/v3.4.0","published_at":"2026-01-01T00:00:00Z",
          "body":"## What's Changed\n- Fix kernel hook\n- Improve compatibility",
          "unknown":{"nested":[false,true,null,-2.3e+4,{},[]]},
          "assets":[${assets.joinToString(",")}]
        }
    """.trimIndent()

    private val raw = json(asset(apk))
    private fun parse(s: String = raw) = ManagerReleaseParser.parseLatest(s, spec)

    @Test fun parsesStableReleaseAndIndexesOnlyExactAssetNames() {
        val release = parse(json(
            asset("README.md"), asset("ksuinit-aarch64"), asset(module),
            asset("KernelSU_v3.4.0_33000-debug.apk"), asset(apk, "SHA256:${hash.uppercase()}"),
        ))
        assertEquals("v3.4.0", release.tagName)
        assertEquals("KSU \"stable\"", release.name)
        assertEquals("https://github.com/$repo/releases/tag/v3.4.0", release.htmlUrl)
        assertEquals("2026-01-01T00:00:00Z", release.publishedAt)
        assertEquals("## What's Changed\n- Fix kernel hook\n- Improve compatibility", release.body)
        assertEquals("3.4.0", release.versionName)
        assertEquals(33000L, release.versionCode)
        assertEquals(apk, release.apkAsset.name)
        assertEquals("$prefix/$apk", release.apkAsset.downloadUrl)
        assertEquals(1234L, release.apkAsset.sizeBytes)
        assertEquals("sha256:$hash", release.apkAsset.digest)
        assertEquals(hash, release.apkAsset.sha256Hex)
        assertEquals(setOf("android15-6.6"), release.lkmAssetsByKmi.keys)
        assertEquals(module, release.lkmAssetsByKmi["android15-6.6"]?.name)
        assertEquals("ksuinit-aarch64", release.ksuinitAsset?.name)
        assertNull(parse().ksuinitAsset)
        // SukiSU Nova 现已接入官方云端仓库，用 KernelSU 的仓库 JSON 解析应因 URL/文件名不匹配被拒绝
        assertThrows(IllegalArgumentException::class.java) {
            ManagerReleaseParser.parseLatest(raw, ManagerCatalog.SUKISU_NOVA)
        }
    }

    @Test fun missingOrMalformedDigestIsNeverVerified() {
        for (digest in listOf(null, "", hash, "sha1:$hash", "sha256:${hash.drop(1)}", "sha256:${hash}0",
            "sha256:${"z".repeat(64)}", "sha256:$hash ")) {
            val release = parse(json(asset(apk, digest)))
            assertNull(release.apkAsset.digest)
            assertEquals(UpgradeVerdict.UNVERIFIED_ASSET, evaluate(release))
        }
        assertNull(parse(raw.replace("\"sha256:$hash\"", "null")).apkAsset.sha256Hex)
    }

    @Test fun rejectsMalformedUnstableAmbiguousAndUntrustedReleases() {
        for (input in listOf(
            "<html>blocked</html>", "[]", "null", raw.dropLast(1), "$raw true",
            raw.replace("\"draft\":false", "\"draft\":true"),
            raw.replace("\"prerelease\":false", "\"prerelease\":true"),
            raw.replace("\"draft\":false", "\"draft\":false,\"draft\":true"),
            raw.replace("1234", "01"), raw.replace("1234", "1234.0"),
            raw.replace("\\u0053", "\\u0zz0"), raw.replace("stable", "bad\ntext"),
            json(asset("KernelSU_latest-release.apk")), json(asset(apk), asset(apk)),
            json(asset(apk), asset("KernelSU_v3.4.0_33001-release.apk")),
            json(asset(apk), asset("ignored.txt", url = "https://evil.example/ignored.txt")),
            json(asset(apk, url = "$prefix/other.apk")), json(asset(apk, url = "$prefix/$apk".replace("v3.4.0/", "old/"))),
        )) assertThrows(IllegalArgumentException::class.java) { parse(input) }
    }

    @Test fun assetUrlChecksAuthorityRepositoryAndExactPathShape() {
        val good = "$prefix/$apk"
        assertTrue(ReleaseUrlPolicy.isTrustedReleaseAssetUrl(good, repo))
        assertTrue(ReleaseUrlPolicy.isTrustedReleaseAssetUrl(good.replace(".com/", ".com:443/"), repo))
        for (bad in listOf(
            good.replace("https:", "http:"), good.replace("github.com", "user@github.com"),
            good.replace(".com/", ".com:8443/"), good.replace(".com/", ".com.evil/"),
            good.replace(repo, "other/KernelSU"), good.replace(repo, "tiann/KernelSU2"),
            "$good?next=x", "$good#x", "$prefix/", "$prefix/a/b", "$prefix/../x", "$prefix/.",
            "$prefix/%2E%2e", "$prefix/a%2fb", "$prefix/a%5Cb", "$prefix/%252e", "not a URL",
        )) assertFalse(bad, ReleaseUrlPolicy.isTrustedReleaseAssetUrl(bad, repo))
    }

    @Test fun everyRedirectIsBoundedAndMetadataCannotLeakEtag() {
        val origin = URI("$prefix/$apk")
        val signed = "https://release-assets.githubusercontent.com/path?sig=a%2Fb"
        for (url in listOf(signed, "https://objects.githubusercontent.com/a", "$prefix/a",
            "https://hk.gh-proxy.com/path")) assertTrue(ReleaseUrlPolicy.isTrustedRedirectUrl(url))
        for (url in listOf("https://github.com.evil/a", "http://github.com/a", "https://github.com@evil.com/a",
            "https://user@github.com/a", "https://github.com:444/a", "https://example.gh-proxy.com/a",
            "https://github.com/%2e/a", "https://127.0.0.1/a", "file:///tmp/a")) {
            assertFalse(ReleaseUrlPolicy.isTrustedRedirectUrl(url))
        }
        val next = ReleaseUrlPolicy.redirect(origin, signed, 4, false, official)
        assertEquals(signed, next.toString())
        for (location in listOf("//evil.example/x", "../x", "https://github.com.evil/x")) {
            assertThrows(IllegalArgumentException::class.java) {
                ReleaseUrlPolicy.redirect(next, location, 1, false, proxy)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { ReleaseUrlPolicy.redirect(next, signed, 5, false, proxy) }
        assertThrows(IllegalArgumentException::class.java) {
            ReleaseUrlPolicy.redirect(URI("https://api.github.com/a"), "https://gh-proxy.com/a", 0, true, official)
        }
    }

    private fun evaluate(remote: ManagerRelease, installed: Long? = null) =
        ManagerVersionComparator.evaluateUpgrade(remote, 32767L, "3.3.2", installed)

    @Test fun comparesDottedVersionsNumericallyAndEnforcesBothCodeFloors() {
        val cmp = ManagerVersionComparator
        assertEquals(0, cmp.compareSemver("v3.4", "3.4.0"))
        assertTrue(cmp.compareSemver("3.10", "3.9.99") > 0)
        assertTrue(cmp.compareSemver("v3.2.10", "v3.3") < 0)
        val remote = parse()
        assertEquals(UpgradeVerdict.UPDATE_AVAILABLE, evaluate(remote))
        assertEquals(UpgradeVerdict.UP_TO_DATE, evaluate(remote, 33000L))
        assertEquals(UpgradeVerdict.DOWNGRADE_BLOCKED, evaluate(remote, 34000L))
        assertEquals(UpgradeVerdict.DOWNGRADE_BLOCKED, evaluate(remote.copy(versionCode = 32766L)))
        assertEquals(UpgradeVerdict.VERSION_CONFLICT, evaluate(remote.copy(versionCode = 32767L)))
        assertEquals(UpgradeVerdict.VERSION_CONFLICT, evaluate(remote.copy(tagName = "v3.5.0")))
        val old = remote.copy(tagName = "v3.1", versionName = "3.1")
        assertEquals(UpgradeVerdict.VERSION_CONFLICT, evaluate(old))
        assertEquals(UpgradeVerdict.DOWNGRADE_BLOCKED, cmp.evaluateUpgrade(old, null, "3.3", null))
        val same = remote.copy(tagName = "v3.3.2", versionName = "3.3.2", versionCode = 32767L)
        assertEquals(UpgradeVerdict.UP_TO_DATE, evaluate(same))
        assertEquals(UpgradeVerdict.UPDATE_AVAILABLE, evaluate(same.copy(versionCode = 32768L)))
    }

    @Test fun cloudVersionUsesBuiltinFloorAndExcludesUnverifiedOrConflictingReleases() {
        val builtin = requireNotNull(spec.builtinVersionCode)
        val release = parse().copy(versionCode = builtin + 1)
        val state = ManagerUpdateState(spec.kind, release, UpgradeVerdict.UPDATE_AVAILABLE)
        assertTrue(state.hasCloudNewerThanBuiltin)
        assertTrue(state.copy(verdict = UpgradeVerdict.UP_TO_DATE).hasCloudNewerThanBuiltin)
        assertTrue(state.copy(verdict = UpgradeVerdict.DOWNGRADE_BLOCKED).hasCloudNewerThanBuiltin)
        assertFalse(state.copy(verdict = UpgradeVerdict.VERSION_CONFLICT).hasCloudNewerThanBuiltin)
        assertFalse(state.copy(verdict = UpgradeVerdict.UNVERIFIED_ASSET).hasCloudNewerThanBuiltin)
        assertFalse(state.copy(latestRelease = release.copy(versionCode = builtin)).hasCloudNewerThanBuiltin)
        assertFalse(state.copy(latestRelease = release.copy(versionCode = builtin - 1)).hasCloudNewerThanBuiltin)
        assertFalse(state.copy(latestRelease = null).hasCloudNewerThanBuiltin)
    }

    @Test fun autoFetchFailureRequiresAnEmptyReleaseHistory() {
        val initial = ManagerUpdateState(spec.kind)
        assertFalse(initial.autoFetchFailed)
        val failed = initial.copy(checkFailed = true)
        assertTrue(failed.autoFetchFailed)
        assertFalse(failed.copy(latestRelease = parse(), staleCache = true).autoFetchFailed)
    }

    @Test fun ttlIsExclusiveAndInvalidCacheClearsAllFields() {
        var now = 100L
        val policy = ReleaseCachePolicy { now }
        var clears = 0
        fun read(data: String?, checkedAt: Long = 100L) = policy.read(spec, data, checkedAt, "old") { clears++ }
        val entry = requireNotNull(read(raw))
        assertTrue(policy.isFresh(entry))
        now += 6 * 60 * 60 * 1000 - 1
        assertTrue(policy.isFresh(entry))
        now++
        assertFalse(policy.isFresh(entry))
        assertEquals(entry, read(raw))
        assertEquals(0, clears)
        now = 99L
        assertFalse(policy.isFresh(entry))
        assertNull(read(raw))
        assertNull(read("{}", 1))
        assertNull(read("<html>", 1))
        assertNull(read(null, 1))
        assertEquals(4, clears)
    }

    @Test fun onlyOfficialDirectCanStoreSendOrRenewEtag() {
        val policy = ReleaseCachePolicy { 500L }
        val entry = policy.read(spec, raw, 12L, "W/\"abc\"") { error("Unexpected eviction") }!!
        assertEquals(entry.etag, policy.ifNoneMatch(official, entry))
        assertNull(policy.ifNoneMatch(official, null))
        val renewed = policy.onResponse(spec, official, entry, 304, null, null)
        assertEquals(entry.copy(checkedAtMs = 500L), renewed)
        assertEquals("new", policy.onResponse(spec, official, entry, 200, raw, "new").etag)
        for (route in METADATA_ROUTES.filterNot { it.isOfficialDirect }) {
            assertNull(policy.ifNoneMatch(route, entry))
            assertNull(policy.onResponse(spec, route, entry, 200, raw, "fake").etag)
            assertThrows(IllegalArgumentException::class.java) { policy.onResponse(spec, route, entry, 304, null, null) }
        }
        for (bad in listOf(null, entry.copy(etag = null))) {
            assertThrows(IllegalArgumentException::class.java) { policy.onResponse(spec, official, bad, 304, null, null) }
        }
    }

    @Test fun freshCacheSkipsRequestsAndForceRetriesProxy304OnOfficialRoute() = runBlocking {
        val policy = ReleaseCachePolicy { 500L }
        val cached = policy.read(spec, raw, 100L, "old") { error("Unexpected eviction") }!!
        val hit = policy.lookup(cached, force = false) { _, _ -> error("Unexpected request") }
        assertEquals(cached, hit.entry)
        assertFalse(hit.checkFailed)
        val requests = mutableListOf<Pair<ReleaseRoute, String?>>()
        val refreshed = policy.lookup(cached, force = true) { route, etag ->
            requests += route to etag
            policy.onResponse(spec, route, cached, 304, null, null)
        }
        val expectedRequests = METADATA_ROUTES.takeWhile { !it.isOfficialDirect }.map { it to null } + (official to "old")
        assertEquals(expectedRequests, requests)
        assertEquals(cached.copy(checkedAtMs = 500L), refreshed.entry)
        assertFalse(refreshed.staleCache)
    }

    @Test fun coldStartFailureRetryAndManualRefreshEachStartAtTheFirstRoute() = runBlocking {
        val policy = ReleaseCachePolicy { 500L }
        val cached = ReleaseCacheEntry(raw, parse(), 100L, null)
        val attempts = mutableListOf<ReleaseRoute>()
        val cold = policy.lookup(null, force = false) { route, _ ->
            attempts += route
            error("Offline")
        }
        assertEquals(METADATA_ROUTES, attempts)
        assertTrue(cold.checkFailed)
        attempts.clear()
        val manual = policy.lookup(cached, force = true) { route, _ ->
            attempts += route
            error("Offline")
        }
        assertEquals(METADATA_ROUTES, attempts)
        assertTrue(manual.staleCache)
        attempts.clear()
        val retry = policy.lookup(manual.entry, force = false, previousCheckFailed = manual.checkFailed) { route, _ ->
            attempts += route
            if (route != METADATA_ROUTES.last()) error("Offline")
            policy.onResponse(spec, route, manual.entry, 200, raw, null)
        }
        assertEquals(METADATA_ROUTES, attempts)
        assertFalse(retry.checkFailed)
        assertEquals(500L, retry.entry?.checkedAtMs)
    }

    @Test fun exhaustedRoutesKeepExpiredHistoryWithoutRenewingIt() = runBlocking {
        val policy = ReleaseCachePolicy { ReleaseCachePolicy.CACHE_TTL_MS + 10L }
        val cached = policy.read(spec, raw, 10L, "old") { error("Unexpected eviction") }!!
        val attempts = mutableListOf<ReleaseRoute>()
        val stale = policy.lookup(cached, force = false) { route, _ ->
            attempts += route
            error("Offline")
        }
        assertEquals(METADATA_ROUTES, attempts)
        assertEquals(cached, stale.entry)
        assertTrue(stale.checkFailed)
        assertTrue(stale.staleCache)
        val missing = policy.lookup(null, force = false) { _, _ -> error("Offline") }
        assertTrue(missing.checkFailed)
        assertFalse(missing.staleCache)
        assertNull(missing.entry)
    }

    @Test fun cancellationStopsFallbackImmediately() {
        var requests = 0
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ReleaseCachePolicy().lookup(null, force = true) { _, _ ->
                    requests++
                    throw CancellationException("Cancelled")
                }
            }
        }
        assertEquals(1, requests)
    }

    @Test fun routesTimeoutsAndManagerStateAreIsolated() {
        assertEquals(
            listOf("gh-proxy.org", "gh.nxnow.top", "gh.catmak.name", "gh-proxy.com", null, "tvv.tw", "hk.gh-proxy.com"),
            METADATA_ROUTES.map { it.proxyHost },
        )
        assertEquals(
            listOf(
                "gh-proxy.org", "gh.nxnow.top", "fastgit.cc", "ghproxy.net", "ghproxy.vip",
                "tvv.tw", "gh.catmak.name", "gh-proxy.com", "edgeone.gh-proxy.com",
                "cdn.gh-proxy.com", "hk.gh-proxy.com", null,
            ),
            DOWNLOAD_ROUTES.map { it.proxyHost },
        )
        assertTrue(METADATA_ROUTES.all { it.connectTimeoutMs == 5000 && it.readTimeoutMs == 8000 })
        assertTrue(DOWNLOAD_ROUTES.all { it.connectTimeoutMs == 6000 && it.readTimeoutMs == 15000 })
        assertEquals(prefix, official.urlFor(prefix))
        assertEquals("https://gh-proxy.org/$prefix", proxy.urlFor(prefix))
        assertNotSame(ManagerUpdateRepository.observe(spec.kind), ManagerUpdateRepository.observe(ManagerKind.SUKISU_NOVA))
    }

    @Test fun currentSignerMustBeUniqueTrustedAndBoundToPackageAndCode() {
        val trusted = spec.builtinSignerSha256
        fun matches(signers: List<String>, pkg: String = spec.officialPackage, code: Long = 33000L) =
            ApkIdentityVerifier.matches(spec, pkg, signers, code, 33000L)
        assertTrue(matches(listOf(trusted)))
        assertFalse(matches(emptyList()))
        assertFalse(matches(listOf(hash)))
        assertFalse(matches(listOf(trusted, hash)))
        assertFalse(matches(listOf(trusted), pkg = "other"))
        assertFalse(matches(listOf(trusted), code = 32999L))
    }

    private fun bundleWithApk(cli: ByteArray?): VerifiedManagerBundle {
        val file = temp.newFile(apk)
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("classes.dex"))
            zip.write(0)
            zip.closeEntry()
            if (cli != null) {
                zip.putNextEntry(ZipEntry("lib/arm64-v8a/libksud.so"))
                zip.write(cli)
                zip.closeEntry()
            }
        }
        val release = parse()
        val asset = release.apkAsset.copy(sizeBytes = file.length(), digest = "sha256:${sha256Of(file)}")
        return VerifiedManagerBundle(spec.kind, release.copy(apkAsset = asset), file, null, null, null)
    }

    private fun arm64Elf() = ByteArray(128).also {
        byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1).copyInto(it)
        it[18] = KsudLocator.ELF_MACHINE_AARCH64.toByte()
    }

    @Test fun cloudKsudIsPublishedUnderAnIsolatedNameWithItsOwnDigest() {
        val bytes = arm64Elf()
        val bundle = bundleWithApk(bytes)
        val builtin = temp.newFile("libksud.so").apply { writeText("builtin") }
        val result = CloudKsudStore.attach(bundle, reuseExisting = false)
        val target = File(temp.root, "extracted/cloud-ksud-kernelsu-33000")
        assertEquals(target, result.extractedKsudFile)
        assertArrayEquals(bytes, target.readBytes())
        assertEquals(sha256Of(target), result.extractedKsudSha256)
        assertTrue(target.canRead() && target.canExecute())
        assertFalse(File(temp.root, "extracted/libksud.so").exists())
        assertEquals("builtin", builtin.readText())
        assertEquals(bundle.release.apkAsset.sha256Hex, sha256Of(bundle.apkFile))
        assertEquals(result, CloudKsudStore.attach(bundle, reuseExisting = true))
    }

    @Test fun lookupExtractsOldBundlesAndRepairsInvalidOrModifiedElfFiles() {
        val bytes = arm64Elf()
        val bundle = bundleWithApk(bytes)
        val first = CloudKsudStore.attach(bundle, reuseExisting = true)
        val target = requireNotNull(first.extractedKsudFile)
        for (bad in listOf("invalid".toByteArray(), bytes.clone().also { it[80] = 1 })) {
            target.writeBytes(bad)
            val repaired = CloudKsudStore.attach(bundle, reuseExisting = true)
            assertArrayEquals(bytes, target.readBytes())
            assertEquals(first.extractedKsudSha256, repaired.extractedKsudSha256)
        }
    }

    @Test fun apkWithoutCliLeavesBothCloudFieldsEmpty() {
        val result = CloudKsudStore.attach(bundleWithApk(null), reuseExisting = false)
        assertNull(result.extractedKsudFile)
        assertNull(result.extractedKsudSha256)
    }

    @Test fun wrongArchitectureIsNeverPublishedAsCloudKsud() {
        val bundle = bundleWithApk(arm64Elf().also { it[18] = 62 })
        assertThrows(IllegalArgumentException::class.java) {
            CloudKsudStore.attach(bundle, reuseExisting = false)
        }
        assertFalse(File(temp.root, "extracted/cloud-ksud-kernelsu-33000").exists())
        assertFalse(File(temp.root, "extracted/libksud.so").exists())
    }

    @Test fun streamingVerificationDoesNotPublishTruncationTamperingOrWrongIdentity() {
        val data = ByteArray(150_000) { it.toByte() }
        val hex = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        val asset = parse().apkAsset.copy(sizeBytes = data.size.toLong(), digest = "sha256:$hex")
        val target = VerifiedAssetStore.file(temp.root, asset)
        assertTrue(VerifiedAssetStore.key("../../etc").matches(Regex("[0-9a-f]{16}")))
        fun save(bytes: ByteArray, identity: Boolean = true) =
            VerifiedAssetStore.save(bytes.inputStream(), target, asset, { identity }) {}
        save(data)
        assertTrue(VerifiedAssetStore.valid(target, asset) { true })
        assertFalse(VerifiedAssetStore.valid(target, asset) { false })
        val corrupt = data.clone().also { it[1] = 42 }
        for (bad in listOf(data.copyOf(10), data + 1.toByte(), corrupt)) {
            assertThrows(IllegalArgumentException::class.java) { save(bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { save(data, false) }
        assertEquals(listOf(target), temp.root.listFiles()!!.toList())
        assertTrue(VerifiedAssetStore.valid(target, asset) { true })
        target.writeBytes(corrupt)
        assertFalse(VerifiedAssetStore.valid(target, asset) { true })
    }
}
