package org.peregrinus.app.feature.plan

/**
 * Validated, immutable reading plan configuration aligned with the fields persisted
 * in PR #17 (ReadingPlanEntity) without coupling directly to Room or AdaptivePlanner.
 */
data class PlanConfiguration(
    val startEpochDay: Long,
    val endEpochDay: Long,
    val schedule: ReadingSchedule,
    val wordsPerMinute: Int,
    val dailyWordLimit: Long,
    val marginFraction: Double,
) {
    val scheduleMode: String
        get() = schedule.modeName

    /** For WEEKLY mode: active 7-bit mask. For CYCLIC mode: preserved fallback mask (0). */
    val readingDaysMask: Int
        get() = (schedule as? ReadingSchedule.Weekly)?.readingDaysMask ?: 0

    val cyclePattern: String?
        get() = (schedule as? ReadingSchedule.Cyclic)?.pattern

    val cycleAnchorEpochDay: Long?
        get() = (schedule as? ReadingSchedule.Cyclic)?.anchorEpochDay

    init {
        require(endEpochDay >= startEpochDay) { "endEpochDay must be >= startEpochDay" }
        require(wordsPerMinute > 0) { "wordsPerMinute must be positive" }
        require(dailyWordLimit > 0L) { "dailyWordLimit must be positive" }
        require(marginFraction.isFinite() && marginFraction in 0.0..MAX_MARGIN_FRACTION) {
            "marginFraction must be between 0.0 and $MAX_MARGIN_FRACTION"
        }
    }

    companion object {
        const val MAX_MARGIN_FRACTION: Double = 0.9
        const val MAX_MARGIN_PERCENT: Double = 90.0
    }
}

enum class ScheduleMode {
    WEEKLY,
    CYCLIC,
}

enum class PlanField {
    START_DATE,
    END_DATE,
    WEEKLY_DAYS,
    CYCLE_PATTERN,
    CYCLE_ANCHOR_DATE,
    WORDS_PER_MINUTE,
    DAILY_WORD_LIMIT,
    MARGIN_PERCENT,
}

/**
 * Editable form state for the Plan screen.
 * Distinguishes "no saved plan yet" ([savedConfig] == null) from an invalid draft ([errors].isNotEmpty()).
 * Never holds or mutates recorded reading progress.
 * [corpusLoaded] remains false until a real validated dataset is imported.
 */
data class PlanFormState(
    val startDateText: String = "",
    val endDateText: String = "",
    val scheduleMode: ScheduleMode = ScheduleMode.WEEKLY,
    val weeklyDaysMask: Int = ReadingSchedule.Weekly.ALL_DAYS_MASK,
    val cyclePattern: String = ReadingSchedule.SHIFT_12X36_READ_ON_SHIFT_PATTERN,
    val cycleAnchorDateText: String = "",
    val wordsPerMinuteText: String = "200",
    val dailyWordLimitText: String = "3000",
    val marginPercentText: String = "0",
    val savedConfig: PlanConfiguration? = null,
    val errors: Map<PlanField, String> = emptyMap(),
    val statusMessage: String? = null,
    val corpusLoaded: Boolean = false,
) {
    val hasSavedPlan: Boolean
        get() = savedConfig != null

    val hasValidationErrors: Boolean
        get() = errors.isNotEmpty()
}

sealed interface PlanValidationResult {
    data class Valid(val config: PlanConfiguration) : PlanValidationResult
    data class Invalid(val errors: Map<PlanField, String>) : PlanValidationResult
}

