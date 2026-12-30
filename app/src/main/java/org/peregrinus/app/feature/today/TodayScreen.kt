package org.peregrinus.app.feature.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

/**
 * Stateless, accessible Material 3 Today screen.
 * Preserves and displays multiple non-contiguous segments scheduled for the same date,
 * keeps recalculation notices discrete, avoids penalties/streaks, and never invents corpus data.
 *
 * Intentionally decoupled from Room/ViewModel/MainActivity until PR #16 (#4), PR #17 (#5), and PR #19 (#6) merge.
 */
@Composable
fun TodayScreen(
    state: TodayUiState,
    onToggleSegment: (TodayRecommendedSegment) -> Unit,
    onManualDraftChange: (ManualReadingDraft) -> Unit,
    onSubmitManualReading: () -> Unit,
    onUndoEvent: (Long) -> Unit,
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
            text = "Hoje",
            style = MaterialTheme.typography.headlineSmall,
        )

        if (state.recalculated) {
            Text(
                text = "Plano recalculado conforme seu progresso real.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.hasCorpus) {
            OverallProgressSummary(state)
        }

        when (state.status) {
            TodayPlanStatus.NO_CORPUS -> {
                StatusCard(
                    title = "Dataset indisponível",
                    body = "Nenhum dataset de leitura completo está carregado. Recomendações e métricas ficam ocultas até a importação de um corpus válido.",
                )
            }
            TodayPlanStatus.NO_PLAN -> {
                StatusCard(
                    title = "Sem plano ativo",
                    body = "Configure datas, dias de leitura e limite diário na aba Plano para receber sua recomendação.",
                )
            }
            TodayPlanStatus.COMPLETE -> {
                StatusCard(
                    title = "Plano concluído",
                    body = "Todo o corpus disponível já foi registrado como lido.",
                )
            }
            TodayPlanStatus.NO_READING_DAYS -> {
                StatusCard(
                    title = "Sem dias de leitura",
                    body = "Nenhum dia disponível foi selecionado para o período atual. Ajuste a disponibilidade na aba Plano.",
                )
            }
            TodayPlanStatus.REST_DAY -> {
                val nextText = state.recommendedEpochDay?.let {
                    " Próxima leitura prevista em ${TodayLogic.formatIsoEpochDay(it)}."
                }.orEmpty()
                StatusCard(
                    title = "Dia de folga",
                    body = "Nenhuma leitura programada para hoje.$nextText",
                )
            }
            TodayPlanStatus.OVER_LIMIT -> {
                val body = if (state.minimumDailyWordLimit != null) {
                    "Há um versículo com ${state.minimumDailyWordLimit} palavras, acima do limite diário atual. Aumente o limite na aba Plano para viabilizar o plano."
                } else {
                    val dateHint = state.suggestedEndEpochDay?.let {
                        " Nova data sugerida: ${TodayLogic.formatIsoEpochDay(it)}."
                    }.orEmpty()
                    "A carga necessária ultrapassa o limite diário configurado.$dateHint"
                }
                StatusCard(
                    title = "Acima do limite diário",
                    body = body,
                )
            }
            TodayPlanStatus.DEADLINE_PASSED -> {
                val nextDate = state.recommendedEpochDay?.let { TodayLogic.formatIsoEpochDay(it) }
                val suggested = state.suggestedEndEpochDay?.let { TodayLogic.formatIsoEpochDay(it) }
                StatusCard(
                    title = "Prazo vencido — redistribuído",
                    body = buildString {
                        append("O restante foi recalculado sem acumular atrasos.")
                        if (nextDate != null) append(" Próximo dia selecionado: $nextDate.")
                        if (suggested != null) append(" Novo prazo viável sugerido: $suggested.")
                    },
                )
                RecommendationChecklistCard(state = state, onToggleSegment = onToggleSegment)
            }
            TodayPlanStatus.ACTIVE -> {
                RecommendationChecklistCard(state = state, onToggleSegment = onToggleSegment)
            }
        }

        state.lastUndoBanner?.let { banner ->
            UndoCard(banner = banner, onUndoEvent = onUndoEvent)
        }

        state.feedbackMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.hasCorpus) {
            ManualReadingFormCard(
                draft = state.manualDraft,
                onDraftChange = onManualDraftChange,
                onSubmit = onSubmitManualReading,
            )
        }
    }
}

