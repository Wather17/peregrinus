package org.peregrinus.app.data.export

import java.security.MessageDigest

/**
 * Minimal canonical verse reference used exclusively for corpus fingerprint calculation.
 * Intentionally excludes biblical text and word counts.
 */
data class BackupCorpusReference(
    val ordinal: Int,
    val bookId: String,
    val bookOrder: Int,
    val chapter: Int,
    val verse: Int,
)

/**
 * Plan configuration snapshot persisted in backup schema v1 (no PII, no corpus text).
 */
data class BackupPlan(
    val startEpochDay: Long,
    val endEpochDay: Long,
    val scheduleMode: String,
    val readingDaysMask: Int,
    val cyclePattern: String?,
    val cycleAnchorEpochDay: Long?,
    val wordsPerMinute: Int,
    val dailyWordLimit: Long,
    val marginFraction: Double,
    val updatedAtEpochMillis: Long,
)

data class BackupReadingEvent(
    val firstOrdinal: Int,
    val lastOrdinal: Int,
    val readEpochDay: Long,
    val recordedAtEpochMillis: Long,
    val reverted: Boolean,
)

data class BackupOrdinalRange(
    val firstOrdinal: Int,
    val lastOrdinal: Int,
)

/**
 * Versioned local backup payload (schema_version = 1).
 * Contains only plan settings, reading events, normalized completed ranges, and
 * an optional SHA-256 fingerprint of canonical corpus references.
 */
data class BackupPayload(
    val schemaVersion: Int = BackupJsonCodec.SCHEMA_VERSION,
    val corpusFingerprint: String? = null,
    val plan: BackupPlan? = null,
    val readingEvents: List<BackupReadingEvent> = emptyList(),
    val completedRanges: List<BackupOrdinalRange> = emptyList(),
) {
    val hasProgressOrHistory: Boolean
        get() = readingEvents.isNotEmpty() || completedRanges.isNotEmpty()
}

data class BackupImportSummary(
    val planUpdated: Boolean,
    val importedEvents: Int,
    val activeEvents: Int,
    val revertedEvents: Int,
    val normalizedRangeCount: Int,
    val historyPreserved: Boolean,
)

enum class BackupErrorCode {
    PAYLOAD_TOO_LARGE,
    INVALID_SYNTAX,
    DUPLICATE_KEY,
    UNKNOWN_FIELD,
    MISSING_FIELD,
    INVALID_TYPE,
    UNSUPPORTED_VERSION,
    FUTURE_VERSION,
    INVALID_VALUE,
    INCOHERENT_RANGES,
    CORPUS_REQUIRED,
    CORPUS_UNVERIFIED,
    FINGERPRINT_MISMATCH,
    RANGE_OUT_OF_BOUNDS,
    OVERWRITE_CONFIRMATION_REQUIRED,
    STORAGE_ERROR,
}

sealed interface BackupResult<out T> {
    data class Success<T>(val value: T) : BackupResult<T>
    data class Failure(val code: BackupErrorCode, val message: String) : BackupResult<Nothing>
}

/**
 * Computes a deterministic SHA-256 fingerprint over canonical ordinal references only.
 * Word counts and biblical text are never included, so safe word-count corrections
 * against identical references preserve backup compatibility.
 */
object CorpusReferenceFingerprint {
    private const val DOMAIN_PREFIX: String = "peregrinus-corpus-refs-v1\n"
    private val BOOK_ID_REGEX = Regex("^[a-z][a-z0-9_]*$")
    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")

    fun isValidFingerprint(value: String): Boolean = HEX_64_REGEX.matches(value)

    fun compute(references: List<BackupCorpusReference>): BackupResult<String> {
        if (references.isEmpty()) {
            return BackupResult.Failure(
                BackupErrorCode.CORPUS_REQUIRED,
                "Corpus de referência vazio.",
            )
        }

        val bookIdByOrder = mutableMapOf<Int, String>()
        val bookOrderById = mutableMapOf<String, Int>()
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(DOMAIN_PREFIX.toByteArray(Charsets.UTF_8))

        for ((index, ref) in references.withIndex()) {
            if (ref.ordinal != index) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Ordinais do corpus devem ser contíguos a partir de 0.",
                )
            }
            if (!BOOK_ID_REGEX.matches(ref.bookId)) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "bookId inválido para fingerprint: '${ref.bookId}'.",
                )
            }
            if (ref.bookOrder !in 1..66 || ref.chapter <= 0 || ref.verse <= 0) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "Referência canônica fora dos limites no ordinal $index.",
                )
            }
            val existingId = bookIdByOrder[ref.bookOrder]
            if (existingId == null) {
                bookIdByOrder[ref.bookOrder] = ref.bookId
            } else if (existingId != ref.bookId) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "bookOrder ${ref.bookOrder} mapeado para múltiplos bookIds.",
                )
            }
            val existingOrder = bookOrderById[ref.bookId]
            if (existingOrder == null) {
                bookOrderById[ref.bookId] = ref.bookOrder
            } else if (existingOrder != ref.bookOrder) {
                return BackupResult.Failure(
                    BackupErrorCode.INVALID_VALUE,
                    "bookId '${ref.bookId}' mapeado para múltiplos bookOrders.",
                )
            }
            if (index > 0) {
                val prev = references[index - 1]
                val strictlyAfter = ref.bookOrder > prev.bookOrder ||
                    (ref.bookOrder == prev.bookOrder &&
                        (ref.chapter > prev.chapter ||
                            (ref.chapter == prev.chapter && ref.verse > prev.verse)))
                if (!strictlyAfter) {
                    return BackupResult.Failure(
                        BackupErrorCode.INVALID_VALUE,
                        "Referências do corpus fora da ordem canônica estrita.",
                    )
                }
            }
            val line = "${ref.ordinal}\t${ref.bookId}\t${ref.bookOrder}\t${ref.chapter}\t${ref.verse}\n"
            digest.update(line.toByteArray(Charsets.UTF_8))
        }

        val bytes = digest.digest()
        val hex = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            hex.append(HEX_CHARS[v ushr 4])
            hex.append(HEX_CHARS[v and 0x0F])
        }
        return BackupResult.Success(hex.toString())
    }

    private const val HEX_CHARS: String = "0123456789abcdef"
}
