package org.peregrinus.app.feature.today

import kotlin.math.ceil

/**
 * Pure DTO mirroring the corpus metadata contract in PR #16 (CorpusVerse) and PR #17 (CorpusVerseEntity).
 * Never stores biblical text.
 */
data class TodayCorpusVerse(
    val ordinal: Int,
    val bookId: String,
    val bookOrder: Int,
    val chapter: Int,
    val verse: Int,
    val wordCount: Int,
)

/** Inclusive canonical ordinal interval. */
data class TodayOrdinalRange(
    val firstOrdinal: Int,
    val lastOrdinal: Int,
) {
    init {
        require(firstOrdinal >= 0) { "firstOrdinal must be non-negative" }
        require(lastOrdinal >= firstOrdinal) { "lastOrdinal must be >= firstOrdinal" }
    }
}

/**
 * A single recommended canonical segment on a scheduled reading date.
 * Multiple non-contiguous segments may share the same [epochDay] when completed gaps exist.
 */
data class TodayRecommendedSegment(
    val epochDay: Long,
    val firstOrdinal: Int,
    val lastOrdinal: Int,
    val words: Long,
    val label: String,
    val completed: Boolean,
)

enum class TodayPlanStatus {
    NO_CORPUS,
    NO_PLAN,
    ACTIVE,
    REST_DAY,
    NO_READING_DAYS,
    DEADLINE_PASSED,
    OVER_LIMIT,
    COMPLETE,
}

/** Matches ReadingRepository.undoEvent(eventId: Long) from PR #17. */
data class TodayUndoBanner(
    val eventId: Long,
    val label: String,
    val newlyReadWords: Long,
    val alreadyReadWords: Long,
    val readEpochDay: Long,
)

enum class TodayField {
    START_BOOK,
    START_CHAPTER,
    START_VERSE,
    END_BOOK,
    END_CHAPTER,
    END_VERSE,
    READ_DATE,
    GENERAL,
}

data class ManualReadingDraft(
    val startBookId: String = "",
    val startChapterText: String = "",
    val startVerseText: String = "",
    val endBookId: String = "",
    val endChapterText: String = "",
    val endVerseText: String = "",
    val readDateText: String = "",
    val errors: Map<TodayField, String> = emptyMap(),
)

data class ValidatedManualReading(
    val firstOrdinal: Int,
    val lastOrdinal: Int,
    val readEpochDay: Long,
    val rangeLabel: String,
    val totalWords: Long,
    val newlyReadWords: Long,
    val alreadyReadWords: Long,
) {
    val isFullyDuplicate: Boolean
        get() = newlyReadWords == 0L
}

sealed interface ManualReadingValidationResult {
    data class Valid(val reading: ValidatedManualReading) : ManualReadingValidationResult
    data class Invalid(val errors: Map<TodayField, String>) : ManualReadingValidationResult
}

/**
 * Stateless UI state for the Today screen.
 * Intentionally decoupled from AdaptivePlanner (#16), ReadingRepository (#17), and PlanConfiguration (#19).
 */
data class TodayUiState(
    val todayEpochDay: Long,
    val status: TodayPlanStatus,
    val corpusComplete: Boolean = false,
    val recommendedEpochDay: Long? = null,
    val recommendedSegments: List<TodayRecommendedSegment> = emptyList(),
    val wordsPerMinute: Int? = null,
    val showEstimatedTime: Boolean = true,
    val totalReadWords: Long = 0L,
    val totalCorpusWords: Long = 0L,
    val suggestedEndEpochDay: Long? = null,
    val minimumDailyWordLimit: Long? = null,
    val recalculated: Boolean = false,
    val manualDraft: ManualReadingDraft = ManualReadingDraft(
        readDateText = TodayLogic.formatIsoEpochDay(todayEpochDay),
    ),
    val lastUndoBanner: TodayUndoBanner? = null,
    val feedbackMessage: String? = null,
) {
    val hasCorpus: Boolean
        get() = status != TodayPlanStatus.NO_CORPUS && corpusComplete && totalCorpusWords > 0L

    val recommendedWords: Long
        get() = recommendedSegments.sumOf { it.words }

    val estimatedMinutes: Int?
        get() = if (showEstimatedTime && wordsPerMinute != null && wordsPerMinute > 0) {
            TodayLogic.estimateReadingMinutes(recommendedWords, wordsPerMinute)
        } else {
            null
        }

    val totalProgressFraction: Double
        get() = if (hasCorpus) totalReadWords.toDouble() / totalCorpusWords.toDouble() else 0.0
}

