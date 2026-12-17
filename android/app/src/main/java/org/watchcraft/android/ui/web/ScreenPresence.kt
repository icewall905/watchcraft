package org.watchcraft.android.ui.web

/**
 * How many web destinations currently show the one retained WebView.
 *
 * Every `Route.Web` draws the same page, and NavHost cross-fades between destinations, so switching from one web
 * tab to another composes the new screen (shown) before the old one leaves (hidden). A plain flag ended up false
 * while the page was on screen, `WebView.onPause()` ran, and the page froze mid-animation (B-120). Counting keeps
 * the page live until the last screen showing it has gone.
 */
internal class ScreenPresence {
    private var count = 0

    val visible: Boolean get() = count > 0

    fun shown() {
        count += 1
    }

    /** One screen left; returns whether another still shows the page. */
    fun hidden(): Boolean {
        if (count > 0) count -= 1
        return visible
    }
}
