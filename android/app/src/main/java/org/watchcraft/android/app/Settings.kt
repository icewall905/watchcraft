package org.watchcraft.android.app

import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/** How many bottom-bar buttons the app can be told to draw; the Java shell stored the same four. */
const val NAV_SLOT_COUNT = 4

/**
 * Everything this device remembers between launches, held in one DataStore file instead of the loose
 * `SharedPreferences` the WebView shell wrote.
 *
 * The defaults are the shell's defaults: no server yet, no profile, native screens on (so a fresh
 * install gets the new UI), The Screen as the start page, and four unset nav slots that the navigation
 * layer fills from `Navigation.DEFAULTS`.
 */
data class Settings(
    val server: String = "",
    val httpAllowed: Boolean = false,
    val activeProfileId: Long? = null,
    val nativeScreens: Boolean = true,
    val landing: String = "/",
    val navSlots: List<String?> = List(NAV_SLOT_COUNT) { null },
    /** The viewer's override of device detection; [DeviceMode.AUTO] until the System sheet changes it. */
    val deviceMode: DeviceMode = DeviceMode.AUTO,
)

/**
 * Key names. The server, http, landing and nav-slot names repeat the old `connection` preferences on
 * purpose: the same words describe the same values, and a reviewer comparing the two layers sees one
 * mapping instead of a rename.
 */
private object Keys {
    val server = stringPreferencesKey("server")
    val http = booleanPreferencesKey("http")
    val activeProfileId = longPreferencesKey("active_profile_id")
    val nativeScreens = booleanPreferencesKey("native_screens")
    val landing = stringPreferencesKey("landing")
    val deviceMode = stringPreferencesKey("device_mode")

    fun slot(index: Int) = stringPreferencesKey("navigation_slot_$index")

    /** Marker for the one-time import, so a second launch cannot resurrect an abandoned server. */
    val legacyImported = booleanPreferencesKey("legacy_imported")
}

/**
 * The `connection` `SharedPreferences` file the WebView shell wrote: the keys below are its `getString`/
 * `getBoolean` names, imported once for a device updating from v0.1.29. Nothing here writes the file, and the
 * only writer left is `InstallResultReceiver`'s declined-version branch — which is where the name lives now
 * that the WebView activity is gone.
 */
internal object Legacy {
    /** `InstallResultReceiver.PREFS`: the file name, which this side borrows rather than repeating. */
    const val FILE = org.watchcraft.android.InstallResultReceiver.PREFS
    const val SERVER = "server"
    const val HTTP = "http"
    const val LANDING = "landing"
    const val FOUR_SLOTS = "navigation_four_slots"

    fun slot(index: Int) = "navigation_slot_$index"
}

/** Reads the old preferences through a seam, so the migration runs in a JVM test without Android. */
interface LegacyReader {
    fun string(key: String): String?
    fun boolean(key: String, fallback: Boolean): Boolean
}

/** [LegacyReader] over the real file. */
class SharedPreferencesReader(private val prefs: SharedPreferences) : LegacyReader {
    override fun string(key: String): String? = prefs.getString(key, null)
    override fun boolean(key: String, fallback: Boolean): Boolean = prefs.getBoolean(key, fallback)
}

/**
 * Reads and writes [Settings]. Every call suspends onto DataStore's own IO dispatcher, so no caller
 * touches the disk on the main thread.
 */
class SettingsStore(private val dataStore: DataStore<Preferences>) {
    /**
     * Current settings. A file that cannot be read (or was written by a newer build) falls back to the
     * defaults instead of killing the caller; DataStore keeps any pending write and retries it.
     */
    val settings: Flow<Settings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { stored -> stored.toSettings() }
        .distinctUntilChanged()

    suspend fun current(): Settings = settings.first()

    suspend fun setServer(server: String) {
        dataStore.edit { stored -> stored[Keys.server] = server }
    }

    suspend fun setHttpAllowed(allowed: Boolean) {
        dataStore.edit { stored -> stored[Keys.http] = allowed }
    }

