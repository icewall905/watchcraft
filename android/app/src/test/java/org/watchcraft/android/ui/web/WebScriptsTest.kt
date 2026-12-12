package org.watchcraft.android.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two strings the plan warns about: the injected CSS and the TV-mode probe are tuned to what the server
 * serves today, so they are asserted character for character. Changing either is a visual regression on a
 * television, and it must be a deliberate edit with a failing test in front of it.
 *
 * Only the constants are checked here: the builders that quote a URL go through `org.json`, which is an
 * Android class and therefore unavailable to a JVM unit test.
 */
class WebScriptsTest {

    @Test
    fun `the shell CSS is byte-for-byte the v0_1_29 string`() {
        assertEquals(
            ".sidebar,.bar[aria-label=Primary],.menu-toggle{display:none!important}" +
                ".desktop{margin-left:0!important;padding-bottom:0!important}" +
                "html{font-size:16px!important}body{overscroll-behavior-y:contain}" +
                "input,textarea,select{font-size:max(16px,1em)}",
            WebScripts.SHELL_CSS,
        )
    }

    @Test
    fun `the shell CSS only hides the duplicated navigation`() {
        // The Java comment: "This CSS only removes duplicated web navigation." No JavaScript interface exists.
        assertTrue(WebScripts.SHELL_CSS.contains(".sidebar"))
        assertTrue(WebScripts.SHELL_CSS.contains(".menu-toggle"))
        assertTrue(WebScripts.SHELL_CSS.contains("html{font-size:16px!important}"))
        assertTrue(WebScripts.SHELL_CSS.contains("input,textarea,select{font-size:max(16px,1em)}"))
    }

    @Test
    fun `the TV-mode probe is the v0_1_29 script and stays idempotent`() {
        assertEquals(
            "(()=>{try{" +
                "if(localStorage.getItem('wc.deviceMode')==='tv')return 'kept';" +
                "localStorage.setItem('wc.deviceMode','tv');return 'applied';" +
                "}catch(e){return 'kept';}})()",
            WebScripts.TV_MODE_PROBE,
        )
        assertTrue(WebScripts.TV_MODE_PROBE.contains("return 'applied'"))
    }

    @Test
    fun `the back probe only reports true when the page handled Back`() {
        assertEquals("(()=>typeof window.watchcraftBack==='function'&&window.watchcraftBack()===true)()", WebScripts.BACK_PROBE)
    }

    @Test
    fun `the export cap and polling budget match the Java`() {
        assertEquals(16 * 1024 * 1024, WebScripts.MAX_EXPORT_BYTES)
        assertEquals(200L, WebScripts.EXPORT_POLL_MS)
        assertEquals(50, WebScripts.EXPORT_POLL_ATTEMPTS)
    }
}
