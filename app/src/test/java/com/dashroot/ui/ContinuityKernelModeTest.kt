package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ContinuityKernelModeTest {

    private val stockConfig = """
        CONFIG_ARM64=y
        CONFIG_KALLSYMS_ALL=y
        # CONFIG_KSU is not set
    """.trimIndent()

    @Test
    fun stockLkmKernelIsSupported() {
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = stockConfig,
                kptoolsListText = "patched=false",
                bootSha256 = "1".repeat(64),
                recordedKpmResignSha256 = null,
                avbSignedByTestkey = false,
                avbValid = true,
            ),
        )
        assertEquals(ContinuityKernelMode.SUPPORTED_LKM_STOCK, result.mode)
    }

    @Test
    fun knownKpmPatchedLkmKernelIsNotMisclassifiedAsGki() {
        val sha = "2".repeat(64)
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = stockConfig,
                kptoolsListText = "patched=true\nsuperkey=ok",
                bootSha256 = sha,
                recordedKpmResignSha256 = sha,
                avbSignedByTestkey = true,
                avbValid = true,
            ),
        )
        assertEquals(ContinuityKernelMode.KNOWN_KPM_PATCHED, result.mode)
    }

    @Test
    fun testkeyChainedKpmKernelWithoutReportStillRecognizedAsKpm() {
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = stockConfig,
                kptoolsListText = "patched=true",
                bootSha256 = "3".repeat(64),
                recordedKpmResignSha256 = null,
                avbSignedByTestkey = true,
                avbValid = true,
            ),
        )
        assertEquals(ContinuityKernelMode.KNOWN_KPM_PATCHED, result.mode)
    }

    @Test
    fun thirdPartyGkiBuiltInKsuKernelIsRejected() {
        val gkiConfig = """
            CONFIG_ARM64=y
            CONFIG_KSU=y
        """.trimIndent()
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = gkiConfig,
                kptoolsListText = "patched=false",
                bootSha256 = "4".repeat(64),
                recordedKpmResignSha256 = null,
                avbSignedByTestkey = true,
                avbValid = true,
            ),
        )
        assertEquals(ContinuityKernelMode.UNSUPPORTED_GKI_THIRD_PARTY, result.mode)
    }

    @Test
    fun thirdPartyPatchedBootWithoutTestkeyIsRejected() {
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = true,
                kernelConfigText = stockConfig,
                kptoolsListText = "patched=true",
                bootSha256 = "5".repeat(64),
                recordedKpmResignSha256 = null,
                avbSignedByTestkey = false,
                avbValid = true,
            ),
        )
        assertEquals(ContinuityKernelMode.UNSUPPORTED_GKI_THIRD_PARTY, result.mode)
    }

    @Test
    fun corruptedOrUnreadableBootIsUnknownAndPaused() {
        val result = ContinuityAnalyzeRebuildWorker.classifyBootKernelMode(
            BootKernelEvidence(
                bootUnpacked = false,
                kernelConfigText = null,
                kptoolsListText = null,
                bootSha256 = "6".repeat(64),
                recordedKpmResignSha256 = null,
                avbSignedByTestkey = false,
                avbValid = false,
                inspectionError = "unpack failed",
            ),
        )
        assertEquals(ContinuityKernelMode.UNKNOWN_KERNEL_SOURCE, result.mode)
    }
}
