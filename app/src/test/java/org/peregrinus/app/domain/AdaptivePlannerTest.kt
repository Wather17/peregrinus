package org.peregrinus.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    }

    @Test fun noReadingDaysAndPastDeadlineAreExplicit() {
        val corpus = syntheticCorpus(listOf(9))
        val noDays = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1), emptySet(), 100)
        assertEquals(PlanStatus.NO_READING_DAYS, noDays.status)
        assertEquals(9L, noDays.remainingWords)
        val past = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 1), setOf(DayOfWeek.TUESDAY), 100)
        assertEquals(LocalDate.of(2024, 1, 2), past.readings.single().date)
    }

    @Test fun dailyLimitSuggestsDateIncludingReserveMarginAndLeapDay() {
        val corpus = syntheticCorpus(listOf(30, 30, 30))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 2, 28), LocalDate.of(2024, 2, 29),
            setOf(DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY), 40, margin = 0.25)
        assertEquals(PlanStatus.OVER_LIMIT, result.status)
        assertTrue(result.readings.isEmpty())
        assertEquals(LocalDate.of(2024, 3, 7), result.suggestedEndDate)
    }

    @Test fun marginKeepsSelectedSessionsUnscheduledAsReserve() {
        val corpus = syntheticCorpus(listOf(10, 10, 10, 10))
        val result = AdaptivePlanner.plan(corpus, emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 4),
            setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY), 100, margin = 0.25)
        assertEquals(4, result.availableReadingDays)
        assertEquals(3, result.readings.size)
        assertEquals(listOf(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), LocalDate.of(2024, 1, 3)), result.readings.map { it.date })
    }

    @Test fun normalizationIsDeterministicAndDoesNotBridgeUncompletedGaps() {
        assertEquals(listOf(VerseRange(0, 2), VerseRange(5, 5)), AdaptivePlanner.normalize(listOf(VerseRange(5, 5), VerseRange(1, 2), VerseRange(0, 0))))
        val result = AdaptivePlanner.plan(syntheticCorpus(listOf(4, 5, 6, 7)), listOf(VerseRange(1, 1)), LocalDate.of(2024, 1, 1),
            LocalDate.of(2024, 1, 3), setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY), 50)
        assertFalse(result.readings.any { it.range.firstOrdinal <= 1 && it.range.lastOrdinal >= 1 })
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsNonCanonicalCorpus() {
        AdaptivePlanner.plan(listOf(CorpusVerse("x", 0, 1, 2, 3, 0), CorpusVerse("x", 0, 1, 1, 3, 1)), emptyList(),
            LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2), setOf(DayOfWeek.MONDAY), 20)
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsEmptyCorpusInsteadOfReportingFalseCompletion() {
        AdaptivePlanner.plan(emptyList(), emptyList(), LocalDate.of(2024, 1, 1), LocalDate.of(2024, 1, 2),
            setOf(DayOfWeek.MONDAY), 20)
    }
}
