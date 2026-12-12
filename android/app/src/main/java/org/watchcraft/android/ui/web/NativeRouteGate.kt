package org.watchcraft.android.ui.web

/**
 * Whether a web path has a native screen, i.e. whether a link the page navigates to should leave the
 * WebView instead of loading in it.
 *
 * This is the seam N-07 (`ui/nav/WebRouteMapper.kt`) fills in: the mapper owns the path → route table, this
 * package only asks the question inside `shouldOverrideUrlLoading`. Until the mapper lands the default is
 * [WebOnly], which answers "no" for every path, so the screen behaves exactly like v0.1.29 — every
 * same-origin URL loads in the WebView.
 *
 * The gate is asked about the *path only* (`/watch/abc` from `https://hub/watch/abc?t=12`), because that is
 * what a route table is keyed on; the query string is not part of the question.
 */
fun interface NativeRouteGate {

    /** True when [path] (no query, no origin) has a native screen. */
    fun isNative(path: String): Boolean

    companion object {

        /**
         * The default: nothing is native, everything stays in the WebView. N-07 passes the real mapper.
         */
        val WebOnly: NativeRouteGate = NativeRouteGate { false }
    }
}
