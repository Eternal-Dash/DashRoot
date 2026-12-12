package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class KpmWorkersTest {

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun bundledKpmAssetsExistAndMatchPinnedSha256() {
        val projectDir = File(System.getProperty("user.dir") ?: ".")
        val base = if (File(projectDir, "src/main").isDirectory) projectDir else File(projectDir, "app")
        val magiskboot = File(base, "src/main/jniLibs/arm64-v8a/${KpmAssets.LIB_MAGISKBOOT}")
        val kptools = File(base, "src/main/jniLibs/arm64-v8a/${KpmAssets.LIB_KPTOOLS}")
        val kpimg = File(base, "src/main/assets/${KpmAssets.KPIMG_ASSET}")
        val moduleZip = File(base, "src/main/assets/${KpmAssets.MODULE_ZIP_ASSET}")

        assertTrue("缺少 libmagiskboot.so", magiskboot.isFile)
        assertTrue("缺少 libkptools.so", kptools.isFile)
        assertTrue("缺少 kpimg", kpimg.isFile)
        assertTrue("缺少 KPatch-Next-Module.zip", moduleZip.isFile)

        assertEquals(KpmAssets.LIB_MAGISKBOOT_SHA256, sha256(magiskboot))
        assertEquals(KpmAssets.LIB_KPTOOLS_SHA256, sha256(kptools))
        assertEquals(KpmAssets.KPIMG_SHA256, sha256(kpimg))
        assertEquals(KpmAssets.MODULE_ZIP_SHA256, sha256(moduleZip))
    }

    @Test
    fun kernelConfigPolicyAcceptsKallsymsAllAndRejectsBuiltinKpm() {
        assertNull(KpmPatchPolicy.verifyKernelConfig("CONFIG_KALLSYMS=y\nCONFIG_KALLSYMS_ALL=y\n"))
        assertNotNull(KpmPatchPolicy.verifyKernelConfig("CONFIG_KALLSYMS=y\n"))
        assertNotNull(KpmPatchPolicy.verifyKernelConfig("CONFIG_KALLSYMS_ALL=y\nCONFIG_KPM=y\n"))
    }

    @Test
    fun kernelPatchedListPolicyDetectsPatchedState() {
        assertTrue(KpmPatchPolicy.isKernelUnpatched("patched=false\nbanner=Linux 6.6\n"))
        assertFalse(KpmPatchPolicy.isKernelPatched("patched=false\n"))
        assertTrue(KpmPatchPolicy.isKernelPatched("patched=true\nversion=0.13.5\n"))
        assertFalse(KpmPatchPolicy.isKernelUnpatched("patched=true\n"))
    }

    @Test
    fun modulePropVerificationMatchesKPatchNextId() {
        assertTrue(KpmPatchPolicy.verifyInstalledModuleProp("id=KPatch-Next\nname=KPatch-Next\nversion=v0.0.1\n"))
        assertFalse(KpmPatchPolicy.verifyInstalledModuleProp("id=other_module\n"))
    }

    @Test
    fun kpmDecisionParseFallsBackToUndecided() {
        assertEquals(KpmDecision.ENABLED, KpmDecision.parse("ENABLED"))
        assertEquals(KpmDecision.SKIPPED, KpmDecision.parse("SKIPPED"))
        assertEquals(KpmDecision.UNDECIDED, KpmDecision.parse(null))
        assertEquals(KpmDecision.UNDECIDED, KpmDecision.parse("invalid"))
    }
}
