package org.peregrinus.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptivePlannerTest {
    private fun syntheticCorpus(vararg chapters: List<Int>): List<CorpusVerse> = buildList {
        chapters.forEachIndexed { chapterIndex, words ->
            words.forEachIndexed { verseIndex, count ->
                add(CorpusVerse("synthetic-book", 0, chapterIndex + 1, verseIndex + 1, count, size))
            }
        }
    }

    @Test fun completedRangesAreMergedAndCountedOnlyOnce() {
        val corpus = syntheticCorpus(listOf(5, 7, 11, 13, 17))
        val result = AdaptivePlanner.plan(corpus, listOf(VerseRange(1, 2), VerseRange(0, 1)),
            LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29), setOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY), 100)
        assertEquals(30L, result.remainingWords)
        assertEquals(listOf(VerseRange(3, 4)), result.readings.map { it.range })
        assertEquals(30L, result.readings.sumOf { it.words })
    }

    @Test fun preservesCanonicalOrderAndSplitsChapterOnlyAtVerseBoundaries() {
        val corpus = syntheticCorpus(listOf(8, 8, 8, 8, 8))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 3),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 100)
        assertEquals(listOf(VerseRange(0, 1), VerseRange(2, 3), VerseRange(4, 4)), result.readings.map { it.range })
        assertEquals(listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3)), result.readings.map { it.date })
    }

    @Test fun overduePlanRedistributesFromTodayWithoutBacklog() {
        val corpus = syntheticCorpus(listOf(10, 10))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 3, 4), LocalDate.of(2024, 3, 3), setOf(DayOfWeek.MONDAY), 30)
        assertEquals(PlanStatus.DEADLINE_PASSED, result.status)
        assertEquals(0, result.availableReadingDays)
        assertEquals(LocalDate.of(2024, 3, 4), result.readings.single().date)
        assertEquals(20L, result.readings.single().words)
        assertEquals(LocalDate.of(2024, 3, 4), result.suggestedEndDate)
    }

    @Test fun earlyProgressReducesFutureLoadAndCompletedPlanHasNoSuggestion() {
        val corpus = syntheticCorpus(listOf(20, 20, 20, 20))
        val result = AdaptivePlanner.plan(corpus, listOf(VerseRange(0, 1)), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 3),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 100)
        assertEquals(40L, result.remainingWords)
        assertEquals(20L, result.readings.first().words)
        val complete = AdaptivePlanner.plan(corpus, listOf(VerseRange(0, 3)), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1), emptySet(), 100)
        assertEquals(PlanStatus.COMPLETE, complete.status)
        assertTrue(complete.readings.isEmpty())
        assertNull(complete.suggestedEndDate)
        assertNull(complete.minimumDailyWordLimit)
    }

    @Test fun noReadingDaysAndPastDeadlineAreExplicit() {
        val corpus = syntheticCorpus(listOf(9))
        val noDays = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1), emptySet(), 100)
        assertEquals(PlanStatus.NO_READING_DAYS, noDays.status)
        assertEquals(9L, noDays.remainingWords)
        val past = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.TUESDAY), 100)
        assertEquals(PlanStatus.DEADLINE_PASSED, past.status)
        assertEquals(LocalDate.of(2024, 1, 2), past.readings.single().date)
    }

    @Test fun activeWindowWithoutSelectedReadingDaysReportsNoReadingDays() {
        val corpus = syntheticCorpus(listOf(10))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 6), setOf(DayOfWeek.MONDAY), 30)
        assertEquals(PlanStatus.NO_READING_DAYS, result.status)
        assertEquals(0, result.availableReadingDays)
        assertNull(result.suggestedEndDate)
    }

    @Test fun dailyLimitSuggestsDateIncludingReserveMarginAndLeapDay() {
        val corpus = syntheticCorpus(listOf(30, 30, 30))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29),
            setOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY), 40, margin = 0.25)
        assertEquals(PlanStatus.OVER_LIMIT, result.status)
        assertTrue(result.readings.isEmpty())
        assertEquals(LocalDate.of(2024, 3, 7), result.suggestedEndDate)
        assertNull(result.minimumDailyWordLimit)
    }

    @Test fun marginKeepsSelectedSessionsUnscheduledAsReserve() {
        val corpus = syntheticCorpus(listOf(10, 10, 10))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 4),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY), 100, margin = 0.25)
        assertEquals(4, result.availableReadingDays)
        assertEquals(3, result.readings.size)
        assertEquals(listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3)), result.readings.map { it.date })
        assertFalse(result.readings.any { it.date == LocalDate.of(2024, 1, 4) })
    }

    @Test fun normalizationIsDeterministicAndDoesNotBridgeUncompletedGaps() {
        assertEquals(listOf(VerseRange(0, 2), VerseRange(5, 5)), AdaptivePlanner.normalize(listOf(VerseRange(5, 5), VerseRange(1, 2), VerseRange(0, 0))))
        val result = AdaptivePlanner.plan(syntheticCorpus(listOf(4, 5, 6, 7)), listOf(VerseRange(1, 1)), LocalDate.of(2024, 1, 1),
            LocalDate.of(2024, 1, 3), setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 50)
        assertFalse(result.readings.any { it.range.firstOrdinal <= 1 && it.range.lastOrdinal >= 1 })
    }

    @Test fun nonContiguousRangesShareSingleSessionWithoutCrossingCompletedMiddle() {
        val corpus = syntheticCorpus(listOf(10, 10, 10))
        val result = AdaptivePlanner.plan(corpus, listOf(VerseRange(1, 1)),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.MONDAY), 100)
        assertEquals(PlanStatus.ACTIVE, result.status)
        assertEquals(20L, result.remainingWords)
        assertEquals(1, result.availableReadingDays)
        assertEquals(
            listOf(
                PlannedReading(LocalDate.of(2024, 1, 1), VerseRange(0, 0), 10L),
                PlannedReading(LocalDate.of(2024, 1, 1), VerseRange(2, 2), 10L),
            ),
            result.readings,
        )
        assertFalse(result.readings.any { it.range.firstOrdinal <= 1 && it.range.lastOrdinal >= 1 })

        val tightButFeasible = AdaptivePlanner.plan(corpus, listOf(VerseRange(1, 1)),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.MONDAY), 20)
        assertEquals(PlanStatus.ACTIVE, tightButFeasible.status)
        assertEquals(result.readings, tightButFeasible.readings)

        val tooTight = AdaptivePlanner.plan(corpus, listOf(VerseRange(1, 1)),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.MONDAY), 15)
        assertEquals(PlanStatus.OVER_LIMIT, tooTight.status)
        assertEquals(LocalDate.of(2024, 1, 8), tooTight.suggestedEndDate)
        assertNull(tooTight.minimumDailyWordLimit)
    }

    @Test fun nonContiguousGapsCoalesceOntoSameDayUnderDailyLimit() {
        val corpus = syntheticCorpus(listOf(10, 50, 10, 50, 10))
        val completed = listOf(VerseRange(1, 1), VerseRange(3, 3))
        val result = AdaptivePlanner.plan(corpus, completed,
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), 25)
        assertEquals(PlanStatus.ACTIVE, result.status)
        assertEquals(30L, result.remainingWords)
        assertEquals(
            listOf(
                PlannedReading(LocalDate.of(2024, 1, 1), VerseRange(0, 0), 10L),
                PlannedReading(LocalDate.of(2024, 1, 1), VerseRange(2, 2), 10L),
                PlannedReading(LocalDate.of(2024, 1, 2), VerseRange(4, 4), 10L),
            ),
            result.readings,
        )
        assertTrue(result.readings.groupBy { it.date }.values.all { day -> day.sumOf { it.words } <= 25L })
    }

    @Test fun singleVerseExceedingLimitReportsRequiredLimitWithoutMisleadingDeadline() {
        val corpus = syntheticCorpus(listOf(10, 50, 20))
        val active = AdaptivePlanner.plan(corpus, emptyList(),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 31), DayOfWeek.entries.toSet(), 40)
        assertEquals(PlanStatus.OVER_LIMIT, active.status)
        assertTrue(active.readings.isEmpty())
        assertNull(active.suggestedEndDate)
        assertEquals(50L, active.minimumDailyWordLimit)
        assertEquals(80L, active.remainingWords)

        val overdue = AdaptivePlanner.plan(corpus, emptyList(),
            LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 4), setOf(DayOfWeek.MONDAY), 40)
        assertEquals(PlanStatus.OVER_LIMIT, overdue.status)
        assertTrue(overdue.readings.isEmpty())
        assertNull(overdue.suggestedEndDate)
        assertEquals(50L, overdue.minimumDailyWordLimit)

        val alreadyRead = AdaptivePlanner.plan(corpus, listOf(VerseRange(1, 1)),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.MONDAY), 40)
        assertEquals(PlanStatus.ACTIVE, alreadyRead.status)
        assertNull(alreadyRead.minimumDailyWordLimit)
        assertEquals(30L, alreadyRead.readings.sumOf { it.words })
    }

    @Test fun suggestedDeadlineRespectsVerseIndivisibilityAndIsAlwaysFeasible() {
        val corpus = syntheticCorpus(listOf(25, 25, 25))
        val over = AdaptivePlanner.plan(corpus, emptyList(),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 40)
        assertEquals(PlanStatus.OVER_LIMIT, over.status)
        assertNull(over.minimumDailyWordLimit)
        assertEquals(LocalDate.of(2024, 1, 3), over.suggestedEndDate)

        val replanned = AdaptivePlanner.plan(corpus, emptyList(),
            LocalDate.of(2024, 1, 1), assertNotNullAndGet(over.suggestedEndDate),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 40)
        assertEquals(PlanStatus.ACTIVE, replanned.status)
        assertTrue(replanned.readings.groupBy { it.date }.values.all { day -> day.sumOf { it.words } <= 40L })
    }

    @Test fun overduePlanOnUnselectedTodaySchedulesNextSelectedReadingDay() {
        val corpus = syntheticCorpus(listOf(10, 10))
        val result = AdaptivePlanner.plan(corpus, emptyList(),
            LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 4), setOf(DayOfWeek.MONDAY), 30)
        assertEquals(PlanStatus.DEADLINE_PASSED, result.status)
        assertEquals(0, result.availableReadingDays)
        assertEquals(LocalDate.of(2024, 3, 11), result.suggestedEndDate)
        assertEquals(
            listOf(PlannedReading(LocalDate.of(2024, 3, 11), VerseRange(0, 1), 20L)),
            result.readings,
        )

        val withReserve = AdaptivePlanner.plan(syntheticCorpus(listOf(25, 25, 25)), emptyList(),
            LocalDate.of(2024, 3, 5), LocalDate.of(2024, 3, 4), setOf(DayOfWeek.MONDAY), 40, margin = 0.25)
        assertEquals(PlanStatus.DEADLINE_PASSED, withReserve.status)
        assertEquals(0, withReserve.availableReadingDays)
        assertEquals(LocalDate.of(2024, 4, 1), withReserve.suggestedEndDate)
        assertEquals(
            listOf(LocalDate.of(2024, 3, 11), LocalDate.of(2024, 3, 18), LocalDate.of(2024, 3, 25)),
            withReserve.readings.map { it.date },
        )
        assertTrue(withReserve.readings.all { it.date.dayOfWeek == DayOfWeek.MONDAY })
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsNonCanonicalCorpus() {
        AdaptivePlanner.plan(listOf(CorpusVerse("x", 0, 1, 2, 3, 0), CorpusVerse("x", 0, 1, 1, 3, 1)), emptyList(),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), setOf(DayOfWeek.MONDAY), 20)
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsEmptyCorpusInsteadOfReportingFalseCompletion() {
        AdaptivePlanner.plan(emptyList(), emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2),
            setOf(DayOfWeek.MONDAY), 20)
    }

    private fun <T> assertNotNullAndGet(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
