package org.peregrinus.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PeregrinusDao {
    @Query("SELECT * FROM corpus_verses ORDER BY ordinal ASC")
    suspend fun getAllCorpusVerses(): List<CorpusVerseEntity>

    @Query("SELECT COUNT(*) FROM corpus_verses")
    suspend fun getCorpusVerseCount(): Int

    @Query("SELECT * FROM reading_plans WHERE id = :id LIMIT 1")
    fun observePlan(id: Int = ReadingPlanEntity.SINGLETON_ID): Flow<ReadingPlanEntity?>

    @Query("SELECT * FROM reading_plans WHERE id = :id LIMIT 1")
    suspend fun getPlan(id: Int = ReadingPlanEntity.SINGLETON_ID): ReadingPlanEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlan(plan: ReadingPlanEntity)

    @Query("DELETE FROM corpus_verses")
    suspend fun clearCorpus()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCorpusVerses(verses: List<CorpusVerseEntity>)

    @Transaction
    suspend fun replaceCorpus(verses: List<CorpusVerseEntity>) {
        clearCorpus()
        insertCorpusVerses(verses)
    }

    @Query("SELECT * FROM completed_ranges ORDER BY first_ordinal ASC")
    fun observeCompletedRanges(): Flow<List<CompletedRangeEntity>>

    @Query("SELECT * FROM completed_ranges ORDER BY first_ordinal ASC")
    suspend fun getCompletedRanges(): List<CompletedRangeEntity>

    @Query("SELECT COUNT(*) FROM completed_ranges")
    suspend fun getCompletedRangeCount(): Int

    @Query("DELETE FROM completed_ranges")
    suspend fun clearCompletedRanges()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCompletedRanges(ranges: List<CompletedRangeEntity>)

    @Transaction
    suspend fun replaceCompletedRanges(ranges: List<CompletedRangeEntity>) {
        clearCompletedRanges()
        if (ranges.isNotEmpty()) {
            insertCompletedRanges(ranges)
        }
    }

    @Query("SELECT * FROM reading_events ORDER BY read_epoch_day DESC, recorded_at_epoch_millis DESC, id DESC")
    fun observeReadingEvents(): Flow<List<ReadingEventEntity>>

    @Query("SELECT COUNT(*) FROM reading_events")
    suspend fun getReadingEventCount(): Int

    @Query("SELECT * FROM reading_events WHERE reverted = 0 ORDER BY read_epoch_day ASC, id ASC")
    suspend fun getActiveReadingEvents(): List<ReadingEventEntity>

    @Query("SELECT * FROM reading_events ORDER BY read_epoch_day ASC, recorded_at_epoch_millis ASC, id ASC")
    suspend fun getAllReadingEventsChronological(): List<ReadingEventEntity>

    @Query("SELECT * FROM reading_events WHERE reverted = 0 ORDER BY id DESC LIMIT 1")
    suspend fun getLatestActiveEvent(): ReadingEventEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReadingEvent(event: ReadingEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReadingEvents(events: List<ReadingEventEntity>)

    @Query("DELETE FROM reading_events")
    suspend fun clearReadingEvents()

    @Query("UPDATE reading_events SET reverted = 1 WHERE id = :eventId AND reverted = 0")
    suspend fun markEventReverted(eventId: Long): Int
}
