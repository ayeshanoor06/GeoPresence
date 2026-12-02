package com.ayesha.geopresence.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.AttendanceRecord
import com.ayesha.geopresence.data.model.AttendanceStatus
import com.ayesha.geopresence.data.model.MockGpsLog
import com.ayesha.geopresence.data.model.UserRole
import com.ayesha.geopresence.data.model.UserStatus
import com.ayesha.geopresence.data.repository.AdminRepository
import com.ayesha.geopresence.util.Keys
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

data class AdminStats(
    val totalStudents: Int,
    val totalTeachers: Int,
    val pendingTeachers: Int,
    val presentStudents: Int,
    val lateStudents: Int,
    val notArrivedStudents: Int,
    val teachersPresent: Int,
    val onCampusNow: Int,
    val fakeGpsToday: Int
) {
    /** Share of active students who have arrived today (present + late). */
    val studentPercent: Int
        get() = if (totalStudents == 0) 0
        else (((presentStudents + lateStudents) * 100.0) / totalStudents).roundToInt()
}

sealed interface AdminDashboardUiState {
    data object Loading : AdminDashboardUiState
    data class Error(val message: String) : AdminDashboardUiState
    data class Ready(val stats: AdminStats) : AdminDashboardUiState
}

class AdminDashboardViewModel : ViewModel() {

    private val repository = AdminRepository()

    private val _uiState = MutableStateFlow<AdminDashboardUiState>(AdminDashboardUiState.Loading)
    val uiState: StateFlow<AdminDashboardUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = viewModelScope.launch {
            combine(
                repository.observeUsers(),
                repository.observeAttendance(Keys.dateKey()),
                repository.observeMockLogs()
            ) { users, attendance, logs ->
                buildState(users, attendance, logs)
            }.collect { _uiState.value = it }
        }
    }

    fun retry() {
        job?.cancel()
        job = null
        _uiState.value = AdminDashboardUiState.Loading
        start()
    }

    private fun buildState(
        users: Result<List<AppUser>>,
        attendance: Result<List<AttendanceRecord>>,
        logs: Result<List<MockGpsLog>>
    ): AdminDashboardUiState {
        val error = users.exceptionOrNull()
            ?: attendance.exceptionOrNull()
            ?: logs.exceptionOrNull()
        if (error != null) {
            return AdminDashboardUiState.Error(
                error.localizedMessage ?: "Could not load the dashboard."
            )
        }

        val allUsers = users.getOrNull().orEmpty()
        val students = allUsers.filter {
            it.role == UserRole.STUDENT && it.status == UserStatus.ACTIVE
        }
        val teachers = allUsers.filter {
            it.role == UserRole.TEACHER && it.status == UserStatus.ACTIVE
        }
        val pending = allUsers.count {
            it.role == UserRole.TEACHER && it.status == UserStatus.PENDING
        }
        val studentIds = students.map { it.uid }.toSet()
        val teacherIds = teachers.map { it.uid }.toSet()

        val records = attendance.getOrNull().orEmpty()
        val studentRecords = records.filter { it.userId in studentIds }
        val present = studentRecords.count { it.status == AttendanceStatus.PRESENT }
        val late = studentRecords.count { it.status == AttendanceStatus.LATE }
        val teachersPresent = records.count {
            it.userId in teacherIds && it.status != AttendanceStatus.ABSENT
        }
        val onCampus = records.count {
            (it.userId in studentIds || it.userId in teacherIds) &&
                    it.entryTime != null && it.exitTime == null &&
                    it.status != AttendanceStatus.ABSENT
        }

        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val fakeToday = logs.getOrNull().orEmpty().count {
            Instant.ofEpochMilli(it.timestampMillis).atZone(zone).toLocalDate() == today
        }

        return AdminDashboardUiState.Ready(
            AdminStats(
                totalStudents = students.size,
                totalTeachers = teachers.size,
                pendingTeachers = pending,
                presentStudents = present,
                lateStudents = late,
                notArrivedStudents = (students.size - present - late).coerceAtLeast(0),
                teachersPresent = teachersPresent,
                onCampusNow = onCampus,
                fakeGpsToday = fakeToday
            )
        )
    }
}