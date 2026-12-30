package org.peregrinus.app.feature.plan

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.peregrinus.app.domain.AdaptivePlanner
import org.peregrinus.app.domain.CorpusVerse
import org.peregrinus.app.domain.PlanStatus
import org.peregrinus.app.domain.PlannedReading
import org.peregrinus.app.domain.VerseRange

class AdaptivePlannerScheduleTest {
    private fun syntheticCorpus(vararg words: Int): List<CorpusVerse> =
        words.mapIndexed { index, count ->
            CorpusVerse("synthetic-book", 0, 1, index + 1, count, index)
        }

    @Test
    fun weeklyScheduleMatchesSetOfDayOfWeekOverloadExactly() {
        val corpus = syntheticCorpus(20, 20, 20, 20, 20)
        val daySet = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY)
        val mask = daySet.fold(0) { acc, day ->
            acc or ReadingSchedule.Weekly.maskForIsoDayOfWeek(day.value)
        }
        val weekly = ReadingSchedule.Weekly(mask)

        val cases = listOf(
            // Active
            Triple(LocalDate.of(2024, 2, 26), LocalDate.of(2024, 3, 4), 100L),
            // Over limit
            Triple(LocalDate.of(2024, 2, 26), LocalDate.of(2024, 3, 1), 25L),
            // Overdue on unselected day (Tuesday)
            Triple(LocalDate.of(2024, 2, 27), LocalDate.of(2024, 2, 26), 25L),
            // Single unselected active day (Tuesday)
            Triple(LocalDate.of(2024, 2, 27), LocalDate.of(2024, 2, 27), 100L),
        )

