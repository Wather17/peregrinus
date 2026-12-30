package org.peregrinus.app.domain

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.ceil
import org.peregrinus.app.feature.plan.ReadingSchedule

/** A corpus row in stable canonical order. [ordinal] is zero-based and contiguous. */
data class CorpusVerse(
    val bookId: String,
    val bookOrder: Int,
    val chapter: Int,
    val verse: Int,
    val wordCount: Int,
    val ordinal: Int,
)

/** Inclusive range of canonical verse ordinals. */
data class VerseRange(val firstOrdinal: Int, val lastOrdinal: Int) {
    init { require(firstOrdinal >= 0 && lastOrdinal >= firstOrdinal) }
}

data class PlannedReading(val date: LocalDate, val range: VerseRange, val words: Long)

enum class PlanStatus { ACTIVE, DEADLINE_PASSED, COMPLETE, NO_READING_DAYS, OVER_LIMIT }

/**
 * Result of deterministic planning.
 *
 * Multiple non-contiguous [PlannedReading] entries may share the same [PlannedReading.date]
 * when completed verses split the remaining corpus and both segments fit within the daily limit.
 *
 * When [status] is [PlanStatus.OVER_LIMIT]:
 * - If [minimumDailyWordLimit] is non-null, at least one unread verse exceeds the configured limit
 *   and cannot be resolved by extending the deadline; [suggestedEndDate] is null.
 * - Otherwise, extending the deadline resolves the overload and [suggestedEndDate] is the earliest
 *   feasible date accounting for verse indivisibility, multi-range sessions, and [margin].
 */
data class AdaptivePlan(
    val status: PlanStatus,
    val readings: List<PlannedReading>,
    val remainingWords: Long,
    val availableReadingDays: Int,
    val suggestedEndDate: LocalDate?,
    val minimumDailyWordLimit: Long? = null,
)

/** Pure deterministic planner. Completion is recorded as a union of inclusive verse ranges. */
object AdaptivePlanner {
    fun normalize(ranges: Collection<VerseRange>): List<VerseRange> {
        val sorted = ranges.sortedWith(compareBy<VerseRange> { it.firstOrdinal }.thenBy { it.lastOrdinal })
        if (sorted.isEmpty()) return emptyList()
        val result = mutableListOf<VerseRange>()
        var first = sorted.first().firstOrdinal
        var last = sorted.first().lastOrdinal
        for (range in sorted.drop(1)) {
            if (range.firstOrdinal.toLong() <= last.toLong() + 1L) last = maxOf(last, range.lastOrdinal)
            else {
                result += VerseRange(first, last)
                first = range.firstOrdinal
                last = range.lastOrdinal
            }
        }
        result += VerseRange(first, last)
        return result
    }

    fun plan(
        corpus: List<CorpusVerse>,
        completed: Collection<VerseRange>,
        today: LocalDate,
        endDate: LocalDate,
        readingDays: Set<DayOfWeek>,
        dailyWordLimit: Long,
        margin: Double = 0.0,
    ): AdaptivePlan = planInternal(
        corpus = corpus,
        completed = completed,
        today = today,
        endDate = endDate,
        hasReadingDays = readingDays.isNotEmpty(),
        isReadingDay = { date -> date.dayOfWeek in readingDays },
        dailyWordLimit = dailyWordLimit,
        margin = margin,
    )

    /**
     * Plans using an exact [ReadingSchedule] (weekly bitmask or cyclic pattern such as 12x36
     * anchored on a date). Uses the same calendar predicate for active scheduling, rest days,
     * overdue redistribution, and feasible deadline suggestions.
     */
    fun plan(
        corpus: List<CorpusVerse>,
        completed: Collection<VerseRange>,
        today: LocalDate,
        endDate: LocalDate,
        schedule: ReadingSchedule,
        dailyWordLimit: Long,
        margin: Double = 0.0,
    ): AdaptivePlan = planInternal(
        corpus = corpus,
        completed = completed,
        today = today,
        endDate = endDate,
        // ReadingSchedule invariants guarantee at least one reading day per week or cycle.
        hasReadingDays = true,
        isReadingDay = { date -> schedule.isReadingDay(date.toEpochDay()) },
        dailyWordLimit = dailyWordLimit,
        margin = margin,
    )

