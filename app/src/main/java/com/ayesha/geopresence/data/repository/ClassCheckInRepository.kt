package com.ayesha.geopresence.data.repository

import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.AttendanceSource
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.data.model.SessionStatus
import com.ayesha.geopresence.util.FirestorePaths
import com.ayesha.geopresence.util.awaitTask
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Student side of class attendance sessions.
 * The student can read the public session document, but never the secret token.
 */
class ClassCheckInRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    /** Live list of attendance sessions that are currently open for this section. */
    fun observeOpenSessions(sectionKey: String): Flow<Result<List<ClassSession>>> = callbackFlow {
        val registration = db.collection(FirestorePaths.CLASS_SESSIONS)
            .whereEqualTo("sectionKey", sectionKey)
            .whereEqualTo("status", SessionStatus.OPEN.name)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                val sessions = snapshot?.documents
                    ?.mapNotNull { ClassSession.fromSnapshot(it) }
                    .orEmpty()
                trySend(Result.success(sessions))
            }
        awaitClose { registration.remove() }
    }

    /**
     * The student's phone marks the student present. The security rules accept this only while
     * the session is open and only with the teacher's current (or previous) token.
     */
    suspend fun markPresent(
        student: AppUser,
        session: ClassSession,
        token: String,
        signalDbm: Int
    ): Result<Unit> {
        val ref = db.collection(FirestorePaths.CLASS_ATTENDANCE)
            .document(ClassMark.docId(session.classId, session.date, student.uid))
        val task = ref.set(
            hashMapOf<String, Any?>(
                "classId" to session.classId,
                "sectionKey" to session.sectionKey,
                "date" to session.date,
                "studentUid" to student.uid,
                "studentName" to student.name,
                "universityId" to student.universityId,
                "status" to "PRESENT",
                "source" to AttendanceSource.AUTO.name,
                "method" to "BLE",
                "markedAt" to FieldValue.serverTimestamp(),
                "sessionId" to session.id,
                "token" to token,
                "signalDbm" to signalDbm
            )
        )
        return confirmed(task)
    }

    /** Waits for the SERVER to accept the write. A queued offline write counts as a failure. */
    private suspend fun confirmed(task: Task<Void>): Result<Unit> {
        var done = false
        return try {
            withTimeoutOrNull(CONFIRM_TIMEOUT_MS) {
                task.awaitTask()
                done = true
            }
            if (done) Result.success(Unit)
            else Result.failure(
                IllegalStateException("No connection to the server. Check the internet and try again.")
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private companion object {
        const val CONFIRM_TIMEOUT_MS = 8_000L
    }
}