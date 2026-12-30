package org.peregrinus.app.feature.progress

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Stateless, accessible Material 3 Progress screen.
 * Status is always conveyed with explicit text and semantic descriptions, never color alone.
 *
 * Intentionally decoupled from Room/ViewModel/MainActivity until PR #16 (#4) and PR #17 (#5) are merged.
 */
@Composable
fun ProgressScreen(
    snapshot: ProgressSnapshot,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Progresso",
            style = MaterialTheme.typography.headlineSmall,
        )

        when (snapshot) {
            is ProgressSnapshot.Unavailable -> {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Progresso indisponível",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = snapshot.reason,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            is ProgressSnapshot.Ready -> {
                OverallProgressCard(snapshot)
                EstimateCard(snapshot.estimate)

                Text(
                    text = "Livros e capítulos",
                    style = MaterialTheme.typography.titleMedium,
                )
                snapshot.books.forEach { book ->
                    BookProgressCard(book)
                }

                Text(
                    text = "Histórico de leitura",
                    style = MaterialTheme.typography.titleMedium,
                )
                if (snapshot.history.isEmpty()) {
                    Text(
                        text = "Nenhuma leitura registrada ainda.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    snapshot.history.forEach { entry ->
                        HistoryEntryCard(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun OverallProgressCard(snapshot: ProgressSnapshot.Ready) {
    val percentText = formatOneDecimal(snapshot.totalProgressPercent)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription =
                    "Progresso total: $percentText por cento, ${snapshot.totalReadWords} de ${snapshot.totalWords} palavras lidas"
            },
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "$percentText% concluído",
                style = MaterialTheme.typography.titleLarge,
            )
            LinearProgressIndicator(
                progress = { snapshot.totalProgressFraction.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "${snapshot.totalReadWords} de ${snapshot.totalWords} palavras",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EstimateCard(estimate: CompletionEstimate) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Estimativa no ritmo real",
                style = MaterialTheme.typography.titleMedium,
            )
            when (estimate) {
                CompletionEstimate.Complete -> {
                    Text(
                        text = "Plano concluído.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                is CompletionEstimate.InsufficientHistory -> {
                    Text(
                        text = "Histórico insuficiente (${estimate.activeDaysInWindow} de ${estimate.requiredDays} dias ativos nos últimos ${estimate.windowDays} dias).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                is CompletionEstimate.Estimated -> {
                    val avgText = formatOneDecimal(estimate.averageWordsPerActiveDay)
                    val calendarAvgText = formatOneDecimal(estimate.averageWordsPerCalendarDay)
                    val dateText = ProgressCalculator.formatIsoEpochDay(estimate.estimatedCompletionEpochDay)
                    Text(
                        text = "Previsão: $dateText (~${estimate.remainingCalendarDaysEstimate} dias corridos, pela média recente de $calendarAvgText palavras por dia).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "Janela: ${estimate.activeDaysInWindow} dias ativos nos últimos ${estimate.windowDays} dias; ritmo nos dias ativos: $avgText palavras por dia.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun BookProgressCard(book: BookProgress) {
    val percentText = formatOneDecimal(book.progressFraction * 100.0)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = book.bookId,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "$percentText%",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            LinearProgressIndicator(
                progress = { book.progressFraction.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "Capítulos: ${book.readChapters} lidos, ${book.partialChapters} parciais, ${book.unreadChapters} não lidos",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            book.chapters.forEach { chapter ->
                Text(
                    text = "Cap. ${chapter.chapter}: ${chapter.status.accessibleLabel} (${chapter.readWords}/${chapter.totalWords} palavras)",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics {
                        contentDescription =
                            "${book.bookId} capítulo ${chapter.chapter}: ${chapter.status.accessibleLabel}, ${chapter.readWords} de ${chapter.totalWords} palavras"
                    },
                )
            }
        }
    }
}

@Composable
private fun HistoryEntryCard(entry: ReadingHistoryEntry) {
    val dateText = ProgressCalculator.formatIsoEpochDay(entry.readEpochDay)
    val retroactiveSuffix = if (entry.isRetroactive) " (Retroativo)" else ""
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription =
                    "$dateText$retroactiveSuffix: ${entry.rangeLabel}, ${entry.wordCount} palavras"
            },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "$dateText$retroactiveSuffix",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = entry.rangeLabel,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = "${entry.wordCount} palavras",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatOneDecimal(value: Double): String {
    val roundedTenths = kotlin.math.round(value * 10.0).toLong()
    val whole = roundedTenths / 10L
    val frac = kotlin.math.abs(roundedTenths % 10L)
    return "$whole.$frac"
}