object PlanConfigValidator {
    fun validate(state: PlanFormState): PlanValidationResult {
        val errors = linkedMapOf<PlanField, String>()

        val startEpochDay = IsoEpochDate.parseOrNull(state.startDateText)
        if (startEpochDay == null) {
            errors[PlanField.START_DATE] = "Informe uma data inicial válida (AAAA-MM-DD)."
        }

        val endEpochDay = IsoEpochDate.parseOrNull(state.endDateText)
        if (endEpochDay == null) {
            errors[PlanField.END_DATE] = "Informe uma data final válida (AAAA-MM-DD)."
        } else if (startEpochDay != null && endEpochDay < startEpochDay) {
            errors[PlanField.END_DATE] = "A data final deve ser igual ou posterior à data inicial."
        }

        val schedule: ReadingSchedule? = when (state.scheduleMode) {
            ScheduleMode.WEEKLY -> {
                val mask = state.weeklyDaysMask and ReadingSchedule.Weekly.ALL_DAYS_MASK
                if (mask == 0) {
                    errors[PlanField.WEEKLY_DAYS] = "Selecione pelo menos um dia de leitura na semana."
                    null
                } else {
                    ReadingSchedule.Weekly(mask)
                }
            }
            ScheduleMode.CYCLIC -> {
                val normalizedPattern = state.cyclePattern.trim()
                val validPattern = normalizedPattern.isNotEmpty() &&
                    normalizedPattern.all { it == '0' || it == '1' } &&
                    normalizedPattern.contains('1')
                if (!validPattern) {
                    errors[PlanField.CYCLE_PATTERN] =
                        "Use apenas '1' (leitura) e '0' (folga), com pelo menos um '1'."
                }
                val anchorEpochDay = IsoEpochDate.parseOrNull(state.cycleAnchorDateText)
                if (anchorEpochDay == null) {
                    errors[PlanField.CYCLE_ANCHOR_DATE] = "Informe uma data-âncora válida (AAAA-MM-DD)."
                }
                if (validPattern && anchorEpochDay != null) {
                    ReadingSchedule.Cyclic(normalizedPattern, anchorEpochDay)
                } else {
                    null
                }
            }
        }

        val wordsPerMinute = state.wordsPerMinuteText.trim().toIntOrNull()
        if (wordsPerMinute == null || wordsPerMinute <= 0) {
            errors[PlanField.WORDS_PER_MINUTE] = "Informe uma velocidade positiva em palavras por minuto."
        }

        val dailyWordLimit = state.dailyWordLimitText.trim().toLongOrNull()
        if (dailyWordLimit == null || dailyWordLimit <= 0L) {
            errors[PlanField.DAILY_WORD_LIMIT] = "Informe um limite diário positivo de palavras."
        }

        val marginPercent = state.marginPercentText.trim().replace(',', '.').toDoubleOrNull()
        if (marginPercent == null ||
            !marginPercent.isFinite() ||
            marginPercent < 0.0 ||
            marginPercent > PlanConfiguration.MAX_MARGIN_PERCENT
        ) {
            errors[PlanField.MARGIN_PERCENT] = "Informe uma margem entre 0 e 90%."
        }

        if (errors.isNotEmpty()) {
            return PlanValidationResult.Invalid(errors)
        }

        return PlanValidationResult.Valid(
            PlanConfiguration(
                startEpochDay = startEpochDay!!,
                endEpochDay = endEpochDay!!,
                schedule = schedule!!,
                wordsPerMinute = wordsPerMinute!!,
                dailyWordLimit = dailyWordLimit!!,
                marginFraction = marginPercent!! / 100.0,
            ),
        )
    }
}

/**
 * Pure state reducer for the Plan configuration form.
 * When a draft is invalid, [save] preserves [PlanFormState.savedConfig] untouched.
 */
object PlanConfigReducer {
    fun fromSavedConfig(
        config: PlanConfiguration,
        corpusLoaded: Boolean = false,
    ): PlanFormState = when (val schedule = config.schedule) {
        is ReadingSchedule.Weekly -> PlanFormState(
            startDateText = IsoEpochDate.format(config.startEpochDay),
            endDateText = IsoEpochDate.format(config.endEpochDay),
            scheduleMode = ScheduleMode.WEEKLY,
            weeklyDaysMask = schedule.readingDaysMask,
            wordsPerMinuteText = config.wordsPerMinute.toString(),
            dailyWordLimitText = config.dailyWordLimit.toString(),
            marginPercentText = formatPercent(config.marginFraction * 100.0),
            savedConfig = config,
            corpusLoaded = corpusLoaded,
        )
        is ReadingSchedule.Cyclic -> PlanFormState(
            startDateText = IsoEpochDate.format(config.startEpochDay),
            endDateText = IsoEpochDate.format(config.endEpochDay),
            scheduleMode = ScheduleMode.CYCLIC,
            cyclePattern = schedule.pattern,
            cycleAnchorDateText = IsoEpochDate.format(schedule.anchorEpochDay),
            wordsPerMinuteText = config.wordsPerMinute.toString(),
            dailyWordLimitText = config.dailyWordLimit.toString(),
            marginPercentText = formatPercent(config.marginFraction * 100.0),
            savedConfig = config,
            corpusLoaded = corpusLoaded,
        )
    }

