package com.ayesha.geopresence.ui.student

import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ayesha.geopresence.ble.BlePermissions

/** Keeps Bluetooth scanning on only while the app is on screen. */
@Composable
fun ClassCheckInLifecycleEffect(viewModel: ClassCheckInViewModel) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val lifecycle = (context as? ComponentActivity)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setForeground(true)
                Lifecycle.Event.ON_STOP -> viewModel.setForeground(false)
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)   // a new observer is told about the current state at once
        onDispose {
            lifecycle?.removeObserver(observer)
            viewModel.setForeground(false)
        }
    }
}

/** Shown on the student's Home screen while the teacher has attendance open for the section. */
@Composable
fun ClassCheckInCard(
    state: CheckInState,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.stage == CheckInStage.HIDDEN) return

    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { onRefresh() }

    val marked = state.stage == CheckInStage.MARKED
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = if (marked) colors.primaryContainer else colors.surfaceContainerLowest,
            contentColor = if (marked) colors.onPrimaryContainer else colors.onSurface
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (marked) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null)
                    Column {
                        Text(
                            "You are marked present",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(state.subjectName, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            } else {
                Text(
                    "Class attendance is open",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    listOf(state.subjectName, state.teacherName)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ") +
                            "  ·  ${"%d:%02d".format(state.secondsLeft / 60, state.secondsLeft % 60)} left",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                CardBody(state, onRetry, context) { permissions ->
                    permissionLauncher.launch(permissions)
                }
            }
        }
    }
}

@Composable
private fun CardBody(
    state: CheckInState,
    onRetry: () -> Unit,
    context: android.content.Context,
    requestPermissions: (Array<String>) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    when (state.stage) {
        CheckInStage.NEEDS_PERMISSION -> {
            Text(
                "Allow \"Nearby devices\" so your phone can find your teacher's phone.",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = { requestPermissions(BlePermissions.required) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Allow Bluetooth permission") }
        }

        CheckInStage.BLUETOOTH_OFF -> {
            Text("Turn on Bluetooth to mark your attendance.", style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Open Bluetooth settings") }
        }

        CheckInStage.LOCATION_OFF -> {
            Text(
                "On this Android version, Bluetooth scanning needs the Location switch to be on. " +
                        "GeoPresence does not read your position here.",
                style = MaterialTheme.typography.bodyMedium
            )
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Open Location settings") }
        }

        CheckInStage.UNSUPPORTED -> Text(
            "This phone does not support Bluetooth Low Energy. Please ask your teacher to " +
                    "mark you in the register.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.error
        )

        CheckInStage.SEARCHING -> {
            Text(
                "Looking for your teacher's phone. Stay in the classroom, hold your phone in " +
                        "your hand and keep this app open.",
                style = MaterialTheme.typography.bodyMedium
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        CheckInStage.WEAK -> {
            Text(
                "Your teacher's signal is too weak (${state.signalDbm} dBm, needs ${state.minDbm} dBm " +
                        "or stronger). Make sure you are inside the classroom and the phone is not in a bag.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        CheckInStage.CHECKING -> {
            Text(
                "Checking that you are in the classroom… keep the phone steady.",
                style = MaterialTheme.typography.bodyMedium
            )
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }

        CheckInStage.MARKING -> {
            Text("Marking your attendance…", style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        CheckInStage.FAILED -> {
            Text(
                state.message ?: "Something went wrong.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
        }

        CheckInStage.HIDDEN, CheckInStage.MARKED -> Unit
    }
}