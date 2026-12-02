package com.ayesha.geopresence.ui.admin

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.Department
import com.ayesha.geopresence.ui.auth.ErrorBanner
import com.ayesha.geopresence.ui.map.DARK_MAP_STYLE
import com.ayesha.geopresence.util.PermissionUtils
import com.ayesha.geopresence.util.awaitTask
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberMarkerState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt

// Starting point only when no geofence has ever been saved (Layyah city centre)
private val DEFAULT_CENTER = LatLng(30.9693, 70.9428)

private enum class PickerTarget { FIRST_CLASS, SEMESTER_START, HOLIDAY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeofenceEditorScreen(
    onBack: () -> Unit,
    viewModel: DepartmentSettingsViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val message by viewModel.message.collectAsState()

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Manage geofence") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val s = state) {
                DepartmentSettingsUiState.Loading ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                is DepartmentSettingsUiState.Error -> Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ErrorBanner(s.message)
                    Button(onClick = viewModel::load) { Text("Try again") }
                }

                is DepartmentSettingsUiState.Ready -> GeofenceEditorContent(
                    department = s.department,
                    saving = saving,
                    snackbar = snackbar,
                    onSave = viewModel::save
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeofenceEditorContent(
    department: Department,
    saving: Boolean,
    snackbar: SnackbarHostState,
    onSave: (Department) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()

    val startCenter = if (department.hasGeofence)
        LatLng(department.geofenceLat, department.geofenceLng) else DEFAULT_CENTER
    val markerState = rememberMarkerState(position = startCenter)
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(startCenter, 16f)
    }

    var radius by remember { mutableFloatStateOf(department.radiusMeters.toFloat().coerceIn(50f, 1000f)) }
    var firstClass by remember { mutableStateOf(department.firstClassStart) }
    var grace by remember { mutableFloatStateOf(department.graceMinutes.toFloat().coerceIn(0f, 60f)) }
    var threshold by remember {
        mutableFloatStateOf(department.lowAttendanceThreshold.toFloat().coerceIn(50f, 100f))
    }
    var semesterStart by remember { mutableStateOf(department.semesterStart) }
    var holidays by remember { mutableStateOf(department.holidays) }
    var picker by remember { mutableStateOf<PickerTarget?>(null) }

    var locating by remember { mutableStateOf(false) }
    var hasLocation by remember { mutableStateOf(PermissionUtils.hasForegroundLocation(context)) }

    fun useMyLocation() {
        scope.launch {
            locating = true
            val location = fetchCurrentLocation(context)
            locating = false
            if (location == null) {
                snackbar.showSnackbar("Couldn’t get your location. Go outside and try again.")
            } else {
                val point = LatLng(location.latitude, location.longitude)
                markerState.position = point
                cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(point, 17f))
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasLocation = granted
        if (granted) useMyLocation()
    }

    val mapProperties = remember(dark, hasLocation) {
        MapProperties(
            isMyLocationEnabled = hasLocation,
            mapStyleOptions = if (dark) MapStyleOptions(DARK_MAP_STYLE) else null
        )
    }
    val uiSettings = remember {
        MapUiSettings(
            zoomControlsEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false
        )
    }

    val lateUntil = runCatching {
        LocalTime.parse(firstClass).plusMinutes(grace.roundToInt().toLong()).toString()
    }.getOrDefault("--")

    Column(Modifier.fillMaxSize()) {

        // ── Map ──
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                properties = mapProperties,
                uiSettings = uiSettings,
                onMapClick = { markerState.position = it }
            ) {
                Circle(
                    center = markerState.position,
                    radius = radius.toDouble(),
                    fillColor = colors.primary.copy(alpha = 0.20f),
                    strokeColor = colors.primary,
                    strokeWidth = 4f
                )
                Marker(
                    state = markerState,
                    draggable = true,
                    title = "Campus center",
                    snippet = "Drag the pin or tap the map to move it",
                    icon = BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE)
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = colors.surfaceContainerLowest.copy(alpha = 0.92f),
                contentColor = colors.onSurface,
                shadowElevation = 3.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp)
            ) {
                Text(
                    text = "Tap the map or drag the pin",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }

        // ── Settings panel ──
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 300.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Text(
                        text = "Center: " + String.format(
                            Locale.US, "%.5f, %.5f",
                            markerState.position.latitude, markerState.position.longitude
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant
                    )

                    FilledTonalButton(
                        onClick = {
                            if (hasLocation) useMyLocation()
                            else permissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                        },
                        enabled = !locating,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (locating) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.LocationOn, contentDescription = null)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("Use my current location as center")
                    }

                    SliderRow(
                        title = "Geofence radius",
                        valueText = "${radius.roundToInt()} m",
                        value = radius,
                        onValueChange = { radius = it },
                        range = 50f..1000f,
                        steps = 18,
                        helper = if (radius < 100f)
                            "Android needs at least 100 m. Smaller values are treated as 100 m."
                        else "Recommended 150–200 m so the whole building is covered."
                    )

                    HorizontalDivider(color = colors.outlineVariant)

                    SettingRow("First class starts", firstClass) { picker = PickerTarget.FIRST_CLASS }

                    SliderRow(
                        title = "Grace period",
                        valueText = "${grace.roundToInt()} min",
                        value = grace,
                        onValueChange = { grace = it },
                        range = 0f..60f,
                        steps = 11,
                        helper = "Present until $firstClass · Late until $lateUntil"
                    )

                    SliderRow(
                        title = "Low-attendance alert below",
                        valueText = "${threshold.roundToInt()}%",
                        value = threshold,
                        onValueChange = { threshold = it },
                        range = 50f..100f,
                        steps = 9
                    )

                    HorizontalDivider(color = colors.outlineVariant)

                    SettingRow("Semester starts", semesterStart ?: "Not set") {
                        picker = PickerTarget.SEMESTER_START
                    }
                    if (semesterStart != null) {
                        TextButton(onClick = { semesterStart = null }) { Text("Clear semester start") }
                    }

                    Text(
                        "Holidays (not counted as absences)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (holidays.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            holidays.forEach { day ->
                                InputChip(
                                    selected = false,
                                    onClick = { holidays = holidays - day },
                                    label = { Text(day) },
                                    trailingIcon = {
                                        Icon(
                                            Icons.Filled.Close,
                                            contentDescription = "Remove $day",
                                            modifier = Modifier.size(InputChipDefaults.IconSize)
                                        )
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = { picker = PickerTarget.HOLIDAY }) { Text("Add holiday") }
                }

                Button(
                    onClick = {
                        onSave(
                            department.copy(
                                geofenceLat = markerState.position.latitude,
                                geofenceLng = markerState.position.longitude,
                                radiusMeters = radius.roundToInt().toDouble(),
                                firstClassStart = firstClass,
                                graceMinutes = grace.roundToInt(),
                                lowAttendanceThreshold = threshold.roundToInt(),
                                semesterStart = semesterStart,
                                holidays = holidays.sorted()
                            )
                        )
                    },
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = colors.onPrimary
                        )
                    } else {
                        Text("Save geofence", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }

    when (picker) {
        PickerTarget.FIRST_CLASS -> ClockPickerDialog(
            initial = firstClass,
            onConfirm = { firstClass = it; picker = null },
            onDismiss = { picker = null }
        )

        PickerTarget.SEMESTER_START -> CalendarPickerDialog(
            initial = semesterStart?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            onConfirm = { semesterStart = it.toString(); picker = null },
            onDismiss = { picker = null }
        )

        PickerTarget.HOLIDAY -> CalendarPickerDialog(
            initial = null,
            onConfirm = { date ->
                holidays = (holidays + date.toString()).distinct().sorted()
                picker = null
            },
            onDismiss = { picker = null }
        )

        null -> Unit
    }
}

// ───────────────────────── Small pieces ─────────────────────────

@Composable
private fun SliderRow(
    title: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    helper: String? = null
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range, steps = steps)
        if (helper != null) {
            Text(
                text = helper,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        OutlinedButton(onClick = onClick) { Text(value) }
    }
}

@SuppressLint("MissingPermission")
private suspend fun fetchCurrentLocation(context: Context): Location? = try {
    withTimeoutOrNull(10_000L) {
        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .awaitTask()
    }
} catch (e: Exception) {
    null
}