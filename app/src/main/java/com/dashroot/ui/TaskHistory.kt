package com.dashroot.ui

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Ordered event history and per-extraction reports. The small recovery checkpoint stays independent. */
internal class TaskHistory private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "task-history.db", null, 1) {
    companion object {
        @Volatile private var instance: TaskHistory? = null
        fun get(context: Context): TaskHistory = instance ?: synchronized(this) {
            instance ?: TaskHistory(context).also { instance = it }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY, task TEXT NOT NULL, event TEXT NOT NULL)")
        db.execSQL("CREATE INDEX events_by_task ON events(task,id)")
        db.execSQL("CREATE TABLE attempts (id TEXT PRIMARY KEY, report TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported history schema $oldVersion → $newVersion")

    fun append(task: String, entry: JSONObject) {
        writableDatabase.insertOrThrow("events", null, ContentValues().apply {
            put("task", task); put("event", entry.toString())
        })
    }

    fun recordAttempt(id: String, report: JSONObject) {
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        check(writableDatabase.replaceOrThrow("attempts", null, ContentValues().apply {
            put("id", id); put("report", report.toString())
        }) > 0)
    }

    fun exportTo(file: File) {
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            // Keep AtomicFile in charge of syncing and closing its stream.
            val wrapper = object : java.io.FilterOutputStream(stream) {
                override fun write(buffer: ByteArray, offset: Int, length: Int) = stream.write(buffer, offset, length)
                override fun close() = flush()
            }
            ZipOutputStream(wrapper).use { zip -> writeEntries(zip) }
            atomic.finishWrite(stream)
        } catch (e: Exception) { atomic.failWrite(stream); throw e }
    }

    /** 历史库按条写进调用方的 zip，prefix 让调用方决定放在包内什么位置。 */
    fun writeEntries(zip: ZipOutputStream, prefix: String = "") {
        val db = readableDatabase
        db.beginTransactionNonExclusive()
        try {
            db.rawQuery("SELECT task,event FROM events ORDER BY task,id", null).use { cursor ->
                var current: String? = null
                while (cursor.moveToNext()) {
                    val task = cursor.getString(0)
                    if (task != current) {
                        if (current != null) zip.closeEntry()
                        zip.putNextEntry(ZipEntry("${prefix}tasks/$task.jsonl"))
                        current = task
                    }
                    zip.write((cursor.getString(1) + "\n").toByteArray(Charsets.UTF_8))
                }
                if (current != null) zip.closeEntry()
            }
            db.rawQuery("SELECT id,report FROM attempts ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) {
                    zip.putNextEntry(ZipEntry("${prefix}attempts/${cursor.getString(0)}.json"))
                    zip.write(cursor.getString(1).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
