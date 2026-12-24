package com.ayesha.geopresence.ui.teacher

import android.app.Application
import android.bluetooth.le.AdvertiseSettings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.ble.BleAdvertiser
import com.ayesha.geopresence.ble.BlePhoneInfo
import com.ayesha.geopresence.ble.PhoneBleInfo
import com.ayesha.geopresence.ble.SessionToken
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.data.model.ClassMarkStatus
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.data.repository.ClassSessionRepository
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.data.repository.SectionRepository
import com.ayesha.geopresence.util.Keys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SessionPhase { IDLE, STARTING, RUNNING, ENDED, FAILED }

/** One student who is already marked present for today. */
data class MarkedStudent(
    val uid: String,
    val name: String,
    val universityId: String,
    val markedAtMillis: Long?
)

data class SessionUiState(
    val phase: SessionPhase = SessionPhase.IDLE,
    val session: ClassSession? = null,
    val secondsLeft: Int = 0,
    val windowSeconds: Int = SessionToken.WINDOW_MINUTES * 60,
    val rotations: Int = 0,
    val rotationWarning: Boolean = false,
    val txLevel: Int = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
    val error: String? = null,
    val endNote: String? = null,
    val totalStudents: Int = 0,
    val marked: List<MarkedStudent> = emptyList(),
    val listError: String? = null,
    val phone: PhoneBleInfo
)

class TeacherSessionViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val advertiser = BleAdvertiser(application)
    private val sessions = ClassSessionRepository()
    private val registers = RegisterRepository()
    private val sections = SectionRepository()

    private val _state = MutableStateFlow(SessionUiState(phone = BlePhoneInfo.read(application)))
    val state: StateFlow<SessionUiState> = _state.asStateFlow()

    private var info: ClassInfo? = null
    private var teacher: AppUser? = null
    private var runJob: Job? = null
    private var watchJob: Job? = null
    private var stopRequested = false

    fun refreshPhone() = _state.update { it.copy(phone = BlePhoneInfo.read(app)) }

    fun setTxLevel(level: Int) {
        if (_state.value.phase == SessionPhase.RUNNING) return   // changes apply to the next session
        _state.update { it.copy(txLevel = level) }
    }

    /** Starts watching who is already marked present today (works before and after the session). */
    fun bind(classInfo: ClassInfo, teacher: AppUser) {
        if (info?.id == classInfo.id && watchJob?.isActive == true) return
        this.info = classInfo
        this.teacher = teacher
        watchJob?.cancel()
        watchJob = viewModelScope.launch {
            combine(
                sections.observeStudents(classInfo.sectionKey),
                registers.observeMarks(classInfo.id, classInfo.sectionKey)
            ) { students, marks ->
                val error = students.exceptionOrNull() ?: marks.exceptionOrNull()
                if (error != null) {
                    _state.update {
                        it.copy(listError = error.localizedMessage ?: "Could not load the student list.")
                    }
                } else {
                    val roster = students.getOrNull().orEmpty()
                    val byUid = roster.associateBy { it.uid }
                    val today = Keys.dateKey()
                    val present = marks.getOrNull().orEmpty()
                        .filter { it.date == today && it.status == ClassMarkStatus.PRESENT }
                        .mapNotNull { mark ->
                            val student = byUid[mark.studentUid] ?: return@mapNotNull null
                            MarkedStudent(
                                uid = student.uid,
                                name = student.name,
                                universityId = student.universityId,
                                markedAtMillis = mark.markedAtMillis
                            )
                        }
                        .sortedByDescending { it.markedAtMillis ?: 0L }
                    _state.update {
                        it.copy(totalStudents = roster.size, marked = present, listError = null)
                    }
                }
            }.collect { }
        }
    }

    fun start() {
        if (runJob?.isActive == true) return
        val classInfo = info ?: return
        val teacherUser = teacher ?: return
        stopRequested = false
        runJob = viewModelScope.launch {
            _state.update {
                it.copy(
                    phase = SessionPhase.STARTING, session = null, error = null, endNote = null,
                    rotations = 0, rotationWarning = false
                )
            }

            val firstPayload = SessionToken.newPayload()
            var token = SessionToken.toHex(firstPayload)

            val session = sessions
                .open(teacherUser, classInfo, Keys.dateKey(), token, SessionToken.WINDOW_MINUTES)
                .getOrElse { e ->
                    fail(e.localizedMessage ?: "Could not open attendance.")
                    return@launch
                }

            val advertising = advertiser.start(firstPayload, _state.value.txLevel)
            if (advertising.isFailure) {
                withContext(NonCancellable) { sessions.close(session.id) }
                fail(advertising.exceptionOrNull()?.message ?: "Bluetooth broadcast failed.")
                return@launch
            }

            _state.update {
                it.copy(
                    phase = SessionPhase.RUNNING,
                    session = session,
                    windowSeconds = SessionToken.WINDOW_MINUTES * 60,
                    secondsLeft = secondsUntil(session.expiresAtMillis)
                )
            }

            var sinceRotation = 0
            try {
                while (isActive) {
                    delay(1_000)
                    val left = secondsUntil(session.expiresAtMillis)
                    if (left <= 0) {
                        _state.update { it.copy(endNote = "The attendance time is over.") }
                        break
                    }
                    _state.update { it.copy(secondsLeft = left) }

                    sinceRotation++
                    if (sinceRotation >= SessionToken.ROTATE_SECONDS) {
                        sinceRotation = 0
                        val nextPayload = SessionToken.newPayload()
                        val nextToken = SessionToken.toHex(nextPayload)
                        // 1) tell the server, 2) only then broadcast, so students never hear
                        //    a token that the server does not know yet.
                        val saved = sessions.rotate(session.id, nextToken, token)
                        if (saved.isSuccess) {
                            val restarted = advertiser.start(nextPayload, _state.value.txLevel)
                            if (restarted.isSuccess) {
                                token = nextToken
                                _state.update {
                                    it.copy(rotations = it.rotations + 1, rotationWarning = false)
                                }
                            } else {
                                _state.update { it.copy(rotationWarning = true) }
                            }
                        } else {
                            // Keep broadcasting the current token and try again next round.
                            _state.update { it.copy(rotationWarning = true) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                _state.update {
                    it.copy(endNote = if (stopRequested) "Attendance was stopped." else "Attendance ended.")
                }
                throw e
            } finally {
                advertiser.stop()
                withContext(NonCancellable) { sessions.close(session.id) }
                _state.update {
                    if (it.phase == SessionPhase.RUNNING) {
                        it.copy(phase = SessionPhase.ENDED, secondsLeft = 0)
                    } else it
                }
            }
        }
    }

    /** Teacher taps Stop, or leaves the screen. Closes the session on the server. */
    fun stop() {
        val job = runJob ?: return
        if (!job.isActive) return
        stopRequested = true
        job.cancel()
    }

    private fun fail(message: String) {
        advertiser.stop()
        _state.update { it.copy(phase = SessionPhase.FAILED, error = message) }
    }

    private fun secondsUntil(expiresAtMillis: Long): Int =
        ((expiresAtMillis - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)

    override fun onCleared() {
        advertiser.stop()
        super.onCleared()
    }
}