package org.peregrinus.app.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/**
 * Local-first transactional repository for plan configuration, corpus metadata,
 * normalized completion ranges, and reading history events.
 */
class ReadingRepository(
    private val database: PeregrinusDatabase,
) {
    private val dao: PeregrinusDao = database.peregrinusDao()

    fun observePlan(): Flow<ReadingPlanEntity?> = dao.observePlan()

    suspend fun getPlan(): ReadingPlanEntity? = dao.getPlan()

    fun observeCompletedRanges(): Flow<List<CompletedRangeEntity>> = dao.observeCompletedRanges()

    suspend fun getCompletedRanges(): List<CompletedRangeEntity> = dao.getCompletedRanges()

    fun observeReadingEvents(): Flow<List<ReadingEventEntity>> = dao.observeReadingEvents()

    suspend fun getCorpusVerses(): List<CorpusVerseEntity> = dao.getAllCorpusVerses()

    /**
     * Saves or updates the active plan without modifying recorded reading progress.
     */
    suspend fun savePlan(plan: ReadingPlanEntity) {
        require(plan.id == ReadingPlanEntity.SINGLETON_ID) { "Only singleton plan id=1 is supported" }
        require(plan.endEpochDay >= plan.startEpochDay) { "endEpochDay must be >= startEpochDay" }
        require(plan.readingDaysMask in 0..0x7F) { "readingDaysMask must be within 7-bit range" }
        require(plan.wordsPerMinute > 0) { "wordsPerMinute must be positive" }
        require(plan.dailyWordLimit > 0L) { "dailyWordLimit must be positive" }
        require(plan.marginFraction in 0.0..0.9) { "marginFraction must be between 0.0 and 0.9" }
        when (plan.scheduleMode) {
            ReadingPlanEntity.SCHEDULE_MODE_WEEKLY -> {
                require(plan.cyclePattern == null && plan.cycleAnchorEpochDay == null) {
                    "WEEKLY mode must not define cyclic fields"
                }
            }
            ReadingPlanEntity.SCHEDULE_MODE_CYCLIC -> {
                val pattern = requireNotNull(plan.cyclePattern) { "CYCLIC mode requires cyclePattern" }
                require(pattern.isNotEmpty() && pattern.all { it == '0' || it == '1' } && pattern.contains('1')) {
                    "cyclePattern must contain only '0'/'1' with at least one reading day"
                }
                requireNotNull(plan.cycleAnchorEpochDay) { "CYCLIC mode requires cycleAnchorEpochDay" }
            }
            else -> throw IllegalArgumentException("Unsupported scheduleMode: ${plan.scheduleMode}")
        }
        dao.upsertPlan(plan)
    }

    /**
     * Atomically validates and replaces corpus metadata without storing biblical text.
     *
     * Enforces contiguous zero-based ordinals, bijective bookOrder/bookId mapping, and
     * strictly increasing canonical (bookOrder, chapter, verse) order. When any reading
     * history (including reverted events) or completed range exists, replacement is
     * permitted only if the corpus size and every ordinal-to-reference mapping remain
     * identical (allowing word-count corrections without shifting progress).
     */
    suspend fun replaceCorpus(verses: List<CorpusVerseEntity>) {
        validateCorpus(verses)
        database.withTransaction {
            val hasHistoryOrProgress =
                dao.getReadingEventCount() > 0 || dao.getCompletedRangeCount() > 0
            if (hasHistoryOrProgress) {
                val existing = dao.getAllCorpusVerses()
                validateCorpusCompatibility(existing, verses)
            }
            dao.replaceCorpus(verses)
        }
    }

    private fun validateCorpus(verses: List<CorpusVerseEntity>) {
        require(verses.isNotEmpty()) { "corpus must not be empty" }
        val bookIdByOrder = mutableMapOf<Int, String>()
        val bookOrderById = mutableMapOf<String, Int>()
        for ((index, verse) in verses.withIndex()) {
            require(verse.ordinal == index) { "corpus ordinals must be contiguous starting at 0" }
            require(verse.bookId.isNotBlank()) { "bookId must not be blank" }
            require(verse.bookOrder in 1..66) { "bookOrder must be between 1 and 66" }
            require(verse.chapter > 0 && verse.verse > 0) { "chapter and verse must be positive" }
            require(verse.wordCount > 0) { "wordCount must be positive" }

            val existingBookId = bookIdByOrder[verse.bookOrder]
            if (existingBookId == null) {
                bookIdByOrder[verse.bookOrder] = verse.bookId
            } else {
                require(existingBookId == verse.bookId) {
                    "bookOrder ${verse.bookOrder} maps to multiple bookIds: $existingBookId and ${verse.bookId}"
                }
            }
            val existingBookOrder = bookOrderById[verse.bookId]
            if (existingBookOrder == null) {
                bookOrderById[verse.bookId] = verse.bookOrder
            } else {
                require(existingBookOrder == verse.bookOrder) {
                    "bookId ${verse.bookId} maps to multiple bookOrders: $existingBookOrder and ${verse.bookOrder}"
                }
            }

            if (index > 0) {
                val prev = verses[index - 1]
                val strictlyAfter = verse.bookOrder > prev.bookOrder ||
                    (verse.bookOrder == prev.bookOrder &&
                        (verse.chapter > prev.chapter ||
                            (verse.chapter == prev.chapter && verse.verse > prev.verse)))
                require(strictlyAfter) {
                    "corpus must be strictly ordered by canonical (bookOrder, chapter, verse)"
                }
            }
        }
    }

    private fun validateCorpusCompatibility(
        existing: List<CorpusVerseEntity>,
        incoming: List<CorpusVerseEntity>,
    ) {
        require(incoming.size == existing.size) {
            "Cannot change corpus size from ${existing.size} to ${incoming.size} while reading history or progress exists"
        }
        for (index in existing.indices) {
            val current = existing[index]
            val next = incoming[index]
            require(
                current.ordinal == next.ordinal &&
                    current.bookId == next.bookId &&
                    current.bookOrder == next.bookOrder &&
                    current.chapter == next.chapter &&
                    current.verse == next.verse,
            ) {
                "Cannot remap ordinal $index while reading history or progress exists"
            }
        }
    }

    /**
     * Records a reading event (including retroactive dates) and rebuilds normalized ranges
     * atomically so duplicates never double-count.
     */
    suspend fun recordReading(
        firstOrdinal: Int,
        lastOrdinal: Int,
        readEpochDay: Long,
        recordedAtEpochMillis: Long,
    ): Long {
        val range = OrdinalRange(firstOrdinal, lastOrdinal)
        return database.withTransaction {
            val corpusCount = dao.getCorpusVerseCount()
            require(corpusCount > 0) { "A corpus must be loaded before recording reading progress" }
            require(range.lastOrdinal < corpusCount) {
                "Range exceeds loaded corpus size ($corpusCount)"
            }
            val eventId = dao.insertReadingEvent(
                ReadingEventEntity(
                    firstOrdinal = range.firstOrdinal,
                    lastOrdinal = range.lastOrdinal,
                    readEpochDay = readEpochDay,
                    recordedAtEpochMillis = recordedAtEpochMillis,
                    reverted = false,
                ),
            )
            rebuildCompletedRangesLocked()
            eventId
        }
    }

    /**
     * Marks a specific reading event as reverted and recomputes normalized ranges atomically.
     * Returns true if the event was active and reverted; false if missing or already reverted.
     */
    suspend fun undoEvent(eventId: Long): Boolean = database.withTransaction {
        val updated = dao.markEventReverted(eventId)
        if (updated == 0) {
            false
        } else {
            rebuildCompletedRangesLocked()
            true
        }
    }

    /**
     * Reverts the most recent active reading event atomically.
     */
    suspend fun undoLastEvent(): Boolean = database.withTransaction {
        val latest = dao.getLatestActiveEvent() ?: return@withTransaction false
        dao.markEventReverted(latest.id)
        rebuildCompletedRangesLocked()
        true
    }

    private suspend fun rebuildCompletedRangesLocked() {
        val activeRanges = dao.getActiveReadingEvents().map {
            OrdinalRange(it.firstOrdinal, it.lastOrdinal)
        }
        val normalized = RangeNormalizer.normalize(activeRanges).map {
            CompletedRangeEntity(
                firstOrdinal = it.firstOrdinal,
                lastOrdinal = it.lastOrdinal,
            )
        }
        dao.replaceCompletedRanges(normalized)
    }
}
