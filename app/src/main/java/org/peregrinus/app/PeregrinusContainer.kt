package org.peregrinus.app

import android.content.Context
import org.peregrinus.app.data.PeregrinusDatabase
import org.peregrinus.app.data.ReadingRepository
import org.peregrinus.app.data.UserPreferencesStore

/**
 * Single process-wide holder for local persistence dependencies, shared by Plan (#6)
 * and future Today (#7) and Progress (#8) screens so screens never create separate copies.
 */
class PeregrinusContainer private constructor(context: Context) {
    private val appContext = context.applicationContext

    val database: PeregrinusDatabase by lazy {
        PeregrinusDatabase.build(appContext)
    }

    val readingRepository: ReadingRepository by lazy {
        ReadingRepository(database)
    }

    val userPreferencesStore: UserPreferencesStore by lazy {
        UserPreferencesStore(appContext)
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
