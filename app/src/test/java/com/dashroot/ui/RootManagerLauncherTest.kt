package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RootManagerLauncherTest {

    @Test
    fun `resolveAction handles zero, single, and multiple deduplicated managers`() {
        val (noneOutcome, noneList) = RootManagerLauncherCatalog.resolveAction(emptyList())
        assertEquals(RootManagerLauncherCatalog.LaunchOutcome.NONE_FOUND, noneOutcome)
        assertEquals(emptyList<String>(), noneList)

        val (singleOutcome, singleList) = RootManagerLauncherCatalog.resolveAction(
            listOf(" me.weishu.kernelsu ", "me.weishu.kernelsu", ""),
        )
        assertEquals(RootManagerLauncherCatalog.LaunchOutcome.LAUNCHED_SINGLE, singleOutcome)
        assertEquals(listOf("me.weishu.kernelsu"), singleList)

        val (multiOutcome, multiList) = RootManagerLauncherCatalog.resolveAction(
            listOf("me.weishu.kernelsu", "com.sukisu.nova", "com.topjohnwu.magisk", "com.sukisu.nova"),
        )
        assertEquals(RootManagerLauncherCatalog.LaunchOutcome.SHOW_PICKER, multiOutcome)
        assertEquals(listOf("me.weishu.kernelsu", "com.sukisu.nova", "com.topjohnwu.magisk"), multiList)
    }
}
