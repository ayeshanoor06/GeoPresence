package com.ayesha.geopresence.ui.teacher

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassMarkStatus
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.data.repository.SectionRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.time.LocalDate

data class StudentRow(val student: AppUser, val mark: ClassMark?) {
    val status: ClassMarkStatus get() = mark?.status ?: ClassMarkStatus.ABSENT
}

sealed interface ClassDetailUiState {
    data object Loading : ClassDetailUiState
    data class Error(val message: String) : ClassDetailUiState
    data class Ready(val date: LocalDate, val rows: List<StudentRow>) : ClassDetailUiState
}

class ClassDetailViewModel : ViewModel() {

    private val sectionRepository = SectionRepository()
    private val registerRepository = RegisterRepository()

    private val _date = MutableStateFlow(LocalDate.now())
    val date: StateFlow<LocalDate> = _date.asStateFlow()

    private val _uiState = MutableStateFlow<ClassDetailUiState>(ClassDetailUiState.Loading)
    val uiState: StateFlow<ClassDetailUiState> = _uiState.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private var started = false
    private var teacher: AppUser? = null
    private var classInfo: ClassInfo? = null

    fun start(classInfo: ClassInfo, teacher: AppUser) {
        if (started) return
        started = true
        this.teacher = teacher
        this.classInfo = classInfo

        viewModelScope.launch {
            combine(
                sectionRepository.observeStudents(classInfo.sectionKey),
                registerRepository.observeMarks(classInfo.id, classInfo.sectionKey),
                _date
            ) { students, marks, date ->
                val error = students.exceptionOrNull() ?: marks.exceptionOrNull()
                if (error != null) {
                    ClassDetailUiState.Error(
                        error.localizedMessage ?: "Could not load this class."
                    )
                } else {
                    val dateKey = date.toString()
                    val byStudent = marks.getOrNull().orEmpty()
                        .filter { it.date == dateKey }
                        .associateBy { it.studentUid }
                    val rows = students.getOrNull().orEmpty()
                        .map { StudentRow(it, byStudent[it.uid]) }
                    ClassDetailUiState.Ready(date, rows)
                }
            }.collect { _uiState.value = it }
        }
    }

    fun previousDay() { _date.value = _date.value.minusDays(1) }

    fun nextDay() {
        if (_date.value.isBefore(LocalDate.now())) _date.value = _date.value.plusDays(1)
    }

    fun override(row: StudentRow, status: ClassMarkStatus, reason: String) {
        val t = teacher ?: return
        val info = classInfo ?: return
        if (_saving.value) return
        viewModelScope.launch {
            _saving.value = true
            val result = registerRepository.setMark(
                teacher = t,
                info = info,
                student = row.student,
                dateKey = _date.value.toString(),
                status = status,
                existing = row.mark,
                reason = reason
            )
            _saving.value = false
            val label = status.name.lowercase().replaceFirstChar { it.uppercase() }
            _message.value = result.fold(
                onSuccess = { saved ->
                    "${row.student.name} marked $label" + if (saved) "" else " (will sync when online)"
                },
                onFailure = { "Could not save: ${it.localizedMessage ?: "unknown error"}" }
            )
        }
    }

    fun messageShown() { _message.value = null }
}