package com.dashroot.ui

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingLandscapeAndKpmManagerTest {

    @Test
    fun `isLandscapeViewport enforces landscape across tablet dimensions and handles square fallback`() {
        assertTrue(isLandscapeViewport(1280f, 800f, Configuration.ORIENTATION_LANDSCAPE))
        assertTrue(isLandscapeViewport(960f, 600f, Configuration.ORIENTATION_PORTRAIT))
        assertFalse(isLandscapeViewport(800f, 1280f, Configuration.ORIENTATION_PORTRAIT))
        assertFalse(isLandscapeViewport(412f, 915f, Configuration.ORIENTATION_LANDSCAPE))
        // 近似方屏时回退参考系统 orientation
        assertTrue(isLandscapeViewport(600f, 600f, Configuration.ORIENTATION_LANDSCAPE))
        assertFalse(isLandscapeViewport(600f, 600f, Configuration.ORIENTATION_PORTRAIT))

        assertTrue(requiresLandscapeOnboardingGate(0))
        assertFalse(requiresLandscapeOnboardingGate(1))
        assertFalse(requiresLandscapeOnboardingGate(2))
        assertFalse(requiresLandscapeOnboardingGate(3))
        assertTrue(requiresLandscapeOnboardingGate(LAST_PAGE))
    }

    @Test
    fun `KpmPatchPolicy parses three-state kernel status cleanly`() {
        assertEquals(
            KpmPatchPolicy.KernelPatchState.PATCHED,
            KpmPatchPolicy.parseKernelPatchState("type=kernel\npatched=true\n"),
        )
        assertEquals(
            KpmPatchPolicy.KernelPatchState.UNPATCHED,
            KpmPatchPolicy.parseKernelPatchState("type=kernel\npatched=false\n"),
        )
        assertEquals(
            KpmPatchPolicy.KernelPatchState.UNKNOWN,
            KpmPatchPolicy.parseKernelPatchState(""),
        )
        assertFalse(KpmPatchPolicy.isKernelUnpatched(""))
        assertTrue(KpmPatchPolicy.isKernelUnpatched("patched=false"))
    }

    @Test
    fun `KpmManagerParser parses kpatch output, metadata, and embedded queue cleanly`() {
        assertTrue(KpmManagerParser.isBaseHelloOk("hello2026"))
        assertFalse(KpmManagerParser.isBaseHelloOk(""))

        val list = KpmManagerParser.parseKpatchList("demo_hello\ninline_hook\nUsage: bad\n")
        assertEquals(listOf("demo_hello", "inline_hook"), list)

        val meta = KpmManagerParser.parseKeyValueMetadata(
            """
            name=demo-hello
            version=1.2.0
            author=DashRoot
            license=GPL-2.0
            description=Test KPM module
            args=debug=1
            """.trimIndent(),
        )
        assertEquals("demo-hello", meta.name)
        assertEquals("1.2.0", meta.version)
        assertEquals("DashRoot", meta.author)
        assertEquals("debug=1", meta.args)

        val items = listOf(
            KpmEmbeddedModule("1", "keep_mod", "keep.kpm", "/tmp/keep.kpm", installedInBoot = true, pendingAction = KpmPendingEmbedAction.NONE),
            KpmEmbeddedModule("2", "drop_mod", "drop.kpm", "/tmp/drop.kpm", installedInBoot = true, pendingAction = KpmPendingEmbedAction.REMOVE),
            KpmEmbeddedModule("3", "add_mod", "add.kpm", "/tmp/add.kpm", args = "mode=1", installedInBoot = false, pendingAction = KpmPendingEmbedAction.ADD),
        )
        val finalList = KpmManagerParser.resolveFinalEmbeddedList(items)
        assertEquals(listOf("keep_mod", "add_mod"), finalList.map { it.name })

        val args = KpmManagerParser.buildKptoolsEmbedArgs(
            kptoolsPath = "/lib/libkptools.so",
            srcKernelPath = "/tmp/kernel.ori",
            kpimgPath = "/tmp/kpimg",
            outKernelPath = "/tmp/kernel",
            embeddedList = finalList,
        )
        assertTrue(args.contains("-M"))
        assertTrue(args.contains("/tmp/keep.kpm"))
        assertTrue(args.contains("/tmp/add.kpm"))
        assertTrue(args.contains("-A"))
        assertTrue(args.contains("mode=1"))
    }

    @Test
    fun `embedded manifest round-trip and boot script generation stay deterministic`() {
        val sample = listOf(
            KpmEmbeddedModule(
                id = "emb-1",
                name = "alpha",
                fileName = "alpha.kpm",
                filePath = "/sdcard/TempFiles/KpmWorkspace/embedded/alpha.kpm",
                version = "2.0",
                author = "Tester",
                args = "k=v",
                installedInBoot = true,
                pendingAction = KpmPendingEmbedAction.NONE,
            ),
        )
        val decoded = KpmManagerParser.decodeEmbeddedManifest(KpmManagerParser.encodeEmbeddedManifest(sample))
        assertEquals(sample, decoded)

        val script = KpmManagerParser.buildPersistBootScript("/data/adb/dashroot/bin/kpatch")
        assertTrue(script.contains("kpm_skip"))
        assertTrue(script.contains("persist.sys.safemode"))
        assertTrue(script.contains("kpm load"))

        assertEquals("", KpmManagerParser.sanitizeKpVersion("ffffffff", baseActive = false))
        assertEquals("", KpmManagerParser.sanitizeKpVersion("ffffffff", baseActive = true))
        assertEquals("0.13.5", KpmManagerParser.sanitizeKpVersion("0.13.5", baseActive = true))
        assertEquals("0.13.5", KpmManagerParser.sanitizeKpVersion("d05", baseActive = true))

        val realKptoolsList = """
            [kernel]
            patched=true
            [extras]
            num=1
            [extra 0]
            index=0
            type=kpm
            name=kpm-hello-demo
            event=pre-kernel-init
        """.trimIndent()
        assertEquals(listOf("kpm-hello-demo"), KpmManagerParser.parseEmbeddedNamesFromKernelList(realKptoolsList))

        val embedArgs = KpmManagerParser.buildKptoolsEmbedArgs(
            kptoolsPath = "/bin/kptools",
            srcKernelPath = "/tmp/k.ori",
            kpimgPath = "/tmp/kpimg",
            outKernelPath = "/tmp/k.out",
            embeddedList = listOf(
                KpmEmbeddedModule("e1", "kpm-hello-demo", "demo.kpm", "/priv/demo.kpm", event = "pre-kernel-init"),
            ),
        )
        val mIdx = embedArgs.indexOf("-M")
        assertTrue(mIdx >= 0)
        assertEquals("-T", embedArgs[mIdx + 2])
        assertEquals("kpm", embedArgs[mIdx + 3])
    }

    @Test
    fun `kpm mode order and undo pending changes and release history parser work cleanly`() {
        assertEquals(
            listOf(KpmLoadMode.RUNTIME, KpmLoadMode.PERSIST, KpmLoadMode.EMBEDDED),
            KpmLoadMode.entries,
        )
        assertTrue(KpmBootOperationKind.entries.contains(KpmBootOperationKind.UNINSTALL_BASE))
        assertTrue(KpmBootOperationKind.entries.contains(KpmBootOperationKind.RESTORE_BACKUP))

        val mixed = listOf(
            KpmEmbeddedModule("1", "kept", "kept.kpm", "/tmp/kept.kpm", installedInBoot = true, pendingAction = KpmPendingEmbedAction.REMOVE),
            KpmEmbeddedModule("2", "staged", "staged.kpm", "/tmp/staged.kpm", installedInBoot = false, pendingAction = KpmPendingEmbedAction.ADD),
        )
        val undone = KpmManagerParser.discardPendingEmbeddedChanges(mixed)
        assertEquals(1, undone.size)
        assertEquals("kept", undone.single().name)
        assertEquals(KpmPendingEmbedAction.NONE, undone.single().pendingAction)

        val historyJson = """
            [
              {
                "tag_name": "v3.3.2",
                "name": "KernelSU v3.3.2",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-20T08:00:00Z",
                "html_url": "https://github.com/tiann/KernelSU/releases/tag/v3.3.2",
                "body": "## Changes\n- Fix mount",
                "assets": [
                  {
                    "name": "KernelSU_v3.3.2_33400-release.apk",
                    "size": 9437184,
                    "digest": "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
                  }
                ]
              },
              {
                "tag_name": "draft-1",
                "draft": true,
                "assets": []
              }
            ]
        """.trimIndent()
        val parsed = ManagerReleaseParser.parseHistory(historyJson, ManagerCatalog.spec(ManagerKind.KERNELSU))
        assertEquals(1, parsed.size)
        assertEquals("3.3.2", parsed.first().versionName)
        assertEquals(33400L, parsed.first().versionCode)
        assertEquals("2026-12-20T08:00:00Z", parsed.first().publishedAt)
    }
}
