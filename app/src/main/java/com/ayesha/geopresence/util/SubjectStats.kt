package com.ayesha.geopresence.util

import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassMarkStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.math.roundToInt

/** Per-subject attendance of one student, counted the same way as the teacher's register. */
object SubjectStats {

    data class Subject(val info: ClassInfo, val held: Int, val attended: Int) {
        val percent: Int get() = if (held == 0) 0 else ((attended * 100.0) / held).roundToInt()
    }

    fun compute(
        classes: List<ClassInfo>,
        marks: List<ClassMark>,
        semesterStart: String?,
        holidays: List<String>,
        joined: LocalDate?,
        now: LocalDateTime = LocalDateTime.now()
    ): List<Subject> {
        val today = now.toLocalDate()
        return classes.map { info ->
            val mine = marks.filter { it.classId == info.id }
            val byDate = mine.associateBy { it.date }
            val markDates = mine
                .mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
                .toSet()
            val dates = RegisterDates.columns(info, semesterStart, holidays, markDates, today)
            val classEnd = RegisterDates.parseTime(info.endTime, LocalTime.of(23, 59))

            var held = 0
            var attended = 0
            for (date in dates) {
                val mark = byDate[date.toString()]
                val counts = when {
                    mark != null -> true
                    joined != null && date.isBefore(joined) -> false
                    date.isBefore(today) -> true
                    date == today && now.toLocalTime().isAfter(classEnd) -> true
                    else -> false
                }
                if (!counts) continue
                held++
                if (mark?.status == ClassMarkStatus.PRESENT) attended++
            }
            Subject(info, held, attended)
        }
    }
}