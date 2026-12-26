package com.dashroot.ui

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagerApkVerificationTest {
    @get:Rule val temp = TemporaryFolder()
    private val hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun actualFileAndStreamAgreeAndChangedContentFails() {
        val file = temp.newFile("manager.apk")
        file.writeText("abc")
        assertEquals(hash, sha256Of(file))
        assertEquals(hash, sha256Of(ByteArrayInputStream(file.readBytes())))
        file.appendText("!")
        val result = compareManagerApk(hash, sha256Of(file), ApkSource.CACHE, true, true)
        assertEquals(Sha256VerifyStatus.MISMATCH, result.status)
        assertEquals(hash, result.expected)
        assertEquals(sha256Of(file), result.actual)
    }

    @Test fun cacheTakesPriorityEvenWhenInstalledVersionMatches() {
        assertEquals(ApkSource.CACHE, chooseApkSource(true, true, true, 42L, 42L))
        assertEquals(ApkSource.CACHE, chooseApkSource(true, true, false, 41L, 42L))
        assertEquals(ApkSource.INSTALLED, chooseApkSource(true, false, true, 42L, 42L))
        assertNull(chooseApkSource(true, false, true, 41L, 42L))
        assertNull(chooseApkSource(true, false, false, 42L, 42L))
        assertNull(chooseApkSource(true, true, false, null, null))
    }

    @Test fun baselineRequiresExactInstalledVersionAndIgnoresCloudCache() {
        assertNull(chooseApkSource(false, true, false, null, 42L))
        assertNull(chooseApkSource(false, false, false, 43L, 42L))
        assertEquals(ApkSource.INSTALLED, chooseApkSource(false, true, false, 42L, 42L))
        val result = compareManagerApk(hash, hash, ApkSource.INSTALLED, true, false)
        assertEquals(Sha256VerifyStatus.VERIFIED, result.status)
        assertTrue(result.caption.contains("内置"))
        assertEquals(Sha256VerifyStatus.MISMATCH,
            compareManagerApk(hash, "a".repeat(64), ApkSource.INSTALLED, true, false).status)
    }

    @Test fun digestAloneCannotOverrideIdentityFailure() {
        for (source in ApkSource.entries) {
            assertEquals(Sha256VerifyStatus.VERIFIED, compareManagerApk(hash.uppercase(), hash, source, true, true).status)
            assertEquals(Sha256VerifyStatus.MISMATCH, compareManagerApk(hash, hash, source, false, true).status)
            assertEquals(Sha256VerifyStatus.MISMATCH, compareManagerApk("abc", "abc", source, true, true).status)
        }
    }

    @Test fun incompleteEvidenceIsPendingUnlessReleaseExplicitlyFails() {
        assertEquals(Sha256VerifyStatus.PENDING, compareManagerApk(hash, null, null, false, true).status)
        assertEquals(Sha256VerifyStatus.PENDING, compareManagerApk(null, hash, ApkSource.CACHE, true, true).status)
        assertEquals(Sha256VerifyStatus.MISMATCH,
            compareManagerApk(null, null, null, false, true, unverifiedAsset = true).status)
    }
}
