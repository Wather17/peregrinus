package org.peregrinus.app.feature.today

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.UnverifiedCorpusCompletenessVerifier

/**
 * Reusable Compose route for Tela Hoje (#7).
 * Connects to the shared [ReadingRepository] and [UserPreferencesStore] from PeregrinusContainer,
 * resolves the current calendar day in the device's local [zoneId] (no hardcoded UTC),
 * and defaults to fail-closed [UnverifiedCorpusCompletenessVerifier]; MainActivity injects the
 * verified BLIVRE corpus verifier from PeregrinusContainer.
 */
@Composable
fun TodayRoute(
    repository: ReadingRepository,
    preferencesStore: UserPreferencesStore,
    modifier: Modifier = Modifier,
    zoneId: ZoneId = ZoneId.systemDefault(),
    clockMillis: () -> Long = { System.currentTimeMillis() },
    todayEpochDay: () -> Long = { TodayRepositoryBridge.localEpochDay(clockMillis(), zoneId) },
    completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
) {
    val initialDay = remember(zoneId) { todayEpochDay() }
    var state by remember(repository, preferencesStore) {
        mutableStateOf(
            TodayLogic.buildNoCorpusState(todayEpochDay = initialDay).copy(
                feedbackMessage = "Carregando plano local…",
            ),
        )
    }
    var manualDraft by remember(repository) {
        mutableStateOf(ManualReadingDraft(readDateText = TodayLogic.formatIsoEpochDay(initialDay)))
    }
    var draftRevision by remember(repository) { mutableStateOf(0) }
    var feedbackMessage by remember(repository) { mutableStateOf<String?>(null) }
    var isSubmitting by remember(repository) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(repository, preferencesStore, zoneId, completenessVerifier) {
        try {
            TodayRepositoryBridge.observeTodayState(
                repository = repository,
                preferencesStore = preferencesStore,
                todayEpochDay = todayEpochDay,
                completenessVerifier = completenessVerifier,
            ).collect { updated ->
                state = updated.copy(
                    manualDraft = manualDraft,
                    feedbackMessage = feedbackMessage ?: updated.feedbackMessage,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            state = TodayLogic.buildNoCorpusState(todayEpochDay = todayEpochDay()).copy(
                manualDraft = manualDraft,
                feedbackMessage = "Não foi possível carregar os dados locais: ${error.message ?: "erro de leitura"}.",
            )
        }
    }

    TodayScreen(
        state = state.copy(
            manualDraft = manualDraft,
            feedbackMessage = feedbackMessage ?: state.feedbackMessage,
        ),
        onToggleSegment = { segment ->
            if (isSubmitting) return@TodayScreen
            if (segment.completed) {
                feedbackMessage = "Este trecho já está marcado. Use Desfazer para reverter um registro recente."
                return@TodayScreen
            }
            isSubmitting = true
            scope.launch {
                try {
                    val outcome = TodayRepositoryBridge.recordSegment(
                        repository = repository,
                        segment = segment,
                        todayEpochDay = todayEpochDay(),
                        recordedAtEpochMillis = clockMillis(),
                        completenessVerifier = completenessVerifier,
                    )
                    feedbackMessage = when (outcome) {
                        is TodayRecordingOutcome.Recorded -> outcome.feedback
                        is TodayRecordingOutcome.AlreadyRead -> outcome.feedback
                        is TodayRecordingOutcome.Invalid -> outcome.feedback
                            ?: outcome.errors.values.firstOrNull()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    feedbackMessage = "Erro ao registrar leitura: ${error.message ?: "tente novamente"}."
                } finally {
                    isSubmitting = false
                }
            }
        },
        onManualDraftChange = { updated ->
            draftRevision++
            manualDraft = updated
            feedbackMessage = null
        },
        onSubmitManualReading = {
            if (isSubmitting) return@TodayScreen
            isSubmitting = true
            val submittedDraft = manualDraft
            val submittedRevision = draftRevision
            scope.launch {
                try {
                    val outcome = TodayRepositoryBridge.recordManualReading(
                        repository = repository,
                        draft = submittedDraft,
                        todayEpochDay = todayEpochDay(),
                        recordedAtEpochMillis = clockMillis(),
                        completenessVerifier = completenessVerifier,
                    )
                    when (outcome) {
                        is TodayRecordingOutcome.Recorded -> {
                            if (draftRevision == submittedRevision) {
                                manualDraft = ManualReadingDraft(
                                    readDateText = TodayLogic.formatIsoEpochDay(todayEpochDay()),
                                )
                            }
                            feedbackMessage = outcome.feedback
                        }
                        is TodayRecordingOutcome.AlreadyRead -> {
                            feedbackMessage = outcome.feedback
                        }
                        is TodayRecordingOutcome.Invalid -> {
                            if (draftRevision == submittedRevision) {
                                manualDraft = submittedDraft.copy(errors = outcome.errors)
                            }
                            feedbackMessage = outcome.feedback ?: "Corrija os campos indicados antes de registrar."
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    feedbackMessage = "Erro ao registrar leitura: ${error.message ?: "tente novamente"}."
                } finally {
                    isSubmitting = false
                }
            }
        },
        onUndoEvent = { eventId ->
            if (isSubmitting) return@TodayScreen
            isSubmitting = true
            scope.launch {
                try {
                    val reverted = TodayRepositoryBridge.undoEvent(repository, eventId)
                    feedbackMessage = if (reverted) {
                        "Registro desfeito. O plano foi recalculado."
                    } else {
                        "Registro já havia sido desfeito ou não foi encontrado."
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    feedbackMessage = "Erro ao desfazer registro: ${error.message ?: "tente novamente"}."
                } finally {
                    isSubmitting = false
                }
            }
        },
        modifier = modifier,
    )
}
