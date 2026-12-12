package org.watchcraft.android.net

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * Where the app keeps its cookies, keyed by the URL the request goes to.
 *
 * On the device this is [WebViewCookieStore] over the WebView's [CookieManager]; that is what makes a native
 * sign-in and the fallback WebView one session. Android classes cannot be loaded in a JVM unit test, so the
 * tests implement this over a map instead.
 */
interface CookieStore {
    /** The `Cookie` request header for [url], or `null` when nothing is stored for it. */
    fun cookieHeader(url: HttpUrl): String?

    /** Stores one `Set-Cookie` value for [url]. */
    fun setCookie(url: HttpUrl, setCookie: String)

    /** Persists what was written: the WebView keeps cookies in memory until it flushes. */
    fun flush()
}

/**
 * The WebView's own cookie jar (`CookieManager`), so the app is signed in once: the session the fallback
 * WebView created — `wc_s_<public_id>` plus `wc_active`, see `backend/bt/auth.py` — is the session the native
 * screens use, and a cookie the native sign-in stores is the one the WebView sees.
 */
class WebViewCookieStore : CookieStore {
    override fun cookieHeader(url: HttpUrl): String? = CookieManager.getInstance().getCookie(url.toString())

    override fun setCookie(url: HttpUrl, setCookie: String) {
        CookieManager.getInstance().setCookie(url.toString(), setCookie)
    }

    override fun flush() {
        CookieManager.getInstance().flush()
    }
}

/**
 * OkHttp [CookieJar] over a [CookieStore], limited to the Hub's own origin — [serverUrl]'s scheme, host and
 * port.
 *
 * The origin check cuts both ways. A request to another host (a signed `googlevideo.com` URL, a redirect to
 * wherever an image points) is sent without the session cookie; and a response from another host can neither
 * plant nor overwrite a cookie in the jar the WebView shares, because those cookies name the household's
 * session and only the server may set them.
 */
class WebViewCookieJar(
    private val store: CookieStore,
    private val serverUrl: HttpUrl,
) : CookieJar {
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!url.sameOriginAs(serverUrl)) return emptyList()
        val header = store.cookieHeader(url) ?: return emptyList()
        // CookieManager answers with a request `Cookie` header ("wc_s_x=token; other=1"), not with
        // `Set-Cookie` values, so each pair is parsed as a one-cookie Set-Cookie line: that validates the
        // name and value with OkHttp's own parser and yields a host-only cookie for this URL.
        return header.split(';').mapNotNull { pair -> Cookie.parse(url, "${pair.trim()}; Path=/") }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!url.sameOriginAs(serverUrl)) return
        // A response with no Set-Cookie must not pay for a flush: CookieManager.flush() blocks on disk
        // and the same client fetches every thumbnail through this jar.
        if (cookies.isEmpty()) return
        for (cookie in cookies) store.setCookie(url, cookie.toString())
        store.flush()
    }
}

/** Same origin: scheme, host and port. Another port is another server, even on localhost. */
internal fun HttpUrl.sameOriginAs(other: HttpUrl): Boolean =
    scheme == other.scheme && port == other.port && host.equals(other.host, ignoreCase = true)
