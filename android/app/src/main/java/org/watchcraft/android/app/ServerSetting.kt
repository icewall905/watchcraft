package org.watchcraft.android.app

import org.watchcraft.android.ServerAddress

/**
 * The saved server address after the shell's own two rules, and what that means for the stored value.
 *
 * `MainActivity.java:126-131` is the original:
 *
 * ```java
 * server = ServerAddress.migrate(ServerAddress.normalize(saved, prefs.getBoolean("http", false)));
 * if (!server.equals(saved)) prefs.edit().putString("server", server).apply();
 * ```
 *
 * — normalise, then follow the household's move from `wc.tdgs.org` to `hub.tdgs.org`, then write the result
 * back so the next launch starts from the canonical address. The Java did the write against its own
 * `connection` preferences; the Kotlin side had the first two steps (`ui/nav`'s `canonicalServer`) and no write
 * at all, so an install saved as `wc.tdgs.org` was migrated in memory on every launch and never settled.
 * `AppContainer` performs the write through `SettingsStore.setServer`.
 *
 * @property origin the canonical origin the app may use (`https://hub.tdgs.org`), or `null` when the saved
 *   value is not a usable address — empty, unparsable, or `http://` without the unencrypted-connection option.
 *   A `null` origin is what sends the viewer to the setup screen; it is never a reason to throw.
 * @property stored the value to write back to the settings, or `null` when the stored value is already
 *   canonical. Only a real difference is written, so this is not a DataStore write on every launch.
 */
data class ServerSetting(val origin: String?, val stored: String?) {
    companion object {
        /** No server saved, or one that cannot be used as it stands. */
        val None = ServerSetting(origin = null, stored = null)
    }
}

/**
 * [server] advanced through `ServerAddress.normalize` and `ServerAddress.migrate`, as
 * [`ServerSetting`] describes. Pure, so the rule is tested without Android (`AppWiringTest`).
 */
fun serverSettingOf(server: String, httpAllowed: Boolean): ServerSetting {
    if (server.isBlank()) return ServerSetting.None
    val canonical = runCatching {
        ServerAddress.migrate(ServerAddress.normalize(server, httpAllowed))
    }.getOrNull() ?: return ServerSetting.None
    return ServerSetting(origin = canonical, stored = canonical.takeIf { it != server })
}
