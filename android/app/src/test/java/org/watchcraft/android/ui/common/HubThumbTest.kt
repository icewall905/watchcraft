package org.watchcraft.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Thumbnail URLs, checked against `api.thumb` in `frontend/src/lib/api.ts`: the same path, the same query and
 * the same floating-point-bearing `&dearrow=1`.
 *
 * The escaping is the interesting part — a video id is an opaque string and the Hub indexes it by exact match,
 * so `/api/thumb/a%2Fb%20c` and `/api/thumb/a/b c` must not be confused. That is `HubPath.segment`, and these
 * cases pin the URL to it rather than to `URLEncoder`.
 */
class HubThumbTest {

    @Test
    fun thePathIsTheEndpointTheWebAsksFor() {
        assertEquals("/api/thumb/dQw4w9WgXcQ?q=hq", HubThumb.path("dQw4w9WgXcQ"))
        assertEquals("/api/thumb/dQw4w9WgXcQ?q=mq", HubThumb.path("dQw4w9WgXcQ", HubThumbQuality.MQ))
        assertEquals(
            "/api/thumb/dQw4w9WgXcQ?q=maxres",
            HubThumb.path("dQw4w9WgXcQ", HubThumbQuality.MAXRES),
        )
    }

    @Test
    fun dearrowAddsItsFlagAfterTheQuality() {
        assertEquals(
            "/api/thumb/dQw4w9WgXcQ?q=hq&dearrow=1",
            HubThumb.path("dQw4w9WgXcQ", dearrow = true),
        )
    }

    @Test
    fun anAwkwardIdIsEscapedLikeEncodeUriComponent() {
        assertEquals("/api/thumb/a%2Fb%20c?q=hq", HubThumb.path("a/b c"))
        assertEquals("/api/thumb/%40handle?q=hq", HubThumb.path("@handle"))
        // The punctuation encodeURIComponent leaves alone stays alone.
        assertEquals("/api/thumb/a-b_c.d~e?q=hq", HubThumb.path("a-b_c.d~e"))
    }

    @Test
    fun aUrlPutsTheSavedServerInFrontWithoutDoublingTheSlash() {
        assertEquals(
            "https://hub.example/api/thumb/abc?q=hq",
            HubThumb.url("https://hub.example", "abc"),
        )
        assertEquals(
            "https://hub.example/api/thumb/abc?q=hq",
            HubThumb.url("https://hub.example/", "abc"),
        )
        assertEquals(
            "https://hub.example:8443/hub/api/thumb/abc?q=mq",
            HubThumb.url("https://hub.example:8443/hub/", "abc", HubThumbQuality.MQ),
        )
    }

    @Test
    fun noBaseUrlLeavesThePathAlone() {
        assertEquals("/api/thumb/abc?q=hq", HubThumb.url("", "abc"))
        assertEquals("/api/thumb/abc?q=hq", HubThumb.url("   ", "abc"))
    }

    @Test
    fun aDtoPathIsResolvedAgainstTheServer() {
        assertEquals(
            "https://hub.example/api/thumb/dQw4w9WgXcQ?q=hq",
            HubThumb.resolve("https://hub.example", "/api/thumb/dQw4w9WgXcQ?q=hq"),
        )
        assertEquals(
            "https://hub.example/api/thumb/dQw4w9WgXcQ?q=hq",
            HubThumb.resolve("https://hub.example/", "/api/thumb/dQw4w9WgXcQ?q=hq"),
        )
    }

    @Test
    fun anAbsoluteUrlIsPassedThroughUntouched() {
        // A Hub behind a CDN hands out absolute stills; prefixing those with the saved server would break them.
        assertEquals(
            "https://cdn.example/thumb/abc.jpg",
            HubThumb.resolve("https://hub.example", "https://cdn.example/thumb/abc.jpg"),
        )
        assertEquals(
            "http://192.168.1.9:8000/api/thumb/abc?q=hq",
            HubThumb.resolve("https://hub.example", "http://192.168.1.9:8000/api/thumb/abc?q=hq"),
        )
    }

    @Test
    fun anEmptyThumbnailStaysNothingSoTheCardDrawsItsPlaceholder() {
        assertNull(HubThumb.resolve("https://hub.example", null))
        assertNull(HubThumb.resolve("https://hub.example", ""))
        assertNull(HubThumb.resolve("https://hub.example", "  "))
    }
}
