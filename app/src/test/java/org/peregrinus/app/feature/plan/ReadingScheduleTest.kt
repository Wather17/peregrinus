package org.peregrinus.app.feature.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingScheduleTest {
    @Test
    fun isoEpochDateRoundTripsLeapYearsAndWeekdays() {
        assertEquals(0L, IsoEpochDate.parseOrNull("1970-01-01"))
        assertEquals("1970-01-01", IsoEpochDate.format(0L))
        assertEquals(4, IsoEpochDate.isoDayOfWeek(0L)) // Thursday

        assertEquals(1, IsoEpochDate.isoDayOfWeek(IsoEpochDate.parseOrNull("2024-01-01")!!)) // Monday
        assertEquals(1, IsoEpochDate.isoDayOfWeek(IsoEpochDate.parseOrNull("2024-03-04")!!)) // Monday
        assertEquals(2, IsoEpochDate.isoDayOfWeek(IsoEpochDate.parseOrNull("2024-03-05")!!)) // Tuesday
        assertEquals(7, IsoEpochDate.isoDayOfWeek(IsoEpochDate.parseOrNull("1969-12-28")!!)) // Sunday

        val leap = IsoEpochDate.parseOrNull("2024-02-29")
        assertNotNull(leap)
        assertEquals("2024-02-29", IsoEpochDate.format(leap!!))
        assertNotNull(IsoEpochDate.parseOrNull("2000-02-29"))
        assertNull(IsoEpochDate.parseOrNull("2023-02-29"))
        assertNull(IsoEpochDate.parseOrNull("1900-02-29"))
        assertNull(IsoEpochDate.parseOrNull("2024-13-01"))
        assertNull(IsoEpochDate.parseOrNull("2024-04-31"))
        assertNull(IsoEpochDate.parseOrNull("29/02/2024"))
        assertNull(IsoEpochDate.parseOrNull(""))
    }

    @Test
    fun weeklyScheduleFiltersDaysAcrossLeapYear() {
        val wedThu = ReadingSchedule.Weekly.maskForIsoDayOfWeek(3) or
            ReadingSchedule.Weekly.maskForIsoDayOfWeek(4)
        val schedule = ReadingSchedule.Weekly(wedThu)
        val start = IsoEpochDate.parseOrNull("2024-02-27")!! // Tue
        val end = IsoEpochDate.parseOrNull("2024-03-06")!! // Wed
        val days = schedule.readingDaysBetween(start, end).map(IsoEpochDate::format)
        assertEquals(listOf("2024-02-28", "2024-02-29", "2024-03-06"), days)
        assertEquals(3, schedule.countReadingDaysBetween(start, end))
    }

    @Test(expected = IllegalArgumentException::class)
    fun weeklyScheduleRejectsEmptyMask() {
        ReadingSchedule.Weekly(0)
    }

    @Test
    fun shift12x36AlternatesSymmetricallyBeforeAndAfterAnchor() {
        val anchor = IsoEpochDate.parseOrNull("2024-03-04")!!
        val readOnShift = ReadingSchedule.shift12x36(anchor, readOnShiftDay = true)
        assertEquals("CYCLIC", readOnShift.modeName)
        assertEquals("10", readOnShift.pattern)

        assertTrue(readOnShift.isReadingDay(anchor - 2L))
        assertFalse(readOnShift.isReadingDay(anchor - 1L))
        assertTrue(readOnShift.isReadingDay(anchor))
        assertFalse(readOnShift.isReadingDay(anchor + 1L))
        assertTrue(readOnShift.isReadingDay(anchor + 2L))
        assertFalse(readOnShift.isReadingDay(anchor + 3L))

        val readOnOff = ReadingSchedule.shift12x36(anchor, readOnShiftDay = false)
        assertEquals("01", readOnOff.pattern)
        assertFalse(readOnOff.isReadingDay(anchor - 2L))
        assertTrue(readOnOff.isReadingDay(anchor - 1L))
        assertFalse(readOnOff.isReadingDay(anchor))
        assertTrue(readOnOff.isReadingDay(anchor + 1L))

        val window = readOnShift.readingDaysBetween(
            IsoEpochDate.parseOrNull("2024-03-02")!!,
            IsoEpochDate.parseOrNull("2024-03-07")!!,
        ).map(IsoEpochDate::format)
        assertEquals(listOf("2024-03-02", "2024-03-04", "2024-03-06"), window)
    }

    @Test
    fun arbitraryCyclicPatternRepeatsDeterministically() {
        val anchor = IsoEpochDate.parseOrNull("2024-01-01")!!
        val schedule = ReadingSchedule.Cyclic("110", anchor)
        val days = schedule.readingDaysBetween(anchor - 1L, anchor + 5L).map(IsoEpochDate::format)
        // offset -1 -> index 2 ('0'), 0->'1', 1->'1', 2->'0', 3->'1', 4->'1', 5->'0'
        assertEquals(listOf("2024-01-01", "2024-01-02", "2024-01-04", "2024-01-05"), days)
    }

    @Test(expected = IllegalArgumentException::class)
    fun cyclicScheduleRejectsAllZeroPattern() {
        ReadingSchedule.Cyclic("000", 0L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun cyclicScheduleRejectsInvalidCharacters() {
        ReadingSchedule.Cyclic("10x", 0L)
    }

    @Test
    fun reducerDistinguishesNoSavedPlanFromInvalidDraftAndPreservesPreviousPlan() {
        val empty = PlanFormState()
        assertFalse(empty.hasSavedPlan)
        assertFalse(empty.hasValidationErrors)

        val invalidFirst = PlanConfigReducer.save(empty)
        assertFalse(invalidFirst.hasSavedPlan)
        assertTrue(invalidFirst.hasValidationErrors)
        assertTrue(invalidFirst.errors.containsKey(PlanField.START_DATE))
        assertTrue(invalidFirst.errors.containsKey(PlanField.END_DATE))

        var draft = PlanConfigReducer.updateStartDate(empty, "2024-01-01")
        draft = PlanConfigReducer.updateEndDate(draft, "2024-12-31")
        draft = PlanConfigReducer.updateWordsPerMinute(draft, "220")
        draft = PlanConfigReducer.updateDailyWordLimit(draft, "2500")
        draft = PlanConfigReducer.updateMarginPercent(draft, "15")
        val saved = PlanConfigReducer.save(draft)

        assertTrue(saved.hasSavedPlan)
        assertFalse(saved.hasValidationErrors)
        val initialConfig = saved.savedConfig!!
        assertEquals("WEEKLY", initialConfig.scheduleMode)
        assertNull(initialConfig.cyclePattern)
        assertNull(initialConfig.cycleAnchorEpochDay)
        assertEquals(0.15, initialConfig.marginFraction, 1e-9)

        // Invalid edit must explain error without wiping savedConfig.
        var badEdit = PlanConfigReducer.updateEndDate(saved, "2023-12-31")
        badEdit = PlanConfigReducer.updateWordsPerMinute(badEdit, "0")
        badEdit = PlanConfigReducer.updateDailyWordLimit(badEdit, "-10")
        badEdit = PlanConfigReducer.updateMarginPercent(badEdit, "95")
        val rejected = PlanConfigReducer.save(badEdit)

        assertTrue(rejected.hasValidationErrors)
        assertEquals(initialConfig, rejected.savedConfig)
        assertTrue(rejected.errors.containsKey(PlanField.END_DATE))
        assertTrue(rejected.errors.containsKey(PlanField.WORDS_PER_MINUTE))
        assertTrue(rejected.errors.containsKey(PlanField.DAILY_WORD_LIMIT))
        assertTrue(rejected.errors.containsKey(PlanField.MARGIN_PERCENT))
    }

    @Test
    fun shift12x36PresetAndPersistenceFieldsMatchContract() {
        var state = PlanFormState(
            startDateText = "2024-03-04",
            endDateText = "2024-03-31",
            wordsPerMinuteText = "200",
            dailyWordLimitText = "3000",
            marginPercentText = "10,5",
        )
        state = PlanConfigReducer.applyShift12x36Preset(state, readOnShiftDay = false)
        val saved = PlanConfigReducer.save(state)
        assertFalse(saved.hasValidationErrors)

        val config = saved.savedConfig!!
        assertEquals("CYCLIC", config.scheduleMode)
        assertEquals("01", config.cyclePattern)
        assertEquals(IsoEpochDate.parseOrNull("2024-03-04"), config.cycleAnchorEpochDay)
        assertEquals(0, config.readingDaysMask)
        assertEquals(0.105, config.marginFraction, 1e-9)

        // Round-trip back into form state preserves cyclic mode and anchor date.
        val reloaded = PlanConfigReducer.fromSavedConfig(config)
        assertEquals(ScheduleMode.CYCLIC, reloaded.scheduleMode)
        assertEquals("01", reloaded.cyclePattern)
        assertEquals("2024-03-04", reloaded.cycleAnchorDateText)
        assertEquals("10.5", reloaded.marginPercentText)
    }

    @Test
    fun rejectsAllUnselectedWeekdaysAndNonFiniteMargin() {
        var state = PlanFormState(
            startDateText = "2024-01-01",
            endDateText = "2024-01-10",
            weeklyDaysMask = 0,
            marginPercentText = "NaN",
        )
        val result = PlanConfigValidator.validate(state)
        assertTrue(result is PlanValidationResult.Invalid)
        val errors = (result as PlanValidationResult.Invalid).errors
        assertTrue(errors.containsKey(PlanField.WEEKLY_DAYS))
        assertTrue(errors.containsKey(PlanField.MARGIN_PERCENT))

        state = state.copy(weeklyDaysMask = 1, marginPercentText = "Infinity")
        val infResult = PlanConfigValidator.validate(state)
        assertTrue(infResult is PlanValidationResult.Invalid)
        assertTrue((infResult as PlanValidationResult.Invalid).errors.containsKey(PlanField.MARGIN_PERCENT))

        state = state.copy(marginPercentText = "90")
        val boundaryOk = PlanConfigValidator.validate(state)
        assertTrue(boundaryOk is PlanValidationResult.Valid)
        assertEquals(0.9, (boundaryOk as PlanValidationResult.Valid).config.marginFraction, 1e-9)
    }

    @Test
    fun reversedDateWindowAndBlankCyclicFieldsAreRejected() {
        val state = PlanFormState(
            startDateText = "2024-05-01",
            endDateText = "2024-05-31",
            scheduleMode = ScheduleMode.CYCLIC,
            cyclePattern = "",
            cycleAnchorDateText = "invalid",
        )
        val result = PlanConfigValidator.validate(state)
        assertTrue(result is PlanValidationResult.Invalid)
        val errors = (result as PlanValidationResult.Invalid).errors
        assertTrue(errors.containsKey(PlanField.CYCLE_PATTERN))
        assertTrue(errors.containsKey(PlanField.CYCLE_ANCHOR_DATE))
        assertTrue(ReadingSchedule.Weekly(ReadingSchedule.Weekly.ALL_DAYS_MASK).readingDaysBetween(10L, 5L).isEmpty())
    }
}
