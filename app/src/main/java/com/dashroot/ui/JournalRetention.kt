package com.dashroot.ui

// Bound the preference payload while retaining enough history for recovery and diagnostics.
internal const val JOURNAL_MAX_ENTRIES = 1_000

/** Number of oldest entries to discard when an append exceeds the retention limit. */
internal fun journalOverflowCount(entryCount: Int): Int = (entryCount - JOURNAL_MAX_ENTRIES).coerceAtLeast(0)
