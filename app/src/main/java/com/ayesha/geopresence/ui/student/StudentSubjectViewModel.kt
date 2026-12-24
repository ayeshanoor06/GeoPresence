package com.ayesha.geopresence.ui.student

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.repository.ClassRepository
import com.ayesha.geopresence.data.repository.DepartmentRepository
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.util.AppConstants
import com.ayesha.geopresence.util.SubjectStats
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

sealed interface StudentSubjectUiState {
    data object Loading : StudentSubjectUiState
    data class Error(val message: String) : StudentSubjectUiState
    data class Ready(
        val subjects: List<SubjectStats.Subject>,
        val threshold: Int
    ) : StudentSubjectUiState
}

class StudentSubjectViewModel : ViewModel() {

    private val classRepository = ClassRepository()
    private val registerRepository = RegisterRepository()
    private val departmentRepository = DepartmentRepository()

    private val _uiState = MutableStateFlow<StudentSubjectUiState>(StudentSubjectUiState.Loading)
    val uiState: StateFlow<StudentSubjectUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private var startedFor: String? = null

    fun start(user: AppUser) {
        if (startedFor == user.uid) return
        startedFor = user.uid
        job?.cancel()
        _uiState.value = StudentSubjectUiState.Loading

        val sectionKey = user.sectionKey
        if (sectionKey.isNullOrBlank()) {
            _uiState.value = StudentSubjectUiState.Ready(emptyList(), 75)
            return
        }
        val joined = user.createdAtMillis?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate()
        }

        job = viewModelScope.launch {
            val department = withTimeoutOrNull(4_000L) {
                departmentRepository
                    .getDepartment(user.departmentId.ifBlank { AppConstants.DEPARTMENT_ID })
                    .getOrNull()
            }
            combine(
                classRepository.observeSectionClasses(sectionKey),
                registerRepository.observeStudentMarks(user.uid)
            ) { classes, marks ->
                val error = classes.exceptionOrNull() ?: marks.exceptionOrNull()
                val state: StudentSubjectUiState = if (error != null) {
                    StudentSubjectUiState.Error(
                        error.localizedMessage ?: "Could not load your subjects."
                    )
                } else {
                    StudentSubjectUiState.Ready(
                        subjects = SubjectStats.compute(
                            classes = classes.getOrNull().orEmpty(),
                            marks = marks.getOrNull().orEmpty(),
                            semesterStart = department?.semesterStart,
                            holidays = department?.holidays.orEmpty(),
                            joined = joined
                        ),
                        threshold = department?.lowAttendanceThreshold ?: 75
                    )
                }
                state
            }.collect { _uiState.value = it }
        }
    }

    fun retry(user: AppUser) {
        startedFor = null
        start(user)
    }
}