package org.peregrinus.app.data

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.peregrinus.app.feature.plan.PlanRepositoryBridge
import org.peregrinus.app.feature.progress.BlivreCorpusCompletenessVerifier
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BundledCorpusIntegrationTest {
    private lateinit var context: Context
    private lateinit var db: PeregrinusDatabase
    private lateinit var repository: ReadingRepository

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context, PeregrinusDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = ReadingRepository(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun assetContainsOnlyMetadataAndImportsCanonicalBlivreCorpus() = runBlocking {
        val raw = context.assets.open(BundledCorpus.ASSET_NAME)
            .bufferedReader(Charsets.UTF_8).use { it.readText() }
        assertFalse(raw.contains("\"text\""))
        assertFalse(raw.contains("ARA"))

        BundledCorpus.ensureImported(context, repository)
        val entities = repository.getCorpusVerses()

        assertEquals(66, entities.map { it.bookOrder }.distinct().size)
        assertEquals(66, entities.map { it.bookId }.distinct().size)
        assertEquals(1189, entities.map { it.bookOrder to it.chapter }.distinct().size)
        assertEquals(BundledCorpus.EXPECTED_VERSE_COUNT, entities.size)
        assertEquals(BundledCorpus.EXPECTED_TOTAL_WORDS, entities.sumOf { it.wordCount.toLong() })
        assertEquals(0, entities.first().ordinal)
        assertEquals("genesis", entities.first().bookId)
        assertEquals(1, entities.first().chapter)
        assertEquals(1, entities.first().verse)
        assertEquals(BundledCorpus.EXPECTED_VERSE_COUNT - 1, entities.last().ordinal)
        assertEquals("revelation", entities.last().bookId)
        assertEquals(22, entities.last().chapter)
        assertEquals(21, entities.last().verse)
        assertEquals(entities.indices.toList(), entities.map { it.ordinal })
        assertTrue(entities.zipWithNext().all { (a, b) -> a.bookOrder < b.bookOrder || a.chapter < b.chapter || a.verse < b.verse })

        assertTrue(BlivreCorpusCompletenessVerifier.isVerifiedComplete(entities))
        assertTrue(PlanRepositoryBridge.hasLoadedCorpus(repository, BlivreCorpusCompletenessVerifier))
        assertFalse(PlanRepositoryBridge.hasLoadedCorpus(repository))
    }

    @Test
    fun importIsIdempotentAndPreservesExistingReadingHistory() = runBlocking {
        BundledCorpus.ensureImported(context, repository)
        val eventId = repository.recordReading(0, 0, readEpochDay = 19_792L, recordedAtEpochMillis = 1_000L)
        BundledCorpus.ensureImported(context, repository)

        assertEquals(BundledCorpus.EXPECTED_VERSE_COUNT, repository.getCorpusVerses().size)
        assertEquals(1, repository.observeReadingEvents().first().size)
        assertEquals(eventId, repository.observeReadingEvents().first().single().id)
        assertEquals(listOf(CompletedRangeEntity(0, 0)), repository.getCompletedRanges())
    }

    @Test
    fun tamperedSyntheticOrMalformedCorpusFailsClosed() {
        val entities = BundledCorpus.parse(
            context.assets.open(BundledCorpus.ASSET_NAME)
                .bufferedReader(Charsets.UTF_8).use { it.readText() },
        )
        assertTrue(BlivreCorpusCompletenessVerifier.isVerifiedComplete(entities))

        val tampered = entities.toMutableList()
        tampered[0] = tampered[0].copy(wordCount = tampered[0].wordCount + 1)
        assertFalse(BlivreCorpusCompletenessVerifier.isVerifiedComplete(tampered))

        val synthetic = (1..66).map { order ->
            CorpusVerseEntity(order - 1, "synthetic_$order", order, 1, 1, 10)
        }
        assertFalse(BlivreCorpusCompletenessVerifier.isVerifiedComplete(synthetic))
        assertFalse(BlivreCorpusCompletenessVerifier.isVerifiedComplete(emptyList()))

        val malformed = """{"schema_version":1,"books":[{"book_id":"genesis","canonical_order":1,"chapters":[{"chapter":1,"verses":[{"verse":1,"word_count":1,"text":"forbidden"}]}]}]}"""
        try {
            BundledCorpus.parse(malformed)
            throw AssertionError("malformed corpus must be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected fail-closed parse error.
        }
    }
}