/**
 * Pure presentation, validation, and no-inflation helpers for Today.
 * Does NOT reimplement AdaptivePlanner (#16) or Room/DataStore persistence (#17).
 */
object TodayLogic {
    private val ISO_DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    fun estimateReadingMinutes(words: Long, wordsPerMinute: Int): Int? {
        if (words <= 0L || wordsPerMinute <= 0) return null
        return ceil(words.toDouble() / wordsPerMinute.toDouble()).toInt()
    }

    fun buildNoCorpusState(
        todayEpochDay: Long,
        showEstimatedTime: Boolean = true,
    ): TodayUiState = TodayUiState(
        todayEpochDay = todayEpochDay,
        status = TodayPlanStatus.NO_CORPUS,
        corpusComplete = false,
        showEstimatedTime = showEstimatedTime,
    )

    fun buildNoPlanState(
        todayEpochDay: Long,
        corpus: List<TodayCorpusVerse>,
        completedRanges: Collection<TodayOrdinalRange>,
        corpusComplete: Boolean = true,
        showEstimatedTime: Boolean = true,
    ): TodayUiState {
        if (corpus.isEmpty() || !corpusComplete) {
            return buildNoCorpusState(todayEpochDay, showEstimatedTime)
        }
        val normalized = normalizeRanges(completedRanges)
        val totalWords = corpus.sumOf { it.wordCount.toLong() }
        val readWords = countWordsInRanges(corpus, normalized)
        return TodayUiState(
            todayEpochDay = todayEpochDay,
            status = TodayPlanStatus.NO_PLAN,
            corpusComplete = true,
            showEstimatedTime = showEstimatedTime,
            totalReadWords = readWords,
            totalCorpusWords = totalWords,
        )
    }

    /**
     * Preserves every non-contiguous recommended segment for [epochDay] in canonical order.
     */
    fun buildRecommendedSegments(
        corpus: List<TodayCorpusVerse>,
        rangesOnDate: List<TodayOrdinalRange>,
        completedRanges: Collection<TodayOrdinalRange>,
        epochDay: Long,
    ): List<TodayRecommendedSegment> {
        val normalizedDone = normalizeRanges(completedRanges)
        return rangesOnDate
            .sortedWith(compareBy<TodayOrdinalRange> { it.firstOrdinal }.thenBy { it.lastOrdinal })
            .filter { it.lastOrdinal < corpus.size }
            .map { range ->
                val words = (range.firstOrdinal..range.lastOrdinal).sumOf { corpus[it].wordCount.toLong() }
                val completed = normalizedDone.any { done ->
                    done.firstOrdinal <= range.firstOrdinal && done.lastOrdinal >= range.lastOrdinal
                }
                TodayRecommendedSegment(
                    epochDay = epochDay,
                    firstOrdinal = range.firstOrdinal,
                    lastOrdinal = range.lastOrdinal,
                    words = words,
                    label = formatRangeLabel(corpus[range.firstOrdinal], corpus[range.lastOrdinal]),
                    completed = completed,
                )
            }
    }

