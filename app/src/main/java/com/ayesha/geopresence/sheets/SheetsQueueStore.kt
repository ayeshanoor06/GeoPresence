package com.ayesha.geopresence.sheets

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.ayesha.geopresence.data.model.ClassInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

enum class SyncStatus { PENDING, SYNCED, FAILED }

/** One class on one date that has to reach the Google Sheet. */
data class SyncItem(
    val teacherUid: String,
    val classId: String,
    val date: String,
    val title: String,
    val sectionLabel: String,
    val status: SyncStatus,
    val closesAtMillis: Long,    // when the attendance session closes, 0 = no session known
    val revision: Long,          // goes up with every change, so a change during an upload is not lost
    val attempts: Int,
    val lastError: String?,
    val updatedAtMillis: Long
)

/**
 * The offline queue, kept in a small SQLite file so it survives closing the app and restarting
 * the phone. It stores WHICH class and date to send. The marks are read from Firestore at the
 * moment of sending, so the sheet always gets the newest version.
 */
class SheetsQueueStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "sheets_sync_queue.db", null, 1) {

    private val changes = MutableStateFlow(0L)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE queue (
                teacher_uid TEXT NOT NULL,
                class_id TEXT NOT NULL,
                date TEXT NOT NULL,
                title TEXT NOT NULL,
                section_label TEXT NOT NULL,
                status TEXT NOT NULL,
                closes_at INTEGER NOT NULL,
                revision INTEGER NOT NULL,
                attempts INTEGER NOT NULL,
                last_error TEXT,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (teacher_uid, class_id, date)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun observe(teacherUid: String): Flow<List<SyncItem>> =
        changes.map { items(teacherUid) }.flowOn(Dispatchers.IO)

    fun items(teacherUid: String): List<SyncItem> =
        readableDatabase.query(
            "queue", null, "teacher_uid = ?", arrayOf(teacherUid), null, null,
            "date DESC, title ASC"
        ).use { cursor ->
            buildList { while (cursor.moveToNext()) add(read(cursor)) }
        }

    /** Adds the class and date, or marks it as changed. [closesAtMillis] null keeps the old value. */
    fun enqueue(teacherUid: String, info: ClassInfo, dates: List<String>, closesAtMillis: Long?) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            dates.forEach { date ->
                val old = find(db, teacherUid, info.id, date)
                val values = ContentValues().apply {
                    put("teacher_uid", teacherUid)
                    put("class_id", info.id)
                    put("date", date)
                    put("title", info.title)
                    put("section_label", info.sectionLabel)
                    put("status", SyncStatus.PENDING.name)
                    put("closes_at", closesAtMillis ?: old?.closesAtMillis ?: 0L)
                    put("revision", (old?.revision ?: 0L) + 1L)
                    put("attempts", 0)
                    putNull("last_error")
                    put("updated_at", System.currentTimeMillis())
                }
                db.insertWithOnConflict("queue", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        changed()
    }

    /** Saves the result of an upload, unless the attendance changed while it was being sent. */
    fun finish(item: SyncItem, status: SyncStatus, attempts: Int, error: String?) {
        val values = ContentValues().apply {
            put("status", status.name)
            put("attempts", attempts)
            put("last_error", error)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(
            "queue", values,
            "teacher_uid = ? AND class_id = ? AND date = ? AND revision = ?",
            arrayOf(item.teacherUid, item.classId, item.date, item.revision.toString())
        )
        changed()
    }

    fun retryFailed(teacherUid: String) {
        val values = ContentValues().apply {
            put("status", SyncStatus.PENDING.name)
            put("attempts", 0)
            putNull("last_error")
        }
        writableDatabase.update(
            "queue", values, "teacher_uid = ? AND status = ?",
            arrayOf(teacherUid, SyncStatus.FAILED.name)
        )
        changed()
    }

    private fun find(db: SQLiteDatabase, teacherUid: String, classId: String, date: String): SyncItem? =
        db.query(
            "queue", null, "teacher_uid = ? AND class_id = ? AND date = ?",
            arrayOf(teacherUid, classId, date), null, null, null
        ).use { if (it.moveToFirst()) read(it) else null }

    private fun read(c: Cursor): SyncItem {
        fun text(name: String): String = c.getString(c.getColumnIndexOrThrow(name)).orEmpty()
        fun number(name: String): Long = c.getLong(c.getColumnIndexOrThrow(name))
        return SyncItem(
            teacherUid = text("teacher_uid"),
            classId = text("class_id"),
            date = text("date"),
            title = text("title"),
            sectionLabel = text("section_label"),
            status = SyncStatus.entries.firstOrNull { it.name == text("status") } ?: SyncStatus.PENDING,
            closesAtMillis = number("closes_at"),
            revision = number("revision"),
            attempts = number("attempts").toInt(),
            lastError = text("last_error").ifBlank { null },
            updatedAtMillis = number("updated_at")
        )
    }

    private fun changed() = changes.update { it + 1L }

    companion object {
        @Volatile
        private var instance: SheetsQueueStore? = null

        fun get(context: Context): SheetsQueueStore = instance ?: synchronized(this) {
            instance ?: SheetsQueueStore(context.applicationContext).also { instance = it }
        }
    }
}