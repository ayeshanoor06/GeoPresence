package com.ayesha.geopresence.ui.teacher

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassMarkStatus
import com.ayesha.geopresence.data.repository.ClassRepository
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.data.repository.SectionRepository
import com.ayesha.geopresence.util.Keys
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

data class ClassStat(
    val total: Int,
    val present: Int,
    val late: Int,
    val error: String? = null
) {
    val attended: Int get() = present + late
    val percent: Int get() = if (total == 0) 0 else ((attended * 100.0) / total).roundToInt()
}

sealed interface TeacherDashboardUiState {
    data object Loading : TeacherDashboardUiState
    data class Error(val message: String) : TeacherDashboardUiState
    data class Ready(
        val classes: List<ClassInfo>,
        val stats: Map<String, ClassStat>     // keyed by class id
    ) : TeacherDashboardUiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class TeacherDashboardViewModel : ViewModel() {

    private val classRepository = ClassRepository()
    private val sectionRepository = SectionRepository()
    private val registerRepository = RegisterRepository()

    private val _uiState = MutableStateFlow<TeacherDashboardUiState>(TeacherDashboardUiState.Loading)
    val uiState: StateFlow<TeacherDashboardUiState> = _uiState.asStateFlow()

    private var job: Job? = null
    private var startedFor: String? = null

    fun start(teacherUid: String) {
        if (startedFor == teacherUid) return
        startedFor = teacherUid
        job?.cancel()
        _uiState.value = TeacherDashboardUiState.Loading
        val today = Keys.dateKey()

        job = viewModelScope.launch {
            classRepository.observeTeacherClasses(teacherUid)
                .flatMapLatest { result ->
                    val classes = result.getOrNull()
                    if (classes != null) {
                        statsFlow(classes, today)
                    } else {
                        flowOf<TeacherDashboardUiState>(
                            TeacherDashboardUiState.Error(
                                result.exceptionOrNull()?.localizedMessage
                                    ?: "Could not load your classes."
                            )
                        )
                    }
                }
                .collect { _uiState.value = it }
        }
    }

    fun retry(teacherUid: String) {
        startedFor = null
        start(teacherUid)
    }

    private fun statsFlow(classes: List<ClassInfo>, today: String): Flow<TeacherDashboardUiState> {
        val valid = classes.filter { it.sectionKey.isNotBlank() }
        if (valid.isEmpty()) return flowOf(TeacherDashboardUiState.Ready(classes, emptyMap()))

        val perClass = valid.map { info ->
            combine(
                sectionRepository.observeStudents(info.sectionKey),
                registerRepository.observeMarks(info.id, info.sectionKey)
            ) { students, marks -> info.id to computeStat(students, marks, today) }
        }
        return combine(perClass) { pairs ->
            TeacherDashboardUiState.Ready(classes, pairs.toMap())
        }
    }

    private fun computeStat(
        students: Result<List<AppUser>>,
        marks: Result<List<ClassMark>>,
        today: String
    ): ClassStat {
        val error = students.exceptionOrNull() ?: marks.exceptionOrNull()
        if (error != null) return ClassStat(0, 0, 0, error.localizedMessage ?: "Could not load")

        val ids = students.getOrNull().orEmpty().map { it.uid }.toSet()
        val todays = marks.getOrNull().orEmpty()
            .filter { it.date == today && it.studentUid in ids }
        return ClassStat(
            total = ids.size,
            present = todays.count { it.status == ClassMarkStatus.PRESENT },
            late = 0
        )
    }
}