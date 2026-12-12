package org.watchcraft.android.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** An in-memory [DataStore] so settings behaviour is testable without a file or a device. */
internal class MemoryDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
    private val state = MutableStateFlow(initial)

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}

/** The old `connection` SharedPreferences as a plain map, so the migration runs on the JVM. */
internal class FakeLegacy(private val values: Map<String, Any>) : LegacyReader {
    override fun string(key: String): String? = values[key] as? String

    override fun boolean(key: String, fallback: Boolean): Boolean = values[key] as? Boolean ?: fallback
}
