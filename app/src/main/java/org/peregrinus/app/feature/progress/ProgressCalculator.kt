package org.peregrinus.app.feature.progress

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.ceil

/**
 * Pure DTO mirroring the corpus metadata contract in PR #16 (CorpusVerse) and PR #17 (CorpusVerseEntity).
 * Never stores biblical text.
 */
data class ProgressCorpusVerse(
    val ordinal: Int,
    val bookId: String,
    val bookOrder: Int,
    val chapter: Int,
    val verse: Int,
    val wordCount: Int,
)

/** Inclusive canonical ordinal interval. */
data class ProgressOrdinalRange(
    val firstOrdinal: Int,
    val lastOrdinal: Int,
) {
    init {
        require(firstOrdinal >= 0) { "firstOrdinal must be non-negative" }
        require(lastOrdinal >= firstOrdinal) { "lastOrdinal must be >= firstOrdinal" }
    }
}

/**
 * Pure DTO mirroring ReadingEventEntity in PR #17.
 */
data class ProgressReadingEvent(
    val id: Long,
    val firstOrdinal: Int,
    val lastOrdinal: Int,
    val readEpochDay: Long,
    val recordedAtEpochMillis: Long,
    val reverted: Boolean = false,
)

enum class CorpusAvailability {
    MISSING,
    INCOMPLETE,
    VALID,
}

enum class ChapterReadStatus(val accessibleLabel: String) {
    UNREAD("Não lido"),
    PARTIAL("Parcial"),
    COMPLETED("Lido"),
}

data class ChapterProgress(
    val bookId: String,
    val bookOrder: Int,
    val chapter: Int,
    val readWords: Long,
    val totalWords: Long,
    val readVerses: Int,
    val totalVerses: Int,
    val status: ChapterReadStatus,
) {
    val progressFraction: Double
        get() = if (totalWords > 0L) readWords.toDouble() / totalWords.toDouble() else 0.0
}

data class BookProgress(
    val bookId: String,
    val bookOrder: Int,
    val readWords: Long,
    val totalWords: Long,
    val chapters: List<ChapterProgress>,
) {
    val readChapters: Int
        get() = chapters.count { it.status == ChapterReadStatus.COMPLETED }

    val partialChapters: Int
        get() = chapters.count { it.status == ChapterReadStatus.PARTIAL }

    val unreadChapters: Int
        get() = chapters.count { it.status == ChapterReadStatus.UNREAD }

    val progressFraction: Double
        get() = if (totalWords > 0L) readWords.toDouble() / totalWords.toDouble() else 0.0
}

data class ReadingHistoryEntry(
    val eventId: Long,
    val readEpochDay: Long,
    val recordedAtEpochMillis: Long,
    val firstOrdinal: Int,
    val lastOrdinal: Int,
    val rangeLabel: String,
    val wordCount: Long,
    val isRetroactive: Boolean,
)

sealed interface CompletionEstimate {
    data object Complete : CompletionEstimate

    data class InsufficientHistory(
        val activeDaysInWindow: Int,
        val requiredDays: Int,
        val windowDays: Int,
    ) : CompletionEstimate

    data class Estimated(
        val averageWordsPerActiveDay: Double,
        val averageWordsPerCalendarDay: Double,
        val activeDaysInWindow: Int,
        val windowDays: Int,
        val remainingCalendarDaysEstimate: Long,
        val estimatedCompletionEpochDay: Long,
    ) : CompletionEstimate
}

sealed interface ProgressSnapshot {
    data class Unavailable(
        val reason: String,
        val availability: CorpusAvailability,
    ) : ProgressSnapshot

    data class Ready(
        val totalReadWords: Long,
        val totalWords: Long,
        val books: List<BookProgress>,
        val history: List<ReadingHistoryEntry>,
        val estimate: CompletionEstimate,
    ) : ProgressSnapshot {
        val totalProgressFraction: Double
            get() = if (totalWords > 0L) totalReadWords.toDouble() / totalWords.toDouble() else 0.0

        val totalProgressPercent: Double
            get() = totalProgressFraction * 100.0
    }
}

