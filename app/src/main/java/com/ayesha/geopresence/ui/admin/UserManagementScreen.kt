package com.ayesha.geopresence.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.UserRole
import com.ayesha.geopresence.data.model.UserStatus
import com.ayesha.geopresence.ui.auth.ErrorBanner
import com.ayesha.geopresence.util.AppConstants
import com.ayesha.geopresence.util.Keys

private enum class UserFilter(val label: String) {
    ALL("All"), PENDING("Pending"), TEACHERS("Teachers"), STUDENTS("Students")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserManagementScreen(
    onBack: () -> Unit,
    viewModel: UserManagementViewModel = viewModel()
) {
    val state by viewModel.state.collectAsState()
    val message by viewModel.message.collectAsState()
    val saving by viewModel.saving.collectAsState()
    val colors = MaterialTheme.colorScheme

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.messageShown()
        }
    }

    var filter by rememberSaveable { mutableStateOf(UserFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf<AppUser?>(null) }

    val visible = remember(state.users, filter, query) {
        val q = query.trim()
        state.users.filter { u ->
            val byFilter = when (filter) {
                UserFilter.ALL -> true
                UserFilter.PENDING -> u.status == UserStatus.PENDING
                UserFilter.TEACHERS -> u.role == UserRole.TEACHER
                UserFilter.STUDENTS -> u.role == UserRole.STUDENT
            }
            val byQuery = q.isEmpty() ||
                    u.name.contains(q, ignoreCase = true) ||
                    u.universityId.contains(q, ignoreCase = true) ||
                    u.email.contains(q, ignoreCase = true)
            byFilter && byQuery
        }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("User management") },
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
                .padding(horizontal = 20.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search name, ID or email") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                UserFilter.entries.forEachIndexed { index, item ->
                    SegmentedButton(
                        selected = filter == item,
                        onClick = { filter = item },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = UserFilter.entries.size
                        ),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = colors.primary,
                            activeContentColor = colors.onPrimary,
                            inactiveContainerColor = colors.surfaceContainerLowest.copy(alpha = 0.6f)
                        ),
                        label = { Text(item.label) }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                state.error != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ErrorBanner(state.error.orEmpty())
                    Button(onClick = viewModel::load) { Text("Try again") }
                }

                visible.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (filter == UserFilter.PENDING) "No teachers are waiting for approval."
                        else "No users match.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(visible, key = { it.uid }) { user ->
                        UserCard(user = user, onClick = { selected = user })
                    }
                }
            }
        }
    }

    selected?.let { user ->
        UserActionDialog(
            user = user,
            knownSections = state.knownSections,
            saving = saving,
            onDismiss = { selected = null },
            onApprove = { keys ->
                viewModel.approve(user, keys)
                selected = null
            },
            onSaveSections = { keys ->
                viewModel.saveSections(user, keys)
                selected = null
            },
            onSetDisabled = { disabled ->
                viewModel.setDisabled(user, disabled)
                selected = null
            }
        )
    }
}

// ───────────────────────── List card ─────────────────────────

