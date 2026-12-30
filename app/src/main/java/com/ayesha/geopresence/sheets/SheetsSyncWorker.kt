package com.ayesha.geopresence.sheets

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.util.FirestorePaths
import com.ayesha.geopresence.util.awaitTask
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Sends every waiting class and date to the signed-in teacher's Google Sheet. */
class SheetsSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    private val queue = SheetsQueueStore.get(context)
    private val db = FirebaseFirestore.getInstance()

    override suspend fun doWork(): Result = oneAtATime.withLock {
        // Signed out or not set up: the rows stay in the queue and are sent later
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return@withLock Result.success()
        val config = SheetsConfigStore(applicationContext).get(uid)
            ?: return@withLock Result.success()

        val now = System.currentTimeMillis()
        val due = queue.items(uid)
            .filter { it.status == SyncStatus.PENDING && it.closesAtMillis <= now }
            .sortedBy { it.date }
        val classes = HashMap<String, ClassInfo?>()
        val students = HashMap<String, List<AppUser>>()

        for ((index, item) in due.withIndex()) {
            val reply = sendItem(config, item, classes, students)
            when {
                reply is SheetsReply.Ok -> queue.finish(item, SyncStatus.SYNCED, 0, null)

                reply is SheetsReply.Failed && reply.retry -> {
                    val attempts = item.attempts + 1
                    val status = if (attempts >= MAX_ATTEMPTS) SyncStatus.FAILED else SyncStatus.PENDING
                    queue.finish(item, status, attempts, reply.message)
                    return@withLock Result.retry()      // WorkManager waits longer each time
                }

                reply is SheetsReply.Failed && reply.setup -> {
                    // A wrong URL or token fails for every row, so do not try the others
                    due.drop(index).forEach {
                        queue.finish(it, SyncStatus.FAILED, it.attempts, reply.message)
                    }
                    return@withLock Result.success()
                }

                reply is SheetsReply.Failed ->
                    queue.finish(item, SyncStatus.FAILED, item.attempts, reply.message)
            }
        }
        Result.success()
    }

    private suspend fun sendItem(
        config: SheetsConfig,
        item: SyncItem,
        classes: HashMap<String, ClassInfo?>,
        students: HashMap<String, List<AppUser>>
    ): SheetsReply {
        val rows: List<AttendanceRow>
        val info: ClassInfo
        try {
            val loaded = withTimeoutOrNull(READ_TIMEOUT_MS) {
                val classInfo = classes.getOrPut(item.classId) { loadClass(item.classId) }
                    ?: return@withTimeoutOrNull null to emptyList<AttendanceRow>()
                val roster = students.getOrPut(classInfo.sectionKey) { loadStudents(classInfo.sectionKey) }
                val marks = loadMarks(classInfo, item.date).associateBy { it.studentUid }
                val closed = AttendanceExport.isClosed(classInfo, item.date, item.closesAtMillis)
                classInfo to AttendanceExport.rows(classInfo, item.date, roster, marks, closed)
            } ?: return temporary("Firestore did not answer in time.")
            info = loaded.first ?: return permanent("This class no longer exists.")
            rows = loaded.second
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            val message = e.localizedMessage ?: "Could not read the attendance."
            return if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) permanent(message)
            else temporary(message)
        }
        if (rows.isEmpty()) return permanent("No students were enrolled on this date.")

        var reply: SheetsReply = SheetsReply.Ok("")
        for (part in rows.chunked(MAX_ROWS_PER_REQUEST)) {
            reply = SheetsClient.upsert(config, AttendanceExport.tabName(info), part)
            if (reply !is SheetsReply.Ok) break
        }
        return reply
    }

    // Source.SERVER: never build a sheet from an old copy on the phone. Edits that are still
    // waiting on this phone are included by Firestore.
    private suspend fun loadClass(classId: String): ClassInfo? =
        ClassInfo.fromSnapshot(
            db.collection(FirestorePaths.CLASSES).document(classId).get(Source.SERVER).awaitTask()
        )

    private suspend fun loadStudents(sectionKey: String): List<AppUser> =
        db.collection(FirestorePaths.USERS)
            .whereEqualTo("role", "STUDENT")
            .whereEqualTo("sectionKey", sectionKey)
            .get(Source.SERVER).awaitTask()
            .documents.mapNotNull { AppUser.fromSnapshot(it) }

    private suspend fun loadMarks(info: ClassInfo, date: String): List<ClassMark> =
        db.collection(FirestorePaths.CLASS_ATTENDANCE)
            .whereEqualTo("sectionKey", info.sectionKey)
            .whereEqualTo("classId", info.id)
            .whereEqualTo("date", date)
            .get(Source.SERVER).awaitTask()
            .documents.mapNotNull { ClassMark.fromSnapshot(it) }

    private fun temporary(message: String) = SheetsReply.Failed(message, retry = true, setup = false)
    private fun permanent(message: String) = SheetsReply.Failed(message, retry = false, setup = false)

    private companion object {
        val oneAtATime = Mutex()
        const val MAX_ATTEMPTS = 10
        const val READ_TIMEOUT_MS = 20_000L
        const val MAX_ROWS_PER_REQUEST = 400
    }
}