        for ((today, endDate, limit) in cases) {
            val viaSet = AdaptivePlanner.plan(corpus, emptyList(), today, endDate, daySet, limit, margin = 0.25)
            val viaSchedule = AdaptivePlanner.plan(corpus, emptyList(), today, endDate, weekly, limit, margin = 0.25)
            assertEquals(viaSet, viaSchedule)
        }
    }

    @Test
    fun shift12x36SchedulesAcrossLeapDayWithAnchorOnBeforeAndAfterToday() {
        val corpus = syntheticCorpus(10, 10, 10)
        val today = LocalDate.of(2024, 2, 28)
        val endDate = LocalDate.of(2024, 3, 4)

        val anchors = listOf(
            today, // anchor == today
            LocalDate.of(2024, 2, 26), // anchor before today (-2)
            LocalDate.of(2024, 3, 5), // anchor after today (+6, still even offset from Feb 28!)
        )
        for (anchor in anchors) {
            val schedule = ReadingSchedule.shift12x36(anchor.toEpochDay(), readOnShiftDay = true)
            val plan = AdaptivePlanner.plan(corpus, emptyList(), today, endDate, schedule, dailyWordLimit = 20L)
            assertEquals(PlanStatus.ACTIVE, plan.status)
            assertEquals(3, plan.availableReadingDays)
            assertEquals(
                listOf(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 1), LocalDate.of(2024, 3, 3)),
                plan.readings.map { it.date },
            )
            assertTrue(plan.readings.all { schedule.isReadingDay(it.date.toEpochDay()) })
        }

        // readOnShiftDay = false ("01") anchored on Feb 28 includes leap day Feb 29, Mar 2, Mar 4.
        val readOnOff = ReadingSchedule.shift12x36(today.toEpochDay(), readOnShiftDay = false)
        val offPlan = AdaptivePlanner.plan(corpus, emptyList(), today, endDate, readOnOff, dailyWordLimit = 20L)
        assertEquals(PlanStatus.ACTIVE, offPlan.status)
        assertEquals(
            listOf(LocalDate.of(2024, 2, 29), LocalDate.of(2024, 3, 2), LocalDate.of(2024, 3, 4)),
            offPlan.readings.map { it.date },
        )
    }

    @Test
    fun shift12x36OverdueOnRestDaySchedulesNextValidReadingDayAndFeasibleDeadline() {
        val anchor = LocalDate.of(2024, 3, 4)
        val schedule = ReadingSchedule.shift12x36(anchor.toEpochDay(), readOnShiftDay = true)
        val corpus = syntheticCorpus(25, 25, 25)
        // 2024-03-05 is an OFF day in 12x36 ("10") anchored on 2024-03-04.
        val today = LocalDate.of(2024, 3, 5)
        val expiredEnd = LocalDate.of(2024, 3, 4)

        val overdue = AdaptivePlanner.plan(corpus, emptyList(), today, expiredEnd, schedule, dailyWordLimit = 40L)
        assertEquals(PlanStatus.DEADLINE_PASSED, overdue.status)
        assertEquals(0, overdue.availableReadingDays)
        assertEquals(
            listOf(LocalDate.of(2024, 3, 6), LocalDate.of(2024, 3, 8), LocalDate.of(2024, 3, 10)),
            overdue.readings.map { it.date },
        )
        assertEquals(LocalDate.of(2024, 3, 10), overdue.suggestedEndDate)

        // With 25% reserve margin, 3 effective sessions require 4 scheduled slots: Mar 6, 8, 10, 12.
        val withReserve = AdaptivePlanner.plan(
            corpus,
            emptyList(),
            today,
            expiredEnd,
            schedule,
            dailyWordLimit = 40L,
            margin = 0.25,
        )
        assertEquals(PlanStatus.DEADLINE_PASSED, withReserve.status)
        assertEquals(LocalDate.of(2024, 3, 12), withReserve.suggestedEndDate)
        assertTrue(withReserve.readings.all { schedule.isReadingDay(it.date.toEpochDay()) })
    }

    @Test
    fun shift12x36OverLimitSuggestsFeasibleCyclicDeadlineAndReplanningSucceeds() {
        val anchor = LocalDate.of(2024, 3, 4)
        val schedule = ReadingSchedule.shift12x36(anchor.toEpochDay(), readOnShiftDay = true)
        val corpus = syntheticCorpus(25, 25, 25)

        val over = AdaptivePlanner.plan(
            corpus,
            emptyList(),
            today = LocalDate.of(2024, 3, 4),
            endDate = LocalDate.of(2024, 3, 6), // only 2 reading days: Mar 4, Mar 6
            schedule = schedule,
            dailyWordLimit = 40L,
        )
        assertEquals(PlanStatus.OVER_LIMIT, over.status)
        assertNull(over.minimumDailyWordLimit)
        assertEquals(LocalDate.of(2024, 3, 8), over.suggestedEndDate)

        val replanned = AdaptivePlanner.plan(
            corpus,
            emptyList(),
            today = LocalDate.of(2024, 3, 4),
            endDate = over.suggestedEndDate!!,
            schedule = schedule,
            dailyWordLimit = 40L,
        )
        assertEquals(PlanStatus.ACTIVE, replanned.status)
        assertTrue(replanned.readings.all { schedule.isReadingDay(it.date.toEpochDay()) })
        assertTrue(replanned.readings.groupBy { it.date }.values.all { day -> day.sumOf { it.words } <= 40L })
    }

    @Test
    fun shift12x36RestDayWindowAndOversizedVerseAreExplicit() {
        val anchor = LocalDate.of(2024, 3, 4)
        val schedule = ReadingSchedule.shift12x36(anchor.toEpochDay(), readOnShiftDay = true)

        val restOnly = AdaptivePlanner.plan(
            syntheticCorpus(10),
            emptyList(),
            today = LocalDate.of(2024, 3, 5),
            endDate = LocalDate.of(2024, 3, 5),
            schedule = schedule,
            dailyWordLimit = 40L,
        )
        assertEquals(PlanStatus.NO_READING_DAYS, restOnly.status)
        assertEquals(0, restOnly.availableReadingDays)
        assertNull(restOnly.suggestedEndDate)

        val tooBig = AdaptivePlanner.plan(
            syntheticCorpus(10, 50),
            emptyList(),
            today = LocalDate.of(2024, 3, 4),
            endDate = LocalDate.of(2024, 3, 30),
            schedule = schedule,
            dailyWordLimit = 40L,
        )
        assertEquals(PlanStatus.OVER_LIMIT, tooBig.status)
        assertNull(tooBig.suggestedEndDate)
        assertEquals(50L, tooBig.minimumDailyWordLimit)
    }

    @Test
    fun shift12x36PreservesMultiRangeNonContiguousSessionOnSameReadingDay() {
        val anchor = LocalDate.of(2024, 3, 4)
        val schedule = ReadingSchedule.shift12x36(anchor.toEpochDay(), readOnShiftDay = true)
        val plan = AdaptivePlanner.plan(
            syntheticCorpus(10, 10, 10),
            completed = listOf(VerseRange(1, 1)),
            today = anchor,
            endDate = anchor,
            schedule = schedule,
            dailyWordLimit = 100L,
        )
        assertEquals(PlanStatus.ACTIVE, plan.status)
        assertEquals(
            listOf(
                PlannedReading(anchor, VerseRange(0, 0), 10L),
                PlannedReading(anchor, VerseRange(2, 2), 10L),
            ),
            plan.readings,
        )
    }

    @Test
    fun arbitraryCyclicPatternMatchesEveryThirdDayForOverdueRedistribution() {
        val anchor = LocalDate.of(2024, 1, 1)
        val schedule = ReadingSchedule.Cyclic("100", anchor.toEpochDay())
        val plan = AdaptivePlanner.plan(
            syntheticCorpus(20, 20, 20),
            emptyList(),
            today = LocalDate.of(2024, 1, 2), // rest day in "100"
            endDate = LocalDate.of(2024, 1, 1), // expired
            schedule = schedule,
            dailyWordLimit = 25L,
        )
        assertEquals(PlanStatus.DEADLINE_PASSED, plan.status)
        assertEquals(
            listOf(LocalDate.of(2024, 1, 4), LocalDate.of(2024, 1, 7), LocalDate.of(2024, 1, 10)),
            plan.readings.map { it.date },
        )
        assertEquals(LocalDate.of(2024, 1, 10), plan.suggestedEndDate)
    }

    @Test
    fun isoEpochDateMatchesJavaTimeLocalDateAcrossLeapAndPreEpochDates() {
        val samples = listOf(
            "1969-12-28",
            "1970-01-01",
            "2000-02-29",
            "2024-01-01",
            "2024-02-29",
            "2024-03-04",
            "2024-03-05",
        )
        for (iso in samples) {
            val localDate = LocalDate.parse(iso)
            val parsedEpoch = IsoEpochDate.parseOrNull(iso)
            assertEquals(localDate.toEpochDay(), parsedEpoch)
            assertEquals(iso, IsoEpochDate.format(localDate.toEpochDay()))
            assertEquals(localDate.dayOfWeek.value, IsoEpochDate.isoDayOfWeek(localDate.toEpochDay()))
        }
    }
}