    /** `null` means "no profile chosen yet": the header and the picker then leave the choice to the server. */
    suspend fun setActiveProfile(profileId: Long?) {
        dataStore.edit { stored ->
            if (profileId == null) stored.remove(Keys.activeProfileId) else stored[Keys.activeProfileId] = profileId
        }
    }

    /** The kill switch: off means the WebView shell exactly as 0.1.29 behaved. */
    suspend fun setNativeScreens(enabled: Boolean) {
        dataStore.edit { stored -> stored[Keys.nativeScreens] = enabled }
    }

    suspend fun setLanding(path: String) {
        dataStore.edit { stored -> stored[Keys.landing] = path }
    }

    suspend fun setDeviceMode(mode: DeviceMode) {
        dataStore.edit { stored -> stored[Keys.deviceMode] = mode.name }
    }

    suspend fun setNavSlots(slots: List<String?>) {
        dataStore.edit { stored ->
            for (index in 0 until NAV_SLOT_COUNT) {
                val path = slots.getOrNull(index)
                if (path == null) stored.remove(Keys.slot(index)) else stored[Keys.slot(index)] = path
            }
        }
    }

    /**
     * Imports the WebView shell's `connection` preferences once per install. Returns true when this call
     * ran the import, false when it had already run.
     */
    suspend fun importLegacy(legacy: LegacyReader): Boolean {
        var ran = false
        dataStore.edit { stored -> ran = stored.importLegacy(legacy) }
        return ran
    }
}

private fun Preferences.toSettings(): Settings = Settings(
    server = this[Keys.server] ?: "",
    httpAllowed = this[Keys.http] ?: false,
    activeProfileId = this[Keys.activeProfileId],
    nativeScreens = this[Keys.nativeScreens] ?: true,
    landing = this[Keys.landing] ?: "/",
    navSlots = List(NAV_SLOT_COUNT) { index -> this[Keys.slot(index)] },
    deviceMode = DeviceMode.parse(this[Keys.deviceMode]),
)

/**
 * Copies the shell's values in, first write wins: a value the new UI already stored is never replaced,
 * so a user who opens Settings on the new build and then relaunches cannot be thrown back to the old
 * server. Every migration is one `edit`, so the file is swapped atomically.
 *
 * `navigation_four_slots` describes the old layout rather than a setting. Releases before it fixed The
 * Screen into button 1 and stored only the three middle choices (`MainActivity.shortcutPaths`), so those
 * installs are shifted by one here and both layouts end up as four slots. An install that never touched
 * its buttons stored nothing and keeps all four unset — the same buttons either way, once the navigation
 * layer applies `Navigation.restore`, but this way nothing is invented for a fresh install. Which paths
 * are legal is still `Navigation.restore`'s decision; this only moves strings.
 */
private fun MutablePreferences.importLegacy(legacy: LegacyReader): Boolean {
    if (this[Keys.legacyImported] == true) return false
    val fourSlots = legacy.boolean(Legacy.FOUR_SLOTS, false)
    val storedSlots: List<String?> = if (fourSlots) {
        List(NAV_SLOT_COUNT) { index -> legacy.string(Legacy.slot(index)) }
    } else {
        List(NAV_SLOT_COUNT - 1) { index -> legacy.string(Legacy.slot(index)) }
    }
    val slots: List<String?> = when {
        fourSlots -> storedSlots
        storedSlots.any { path -> path != null } -> listOf<String?>("/") + storedSlots
        else -> List(NAV_SLOT_COUNT) { null }
    }
    legacy.string(Legacy.SERVER)?.takeIf { it.isNotBlank() }?.let { saved ->
        if (this[Keys.server] == null) this[Keys.server] = saved
    }
    if (legacy.boolean(Legacy.HTTP, false) && this[Keys.http] == null) this[Keys.http] = true
    legacy.string(Legacy.LANDING)?.takeIf { it.isNotBlank() }?.let { path ->
        if (this[Keys.landing] == null) this[Keys.landing] = path
    }
    slots.forEachIndexed { index, path ->
        if (path != null && this[Keys.slot(index)] == null) this[Keys.slot(index)] = path
    }
    this[Keys.legacyImported] = true
    return true
}
