package com.ayesha.geopresence.ui.student

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.ble.BleConstants
import com.ayesha.geopresence.ble.BlePermissions
import com.ayesha.geopresence.ble.BlePhoneInfo
import com.ayesha.geopresence.ble.BleScanner
import com.ayesha.geopresence.ble.BleSighting
import com.ayesha.geopresence.ble.SessionToken
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassMark
import com.ayesha.geopresence.data.model.ClassSession
import com.ayesha.geopresence.data.repository.ClassCheckInRepository
import com.ayesha.geopresence.data.repository.DepartmentRepository
import com.ayesha.geopresence.data.repository.RegisterRepository
import com.ayesha.geopresence.util.Keys
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The rules that decide "this student really is inside the classroom". */
object CheckInConfig {
    /** Weakest signal that still counts as inside. A department can override it (bleMinSignalDbm). */
    const val DEFAULT_MIN_DBM = -73

    /** Only the last 12 seconds of readings are used. */
    const val WINDOW_MS = 12_000L

    /** At least this many packets must have been heard in that window (about 6 per second normally). */
    const val MIN_PACKETS = 15

    /** The student must stay in range for at least this long, so a short walk-past does not count. */
    const val MIN_DWELL_MS = 8_000L

    const val MARK_ATTEMPTS = 3
}

enum class CheckInStage {
    HIDDEN,             // no attendance is open for this student's section
    NEEDS_PERMISSION,
    BLUETOOTH_OFF,
    LOCATION_OFF,       // Android 11 and older only
    UNSUPPORTED,
    SEARCHING,          // looking for the teacher's phone
    WEAK,               // heard, but too weak to be inside the room
    CHECKING,           // strong enough, collecting enough readings
    MARKING,            // writing the mark
    MARKED,
    FAILED
}

data class CheckInState(
    val stage: CheckInStage = CheckInStage.HIDDEN,
    val subjectName: String = "",
    val teacherName: String = "",
    val secondsLeft: Int = 0,
    val signalDbm: Int? = null,
    val minDbm: Int = CheckInConfig.DEFAULT_MIN_DBM,
    val progress: Float = 0f,
    val message: String? = null
)

private class Reading(val timeMillis: Long, val rssi: Int, val token: String)

class ClassCheckInViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val checkIns = ClassCheckInRepository()
    private val departments = DepartmentRepository()
    private val registers = RegisterRepository()

    private val _state = MutableStateFlow(CheckInState())
    val state: StateFlow<CheckInState> = _state.asStateFlow()

    private var user: AppUser? = null
    private var session: ClassSession? = null
    private var myMarks: List<ClassMark> = emptyList()
    private var minDbm = CheckInConfig.DEFAULT_MIN_DBM
    private var foreground = false

    private var sessionsJob: Job? = null
    private var marksJob: Job? = null
    private var tickerJob: Job? = null
    private var scanJob: Job? = null
    private var markJob: Job? = null
    private val window = ArrayDeque<Reading>()

    /** Called once the signed-in student is known. */
    fun start(student: AppUser) {
        if (user?.uid == student.uid && sessionsJob?.isActive == true) return
        user = student
        sessionsJob?.cancel()
        marksJob?.cancel()

        viewModelScope.launch {
            departments.getDepartment(student.departmentId)
                .onSuccess { minDbm = it.bleMinSignalDbm }
        }
        sessionsJob = viewModelScope.launch {
            val sectionKey = student.sectionKey
            if (sectionKey.isNullOrBlank()) return@launch
            checkIns.observeOpenSessions(sectionKey).collect { result ->
                result.onSuccess { onSessions(it) }
                    .onFailure { switchSession(null) }
            }
        }
        marksJob = viewModelScope.launch {
            registers.observeStudentMarks(student.uid).collect { result ->
                result.onSuccess {
                    myMarks = it
                    reconcile()
                }
            }
        }
    }

    /** Scanning only runs while the app is on screen (Android blocks it in the background). */
    fun setForeground(value: Boolean) {
        foreground = value
        reconcile()
    }

    fun refreshReadiness() = reconcile()

    fun retry() {
        if (_state.value.stage != CheckInStage.FAILED) return
        window.clear()
        _state.update { it.copy(stage = CheckInStage.SEARCHING, message = null, signalDbm = null, progress = 0f) }
        reconcile()
    }

    // ───────── sessions ─────────

    private fun onSessions(list: List<ClassSession>) {
        val now = System.currentTimeMillis()
        val today = Keys.dateKey()
        val best = list
            .filter { it.date == today && it.isOpenAt(now) }
            .maxByOrNull { it.startedAtMillis ?: 0L }
        if (best?.id != session?.id) switchSession(best)
        else if (best != null) session = best          // the teacher restarted it: new deadline
    }

    private fun switchSession(next: ClassSession?) {
        stopScan()
        markJob?.cancel()
        tickerJob?.cancel()
        session = next
        if (next == null) {
            _state.value = CheckInState(minDbm = minDbm)
            return
        }
        _state.value = CheckInState(
            stage = CheckInStage.SEARCHING,
            subjectName = next.subjectName,
            teacherName = next.teacherName,
            secondsLeft = secondsUntil(next.expiresAtMillis),
            minDbm = minDbm
        )
        tickerJob = viewModelScope.launch {
            while (isActive) {
                tick()
                delay(1_000)
            }
        }
        reconcile()
    }

    private fun tick() {
        val s = session ?: return
        val left = secondsUntil(s.expiresAtMillis)
        if (left <= 0) {
            switchSession(null)
            return
        }
        _state.update { it.copy(secondsLeft = left, minDbm = minDbm) }
        reconcile()
        evaluate()
    }

    // ───────── what may happen now ─────────

    private fun reconcile() {
        val s = session
        if (s == null) {
            stopScan()
            return
        }
        val done = myMarks.any { it.classId == s.classId && it.date == s.date }
        if (done) {
            stopScan()
            markJob?.cancel()
            if (_state.value.stage != CheckInStage.MARKED) {
                _state.update { it.copy(stage = CheckInStage.MARKED, message = null) }
            }
            return
        }
        val stage = _state.value.stage
        if (stage == CheckInStage.MARKED || stage == CheckInStage.MARKING || stage == CheckInStage.FAILED) return

        val blocker = blocker()
        if (blocker != null) {
            stopScan()
            if (stage != blocker) _state.update { it.copy(stage = blocker) }
            return
        }
        if (!foreground) {
            stopScan()
            return
        }
        if (stage in BLOCKERS) {
            _state.update { it.copy(stage = CheckInStage.SEARCHING) }
        }
        startScanIfNeeded()
    }

    private fun blocker(): CheckInStage? {
        val phone = BlePhoneInfo.read(app)
        return when {
            !phone.hasBle -> CheckInStage.UNSUPPORTED
            !BlePermissions.granted(app) -> CheckInStage.NEEDS_PERMISSION
            !phone.bluetoothOn -> CheckInStage.BLUETOOTH_OFF
            BlePermissions.needsLocationSwitch && !BlePermissions.locationSwitchOn(app) ->
                CheckInStage.LOCATION_OFF
            else -> null
        }
    }

    // ───────── scanning ─────────

    private fun startScanIfNeeded() {
        if (scanJob?.isActive == true) return
        window.clear()
        scanJob = BleScanner.sightings(app)
            .onEach { addReading(it) }
            .catch { e ->
                window.clear()
                _state.update {
                    it.copy(
                        stage = CheckInStage.FAILED,
                        message = e.localizedMessage ?: "Bluetooth scanning failed."
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        window.clear()
    }

    private fun addReading(sighting: BleSighting) {
        val payload = sighting.payload ?: return
        if (payload.size != BleConstants.PAYLOAD_BYTES) return
        window.addLast(Reading(sighting.timeMillis, sighting.rssi, SessionToken.toHex(payload)))
        if (window.size > 400) window.removeFirst()
    }

    /** Runs once per second: decides from the median of the last readings, never from one packet. */
    private fun evaluate() {
        val s = session ?: return
        val stage = _state.value.stage
        if (stage != CheckInStage.SEARCHING && stage != CheckInStage.WEAK && stage != CheckInStage.CHECKING) return
        if (scanJob?.isActive != true) return

        val now = System.currentTimeMillis()
        while (window.isNotEmpty() && now - window.first().timeMillis > CheckInConfig.WINDOW_MS) {
            window.removeFirst()
        }
        if (window.isEmpty()) {
            _state.update {
                it.copy(stage = CheckInStage.SEARCHING, signalDbm = null, progress = 0f, message = null)
            }
            return
        }
        val sorted = window.map { it.rssi }.sorted()
        val median = sorted[sorted.size / 2]
        val dwell = window.last().timeMillis - window.first().timeMillis
        val progress = minOf(
            window.size / CheckInConfig.MIN_PACKETS.toFloat(),
            dwell / CheckInConfig.MIN_DWELL_MS.toFloat()
        ).coerceIn(0f, 1f)

        when {
            median < minDbm -> _state.update {
                it.copy(stage = CheckInStage.WEAK, signalDbm = median, progress = 0f, message = null)
            }
            window.size < CheckInConfig.MIN_PACKETS || dwell < CheckInConfig.MIN_DWELL_MS ->
                _state.update {
                    it.copy(stage = CheckInStage.CHECKING, signalDbm = median, progress = progress, message = null)
                }
            else -> beginMark(s, median)
        }
    }

    // ───────── marking ─────────

    private fun beginMark(s: ClassSession, median: Int) {
        val student = user ?: return
        _state.update {
            it.copy(stage = CheckInStage.MARKING, signalDbm = median, progress = 1f, message = null)
        }
        markJob?.cancel()
        markJob = viewModelScope.launch {
            var failure: Throwable? = null
            for (attempt in 1..CheckInConfig.MARK_ATTEMPTS) {
                // Always use the newest token heard: the teacher's phone rotates it every 30 s.
                val token = window.lastOrNull()?.token ?: break
                val result = checkIns.markPresent(student, s, token, median)
                if (result.isSuccess) {
                    stopScan()
                    _state.update { it.copy(stage = CheckInStage.MARKED, message = null) }
                    return@launch
                }
                failure = result.exceptionOrNull()
                if (!isDenied(failure)) break
                delay(2_000)   // the token may have just changed; wait for the next packets
            }
            window.clear()
            _state.update { it.copy(stage = CheckInStage.FAILED, message = messageFor(failure)) }
        }
    }

    private fun isDenied(e: Throwable?): Boolean =
        (e as? FirebaseFirestoreException)?.code == FirebaseFirestoreException.Code.PERMISSION_DENIED

    private fun messageFor(e: Throwable?): String = when {
        e == null -> "The teacher's signal was lost. Please try again."
        isDenied(e) -> "The server did not accept the check-in. The session may have ended. Please try again."
        e.message?.startsWith("No connection") == true -> e.message.orEmpty()
        else -> "Could not mark your attendance. Check your internet and try again."
    }

    private fun secondsUntil(expiresAtMillis: Long): Int =
        ((expiresAtMillis - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)

    override fun onCleared() {
        stopScan()
        super.onCleared()
    }

    private companion object {
        val BLOCKERS = setOf(
            CheckInStage.NEEDS_PERMISSION,
            CheckInStage.BLUETOOTH_OFF,
            CheckInStage.LOCATION_OFF,
            CheckInStage.UNSUPPORTED
        )
    }
}