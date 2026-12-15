package com.ayesha.geopresence.ui.ble

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.ble.BlePermissions
import com.ayesha.geopresence.ble.PhoneBleInfo
import com.ayesha.geopresence.ui.components.AppBackground

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BleLabScreen(
    onBack: () -> Unit,
    viewModel: BleLabViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current

    // Keep the screen on, because the lab only works while the app is open
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    var mode by rememberSaveable { mutableStateOf(LabMode.LISTEN) }
    var permissionsOk by remember { mutableStateOf(BlePermissions.granted(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionsOk = BlePermissions.granted(context)
        viewModel.refreshPhone()
    }

    // Re-check when the user comes back from Settings or toggles Bluetooth
    DisposableEffect(context) {
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionsOk = BlePermissions.granted(context)
                viewModel.refreshPhone()
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    val ready = permissionsOk && state.phone.bluetoothOn

    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = { Text("Bluetooth test lab") },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                LabCard(container = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        "How to test",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Use two phones. Put one in Broadcast mode (the teacher) and the other in " +
                                "Listen mode (the student). Then walk the student phone to different " +
                                "places and record each spot.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                PhoneCard(state.phone)

                if (!permissionsOk) {
                    LabCard(container = MaterialTheme.colorScheme.tertiaryContainer) {
                        Text(
                            "Bluetooth permission needed",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Android asks for “Nearby devices” (or Location on older phones).",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Button(onClick = { permissionLauncher.launch(BlePermissions.required) }) {
                            Text("Allow")
                        }
                    }
                }
                if (!state.phone.bluetoothOn) {
                    WarningCard("Bluetooth is off. Turn it on from the quick settings, then come back.")
                }
                if (BlePermissions.needsLocationSwitch && !BlePermissions.locationSwitchOn(context)) {
                    WarningCard(
                        "On Android 11 and older, Bluetooth scanning only works while the phone’s " +
                                "Location switch is on."
                    )
                }

                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val items = listOf(LabMode.LISTEN to "Listen (student)", LabMode.BROADCAST to "Broadcast (teacher)")
                    items.forEachIndexed { index, (item, label) ->
                        SegmentedButton(
                            selected = mode == item,
                            onClick = {
                                if (mode != item) {
                                    viewModel.stopBroadcast()
                                    viewModel.stopListening()
                                    mode = item
                                }
                            },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = items.size),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = MaterialTheme.colorScheme.primary,
                                activeContentColor = MaterialTheme.colorScheme.onPrimary,
                                inactiveContainerColor =
                                    MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.6f)
                            ),
                            label = { Text(label) }
                        )
                    }
                }

                when (mode) {
                    LabMode.LISTEN -> ListenPanel(
                        state = state,
                        ready = ready,
                        onStart = viewModel::startListening,
                        onStop = viewModel::stopListening,
                        onRecord = viewModel::recordSpot,
                        onClear = viewModel::clearSpots,
                        onShare = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, viewModel.reportText())
                            }
                            context.startActivity(Intent.createChooser(send, "Share BLE test results"))
                        }
                    )

                    LabMode.BROADCAST -> BroadcastPanel(
                        state = state,
                        ready = ready,
                        onTxLevel = viewModel::setTxLevel,
                        onStart = viewModel::startBroadcast,
                        onStop = viewModel::stopBroadcast
                    )
                }
            }
        }
    }
}

