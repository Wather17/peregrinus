package org.peregrinus.app.feature.today

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.ReadingEventEntity
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.domain.CorpusVerse
import org.peregrinus.app.domain.VerseRange
import org.peregrinus.app.feature.plan.toPlanConfiguration
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.UnverifiedCorpusCompletenessVerifier

/**
 * Result of attempting to record a recommended segment or manual/retroactive reading.
 */
sealed interface TodayRecordingOutcome {
    data class Recorded(
        val eventId: Long,
        val undoBanner: TodayUndoBanner,
        val feedback: String,
    ) : TodayRecordingOutcome

    data class AlreadyRead(val feedback: String) : TodayRecordingOutcome

    data class Invalid(val errors: Map<TodayField, String>, val feedback: String? = null) : TodayRecordingOutcome
}

/**
 * Reactive bridge connecting Tela Hoje (#7) to the shared ReadingRepository (#17),
 * UserPreferencesStore (#17), PlanPersistenceMapper (#19), AdaptivePlanner (#16),
 * and CorpusCompletenessVerifier (#20).
 *
 * Defaults to [UnverifiedCorpusCompletenessVerifier] (fail-closed) until issue #3
 * provides real authorized ARA provenance verification.
 */
object TodayRepositoryBridge {
    /**
     * Converts epoch milliseconds to the local calendar epoch day in [zoneId]
     * (defaults to device timezone; never hardcodes UTC).
     */
    fun localEpochDay(
        clockMillis: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long = Instant.ofEpochMilli(clockMillis)
        .atZone(zoneId)
        .toLocalDate()
        .toEpochDay()

    fun observeTodayState(
        repository: ReadingRepository,
        preferencesStore: UserPreferencesStore,
        todayEpochDay: () -> Long,
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): Flow<TodayUiState> = combine(
        repository.observePlan(),
        repository.observeCompletedRanges(),
        repository.observeReadingEvents(),
        preferencesStore.preferences,
    ) { planEntity, completedEntities, eventEntities, prefs ->
        val today = todayEpochDay()
        try {
            val corpusEntities = repository.getCorpusVerses()
            val verifiedComplete = corpusEntities.isNotEmpty() &&
                completenessVerifier.isVerifiedComplete(corpusEntities)
            val planConfig = planEntity?.toPlanConfiguration()
            val domainCorpus = corpusEntities.map { it.toDomainCorpusVerse() }
            val domainCompleted = completedEntities.map { VerseRange(it.firstOrdinal, it.lastOrdinal) }
            val activeEvents = eventEntities.filterNot { it.reverted }
            val latestBanner = if (verifiedComplete && domainCorpus.isNotEmpty()) {
                activeEvents.maxByOrNull { it.id }?.toUndoBanner(domainCorpus)
            } else {
                null
            }
            TodayPlanPresenter.buildTodayState(
                todayEpochDay = today,
                corpus = domainCorpus,
                completed = domainCompleted,
                plan = planConfig,
                corpusVerifiedComplete = verifiedComplete,
                showEstimatedTime = prefs.showEstimatedTime,
                hasActiveEvents = activeEvents.isNotEmpty(),
                lastUndoBanner = latestBanner,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            TodayLogic.buildNoCorpusState(
                todayEpochDay = today,
                showEstimatedTime = prefs.showEstimatedTime,
            ).copy(
                feedbackMessage = "Não foi possível carregar os dados locais: ${error.message ?: "erro de leitura"}.",
            )
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(
            TodayLogic.buildNoCorpusState(todayEpochDay = todayEpochDay()).copy(
                feedbackMessage = "Não foi possível carregar os dados locais: ${error.message ?: "erro de leitura"}.",
            ),
        )
    }

    suspend fun recordSegment(
        repository: ReadingRepository,
        segment: TodayRecommendedSegment,
        todayEpochDay: Long,
        recordedAtEpochMillis: Long,
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): TodayRecordingOutcome {
        val corpusEntities = repository.getCorpusVerses()
        if (corpusEntities.isEmpty() || !completenessVerifier.isVerifiedComplete(corpusEntities)) {
            return TodayRecordingOutcome.Invalid(
                errors = mapOf(TodayField.GENERAL to "Nenhum dataset verificado carregado para registrar leituras."),
                feedback = "Dataset indisponível ou não verificado (issue #3).",
            )
        }
        if (segment.firstOrdinal < 0 || segment.lastOrdinal < segment.firstOrdinal || segment.lastOrdinal >= corpusEntities.size) {
            return TodayRecordingOutcome.Invalid(
                errors = mapOf(TodayField.GENERAL to "Intervalo recomendado fora dos limites do dataset."),
            )
        }
        val completed = repository.getCompletedRanges().map { TodayOrdinalRange(it.firstOrdinal, it.lastOrdinal) }
        val (alreadyReadWords, newlyReadWords) = splitReadWords(corpusEntities, segment.firstOrdinal, segment.lastOrdinal, completed)
        val label = TodayLogic.formatRangeLabel(
            corpusEntities[segment.firstOrdinal].toTodayCorpusVerse(),
            corpusEntities[segment.lastOrdinal].toTodayCorpusVerse(),
        )
        val validated = ValidatedManualReading(
            firstOrdinal = segment.firstOrdinal,
            lastOrdinal = segment.lastOrdinal,
            readEpochDay = todayEpochDay,
            rangeLabel = label,
            totalWords = alreadyReadWords + newlyReadWords,
            newlyReadWords = newlyReadWords,
            alreadyReadWords = alreadyReadWords,
        )
        if (validated.isFullyDuplicate) {
            return TodayRecordingOutcome.AlreadyRead(TodayLogic.recordingFeedback(validated))
        }
        val eventId = repository.recordReading(
            firstOrdinal = validated.firstOrdinal,
            lastOrdinal = validated.lastOrdinal,
            readEpochDay = todayEpochDay,
            recordedAtEpochMillis = recordedAtEpochMillis,
        )
        return TodayRecordingOutcome.Recorded(
            eventId = eventId,
            undoBanner = TodayUndoBanner(
                eventId = eventId,
                label = label,
                newlyReadWords = newlyReadWords,
                alreadyReadWords = alreadyReadWords,
                readEpochDay = todayEpochDay,
            ),
            feedback = TodayLogic.recordingFeedback(validated),
        )
    }

    suspend fun recordManualReading(
        repository: ReadingRepository,
        draft: ManualReadingDraft,
        todayEpochDay: Long,
        recordedAtEpochMillis: Long,
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): TodayRecordingOutcome {
        val corpusEntities = repository.getCorpusVerses()
        val verifiedComplete = corpusEntities.isNotEmpty() &&
            completenessVerifier.isVerifiedComplete(corpusEntities)
        if (!verifiedComplete) {
            return TodayRecordingOutcome.Invalid(
                errors = mapOf(TodayField.GENERAL to "Nenhum dataset verificado carregado para registrar leituras."),
                feedback = "Dataset indisponível ou não verificado (issue #3).",
            )
        }
        val todayCorpus = corpusEntities.map { it.toTodayCorpusVerse() }
        val completed = repository.getCompletedRanges().map { TodayOrdinalRange(it.firstOrdinal, it.lastOrdinal) }

        return when (
            val result = TodayLogic.validateManualReading(
                draft = draft,
                corpus = todayCorpus,
                corpusComplete = true,
                completedRanges = completed,
                todayEpochDay = todayEpochDay,
            )
        ) {
            is ManualReadingValidationResult.Invalid -> TodayRecordingOutcome.Invalid(result.errors)
            is ManualReadingValidationResult.Valid -> {
                val reading = result.reading
                if (reading.isFullyDuplicate) {
                    TodayRecordingOutcome.AlreadyRead(TodayLogic.recordingFeedback(reading))
                } else {
                    val eventId = repository.recordReading(
                        firstOrdinal = reading.firstOrdinal,
                        lastOrdinal = reading.lastOrdinal,
                        readEpochDay = reading.readEpochDay,
                        recordedAtEpochMillis = recordedAtEpochMillis,
                    )
                    TodayRecordingOutcome.Recorded(
                        eventId = eventId,
                        undoBanner = TodayUndoBanner(
                            eventId = eventId,
                            label = reading.rangeLabel,
                            newlyReadWords = reading.newlyReadWords,
                            alreadyReadWords = reading.alreadyReadWords,
                            readEpochDay = reading.readEpochDay,
                        ),
                        feedback = TodayLogic.recordingFeedback(reading),
                    )
                }
            }
        }
    }

    suspend fun undoEvent(
        repository: ReadingRepository,
        eventId: Long,
    ): Boolean = repository.undoEvent(eventId)

    private fun splitReadWords(
        corpus: List<CorpusVerseEntity>,
        firstOrdinal: Int,
        lastOrdinal: Int,
        completed: Collection<TodayOrdinalRange>,
    ): Pair<Long, Long> {
        val normalized = TodayLogic.normalizeRanges(completed)
        var already = 0L
        var newly = 0L
        for (ordinal in firstOrdinal..lastOrdinal) {
            val w = corpus[ordinal].wordCount.toLong()
            if (normalized.any { ordinal in it.firstOrdinal..it.lastOrdinal }) already += w else newly += w
        }
        return already to newly
    }

    private fun CorpusVerseEntity.toDomainCorpusVerse(): CorpusVerse = CorpusVerse(
        bookId = bookId,
        bookOrder = bookOrder,
        chapter = chapter,
        verse = verse,
        wordCount = wordCount,
        ordinal = ordinal,
    )

    private fun CorpusVerseEntity.toTodayCorpusVerse(): TodayCorpusVerse = TodayCorpusVerse(
        ordinal = ordinal,
        bookId = bookId,
        bookOrder = bookOrder,
        chapter = chapter,
        verse = verse,
        wordCount = wordCount,
    )

    private fun ReadingEventEntity.toUndoBanner(corpus: List<CorpusVerse>): TodayUndoBanner? {
        if (firstOrdinal < 0 || lastOrdinal < firstOrdinal || lastOrdinal >= corpus.size) return null
        val start = TodayCorpusVerse(
            ordinal = corpus[firstOrdinal].ordinal,
            bookId = corpus[firstOrdinal].bookId,
            bookOrder = corpus[firstOrdinal].bookOrder,
            chapter = corpus[firstOrdinal].chapter,
            verse = corpus[firstOrdinal].verse,
            wordCount = corpus[firstOrdinal].wordCount,
        )
        val end = TodayCorpusVerse(
            ordinal = corpus[lastOrdinal].ordinal,
            bookId = corpus[lastOrdinal].bookId,
            bookOrder = corpus[lastOrdinal].bookOrder,
            chapter = corpus[lastOrdinal].chapter,
            verse = corpus[lastOrdinal].verse,
            wordCount = corpus[lastOrdinal].wordCount,
        )
        val words = (firstOrdinal..lastOrdinal).sumOf { corpus[it].wordCount.toLong() }
        return TodayUndoBanner(
            eventId = id,
            label = TodayLogic.formatRangeLabel(start, end),
            newlyReadWords = words,
            alreadyReadWords = 0L,
            readEpochDay = readEpochDay,
        )
    }
}
