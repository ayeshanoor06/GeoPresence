package com.ayesha.geopresence.data.repository

import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.AttendanceSource
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassMarkStatus
import com.ayesha.geopresence.sheets.SheetsSync
import com.ayesha.geopresence.util.FirestorePaths
import com.ayesha.geopresence.util.awaitTask
import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull

class RegisterRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    /**
     * Live marks of one class. The sectionKey filter is required so Firestore's security
     * rules can prove the teacher is allowed to read every result of this query.
     */
    fun observeMarks(classId: String, sectionKey: String): Flow<Result<List<ClassMark>>> =
        callbackFlow {
            val registration = db.collection(FirestorePaths.CLASS_ATTENDANCE)
                .whereEqualTo("sectionKey", sectionKey)
                .whereEqualTo("classId", classId)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        trySend(Result.failure(error))
                        return@addSnapshotListener
                    }
                    val marks = snapshot?.documents
                        ?.mapNotNull { ClassMark.fromSnapshot(it) }
                        .orEmpty()
                    trySend(Result.success(marks))
                }
            awaitClose { registration.remove() }
        }

    /** Live marks of ONE student across all their classes (a student may read only their own). */
    fun observeStudentMarks(studentUid: String): Flow<Result<List<ClassMark>>> = callbackFlow {
        val registration = db.collection(FirestorePaths.CLASS_ATTENDANCE)
            .whereEqualTo("studentUid", studentUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                val marks = snapshot?.documents
                    ?.mapNotNull { ClassMark.fromSnapshot(it) }
                    .orEmpty()
                trySend(Result.success(marks))
            }
        awaitClose { registration.remove() }
    }

    /** The teacher taps a box. Result value: true = saved on the server, false = queued offline. */
    suspend fun setMark(
        teacher: AppUser,
        info: ClassInfo,
        student: AppUser,
        dateKey: String,
        status: ClassMarkStatus,
        existing: ClassMark?,
        reason: String = ""
    ): Result<Boolean> {
        val suffix = if (reason.isBlank()) "" else ": $reason"
        val ref = db.collection(FirestorePaths.CLASS_ATTENDANCE)
            .document(ClassMark.docId(info.id, dateKey, student.uid))

        val task: Task<Void> = if (existing != null) {
            ref.update(
                mapOf(
                    "status" to status.name,
                    "source" to AttendanceSource.MANUAL.name,
                    "method" to "MANUAL_EDIT",
                    "markedAt" to Timestamp.now(),
                    "overriddenBy" to teacher.uid,
                    "note" to "Edited by ${teacher.name}$suffix"
                )
            )
        } else {
            ref.set(
                hashMapOf<String, Any?>(
                    "classId" to info.id,
                    "sectionKey" to info.sectionKey,
                    "date" to dateKey,
                    "studentUid" to student.uid,
                    "studentName" to student.name,
                    "universityId" to student.universityId,
                    "status" to status.name,
                    "source" to AttendanceSource.MANUAL.name,
                    "method" to "MANUAL_EDIT",
                    "markedAt" to Timestamp.now(),
                    "roomId" to null,
                    "overriddenBy" to teacher.uid,
                    "note" to "Marked by ${teacher.name}$suffix"
                )
            )
        }

        // Queue this class and date for the teacher's Google Sheet (also works offline)
        SheetsSync.markChanged(db.app.applicationContext, teacher.uid, info, dateKey)

        var completed = false
        return try {
            withTimeoutOrNull(6_000L) {
                task.awaitTask()
                completed = true
            }
            Result.success(completed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}