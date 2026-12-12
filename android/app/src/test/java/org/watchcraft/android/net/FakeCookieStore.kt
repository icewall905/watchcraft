package org.watchcraft.android.net

import okhttp3.Cookie
import okhttp3.HttpUrl

/**
 * A [CookieStore] over a map keyed by origin — the stand-in for the WebView's `CookieManager`, which cannot be
 * loaded in a JVM test.
 *
 * It keeps the raw `Set-Cookie` values it was handed (what the real store receives from [WebViewCookieJar]),
 * and answers a request header from them with OkHttp's own parser, so a test can assert both what the jar
 * wrote and what it would read back.
 */
class FakeCookieStore : CookieStore {
    private val cookies = mutableMapOf<String, MutableList<String>>()

    /** How often [flush] was called: a write that is never flushed is lost when the process dies. */
    var flushes = 0
        private set

    override fun cookieHeader(url: HttpUrl): String? = cookies[originOf(url)].orEmpty()
        .mapNotNull { Cookie.parse(url, it) }
        .filter { it.matches(url) }
        .joinToString("; ") { "${it.name}=${it.value}" }
        .ifEmpty { null }

    override fun setCookie(url: HttpUrl, setCookie: String) {
        val stored = cookies.getOrPut(originOf(url)) { mutableListOf() }
        val name = Cookie.parse(url, setCookie)?.name
        if (name != null) stored.removeAll { Cookie.parse(url, it)?.name == name }
        stored += setCookie
    }

    override fun flush() {
        flushes++
    }

    /** The `Set-Cookie` values held for [url]'s origin, newest last. */
    fun storedCookies(url: HttpUrl): List<String> = cookies[originOf(url)].orEmpty().toList()

    /** The cookie names the store would send to [url]. */
    fun names(url: HttpUrl): List<String> = cookies[originOf(url)].orEmpty()
        .mapNotNull { Cookie.parse(url, it)?.name }

    private fun originOf(url: HttpUrl): String = "${url.scheme}://${url.host}:${url.port}"
}