// ───────────────────────── Panels ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenPanel(
    state: BleLabUiState,
    ready: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRecord: (String) -> Unit,
    onClear: () -> Unit,
    onShare: () -> Unit
) {
    val colors = MaterialTheme.colorScheme

    if (state.listening) {
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Stop listening") }
    } else {
        Button(onClick = onStart, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text("Start listening")
        }
    }

    state.scanError?.let { WarningCard(it) }

    if (state.listening) {
        LabCard {
            Text(
                "Signal from the teacher phone",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (state.smoothRssi == null) {
                Text(
                    "Listening… nothing heard yet. Keep the teacher phone in Broadcast mode, 1 to 2 m away.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            } else {
                Text(
                    text = "${state.smoothRssi} dBm",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.primary
                )
                Text(
                    text = signalWords(state.smoothRssi),
                    style = MaterialTheme.typography.titleSmall
                )
                LinearProgressIndicator(
                    progress = { ((state.smoothRssi + 100) / 60f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                StatRow("Latest reading", "${state.lastRssi} dBm")
                StatRow("Packets heard", "${state.packets}")
                StatRow("Packets per second", String.format("%.1f", state.packetsPerSecond))
                StatRow("Last heard", state.secondsSinceLast?.let { "$it s ago" } ?: "—")
                StatRow("Payload", state.lastPayloadHex ?: "—")
                StatRow("Payload changes seen", "${state.rotationsSeen}  (new value about every 5 s)")
            }
        }

        LabCard {
            Text(
                "Record a spot",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "Stand at the place, hold the phone as a student would, and tap its name. " +
                        "It listens for $RECORD_SECONDS seconds.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SPOT_LABELS.forEach { label ->
                    FilterChip(
                        selected = state.recordingLabel == label,
                        onClick = { onRecord(label) },
                        enabled = state.recordingLabel == null,
                        label = { Text(label) }
                    )
                }
            }
            state.recordingLabel?.let {
                Text(
                    text = "Recording “$it”… ${state.recordingSecondsLeft}s. Hold still.",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.primary
                )
            }
        }
    }

    if (state.spots.isNotEmpty()) {
        LabCard {
            Text(
                "Recorded spots",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            state.spots.forEach { spot ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        spot.label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (spot.packets == 0) "Not heard (0 packets)"
                        else "avg ${spot.avgRssi} dBm  ·  min ${spot.minRssi}, max ${spot.maxRssi}  ·  ${spot.packets} packets",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (spot.packets == 0) colors.onSurfaceVariant else colors.primary
                    )
                }
            }
        }

        val verdict = computeVerdict(state.spots)
        val container = when (verdict.level) {
            VerdictLevel.GOOD -> colors.primaryContainer
            VerdictLevel.MARGINAL -> colors.tertiaryContainer
            VerdictLevel.BAD -> colors.errorContainer
            VerdictLevel.NEED_DATA -> colors.surfaceContainerHigh
        }
        LabCard(container = container) {
            Text(
                text = when (verdict.level) {
                    VerdictLevel.GOOD -> "Result: good"
                    VerdictLevel.MARGINAL -> "Result: marginal"
                    VerdictLevel.BAD -> "Result: not reliable"
                    VerdictLevel.NEED_DATA -> "Result: need more spots"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(verdict.message, style = MaterialTheme.typography.bodyMedium)
            verdict.suggestedThreshold?.let {
                Text(
                    "Suggested minimum signal: $it dBm",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(onClick = onShare, modifier = Modifier.weight(1f)) {
                Text("Share results")
            }
            OutlinedButton(onClick = onClear, modifier = Modifier.weight(1f)) {
                Text("Clear spots")
            }
        }
    }
}

@Composable
private fun BroadcastPanel(
    state: BleLabUiState,
    ready: Boolean,
    onTxLevel: (Int) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val broadcasting = state.advertiser is AdvertiserState.Advertising ||
            state.advertiser is AdvertiserState.Starting

    LabCard {
        Text(
            "Transmit power",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "Lower power means a smaller range. Try Medium first, and compare Low and High " +
                    "to find the best setting for your classroom.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TX_LEVELS.forEach { (name, level) ->
                FilterChip(
                    selected = state.txLevel == level,
                    onClick = { onTxLevel(level) },
                    enabled = !broadcasting,
                    label = { Text(name) }
                )
            }
        }
    }

    if (broadcasting) {
        OutlinedButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Stop broadcasting") }
    } else {
        Button(onClick = onStart, enabled = ready, modifier = Modifier.fillMaxWidth()) {
            Text("Start broadcasting")
        }
    }

    when (val a = state.advertiser) {
        AdvertiserState.Idle -> Unit
        AdvertiserState.Starting -> Text("Starting…", style = MaterialTheme.typography.bodyMedium)
        is AdvertiserState.Advertising -> LabCard(container = colors.primaryContainer) {
            Text(
                "Broadcasting",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            StatRow("Transmit power", txLevelName(state.txLevel))
            StatRow("Payload", a.payloadHex)
            StatRow("Sequence", "${a.sequence}")
            StatRow("Restarts", "${a.restarts}  (a new value every 5 s)")
            Text(
                "Keep this screen on and leave the phone where the teacher would put it.",
                style = MaterialTheme.typography.bodySmall
            )
        }
        is AdvertiserState.Failed -> WarningCard(a.message)
    }
}

// ───────────────────────── Small pieces ─────────────────────────

@Composable
private fun PhoneCard(info: PhoneBleInfo) {
    LabCard {
        Text(
            "This phone",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        StatRow("Model", info.model)
        StatRow("Android", info.androidVersion)
        StatRow("Bluetooth LE", if (info.hasBle) "Yes" else "NO (cannot be used)")
        StatRow("Bluetooth", if (info.bluetoothOn) "On" else "Off")
        StatRow(
            "Can broadcast (teacher)",
            when (info.canAdvertise) {
                true -> "Yes"
                false -> "NO"
                null -> "Turn Bluetooth on to check"
            }
        )
    }
}

@Composable
private fun WarningCard(text: String) {
    LabCard(container = MaterialTheme.colorScheme.errorContainer) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LabCard(
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    content: @Composable ColumnScope.() -> Unit
) {
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = container),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

private fun signalWords(rssi: Int): String = when {
    rssi >= -55 -> "Very strong (very close)"
    rssi >= -70 -> "Strong"
    rssi >= -85 -> "Medium"
    else -> "Weak"
}