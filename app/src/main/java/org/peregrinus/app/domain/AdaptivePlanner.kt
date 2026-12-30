package org.peregrinus.app.domain

import java.time.DayOfWeek
import java.time.LocalDate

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

data class AdaptivePlan(
    val status: PlanStatus,
    val readings: List<PlannedReading>,
    val remainingWords: Long,
    val availableReadingDays: Int,
    val suggestedEndDate: LocalDate?,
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

        val deadlinePassed = endDate.isBefore(today)
        val candidateDates = readingDates(today, if (deadlinePassed) today else endDate, readingDays)
        if (candidateDates.isEmpty()) return AdaptivePlan(PlanStatus.NO_READING_DAYS, emptyList(), words, 0, null)

        // Margin is a reserve of selected sessions left unscheduled for interruptions.
        val plannedSlots = maxOf(1, (candidateDates.size * (1.0 - margin)).toInt())
        val targetPerSlot = ceilDiv(words, plannedSlots.toLong())
        val chunks = coalesceAdjacentChunks(splitIntoChunks(remaining, targetPerSlot), plannedSlots, dailyWordLimit)
        val overLimit = chunks.size > plannedSlots || chunks.any { it.words > dailyWordLimit }
        if (overLimit) {
            val requiredSlots = maxOf(ceilDiv(words, dailyWordLimit), chunks.size.toLong())
            val slotsWithReserve = kotlin.math.ceil(requiredSlots / (1.0 - margin)).toLong()
            val suggested = dateAfterReadingSlots(today, readingDays, slotsWithReserve.toInt())
            return AdaptivePlan(PlanStatus.OVER_LIMIT, emptyList(), words, candidateDates.size, suggested)
        }
        val scheduled = chunks.mapIndexed { index, chunk -> PlannedReading(candidateDates[index], chunk.range, chunk.words) }
        val suggested = if (deadlinePassed) {
            val slots = kotlin.math.ceil(ceilDiv(words, dailyWordLimit) / (1.0 - margin)).toInt()
            dateAfterReadingSlots(today, readingDays, slots)
        } else null
        return AdaptivePlan(if (deadlinePassed) PlanStatus.DEADLINE_PASSED else PlanStatus.ACTIVE, scheduled, words, candidateDates.size, suggested)
    }

    private data class Chunk(val range: VerseRange, val words: Long)

    private fun coalesceAdjacentChunks(source: List<Chunk>, maxChunks: Int, dailyWordLimit: Long): List<Chunk> {
        val chunks = source.toMutableList()
        while (chunks.size > maxChunks) {
            val mergeIndex = (0 until chunks.lastIndex).filter { index ->
                val first = chunks[index]
                val second = chunks[index + 1]
                first.range.lastOrdinal + 1 == second.range.firstOrdinal && first.words + second.words <= dailyWordLimit
            }.minByOrNull { chunks[it].words + chunks[it + 1].words } ?: break
            val first = chunks[mergeIndex]
            val second = chunks[mergeIndex + 1]
            chunks[mergeIndex] = Chunk(VerseRange(first.range.firstOrdinal, second.range.lastOrdinal), first.words + second.words)
            chunks.removeAt(mergeIndex + 1)
        }
        return chunks
    }

    private fun splitIntoChunks(verses: List<CorpusVerse>, target: Long): List<Chunk> {
        if (verses.isEmpty()) return emptyList()
        val chunks = mutableListOf<Chunk>()
        var start: Int? = null
        var last = -1
        var words = 0L
        fun flush() {
            val first = start ?: return
            chunks += Chunk(VerseRange(first, last), words)
            start = null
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
                if (current.ordinal != previous.ordinal + 1 || current.bookOrder != firstVerse.bookOrder || current.chapter != firstVerse.chapter) break
                index++
            }
            val chapter = verses.subList(chapterStart, index)
            val chapterWords = chapter.sumOf { it.wordCount.toLong() }
            if (words > 0 && (chapter.first().ordinal != last + 1 || words + chapterWords > target)) flush()

            if (chapterWords <= target) {
                if (start == null) start = chapter.first().ordinal
                words += chapterWords
                last = chapter.last().ordinal
                if (words >= target) flush()
            } else {
                // Oversized chapters are divided at verse boundaries only.
                var chapterChunkStart = chapter.first().ordinal
                for (verse in chapter) {
                    if (start == null) start = chapterChunkStart
                    words += verse.wordCount
                    last = verse.ordinal
                    if (words >= target) {
                        flush()
                        chapterChunkStart = verse.ordinal + 1
                    }
                }
                if (words > 0L) flush()
            }
        }
        flush()
        return chunks
    }

    private fun validateCorpus(corpus: List<CorpusVerse>) {
        require(corpus.map { it.ordinal } == corpus.indices.toList()) { "corpus ordinals must be contiguous and canonical" }
        require(corpus.all { it.bookId.isNotBlank() && it.bookOrder >= 0 && it.chapter > 0 && it.verse > 0 && it.wordCount > 0 })
        require(corpus.zipWithNext().all { (a, b) ->
            b.bookOrder > a.bookOrder || (b.bookOrder == a.bookOrder && (b.chapter > a.chapter || (b.chapter == a.chapter && b.verse > a.verse)))
        }) { "corpus must be in canonical book/chapter/verse order" }
    }

    private fun readingDates(today: LocalDate, endDate: LocalDate, days: Set<DayOfWeek>): List<LocalDate> {
        if (endDate.isBefore(today) || days.isEmpty()) return emptyList()
        return generateSequence(today) { it.plusDays(1) }.takeWhile { !it.isAfter(endDate) }.filter { it.dayOfWeek in days }.toList()
    }

    private fun dateAfterReadingSlots(today: LocalDate, days: Set<DayOfWeek>, slots: Int): LocalDate {
        require(slots > 0)
        var date = today
        var found = 0
        while (found < slots) {
            if (date.dayOfWeek in days) found++
            if (found < slots) date = date.plusDays(1)
        }
        return date
    }

    private fun ceilDiv(value: Long, divisor: Long): Long = (value + divisor - 1) / divisor
}
