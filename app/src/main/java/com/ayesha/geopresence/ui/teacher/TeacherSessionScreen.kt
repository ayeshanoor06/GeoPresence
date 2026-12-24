package com.ayesha.geopresence.ui.teacher

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.ble.BlePermissions
import com.ayesha.geopresence.ble.SessionToken
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.ui.ble.TX_LEVELS
import com.ayesha.geopresence.ui.components.AppBackground
import com.ayesha.geopresence.util.TimeFormat
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Teacher: opens a 10-minute attendance window for one class.
 * The phone broadcasts a rotating Bluetooth token; students near the phone mark themselves.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TeacherSessionScreen(
    classInfo: ClassInfo,
    teacher: AppUser,
    onOpenRegister: () -> Unit,
    onBack: () -> Unit
) {
    val viewModel: TeacherSessionViewModel = viewModel(key = "session_${classInfo.id}")
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(classInfo.id, teacher.uid) { viewModel.bind(classInfo, teacher) }

    // The phone must stay awake and in this screen while the signal is being broadcast.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            val rotating = (context as? Activity)?.isChangingConfigurations == true
            if (!rotating) viewModel.stop()   // leaving the screen always closes the session
        }
    }

    var permissionsOk by remember { mutableStateOf(BlePermissions.granted(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionsOk = BlePermissions.granted(context)
        viewModel.refreshPhone()
    }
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

    val running = state.phase == SessionPhase.RUNNING || state.phase == SessionPhase.STARTING
    var confirmStop by remember { mutableStateOf(false) }
    BackHandler(enabled = running) { confirmStop = true }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop attendance?") },
            text = { Text("Students will no longer be able to mark themselves for this class.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    viewModel.stop()
                    onBack()
                }) { Text("Stop and leave") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text("Keep open") }
            }
        )
    }

    val phone = state.phone
    val broadcastReady = permissionsOk && phone.bluetoothOn && phone.hasBle &&
            phone.canAdvertise != false
    val hint = remember(classInfo) { timingHint(classInfo) }

    AppBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("Take attendance", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "${classInfo.title} · ${classInfo.sectionLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (running) confirmStop = true else onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        TextButton(onClick = onOpenRegister, enabled = !running) { Text("Register") }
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
                if (hint != null && !running) {
                    SessionCard(container = colors.secondaryContainer) {
                        Text(hint, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                // ───────── Main card ─────────
                when (state.phase) {
                    SessionPhase.STARTING -> SessionCard {
                        Text(
                            "Opening attendance…",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    SessionPhase.RUNNING -> SessionCard(container = colors.primaryContainer) {
                        Text(
                            "Attendance is open",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            formatCountdown(state.secondsLeft),
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold
                        )
                        LinearProgressIndicator(
                            progress = {
                                (state.secondsLeft / state.windowSeconds.toFloat()).coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            "Keep this screen open. Students in the room can now mark themselves " +
                                    "from their phones. The Bluetooth signal refreshes automatically.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (state.rotationWarning) {
                            Text(
                                "Weak internet: the signal could not be refreshed. Trying again.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error
                            )
                        }
                        OutlinedButton(
                            onClick = { confirmStop = true },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Stop attendance") }
                    }

                    else -> SessionCard {
                        val ended = state.phase == SessionPhase.ENDED
                        Text(
                            if (ended) "Attendance closed" else "Open attendance for this class",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (ended) {
                            Text(
                                (state.endNote ?: "Attendance ended.") +
                                        " ${state.marked.size} of ${state.totalStudents} students are marked present.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        } else {
                            Text(
                                "Your phone will broadcast a Bluetooth signal for " +
                                        "${SessionToken.WINDOW_MINUTES} minutes. " +
                                        "Students who are close to your phone are marked present. " +
                                        "You can correct any mark later in the register.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        state.error?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                        }

                        Text("Signal range", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TX_LEVELS.filter { it.first != "Ultra-low" }.forEach { (name, level) ->
                                FilterChip(
                                    selected = state.txLevel == level,
                                    onClick = { viewModel.setTxLevel(level) },
                                    label = { Text(name) }
                                )
                            }
                        }

                        when {
                            !permissionsOk -> {
                                Text(
                                    "Allow \"Nearby devices\" so this phone can broadcast.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Button(
                                    onClick = { permissionLauncher.launch(BlePermissions.required) },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Allow Bluetooth permission") }
                            }

                            !phone.hasBle || phone.canAdvertise == false -> Text(
                                "This phone cannot broadcast a Bluetooth signal. " +
                                        "Please mark attendance by hand in the register.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.error
                            )

                            !phone.bluetoothOn -> {
                                Text(
                                    "Bluetooth is off. Turn it on to continue.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Button(
                                    onClick = {
                                        context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Open Bluetooth settings") }
                            }

                            else -> Button(
                                onClick = viewModel::start,
                                enabled = broadcastReady,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(if (ended) "Start again" else "Start attendance") }
                        }
                    }
                }

                // ───────── Live list ─────────
                SessionCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Marked present today",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${state.marked.size} / ${state.totalStudents}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = {
                            if (state.totalStudents == 0) 0f
                            else (state.marked.size / state.totalStudents.toFloat()).coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    state.listError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                    }
                    if (state.marked.isEmpty()) {
                        Text(
                            "No student has been marked yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    } else {
                        state.marked.forEach { student ->
                            Row(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(student.name, style = MaterialTheme.typography.bodyLarge)
                                    Text(
                                        student.universityId,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                                student.markedAtMillis?.let {
                                    Text(
                                        TimeFormat.clock(it),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(
    container: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    content: @Composable ColumnScope.() -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = container)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

private fun formatCountdown(seconds: Int): String =
    "%d:%02d".format(seconds / 60, seconds % 60)

/** Soft advice only; the teacher can always start. */
private fun timingHint(info: ClassInfo): String? {
    if (!info.runsOn(LocalDate.now().dayOfWeek)) return "This class is not scheduled for today."
    return try {
        val opens = LocalTime.parse(info.startTime).plusMinutes(info.checkDelayMinutes.toLong())
        if (LocalTime.now().isBefore(opens)) {
            "Start attendance after ${opens.format(DateTimeFormatter.ofPattern("HH:mm"))} " +
                    "(${info.checkDelayMinutes} minutes after the class starts), so that only " +
                    "students who stayed in the room are counted."
        } else null
    } catch (e: Exception) {
        null
    }
}