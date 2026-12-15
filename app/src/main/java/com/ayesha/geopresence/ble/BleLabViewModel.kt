package com.ayesha.geopresence.ui.ble

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.ble.BleAdvertiser
import com.ayesha.geopresence.ble.BlePhoneInfo
import com.ayesha.geopresence.ble.BleScanner
import com.ayesha.geopresence.ble.BleSighting
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.random.Random

class BleLabViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val advertiser = BleAdvertiser(application)

    private val _state = MutableStateFlow(BleLabUiState(phone = BlePhoneInfo.read(application)))
    val state: StateFlow<BleLabUiState> = _state.asStateFlow()

    private var scanJob: Job? = null
    private var tickerJob: Job? = null
    private var advertiseJob: Job? = null
    private var recordJob: Job? = null

    private val arrivals = ArrayDeque<Long>()          // packet arrival times (for packets/second)
    private val rssiWindow = ArrayDeque<Int>()         // last 5 readings (for smoothing)
    private val seenSequences = HashSet<Int>()
    private var recordingBuffer: MutableList<Int>? = null
    private var lastSeenAt = 0L

    fun refreshPhone() = _state.update { it.copy(phone = BlePhoneInfo.read(app)) }

    fun setTxLevel(level: Int) = _state.update { it.copy(txLevel = level) }

    // ───────────────────────── Broadcast (teacher phone) ─────────────────────────

    fun startBroadcast() {
        if (advertiseJob?.isActive == true) return
        advertiseJob = viewModelScope.launch {
            val labId = Random.nextBytes(4)
            var sequence = 0
            var restarts = 0
            _state.update { it.copy(advertiser = AdvertiserState.Starting) }
            try {
                while (isActive) {
                    val payload = labId + byteArrayOf((sequence shr 8).toByte(), sequence.toByte())
                    val result = advertiser.start(payload, _state.value.txLevel)
                    if (result.isFailure) {
                        _state.update {
                            it.copy(
                                advertiser = AdvertiserState.Failed(
                                    result.exceptionOrNull()?.message ?: "Broadcast failed."
                                )
                            )
                        }
                        return@launch
                    }
                    restarts++
                    _state.update {
                        it.copy(advertiser = AdvertiserState.Advertising(sequence, payload.toHex(), restarts))
                    }
                    delay(ROTATE_MS)
                    sequence = (sequence + 1) and 0xFFFF
                }
            } finally {
                advertiser.stop()
                if (_state.value.advertiser !is AdvertiserState.Failed) {
                    _state.update { it.copy(advertiser = AdvertiserState.Idle) }
                }
            }
        }
    }

    fun stopBroadcast() {
        advertiseJob?.cancel()
    }

    // ───────────────────────── Listen (student phone) ─────────────────────────

    fun startListening() {
        if (scanJob?.isActive == true) return
        arrivals.clear()
        rssiWindow.clear()
        seenSequences.clear()
        lastSeenAt = 0L
        _state.update {
            it.copy(
                listening = true, scanError = null, lastRssi = null, smoothRssi = null,
                packets = 0, packetsPerSecond = 0f, secondsSinceLast = null,
                lastPayloadHex = null, lastSequence = null, rotationsSeen = 0
            )
        }
        startTicker()
        scanJob = viewModelScope.launch {
            try {
                BleScanner.sightings(app).collect { onSighting(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(scanError = e.message ?: "Scan failed.") }
            } finally {
                tickerJob?.cancel()
                _state.update { it.copy(listening = false) }
            }
        }
    }

    fun stopListening() {
        scanJob?.cancel()
        recordJob?.cancel()
        recordingBuffer = null
        _state.update { it.copy(recordingLabel = null, recordingSecondsLeft = 0) }
    }

    private fun onSighting(s: BleSighting) {
        val now = System.currentTimeMillis()
        lastSeenAt = now
        arrivals.addLast(now)
        rssiWindow.addLast(s.rssi)
        if (rssiWindow.size > 5) rssiWindow.removeFirst()
        recordingBuffer?.add(s.rssi)

        val payload = s.payload
        val sequence = if (payload != null && payload.size >= 6) {
            ((payload[4].toInt() and 0xFF) shl 8) or (payload[5].toInt() and 0xFF)
        } else null
        if (sequence != null) seenSequences.add(sequence)

        _state.update {
            it.copy(
                lastRssi = s.rssi,
                smoothRssi = rssiWindow.average().roundToInt(),
                packets = it.packets + 1,
                lastPayloadHex = payload?.toHex(),
                lastSequence = sequence,
                rotationsSeen = seenSequences.size
            )
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                delay(500)
                val now = System.currentTimeMillis()
                while (arrivals.isNotEmpty() && now - arrivals.first() > 5_000L) arrivals.removeFirst()
                _state.update {
                    it.copy(
                        packetsPerSecond = arrivals.size / 5f,
                        secondsSinceLast = if (lastSeenAt == 0L) null else ((now - lastSeenAt) / 1000L).toInt()
                    )
                }
            }
        }
    }

    // ───────────────────────── Spot recording ─────────────────────────

    fun recordSpot(label: String) {
        if (!_state.value.listening || recordJob?.isActive == true) return
        recordJob = viewModelScope.launch {
            val buffer = mutableListOf<Int>()
            recordingBuffer = buffer
            try {
                for (left in RECORD_SECONDS downTo 1) {
                    _state.update { it.copy(recordingLabel = label, recordingSecondsLeft = left) }
                    delay(1_000)
                }
                val spot = RecordedSpot(
                    label = label,
                    packets = buffer.size,
                    avgRssi = if (buffer.isEmpty()) null else buffer.average().roundToInt(),
                    minRssi = buffer.minOrNull(),
                    maxRssi = buffer.maxOrNull()
                )
                _state.update { s ->
                    s.copy(
                        spots = (s.spots.filterNot { it.label == label } + spot)
                            .sortedBy { SPOT_LABELS.indexOf(it.label) }
                    )
                }
            } finally {
                recordingBuffer = null
                _state.update { it.copy(recordingLabel = null, recordingSecondsLeft = 0) }
            }
        }
    }

    fun clearSpots() = _state.update { it.copy(spots = emptyList()) }

    fun reportText(): String = buildReport(_state.value)

    override fun onCleared() {
        advertiser.stop()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }

    private companion object {
        const val ROTATE_MS = 5_000L   // the payload changes every 5 s, to test rotation on this phone
    }
}