package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SwapWorkspaceTest {

    @Test
    fun `ensureDirectoriesIfAbsent creates SwapFile tree once and skips existing directories idempotently`() {
        val root = Files.createTempDirectory("dashroot-swap-test").toFile()
        try {
            val first = SwapWorkspace.ensureDirectoriesIfAbsent(root)
            assertEquals(4, first.created.size)
            assertTrue(first.skippedExisting.isEmpty())
            assertTrue(SwapWorkspace.outdatedDir(root).isDirectory)
            assertTrue(SwapWorkspace.overwriteDir(root).isDirectory)
            assertTrue(SwapWorkspace.productDir(root).isDirectory)

            // 放一个保留文件验证二次调用不会删除已有目录内容
            val marker = File(SwapWorkspace.outdatedDir(root), "keep.txt").apply { writeText("ok") }
            val second = SwapWorkspace.ensureDirectoriesIfAbsent(root)
            assertTrue(second.created.isEmpty())
            assertEquals(4, second.skippedExisting.size)
            assertTrue(marker.isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `resolveInsideSwap blocks path traversal and protected FactoryImage or UpdateImage paths`() {
        val root = Files.createTempDirectory("dashroot-swap-guard").toFile()
        try {
            val valid = SwapWorkspace.resolveInsideSwap(root, "Product/init_boot.img")
            assertTrue(valid.path.contains("SwapFile"))

            val badPaths = listOf(
                "../FactoryImage/vbmeta.img",
                "../UpdateImage/FinalImage/init_boot.img",
                "FactoryImage/init_boot.img",
                "UpdateImage/init_boot.img",
                "/etc/passwd",
                "",
            )
            badPaths.forEach { bad ->
                var threw = false
                try {
                    SwapWorkspace.resolveInsideSwap(root, bad)
                } catch (_: IllegalArgumentException) {
                    threw = true
                } catch (_: IllegalStateException) {
                    threw = true
                }
                assertTrue("Expected rejection for $bad", threw)
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `removeObsoleteParent enforces mutual exclusion between vbmeta and vbmeta_system`() {
        val root = Files.createTempDirectory("dashroot-swap-mutex").toFile()
        try {
            SwapWorkspace.ensureDirectoriesIfAbsent(root)
            val prod = SwapWorkspace.productDir(root)
            val main = File(prod, "vbmeta.img").apply { writeText("main") }
            val sys = File(prod, "vbmeta_system.img").apply { writeText("sys") }

            SwapWorkspace.removeObsoleteParent(prod, "vbmeta_system")
            assertFalse(main.exists())
            assertTrue(sys.isFile)

            main.writeText("main2")
            SwapWorkspace.removeObsoleteParent(prod, "vbmeta")
            assertTrue(main.isFile)
            assertFalse(sys.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `SwapManifest round-trips json cleanly`() {
        val sha = "a".repeat(64)
        val manifest = SwapManifest(
            sessionId = "swap-12345678",
            slot = "A",
            fromManagerId = "kernelsu",
            targetManagerId = "finasu",
            targetVersionName = "v2.2.0",
            targetVersionCode = 33457L,
            kmi = "android15-6.6",
            targetApkPath = "/data/user/0/com.eternal.root/files/manager_verified/finasu.apk",
            targetKsudPath = "/data/user/0/com.eternal.root/files/swap-extract/libksud.so",
            targetKsudSha256 = sha,
            outdatedImages = listOf(SwapImageEntry("init_boot_a", "init_boot.img", 8388608L, sha)),
            parentVbmetaPartition = "vbmeta_system",
            initBootHasFooter = false,
            productImages = listOf(
                SwapImageEntry("init_boot", "init_boot.img", 8388608L, sha),
                SwapImageEntry("vbmeta_system", "vbmeta_system.img", 65536L, sha),
            ),
            imagesFlashed = true,
        )
        val decoded = SwapManifest.fromJson(manifest.toJsonString())
        assertNotNull(decoded)
        assertEquals(manifest, decoded)
    }
}
