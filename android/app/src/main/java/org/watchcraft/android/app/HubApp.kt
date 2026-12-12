package org.watchcraft.android.app

import android.app.Application

/**
 * The application named in `AndroidManifest.xml`. It exists for one reason: to own the single
 * [AppContainer] before any Activity needs settings or the device class, and to start the one-time
 * import of the WebView shell's saved server off the main thread.
 */
class HubApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