    private fun planInternal(
        corpus: List<CorpusVerse>,
        completed: Collection<VerseRange>,
        today: LocalDate,
        endDate: LocalDate,
        hasReadingDays: Boolean,
        isReadingDay: (LocalDate) -> Boolean,
        dailyWordLimit: Long,
        margin: Double,
    ): AdaptivePlan {
        require(dailyWordLimit > 0) { "dailyWordLimit must be positive" }
        require(margin in 0.0..0.9) { "margin must be between 0.0 and 0.9" }
        require(corpus.isNotEmpty()) { "corpus must not be empty" }
        validateCorpus(corpus)
        val done = normalize(completed)
        require(done.all { it.lastOrdinal < corpus.size }) { "completed range is outside corpus" }

        val remaining = corpus.filterNot { verse -> done.any { verse.ordinal in it.firstOrdinal..it.lastOrdinal } }
        val words = remaining.sumOf { it.wordCount.toLong() }
        if (words == 0L) return AdaptivePlan(PlanStatus.COMPLETE, emptyList(), 0L, 0, null)

        if (!hasReadingDays) {
            return AdaptivePlan(PlanStatus.NO_READING_DAYS, emptyList(), words, 0, null)
        }

        val deadlinePassed = endDate.isBefore(today)
        val candidateDates = if (deadlinePassed) emptyList() else readingDates(today, endDate, isReadingDay)

        // An indivisible unread verse larger than dailyWordLimit cannot be fixed by adding dates.
        val maxRemainingVerseWords = remaining.maxOf { it.wordCount.toLong() }
        if (maxRemainingVerseWords > dailyWordLimit) {
            return AdaptivePlan(
                status = PlanStatus.OVER_LIMIT,
                readings = emptyList(),
                remainingWords = words,
                availableReadingDays = candidateDates.size,
                suggestedEndDate = null,
                minimumDailyWordLimit = maxRemainingVerseWords,
            )
        }

        if (deadlinePassed) {
            // Preserve the selected reading days: start from today if selected, otherwise the next valid day.
            val optimalSessions = packGreedilyByLimit(remaining, dailyWordLimit)
            val futureDates = readingDatesForCount(today, isReadingDay, optimalSessions.size)
            val slotsWithReserve = reserveAdjustedSlots(optimalSessions.size, margin)
            val suggested = dateAfterReadingSlots(today, isReadingDay, slotsWithReserve)
            return AdaptivePlan(
                status = PlanStatus.DEADLINE_PASSED,
                readings = scheduleReadings(optimalSessions, futureDates),
                remainingWords = words,
                availableReadingDays = 0,
                suggestedEndDate = suggested,
            )
        }

        if (candidateDates.isEmpty()) {
            return AdaptivePlan(PlanStatus.NO_READING_DAYS, emptyList(), words, 0, null)
        }

        // Margin is a reserve of selected sessions left unscheduled for interruptions.
        val plannedSlots = effectiveSlots(candidateDates.size, margin)
        val targetPerSlot = ceilDiv(words, plannedSlots.toLong())
        val chunks = buildContiguousChunks(remaining, targetPerSlot, dailyWordLimit)
        val sessions = coalesceAdjacentSessions(
            packChunksIntoSessions(chunks, dailyWordLimit, targetPerSlot),
            plannedSlots,
            dailyWordLimit,
        )

        val chosenSessions = if (sessions.size <= plannedSlots) {
            sessions
        } else {
            // Verify true feasibility with the provably optimal greedy limit-packer.
            val optimalSessions = packGreedilyByLimit(remaining, dailyWordLimit)
            if (optimalSessions.size > plannedSlots) {
                val slotsWithReserve = reserveAdjustedSlots(optimalSessions.size, margin)
                val suggested = dateAfterReadingSlots(today, isReadingDay, slotsWithReserve)
                return AdaptivePlan(
                    status = PlanStatus.OVER_LIMIT,
                    readings = emptyList(),
                    remainingWords = words,
                    availableReadingDays = candidateDates.size,
                    suggestedEndDate = suggested,
                )
            }
            optimalSessions
        }

        return AdaptivePlan(
            status = PlanStatus.ACTIVE,
            readings = scheduleReadings(chosenSessions, candidateDates),
            remainingWords = words,
            availableReadingDays = candidateDates.size,
            suggestedEndDate = null,
        )
    }

