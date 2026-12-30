package org.peregrinus.app.feature.plan

/**
 * Pure UI-layer theme option mirroring data.ThemeMode without coupling form tests to Android/DataStore.
 */
enum class PlanThemeOption(val label: String) {
    SYSTEM("Sistema"),
    LIGHT("Claro"),
    DARK("Escuro"),
}

data class PlanPreferencesUiState(
    val themeMode: PlanThemeOption = PlanThemeOption.SYSTEM,
    val showEstimatedTime: Boolean = true,
)

/**
 * Pure Kotlin state controller for the Plan screen (ViewModel-equivalent without extra lifecycle deps).
 * Validates drafts before persistence, never wipes [PlanFormState.savedConfig] on invalid edits or
 * save errors, and keeps corpus availability strictly honest.
 */
class PlanConfigStateHolder(
    initialState: PlanFormState = PlanFormState(corpusLoaded = false),
) {
    var state: PlanFormState = initialState
        private set

    private var hasUnsavedDraftChanges: Boolean = false
    private var draftRevision: Long = 0

    /** Revision of the draft captured by the next save operation. */
    fun currentDraftRevision(): Long = draftRevision

    fun onHydrateFromStorage(savedConfig: PlanConfiguration?, corpusLoaded: Boolean) {
        state = if (savedConfig != null && !hasUnsavedDraftChanges) {
            PlanConfigReducer.fromSavedConfig(savedConfig, corpusLoaded = corpusLoaded)
        } else {
            state.copy(
                savedConfig = savedConfig ?: state.savedConfig,
                corpusLoaded = corpusLoaded,
            )
        }
    }

    fun onCorpusLoadedChanged(corpusLoaded: Boolean) {
        state = state.copy(corpusLoaded = corpusLoaded)
    }

    /**
     * Re-hydrates form fields when an external confirmed action (such as local backup import)
     * replaces the stored plan, while bumping [draftRevision] so older in-flight saves cannot
     * overwrite the newly imported plan.
     */
    fun onExternalPlanImported(savedConfig: PlanConfiguration?, corpusLoaded: Boolean) {
        if (savedConfig == null) return
        draftRevision += 1
        hasUnsavedDraftChanges = false
        state = PlanConfigReducer.fromSavedConfig(savedConfig, corpusLoaded = corpusLoaded)
    }

    fun updateStartDate(text: String) = edit { PlanConfigReducer.updateStartDate(it, text) }

    fun updateEndDate(text: String) = edit { PlanConfigReducer.updateEndDate(it, text) }

    fun updateScheduleMode(mode: ScheduleMode) = edit { PlanConfigReducer.updateScheduleMode(it, mode) }

    fun toggleWeekday(isoDayOfWeek: Int) = edit { PlanConfigReducer.toggleWeekday(it, isoDayOfWeek) }

    fun updateCyclePattern(pattern: String) = edit { PlanConfigReducer.updateCyclePattern(it, pattern) }

    fun updateCycleAnchorDate(text: String) = edit { PlanConfigReducer.updateCycleAnchorDate(it, text) }

    fun applyShift12x36Preset(readOnShiftDay: Boolean) =
        edit { PlanConfigReducer.applyShift12x36Preset(it, readOnShiftDay) }

    fun updateWordsPerMinute(text: String) = edit { PlanConfigReducer.updateWordsPerMinute(it, text) }

    fun updateDailyWordLimit(text: String) = edit { PlanConfigReducer.updateDailyWordLimit(it, text) }

    fun updateMarginPercent(text: String) = edit { PlanConfigReducer.updateMarginPercent(it, text) }

    /**
     * Validates the current draft. Returns the validated [PlanConfiguration] to persist when valid,
     * or null when invalid (preserving [PlanFormState.savedConfig] and recording field errors).
     */
    fun prepareSave(): PlanConfiguration? = when (val result = PlanConfigValidator.validate(state)) {
        is PlanValidationResult.Valid -> {
            state = state.copy(errors = emptyMap(), statusMessage = null)
            result.config
        }
        is PlanValidationResult.Invalid -> {
            state = state.copy(
                errors = result.errors,
                statusMessage = "Corrija os campos indicados antes de salvar.",
            )
            null
        }
    }

    fun onSaveSucceeded(savedConfig: PlanConfiguration, submittedRevision: Long = draftRevision) {
        // An older asynchronous save may finish after the user has started editing again.
        // Keep that newer draft protected from the repository Flow's saved-value emission.
        if (submittedRevision == draftRevision) hasUnsavedDraftChanges = false
        state = state.copy(
            savedConfig = savedConfig,
            errors = emptyMap(),
            statusMessage = "Plano salvo. O progresso existente foi preservado.",
        )
    }

    fun onSaveFailed(message: String) {
        state = state.copy(
            // Preserve previous savedConfig intact on storage failure.
            statusMessage = "Não foi possível salvar o plano: $message",
        )
    }

    private fun edit(transform: (PlanFormState) -> PlanFormState) {
        draftRevision += 1
        hasUnsavedDraftChanges = true
        state = transform(state)
    }
}
