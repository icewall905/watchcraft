package org.watchcraft.android.ui.web

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * The server setup decision, tested without a screen and — for the health probe — against a real socket.
 *
 * The messages under test are the ones `MainActivity.showSetup()`/`checkServer()` printed, spelled out here
 * rather than read from the implementation: the acceptance for this half of T-206 is "same error messages",
 * and a test that imports the constant would pass even if the string changed.
 */
class ServerSetupTest {

    private val redirectMessage = "This address redirects. Enter the final Hub HTTPS address instead."
    private val healthMessage =
        "This address did not return a Hub health response. Check the server address."
    private val unreachableMessage =
        "Could not connect to The Hub. Check the address and that your server is running."

    /** Stands in for a server that answers `/api/health` with `{"ok": true}`. */
    private val healthy: HealthCheck = { null }

    @Test
    fun `a server that answers 200 is configured with the normalized address`() {
        val decision = configureServer("hub.example", httpAllowed = false, check = healthy)

        assertEquals(SetupDecision.Configured(server = "https://hub.example", httpAllowed = false), decision)
    }

    @Test
    fun `the http opt-in is part of the decision and is stored with the address`() {
        val decision = configureServer("http://192.168.1.2:6645", httpAllowed = true, check = healthy)

        assertEquals(
            SetupDecision.Configured(server = "http://192.168.1.2:6645", httpAllowed = true),
            decision,
        )
    }

    @Test
    fun `plain http without the opt-in is refused before any request`() {
        var asked = false
        val check: HealthCheck = { asked = true; null }

        val decision = configureServer("http://192.168.1.2", httpAllowed = false, check = check)

        assertEquals(
            SetupDecision.Rejected("For an HTTP server, enable the unencrypted connection option below."),
            decision,
        )
        assertTrue("nothing may be probed before the address is accepted", !asked)
    }

    @Test
    fun `a URL with a path is refused with the server address only message`() {
        val decision = configureServer("https://hub.example/app", httpAllowed = false, check = healthy)

        assertEquals(
            SetupDecision.Rejected("Enter only the server address, for example https://hub.tdgs.org."),
            decision,
        )
    }

    @Test
    fun `the retired household address is migrated before it is stored`() {
        val decision = configureServer("wc.tdgs.org", httpAllowed = false, check = healthy)

        assertEquals(SetupDecision.Configured(server = "https://hub.tdgs.org", httpAllowed = false), decision)
        assertEquals("https://hub.tdgs.org", normalizeAndMigrate("https://wc.tdgs.org", false))
        assertEquals("https://example.org", normalizeAndMigrate("https://example.org", false))
    }

    @Test
    fun `the field is prefilled from the saved server, migrated, or with the sample address`() {
        assertEquals("https://hub.tdgs.org", prefillAddress("https://hub.tdgs.org", false))
        assertEquals("https://hub.tdgs.org", prefillAddress("https://wc.tdgs.org", false))
        assertEquals("http://192.168.1.2:6645", prefillAddress("http://192.168.1.2:6645", true))
        assertEquals(SAMPLE_ADDRESS, prefillAddress("", false))
        // A saved value that no longer parses: the shell showed this screen with the sample address.
        assertEquals(SAMPLE_ADDRESS, prefillAddress("not a url", false))
        // ... including an http server whose opt-in is no longer set.
        assertEquals(SAMPLE_ADDRESS, prefillAddress("http://192.168.1.2", false))
    }

    @Test
    fun `a rejected probe surfaces the probe's own message`() {
        val decision = configureServer("hub.example", false) { redirectMessage }

        assertEquals(SetupDecision.Rejected(redirectMessage), decision)
    }

    // ------------------------------------------------------------------ checkServer, against a real socket

    private fun target(server: MockWebServer): String = server.url("/").toString().trimEnd('/')

    private fun <T> withServer(response: MockResponse, block: (MockWebServer) -> T): T {
        val server = MockWebServer()
        server.start()
        return try {
            server.enqueue(response)
            block(server)
        } finally {
            server.close()
        }
    }

    private fun health(body: String, code: Int = 200): MockResponse = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    @Test
    fun `a Hub health answer with ok is accepted and the probe asks the right thing`() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(health("""{"ok":true,"version":"0.1.29"}"""))

            assertNull(checkServer(target(server)))

            val request = server.takeRequest(2, TimeUnit.SECONDS)
            assertEquals("/api/health", request?.url?.encodedPath)
            assertEquals("application/json", request?.headers?.get("Accept"))
        } finally {
            server.close()
        }
    }

    @Test
    fun `ok is false or missing is not a Hub health answer`() {
        assertEquals(healthMessage, withServer(health("""{"ok":false}""")) { checkServer(target(it)) })
        assertEquals(healthMessage, withServer(health("""{"status":"ok"}""")) { checkServer(target(it)) })
    }

    @Test
    fun `optBoolean semantics are kept for a quoted ok`() {
        assertNull(withServer(health("""{"ok":"true"}""")) { checkServer(target(it)) })
        assertEquals(healthMessage, withServer(health("""{"ok":"no"}""")) { checkServer(target(it)) })
    }

    @Test
    fun `a redirect is rejected and not followed`() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(301)
                    .addHeader("Location", "https://elsewhere.example/api/health")
                    .build(),
            )

            assertEquals(redirectMessage, checkServer(target(server)))
            assertEquals("a redirect must not be followed", 1, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test
    fun `a non-200 answer names the status code`() {
        assertEquals(
            "The server returned HTTP 500. Check the address and try again.",
            withServer(health("""{"ok":true}""", code = 500)) { checkServer(target(it)) },
        )
        assertEquals(
            "The server returned HTTP 404. Check the address and try again.",
            withServer(health("""{"ok":true}""", code = 404)) { checkServer(target(it)) },
        )
    }

    @Test
    fun `an oversized health body is not read past the cap`() {
        val huge = """{"ok":true,"padding":"""" + "x".repeat(9000) + """"}"""

        assertEquals(healthMessage, withServer(health(huge)) { checkServer(target(it)) })
    }

    @Test
    fun `a body that is not JSON fails like new JSONObject did`() {
        assertEquals(unreachableMessage, withServer(health("<html>hi</html>")) { checkServer(target(it)) })
        assertEquals(unreachableMessage, withServer(health("null")) { checkServer(target(it)) })
        assertEquals(unreachableMessage, withServer(health("[]")) { checkServer(target(it)) })
    }
}
