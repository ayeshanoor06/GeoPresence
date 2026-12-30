package com.ayesha.geopresence.sheets

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.ayesha.geopresence.data.model.ClassInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** The only entry point to the Google Sheets queue. Every function returns immediately. */
object SheetsSync {

    private const val WORK_NOW = "sheets_sync_now"
    private const val WORK_AFTER_SESSION = "sheets_sync_after_session"
    private const val EDIT_DELAY_MS = 8_000L          // several quick taps become one upload
    private const val AFTER_SESSION_DELAY_MS = 15_000L

    // One task at a time, so the queue sees changes in the order they happened
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** A teacher changed a mark. */
    fun markChanged(context: Context, teacherUid: String, info: ClassInfo, dateKey: String) =
        enqueue(context, teacherUid, info, listOf(dateKey), closesAtMillis = null, EDIT_DELAY_MS)

    /** Attendance is open. It is queued now and sent after it closes, even if the app is killed. */
    fun sessionStarted(
        context: Context, teacherUid: String, info: ClassInfo, dateKey: String, closesAtMillis: Long
    ) = enqueue(context, teacherUid, info, listOf(dateKey), closesAtMillis, EDIT_DELAY_MS)

    /** Attendance was stopped or its time ran out. */
    fun sessionEnded(context: Context, teacherUid: String, info: ClassInfo, dateKey: String) =
        enqueue(
            context, teacherUid, info, listOf(dateKey), System.currentTimeMillis(), EDIT_DELAY_MS
        )

    /** "Send all dates" in the register. */
    fun sendDates(context: Context, teacherUid: String, info: ClassInfo, dates: List<String>) =
        enqueue(context, teacherUid, info, dates, closesAtMillis = null, delayMs = 0L)

    fun retryFailed(context: Context, teacherUid: String) {
        val app = context.applicationContext
        scope.launch {
            SheetsQueueStore.get(app).retryFailed(teacherUid)
            schedule(app, teacherUid, 0L)
        }
    }

    /** Called when the teacher opens the app: starts anything that is still waiting. */
    fun resume(context: Context, teacherUid: String) {
        val app = context.applicationContext
        scope.launch { schedule(app, teacherUid, 0L) }
    }

    private fun enqueue(
        context: Context,
        teacherUid: String,
        info: ClassInfo,
        dates: List<String>,
        closesAtMillis: Long?,
        delayMs: Long
    ) {
        if (dates.isEmpty()) return
        val app = context.applicationContext
        scope.launch {
            SheetsQueueStore.get(app).enqueue(teacherUid, info, dates, closesAtMillis)
            schedule(app, teacherUid, delayMs)
        }
    }

    private fun schedule(context: Context, teacherUid: String, delayMs: Long) {
        if (SheetsConfigStore(context).get(teacherUid) == null) return    // not set up yet
        val now = System.currentTimeMillis()
        val (due, later) = SheetsQueueStore.get(context).items(teacherUid)
            .filter { it.status == SyncStatus.PENDING }
            .partition { it.closesAtMillis <= now }
        if (due.isNotEmpty()) start(context, WORK_NOW, delayMs)
        later.minOfOrNull { it.closesAtMillis }?.let { closesAt ->
            start(context, WORK_AFTER_SESSION, closesAt - now + AFTER_SESSION_DELAY_MS)
        }
    }

    private fun start(context: Context, name: String, delayMs: Long) {
        val request = OneTimeWorkRequestBuilder<SheetsSyncWorker>()
            .setConstraints(
                Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            )
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }
}