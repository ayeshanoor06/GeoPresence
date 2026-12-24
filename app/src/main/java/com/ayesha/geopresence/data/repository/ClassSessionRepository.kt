package com.ayesha.geopresence.data.repository

import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.data.model.SessionStatus
import com.ayesha.geopresence.util.FirestorePaths
import com.ayesha.geopresence.util.awaitTask
import com.google.android.gms.tasks.Task
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

/**
 * Teacher side of class attendance sessions.
 *
 * Two documents are used for each session:
 *  - classSessions/{classId}_{date}  : public part (status, deadline). Students may read it.
 *  - sessionTokens/{classId}_{date}  : the rotating token. Students can NOT read it; only the
 *    security rules look at it when a student's mark arrives.
 */
class ClassSessionRepository(
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()
) {
    /** Opens (or re-opens) today's session. Needs a server answer, so it fails when offline. */
    suspend fun open(
        teacher: AppUser,
        info: ClassInfo,
        dateKey: String,
        token: String,
        windowMinutes: Int
    ): Result<ClassSession> {
        val id = ClassSession.docId(info.id, dateKey)
        val expiresAt = System.currentTimeMillis() + windowMinutes * 60_000L
        val sessionRef = db.collection(FirestorePaths.CLASS_SESSIONS).document(id)
        val tokenRef = db.collection(FirestorePaths.SESSION_TOKENS).document(id)

        val batch = db.batch()
        batch.set(
            sessionRef,
            hashMapOf<String, Any?>(
                "classId" to info.id,
                "sectionKey" to info.sectionKey,
                "teacherUid" to teacher.uid,
                "teacherName" to teacher.name,
                "subjectName" to info.subjectName,
                "date" to dateKey,
                "status" to SessionStatus.OPEN.name,
                "startedAt" to FieldValue.serverTimestamp(),
                "expiresAt" to Timestamp(Date(expiresAt)),
                "windowMinutes" to windowMinutes
            )
        )
        batch.set(
            tokenRef,
            hashMapOf<String, Any?>(
                "classId" to info.id,
                "sectionKey" to info.sectionKey,
                "teacherUid" to teacher.uid,
                "token" to token,
                "prevToken" to "",
                "updatedAt" to FieldValue.serverTimestamp()
            )
        )
        return confirmed(batch.commit()).map {
            ClassSession(
                id = id,
                classId = info.id,
                sectionKey = info.sectionKey,
                teacherUid = teacher.uid,
                teacherName = teacher.name,
                subjectName = info.subjectName,
                date = dateKey,
                status = SessionStatus.OPEN,
                startedAtMillis = System.currentTimeMillis(),
                expiresAtMillis = expiresAt
            )
        }
    }

    /** Replaces the token. The previous one stays valid for one more round (scan delay). */
    suspend fun rotate(sessionId: String, newToken: String, previousToken: String): Result<Unit> =
        confirmed(
            db.collection(FirestorePaths.SESSION_TOKENS).document(sessionId).update(
                mapOf(
                    "token" to newToken,
                    "prevToken" to previousToken,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            )
        )

    /** Closes the session; students can no longer mark. */
    suspend fun close(sessionId: String): Result<Unit> =
        confirmed(
            db.collection(FirestorePaths.CLASS_SESSIONS).document(sessionId)
                .update("status", SessionStatus.CLOSED.name)
        )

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