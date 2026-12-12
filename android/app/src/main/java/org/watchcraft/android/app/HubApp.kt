package org.watchcraft.android.app

import android.app.Application

/**
 * The application named in `AndroidManifest.xml`. It owns the single [AppContainer] before any Activity needs
 * settings, the network or the device class: the container starts the one-time import of the WebView shell's
 * saved server off the main thread, keeps the one HTTP stack in line with the settings, and builds the
 * repositories over it.
 *
 * The image loader is registered here rather than in an Activity because Coil's singleton must exist before the
 * first `AsyncImage` composes, and because it outlives any one Activity: `ui/common`'s cards draw thumbnails
 * through it, over the shared OkHttp client, so a card's image carries the same session cookies as an API call.
 * It is reached through the container (`container.installImageLoader()`), so `AppNetwork` is not named outside
 * `app/` apart from the screens that read the live client.
 */
class HubApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.installImageLoader()
    }
}
