package com.dashroot.ui

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KsudLocatorTest {
    @get:Rule val temp = TemporaryFolder()

    private val bundled by lazy { temp.newFolder("bundled") }
    private val installed by lazy { temp.newFolder("installed") }
    private val bundledFile by lazy { File(bundled, "libksud.so") }
    private val nova = ManagerCatalog.SUKISU_NOVA
    private val minBytes = (nova.cliNaming as CliNaming.Randomized).minBytes

    @Test fun bundledOnlyIgnoresInstalledSnapshotAndProbe() {
        bundledFile.writeText("bundled binary")
        elf(File(installed, "libksud.so"))
        val request = request().copy(policy = KsudPolicy.BUNDLED_ONLY)
        val result = KsudLocator.locate(request) { error("probe must not run") } as KsudResolution.Found
        assertEquals(bundledFile, result.located.file)
        assertEquals(KsudSource.BUNDLED, result.located.source)
        assertNull(result.located.managerPackage)
        assertNull(result.located.managerVersionCode)
        assertTrue(result.diagnostics.isEmpty())
    }

    @Test fun bundledOnlyMissingIgnoresOtherwiseValidInstalledFile() {
        elf(File(installed, "libksud.so"))
        val result = KsudLocator.locate(request().copy(policy = KsudPolicy.BUNDLED_ONLY))
            as KsudResolution.NotFound
        assertEquals(1, result.reasons.size)
        assertTrue(result.reasons.single().contains("Bundled"))
    }

    @Test fun fixedNameAcceptsArm64AndReportsActualDigestAndMetadata() {
        val candidate = elf(File(installed, "libksud.so"), size = 2048)
        val request = request()
        val snapshot = checkNotNull(request.installedSnapshot)
        val result = KsudLocator.locate(request.copy(installedSnapshot = snapshot.copy(
            signerSha256List = listOf(request.spec.builtinSignerSha256.uppercase()),
        ))) as KsudResolution.Found
        val expected = MessageDigest.getInstance("SHA-256").digest(candidate.readBytes())
            .joinToString("") { "%02x".format(it) }
        assertEquals(LocatedKsud(candidate.canonicalFile, KsudSource.INSTALLED, expected,
            snapshot.packageName, snapshot.versionCode), result.located)
    }

    @Test fun fixedNameRejectsWrongArchitecture() {
        elf(File(installed, "libksud.so"), machine = 62)
        assertBundledFallback(request(), "No eligible installed")
    }

    @Test fun fixedNameRejectsTruncatedHeader() {
        val candidate = elf(File(installed, "libksud.so"))
        RandomAccessFile(candidate, "rw").use { it.setLength(19) }
        assertBundledFallback(request(), "No eligible installed")
    }

    @Test fun fixedNameRejectsPathsOutsideNativeDirectory() {
        elf(File(temp.root, "libksud.so"))
        val spec = ManagerCatalog.KERNELSU.copy(cliNaming = CliNaming.Fixed("../libksud.so"))
        assertBundledFallback(request(spec), "No eligible installed")
    }

    @Test fun randomizedNameFiltersExcludedNamesSmallLibrariesAndNestedFiles() {
        val candidate = elf(File(installed, "liblaapkjdiji.so"), minBytes)
        elf(File(installed, "libADBroot.so"), minBytes + 1)
        elf(File(installed, "libkptools.so"), minBytes + 1)
        elf(File(installed, "libejwxsjydpnf.so"), 15 * 1024L)
        val nested = File(installed, "libnested.so").apply { mkdir() }
        elf(File(nested, "libanother.so"), minBytes)
        val result = KsudLocator.locate(request(nova)) as KsudResolution.Found
        assertEquals(candidate.canonicalFile, result.located.file)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    @Test fun rejectsMismatchedMissingAndMultipleSigners() {
        elf(File(installed, "libksud.so"))
        val request = request()
        val snapshot = checkNotNull(request.installedSnapshot)
        val signer = request.spec.builtinSignerSha256
        val cases = listOf(
            listOf("invalid") to "certificate mismatch",
            emptyList<String>() to "certificate missing",
            null to "certificate missing",
            listOf(signer, "another") to "exactly one signing certificate",
        )
        for ((signers, diagnostic) in cases) {
            assertBundledFallback(request.copy(installedSnapshot = snapshot.copy(signerSha256List = signers)), diagnostic)
        }
    }

    @Test fun rejectsPrPackageWithTrustedSigner() {
        elf(File(installed, "libksud.so"))
        val request = request()
        val snapshot = checkNotNull(request.installedSnapshot)
        assertBundledFallback(request.copy(installedSnapshot = snapshot.copy(
            packageName = checkNotNull(request.spec.prPackage),
        )), "package mismatch")
    }

    @Test fun randomizedNameFallsBackWhenAmbiguousWithoutProbe() {
        randomizedCandidates()
        assertBundledFallback(request(nova), "Ambiguous")
    }

    @Test fun probeTriesCandidatesByDescendingSizeThenAscendingName() {
        randomizedCandidates()
        val tried = mutableListOf<String>()
        val result = KsudLocator.locate(request(nova)) { candidate ->
            tried += candidate.name
            candidate.name == "libbbbbbb.so"
        } as KsudResolution.Found
        assertEquals(listOf("libzzzzzz.so", "libaaaaaa.so", "libbbbbbb.so"), tried)
        assertEquals("libbbbbbb.so", result.located.file.name)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    @Test fun probeRejectionFallsBackAndRetainsDiagnostic() {
        randomizedCandidates()
        val tried = mutableListOf<String>()
        assertBundledFallback(request(nova), "probe rejected all") {
            tried += it.name
            false
        }
        assertEquals(listOf("libzzzzzz.so", "libaaaaaa.so", "libbbbbbb.so", "libcccccc.so"), tried)
    }

    @Test fun missingBothSourcesRetainsBothReasons() {
        val result = KsudLocator.locate(request().copy(installedSnapshot = null)) as KsudResolution.NotFound
        assertEquals(2, result.reasons.size)
        assertTrue(result.reasons[0].contains("snapshot unavailable"))
        assertTrue(result.reasons[1].contains(bundledFile.absolutePath))
    }

    @Test fun installedOnlyNeverFallsBackToBundled() {
        bundledFile.writeText("bundled kernelsu binary")
        val result = KsudLocator.locate(
            request(nova).copy(policy = KsudPolicy.INSTALLED_ONLY, installedSnapshot = null),
        ) as KsudResolution.NotFound
        assertEquals(1, result.reasons.size)
        assertTrue(result.reasons[0].contains("snapshot unavailable"))
    }

    @Test fun randomizedCandidatesDisambiguateByKsudMarkerWithoutProbe() {
        val decoy = elf(File(installed, "libzzzzzz.so"), minBytes + 1024)
        val realKsud = elf(File(installed, "liblaapkjdiji.so"), minBytes + 512)
        RandomAccessFile(realKsud, "rw").use {
            it.seek(65_530L)
            it.write("...userspace/ksud/src/cli.rs...".toByteArray(Charsets.US_ASCII))
        }
        assertTrue(KsudLocator.containsKsudMarker(realKsud))
        assertFalse(KsudLocator.containsKsudMarker(decoy))
        val result = KsudLocator.locate(
            request(nova).copy(policy = KsudPolicy.INSTALLED_ONLY),
        ) as KsudResolution.Found
        assertEquals("liblaapkjdiji.so", result.located.file.name)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    @Test fun allowPrAndCustomSignerAcceptsPrPackageWithinSameSpecOnly() {
        val target = elf(File(installed, "liblaapkjdiji.so"), minBytes + 128)
        val snapshot = InstalledNativeDirSnapshot(
            packageName = checkNotNull(nova.prPackage),
            versionCode = 35001L,
            signerSha256List = listOf("0".repeat(64)),
            nativeLibraryDir = installed,
        )
        val ok = KsudLocator.locate(
            request(nova).copy(
                policy = KsudPolicy.INSTALLED_ONLY,
                installedSnapshot = snapshot,
                allowPrAndCustomSigner = true,
            ),
        ) as KsudResolution.Found
        assertEquals(target.canonicalFile, ok.located.file)

        // 即使允许 PR/自签，也绝不接受另一个管理器的包名
        val crossManager = KsudLocator.locate(
            request(nova).copy(
                policy = KsudPolicy.INSTALLED_ONLY,
                installedSnapshot = snapshot.copy(packageName = ManagerCatalog.KERNELSU.officialPackage),
                allowPrAndCustomSigner = true,
            ),
        )
        assertTrue(crossManager is KsudResolution.NotFound)
    }

    @Test fun futureHighVersionNonStandardSoNameFallsBackToKsudMarkerScan() {
        val futureName = elf(File(installed, "custom-v4-ksud-bin.so"), minBytes + 512)
        RandomAccessFile(futureName, "rw").use {
            it.seek(4096L)
            it.write("...userspace/ksud/src/main.rs...".toByteArray(Charsets.US_ASCII))
        }
        val result = KsudLocator.locate(
            request(nova).copy(policy = KsudPolicy.INSTALLED_ONLY),
        ) as KsudResolution.Found
        assertEquals("custom-v4-ksud-bin.so", result.located.file.name)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    @Test fun unrelatedRandomNamedSoDoesNotShadowMarkedNonStandardKsud() {
        elf(File(installed, "libabcdefg.so"), minBytes + 2048)
        val realFuture = elf(File(installed, "libnova_cli_v4.so"), minBytes + 256)
        RandomAccessFile(realFuture, "rw").use {
            it.seek(8192L)
            it.write("...userspace/ksud/src/cli.rs...".toByteArray(Charsets.US_ASCII))
        }
        val result = KsudLocator.locate(
            request(nova).copy(policy = KsudPolicy.INSTALLED_ONLY),
        ) as KsudResolution.Found
        assertEquals("libnova_cli_v4.so", result.located.file.name)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    @Test fun futureHighVersionKernelSuRenamedSoFallsBackToMarkerScan() {
        val renamed = elf(File(installed, "libksu_v4_cli.so"), 128 * 1024)
        RandomAccessFile(renamed, "rw").use {
            it.seek(2048L)
            it.write("...userspace/ksud/src/boot_patch.rs...".toByteArray(Charsets.US_ASCII))
        }
        val result = KsudLocator.locate(
            request(ManagerCatalog.KERNELSU).copy(policy = KsudPolicy.INSTALLED_THEN_BUNDLED),
        ) as KsudResolution.Found
        assertEquals("libksu_v4_cli.so", result.located.file.name)
        assertEquals(KsudSource.INSTALLED, result.located.source)
    }

    private fun request(spec: ManagerSpec = ManagerCatalog.default) = KsudRequest(
        spec = spec,
        policy = KsudPolicy.INSTALLED_THEN_BUNDLED,
        bundledDir = bundled,
        installedSnapshot = InstalledNativeDirSnapshot(
            spec.officialPackage, 123L, listOf(spec.builtinSignerSha256), installed,
        ),
    )

    private fun assertBundledFallback(request: KsudRequest, reason: String, probe: KsudProbe? = null) {
        bundledFile.writeText("bundled binary")
        val result = KsudLocator.locate(request, probe) as KsudResolution.Found
        assertEquals(bundledFile, result.located.file)
        assertEquals(KsudSource.BUNDLED, result.located.source)
        assertTrue(result.diagnostics.toString(), result.diagnostics.any { it.contains(reason) })
    }

    private fun randomizedCandidates() {
        elf(File(installed, "libbbbbbb.so"), minBytes + 1)
        elf(File(installed, "libaaaaaa.so"), minBytes + 1)
        elf(File(installed, "libcccccc.so"), minBytes)
        elf(File(installed, "libzzzzzz.so"), minBytes + 2)
    }

    private fun elf(file: File, size: Long = 20, machine: Int = KsudLocator.ELF_MACHINE_AARCH64): File {
        val header = ByteArray(20)
        byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1).copyInto(header)
        header[18] = machine.toByte()
        header[19] = (machine ushr 8).toByte()
        RandomAccessFile(file, "rw").use {
            it.setLength(size)
            it.write(header)
        }
        return file
    }
}
