
package com.ayesha.geopresence.ui.student

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ayesha.geopresence.ui.auth.ErrorBanner
import com.ayesha.geopresence.ui.components.AttendanceRing

@Composable
fun SubjectSummaryCard(
    state: StudentSubjectUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = colors.surfaceContainerLowest,
            contentColor = colors.onSurface
        ),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "Class attendance by subject",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            when (state) {
                StudentSubjectUiState.Loading -> CircularProgressIndicator()

                is StudentSubjectUiState.Error -> {
                    ErrorBanner(state.message)
                    Button(onClick = onRetry) { Text("Try again") }
                }

                is StudentSubjectUiState.Ready -> {
                    if (state.subjects.isEmpty()) {
                        Text(
                            "No subjects have been added for your section yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                    state.subjects.forEach { subject ->
                        val low = subject.held > 0 && subject.percent < state.threshold
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    subject.info.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    if (subject.held == 0) "No classes held yet"
                                    else "Attended ${subject.attended} of ${subject.held}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                                if (low) {
                                    Text(
                                        "Below ${state.threshold}%",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.error,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (subject.held > 0) {
                                AttendanceRing(
                                    percent = subject.percent,
                                    trackColor = colors.primaryContainer,
                                    progressColor = if (low) colors.error else colors.primary,
                                    textColor = colors.onSurface,
                                    diameter = 52.dp,
                                    strokeWidth = 6.dp,
                                    textStyle = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}