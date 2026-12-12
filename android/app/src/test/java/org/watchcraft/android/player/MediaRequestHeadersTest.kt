package org.watchcraft.android.player

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How a session cookie reaches a media request — and, more importantly, every request it must not reach.
 *
 * This is the origin rule `MediaHttp`'s resolver applies to each `DataSpec` before ExoPlayer opens it.
 */
class MediaRequestHeadersTest {
    private val server = "https://hub.example/".toHttpUrl()

    private fun headers(
        path: String,
        cookie: String? = "wc_s_abc=token; wc_active=abc",
        profileId: Long? = 7,
        host: String = "https://hub.example",
    ): Map<String, String> = MediaRequestHeaders.of(
        url = "$host$path".toHttpUrl(),
        server = server,
        cookieHeader = cookie,
        profileId = profileId,
        userAgent = "WatchCraftAndroid/0.2.0 WatcherNtfy/2",
    )

    @Test
    fun theManifestCarriesTheSessionAndTheProfile() {
        val headers = headers("/api/video/dQw4w9WgXcQ/manifest.mpd?max_height=1080")

        assertEquals("wc_s_abc=token; wc_active=abc", headers[MediaRequestHeaders.COOKIE])
        assertEquals("7", headers[MediaRequestHeaders.PROFILE_ID])
        assertEquals("WatchCraftAndroid/0.2.0 WatcherNtfy/2", headers[MediaRequestHeaders.USER_AGENT])
    }

    @Test
    fun theOfflineCopyAndTheFallbackCarryTheSessionToo() {
        // Both are Hub endpoints that scope their answer to the profile.
        assertTrue(headers("/api/video/dQw4w9WgXcQ/file").containsKey(MediaRequestHeaders.COOKIE))
        assertTrue(headers("/api/video/dQw4w9WgXcQ/fallback").containsKey(MediaRequestHeaders.COOKIE))
    }

    @Test
    fun theTokenProxyGetsNoCookie() {
        // `/api/proxy/{token}` authenticates with its own signature; the ticket says do not add one.
        assertTrue(headers("/api/proxy/aGVsbG8.signature").isEmpty())
        assertTrue(headers("/api/proxy/").isEmpty())
    }

    @Test
    fun anotherHostGetsNothing() {
        // A signed googlevideo URL, or any redirect off the Hub's origin, learns nothing about the session.
        assertTrue(headers("/api/proxy/token", host = "https://r5.googlevideo.com").isEmpty())
        assertTrue(headers("/videoplayback", host = "https://r5.googlevideo.com").isEmpty())
    }

    @Test
    fun anotherPortOrSchemeIsAnotherServer() {
        assertTrue(headers("/api/video/x/manifest.mpd", host = "https://hub.example:8443").isEmpty())
        assertTrue(headers("/api/video/x/manifest.mpd", host = "http://hub.example").isEmpty())
    }

    @Test
    fun noStoredCookieStillSendsTheProfile() {
        val headers = headers("/api/video/dQw4w9WgXcQ/manifest.mpd", cookie = null)

        assertFalse(headers.containsKey(MediaRequestHeaders.COOKIE))
        assertEquals("7", headers[MediaRequestHeaders.PROFILE_ID])
    }

    @Test
    fun aBlankCookieCountsAsAbsent() {
        // `CookieManager.getCookie` answers an empty string for a URL with nothing stored.
        assertFalse(headers("/api/video/x/manifest.mpd", cookie = "  ").containsKey(MediaRequestHeaders.COOKIE))
    }

    @Test
    fun noProfileYetLeavesTheHeaderOff() {
        // Open mode, no profile picked: the server falls back to the `wc_profile_*` cookie, which is also
        // carried above — so there is one answer either way, never two that disagree.
        val headers = headers("/api/video/x/manifest.mpd", profileId = null)

        assertFalse(headers.containsKey(MediaRequestHeaders.PROFILE_ID))
        assertTrue(headers.containsKey(MediaRequestHeaders.COOKIE))
    }

    @Test
    fun aHostIsComparedCaseInsensitively() {
        assertEquals("7", headers("/api/video/x/manifest.mpd", host = "https://HUB.EXAMPLE")[MediaRequestHeaders.PROFILE_ID])
    }
}
