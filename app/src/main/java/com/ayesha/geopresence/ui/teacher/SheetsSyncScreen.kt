package com.ayesha.geopresence.ui.teacher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.sheets.SyncItem
import com.ayesha.geopresence.sheets.SyncStatus
import com.ayesha.geopresence.ui.auth.ErrorBanner

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetsSyncScreen(teacher: AppUser, onBack: () -> Unit) {
    val viewModel: SheetsSyncViewModel = viewModel()
    LaunchedEffect(teacher.uid) { viewModel.bind(teacher.uid) }
    val state by viewModel.state.collectAsState()
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                title = { Text("Google Sheets sync") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = colors.surfaceContainerLowest,
                        contentColor = colors.onSurface
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Your Google Sheet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = state.url,
                            onValueChange = viewModel::setUrl,
                            label = { Text("Web app URL") },
                            placeholder = { Text("https://script.google.com/…/exec") },
                            singleLine = true,
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = state.token,
                            onValueChange = viewModel::setToken,
                            label = { Text("Secret token") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(
                                onClick = viewModel::testConnection,
                                enabled = !state.busy,
                                modifier = Modifier.weight(1.4f)
                            ) { Text("Test connection") }
                            Button(
                                onClick = viewModel::save,
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f)
                            ) { Text("Save") }
                        }
                        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.message?.let {
                            if (state.isError) ErrorBanner(it)
                            else Text(it, color = colors.primary, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            "The URL and token are encrypted and stay on this phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                val failed = state.items.count { it.status == SyncStatus.FAILED }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Sync status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Pending ${state.items.count { it.status == SyncStatus.PENDING }} · " +
                                "Synced ${state.items.count { it.status == SyncStatus.SYNCED }} · " +
                                "Failed $failed",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                    if (failed > 0) {
                        Button(onClick = viewModel::retryFailed) { Text("Retry failed") }
                    }
                    if (state.items.isEmpty()) {
                        Text(
                            "Nothing yet. A class appears here after you take attendance or change a mark.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }

            items(state.items, key = { "${it.classId}_${it.date}" }) { SyncItemCard(it) }
        }
    }
}

@Composable
private fun SyncItemCard(item: SyncItem) {
    val colors = MaterialTheme.colorScheme
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = colors.surfaceContainerLowest,
            contentColor = colors.onSurface
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "${item.date} · ${item.sectionLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                item.lastError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error)
                }
            }
            SyncStatusChip(item.status)
        }
    }
}

@Composable
fun SyncStatusChip(status: SyncStatus) {
    val colors = MaterialTheme.colorScheme
    val (text, container, content) = when (status) {
        SyncStatus.PENDING -> Triple("Pending", colors.tertiaryContainer, colors.onTertiaryContainer)
        SyncStatus.SYNCED -> Triple("Synced", colors.primaryContainer, colors.onPrimaryContainer)
        SyncStatus.FAILED -> Triple("Failed", colors.errorContainer, colors.onErrorContainer)
    }
    Surface(shape = CircleShape, color = container, contentColor = content) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}