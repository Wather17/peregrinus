package org.peregrinus.app.feature.progress

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.ReadingEventEntity
import org.peregrinus.app.data.ReadingRepository

/**
 * Exact adapter mapping Room entities from PR #17 to the pure ProgressCalculator DTOs.
 * Never invents persistence schemas, fake corpus counts, or fictitious percentages.
 */
fun CorpusVerseEntity.toProgressCorpusVerse(): ProgressCorpusVerse =
    ProgressCorpusVerse(
        ordinal = ordinal,
        bookId = bookId,
        bookOrder = bookOrder,
        chapter = chapter,
        verse = verse,
        wordCount = wordCount,
    )

fun ReadingEventEntity.toProgressReadingEvent(): ProgressReadingEvent =
    ProgressReadingEvent(
        id = id,
        firstOrdinal = firstOrdinal,
        lastOrdinal = lastOrdinal,
        readEpochDay = readEpochDay,
        recordedAtEpochMillis = recordedAtEpochMillis,
        reverted = reverted,
    )

object ProgressRepositoryBridge {
    const val CANONICAL_BOOK_COUNT: Int = 66

    /**
     * Conservative completeness check for production progress display:
     * a corpus is only treated as complete when all 66 canonical Protestant books (1..66)
     * are present. Partial/synthetic subsets yield Unavailable(INCOMPLETE) with no fake percentage.
     */
    fun isCompleteCanonicalCorpus(corpus: List<CorpusVerseEntity>): Boolean {
        if (corpus.isEmpty()) return false
        val bookOrders = mutableSetOf<Int>()
        for (verse in corpus) {
            if (verse.bookOrder !in 1..CANONICAL_BOOK_COUNT) return false
            bookOrders.add(verse.bookOrder)
        }
        return bookOrders.size == CANONICAL_BOOK_COUNT
    }

    /**
     * Reactively computes [ProgressSnapshot] from the shared [ReadingRepository].
     * Reloads corpus metadata on each event emission so updates stay coherent,
     * preserves coroutine cancellation, and turns storage failures into honest Unavailable states.
     */
    fun observeProgress(
        repository: ReadingRepository,
        todayEpochDay: () -> Long,
        corpusCompletenessCheck: (List<CorpusVerseEntity>) -> Boolean = ::isCompleteCanonicalCorpus,
        paceWindowDays: Int = ProgressCalculator.DEFAULT_PACE_WINDOW_DAYS,
        minimumActiveDays: Int = ProgressCalculator.DEFAULT_MINIMUM_ACTIVE_DAYS,
    ): Flow<ProgressSnapshot> =
        repository.observeReadingEvents()
            .map { events ->
                computeSnapshot(
                    repository = repository,
                    events = events,
                    todayEpochDay = todayEpochDay(),
                    corpusCompletenessCheck = corpusCompletenessCheck,
                    paceWindowDays = paceWindowDays,
                    minimumActiveDays = minimumActiveDays,
                )
            }
            .catch { error ->
                if (error is CancellationException) throw error
                emit(
                    ProgressSnapshot.Unavailable(
                        reason = "Não foi possível carregar o progresso local: ${error.message ?: "erro de leitura"}.",
                        availability = CorpusAvailability.INCOMPLETE,
                    ),
                )
            }

    private suspend fun computeSnapshot(
        repository: ReadingRepository,
        events: List<ReadingEventEntity>,
        todayEpochDay: Long,
        corpusCompletenessCheck: (List<CorpusVerseEntity>) -> Boolean,
        paceWindowDays: Int,
        minimumActiveDays: Int,
    ): ProgressSnapshot = try {
        val corpusEntities = repository.getCorpusVerses()
        val corpusComplete = corpusCompletenessCheck(corpusEntities)
        ProgressCalculator.calculate(
            corpus = corpusEntities.map { it.toProgressCorpusVerse() },
            events = events.map { it.toProgressReadingEvent() },
            todayEpochDay = todayEpochDay,
            corpusComplete = corpusComplete,
            paceWindowDays = paceWindowDays,
            minimumActiveDays = minimumActiveDays,
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ProgressSnapshot.Unavailable(
            reason = "Não foi possível calcular o progresso local: ${error.message ?: "erro de leitura"}.",
            availability = CorpusAvailability.INCOMPLETE,
        )
    }
}