    /**
     * Validates a manual/retroactive reading registration against the real corpus,
     * forbids future dates, rejects out-of-bounds/inverted ranges, and computes
     * newly read vs already read words so duplicate entries never inflate progress.
     */
    fun validateManualReading(
        draft: ManualReadingDraft,
        corpus: List<TodayCorpusVerse>,
        corpusComplete: Boolean,
        completedRanges: Collection<TodayOrdinalRange>,
        todayEpochDay: Long,
    ): ManualReadingValidationResult {
        if (corpus.isEmpty() || !corpusComplete) {
            return ManualReadingValidationResult.Invalid(
                mapOf(TodayField.GENERAL to "Nenhum dataset completo carregado para validar a leitura."),
            )
        }

        val errors = linkedMapOf<TodayField, String>()

        val readEpochDay = parseIsoEpochDay(draft.readDateText)
        if (readEpochDay == null) {
            errors[TodayField.READ_DATE] = "Informe uma data válida (AAAA-MM-DD)."
        } else if (readEpochDay > todayEpochDay) {
            errors[TodayField.READ_DATE] = "Datas futuras não são permitidas."
        }

        val startBook = draft.startBookId.trim()
        val startChapter = draft.startChapterText.trim().toIntOrNull()
        val startVerse = draft.startVerseText.trim().toIntOrNull()
        if (startBook.isEmpty()) errors[TodayField.START_BOOK] = "Informe o identificador do livro inicial."
        if (startChapter == null || startChapter <= 0) {
            errors[TodayField.START_CHAPTER] = "Capítulo inicial inválido."
        }
        if (startVerse == null || startVerse <= 0) {
            errors[TodayField.START_VERSE] = "Versículo inicial inválido."
        }

        val endBookRaw = draft.endBookId.trim()
        val endChapterRaw = draft.endChapterText.trim()
        val endVerseRaw = draft.endVerseText.trim()
        val hasAnyEndField = endBookRaw.isNotEmpty() || endChapterRaw.isNotEmpty() || endVerseRaw.isNotEmpty()

        val endBook: String
        val endChapter: Int?
        val endVerse: Int?
        if (!hasAnyEndField) {
            endBook = startBook
            endChapter = startChapter
            endVerse = startVerse
        } else {
            endBook = endBookRaw.ifEmpty { startBook }
            endChapter = endChapterRaw.toIntOrNull()
            endVerse = endVerseRaw.toIntOrNull()
            if (endChapter == null || endChapter <= 0) {
                errors[TodayField.END_CHAPTER] = "Capítulo final inválido."
            }
            if (endVerse == null || endVerse <= 0) {
                errors[TodayField.END_VERSE] = "Versículo final inválido."
            }
        }

        val startEntry = if (startBook.isNotEmpty() && startChapter != null && startChapter > 0 && startVerse != null && startVerse > 0) {
            corpus.firstOrNull {
                it.bookId == startBook && it.chapter == startChapter && it.verse == startVerse
            }.also {
                if (it == null) {
                    errors[TodayField.START_VERSE] = "Referência inicial não encontrada no dataset."
                }
            }
        } else null

        val endEntry = if (hasAnyEndField) {
            if (endBook.isNotEmpty() && endChapter != null && endChapter > 0 && endVerse != null && endVerse > 0) {
                corpus.firstOrNull {
                    it.bookId == endBook && it.chapter == endChapter && it.verse == endVerse
                }.also {
                    if (it == null) {
                        errors[TodayField.END_VERSE] = "Referência final não encontrada no dataset."
                    }
                }
            } else null
        } else {
            startEntry
        }

        if (startEntry != null && endEntry != null && endEntry.ordinal < startEntry.ordinal) {
            errors[TodayField.END_VERSE] = "A referência final deve ser igual ou posterior à inicial."
        }

        if (errors.isNotEmpty()) {
            return ManualReadingValidationResult.Invalid(errors)
        }

        val firstOrdinal = startEntry!!.ordinal
        val lastOrdinal = endEntry!!.ordinal
        val normalizedDone = normalizeRanges(completedRanges)
        var totalWords = 0L
        var alreadyReadWords = 0L
        for (ordinal in firstOrdinal..lastOrdinal) {
            val w = corpus[ordinal].wordCount.toLong()
            totalWords += w
            val isDone = normalizedDone.any { ordinal in it.firstOrdinal..it.lastOrdinal }
            if (isDone) alreadyReadWords += w
        }
        val newlyReadWords = totalWords - alreadyReadWords

        return ManualReadingValidationResult.Valid(
            ValidatedManualReading(
                firstOrdinal = firstOrdinal,
                lastOrdinal = lastOrdinal,
                readEpochDay = readEpochDay!!,
                rangeLabel = formatRangeLabel(startEntry, endEntry),
                totalWords = totalWords,
                newlyReadWords = newlyReadWords,
                alreadyReadWords = alreadyReadWords,
            ),
        )
    }

