package org.peregrinus.app.feature.plan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanConfigStateHolderTest {
    @Test
    fun hydratesSavedWeeklyPlanAndPreservesNoCorpusHonesty() {
        val holder = PlanConfigStateHolder()
        assertFalse(holder.state.corpusLoaded)
        assertFalse(holder.state.hasSavedPlan)

        val saved = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-03-04")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-12-31")!!,
            schedule = ReadingSchedule.Weekly(0b0010101), // Mon, Wed, Fri
            wordsPerMinute = 220,
            dailyWordLimit = 2500L,
            marginFraction = 0.15,
        )
        holder.onHydrateFromStorage(saved, corpusLoaded = false)

        assertTrue(holder.state.hasSavedPlan)
        assertFalse(holder.state.corpusLoaded)
        assertEquals("2024-03-04", holder.state.startDateText)
        assertEquals("2024-12-31", holder.state.endDateText)
        assertEquals(ScheduleMode.WEEKLY, holder.state.scheduleMode)
        assertEquals(0b0010101, holder.state.weeklyDaysMask)
        assertEquals("220", holder.state.wordsPerMinuteText)
        assertEquals("2500", holder.state.dailyWordLimitText)
        assertEquals("15", holder.state.marginPercentText)
    }

    @Test
    fun invalidDraftAndStorageFailureNeverWipePreviousSavedPlan() {
        val holder = PlanConfigStateHolder()
        val initial = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-01-01")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-06-30")!!,
            schedule = ReadingSchedule.shift12x36(IsoEpochDate.parseOrNull("2024-01-01")!!, readOnShiftDay = true),
            wordsPerMinute = 200,
            dailyWordLimit = 3000L,
            marginFraction = 0.1,
        )
        holder.onHydrateFromStorage(initial, corpusLoaded = false)

        // Invalid draft blocks persistence and preserves savedConfig.
        holder.updateEndDate("2023-12-01")
        assertNull(holder.prepareSave())
        assertTrue(holder.state.hasValidationErrors)
        assertEquals(initial, holder.state.savedConfig)

        // Storage emission while user has unsaved edits must not clobber the draft.
        holder.onHydrateFromStorage(initial, corpusLoaded = true)
        assertEquals("2023-12-01", holder.state.endDateText)
        assertTrue(holder.state.corpusLoaded)

        // Valid edit that fails to persist keeps previous savedConfig intact.
        holder.updateEndDate("2024-12-31")
        val valid = holder.prepareSave()
        assertNotNull(valid)
        assertEquals(initial, holder.state.savedConfig)

        holder.onSaveFailed("disk full")
        assertEquals(initial, holder.state.savedConfig)
        assertTrue(holder.state.statusMessage!!.contains("disk full"))

        // Successful persistence commits the new savedConfig.
        holder.onSaveSucceeded(valid!!)
        assertEquals(valid, holder.state.savedConfig)
        assertFalse(holder.state.hasValidationErrors)
        assertEquals(IsoEpochDate.parseOrNull("2024-12-31"), holder.state.savedConfig!!.endEpochDay)
    }

    @Test
    fun shift12x36PresetPreparesValidCyclicConfiguration() {
        val holder = PlanConfigStateHolder()
        holder.updateStartDate("2024-03-04")
        holder.updateEndDate("2024-03-31")
        holder.applyShift12x36Preset(readOnShiftDay = false)
        val config = holder.prepareSave()
        assertNotNull(config)
        assertEquals("CYCLIC", config!!.scheduleMode)
        assertEquals("01", config.cyclePattern)
        assertEquals(IsoEpochDate.parseOrNull("2024-03-04"), config.cycleAnchorEpochDay)
        assertEquals(0, config.readingDaysMask)
    }

    @Test
    fun completionOfOlderSaveDoesNotClearOrOverwriteNewerDraft() {
        val holder = PlanConfigStateHolder()
        val original = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-01-01")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-06-30")!!,
            schedule = ReadingSchedule.Weekly(ReadingSchedule.Weekly.ALL_DAYS_MASK),
            wordsPerMinute = 200,
            dailyWordLimit = 3000L,
            marginFraction = 0.0,
        )
        holder.onHydrateFromStorage(original, corpusLoaded = false)
        holder.updateEndDate("2024-12-31")
        val submitted = holder.prepareSave()!!
        val submittedRevision = holder.currentDraftRevision()

        holder.updateEndDate("2025-01-31")
        holder.onSaveSucceeded(submitted, submittedRevision)
        holder.onHydrateFromStorage(submitted, corpusLoaded = false)

        assertEquals("2025-01-31", holder.state.endDateText)
        assertEquals(submitted, holder.state.savedConfig)
    }

    @Test
    fun externalPlanImportSyncsFormFieldsAndBumpsDraftRevision() {
        val holder = PlanConfigStateHolder()
        val imported = PlanConfiguration(
            startEpochDay = IsoEpochDate.parseOrNull("2024-03-04")!!,
            endEpochDay = IsoEpochDate.parseOrNull("2024-09-30")!!,
            schedule = ReadingSchedule.shift12x36(IsoEpochDate.parseOrNull("2024-03-04")!!, readOnShiftDay = true),
            wordsPerMinute = 220,
            dailyWordLimit = 2500L,
            marginFraction = 0.1,
        )
        holder.updateEndDate("2025-01-31")
        val beforeRevision = holder.currentDraftRevision()

        holder.onExternalPlanImported(imported, corpusLoaded = false)

        assertEquals("2024-03-04", holder.state.startDateText)
        assertEquals("2024-09-30", holder.state.endDateText)
        assertEquals("220", holder.state.wordsPerMinuteText)
        assertEquals("2500", holder.state.dailyWordLimitText)
        assertEquals(imported, holder.state.savedConfig)
        assertTrue(holder.currentDraftRevision() > beforeRevision)
    }
}