@Composable
private fun OverallProgressSummary(state: TodayUiState) {
    val percent = kotlin.math.round(state.totalProgressFraction * 1000.0).toLong()
    val percentLabel = "${percent / 10L}.${kotlin.math.abs(percent % 10L)}%"
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription =
                    "Progresso geral: $percentLabel, ${state.totalReadWords} de ${state.totalCorpusWords} palavras lidas"
            },
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "Progresso geral: $percentLabel (${state.totalReadWords}/${state.totalCorpusWords} palavras)",
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearProgressIndicator(
                progress = { state.totalProgressFraction.toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RecommendationChecklistCard(
    state: TodayUiState,
    onToggleSegment: (TodayRecommendedSegment) -> Unit,
) {
    if (state.recommendedSegments.isEmpty()) return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val headerDate = state.recommendedEpochDay?.let {
                " (${TodayLogic.formatIsoEpochDay(it)})"
            }.orEmpty()
            Text(
                text = "Leitura recomendada$headerDate",
                style = MaterialTheme.typography.titleMedium,
            )
            val effortText = buildString {
                append("${state.recommendedWords} palavras")
                state.estimatedMinutes?.let { append(" • ~$it min") }
            }
            Text(
                text = effortText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.recommendedSegments.forEach { segment ->
                val statusLabel = if (segment.completed) "Lido" else "Pendente"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription =
                                "${segment.label}, ${segment.words} palavras, $statusLabel"
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = segment.completed,
                        onCheckedChange = { onToggleSegment(segment) },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = segment.label,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = "${segment.words} palavras • $statusLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UndoCard(
    banner: TodayUndoBanner,
    onUndoEvent: (Long) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Último registro: ${banner.label}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "${TodayLogic.formatIsoEpochDay(banner.readEpochDay)} • ${banner.newlyReadWords} novas",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = { onUndoEvent(banner.eventId) }) {
                Text("Desfazer")
            }
        }
    }
}

@Composable
private fun ManualReadingFormCard(
    draft: ManualReadingDraft,
    onDraftChange: (ManualReadingDraft) -> Unit,
    onSubmit: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Registrar leitura adicional ou retroativa",
                style = MaterialTheme.typography.titleMedium,
            )
            draft.errors[TodayField.GENERAL]?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            OutlinedTextField(
                value = draft.readDateText,
                onValueChange = {
                    onDraftChange(draft.copy(readDateText = it, errors = draft.errors - TodayField.READ_DATE))
                },
                label = { Text("Data da leitura (AAAA-MM-DD)") },
                isError = draft.errors.containsKey(TodayField.READ_DATE),
                supportingText = draft.errors[TodayField.READ_DATE]?.let { msg -> { Text(msg) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft.startBookId,
                    onValueChange = {
                        onDraftChange(draft.copy(startBookId = it, errors = draft.errors - TodayField.START_BOOK))
                    },
                    label = { Text("Livro inicial") },
                    isError = draft.errors.containsKey(TodayField.START_BOOK),
                    supportingText = draft.errors[TodayField.START_BOOK]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = draft.startChapterText,
                    onValueChange = {
                        onDraftChange(draft.copy(startChapterText = it, errors = draft.errors - TodayField.START_CHAPTER))
                    },
                    label = { Text("Cap.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = draft.errors.containsKey(TodayField.START_CHAPTER),
                    supportingText = draft.errors[TodayField.START_CHAPTER]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
                OutlinedTextField(
                    value = draft.startVerseText,
                    onValueChange = {
                        onDraftChange(draft.copy(startVerseText = it, errors = draft.errors - TodayField.START_VERSE))
                    },
                    label = { Text("Vers.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = draft.errors.containsKey(TodayField.START_VERSE),
                    supportingText = draft.errors[TodayField.START_VERSE]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = draft.endBookId,
                    onValueChange = {
                        onDraftChange(draft.copy(endBookId = it, errors = draft.errors - TodayField.END_BOOK))
                    },
                    label = { Text("Livro final (opc.)") },
                    isError = draft.errors.containsKey(TodayField.END_BOOK),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = draft.endChapterText,
                    onValueChange = {
                        onDraftChange(draft.copy(endChapterText = it, errors = draft.errors - TodayField.END_CHAPTER))
                    },
                    label = { Text("Cap.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = draft.errors.containsKey(TodayField.END_CHAPTER),
                    supportingText = draft.errors[TodayField.END_CHAPTER]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
                OutlinedTextField(
                    value = draft.endVerseText,
                    onValueChange = {
                        onDraftChange(draft.copy(endVerseText = it, errors = draft.errors - TodayField.END_VERSE))
                    },
                    label = { Text("Vers.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = draft.errors.containsKey(TodayField.END_VERSE),
                    supportingText = draft.errors[TodayField.END_VERSE]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.weight(0.6f),
                )
            }
            Button(
                onClick = onSubmit,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Registrar leitura")
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, body: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
