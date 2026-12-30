package org.peregrinus.app.feature.today

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore

/**
 * Reusable Compose route for Tela Hoje (#7).
 * Accepts shared [ReadingRepository] and [UserPreferencesStore] directly so MainActivity can
 * plug in PeregrinusContainer after PR #20 (#8) merges, without touching navigation here.
 *
 * Defaults to fail-closed [TodayRepositoryBridge.DEFAULT_CORPUS_VERIFIED_COMPLETE] until PR #20's
 * CorpusCompletenessVerifier and issue #3's real authorized ARA verification are integrated.
 */
@Composable
fun TodayRoute(
    repository: ReadingRepository,
    preferencesStore: UserPreferencesStore,
    modifier: Modifier = Modifier,
    todayEpochDay: () -> Long = { LocalDate.now().toEpochDay() },
    clockMillis: () -> Long = { System.currentTimeMillis() },
    isCorpusVerifiedComplete: (List<CorpusVerseEntity>) -> Boolean = TodayRepositoryBridge.DEFAULT_CORPUS_VERIFIED_COMPLETE,
) {
    val initialDay = remember { todayEpochDay() }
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

    LaunchedEffect(repository, preferencesStore, isCorpusVerifiedComplete) {
        try {
            TodayRepositoryBridge.observeTodayState(
                repository = repository,
                preferencesStore = preferencesStore,
                todayEpochDay = todayEpochDay,
                isCorpusVerifiedComplete = isCorpusVerifiedComplete,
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
                        isCorpusVerifiedComplete = isCorpusVerifiedComplete,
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
                        isCorpusVerifiedComplete = isCorpusVerifiedComplete,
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
