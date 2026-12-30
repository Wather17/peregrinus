package org.peregrinus.app.feature.plan

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.ThemeMode
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.UnverifiedCorpusCompletenessVerifier

/**
 * Thin persistence/preferences bridge connecting Tela Plano (#6) to the shared
 * ReadingRepository and UserPreferencesStore from PR #17.
 */
object PlanRepositoryBridge {
    fun observePlanConfigurations(repository: ReadingRepository): Flow<PlanConfiguration?> =
        repository.observePlan().map { entity -> entity?.toPlanConfiguration() }

    suspend fun hasLoadedCorpus(
        repository: ReadingRepository,
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): Boolean {
        val corpus = repository.getCorpusVerses()
        return corpus.isNotEmpty() && completenessVerifier.isVerifiedComplete(corpus)
    }

    suspend fun savePlan(
        repository: ReadingRepository,
        config: PlanConfiguration,
        updatedAtEpochMillis: Long,
    ) {
        // ReadingRepository.savePlan upserts reading_plans only; completed_ranges and reading_events are untouched.
        repository.savePlan(config.toEntity(updatedAtEpochMillis))
    }

    fun observePreferences(store: UserPreferencesStore): Flow<PlanPreferencesUiState> =
        store.preferences.map { prefs ->
            PlanPreferencesUiState(
                themeMode = prefs.themeMode.toPlanThemeOption(),
                showEstimatedTime = prefs.showEstimatedTime,
            )
        }

    suspend fun setThemeMode(store: UserPreferencesStore, option: PlanThemeOption) {
        store.setThemeMode(option.toThemeMode())
    }

    suspend fun setShowEstimatedTime(store: UserPreferencesStore, show: Boolean) {
        store.setShowEstimatedTime(show)
    }
}

fun ThemeMode.toPlanThemeOption(): PlanThemeOption = when (this) {
    ThemeMode.SYSTEM -> PlanThemeOption.SYSTEM
    ThemeMode.LIGHT -> PlanThemeOption.LIGHT
    ThemeMode.DARK -> PlanThemeOption.DARK
}

fun PlanThemeOption.toThemeMode(): ThemeMode = when (this) {
    PlanThemeOption.SYSTEM -> ThemeMode.SYSTEM
    PlanThemeOption.LIGHT -> ThemeMode.LIGHT
    PlanThemeOption.DARK -> ThemeMode.DARK
}
