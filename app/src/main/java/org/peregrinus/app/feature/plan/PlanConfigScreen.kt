package org.peregrinus.app.feature.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.peregrinus.app.data.BundledCorpus

private val WEEKDAY_LABELS = listOf(
    1 to ("Seg" to "Segunda-feira"),
    2 to ("Ter" to "Terça-feira"),
    3 to ("Qua" to "Quarta-feira"),
    4 to ("Qui" to "Quinta-feira"),
    5 to ("Sex" to "Sexta-feira"),
    6 to ("Sáb" to "Sábado"),
    7 to ("Dom" to "Domingo"),
)

/**
 * Stateless, accessible Material 3 form for configuring plan dates, weekly or cyclic (including 12x36)
 * schedules, reading speed, daily word limit, reserve margin, and local display preferences.
 */
@Composable
fun PlanConfigScreen(
    state: PlanFormState,
    onStartDateChange: (String) -> Unit,
    onEndDateChange: (String) -> Unit,
    onScheduleModeChange: (ScheduleMode) -> Unit,
    onToggleWeekday: (Int) -> Unit,
    onCyclePatternChange: (String) -> Unit,
    onCycleAnchorDateChange: (String) -> Unit,
    onApplyShift12x36: (readOnShiftDay: Boolean) -> Unit,
    onWordsPerMinuteChange: (String) -> Unit,
    onDailyWordLimitChange: (String) -> Unit,
    onMarginPercentChange: (String) -> Unit,
    onSaveClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSaving: Boolean = false,
    preferences: PlanPreferencesUiState = PlanPreferencesUiState(),
    onThemeModeChange: (PlanThemeOption) -> Unit = {},
    onShowEstimatedTimeChange: (Boolean) -> Unit = {},
    trailingContent: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "Configuração do plano",
            style = MaterialTheme.typography.headlineSmall,
        )

        if (!state.corpusLoaded) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Nenhum dataset de leitura carregado. Você pode preparar o plano agora; o cálculo diário aguarda um corpus válido.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
        }

        if (!state.hasSavedPlan) {
            Text(
                text = "Nenhum plano salvo ainda.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        OutlinedTextField(
            value = state.startDateText,
            onValueChange = onStartDateChange,
            label = { Text("Data inicial (AAAA-MM-DD)") },
            isError = state.errors.containsKey(PlanField.START_DATE),
            supportingText = state.errors[PlanField.START_DATE]?.let { msg -> { Text(msg) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.endDateText,
            onValueChange = onEndDateChange,
            label = { Text("Data final (AAAA-MM-DD)") },
            isError = state.errors.containsKey(PlanField.END_DATE),
            supportingText = state.errors[PlanField.END_DATE]?.let { msg -> { Text(msg) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            text = "Disponibilidade",
            style = MaterialTheme.typography.titleMedium,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModeButton(
                label = "Semanal",
                selected = state.scheduleMode == ScheduleMode.WEEKLY,
                onClick = { onScheduleModeChange(ScheduleMode.WEEKLY) },
                modifier = Modifier.weight(1f),
            )
            ModeButton(
                label = "Cíclico",
                selected = state.scheduleMode == ScheduleMode.CYCLIC,
                onClick = { onScheduleModeChange(ScheduleMode.CYCLIC) },
                modifier = Modifier.weight(1f),
            )
        }

        when (state.scheduleMode) {
            ScheduleMode.WEEKLY -> {
                WeeklyDaySelector(
                    mask = state.weeklyDaysMask,
                    onToggleWeekday = onToggleWeekday,
                )
                state.errors[PlanField.WEEKLY_DAYS]?.let { msg ->
                    Text(
                        text = msg,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            ScheduleMode.CYCLIC -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onApplyShift12x36(true) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("12×36 (plantão)")
                    }
                    OutlinedButton(
                        onClick = { onApplyShift12x36(false) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("12×36 (folga)")
                    }
                }
                OutlinedTextField(
                    value = state.cyclePattern,
                    onValueChange = onCyclePatternChange,
                    label = { Text("Padrão do ciclo (1 = leitura, 0 = folga)") },
                    isError = state.errors.containsKey(PlanField.CYCLE_PATTERN),
                    supportingText = state.errors[PlanField.CYCLE_PATTERN]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.cycleAnchorDateText,
                    onValueChange = onCycleAnchorDateChange,
                    label = { Text("Data-âncora do ciclo (AAAA-MM-DD)") },
                    isError = state.errors.containsKey(PlanField.CYCLE_ANCHOR_DATE),
                    supportingText = state.errors[PlanField.CYCLE_ANCHOR_DATE]?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        OutlinedTextField(
            value = state.wordsPerMinuteText,
            onValueChange = onWordsPerMinuteChange,
            label = { Text("Velocidade (palavras/min)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = state.errors.containsKey(PlanField.WORDS_PER_MINUTE),
            supportingText = state.errors[PlanField.WORDS_PER_MINUTE]?.let { msg -> { Text(msg) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.dailyWordLimitText,
            onValueChange = onDailyWordLimitChange,
            label = { Text("Limite diário (palavras)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = state.errors.containsKey(PlanField.DAILY_WORD_LIMIT),
            supportingText = state.errors[PlanField.DAILY_WORD_LIMIT]?.let { msg -> { Text(msg) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = state.marginPercentText,
            onValueChange = onMarginPercentChange,
            label = { Text("Margem de reserva (0 a 90%)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            isError = state.errors.containsKey(PlanField.MARGIN_PERCENT),
            supportingText = state.errors[PlanField.MARGIN_PERCENT]?.let { msg -> { Text(msg) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        state.statusMessage?.let { message ->
            Text(
                text = message,
                color = if (state.hasValidationErrors) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Button(
            onClick = onSaveClick,
            enabled = !isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Salvar plano")
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Preferências",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "Tema",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlanThemeOption.entries.forEach { option ->
                        ModeButton(
                            label = option.label,
                            selected = preferences.themeMode == option,
                            onClick = { onThemeModeChange(option) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Mostrar tempo estimado",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = preferences.showEstimatedTime,
                        onCheckedChange = onShowEstimatedTimeChange,
                        modifier = Modifier.semantics {
                            contentDescription = "Mostrar tempo estimado ${if (preferences.showEstimatedTime) "ativado" else "desativado"}"
                        },
                    )
                }
            }
        }

        trailingContent()

        Text(
            text = BundledCorpus.ATTRIBUTION,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semanticModifier = modifier.semantics {
        this.selected = selected
        contentDescription = "$label ${if (selected) "selecionado" else "não selecionado"}"
    }
    if (selected) {
        Button(onClick = onClick, modifier = semanticModifier) {
            Text(label)
        }
    } else {
        OutlinedButton(onClick = onClick, modifier = semanticModifier) {
            Text(label)
        }
    }
}

@Composable
private fun WeeklyDaySelector(
    mask: Int,
    onToggleWeekday: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WEEKDAY_LABELS.chunked(4).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { (isoDay, labels) ->
                    val (shortLabel, fullLabel) = labels
                    val isSelected = ReadingSchedule.Weekly.isIsoDaySelected(mask, isoDay)
                    val buttonModifier = Modifier
                        .weight(1f)
                        .semantics {
                            selected = isSelected
                            contentDescription = "$fullLabel ${if (isSelected) "selecionado" else "não selecionado"}"
                        }
                    if (isSelected) {
                        Button(onClick = { onToggleWeekday(isoDay) }, modifier = buttonModifier) {
                            Text(shortLabel)
                        }
                    } else {
                        OutlinedButton(onClick = { onToggleWeekday(isoDay) }, modifier = buttonModifier) {
                            Text(shortLabel)
                        }
                    }
                }
            }
        }
    }
}