    fun updateStartDate(state: PlanFormState, text: String): PlanFormState =
        state.copy(startDateText = text, errors = state.errors - PlanField.START_DATE - PlanField.END_DATE, statusMessage = null)

    fun updateEndDate(state: PlanFormState, text: String): PlanFormState =
        state.copy(endDateText = text, errors = state.errors - PlanField.END_DATE, statusMessage = null)

    fun updateScheduleMode(state: PlanFormState, mode: ScheduleMode): PlanFormState =
        state.copy(
            scheduleMode = mode,
            errors = state.errors - PlanField.WEEKLY_DAYS - PlanField.CYCLE_PATTERN - PlanField.CYCLE_ANCHOR_DATE,
            statusMessage = null,
        )

    fun toggleWeekday(state: PlanFormState, isoDayOfWeek: Int): PlanFormState =
        state.copy(
            weeklyDaysMask = ReadingSchedule.Weekly.toggleIsoDay(state.weeklyDaysMask, isoDayOfWeek),
            errors = state.errors - PlanField.WEEKLY_DAYS,
            statusMessage = null,
        )

    fun updateCyclePattern(state: PlanFormState, pattern: String): PlanFormState =
        state.copy(cyclePattern = pattern, errors = state.errors - PlanField.CYCLE_PATTERN, statusMessage = null)

    fun updateCycleAnchorDate(state: PlanFormState, text: String): PlanFormState =
        state.copy(cycleAnchorDateText = text, errors = state.errors - PlanField.CYCLE_ANCHOR_DATE, statusMessage = null)

    fun applyShift12x36Preset(state: PlanFormState, readOnShiftDay: Boolean): PlanFormState =
        state.copy(
            scheduleMode = ScheduleMode.CYCLIC,
            cyclePattern = if (readOnShiftDay) {
                ReadingSchedule.SHIFT_12X36_READ_ON_SHIFT_PATTERN
            } else {
                ReadingSchedule.SHIFT_12X36_READ_ON_OFF_PATTERN
            },
            cycleAnchorDateText = state.cycleAnchorDateText.ifBlank { state.startDateText },
            errors = state.errors - PlanField.WEEKLY_DAYS - PlanField.CYCLE_PATTERN - PlanField.CYCLE_ANCHOR_DATE,
            statusMessage = null,
        )

    fun updateWordsPerMinute(state: PlanFormState, text: String): PlanFormState =
        state.copy(wordsPerMinuteText = text, errors = state.errors - PlanField.WORDS_PER_MINUTE, statusMessage = null)

    fun updateDailyWordLimit(state: PlanFormState, text: String): PlanFormState =
        state.copy(dailyWordLimitText = text, errors = state.errors - PlanField.DAILY_WORD_LIMIT, statusMessage = null)

    fun updateMarginPercent(state: PlanFormState, text: String): PlanFormState =
        state.copy(marginPercentText = text, errors = state.errors - PlanField.MARGIN_PERCENT, statusMessage = null)

    fun save(state: PlanFormState): PlanFormState = when (val result = PlanConfigValidator.validate(state)) {
        is PlanValidationResult.Valid -> state.copy(
            savedConfig = result.config,
            errors = emptyMap(),
            statusMessage = "Plano salvo. O progresso existente foi preservado.",
        )
        is PlanValidationResult.Invalid -> state.copy(
            // Preserve previous savedConfig intact when validation fails.
            errors = result.errors,
            statusMessage = "Corrija os campos indicados antes de salvar.",
        )
    }

    private fun formatPercent(value: Double): String {
        val asLong = value.toLong()
        return if (value == asLong.toDouble()) asLong.toString() else value.toString()
    }
}
