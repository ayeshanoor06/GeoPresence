package com.ayesha.geopresence.notifications

import android.content.Context
import java.time.LocalDate

class LowAttendanceAlertStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("low_attendance_alerts", Context.MODE_PRIVATE)

    fun wasSent(classId: String, dateKey: String): Boolean =
        (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).contains("$classId|$dateKey")

    fun markSent(classId: String, dateKey: String) {
        val all = HashSet(prefs.getStringSet(KEY, emptySet()) ?: emptySet())
        all.add("$classId|$dateKey")
        val cutoff = LocalDate.now().minusDays(7).toString()
        all.removeAll { it.substringAfterLast('|') < cutoff }   // keep only the last week
        prefs.edit().putStringSet(KEY, all).apply()
    }

    private companion object {
        const val KEY = "sent"
    }
}