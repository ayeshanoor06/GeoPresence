package com.ayesha.geopresence.ui.ble

import android.bluetooth.le.AdvertiseSettings
import com.ayesha.geopresence.ble.PhoneBleInfo
import kotlin.math.roundToInt

enum class LabMode { LISTEN, BROADCAST }

sealed interface AdvertiserState {
    data object Idle : AdvertiserState
    data object Starting : AdvertiserState
    data class Advertising(val sequence: Int, val payloadHex: String, val restarts: Int) : AdvertiserState
    data class Failed(val message: String) : AdvertiserState
}

data class RecordedSpot(
    val label: String,
    val packets: Int,
    val avgRssi: Int?,
    val minRssi: Int?,
    val maxRssi: Int?
)

data class BleLabUiState(
    val phone: PhoneBleInfo,
    val advertiser: AdvertiserState = AdvertiserState.Idle,
    val txLevel: Int = AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
    val listening: Boolean = false,
    val scanError: String? = null,
    val lastRssi: Int? = null,
    val smoothRssi: Int? = null,
    val packets: Int = 0,
    val packetsPerSecond: Float = 0f,
    val secondsSinceLast: Int? = null,
    val lastPayloadHex: String? = null,
    val lastSequence: Int? = null,
    val rotationsSeen: Int = 0,
    val recordingLabel: String? = null,
    val recordingSecondsLeft: Int = 0,
    val spots: List<RecordedSpot> = emptyList()
)

val TX_LEVELS = listOf(
    "Ultra-low" to AdvertiseSettings.ADVERTISE_TX_POWER_ULTRA_LOW,
    "Low" to AdvertiseSettings.ADVERTISE_TX_POWER_LOW,
    "Medium" to AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM,
    "High" to AdvertiseSettings.ADVERTISE_TX_POWER_HIGH
)

fun txLevelName(level: Int): String = TX_LEVELS.firstOrNull { it.second == level }?.first ?: "?"

val SPOT_LABELS = listOf(
    "Inside: near the teacher",
    "Inside: back corner",
    "Inside: phone in pocket",
    "Corridor outside the door",
    "Next room",
    "Another floor or far away"
)

fun isInsideSpot(label: String) = label.startsWith("Inside")

const val MIN_PACKETS_INSIDE = 5      // an inside spot must be heard at least this often in 10 s
const val RECORD_SECONDS = 10

enum class VerdictLevel { NEED_DATA, GOOD, MARGINAL, BAD }

data class RangeVerdict(
    val level: VerdictLevel,
    val message: String,
    val suggestedThreshold: Int?
)

/** Decides whether BLE can separate "inside the room" from "outside" on these two phones. */
fun computeVerdict(spots: List<RecordedSpot>): RangeVerdict {
    val inside = spots.filter { isInsideSpot(it.label) }
    val outside = spots.filter { !isInsideSpot(it.label) }

    if (inside.isEmpty() || outside.isEmpty()) {
        return RangeVerdict(
            VerdictLevel.NEED_DATA,
            "Record at least one Inside spot and one Outside spot to get a result.",
            null
        )
    }

    val insideHeard = inside.filter { it.packets >= MIN_PACKETS_INSIDE && it.avgRssi != null }
    if (insideHeard.size < inside.size) {
        return RangeVerdict(
            VerdictLevel.BAD,
            "Some inside spots were not heard reliably (fewer than $MIN_PACKETS_INSIDE packets in " +
                    "$RECORD_SECONDS s). Try a higher transmit power, or keep the teacher phone in " +
                    "the open.",
            null
        )
    }

    val weakestInside = insideHeard.minOf { it.avgRssi!! }
    val outsideHeard = outside.filter { it.packets >= 1 && it.avgRssi != null }

    if (outsideHeard.isEmpty()) {
        return RangeVerdict(
            VerdictLevel.GOOD,
            "Excellent: every outside spot was not heard at all, while all inside spots were heard " +
                    "(weakest inside average $weakestInside dBm).",
            weakestInside - 5
        )
    }

    val strongestOutside = outsideHeard.maxOf { it.avgRssi!! }
    val gap = weakestInside - strongestOutside
    val threshold = ((weakestInside + strongestOutside) / 2.0).roundToInt()

    return when {
        gap >= 8 -> RangeVerdict(
            VerdictLevel.GOOD,
            "Good: the weakest inside spot ($weakestInside dBm) is $gap dB stronger than the " +
                    "strongest outside spot ($strongestOutside dBm). BLE can separate inside from outside here.",
            threshold
        )
        gap >= 3 -> RangeVerdict(
            VerdictLevel.MARGINAL,
            "Marginal: only $gap dB between the weakest inside spot ($weakestInside dBm) and the " +
                    "strongest outside spot ($strongestOutside dBm). It will work for most students, " +
                    "with the teacher's one-tap fix for edge cases. Try a lower transmit power.",
            threshold
        )
        else -> RangeVerdict(
            VerdictLevel.BAD,
            "Not separable: an outside spot ($strongestOutside dBm) is as strong as the weakest " +
                    "inside spot ($weakestInside dBm). Walls here do not block Bluetooth enough.",
            null
        )
    }
}

fun buildReport(state: BleLabUiState): String = buildString {
    appendLine("GeoPresence BLE test report")
    appendLine("Phone: ${state.phone.model}, ${state.phone.androidVersion}")
    appendLine("Bluetooth LE: ${if (state.phone.hasBle) "yes" else "NO"}")
    appendLine(
        "Can broadcast: " + when (state.phone.canAdvertise) {
            true -> "yes"; false -> "NO"; null -> "unknown (Bluetooth off)"
        }
    )
    appendLine("Transmit power setting on the teacher phone: ${txLevelName(state.txLevel)}")
    appendLine()
    if (state.spots.isEmpty()) {
        appendLine("No spots recorded yet.")
    } else {
        state.spots.forEach { spot ->
            if (spot.packets == 0) {
                appendLine("- ${spot.label}: NOT HEARD (0 packets in $RECORD_SECONDS s)")
            } else {
                appendLine(
                    "- ${spot.label}: avg ${spot.avgRssi} dBm " +
                            "(min ${spot.minRssi}, max ${spot.maxRssi}), ${spot.packets} packets in $RECORD_SECONDS s"
                )
            }
        }
    }
    appendLine()
    val verdict = computeVerdict(state.spots)
    appendLine("Result: ${verdict.level} - ${verdict.message}")
    verdict.suggestedThreshold?.let { appendLine("Suggested minimum signal: $it dBm") }
}