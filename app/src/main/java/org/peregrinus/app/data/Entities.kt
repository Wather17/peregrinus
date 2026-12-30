package org.peregrinus.app.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Static verse word-count metadata imported from a validated corpus dataset.
 * Never stores biblical text.
 */
@Entity(
    tableName = "corpus_verses",
    indices = [
        Index(value = ["book_id", "chapter", "verse"], unique = true),
        Index(value = ["book_order", "chapter", "verse"], unique = true),
    ],
)
data class CorpusVerseEntity(
    @PrimaryKey
    val ordinal: Int,
    @ColumnInfo(name = "book_id")
    val bookId: String,
    @ColumnInfo(name = "book_order")
    val bookOrder: Int,
    val chapter: Int,
    val verse: Int,
    @ColumnInfo(name = "word_count")
    val wordCount: Int,
)

/**
 * Active reading plan configuration (singleton row id = 1).
 * Dates are stored as UTC epoch days to avoid java.time API 26 requirements on minSdk 23.
 */
@Entity(tableName = "reading_plans")
data class ReadingPlanEntity(
    @PrimaryKey
    val id: Int = SINGLETON_ID,
    @ColumnInfo(name = "start_epoch_day")
    val startEpochDay: Long,
    @ColumnInfo(name = "end_epoch_day")
    val endEpochDay: Long,
    @ColumnInfo(name = "reading_days_mask")
    val readingDaysMask: Int,
    @ColumnInfo(name = "schedule_mode")
    val scheduleMode: String = SCHEDULE_MODE_WEEKLY,
    @ColumnInfo(name = "cycle_pattern")
    val cyclePattern: String? = null,
    @ColumnInfo(name = "cycle_anchor_epoch_day")
    val cycleAnchorEpochDay: Long? = null,
    @ColumnInfo(name = "words_per_minute")
    val wordsPerMinute: Int,
    @ColumnInfo(name = "daily_word_limit")
    val dailyWordLimit: Long,
    @ColumnInfo(name = "margin_fraction")
    val marginFraction: Double = 0.0,
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long,
) {
    companion object {
        const val SINGLETON_ID: Int = 1
        const val SCHEDULE_MODE_WEEKLY: String = "WEEKLY"
        const val SCHEDULE_MODE_CYCLIC: String = "CYCLIC"
    }
}

/**
 * Normalized, non-overlapping, non-adjacent inclusive range of completed verse ordinals.
 */
@Entity(tableName = "completed_ranges")
data class CompletedRangeEntity(
    @PrimaryKey
    @ColumnInfo(name = "first_ordinal")
    val firstOrdinal: Int,
    @ColumnInfo(name = "last_ordinal")
    val lastOrdinal: Int,
)

/**
 * Minimal event log for retroactive recording and lossless undo.
 * Active completed ranges are deterministically derived from non-reverted events.
 */
@Entity(
    tableName = "reading_events",
    indices = [
        Index(value = ["read_epoch_day"]),
        Index(value = ["reverted"]),
    ],
)
data class ReadingEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    @ColumnInfo(name = "first_ordinal")
    val firstOrdinal: Int,
    @ColumnInfo(name = "last_ordinal")
    val lastOrdinal: Int,
    @ColumnInfo(name = "read_epoch_day")
    val readEpochDay: Long,
    @ColumnInfo(name = "recorded_at_epoch_millis")
    val recordedAtEpochMillis: Long,
    val reverted: Boolean = false,
)
