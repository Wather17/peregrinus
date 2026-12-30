package org.peregrinus.app.feature.progress

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressCalculatorTest {
    private val millisPerDay = 86_400_000L
    // 2024-03-10 in UTC epoch days (after leap day 2024-02-29 = 19782)
    private val leapDay = 19_782L // 2024-02-29
    private val today = 19_792L // 2024-03-10

    private fun syntheticCorpus(): List<ProgressCorpusVerse> = listOf(
        // synthetic_book_a: ch1 = [10, 20] (30w), ch2 = [30, 40] (70w) -> 100w total
        ProgressCorpusVerse(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1, wordCount = 10),
        ProgressCorpusVerse(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2, wordCount = 20),
        ProgressCorpusVerse(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 1, wordCount = 30),
        ProgressCorpusVerse(ordinal = 3, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 2, wordCount = 40),
        // synthetic_book_b: ch1 = [50, 50] (100w) -> 200w corpus total
        ProgressCorpusVerse(ordinal = 4, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1, wordCount = 50),
        ProgressCorpusVerse(ordinal = 5, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 2, wordCount = 50),
    )

    @Test
    fun missingCorpusReportsUnavailableWithoutFakePercentage() {
        val snapshot = ProgressCalculator.calculate(emptyList(), emptyList(), todayEpochDay = today)
        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.MISSING, (snapshot as ProgressSnapshot.Unavailable).availability)
    }

    @Test
    fun incompleteAndInvalidCorpusReportUnavailable() {
        val incomplete = ProgressCalculator.calculate(
            syntheticCorpus(),
            emptyList(),
            todayEpochDay = today,
            corpusComplete = false,
        )
        assertTrue(incomplete is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.INCOMPLETE, (incomplete as ProgressSnapshot.Unavailable).availability)

        val nonContiguous = listOf(
            ProgressCorpusVerse(0, "synthetic_a", 1, 1, 1, 10),
            ProgressCorpusVerse(2, "synthetic_a", 1, 1, 2, 10),
        )
        val badOrdinal = ProgressCalculator.calculate(nonContiguous, emptyList(), todayEpochDay = today)
        assertTrue(badOrdinal is ProgressSnapshot.Unavailable)

        val nonCanonical = listOf(
            ProgressCorpusVerse(0, "synthetic_a", 1, 1, 2, 10),
            ProgressCorpusVerse(1, "synthetic_a", 1, 1, 1, 10),
        )
        val badOrder = ProgressCalculator.calculate(nonCanonical, emptyList(), todayEpochDay = today)
        assertTrue(badOrder is ProgressSnapshot.Unavailable)

        val zeroWords = listOf(
            ProgressCorpusVerse(0, "synthetic_a", 1, 1, 1, 0),
        )
        assertTrue(ProgressCalculator.calculate(zeroWords, emptyList(), todayEpochDay = today) is ProgressSnapshot.Unavailable)
    }

    @Test
    fun outOfBoundsActiveEventReportsUnavailable() {
        val badEvent = ProgressReadingEvent(
            id = 1L,
            firstOrdinal = 0,
            lastOrdinal = 99,
            readEpochDay = today,
            recordedAtEpochMillis = today * millisPerDay,
        )
        val snapshot = ProgressCalculator.calculate(syntheticCorpus(), listOf(badEvent), todayEpochDay = today)
        assertTrue(snapshot is ProgressSnapshot.Unavailable)
        assertEquals(CorpusAvailability.INCOMPLETE, (snapshot as ProgressSnapshot.Unavailable).availability)
    }

    @Test
    fun zeroReadingsProduceZeroPercentUnreadChaptersAndInsufficientHistory() {
        val ready = ProgressCalculator.calculate(syntheticCorpus(), emptyList(), todayEpochDay = today)
            as ProgressSnapshot.Ready
        assertEquals(0L, ready.totalReadWords)
        assertEquals(200L, ready.totalWords)
        assertEquals(0.0, ready.totalProgressPercent, 1e-9)
        assertTrue(ready.history.isEmpty())
        assertTrue(ready.books.all { book -> book.chapters.all { it.status == ChapterReadStatus.UNREAD } })
        assertEquals(CompletionEstimate.InsufficientHistory(0, 3, 30), ready.estimate)
    }

    @Test
    fun wordWeightedProgressDistinguishesFullPartialAndUnreadChaptersWithGaps() {
        // Read synthetic_a 1:1-1:2 (30w, full ch1) and synthetic_a 2:2 (40w, partial ch2, gap at ordinal 2).
        val events = listOf(
            ProgressReadingEvent(1L, 0, 1, readEpochDay = today - 2, recordedAtEpochMillis = (today - 2) * millisPerDay),
            ProgressReadingEvent(2L, 3, 3, readEpochDay = today - 1, recordedAtEpochMillis = (today - 1) * millisPerDay),
        )
        val ready = ProgressCalculator.calculate(syntheticCorpus(), events, todayEpochDay = today)
            as ProgressSnapshot.Ready

        // 70 / 200 = 35% weighted by words (NOT 2/6 verses = 33.3% or 1.5/3 chapters = 50%!).
        assertEquals(70L, ready.totalReadWords)
        assertEquals(200L, ready.totalWords)
        assertEquals(35.0, ready.totalProgressPercent, 1e-9)

        val bookA = ready.books[0]
        assertEquals("synthetic_a", bookA.bookId)
        assertEquals(70L, bookA.readWords)
        assertEquals(100L, bookA.totalWords)
        assertEquals(1, bookA.readChapters)
        assertEquals(1, bookA.partialChapters)
        assertEquals(0, bookA.unreadChapters)
        assertEquals(ChapterReadStatus.COMPLETED, bookA.chapters[0].status)
        assertEquals(ChapterReadStatus.PARTIAL, bookA.chapters[1].status)
        assertEquals(40L, bookA.chapters[1].readWords)
        assertEquals(70L, bookA.chapters[1].totalWords)
        assertEquals("Parcial", bookA.chapters[1].status.accessibleLabel)

        val bookB = ready.books[1]
        assertEquals(0L, bookB.readWords)
        assertEquals(ChapterReadStatus.UNREAD, bookB.chapters[0].status)
        assertEquals(CompletionEstimate.InsufficientHistory(2, 3, 30), ready.estimate)
    }

    @Test
    fun duplicatesOverlapsAndRevertedEventsNeverDoubleCountTotalsOrPace() {
        val events = listOf(
            // Day today-5: ordinal 0..1 (30w unique)
            ProgressReadingEvent(1L, 0, 1, readEpochDay = today - 5, recordedAtEpochMillis = (today - 5) * millisPerDay),
            // Day today-4: exact duplicate of 0..1 (0w new -> must NOT count as new active day!)
            ProgressReadingEvent(2L, 0, 1, readEpochDay = today - 4, recordedAtEpochMillis = (today - 4) * millisPerDay),
            // Day today-3: overlaps 1..2 (only ordinal 2 = 30w is new)
            ProgressReadingEvent(3L, 1, 2, readEpochDay = today - 3, recordedAtEpochMillis = (today - 3) * millisPerDay),
            // Reverted event covering everything: must be completely ignored.
            ProgressReadingEvent(4L, 0, 5, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay, reverted = true),
        )
        val ready = ProgressCalculator.calculate(syntheticCorpus(), events, todayEpochDay = today)
            as ProgressSnapshot.Ready

        assertEquals(60L, ready.totalReadWords)
        assertEquals(30.0, ready.totalProgressPercent, 1e-9)
        assertEquals(3, ready.history.size)
        assertFalse(ready.history.any { it.eventId == 4L })
        // Only 2 distinct days contributed unique words (today-5 and today-3); today-4 was pure duplicate!
        assertEquals(CompletionEstimate.InsufficientHistory(2, 3, 30), ready.estimate)
    }

    @Test
    fun historyOrdersByRealReadingDateAndFlagsRetroactiveEntries() {
        val events = listOf(
            ProgressReadingEvent(1L, 0, 0, readEpochDay = leapDay, recordedAtEpochMillis = leapDay * millisPerDay + 1_000L),
            // Recorded later (today), but read earlier (today - 5) -> must appear between today and leapDay!
            ProgressReadingEvent(2L, 2, 2, readEpochDay = today - 5, recordedAtEpochMillis = today * millisPerDay + 5_000L),
            ProgressReadingEvent(3L, 4, 4, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay + 1_000L),
        )
        val ready = ProgressCalculator.calculate(syntheticCorpus(), events, todayEpochDay = today)
            as ProgressSnapshot.Ready

        assertEquals(listOf(3L, 2L, 1L), ready.history.map { it.eventId })
        assertFalse(ready.history[0].isRetroactive)
        assertTrue(ready.history[1].isRetroactive)
        assertFalse(ready.history[2].isRetroactive)
        assertEquals("2024-02-29", ProgressCalculator.formatIsoEpochDay(ready.history[2].readEpochDay))
        assertEquals("synthetic_a 2:1", ready.history[1].rangeLabel)
    }

    @Test
    fun retroactivityUsesInjectedLocalRecordedDateAndKeepsHistoryAndPace() {
        val acreZone = ZoneId.of("America/Rio_Branco")
        val events = listOf(
            // 01:00 UTC is still 20:00 on the previous local date in Acre.
            ProgressReadingEvent(
                1L,
                0,
                0,
                readEpochDay = today,
                recordedAtEpochMillis = Instant.parse("2024-03-11T01:00:00Z").toEpochMilli(),
            ),
            // This was genuinely read on the previous local date.
            ProgressReadingEvent(
                2L,
                1,
                1,
                readEpochDay = today - 1,
                recordedAtEpochMillis = Instant.parse("2024-03-11T01:05:00Z").toEpochMilli(),
            ),
            ProgressReadingEvent(
                3L,
                2,
                2,
                readEpochDay = today - 2,
                recordedAtEpochMillis = Instant.parse("2024-03-10T01:10:00Z").toEpochMilli(),
            ),
        )

        val ready = ProgressCalculator.calculate(
            corpus = syntheticCorpus(),
            events = events,
            todayEpochDay = today,
            recordedAtZoneId = acreZone,
        ) as ProgressSnapshot.Ready

        assertEquals(listOf(1L, 2L, 3L), ready.history.map { it.eventId })
        assertEquals(listOf(false, true, true), ready.history.map { it.isRetroactive })
        val estimate = ready.estimate as CompletionEstimate.Estimated
        assertEquals(3, estimate.activeDaysInWindow)
        assertEquals(2.0, estimate.averageWordsPerCalendarDay, 1e-9)
        assertEquals(70L, estimate.remainingCalendarDaysEstimate)
    }

    @Test
    fun paceEstimateUsesTrailingWindowAndHandlesCompletion() {
        val events = listOf(
            // Outside 30-day window -> excluded from pace window!
            ProgressReadingEvent(1L, 0, 0, readEpochDay = today - 40, recordedAtEpochMillis = (today - 40) * millisPerDay),
            // Inside window: day -10 (20w), day -5 (30w), day -1 (40w) => 90w across 30 calendar days.
            ProgressReadingEvent(2L, 1, 1, readEpochDay = today - 10, recordedAtEpochMillis = (today - 10) * millisPerDay),
            ProgressReadingEvent(3L, 2, 2, readEpochDay = today - 5, recordedAtEpochMillis = (today - 5) * millisPerDay),
            ProgressReadingEvent(4L, 3, 3, readEpochDay = today - 1, recordedAtEpochMillis = (today - 1) * millisPerDay),
        )
        val ready = ProgressCalculator.calculate(syntheticCorpus(), events, todayEpochDay = today)
            as ProgressSnapshot.Ready

        assertEquals(100L, ready.totalReadWords)
        val estimate = ready.estimate as CompletionEstimate.Estimated
        assertEquals(3, estimate.activeDaysInWindow)
        assertEquals(30, estimate.windowDays)
        assertEquals(30.0, estimate.averageWordsPerActiveDay, 1e-9)
        assertEquals(3.0, estimate.averageWordsPerCalendarDay, 1e-9)
        assertEquals(34L, estimate.remainingCalendarDaysEstimate)
        assertEquals(today + 34L, estimate.estimatedCompletionEpochDay)
        assertEquals("2024-04-13", ProgressCalculator.formatIsoEpochDay(estimate.estimatedCompletionEpochDay))

        // Complete plan returns CompletionEstimate.Complete and 100%.
        val complete = ProgressCalculator.calculate(
            syntheticCorpus(),
            listOf(ProgressReadingEvent(10L, 0, 5, readEpochDay = today, recordedAtEpochMillis = today * millisPerDay)),
            todayEpochDay = today,
        ) as ProgressSnapshot.Ready
        assertEquals(100.0, complete.totalProgressPercent, 1e-9)
        assertEquals(CompletionEstimate.Complete, complete.estimate)
        assertTrue(complete.books.all { it.unreadChapters == 0 && it.partialChapters == 0 })
    }

    @Test
    fun undoingEarlierEventReattributesOverlapToLaterReadingDay() {
        val events = listOf(
            // Earlier event on day -10 is reverted; overlapping later event on day -5 must receive the 30w credit.
            ProgressReadingEvent(1L, 0, 1, readEpochDay = today - 10, recordedAtEpochMillis = (today - 10) * millisPerDay, reverted = true),
            ProgressReadingEvent(2L, 0, 1, readEpochDay = today - 5, recordedAtEpochMillis = (today - 5) * millisPerDay),
            ProgressReadingEvent(3L, 2, 2, readEpochDay = today - 3, recordedAtEpochMillis = (today - 3) * millisPerDay),
            ProgressReadingEvent(4L, 3, 3, readEpochDay = today - 1, recordedAtEpochMillis = (today - 1) * millisPerDay),
        )
        val ready = ProgressCalculator.calculate(syntheticCorpus(), events, todayEpochDay = today)
            as ProgressSnapshot.Ready

        assertEquals(100L, ready.totalReadWords)
        val estimate = ready.estimate as CompletionEstimate.Estimated
        assertEquals(3, estimate.activeDaysInWindow)
        // 30w (day -5) + 30w (day -3) + 40w (day -1) = 100w / 3 active days
        assertEquals(100.0 / 3.0, estimate.averageWordsPerActiveDay, 1e-9)
        assertEquals(30, estimate.windowDays)
        assertEquals(100.0 / 30.0, estimate.averageWordsPerCalendarDay, 1e-9)
        assertEquals(30L, estimate.remainingCalendarDaysEstimate)
    }
}
