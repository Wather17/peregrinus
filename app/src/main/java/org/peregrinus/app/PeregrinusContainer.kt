package org.peregrinus.app

import android.content.Context
import org.peregrinus.app.data.BundledCorpus
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore
import org.peregrinus.app.data.export.LocalBackupRepository
import org.peregrinus.app.feature.progress.BlivreCorpusCompletenessVerifier
import org.peregrinus.app.feature.progress.CorpusCompletenessVerifier

/**
 * Single process-wide holder for local persistence dependencies, shared by Today (#7),
 * Progress (#8), Plan (#6), and local backup (#9) so screens never create separate copies or databases.
 */
class PeregrinusContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val database: PeregrinusDatabase by lazy {
        PeregrinusDatabase.build(appContext)
    }

    val readingRepository: ReadingRepository by lazy {
        ReadingRepository(database)
    }

    val localBackupRepository: LocalBackupRepository by lazy {
        LocalBackupRepository(database)
    }

    val userPreferencesStore: UserPreferencesStore by lazy {
        UserPreferencesStore(appContext)
    }

    val corpusCompletenessVerifier: CorpusCompletenessVerifier =
        BlivreCorpusCompletenessVerifier

    suspend fun ensureBundledCorpusLoaded() {
        BundledCorpus.ensureImported(appContext, readingRepository)
    }

    companion object {
        @Volatile
        private var instance: PeregrinusContainer? = null

        fun getInstance(context: Context): PeregrinusContainer =
            instance ?: synchronized(this) {
                instance ?: PeregrinusContainer(context.applicationContext).also { instance = it }
            }
    }
}
