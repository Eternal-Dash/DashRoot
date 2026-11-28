package com.dashroot.ui

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Process-owned single writer: Activity recreation does not cancel queued commits.
 * Only the application context is retained. A sudden process kill can still interrupt a queued
 * write, so recovery is always to the most recently successfully committed checkpoint.
 */
internal object JournalQueue {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "dashroot-journal").apply { isDaemon = true }
    }

    fun enqueue(context: Context, operation: (WorkflowJournal) -> Unit) {
        val app = context.applicationContext
        executor.execute { operation(WorkflowJournal(app)) }
    }

    /** A read is queued after preceding writes, and waiting never blocks the UI thread. */
    suspend fun open(context: Context, includeActiveInCurrentProcess: Boolean = true): PendingRecovery? {
        val app = context.applicationContext
        return withContext(Dispatchers.IO) {
            executor.submit(Callable { WorkflowJournal(app).open(includeActiveInCurrentProcess) }).get()
        }
    }

    suspend fun snapshot(context: Context): WorkflowCheckpoint? {
        val app = context.applicationContext
        return withContext(Dispatchers.IO) {
            executor.submit(Callable { WorkflowJournal(app).snapshot() }).get()
        }
    }

    suspend fun entries(context: Context): List<WorkflowLogEntry> {
        val app = context.applicationContext
        return withContext(Dispatchers.IO) {
            executor.submit(Callable { WorkflowJournal(app).entries() }).get()
        }
    }
}
