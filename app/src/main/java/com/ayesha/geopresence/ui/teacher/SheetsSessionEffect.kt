package com.ayesha.geopresence.ui.teacher

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.sheets.SheetsSync

/**
 * Queues a class for Google Sheets when its attendance session runs and ends.
 * It only READS the state of the Take attendance screen. The Bluetooth flow is not changed.
 */
@Composable
fun SheetsSessionEffect(classInfo: ClassInfo, teacher: AppUser) {
    // The same key as TeacherSessionScreen, so this is the same view model
    val viewModel: TeacherSessionViewModel = viewModel(key = "session_${classInfo.id}")
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val running = remember(classInfo.id) { mutableStateOf<ClassSession?>(null) }

    fun finish() {
        val session = running.value ?: return
        running.value = null
        SheetsSync.sessionEnded(context, teacher.uid, classInfo, session.date)
    }

    LaunchedEffect(classInfo.id, state.phase) {
        val session = state.session
        if (state.phase == SessionPhase.RUNNING && session != null) {
            running.value = session
            SheetsSync.sessionStarted(
                context, teacher.uid, classInfo, session.date, session.expiresAtMillis
            )
        } else if (state.phase == SessionPhase.ENDED) {
            finish()
        }
    }

    // Leaving the screen also stops the session, but turning the phone does not
    DisposableEffect(classInfo.id) {
        onDispose {
            if ((context as? Activity)?.isChangingConfigurations != true) finish()
        }
    }
}