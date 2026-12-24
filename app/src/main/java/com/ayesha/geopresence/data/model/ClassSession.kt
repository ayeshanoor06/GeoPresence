package com.ayesha.geopresence.data.model

import com.google.firebase.firestore.DocumentSnapshot

enum class SessionStatus { OPEN, CLOSED }

/**
 * One "attendance is open" window for one class on one date.
 * It holds NO secret: the rotating token lives in a separate collection that students cannot read.
 */
data class ClassSession(
    val id: String,
    val classId: String,
    val sectionKey: String,
    val teacherUid: String,
    val teacherName: String,
    val subjectName: String,
    val date: String,                 // yyyy-MM-dd
    val status: SessionStatus,
    val startedAtMillis: Long?,
    val expiresAtMillis: Long
) {
    fun isOpenAt(nowMillis: Long): Boolean =
        status == SessionStatus.OPEN && nowMillis < expiresAtMillis

    companion object {
        /** One session per class per date: restarting the same day re-opens the same document. */
        fun docId(classId: String, dateKey: String) = "${classId}_$dateKey"

        fun fromSnapshot(doc: DocumentSnapshot): ClassSession? {
            if (!doc.exists()) return null
            val status = SessionStatus.entries
                .firstOrNull { it.name == doc.getString("status") } ?: return null
            return ClassSession(
                id = doc.id,
                classId = doc.getString("classId").orEmpty(),
                sectionKey = doc.getString("sectionKey").orEmpty(),
                teacherUid = doc.getString("teacherUid").orEmpty(),
                teacherName = doc.getString("teacherName").orEmpty(),
                subjectName = doc.getString("subjectName").orEmpty(),
                date = doc.getString("date") ?: return null,
                status = status,
                startedAtMillis = doc.getTimestamp("startedAt")?.toDate()?.time,
                expiresAtMillis = doc.getTimestamp("expiresAt")?.toDate()?.time ?: return null
            )
        }
    }
}