    private data class Chunk(val range: VerseRange, val words: Long)

    private fun scheduleReadings(
        sessions: List<List<Chunk>>,
        dates: List<LocalDate>,
    ): List<PlannedReading> = buildList {
        sessions.forEachIndexed { index, sessionChunks ->
            val date = dates[index]
            for (chunk in sessionChunks) {
                add(PlannedReading(date, chunk.range, chunk.words))
            }
        }
    }

    private fun buildContiguousChunks(
        verses: List<CorpusVerse>,
        target: Long,
        dailyWordLimit: Long,
    ): List<Chunk> {
        if (verses.isEmpty()) return emptyList()
        val effectiveTarget = minOf(target, dailyWordLimit)
        val chunks = mutableListOf<Chunk>()
        var start: Int? = null
        var last = -1
        var words = 0L
        fun flush() {
            val first = start ?: return
            chunks += Chunk(VerseRange(first, last), words)
            start = null
            last = -1
            words = 0L
        }
        var index = 0
        while (index < verses.size) {
            val chapterStart = index
            val firstVerse = verses[index]
            index++
            while (index < verses.size) {
                val previous = verses[index - 1]
                val current = verses[index]
                if (current.ordinal != previous.ordinal + 1 ||
                    current.bookOrder != firstVerse.bookOrder ||
                    current.chapter != firstVerse.chapter
                ) {
                    break
                }
                index++
            }
            val chapter = verses.subList(chapterStart, index)
            val chapterWords = chapter.sumOf { it.wordCount.toLong() }
            if (words > 0L && (chapter.first().ordinal != last + 1 || words + chapterWords > effectiveTarget)) {
                flush()
            }

            if (chapterWords <= effectiveTarget) {
                if (start == null) start = chapter.first().ordinal
                words += chapterWords
                last = chapter.last().ordinal
                if (words >= effectiveTarget) flush()
            } else {
                // Oversized chapters are divided at verse boundaries only, never exceeding dailyWordLimit.
                for (verse in chapter) {
                    val verseWords = verse.wordCount.toLong()
                    if (words > 0L && words + verseWords > dailyWordLimit) {
                        flush()
                    }
                    if (start == null) start = verse.ordinal
                    words += verseWords
                    last = verse.ordinal
                    if (words >= effectiveTarget) flush()
                }
                flush()
            }
        }
        flush()
        return chunks
    }

    private fun packChunksIntoSessions(
        chunks: List<Chunk>,
        dailyWordLimit: Long,
        targetPerSession: Long,
    ): List<List<Chunk>> {
        if (chunks.isEmpty()) return emptyList()
        val effectiveTarget = minOf(targetPerSession, dailyWordLimit)
        val sessions = mutableListOf<List<Chunk>>()
        var current = mutableListOf<Chunk>()
        var currentWords = 0L
        for (chunk in chunks) {
            if (current.isNotEmpty() && currentWords + chunk.words > effectiveTarget) {
                sessions += current
                current = mutableListOf()
                currentWords = 0L
            }
            current += chunk
            currentWords += chunk.words
        }
        if (current.isNotEmpty()) {
            sessions += current
        }
        return sessions
    }

    private fun coalesceAdjacentSessions(
        source: List<List<Chunk>>,
        maxSessions: Int,
        dailyWordLimit: Long,
    ): List<List<Chunk>> {
        val sessions = source.toMutableList()
        while (sessions.size > maxSessions) {
            val mergeIndex = (0 until sessions.lastIndex).filter { index ->
                val combinedWords = sessions[index].sumOf { it.words } + sessions[index + 1].sumOf { it.words }
                combinedWords <= dailyWordLimit
            }.minByOrNull { index ->
                sessions[index].sumOf { it.words } + sessions[index + 1].sumOf { it.words }
            } ?: break
            val merged = mergeChunkLists(sessions[mergeIndex], sessions[mergeIndex + 1])
            sessions[mergeIndex] = merged
            sessions.removeAt(mergeIndex + 1)
        }
        return sessions
    }

