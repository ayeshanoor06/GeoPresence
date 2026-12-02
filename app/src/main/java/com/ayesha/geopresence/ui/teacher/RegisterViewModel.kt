package com.ayesha.geopresence.ui.teacher

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassMarkStatus
import com.ayesha.geopresence.data.model.Department
import com.ayesha.geopresence.data.repository.DepartmentRepository
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.data.repository.SectionRepository
import com.ayesha.geopresence.util.AppConstants
import com.ayesha.geopresence.util.RegisterDates
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

enum class CellState { PRESENT, ABSENT, PENDING, NOT_ENROLLED }

data class RegisterRow(
    val student: AppUser,
    val cells: List<CellState>,
    val marks: List<ClassMark?>
) {
    val held: Int get() = cells.count { it == CellState.PRESENT || it == CellState.ABSENT }
    val attended: Int get() = cells.count { it == CellState.PRESENT }
    val percent: Int get() = if (held == 0) 0 else ((attended * 100.0) / held).roundToInt()
}

sealed interface RegisterUiState {
    data object Loading : RegisterUiState
    data class Error(val message: String) : RegisterUiState
    data class Ready(val dates: List<LocalDate>, val rows: List<RegisterRow>) : RegisterUiState
}

class RegisterViewModel : ViewModel() {

    private val sectionRepository = SectionRepository()
    private val registerRepository = RegisterRepository()
    private val departmentRepository = DepartmentRepository()

    private val _uiState = MutableStateFlow<RegisterUiState>(RegisterUiState.Loading)
    val uiState: StateFlow<RegisterUiState> = _uiState.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private var started = false
    private var teacher: AppUser? = null
    private var classInfo: ClassInfo? = null

    fun start(info: ClassInfo, teacher: AppUser) {
        if (started) return
        started = true
        this.teacher = teacher
        this.classInfo = info

        viewModelScope.launch {
            val department = withTimeoutOrNull(4_000L) {
                departmentRepository
                    .getDepartment(info.departmentId.ifBlank { AppConstants.DEPARTMENT_ID })
                    .getOrNull()
            }
            combine(
                sectionRepository.observeStudents(info.sectionKey),
                registerRepository.observeMarks(info.id, info.sectionKey)
            ) { students, marks ->
                build(info, department, students, marks)
            }.collect { _uiState.value = it }
        }
    }

    private fun build(
        info: ClassInfo,
        department: Department?,
        students: Result<List<AppUser>>,
        marks: Result<List<ClassMark>>
    ): RegisterUiState {
        val error = students.exceptionOrNull() ?: marks.exceptionOrNull()
        if (error != null) {
            return RegisterUiState.Error(error.localizedMessage ?: "Could not load the register.")
        }

        val markList = marks.getOrNull().orEmpty()
        val byKey = markList.associateBy { it.studentUid to it.date }
        val markDates = markList
            .mapNotNull { runCatching { LocalDate.parse(it.date) }.getOrNull() }
            .toSet()

        val dates = RegisterDates.columns(
            info = info,
            semesterStart = department?.semesterStart,
            holidays = department?.holidays.orEmpty(),
            markDates = markDates
        )

        val now = LocalDateTime.now()
        val classEnd = RegisterDates.parseTime(info.endTime, LocalTime.of(23, 59))
        val zone = ZoneId.systemDefault()

        val rows = students.getOrNull().orEmpty()
            .sortedBy { it.universityId.lowercase() }
            .map { student ->
                val joined = student.createdAtMillis
                    ?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                val rowMarks = dates.map { byKey[student.uid to it.toString()] }
                val cells = dates.mapIndexed { i, date ->
                    cellState(rowMarks[i], date, joined, classEnd, now)
                }
                RegisterRow(student, cells, rowMarks)
            }

        return RegisterUiState.Ready(dates, rows)
    }

    private fun cellState(
        mark: ClassMark?,
        date: LocalDate,
        joined: LocalDate?,
        classEnd: LocalTime,
        now: LocalDateTime
    ): CellState = when {
        mark != null ->
            if (mark.status == ClassMarkStatus.PRESENT) CellState.PRESENT else CellState.ABSENT
        joined != null && date.isBefore(joined) -> CellState.NOT_ENROLLED
        date.isBefore(now.toLocalDate()) -> CellState.ABSENT
        date == now.toLocalDate() && now.toLocalTime().isAfter(classEnd) -> CellState.ABSENT
        else -> CellState.PENDING
    }

    /** The teacher tapped a box: tick becomes cross, cross (or blank) becomes tick. */
    fun toggle(row: RegisterRow, index: Int, date: LocalDate) {
        val t = teacher ?: return
        val info = classInfo ?: return
        val current = row.cells[index]
        if (current == CellState.NOT_ENROLLED || date.isAfter(LocalDate.now())) return

        val newStatus = if (current == CellState.PRESENT) ClassMarkStatus.ABSENT
        else ClassMarkStatus.PRESENT

        viewModelScope.launch {
            val result = registerRepository.setMark(
                teacher = t,
                info = info,
                student = row.student,
                dateKey = date.toString(),
                status = newStatus,
                existing = row.marks[index]
            )
            val label = if (newStatus == ClassMarkStatus.PRESENT) "present" else "absent"
            val day = date.format(DateTimeFormatter.ofPattern("d MMM"))
            _message.value = result.fold(
                onSuccess = { saved ->
                    "${row.student.name}: $label on $day" + if (saved) "" else " (will sync when online)"
                },
                onFailure = { "Could not save: ${it.localizedMessage ?: "unknown error"}" }
            )
        }
    }

    fun messageShown() {
        _message.value = null
    }
}