@Composable
private fun UserCard(user: AppUser, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme

    val (statusText, statusContainer, statusContent) = when (user.status) {
        UserStatus.ACTIVE -> Triple("Active", colors.primaryContainer, colors.onPrimaryContainer)
        UserStatus.PENDING -> Triple("Pending", colors.tertiaryContainer, colors.onTertiaryContainer)
        UserStatus.DISABLED -> Triple("Disabled", colors.errorContainer, colors.onErrorContainer)
    }

    val detail = when {
        user.role == UserRole.STUDENT ->
            "Semester ${user.semester ?: "–"} · Section ${user.section ?: "–"}"
        user.assignedSectionKeys.isEmpty() -> "No sections assigned"
        else -> "Sections: ${user.assignedSectionKeys.joinToString(", ")}"
    }

    ElevatedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = colors.surfaceContainerLowest,
            contentColor = colors.onSurface
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = colors.primaryContainer,
                contentColor = colors.onPrimaryContainer,
                modifier = Modifier.size(42.dp)
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = user.name.trim().firstOrNull()?.uppercase() ?: "?",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = user.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${user.role.label} · ${user.universityId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }

            Surface(shape = CircleShape, color = statusContainer, contentColor = statusContent) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

// ───────────────────────── Action dialog ─────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserActionDialog(
    user: AppUser,
    knownSections: List<String>,
    saving: Boolean,
    onDismiss: () -> Unit,
    onApprove: (List<String>) -> Unit,
    onSaveSections: (List<String>) -> Unit,
    onSetDisabled: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val isTeacher = user.role == UserRole.TEACHER

    var selectedSections by remember { mutableStateOf(user.assignedSectionKeys.toSet()) }
    var extraSections by remember { mutableStateOf(listOf<String>()) }
    var newSemester by remember { mutableStateOf("") }
    var newSection by remember { mutableStateOf("") }

    val chipSections = remember(knownSections, extraSections, selectedSections) {
        (knownSections + extraSections + selectedSections).distinct().sorted()
    }
    val newSemesterNumber = newSemester.toIntOrNull()
    val canAddSection = newSemesterNumber != null && newSemesterNumber in 1..8 &&
            newSection.isNotBlank()

    fun addSection() {
        val semester = newSemesterNumber ?: return
        val key = Keys.sectionKey(AppConstants.DEPARTMENT_ID, semester, newSection)
        extraSections = extraSections + key
        selectedSections = selectedSections + key
        newSemester = ""
        newSection = ""
    }

    // Main (confirm) action depends on the account's current state
    val confirmText: String
    val confirmAction: () -> Unit
    var confirmIsDanger = false
    when {
        user.status == UserStatus.PENDING -> {
            confirmText = "Approve"
            confirmAction = { onApprove(selectedSections.toList().sorted()) }
        }
        user.status == UserStatus.DISABLED -> {
            confirmText = "Enable account"
            confirmAction = { onSetDisabled(false) }
        }
        isTeacher -> {
            confirmText = "Save sections"
            confirmAction = { onSaveSections(selectedSections.toList().sorted()) }
        }
        else -> {
            confirmText = "Disable account"
            confirmAction = { onSetDisabled(true) }
            confirmIsDanger = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(user.name) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                InfoLine("University ID", user.universityId)
                InfoLine("Email", user.email)
                InfoLine("Role", user.role.label)
                InfoLine("Status", user.status.name.lowercase().replaceFirstChar { it.uppercase() })
                if (user.role == UserRole.STUDENT) {
                    InfoLine(
                        "Class",
                        "Semester ${user.semester ?: "–"} · Section ${user.section ?: "–"}"
                    )
                }

                if (isTeacher) {
                    HorizontalDivider(color = colors.outlineVariant)
                    Text(
                        "Assigned sections",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "This teacher can only see students of the selected sections.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )

                    if (chipSections.isEmpty()) {
                        Text(
                            "No sections yet. Add one below.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            chipSections.forEach { key ->
                                FilterChip(
                                    selected = key in selectedSections,
                                    onClick = {
                                        selectedSections = if (key in selectedSections)
                                            selectedSections - key else selectedSections + key
                                    },
                                    label = { Text(key) }
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = newSemester,
                            onValueChange = { newSemester = it.filter(Char::isDigit).take(1) },
                            label = { Text("Sem") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = newSection,
                            onValueChange = {
                                newSection = it.filter(Char::isLetter).take(2).uppercase()
                            },
                            label = { Text("Section") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { addSection() }, enabled = canAddSection) {
                            Text("Add")
                        }
                    }

                    if (user.status != UserStatus.DISABLED) {
                        TextButton(
                            onClick = { onSetDisabled(true) },
                            colors = ButtonDefaults.textButtonColors(contentColor = colors.error)
                        ) {
                            Text(
                                if (user.status == UserStatus.PENDING) "Reject request"
                                else "Disable account"
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = confirmAction,
                enabled = !saving,
                colors = if (confirmIsDanger) {
                    ButtonDefaults.buttonColors(
                        containerColor = colors.error,
                        contentColor = colors.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) { Text(confirmText) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.size(12.dp))
        Text(
            text = value.ifBlank { "—" },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}