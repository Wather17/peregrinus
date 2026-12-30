package org.peregrinus.app.data.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupJsonCodecTest {
    private fun syntheticRefs(): List<BackupCorpusReference> = listOf(
        BackupCorpusReference(ordinal = 0, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 1),
        BackupCorpusReference(ordinal = 1, bookId = "synthetic_a", bookOrder = 1, chapter = 1, verse = 2),
        BackupCorpusReference(ordinal = 2, bookId = "synthetic_a", bookOrder = 1, chapter = 2, verse = 1),
        BackupCorpusReference(ordinal = 3, bookId = "synthetic_b", bookOrder = 2, chapter = 1, verse = 1),
    )

    private val syntheticVerifier: (List<BackupCorpusReference>) -> Boolean = { it.isNotEmpty() }

    private fun weeklyPlan(): BackupPlan = BackupPlan(
        startEpochDay = 19_786L,
        endEpochDay = 20_088L,
        scheduleMode = BackupJsonCodec.SCHEDULE_MODE_WEEKLY,
        readingDaysMask = 0b0010101,
        cyclePattern = null,
        cycleAnchorEpochDay = null,
        wordsPerMinute = 200,
        dailyWordLimit = 3000L,
        marginFraction = 0.15,
        updatedAtEpochMillis = 1_000L,
    )

    private fun shift12x36Plan(): BackupPlan = BackupPlan(
        startEpochDay = 19_786L,
        endEpochDay = 20_088L,
        scheduleMode = BackupJsonCodec.SCHEDULE_MODE_CYCLIC,
        readingDaysMask = 0,
        cyclePattern = "10",
        cycleAnchorEpochDay = 19_786L,
        wordsPerMinute = 220,
        dailyWordLimit = 2500L,
        marginFraction = 0.0,
        updatedAtEpochMillis = 2_000L,
    )

    @Test
    fun roundTripsPlanOnlyWithoutCorpusAndEmptyBackup() {
        val empty = BackupPayload()
        val emptyJson = (BackupJsonCodec.encode(empty) as BackupResult.Success).value
        val decodedEmpty = (BackupJsonCodec.decode(emptyJson) as BackupResult.Success).value
        assertEquals(empty, decodedEmpty)
        assertTrue(BackupJsonCodec.validateForImport(decodedEmpty, emptyList()) is BackupResult.Success)

        val planOnly = BackupPayload(plan = weeklyPlan())
        val planJson = (BackupJsonCodec.encode(planOnly) as BackupResult.Success).value
        assertFalse(planJson.contains("word_count"))
        assertFalse(planJson.contains("text"))
        val decodedPlan = (BackupJsonCodec.decode(planJson) as BackupResult.Success).value
        assertEquals(planOnly, decodedPlan)
        assertNull(decodedPlan.corpusFingerprint)
        // Allowed without corpus because there is no history or progress.
        assertTrue(BackupJsonCodec.validateForImport(decodedPlan, emptyList()) is BackupResult.Success)
    }

    @Test
    fun roundTrips12x36PlanWithEventsDuplicatesRevertedAndFingerprint() {
        val fp = (CorpusReferenceFingerprint.compute(syntheticRefs()) as BackupResult.Success).value
        assertEquals(64, fp.length)
        // Deterministic across repeated runs.
        assertEquals(fp, (CorpusReferenceFingerprint.compute(syntheticRefs()) as BackupResult.Success).value)

        val payload = BackupPayload(
            corpusFingerprint = fp,
            plan = shift12x36Plan(),
            readingEvents = listOf(
                BackupReadingEvent(0, 1, readEpochDay = 19_786L, recordedAtEpochMillis = 100L, reverted = false),
                // Duplicate active event allowed as long as completed_ranges matches normalized union.
                BackupReadingEvent(1, 1, readEpochDay = 19_787L, recordedAtEpochMillis = 200L, reverted = false),
                BackupReadingEvent(2, 3, readEpochDay = 19_785L, recordedAtEpochMillis = 300L, reverted = true),
            ),
            completedRanges = listOf(BackupOrdinalRange(0, 1)),
        )

        val json = (BackupJsonCodec.encode(payload) as BackupResult.Success).value
        assertFalse(json.contains("word_count"))
        assertFalse(json.contains("text"))

        val decoded = (BackupJsonCodec.decode(json) as BackupResult.Success).value
        assertEquals(payload, decoded)

        // Default production check MUST fail closed (CORPUS_UNVERIFIED) until #20/#3.
        val defaultCheck = BackupJsonCodec.validateForImport(decoded, syntheticRefs()) as BackupResult.Failure
        assertEquals(BackupErrorCode.CORPUS_UNVERIFIED, defaultCheck.code)

        // Explicit synthetic verifier succeeds when fingerprint matches.
        val imported = BackupJsonCodec.validateForImport(
            payload = decoded,
            targetCorpus = syntheticRefs(),
            isCorpusVerifiedComplete = syntheticVerifier,
        )
        assertTrue(imported is BackupResult.Success)
    }

    @Test
    fun rejectsOversizedPayloadBeforeParsing() {
        val oversized = " ".repeat(BackupJsonCodec.MAX_BACKUP_BYTES + 1)
        val result = BackupJsonCodec.decode(oversized) as BackupResult.Failure
        assertEquals(BackupErrorCode.PAYLOAD_TOO_LARGE, result.code)
    }

    @Test
    fun rejectsFutureAndInvalidSchemaVersions() {
        val future = """{"schema_version":2,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.FUTURE_VERSION, (BackupJsonCodec.decode(future) as BackupResult.Failure).code)

        val zero = """{"schema_version":0,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.UNSUPPORTED_VERSION, (BackupJsonCodec.decode(zero) as BackupResult.Failure).code)

        val stringVersion = """{"schema_version":"1","corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.INVALID_TYPE, (BackupJsonCodec.decode(stringVersion) as BackupResult.Failure).code)
    }

    @Test
    fun rejectsUnknownFieldsDuplicateKeysAndWrongTypes() {
        val unknownRoot = """{"schema_version":1,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[],"text":"forbidden"}"""
        assertEquals(BackupErrorCode.UNKNOWN_FIELD, (BackupJsonCodec.decode(unknownRoot) as BackupResult.Failure).code)

        val unknownWordCount = """{"schema_version":1,"corpus_fingerprint":null,"plan":null,"reading_events":[{"first_ordinal":0,"last_ordinal":0,"read_epoch_day":1,"recorded_at_epoch_millis":1,"reverted":false,"word_count":42}],"completed_ranges":[{"first_ordinal":0,"last_ordinal":0}]}"""
        assertEquals(BackupErrorCode.UNKNOWN_FIELD, (BackupJsonCodec.decode(unknownWordCount) as BackupResult.Failure).code)

        val duplicateKey = """{"schema_version":1,"schema_version":1,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.DUPLICATE_KEY, (BackupJsonCodec.decode(duplicateKey) as BackupResult.Failure).code)

        val boolAsInt = """{"schema_version":true,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.INVALID_TYPE, (BackupJsonCodec.decode(boolAsInt) as BackupResult.Failure).code)

        val floatAsInt = """{"schema_version":1.0,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]}"""
        assertEquals(BackupErrorCode.INVALID_TYPE, (BackupJsonCodec.decode(floatAsInt) as BackupResult.Failure).code)

        val trailingGarbage = """{"schema_version":1,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[]} trailing"""
        assertEquals(BackupErrorCode.INVALID_SYNTAX, (BackupJsonCodec.decode(trailingGarbage) as BackupResult.Failure).code)

        val trailingComma = """{"schema_version":1,"corpus_fingerprint":null,"plan":null,"reading_events":[],"completed_ranges":[],}"""
        assertEquals(BackupErrorCode.INVALID_SYNTAX, (BackupJsonCodec.decode(trailingComma) as BackupResult.Failure).code)

        val deep = "[".repeat(BackupJsonCodec.MAX_NESTING_DEPTH + 2) + "]".repeat(BackupJsonCodec.MAX_NESTING_DEPTH + 2)
        assertEquals(BackupErrorCode.INVALID_SYNTAX, (BackupJsonCodec.decode(deep) as BackupResult.Failure).code)
    }

    @Test
    fun rejectsIncoherentRangesAndMissingFingerprintForHistory() {
        val fp = (CorpusReferenceFingerprint.compute(syntheticRefs()) as BackupResult.Success).value

        val missingFp = BackupPayload(
            corpusFingerprint = null,
            readingEvents = listOf(BackupReadingEvent(0, 0, 10L, 10L, reverted = false)),
            completedRanges = listOf(BackupOrdinalRange(0, 0)),
        )
        assertEquals(BackupErrorCode.CORPUS_REQUIRED, (BackupJsonCodec.encode(missingFp) as BackupResult.Failure).code)

        val incoherent = BackupPayload(
            corpusFingerprint = fp,
            readingEvents = listOf(BackupReadingEvent(0, 1, 10L, 10L, reverted = false)),
            completedRanges = listOf(BackupOrdinalRange(0, 0)), // missing ordinal 1!
        )
        assertEquals(BackupErrorCode.INCOHERENT_RANGES, (BackupJsonCodec.encode(incoherent) as BackupResult.Failure).code)

        val unmergedAdjacent = BackupPayload(
            corpusFingerprint = fp,
            readingEvents = listOf(
                BackupReadingEvent(0, 0, 10L, 10L, reverted = false),
                BackupReadingEvent(1, 1, 10L, 11L, reverted = false),
            ),
            completedRanges = listOf(BackupOrdinalRange(0, 0), BackupOrdinalRange(1, 1)),
        )
        assertEquals(BackupErrorCode.INCOHERENT_RANGES, (BackupJsonCodec.encode(unmergedAdjacent) as BackupResult.Failure).code)
    }

    @Test
    fun rejectsFingerprintMismatchMissingCorpusAndOutOfBoundsImport() {
        val fp = (CorpusReferenceFingerprint.compute(syntheticRefs()) as BackupResult.Success).value
        val payload = BackupPayload(
            corpusFingerprint = fp,
            readingEvents = listOf(BackupReadingEvent(0, 1, 10L, 10L, reverted = false)),
            completedRanges = listOf(BackupOrdinalRange(0, 1)),
        )

        val noCorpus = BackupJsonCodec.validateForImport(
            payload,
            emptyList(),
            isCorpusVerifiedComplete = syntheticVerifier,
        ) as BackupResult.Failure
        assertEquals(BackupErrorCode.CORPUS_REQUIRED, noCorpus.code)

        val shiftedRefs = syntheticRefs().mapIndexed { index, ref ->
            if (index == 3) ref.copy(chapter = 2, verse = 1) else ref
        }
        val mismatch = BackupJsonCodec.validateForImport(
            payload,
            shiftedRefs,
            isCorpusVerifiedComplete = syntheticVerifier,
        ) as BackupResult.Failure
        assertEquals(BackupErrorCode.FINGERPRINT_MISMATCH, mismatch.code)

        val badRefs = listOf(
            BackupCorpusReference(0, "synthetic_a", 1, 1, 2),
            BackupCorpusReference(1, "synthetic_a", 1, 1, 1),
        )
        assertTrue(CorpusReferenceFingerprint.compute(badRefs) is BackupResult.Failure)

        val nonBijective = listOf(
            BackupCorpusReference(0, "synthetic_a", 1, 1, 1),
            BackupCorpusReference(1, "synthetic_b", 1, 1, 2),
        )
        assertTrue(CorpusReferenceFingerprint.compute(nonBijective) is BackupResult.Failure)
    }

    @Test
    fun rejectsInvalidPlanValues() {
        val badDates = BackupPayload(plan = weeklyPlan().copy(endEpochDay = 19_000L))
        assertEquals(BackupErrorCode.INVALID_VALUE, (BackupJsonCodec.encode(badDates) as BackupResult.Failure).code)

        val weeklyWithCyclic = BackupPayload(plan = weeklyPlan().copy(cyclePattern = "10"))
        assertEquals(BackupErrorCode.INVALID_VALUE, (BackupJsonCodec.encode(weeklyWithCyclic) as BackupResult.Failure).code)

        val badMargin = BackupPayload(plan = weeklyPlan().copy(marginFraction = 0.95))
        assertEquals(BackupErrorCode.INVALID_VALUE, (BackupJsonCodec.encode(badMargin) as BackupResult.Failure).code)

        val badCyclic = BackupPayload(plan = shift12x36Plan().copy(cyclePattern = "000"))
        assertEquals(BackupErrorCode.INVALID_VALUE, (BackupJsonCodec.encode(badCyclic) as BackupResult.Failure).code)
    }
}
