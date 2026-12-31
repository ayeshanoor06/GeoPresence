package com.ayesha.geopresence.ui.teacher

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.sheets.AttendanceExport
import com.ayesha.geopresence.sheets.AttendanceRow
import com.ayesha.geopresence.sheets.SyncItem
import com.ayesha.geopresence.sheets.SyncStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** "Export" in the register: sends this class to Google Sheets, or shares it as a CSV file. */
@Composable
fun RegisterExportAction(classInfo: ClassInfo, teacher: AppUser, register: RegisterUiState) {
    val viewModel: SheetsSyncViewModel = viewModel()
    LaunchedEffect(teacher.uid) { viewModel.bind(teacher.uid) }
    val sync by viewModel.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    TextButton(onClick = { open = true; error = null }, enabled = register is RegisterUiState.Ready) {
        Text("Export")
    }
    if (!open) return

    val ready = register as? RegisterUiState.Ready ?: return
    val items = sync.items.filter { it.classId == classInfo.id }
    // Only dates on which somebody was really marked, not every date in the timetable
    val dates = ready.dates.indices
        .filter { i -> ready.rows.any { it.marks[i] != null } }
        .map { ready.dates[it].toString() }

    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Export attendance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "${classInfo.title} · ${dates.size} date${if (dates.size == 1) "" else "s"} " +
                            "with attendance"
                )
                SyncStatus.entries.forEach { status ->
                    val count = items.count { it.status == status }
                    if (count > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SyncStatusChip(status)
                            Text("$count date${if (count == 1) "" else "s"}")
                        }
                    }
                }
                if (!sync.configured) {
                    Text(
                        "To use Google Sheets, open Profile > Google Sheets sync first. " +
                                "The CSV file works without it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = { viewModel.sendDates(classInfo, dates) },
                    enabled = sync.configured && dates.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Send all dates to Google Sheets") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                val uri = withContext(Dispatchers.IO) {
                                    writeCsv(context, classInfo, csvRows(classInfo, ready, items))
                                }
                                shareCsv(context, uri)
                                open = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = "Could not create the file: ${e.localizedMessage}"
                            }
                        }
                    },
                    enabled = dates.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Share CSV file") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } }
    )
}

/** Uses the register that is already on the screen, so it also works without internet. */
private fun csvRows(
    info: ClassInfo,
    register: RegisterUiState.Ready,
    items: List<SyncItem>
): List<AttendanceRow> = register.dates.indices.flatMap { i ->
    val marks = register.rows.mapNotNull { it.marks[i] }.associateBy { it.studentUid }
    if (marks.isEmpty()) return@flatMap emptyList()
    val date = register.dates[i].toString()
    val closesAt = items.firstOrNull { it.date == date }?.closesAtMillis ?: 0L
    AttendanceExport.rows(
        info = info,
        dateKey = date,
        students = register.rows.map { it.student },
        marksByStudent = marks,
        closed = AttendanceExport.isClosed(info, date, closesAt)
    )
}

private fun writeCsv(context: Context, info: ClassInfo, rows: List<AttendanceRow>): Uri {
    val folder = File(context.cacheDir, "exports")
    folder.deleteRecursively()          // keep only the newest export on the phone
    folder.mkdirs()
    val name = AttendanceExport.tabName(info).replace(Regex("[^A-Za-z0-9-]+"), "_")
    val file = File(folder, "Attendance_$name.csv")
    file.writeText(AttendanceExport.toCsv(rows), Charsets.UTF_8)
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

private fun shareCsv(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri("Attendance", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share attendance"))
}