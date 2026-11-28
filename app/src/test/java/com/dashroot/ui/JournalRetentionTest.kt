package com.dashroot.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class JournalRetentionTest {
    @Test fun restoredHistoryAndNewEventsRemainIntactBelowLimit() {
        val entries = (1..221).toList()
        assertEquals(entries, entries.drop(journalOverflowCount(entries.size)))
    }

    @Test fun exceedingLimitDiscardsOnlyOldestEvents() {
        val entries = (1..1_003).toList()
        val retained = entries.drop(journalOverflowCount(entries.size))
        assertEquals(1_000, retained.size)
        assertEquals(4, retained.first())
        assertEquals(1_003, retained.last())
    }
}