    private fun mergeChunkLists(first: List<Chunk>, second: List<Chunk>): List<Chunk> {
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        val lastFirst = first.last()
        val headSecond = second.first()
        return if (lastFirst.range.lastOrdinal + 1 == headSecond.range.firstOrdinal) {
            first.dropLast(1) +
                Chunk(
                    VerseRange(lastFirst.range.firstOrdinal, headSecond.range.lastOrdinal),
                    lastFirst.words + headSecond.words,
                ) +
                second.drop(1)
        } else {
            first + second
        }
    }

    /**
     * Globally optimal canonical packing by session word capacity.
     * Allows multiple non-contiguous ranges in the same session without crossing completed ordinals.
     */
    private fun packGreedilyByLimit(
        remaining: List<CorpusVerse>,
        dailyWordLimit: Long,
    ): List<List<Chunk>> {
        val sessions = mutableListOf<List<Chunk>>()
        var current = mutableListOf<Chunk>()
        var currentWords = 0L

        fun closeSession() {
            if (current.isNotEmpty()) {
                sessions += current
                current = mutableListOf()
                currentWords = 0L
            }
        }

        for (verse in remaining) {
            val verseWords = verse.wordCount.toLong()
            if (currentWords > 0L && currentWords + verseWords > dailyWordLimit) {
                closeSession()
            }
            val lastChunk = current.lastOrNull()
            if (lastChunk != null && lastChunk.range.lastOrdinal + 1 == verse.ordinal) {
                current[current.lastIndex] = Chunk(
                    VerseRange(lastChunk.range.firstOrdinal, verse.ordinal),
                    lastChunk.words + verseWords,
                )
            } else {
                current += Chunk(VerseRange(verse.ordinal, verse.ordinal), verseWords)
            }
            currentWords += verseWords
        }
        closeSession()
        return sessions
    }

    private fun effectiveSlots(totalSlots: Int, margin: Double): Int =
        maxOf(1, (totalSlots * (1.0 - margin)).toInt())

    private fun reserveAdjustedSlots(requiredSlots: Int, margin: Double): Int {
        require(requiredSlots > 0)
        if (margin == 0.0) return requiredSlots
        var candidate = maxOf(requiredSlots, ceil(requiredSlots / (1.0 - margin)).toInt())
        while (candidate > requiredSlots && effectiveSlots(candidate - 1, margin) >= requiredSlots) {
            candidate--
        }
        while (effectiveSlots(candidate, margin) < requiredSlots) {
            candidate++
        }
        return candidate
    }

    private fun validateCorpus(corpus: List<CorpusVerse>) {
        require(corpus.map { it.ordinal } == corpus.indices.toList()) { "corpus ordinals must be contiguous and canonical" }
        require(corpus.all { it.bookId.isNotBlank() && it.bookOrder >= 0 && it.chapter > 0 && it.verse > 0 && it.wordCount > 0 })
        require(corpus.zipWithNext().all { (a, b) ->
            b.bookOrder > a.bookOrder || (b.bookOrder == a.bookOrder && (b.chapter > a.chapter || (b.chapter == a.chapter && b.verse > a.verse)))
        }) { "corpus must be in canonical book/chapter/verse order" }
    }

    private fun readingDates(
        today: LocalDate,
        endDate: LocalDate,
        isReadingDay: (LocalDate) -> Boolean,
    ): List<LocalDate> {
        if (endDate.isBefore(today)) return emptyList()
        return generateSequence(today) { it.plusDays(1) }
            .takeWhile { !it.isAfter(endDate) }
            .filter(isReadingDay)
            .toList()
    }

    private fun readingDatesForCount(
        today: LocalDate,
        isReadingDay: (LocalDate) -> Boolean,
        count: Int,
    ): List<LocalDate> {
        require(count > 0)
        val result = ArrayList<LocalDate>(count)
        var date = today
        while (result.size < count) {
            if (isReadingDay(date)) result += date
            date = date.plusDays(1)
        }
        return result
    }

    private fun dateAfterReadingSlots(
        today: LocalDate,
        isReadingDay: (LocalDate) -> Boolean,
        slots: Int,
    ): LocalDate = readingDatesForCount(today, isReadingDay, slots).last()

    private fun ceilDiv(value: Long, divisor: Long): Long = ((value - 1L) / divisor) + 1L
}
