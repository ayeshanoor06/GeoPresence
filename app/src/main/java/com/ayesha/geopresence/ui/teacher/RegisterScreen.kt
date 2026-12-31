package com.ayesha.geopresence.ui.teacher

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.ui.auth.ErrorBanner
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val NameColumnWidth = 168.dp
private val DateColumnWidth = 60.dp
private val HeaderHeight = 60.dp
private val RowHeight = 60.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegisterScreen(
    classInfo: ClassInfo,
    teacher: AppUser,
    onBack: () -> Unit
) {
    val viewModel: RegisterViewModel = viewModel(key = "register_${classInfo.id}")
    LaunchedEffect(classInfo.id) { viewModel.start(classInfo, teacher) }

    val state by viewModel.uiState.collectAsState()
    val message by viewModel.message.collectAsState()
    val colors = MaterialTheme.colorScheme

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
                title = {
                    Column {
                        Text("Attendance register", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${classInfo.title} · ${classInfo.sectionLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = { RegisterExportAction(classInfo, teacher, state) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Legend()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val s = state) {
                    RegisterUiState.Loading ->
                        CircularProgressIndicator(Modifier.align(Alignment.Center))

                    is RegisterUiState.Error -> Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ErrorBanner(
                            s.message + "\nCheck that this section is in your assignedSectionKeys " +
                                    "and that the classAttendance rules are published."
                        )
                        Button(onClick = onBack) { Text("Go back") }
                    }

                    is RegisterUiState.Ready -> when {
                        s.rows.isEmpty() -> CenterMessage(
                            "No students are registered in this section yet."
                        )

                        s.dates.isEmpty() -> CenterMessage(
                            "No class dates yet. Check the class days and the semester start date."
                        )

                        else -> RegisterGrid(
                            state = s,
                            onCellClick = { row, index ->
                                viewModel.toggle(row, index, s.dates[index])
                            }
                        )
                    }
                }
            }
        }
    }
}

// ───────────────────────── Grid ─────────────────────────

@Composable
private fun RegisterGrid(
    state: RegisterUiState.Ready,
    onCellClick: (RegisterRow, Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val horizontal = rememberScrollState()
    val vertical = rememberScrollState()      // shared: names and boxes scroll together
    val today = LocalDate.now()

    // Open on the newest date (right end); scroll left for older dates
    var scrolledToEnd by remember { mutableStateOf(false) }
    LaunchedEffect(horizontal.maxValue, state.dates.size) {
        if (!scrolledToEnd && horizontal.maxValue > 0 && horizontal.maxValue != Int.MAX_VALUE) {
            horizontal.scrollTo(horizontal.maxValue)
            scrolledToEnd = true
        }
    }

    ElevatedCard(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = colors.surfaceContainerLowest,
            contentColor = colors.onSurface
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp)
    ) {
        Row(Modifier.fillMaxSize()) {

            // ── Frozen left column: student name + roll no ──
            Column(Modifier.width(NameColumnWidth)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(HeaderHeight)
                        .background(colors.primaryContainer)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Text(
                        "Student · Roll no",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onPrimaryContainer
                    )
                }
                Column(Modifier.verticalScroll(vertical)) {
                    state.rows.forEachIndexed { index, row ->
                        NameCell(row = row, striped = index % 2 == 1)
                    }
                }
            }

            VerticalDivider(color = colors.outlineVariant)

            // ── Scrollable right part: dates across the top, boxes below ──
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .horizontalScroll(horizontal)
            ) {
                Row(Modifier.background(colors.primaryContainer)) {
                    state.dates.forEach { date -> DateHeader(date, isToday = date == today) }
                }
                Column(Modifier.verticalScroll(vertical)) {
                    state.rows.forEachIndexed { index, row ->
                        Row(
                            Modifier
                                .height(RowHeight)
                                .background(
                                    if (index % 2 == 1) colors.surfaceContainerLow else Color.Transparent
                                )
                        ) {
                            row.cells.forEachIndexed { i, cell ->
                                RegisterCell(state = cell, onClick = { onCellClick(row, i) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NameCell(row: RegisterRow, striped: Boolean) {
    val colors = MaterialTheme.colorScheme
    val low = row.held > 0 && row.percent < 75

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .background(if (striped) colors.surfaceContainerLow else Color.Transparent)
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.student.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = if (row.held == 0) "–" else "${row.percent}%",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = if (low) colors.error else colors.primary
            )
        }
        Text(
            text = row.student.universityId,
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DateHeader(date: LocalDate, isToday: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .width(DateColumnWidth)
            .height(HeaderHeight)
            .background(if (isToday) colors.primary else Color.Transparent),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        val textColor = if (isToday) colors.onPrimary else colors.onPrimaryContainer
        Text(
            text = date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            textAlign = TextAlign.Center
        )
        Text(
            text = date.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())),
            style = MaterialTheme.typography.labelSmall,
            color = textColor.copy(alpha = 0.8f)
        )
    }
}

@Composable
private fun RegisterCell(state: CellState, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme

    val container: Color
    val content: Color
    val icon: ImageVector?
    val description: String
    when (state) {
        CellState.PRESENT -> {
            container = colors.primaryContainer; content = colors.onPrimaryContainer
            icon = Icons.Filled.Check; description = "Present"
        }
        CellState.ABSENT -> {
            container = colors.errorContainer; content = colors.onErrorContainer
            icon = Icons.Filled.Close; description = "Absent"
        }
        CellState.PENDING -> {
            container = colors.surfaceContainerHigh; content = colors.onSurfaceVariant
            icon = null; description = "Not marked yet"
        }
        CellState.NOT_ENROLLED -> {
            container = Color.Transparent; content = colors.outline
            icon = null; description = "Not enrolled on this date"
        }
    }

    Box(
        modifier = Modifier
            .width(DateColumnWidth)
            .height(RowHeight),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            onClick = onClick,
            enabled = state != CellState.NOT_ENROLLED,
            shape = RoundedCornerShape(10.dp),
            color = container,
            contentColor = content,
            modifier = Modifier.size(42.dp)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (icon != null) {
                    Icon(icon, contentDescription = description)
                } else {
                    Text("–", style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

// ───────────────────────── Small pieces ─────────────────────────

@Composable
private fun Legend() {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LegendItem("Present", colors.primaryContainer, colors.onPrimaryContainer, Icons.Filled.Check)
        LegendItem("Absent", colors.errorContainer, colors.onErrorContainer, Icons.Filled.Close)
        Text(
            "Tap a box to change it",
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant
        )
    }
}

@Composable
private fun LegendItem(label: String, container: Color, content: Color, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = container,
            contentColor = content,
            modifier = Modifier.size(22.dp)
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
            }
        }
        Text(
            text = " $label",
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun CenterMessage(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}