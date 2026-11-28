package com.dashroot.ui

import org.junit.Assert.*
import org.junit.Test

class SlotPolicyTest {
    @Test fun readsThisBootAndAcceptsEitherProperty() {
        assertEquals(BootSlot.A, detectRunningSlot("_a", "a").slot)
        assertEquals(BootSlot.B, detectRunningSlot("_b", "").slot)
        assertEquals(BootSlot.B, detectRunningSlot(null, "b").slot)
    }

    @Test fun unknownConflictingAndMalformedInputsPause() {
        assertNull(detectRunningSlot(null, "").slot)
        assertNull(detectRunningSlot("_a", "b").slot)
        assertNull(detectRunningSlot("_c", "a").slot)
        assertNull(detectRunningSlot("_b;anything", "b").slot)
    }

    @Test fun neverInfersOrChangesAnExistingTaskTag() {
        assertNotNull(slotPauseReason(null, BootSlot.A))
        assertNotNull(slotPauseReason(BootSlot.B, null))
        assertNotNull(slotPauseReason(BootSlot.B, BootSlot.A))
        assertNull(slotPauseReason(BootSlot.B, BootSlot.B))
    }
}
