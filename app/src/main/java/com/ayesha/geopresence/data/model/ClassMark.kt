package com.ayesha.geopresence.data.model

import com.google.firebase.firestore.DocumentSnapshot

enum class ClassMarkStatus { PRESENT, ABSENT }

/** One cell of a class register: one student, one class, one date. */
data class ClassMark(
    val id: String,
    val classId: String,
    val studentUid: String,
    val sectionKey: String,
    val date: String,                    // yyyy-MM-dd
    val status: ClassMarkStatus,
    val source: AttendanceSource,        // AUTO (room check) or MANUAL (teacher tap)
    val markedAtMillis: Long?,
    val overriddenBy: String?,
    val note: String?,
    val fromBle: Boolean = false         // stays true after a teacher edits a Bluetooth mark
){
    companion object {
        fun docId(classId: String, dateKey: String, studentUid: String) =
            "${classId}_${dateKey}_$studentUid"

        fun fromSnapshot(doc: DocumentSnapshot): ClassMark? {
            if (!doc.exists()) return null
            val status = ClassMarkStatus.entries
                .firstOrNull { it.name == doc.getString("status") } ?: return null
            return ClassMark(
                id = doc.id,
                classId = doc.getString("classId").orEmpty(),
                studentUid = doc.getString("studentUid").orEmpty(),
                sectionKey = doc.getString("sectionKey").orEmpty(),
                date = doc.getString("date") ?: return null,
                status = status,
                source = AttendanceSource.entries
                    .firstOrNull { it.name == doc.getString("source") } ?: AttendanceSource.AUTO,
                markedAtMillis = doc.getTimestamp("markedAt")?.toDate()?.time,
                overriddenBy = doc.getString("overriddenBy"),
                note = doc.getString("note"),
                // An edit changes "method" but leaves the check-in's sessionId in the document
                fromBle = doc.getString("method") == "BLE" || doc.getString("sessionId") != null
            )
        }
    }
}