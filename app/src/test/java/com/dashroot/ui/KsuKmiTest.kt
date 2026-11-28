package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KsuKmiTest {

    /** 已经是 ksud 认的形态就原样保留。 */
    @Test fun keepsAnAlreadyNormalizedKmi() {
        assertEquals("android15-6.6", KsuPatchWorker.normalizeKmi("android15-6.6"))
        assertEquals("android14-5.15", KsuPatchWorker.normalizeKmi("  android14-5.15\n"))
    }

    /** 本机内核：6.6.118-android15-8-g350f378eb496 → android15-6.6。 */
    @Test fun derivesKmiFromTheKernelRelease() {
        assertEquals("android15-6.6", KsuPatchWorker.normalizeKmi("6.6.118-android15-8-g350f378eb496-ab14943902-4k"))
        assertEquals("android14-6.1", KsuPatchWorker.normalizeKmi("Linux version 6.1.25-android14-11-g6f5d0f0 (builder@host)"))
        assertEquals("android13-5.15", KsuPatchWorker.normalizeKmi("5.15.94-android13-8-00002-g1234abcd"))
    }

    /** 认不出的输入必须返回 null，让调用方走"交给 ksud 自选"这条路，而不是瞎猜一个 KMI。 */
    @Test fun refusesToGuess() {
        assertNull(KsuPatchWorker.normalizeKmi(null))
        assertNull(KsuPatchWorker.normalizeKmi(""))
        assertNull(KsuPatchWorker.normalizeKmi("6.1.0"))
        assertNull(KsuPatchWorker.normalizeKmi("unknown"))
    }
}
