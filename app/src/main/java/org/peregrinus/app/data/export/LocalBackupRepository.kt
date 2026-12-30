package org.peregrinus.app.data.export

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import org.peregrinus.app.data.CompletedRangeEntity
import org.peregrinus.app.data.CorpusVerseEntity
import org.peregrinus.app.data.OrdinalRange
import org.peregrinus.app.data.PeregrinusDao
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.RangeNormalizer
import org.peregrinus.app.data.ReadingEventEntity
import org.peregrinus.app.data.ReadingPlanEntity
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.UnverifiedCorpusCompletenessVerifier

/**
 * Transactional local backup export/import layer built over the shared [PeregrinusDatabase].
 * Does not change Room schema, existing ReadingRepository methods, or DataStore preferences.
 *
 * Uses the shared [CorpusCompletenessVerifier] from #20, defaulting to fail-closed
 * [UnverifiedCorpusCompletenessVerifier] until issue #3 provides real authorized ARA
 * provenance verification.
 */
class LocalBackupRepository(
    private val database: PeregrinusDatabase,
) {
    private val dao: PeregrinusDao = database.peregrinusDao()

    /**
     * Exports a consistent snapshot inside a single Room transaction.
     * - Without history/progress: allows plan-only or empty backup with corpus_fingerprint = null
     *   without requiring a corpus or invoking [completenessVerifier].
     * - With history/progress: fails closed unless stored corpus entities exist AND pass
     *   [completenessVerifier] inside the transaction (default [UnverifiedCorpusCompletenessVerifier]
     *   until issue #3), validates bounds of ALL events (including reverted) and stored
     *   completed_ranges before encoding, verifies range coherence, and computes SHA-256 fingerprint
     *   (never includes biblical text or word counts).
     * - Exports reading events in original insertion order (`id ASC`) so `undoLastEvent` (`id DESC`)
     *   semantics are preserved on restore without exporting database IDs.
     */
    suspend fun exportBackup(
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): BackupResult<String> = try {
        val payloadResult = database.withTransaction {
            val planEntity = dao.getPlan()
            val eventEntities = dao.getAllReadingEventsInInsertionOrder()
            val storedRangeEntities = dao.getCompletedRanges()

            val hasHistoryOrProgress = eventEntities.isNotEmpty() || storedRangeEntities.isNotEmpty()
            val fingerprint = if (hasHistoryOrProgress) {
                val corpusEntities = dao.getAllCorpusVerses()
                if (corpusEntities.isEmpty()) {
                    return@withTransaction BackupResult.Failure(
                        BackupErrorCode.CORPUS_REQUIRED,
                        "Não é possível exportar progresso ou histórico sem corpus de referência local.",
                    )
                }
                if (!completenessVerifier.isVerifiedComplete(corpusEntities)) {
                    return@withTransaction BackupResult.Failure(
                        BackupErrorCode.CORPUS_UNVERIFIED,
                        "O corpus local não possui verificação de completude ou proveniência ARA autorizada (issue #3).",
                    )
                }
                val corpusRefs = corpusEntities.map { it.toBackupCorpusReference() }
                val computedFingerprint = when (val fp = CorpusReferenceFingerprint.compute(corpusRefs)) {
                    is BackupResult.Success -> fp.value
                    is BackupResult.Failure -> return@withTransaction fp
                }

                val boundsError = validateExportBounds(eventEntities, storedRangeEntities, corpusRefs.size)
                if (boundsError != null) {
                    return@withTransaction boundsError
                }

                computedFingerprint
            } else {
                null
            }

            val storedRanges = storedRangeEntities
                .map { BackupOrdinalRange(it.firstOrdinal, it.lastOrdinal) }
            val normalizedFromEvents = RangeNormalizer.normalize(
                eventEntities
                    .filterNot { it.reverted }
                    .map { OrdinalRange(it.firstOrdinal, it.lastOrdinal) },
            ).map { BackupOrdinalRange(it.firstOrdinal, it.lastOrdinal) }

            if (storedRanges != normalizedFromEvents) {
                return@withTransaction BackupResult.Failure(
                    BackupErrorCode.INCOHERENT_RANGES,
                    "Os intervalos concluídos armazenados divergem dos eventos ativos.",
                )
            }

            BackupResult.Success(
                BackupPayload(
                    schemaVersion = BackupJsonCodec.SCHEMA_VERSION,
                    corpusFingerprint = fingerprint,
                    plan = planEntity?.toBackupPlan(),
                    readingEvents = eventEntities.map { it.toBackupReadingEvent() },
                    completedRanges = normalizedFromEvents,
                ),
            )
        }

        when (payloadResult) {
            is BackupResult.Success -> BackupJsonCodec.encode(payloadResult.value)
            is BackupResult.Failure -> payloadResult
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        BackupResult.Failure(
            BackupErrorCode.STORAGE_ERROR,
            "Falha ao exportar backup local: ${error.message ?: "erro de armazenamento"}.",
        )
    }

    /**
     * Strictly decodes [rawJson] before opening a transaction, then revalidates overwrite
     * confirmation, corpus verification via [completenessVerifier] (evaluated once against live
     * [CorpusVerseEntity] rows), canonical reference SHA-256 fingerprint, and ordinal bounds
     * INSIDE the same single Room transaction before any write.
     *
     * Any error rolls back all writes and preserves existing plan, events, and ranges.
     * A plan-only/empty backup never deletes existing reading history or completed ranges.
     * Replacing existing history or an existing plan requires [confirmOverwriteExisting] = true.
     */
    suspend fun importBackup(
        rawJson: String,
        confirmOverwriteExisting: Boolean = false,
        completenessVerifier: CorpusCompletenessVerifier = UnverifiedCorpusCompletenessVerifier,
    ): BackupResult<BackupImportSummary> {
        val payload = when (val decoded = BackupJsonCodec.decode(rawJson)) {
            is BackupResult.Success -> decoded.value
            is BackupResult.Failure -> return decoded
        }

        return try {
            database.withTransaction {
                val existingEventCount = dao.getReadingEventCount()
                val existingRangeCount = dao.getCompletedRangeCount()
                val existingPlan = dao.getPlan()
                val hasExistingHistory = existingEventCount > 0 || existingRangeCount > 0
                val wouldOverwritePlan = existingPlan != null && payload.plan != null

                if ((hasExistingHistory && payload.hasProgressOrHistory || wouldOverwritePlan) &&
                    !confirmOverwriteExisting
                ) {
                    return@withTransaction BackupResult.Failure(
                        BackupErrorCode.OVERWRITE_CONFIRMATION_REQUIRED,
                        "Já existem dados locais. Confirme explicitamente a substituição antes de importar.",
                    )
                }

                // Evaluate shared verifier against live CorpusVerseEntity rows inside the same transaction.
                val targetEntities = dao.getAllCorpusVerses()
                val verifiedComplete = payload.hasProgressOrHistory &&
                    targetEntities.isNotEmpty() &&
                    completenessVerifier.isVerifiedComplete(targetEntities)
                val targetRefs = targetEntities.map { it.toBackupCorpusReference() }
                when (
                    val validated = BackupJsonCodec.validateForImport(
                        payload = payload,
                        targetCorpus = targetRefs,
                        isCorpusVerifiedComplete = { verifiedComplete },
                    )
                ) {
                    is BackupResult.Success -> Unit
                    is BackupResult.Failure -> return@withTransaction validated
                }

                var planUpdated = false
                payload.plan?.let { backupPlan ->
                    dao.upsertPlan(backupPlan.toEntity())
                    planUpdated = true
                }

                if (payload.hasProgressOrHistory) {
                    dao.clearReadingEvents()
                    if (payload.readingEvents.isNotEmpty()) {
                        // Bulk-insert strictly in JSON list order (no sort/dedup) so new IDs preserve
                        // original insertion order for undoLastEvent (id DESC).
                        dao.insertReadingEvents(payload.readingEvents.map { it.toEntity() })
                    }
                    // Rebuild completed_ranges deterministically from active events (dedup/normalized).
                    val rebuiltRanges = RangeNormalizer.normalize(
                        payload.readingEvents
                            .filterNot { it.reverted }
                            .map { OrdinalRange(it.firstOrdinal, it.lastOrdinal) },
                    ).map {
                        CompletedRangeEntity(
                            firstOrdinal = it.firstOrdinal,
                            lastOrdinal = it.lastOrdinal,
                        )
                    }
                    dao.replaceCompletedRanges(rebuiltRanges)

                    val activeCount = payload.readingEvents.count { !it.reverted }
                    val revertedCount = payload.readingEvents.size - activeCount
                    BackupResult.Success(
                        BackupImportSummary(
                            planUpdated = planUpdated,
                            importedEvents = payload.readingEvents.size,
                            activeEvents = activeCount,
                            revertedEvents = revertedCount,
                            normalizedRangeCount = rebuiltRanges.size,
                            historyPreserved = false,
                        ),
                    )
                } else {
                    // Never wipe existing reading history/progress when importing a plan-only or empty backup.
                    BackupResult.Success(
                        BackupImportSummary(
                            planUpdated = planUpdated,
                            importedEvents = 0,
                            activeEvents = 0,
                            revertedEvents = 0,
                            normalizedRangeCount = existingRangeCount,
                            historyPreserved = hasExistingHistory,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            BackupResult.Failure(
                BackupErrorCode.STORAGE_ERROR,
                "Falha ao importar backup local (alterações revertidas): ${error.message ?: "erro de armazenamento"}.",
            )
        }
    }

    private fun validateExportBounds(
        events: List<ReadingEventEntity>,
        ranges: List<CompletedRangeEntity>,
        corpusSize: Int,
    ): BackupResult.Failure? {
        for (event in events) {
            if (event.firstOrdinal < 0 || event.lastOrdinal < event.firstOrdinal) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Evento armazenado possui intervalo ordinal inválido.",
                )
            }
            if (event.lastOrdinal >= corpusSize) {
                return BackupResult.Failure(
                    BackupErrorCode.RANGE_OUT_OF_BOUNDS,
                    "Evento armazenado contém ordinais fora dos limites do corpus local.",
                )
            }
        }
        for (range in ranges) {
            if (range.firstOrdinal < 0 || range.lastOrdinal < range.firstOrdinal) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Intervalo concluído armazenado inválido.",
                )
            }
            if (range.lastOrdinal >= corpusSize) {
                return BackupResult.Failure(
                    BackupErrorCode.RANGE_OUT_OF_BOUNDS,
                    "Intervalo concluído armazenado contém ordinais fora dos limites do corpus local.",
                )
            }
        }
        return null
    }

    private fun CorpusVerseEntity.toBackupCorpusReference(): BackupCorpusReference =
        BackupCorpusReference(
            ordinal = ordinal,
            bookId = bookId,
            bookOrder = bookOrder,
            chapter = chapter,
            verse = verse,
        )

    private fun ReadingPlanEntity.toBackupPlan(): BackupPlan =
        BackupPlan(
            startEpochDay = startEpochDay,
            endEpochDay = endEpochDay,
            scheduleMode = scheduleMode,
            readingDaysMask = readingDaysMask,
            cyclePattern = cyclePattern,
            cycleAnchorEpochDay = cycleAnchorEpochDay,
            wordsPerMinute = wordsPerMinute,
            dailyWordLimit = dailyWordLimit,
            marginFraction = marginFraction,
            updatedAtEpochMillis = updatedAtEpochMillis,
        )

    private fun BackupPlan.toEntity(): ReadingPlanEntity =
        ReadingPlanEntity(
            id = ReadingPlanEntity.SINGLETON_ID,
            startEpochDay = startEpochDay,
            endEpochDay = endEpochDay,
            readingDaysMask = readingDaysMask,
            scheduleMode = scheduleMode,
            cyclePattern = cyclePattern,
            cycleAnchorEpochDay = cycleAnchorEpochDay,
            wordsPerMinute = wordsPerMinute,
            dailyWordLimit = dailyWordLimit,
            marginFraction = marginFraction,
            updatedAtEpochMillis = updatedAtEpochMillis,
        )

    private fun ReadingEventEntity.toBackupReadingEvent(): BackupReadingEvent =
        BackupReadingEvent(
            firstOrdinal = firstOrdinal,
            lastOrdinal = lastOrdinal,
            readEpochDay = readEpochDay,
            recordedAtEpochMillis = recordedAtEpochMillis,
            reverted = reverted,
        )

    private fun BackupReadingEvent.toEntity(): ReadingEventEntity =
        ReadingEventEntity(
            firstOrdinal = firstOrdinal,
            lastOrdinal = lastOrdinal,
            readEpochDay = readEpochDay,
            recordedAtEpochMillis = recordedAtEpochMillis,
            reverted = reverted,
        )
}