/**
 * Pure deterministic aggregator for word-weighted progress, book/chapter breakdowns,
 * reading history ordered by real reading date, and pace-based completion estimate.
 *
 * Estimate policy (documented in docs/progress.md):
 * - Trailing window: [todayEpochDay - (windowDays - 1), todayEpochDay], default 30 days.
 * - Deduplication: each read ordinal is credited once to the earliest active event date
 *   (readEpochDay, then recordedAtEpochMillis, then id) so duplicates/overlaps never inflate pace.
 * - Minimum history: requires at least [minimumActiveDays] (default 3) distinct reading days
 *   inside the window with newly credited words. Otherwise returns InsufficientHistory.
 * - Calendar completion dates use unique words over the full trailing window, including inactive
 *   days, so active-day counts are never mistaken for elapsed calendar days.
 */
object ProgressCalculator {
    const val DEFAULT_PACE_WINDOW_DAYS: Int = 30
    const val DEFAULT_MINIMUM_ACTIVE_DAYS: Int = 3

    fun calculate(
        corpus: List<ProgressCorpusVerse>,
        events: List<ProgressReadingEvent>,
        todayEpochDay: Long,
        recordedAtZoneId: ZoneId = ZoneOffset.UTC,
        corpusComplete: Boolean = true,
        paceWindowDays: Int = DEFAULT_PACE_WINDOW_DAYS,
        minimumActiveDays: Int = DEFAULT_MINIMUM_ACTIVE_DAYS,
    ): ProgressSnapshot {
        require(paceWindowDays > 0) { "paceWindowDays must be positive" }
        require(minimumActiveDays > 0) { "minimumActiveDays must be positive" }

        if (corpus.isEmpty()) {
            return ProgressSnapshot.Unavailable(
                reason = "Nenhum dataset de leitura carregado. O percentual de progresso e a estimativa ficam indisponíveis até a importação de um corpus válido.",
                availability = CorpusAvailability.MISSING,
            )
        }

        if (!corpusComplete) {
            return ProgressSnapshot.Unavailable(
                reason = "O dataset carregado está incompleto. Por transparência, percentuais totais e estimativas ficam indisponíveis.",
                availability = CorpusAvailability.INCOMPLETE,
            )
        }

        val corpusError = validateCorpus(corpus)
        if (corpusError != null) {
            return ProgressSnapshot.Unavailable(
                reason = "Dataset inválido: $corpusError",
                availability = CorpusAvailability.INCOMPLETE,
            )
        }

        val activeEvents = events.filterNot { it.reverted }
        for (event in activeEvents) {
            if (event.firstOrdinal < 0 || event.lastOrdinal < event.firstOrdinal || event.lastOrdinal >= corpus.size) {
                return ProgressSnapshot.Unavailable(
                    reason = "Registro de leitura inválido ou fora dos limites do dataset.",
                    availability = CorpusAvailability.INCOMPLETE,
                )
            }
        }

        val prefixWords = LongArray(corpus.size + 1)
        for (i in corpus.indices) {
            prefixWords[i + 1] = prefixWords[i] + corpus[i].wordCount.toLong()
        }
        val totalWords = prefixWords[corpus.size]

        val normalizedRanges = normalizeRanges(
            activeEvents.map { ProgressOrdinalRange(it.firstOrdinal, it.lastOrdinal) },
        )
        val readFlags = BooleanArray(corpus.size)
        for (range in normalizedRanges) {
            for (ordinal in range.firstOrdinal..range.lastOrdinal) {
                readFlags[ordinal] = true
            }
        }

        var totalReadWords = 0L
        val books = corpus
            .groupBy { it.bookOrder to it.bookId }
            .entries
            .sortedBy { it.key.first }
            .map { (bookKey, bookVerses) ->
                val (bookOrder, bookId) = bookKey
                val chapters = bookVerses
                    .groupBy { it.chapter }
                    .entries
                    .sortedBy { it.key }
                    .map { (chapterNumber, chapterVerses) ->
                        var chapterTotal = 0L
                        var chapterRead = 0L
                        var readCount = 0
                        for (verse in chapterVerses) {
                            val w = verse.wordCount.toLong()
                            chapterTotal += w
                            if (readFlags[verse.ordinal]) {
                                chapterRead += w
                                readCount++
                            }
                        }
                        val status = when {
                            readCount == 0 -> ChapterReadStatus.UNREAD
                            readCount == chapterVerses.size -> ChapterReadStatus.COMPLETED
                            else -> ChapterReadStatus.PARTIAL
                        }
                        ChapterProgress(
                            bookId = bookId,
                            bookOrder = bookOrder,
                            chapter = chapterNumber,
                            readWords = chapterRead,
                            totalWords = chapterTotal,
                            readVerses = readCount,
                            totalVerses = chapterVerses.size,
                            status = status,
                        )
                    }
                val bookTotal = chapters.sumOf { it.totalWords }
                val bookRead = chapters.sumOf { it.readWords }
                totalReadWords += bookRead
                BookProgress(
                    bookId = bookId,
                    bookOrder = bookOrder,
                    readWords = bookRead,
                    totalWords = bookTotal,
                    chapters = chapters,
                )
            }

        val history = activeEvents
            .sortedWith(
                compareByDescending<ProgressReadingEvent> { it.readEpochDay }
                    .thenByDescending { it.recordedAtEpochMillis }
                    .thenByDescending { it.id },
            )
            .map { event ->
                val recordedEpochDay = Instant.ofEpochMilli(event.recordedAtEpochMillis)
                    .atZone(recordedAtZoneId)
                    .toLocalDate()
                    .toEpochDay()
                val eventWords = prefixWords[event.lastOrdinal + 1] - prefixWords[event.firstOrdinal]
                ReadingHistoryEntry(
                    eventId = event.id,
                    readEpochDay = event.readEpochDay,
                    recordedAtEpochMillis = event.recordedAtEpochMillis,
                    firstOrdinal = event.firstOrdinal,
                    lastOrdinal = event.lastOrdinal,
                    rangeLabel = formatRangeLabel(corpus[event.firstOrdinal], corpus[event.lastOrdinal]),
                    wordCount = eventWords,
                    isRetroactive = event.readEpochDay < recordedEpochDay,
                )
            }

        val remainingWords = totalWords - totalReadWords
        val estimate = computeEstimate(
            corpus = corpus,
            activeEvents = activeEvents,
            remainingWords = remainingWords,
            todayEpochDay = todayEpochDay,
            windowDays = paceWindowDays,
            minimumActiveDays = minimumActiveDays,
        )

        return ProgressSnapshot.Ready(
            totalReadWords = totalReadWords,
            totalWords = totalWords,
            books = books,
            history = history,
            estimate = estimate,
        )
    }

