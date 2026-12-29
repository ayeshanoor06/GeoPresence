package com.ayesha.geopresence.sheets

import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.AttendanceSource
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.util.RegisterDates
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One student on one class date. The Google Sheet and the CSV file use the same columns. */
data class AttendanceRow(
    val date: String,
    val className: String,
    val classCode: String,
    val section: String,
    val rollNo: String,
    val studentName: String,
    val status: String,          // PRESENT, ABSENT or NOT MARKED
    val origin: String,          // BLE, MANUAL or NONE (nobody marked this student)
    val teacherEdited: String,   // YES when a teacher changed a mark that already existed
    val changedBy: String,
    val note: String,
    val markedAt: String,
    val sessionId: String,
    val studentId: String
)

object AttendanceExport {

    const val NOT_MARKED = "NOT MARKED"

    private val stamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    /** Name (used in the JSON) to heading (used in the CSV), in column order. */
    private val columns: List<Triple<String, String, (AttendanceRow) -> String>> = listOf(
        Triple("date", "Date") { it.date },
        Triple("className", "Class") { it.className },
        Triple("classCode", "Code") { it.classCode },
        Triple("section", "Section") { it.section },
        Triple("rollNo", "Roll no") { it.rollNo },
        Triple("studentName", "Student") { it.studentName },
        Triple("status", "Status") { it.status },
        Triple("origin", "Origin") { it.origin },
        Triple("teacherEdited", "Teacher edited") { it.teacherEdited },
        Triple("changedBy", "Changed by") { it.changedBy },
        Triple("note", "Note") { it.note },
        Triple("markedAt", "Marked at") { it.markedAt },
        Triple("sessionId", "Session ID") { it.sessionId },
        Triple("studentId", "Student ID") { it.studentId }
    )

    /** True when a student without a mark counts as absent, the same rule as the register. */
    fun isClosed(
        info: ClassInfo,
        dateKey: String,
        closesAtMillis: Long,
        now: LocalDateTime = LocalDateTime.now()
    ): Boolean {
        val nowMillis = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (closesAtMillis > 0L) return closesAtMillis <= nowMillis
        val date = runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: return false
        val classEnd = RegisterDates.parseTime(info.endTime, LocalTime.of(23, 59))
        return date.isBefore(now.toLocalDate()) ||
                (date == now.toLocalDate() && now.toLocalTime().isAfter(classEnd))
    }

    /** One row for every enrolled student on one date. */
    fun rows(
        info: ClassInfo,
        dateKey: String,
        students: List<AppUser>,
        marksByStudent: Map<String, ClassMark>,
        closed: Boolean
    ): List<AttendanceRow> {
        val zone = ZoneId.systemDefault()
        return students.sortedBy { it.universityId.lowercase() }.mapNotNull { student ->
            val mark = marksByStudent[student.uid]
            val joined = student.createdAtMillis
                ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }
            if (mark == null && joined != null && dateKey < joined) return@mapNotNull null

            val manual = mark?.source == AttendanceSource.MANUAL
            val edited = manual &&
                    (mark.fromBle || mark.note?.startsWith("Edited by") == true)
            AttendanceRow(
                date = dateKey,
                className = info.title,
                classCode = info.subjectCode,
                section = info.sectionLabel,
                rollNo = student.universityId,
                studentName = student.name,
                status = mark?.status?.name ?: if (closed) "ABSENT" else NOT_MARKED,
                origin = when {
                    mark == null -> "NONE"
                    mark.fromBle -> "BLE"
                    else -> "MANUAL"
                },
                teacherEdited = if (edited) "YES" else "NO",
                changedBy = when {
                    !manual -> ""
                    mark.overriddenBy == info.teacherId -> info.teacherName
                    else -> mark.overriddenBy.orEmpty()
                },
                note = mark?.note.orEmpty(),
                markedAt = mark?.markedAtMillis
                    ?.let { stamp.withZone(zone).format(Instant.ofEpochMilli(it)) }.orEmpty(),
                sessionId = ClassSession.docId(info.id, dateKey),
                studentId = student.uid
            )
        }
    }

    /** Each class gets its own tab in the Google Sheet. */
    fun tabName(info: ClassInfo): String = "${info.title} S${info.semester}-${info.section}"

    fun toJson(rows: List<AttendanceRow>): JSONArray {
        val array = JSONArray()
        rows.forEach { row ->
            val item = JSONObject()
            columns.forEach { (name, _, value) -> item.put(name, value(row)) }
            array.put(item)
        }
        return array
    }

    /** CSV that Excel and Google Sheets both open correctly. */
    fun toCsv(rows: List<AttendanceRow>): String = buildString {
        append('\uFEFF')     // tells Excel that the file is UTF-8
        append(columns.joinToString(",") { escape(it.second) }).append("\r\n")
        rows.forEach { row ->
            append(columns.joinToString(",") { escape(it.third(row)) }).append("\r\n")
        }
    }

    private fun escape(value: String): String {
        // A name that starts like a formula must stay text when the file is opened
        val safe = if (value.firstOrNull() in listOf('=', '+', '-', '@', '\t', '\r')) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}