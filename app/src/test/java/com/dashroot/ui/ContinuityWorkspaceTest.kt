package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ContinuityWorkspaceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pathsStayStrictlyInsideUpdateImageAndRejectFactoryOrTraversal() {
        val root = tempFolder.newFolder("TempFiles")
        ContinuityWorkspace.prepareDirectories(root)

        val initImg = ContinuityWorkspace.resolveInsideUpdate(root, "InitialImage/init_boot.img")
        assertTrue(initImg.path.startsWith(ContinuityWorkspace.updateRoot(root).canonicalPath))

        val forbidden = listOf(
            "../FactoryImage/init_boot.img",
            "InitialImage/../../FactoryImage/boot.img",
            "FactoryImage/init_boot.img",
            "/storage/emulated/0/TempFiles/FactoryImage/boot.img",
        )
        forbidden.forEach { bad ->
            var threw = false
            try {
                ContinuityWorkspace.resolveInsideUpdate(root, bad)
            } catch (_: IllegalArgumentException) {
                threw = true
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Expected rejection for path: $bad", threw)
        }
    }

    @Test
    fun manifestRoundTripAndAtomicPublishPreservesFactoryImage() {
        val root = tempFolder.newFolder("TempFiles")
        val factoryDir = File(root, ExportSlotTag.FACTORY_DIR).apply { mkdirs() }
        val factorySentinel = File(factoryDir, "init_boot.img").apply { writeText("factory-original") }

        ContinuityWorkspace.prepareDirectories(root)
        val manifest = ContinuityManifest(
            sessionId = "cont-session-01",
            slot = "A",
            managerId = "kernelsu",
            fromVersion = "v3.3.0 (32601)",
            toVersion = "v3.3.2 (32767)",
            targetVersionCode = 32767L,
            initialImages = listOf(
                ContinuityImageEntry("init_boot_a", "init_boot.img", 8192L, "a".repeat(64)),
            ),
            parentVbmetaPartition = "vbmeta_system",
            kernelModeVerdict = ContinuityKernelMode.KNOWN_KPM_PATCHED.name,
            initBootHasFooter = false,
            finalImages = listOf(
                ContinuityImageEntry("init_boot", "init_boot.img", 8192L, "b".repeat(64)),
                ContinuityImageEntry("vbmeta_system", "vbmeta_system.img", 65536L, "c".repeat(64)),
            ),
            imagesFlashed = true,
            apkInstalledVerified = true,
        )

        ContinuityWorkspace.writeManifest(root, manifest)
        val loaded = ContinuityWorkspace.readManifest(root)
        assertNotNull(loaded)
        assertEquals("cont-session-01", loaded!!.sessionId)
        assertEquals("vbmeta_system", loaded.parentVbmetaPartition)
        assertEquals(2, loaded.finalImages.size)
        assertFalse(loaded.initBootHasFooter)
        assertTrue(loaded.imagesFlashed)
        assertTrue(loaded.apkInstalledVerified)

        // 确认 FactoryImage 完好无损
        assertEquals("factory-original", factorySentinel.readText())
    }

    @Test
    fun cleanupByStateProtectsInitialAndFinalDuringFailureOrPendingReboot() {
        val root = tempFolder.newFolder("TempFiles")
        ContinuityWorkspace.prepareDirectories(root)

        val stagingChild = File(ContinuityWorkspace.sessionStagingDir(root, "s1").apply { mkdirs() }, "tmp.img")
            .apply { writeText("temp") }
        val initialFile = File(ContinuityWorkspace.initialDir(root), "init_boot.img").apply { writeText("initial") }
        val updatedFile = File(ContinuityWorkspace.updatedDir(root), "init_boot.img").apply { writeText("updated") }
        val finalFile = File(ContinuityWorkspace.finalDir(root), "vbmeta.img").apply { writeText("final") }

        ContinuityWorkspace.cleanupByState(root, ContinuityCleanupState.FAILED_OR_AWAITING_REBOOT)
        assertFalse(stagingChild.exists())
        assertTrue(initialFile.exists())
        assertTrue(updatedFile.exists())
        assertTrue(finalFile.exists())

        ContinuityWorkspace.cleanupByState(root, ContinuityCleanupState.VERIFIED_COMPLETE)
        assertFalse(updatedFile.exists())
        assertTrue(initialFile.exists())
        assertTrue(finalFile.exists())
    }

    @Test
    fun rebootVerificationDueRequiresPendingAndStrictBootCountIncrement() {
        assertFalse(ContinuityRebootGate.isRebootVerificationDue(false, 10, 11))
        assertFalse(ContinuityRebootGate.isRebootVerificationDue(true, 10, 10))
        assertFalse(ContinuityRebootGate.isRebootVerificationDue(true, 10, 9))
        assertFalse(ContinuityRebootGate.isRebootVerificationDue(true, -1, 11))
        assertFalse(ContinuityRebootGate.isRebootVerificationDue(true, 10, -1))
        assertTrue(ContinuityRebootGate.isRebootVerificationDue(true, 10, 11))
    }
}
