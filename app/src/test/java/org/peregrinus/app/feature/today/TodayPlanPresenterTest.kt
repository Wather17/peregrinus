package org.peregrinus.app.feature.today

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.peregrinus.app.domain.CorpusVerse
import org.peregrinus.app.domain.VerseRange
import org.peregrinus.app.feature.plan.PlanConfiguration
import org.peregrinus.app.feature.plan.ReadingSchedule

class TodayPlanPresenterTest {
    private val anchorDate = LocalDate.of(2024, 3, 4) // Monday
    private val anchorDay = anchorDate.toEpochDay()

    private fun syntheticCorpus(vararg words: Int): List<CorpusVerse> =
        words.mapIndexed { index, count ->
            CorpusVerse("synthetic_book", 1, 1, index + 1, count, index)
        }

    @Test
    fun unverifiedOrEmptyCorpusStaysFailClosedNoCorpus() {
        val empty = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = emptyList(),
            completed = emptyList(),
            plan = null,
            corpusVerifiedComplete = false,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.NO_CORPUS, empty.status)
        assertFalse(empty.hasCorpus)
        assertEquals(0L, empty.recommendedWords)

        val unverified = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(10, 20, 30),
            completed = emptyList(),
            plan = PlanConfiguration(
                startEpochDay = anchorDay,
                endEpochDay = anchorDay + 10,
                schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true),
                wordsPerMinute = 200,
                dailyWordLimit = 100L,
                marginFraction = 0.0,
            ),
            corpusVerifiedComplete = false,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.NO_CORPUS, unverified.status)
        assertFalse(unverified.hasCorpus)
        assertTrue(unverified.recommendedSegments.isEmpty())
        assertNull(unverified.estimatedMinutes)
        assertTrue(unverified.feedbackMessage!!.contains("BLIVRE"))
    }

    @Test
    fun futureStartEpochDayNeverEmitsPrematureSuggestions() {
        val plan = PlanConfiguration(
            startEpochDay = anchorDay + 4, // 2024-03-08
            endEpochDay = anchorDay + 10,
            schedule = ReadingSchedule.shift12x36(anchorDay + 4, readOnShiftDay = true),
            wordsPerMinute = 200,
            dailyWordLimit = 100L,
            marginFraction = 0.0,
        )
        val state = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay, // 4 days before startEpochDay
            corpus = syntheticCorpus(10, 10, 10),
            completed = emptyList(),
            plan = plan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.REST_DAY, state.status)
        assertTrue(state.recommendedSegments.isEmpty())
        assertEquals(anchorDay + 4, state.recommendedEpochDay)
        assertEquals(30L, state.totalCorpusWords)
        assertNull(state.estimatedMinutes)

        // Future window containing zero matching weekly days reports NO_READING_DAYS honestly.
        val mondayOnly = ReadingSchedule.Weekly(ReadingSchedule.Weekly.maskForIsoDayOfWeek(1))
        val noDaysPlan = plan.copy(
            startEpochDay = LocalDate.of(2024, 3, 5).toEpochDay(), // Tue
            endEpochDay = LocalDate.of(2024, 3, 6).toEpochDay(), // Wed
            schedule = mondayOnly,
        )
        val noDaysState = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(10),
            completed = emptyList(),
            plan = noDaysPlan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.NO_READING_DAYS, noDaysState.status)
        assertNull(noDaysState.recommendedEpochDay)
    }

    @Test
    fun shift12x36ActiveDayPreservesMultipleNonContiguousSegmentsAndRespectsPreference() {
        val schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true)
        val plan = PlanConfiguration(
            startEpochDay = anchorDay,
            endEpochDay = anchorDay,
            schedule = schedule,
            wordsPerMinute = 200,
            dailyWordLimit = 500L,
            marginFraction = 0.0,
        )
        val state = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(100, 50, 200),
            completed = listOf(VerseRange(1, 1)),
            plan = plan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
            hasActiveEvents = true,
        )
        assertEquals(TodayPlanStatus.ACTIVE, state.status)
        assertEquals(anchorDay, state.recommendedEpochDay)
        assertEquals(2, state.recommendedSegments.size)
        assertEquals("synthetic_book 1:1", state.recommendedSegments[0].label)
        assertEquals("synthetic_book 1:3", state.recommendedSegments[1].label)
        assertEquals(300L, state.recommendedWords)
        assertEquals(2, state.estimatedMinutes) // ceil(300/200)
        assertEquals(50L, state.totalReadWords)
        assertEquals(350L, state.totalCorpusWords)
        assertTrue(state.recalculated)

        // Respects showEstimatedTime = false preference.
        val hiddenTime = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(100, 50, 200),
            completed = listOf(VerseRange(1, 1)),
            plan = plan,
            corpusVerifiedComplete = true,
            showEstimatedTime = false,
        )
        assertNull(hiddenTime.estimatedMinutes)
    }

    @Test
    fun shift12x36RestDayAndOverdueOnRestDayFollowExactCyclicCalendar() {
        val schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true)
        // 2024-03-05 is an OFF day (folga).
        val offDay = anchorDay + 1
        val activePlan = PlanConfiguration(
            startEpochDay = anchorDay,
            endEpochDay = anchorDay + 6,
            schedule = schedule,
            wordsPerMinute = 200,
            dailyWordLimit = 100L,
            marginFraction = 0.0,
        )
        val restState = TodayPlanPresenter.buildTodayState(
            todayEpochDay = offDay,
            corpus = syntheticCorpus(10, 10),
            completed = emptyList(),
            plan = activePlan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.REST_DAY, restState.status)
        assertTrue(restState.recommendedSegments.isEmpty())
        assertEquals(anchorDay + 2, restState.recommendedEpochDay) // 2024-03-06

        val overduePlan = activePlan.copy(endEpochDay = anchorDay)
        val overdueState = TodayPlanPresenter.buildTodayState(
            todayEpochDay = offDay,
            corpus = syntheticCorpus(25, 25, 25),
            completed = emptyList(),
            plan = overduePlan.copy(dailyWordLimit = 40L),
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.DEADLINE_PASSED, overdueState.status)
        assertTrue(overdueState.recalculated)
        assertEquals(anchorDay + 2, overdueState.recommendedEpochDay) // 2024-03-06
        assertEquals(anchorDay + 6, overdueState.suggestedEndEpochDay) // 2024-03-10
        assertEquals(1, overdueState.recommendedSegments.size)
    }

    @Test
    fun overLimitDistinguishesIndivisibleVerseFromExtendableDeadlineAndHandlesComplete() {
        val schedule = ReadingSchedule.shift12x36(anchorDay, readOnShiftDay = true)
        val plan = PlanConfiguration(
            startEpochDay = anchorDay,
            endEpochDay = anchorDay + 2,
            schedule = schedule,
            wordsPerMinute = 200,
            dailyWordLimit = 40L,
            marginFraction = 0.0,
        )

        val oversized = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(10, 50),
            completed = emptyList(),
            plan = plan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.OVER_LIMIT, oversized.status)
        assertNull(oversized.suggestedEndEpochDay)
        assertEquals(50L, oversized.minimumDailyWordLimit)

        val extendable = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(25, 25, 25),
            completed = emptyList(),
            plan = plan, // only 2 reading days: Mar 4, Mar 6
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.OVER_LIMIT, extendable.status)
        assertNull(extendable.minimumDailyWordLimit)
        assertEquals(anchorDay + 4, extendable.suggestedEndEpochDay) // Mar 8

        val complete = TodayPlanPresenter.buildTodayState(
            todayEpochDay = anchorDay,
            corpus = syntheticCorpus(10, 20),
            completed = listOf(VerseRange(0, 1)),
            plan = plan,
            corpusVerifiedComplete = true,
            showEstimatedTime = true,
        )
        assertEquals(TodayPlanStatus.COMPLETE, complete.status)
        assertEquals(1.0, complete.totalProgressFraction, 1e-9)
    }
}
