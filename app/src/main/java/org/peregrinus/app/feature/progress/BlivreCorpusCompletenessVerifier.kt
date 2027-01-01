package org.peregrinus.app.feature.progress

import org.peregrinus.app.data.BundledCorpus
import org.peregrinus.app.data.CorpusVerseEntity

/**
 * Verifies that the stored corpus exactly matches the bundled, attributed BLIVRE N4
 * word-count dataset (schema, canonical coverage, and word counts via SHA-256 fingerprint).
 */
object BlivreCorpusCompletenessVerifier : CorpusCompletenessVerifier {
    override fun isVerifiedComplete(corpus: List<CorpusVerseEntity>): Boolean =
        BundledCorpus.isVerified(corpus)
}
