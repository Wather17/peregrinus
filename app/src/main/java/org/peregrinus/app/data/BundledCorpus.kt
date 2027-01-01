package org.peregrinus.app.data

import android.content.Context
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Bundled BLIVRE N4 verse word-count corpus (no biblical text).
 *
 * Source: Bíblia Livre (BLIVRE) 2018.2.0, N4 (Nestle 1904), CC BY 3.0 Brasil.
 * All integrity checks are fail-closed: malformed assets or unexpected counts are rejected.
 */
object BundledCorpus {
    const val ASSET_NAME: String = "corpus.json"
    const val EXPECTED_SCHEMA_VERSION: Int = 1
    const val EXPECTED_BOOK_COUNT: Int = 66
    const val EXPECTED_CHAPTER_COUNT: Int = 1189
    const val EXPECTED_VERSE_COUNT: Int = 31102
    const val EXPECTED_TOTAL_WORDS: Long = 697247L
    const val EXPECTED_SHA256: String = "005c9562ce049df4ea067c23d32bb3f39cdba48d1f633164d94bbc2b5b87e7e1"

    const val ATTRIBUTION: String =
        "Dataset de contagens: Bíblia Livre (BLIVRE) © 2018 Diego Santos, Mario Sérgio e Marco Teles — CC BY 3.0 Brasil (https://creativecommons.org/licenses/by/3.0/br/). Obra derivada: contagens de palavras por versículo, sem texto bíblico."

    val BOOK_IDS: List<String> = listOf(
        "genesis", "exodus", "leviticus", "numbers", "deuteronomy", "joshua", "judges",
        "ruth", "1_samuel", "2_samuel", "1_kings", "2_kings", "1_chronicles",
        "2_chronicles", "ezra", "nehemiah", "esther", "job", "psalms", "proverbs",
        "ecclesiastes", "song_of_solomon", "isaiah", "jeremiah", "lamentations",
        "ezekiel", "daniel", "hosea", "joel", "amos", "obadiah", "jonah", "micah",
        "nahum", "habakkuk", "zephaniah", "haggai", "zechariah", "malachi", "matthew",
        "mark", "luke", "john", "acts", "romans", "1_corinthians", "2_corinthians",
        "galatians", "ephesians", "philippians", "colossians", "1_thessalonians",
        "2_thessalonians", "1_timothy", "2_timothy", "titus", "philemon", "hebrews",
        "james", "1_peter", "2_peter", "1_john", "2_john", "3_john", "jude", "revelation",
    )

    fun parse(json: String): List<CorpusVerseEntity> {
        val root = JSONObject(json)
        require(root.keys().asSequence().toSet() == setOf("schema_version", "books")) {
            "corpus root must contain only schema_version and books"
        }
        require(strictInt(root, "schema_version") == EXPECTED_SCHEMA_VERSION) {
            "unsupported corpus schema_version"
        }
        val books = root.getJSONArray("books")
        require(books.length() == EXPECTED_BOOK_COUNT) { "corpus must contain 66 books" }

        val entities = ArrayList<CorpusVerseEntity>(EXPECTED_VERSE_COUNT)
        var ordinal = 0
        var chapterCount = 0
        for (bookIndex in 0 until books.length()) {
            val book = books.getJSONObject(bookIndex)
            require(book.keys().asSequence().toSet() == setOf("book_id", "canonical_order", "chapters")) {
                "book must contain only book_id, canonical_order, and chapters"
            }
            val expectedOrder = bookIndex + 1
            require(strictInt(book, "canonical_order") == expectedOrder) {
                "canonical_order mismatch at book $expectedOrder"
            }
            val expectedBookId = BOOK_IDS[bookIndex]
            require(book.getString("book_id") == expectedBookId) {
                "book_id mismatch at canonical order $expectedOrder"
            }
            val chapters = book.getJSONArray("chapters")
            require(chapters.length() > 0) { "book $expectedBookId has no chapters" }
            for (chapterIndex in 0 until chapters.length()) {
                val chapterObj = chapters.getJSONObject(chapterIndex)
                require(chapterObj.keys().asSequence().toSet() == setOf("chapter", "verses")) {
                    "chapter must contain only chapter and verses"
                }
                val chapter = chapterIndex + 1
                require(strictInt(chapterObj, "chapter") == chapter) {
                    "chapter sequence mismatch in $expectedBookId"
                }
                val verses = chapterObj.getJSONArray("verses")
                require(verses.length() > 0) { "chapter $expectedBookId $chapter has no verses" }
                chapterCount++
                for (verseIndex in 0 until verses.length()) {
                    val verseObj = verses.getJSONObject(verseIndex)
                    require(verseObj.keys().asSequence().toSet() == setOf("verse", "word_count")) {
                        "verse must contain only verse and word_count"
                    }
                    val verse = verseIndex + 1
                    require(strictInt(verseObj, "verse") == verse) {
                        "verse sequence mismatch in $expectedBookId $chapter"
                    }
                    val wordCount = strictInt(verseObj, "word_count")
                    require(wordCount > 0) { "word_count must be positive" }
                    entities += CorpusVerseEntity(
                        ordinal = ordinal,
                        bookId = expectedBookId,
                        bookOrder = expectedOrder,
                        chapter = chapter,
                        verse = verse,
                        wordCount = wordCount,
                    )
                    ordinal++
                }
            }
        }
        require(chapterCount == EXPECTED_CHAPTER_COUNT) { "corpus must contain 1189 chapters" }
        require(entities.size == EXPECTED_VERSE_COUNT) { "corpus must contain 31102 verses" }
        return entities
    }

    fun canonicalFingerprint(entities: List<CorpusVerseEntity>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val builder = StringBuilder()
        for (entity in entities) {
            builder.setLength(0)
            builder.append(entity.ordinal).append('\t')
                .append(entity.bookId).append('\t')
                .append(entity.bookOrder).append('\t')
                .append(entity.chapter).append('\t')
                .append(entity.verse).append('\t')
                .append(entity.wordCount).append('\n')
            digest.update(builder.toString().toByteArray(Charsets.UTF_8))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun isVerified(entities: List<CorpusVerseEntity>): Boolean =
        entities.size == EXPECTED_VERSE_COUNT &&
            entities.sumOf { it.wordCount.toLong() } == EXPECTED_TOTAL_WORDS &&
            canonicalFingerprint(entities) == EXPECTED_SHA256

    /**
     * Imports the bundled corpus into Room if it is absent or different. Existing compatible
     * history is preserved by ReadingRepository.replaceCorpus; malformed assets fail closed.
     */
    suspend fun ensureImported(context: Context, repository: ReadingRepository) {
        withContext(Dispatchers.IO) {
            val existing = repository.getCorpusVerses()
            if (isVerified(existing)) return@withContext
            val json = context.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val entities = parse(json)
            require(isVerified(entities)) { "bundled corpus fingerprint mismatch" }
            repository.replaceCorpus(entities)
        }
    }

    private fun strictInt(obj: JSONObject, key: String): Int {
        val value = obj.get(key)
        require(value is Int) { "$key must be an integer" }
        return value
    }
}
