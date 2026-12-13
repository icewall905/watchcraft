package org.watchcraft.android.data

import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Where the page keeps the profile it is showing, for the mode where no cookie says it.
 *
 * In accounts mode the choice is a cookie: `wc_profile_<account public id>`, which the page writes on a profile
 * switch (`setProfileCookie`, `frontend/src/lib/api.ts:69-71`). In **open mode there is no account**, so that
 * function returns without writing anything — the page's choice lives in `localStorage['bt.profile']` instead
 * (`profileKey()` falls back to the bare `bt.profile` key when there is no account). `localStorage` is
 * per-origin state *inside* the WebView; nothing on the native side can read it except by asking the page, which
 * is what [WebViewProfileHint] does over `evaluateJavascript`.
 *
 * This interface is the seam that keeps [ActiveProfile] a JVM unit test: [read] is the only thing a test has to
 * replace, and [None] is what the app answers while there is no page to ask.
 */
fun interface PageProfileHint {

    /**
     * The profile the page is showing, or `null` when it does not say — no page has loaded yet, the page is on
     * another origin, or it has no stored choice.
     *
     * Implementations are called from a background dispatcher and may hop threads themselves; they must not
     * throw, because "the page had no answer" is an ordinary state and not an error the app can act on.
     */
    suspend fun read(): Long?

    companion object {

        /**
         * No page to ask. The answer is deliberately `null`, never a guess: a profile id the page did not choose
         * is another household member's feed, so "unknown" has to stay unknown.
         */
        val None: PageProfileHint = PageProfileHint { null }
    }
}

/**
 * [PageProfileHint] over the retained WebView: one `evaluateJavascript` round trip for
 * `localStorage.getItem('bt.profile')`, the same mechanism the old shell used to push TV mode into the page.
 *
 * A `WebView` may only be touched on the main thread, so [read] hops there itself whatever dispatcher the caller
 * is on, and the JavaScript callback — which the framework delivers on that thread too — resumes the caller's
 * coroutine.
 *
 * A page that is gone, destroyed, or on another origin answers `null`; the read is never allowed to fail a
 * refresh, because the gate's decision has a safe answer for "unknown" and none for "crash".
 *
 * @param webView the retained page, looked up on every read: the shell attaches this before its page exists, and a
 *   `null` view is simply "no answer yet".
 */
class WebViewProfileHint(private val webView: () -> WebView?) : PageProfileHint {

    override suspend fun read(): Long? = withContext(Dispatchers.Main.immediate) {
        val view = webView() ?: return@withContext null
        suspendCancellableCoroutine { continuation ->
            val script = "localStorage.getItem('$KEY')"
            val sent = runCatching {
                view.evaluateJavascript(script) { result ->
                    // `evaluateJavascript` answers in JSON: `"12"` for the string the page stores, `null` for a
                    // key that is not there. Anything else is not a profile id and is answered as unknown.
                    if (continuation.isActive) continuation.resume(pageProfileIdOf(result))
                }
            }.isSuccess
            // A destroyed WebView throws instead of calling back; that is "no answer", not a failure to report.
            if (!sent && continuation.isActive) continuation.resume(null)
        }
    }

    private companion object {
        /** `profileKey()` in `frontend/src/lib/api.ts` with no account: the page's own key for this choice. */
        const val KEY = "bt.profile"
    }
}

/**
 * The profile id in what `evaluateJavascript` hands back, or `null` when the page has none.
 *
 * The page stores the id as a *string* (`String(this.profileId)`), so a successful read is the JSON string
 * `"12"`; a missing key is the JSON literal `null`, and a page that answers anything else is answering "no
 * choice". Parsing lives here rather than inside [WebViewProfileHint] so it is a plain function the JVM tests can
 * drive without a WebView.
 */
internal fun pageProfileIdOf(result: String?): Long? =
    result?.trim()?.removeSurrounding("\"")?.toLongOrNull()