    /**
     * Produces honest user feedback without claiming progress increased on duplicate reads.
     */
    fun recordingFeedback(reading: ValidatedManualReading): String = when {
        reading.isFullyDuplicate ->
            "O intervalo ${reading.rangeLabel} já estava lido. O progresso não foi alterado."
        reading.alreadyReadWords > 0L ->
            "Registrado ${reading.rangeLabel}: ${reading.newlyReadWords} palavras novas (${reading.alreadyReadWords} já estavam lidas)."
        else ->
            "Registrado ${reading.rangeLabel}: ${reading.newlyReadWords} palavras."
    }

    fun normalizeRanges(ranges: Collection<TodayOrdinalRange>): List<TodayOrdinalRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedWith(
            compareBy<TodayOrdinalRange> { it.firstOrdinal }.thenBy { it.lastOrdinal },
        )
        val merged = mutableListOf<TodayOrdinalRange>()
        var currentFirst = sorted.first().firstOrdinal
        var currentLast = sorted.first().lastOrdinal
        for (range in sorted.drop(1)) {
            if (range.firstOrdinal.toLong() <= currentLast.toLong() + 1L) {
                currentLast = maxOf(currentLast, range.lastOrdinal)
            } else {
                merged += TodayOrdinalRange(currentFirst, currentLast)
                currentFirst = range.firstOrdinal
                currentLast = range.lastOrdinal
            }
        }
        merged += TodayOrdinalRange(currentFirst, currentLast)
        return merged
    }

    fun formatRangeLabel(start: TodayCorpusVerse, end: TodayCorpusVerse): String = when {
        start.ordinal == end.ordinal -> "${start.bookId} ${start.chapter}:${start.verse}"
        start.bookId == end.bookId && start.chapter == end.chapter ->
            "${start.bookId} ${start.chapter}:${start.verse}–${end.verse}"
        start.bookId == end.bookId ->
            "${start.bookId} ${start.chapter}:${start.verse}–${end.chapter}:${end.verse}"
        else ->
            "${start.bookId} ${start.chapter}:${start.verse} – ${end.bookId} ${end.chapter}:${end.verse}"
    }

    fun parseIsoEpochDay(text: String): Long? {
        val match = ISO_DATE_REGEX.matchEntire(text.trim()) ?: return null
        val year = match.groupValues[1].toLongOrNull() ?: return null
        val month = match.groupValues[2].toIntOrNull() ?: return null
        val day = match.groupValues[3].toIntOrNull() ?: return null
        if (month !in 1..12) return null
        val maxDay = when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if ((year % 4L == 0L && year % 100L != 0L) || year % 400L == 0L) 29 else 28
            else -> return null
        }
        if (day !in 1..maxDay) return null
        val adjustedYear = if (month <= 2) year - 1L else year
        val era = floorDiv(adjustedYear, 400L)
        val yoe = adjustedYear - era * 400L
        val doy = (153 * (month + if (month > 2) -3 else 9) + 2) / 5 + day - 1
        val doe = yoe * 365L + yoe / 4L - yoe / 100L + doy
        return era * 146_097L + doe - 719_468L
    }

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

    private fun countWordsInRanges(
        corpus: List<TodayCorpusVerse>,
        normalizedRanges: List<TodayOrdinalRange>,
    ): Long {
        var sum = 0L
        for (range in normalizedRanges) {
            val end = minOf(range.lastOrdinal, corpus.lastIndex)
            for (ordinal in range.firstOrdinal..end) {
                sum += corpus[ordinal].wordCount.toLong()
            }
        }
        return sum
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        val r = a % b
        return if (r != 0L && ((a xor b) < 0L)) q - 1L else q
    }
}