    fun normalizeRanges(ranges: Collection<ProgressOrdinalRange>): List<ProgressOrdinalRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedWith(
            compareBy<ProgressOrdinalRange> { it.firstOrdinal }.thenBy { it.lastOrdinal },
        )
        val merged = mutableListOf<ProgressOrdinalRange>()
        var currentFirst = sorted.first().firstOrdinal
        var currentLast = sorted.first().lastOrdinal
        for (range in sorted.drop(1)) {
            if (range.firstOrdinal.toLong() <= currentLast.toLong() + 1L) {
                currentLast = maxOf(currentLast, range.lastOrdinal)
            } else {
                merged += ProgressOrdinalRange(currentFirst, currentLast)
                currentFirst = range.firstOrdinal
                currentLast = range.lastOrdinal
            }
        }
        merged += ProgressOrdinalRange(currentFirst, currentLast)
        return merged
    }

    /** Formats UTC epoch day to ISO-8601 AAAA-MM-DD without java.time dependency. */
    fun formatIsoEpochDay(epochDay: Long): String {
        val shifted = epochDay + 719_468L
        val era = floorDiv(shifted, 146_097L)
        val doe = (shifted - era * 146_097L).toInt()
        val yoe = (doe - doe / 1_460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era * 400L
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val day = doy - (153 * mp + 2) / 5 + 1
        val month = mp + if (mp < 10) 3 else -9
        val year = y + if (month <= 2) 1L else 0L
        val yearStr = if (year < 0L) "-${(-year).toString().padStart(4, '0')}" else year.toString().padStart(4, '0')
        return "$yearStr-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"
    }

    private fun computeEstimate(
        corpus: List<ProgressCorpusVerse>,
        activeEvents: List<ProgressReadingEvent>,
        remainingWords: Long,
        todayEpochDay: Long,
        windowDays: Int,
        minimumActiveDays: Int,
    ): CompletionEstimate {
        if (remainingWords == 0L) return CompletionEstimate.Complete

        val windowStart = todayEpochDay - (windowDays.toLong() - 1L)
        val chronological = activeEvents.sortedWith(
            compareBy<ProgressReadingEvent> { it.readEpochDay }
                .thenBy { it.recordedAtEpochMillis }
                .thenBy { it.id },
        )

        // Credit each ordinal only to its earliest active reading date so duplicates cannot inflate pace.
        val counted = BooleanArray(corpus.size)
        val uniqueWordsByDay = linkedMapOf<Long, Long>()
        for (event in chronological) {
            var newWords = 0L
            for (ordinal in event.firstOrdinal..event.lastOrdinal) {
                if (!counted[ordinal]) {
                    counted[ordinal] = true
                    newWords += corpus[ordinal].wordCount.toLong()
                }
            }
            if (newWords > 0L && event.readEpochDay in windowStart..todayEpochDay) {
                uniqueWordsByDay[event.readEpochDay] =
                    (uniqueWordsByDay[event.readEpochDay] ?: 0L) + newWords
            }
        }

        val activeDaysInWindow = uniqueWordsByDay.size
        if (activeDaysInWindow < minimumActiveDays) {
            return CompletionEstimate.InsufficientHistory(
                activeDaysInWindow = activeDaysInWindow,
                requiredDays = minimumActiveDays,
                windowDays = windowDays,
            )
        }

        val windowWords = uniqueWordsByDay.values.sum()
        val averagePerActiveDay = windowWords.toDouble() / activeDaysInWindow.toDouble()
        val averagePerCalendarDay = windowWords.toDouble() / windowDays.toDouble()
        val remainingCalendarDays = ceil(remainingWords.toDouble() / averagePerCalendarDay).toLong()
        return CompletionEstimate.Estimated(
            averageWordsPerActiveDay = averagePerActiveDay,
            averageWordsPerCalendarDay = averagePerCalendarDay,
            activeDaysInWindow = activeDaysInWindow,
            windowDays = windowDays,
            remainingCalendarDaysEstimate = remainingCalendarDays,
            estimatedCompletionEpochDay = todayEpochDay + remainingCalendarDays,
        )
    }

    private fun validateCorpus(corpus: List<ProgressCorpusVerse>): String? {
        for (i in corpus.indices) {
            val v = corpus[i]
            if (v.ordinal != i) return "ordinais devem ser contíguos a partir de 0"
            if (v.bookId.isBlank()) return "identificador de livro vazio"
            if (v.bookOrder < 0) return "ordem canônica negativa"
            if (v.chapter <= 0 || v.verse <= 0) return "capítulo ou versículo inválido"
            if (v.wordCount <= 0) return "contagem de palavras deve ser positiva"
            if (i > 0) {
                val prev = corpus[i - 1]
                val strictlyAfter = v.bookOrder > prev.bookOrder ||
                    (v.bookOrder == prev.bookOrder &&
                        (v.chapter > prev.chapter ||
                            (v.chapter == prev.chapter && v.verse > prev.verse)))
                if (!strictlyAfter) return "ordem canônica fora de sequência"
            }
        }
        return null
    }

    private fun formatRangeLabel(start: ProgressCorpusVerse, end: ProgressCorpusVerse): String = when {
        start.ordinal == end.ordinal -> "${start.bookId} ${start.chapter}:${start.verse}"
        start.bookId == end.bookId && start.chapter == end.chapter ->
            "${start.bookId} ${start.chapter}:${start.verse}–${end.verse}"
        start.bookId == end.bookId ->
            "${start.bookId} ${start.chapter}:${start.verse}–${end.chapter}:${end.verse}"
        else ->
            "${start.bookId} ${start.chapter}:${start.verse} – ${end.bookId} ${end.chapter}:${end.verse}"
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        val r = a % b
        return if (r != 0L && ((a xor b) < 0L)) q - 1L else q
    }
}
