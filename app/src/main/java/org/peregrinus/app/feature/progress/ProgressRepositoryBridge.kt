package org.peregrinus.app.feature.progress

import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.ReadingEventEntity
import org.peregrinus.app.data.ReadingRepository

/**
 * Contract that verifies whether a stored corpus is genuinely complete and backed by an
 * authorized provenance manifest (issue #3).
 *
 * Designed as a minimal, zero-schema contract reusable by Progress (#8) and future
 * Today (#7) / Plan (#6) integrations after merge.
 *
 * Production MUST default to [UnverifiedCorpusCompletenessVerifier] until issue #3
 * integrates real authorized ARA verification; having 66 book IDs alone never proves completeness.
 */
fun interface CorpusCompletenessVerifier {
    fun isVerifiedComplete(corpus: List<CorpusVerseEntity>): Boolean
}

/**
 * Default production verifier while issue #3 remains blocked.
 * Never treats any stored dataset (even one containing 66 book IDs) as verified/complete.
 */
object UnverifiedCorpusCompletenessVerifier : CorpusCompletenessVerifier {
    override fun isVerifiedComplete(corpus: List<CorpusVerseEntity>): Boolean = false
}

/**
 * Exact adapter mapping Room entities from PR #17 to the pure ProgressCalculator DTOs.
 * Never invents persistence schemas, fake corpus counts, manifests, or fictitious percentages.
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
    /**
     * Reactively computes [ProgressSnapshot] from the shared [ReadingRepository].
     * Defaults to [UnverifiedCorpusCompletenessVerifier] so no dataset is treated as complete
     * or authorized ARA until issue #3 provides real manifest/provenance verification.
     *
     * Reloads corpus metadata on each event emission, preserves coroutine cancellation,
     * and converts storage failures into honest Unavailable states.
     */
    fun observeProgress(
        repository: ReadingRepository,
        todayEpochDay: () -> Long,
        recordedAtZoneId: ZoneId = ZoneId.systemDefault(),
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
        paceWindowDays: Int = ProgressCalculator.DEFAULT_PACE_WINDOW_DAYS,
        minimumActiveDays: Int = ProgressCalculator.DEFAULT_MINIMUM_ACTIVE_DAYS,
    ): Flow<ProgressSnapshot> = flow {
        // Construct the Room Flow inside collection: Room may throw synchronously here
        // when its database has already closed, before an outer Flow.catch can attach.
        emitAll(
            repository.observeReadingEvents()
                .map { events ->
                    computeSnapshot(
                        repository = repository,
                        events = events,
                        todayEpochDay = todayEpochDay(),
                        recordedAtZoneId = recordedAtZoneId,
                        completenessVerifier = completenessVerifier,
                        paceWindowDays = paceWindowDays,
                        minimumActiveDays = minimumActiveDays,
                    )
                },
        )
    }.catch { error ->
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
        recordedAtZoneId: ZoneId,
        completenessVerifier: CorpusCompletenessVerifier,
        paceWindowDays: Int,
        minimumActiveDays: Int,
    ): ProgressSnapshot = try {
        val corpusEntities = repository.getCorpusVerses()
        if (corpusEntities.isEmpty()) {
            ProgressSnapshot.Unavailable(
                reason = "Nenhum dataset de leitura carregado. O percentual de progresso e a estimativa ficam indisponíveis até a importação de um corpus válido.",
                availability = CorpusAvailability.MISSING,
            )
        } else if (!completenessVerifier.isVerifiedComplete(corpusEntities)) {
            ProgressSnapshot.Unavailable(
                reason = "O dataset carregado não possui verificação de completude ou proveniência ARA autorizada (issue #3). Por transparência, percentuais totais e estimativas ficam indisponíveis.",
                availability = CorpusAvailability.INCOMPLETE,
            )
        } else {
            ProgressCalculator.calculate(
                corpus = corpusEntities.map { it.toProgressCorpusVerse() },
                events = events.map { it.toProgressReadingEvent() },
                todayEpochDay = todayEpochDay,
                recordedAtZoneId = recordedAtZoneId,
                corpusComplete = true,
                paceWindowDays = paceWindowDays,
                minimumActiveDays = minimumActiveDays,
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ProgressSnapshot.Unavailable(
            reason = "Não foi possível calcular o progresso local: ${error.message ?: "erro de leitura"}.",
            availability = CorpusAvailability.INCOMPLETE,
        )
    }
}
