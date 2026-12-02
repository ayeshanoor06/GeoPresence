package com.ayesha.geopresence.util

import com.ayesha.geopresence.data.model.ClassInfo
import java.time.LocalDate
import java.time.LocalTime
import java.util.TreeSet

object RegisterDates {

    private const val MAX_LOOKBACK_DAYS = 200L

    /**
     * Every date the class actually runs, from the semester start up to today,
     * oldest first. A new day automatically becomes a new column. Holidays are skipped,
     * and any date that already has a mark (for example a make-up class) is always included.
     */
    fun columns(
        info: ClassInfo,
        semesterStart: String?,
        holidays: List<String>,
        markDates: Set<LocalDate>,
        today: LocalDate = LocalDate.now()
    ): List<LocalDate> {
        val holidaySet = holidays.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet()

        val base = semesterStart?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: markDates.minOrNull()
            ?: today
        val lowerBound = today.minusDays(MAX_LOOKBACK_DAYS)
        val from = if (base.isBefore(lowerBound)) lowerBound else base

        val dates = TreeSet<LocalDate>()
        var day = from
        while (!day.isAfter(today)) {
            if (info.runsOn(day.dayOfWeek) && day !in holidaySet) dates.add(day)
            day = day.plusDays(1)
        }
        dates.addAll(markDates)
        return dates.toList()
    }

    fun parseTime(value: String, fallback: LocalTime): LocalTime =
        runCatching { LocalTime.parse(value) }.getOrDefault(fallback)
}