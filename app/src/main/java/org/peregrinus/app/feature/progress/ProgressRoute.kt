package org.peregrinus.app.feature.progress

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import org.peregrinus.app.data.ReadingRepository

/**
 * Reusable Compose route for Tela Progresso (#8).
 * Accepts the shared [ReadingRepository] directly so MainActivity can plug in
 * PeregrinusContainer.readingRepository after PR #19 (#6) merges, without touching navigation here.
 *
 * Defaults to [UnverifiedCorpusCompletenessVerifier]; MainActivity injects the verified
 * BLIVRE corpus verifier from PeregrinusContainer.
 */
@Composable
fun ProgressRoute(
    repository: ReadingRepository,
    modifier: Modifier = Modifier,
    recordedAtZoneId: ZoneId = ZoneId.systemDefault(),
    todayEpochDay: () -> Long = { LocalDate.now(recordedAtZoneId).toEpochDay() },
    completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    paceWindowDays: Int = ProgressCalculator.DEFAULT_PACE_WINDOW_DAYS,
    minimumActiveDays: Int = ProgressCalculator.DEFAULT_MINIMUM_ACTIVE_DAYS,
) {
    var snapshot by remember(repository) {
        mutableStateOf<ProgressSnapshot>(
            ProgressSnapshot.Unavailable(
                reason = "Carregando progresso local…",
                availability = CorpusAvailability.MISSING,
            ),
        )
    }

    LaunchedEffect(repository, completenessVerifier, paceWindowDays, minimumActiveDays) {
        try {
            ProgressRepositoryBridge.observeProgress(
                repository = repository,
                todayEpochDay = todayEpochDay,
                recordedAtZoneId = recordedAtZoneId,
                completenessVerifier = completenessVerifier,
                paceWindowDays = paceWindowDays,
                minimumActiveDays = minimumActiveDays,
            ).collect { updated ->
                snapshot = updated
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            snapshot = ProgressSnapshot.Unavailable(
                reason = "Não foi possível carregar o progresso local: ${error.message ?: "erro de leitura"}.",
                availability = CorpusAvailability.INCOMPLETE,
            )
        }
    }

    ProgressScreen(
        snapshot = snapshot,
        modifier = modifier,
    )
}
