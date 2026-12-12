package org.watchcraft.android.app

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The one settings file. A `Context` property, so repeated container creation reuses one DataStore. */
internal val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * The app's hand-rolled dependency container — no Hilt, no service locator, one instance owned by
 * `HubApp` and reached as `HubApp.container`.
 *
 * It holds only what the whole process shares: the settings store, the detected device class and a
 * scope that outlives an Activity. Nothing here touches the network; N-05 adds the OkHttp client and
 * the repositories to this class, built from [context], [settings], [deviceClass] and [appScope].
 *
 * Constructing the container does no disk work: DataStore opens its file on the first read inside
 * [appScope], and the legacy preferences are opened inside [settingsReady].
 */
class AppContainer(context: Context) {
    /** Application context: a container must never hold an Activity. */
    val context: Context = context.applicationContext

    /** Lives as long as the process: cache warmers, migrations, progress beacons. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val deviceClass: DeviceClass = detectDeviceClass(context)

    val settings = SettingsStore(context.settingsDataStore)

    /**
     * The one-time import of the WebView shell's `connection` preferences. Readers collect
     * [SettingsStore.settings], which emits the imported values as soon as this finishes, so nobody
     * has to block on it. Both the prefs file and the DataStore write happen on [appScope].
     */
    val settingsReady: Job = appScope.launch {
        val legacy = context.getSharedPreferences(Legacy.FILE, Context.MODE_PRIVATE)
        settings.importLegacy(SharedPreferencesReader(legacy))
    }

    // N-05 adds the OkHttp client and the `data` repositories here, built from context, settings,
    // deviceClass and appScope. N-06 owns this file, so the wiring has to be a later ticket's line.
}
