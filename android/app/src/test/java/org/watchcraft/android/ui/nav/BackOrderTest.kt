package org.watchcraft.android.ui.nav

import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Back ordering the shell depends on, as executable documentation.
 *
 * `HubShell` registers one `BackHandler` (the page stack); `ui/web`'s holder registers its own later, when
 * the Web route composes, and its `goBack()` disables itself and re-dispatches when the page has nothing
 * left to go back to (`WebFallbackHolder.fallThroughBack`). That only works if the dispatcher asks the
 * *last added enabled* callback first — this test pins that property with the same two callbacks the app
 * builds, so a library upgrade that reverses the order fails here instead of on a television.
 */
class BackOrderTest {

    private class Recorder(private val name: String, private val calls: MutableList<String>) : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            calls += name
        }
    }

    @Test
    fun `the callback added last is asked first`() {
        val dispatcher = OnBackPressedDispatcher()
        val calls = mutableListOf<String>()
        dispatcher.addCallback(Recorder("shell", calls))
        dispatcher.addCallback(Recorder("web", calls))

        dispatcher.onBackPressed()

        assertEquals(listOf("web"), calls)
    }

    @Test
    fun `a web page with no history disables itself so the shell pops the route`() {
        val dispatcher = OnBackPressedDispatcher()
        val calls = mutableListOf<String>()
        dispatcher.addCallback(Recorder("shell", calls))
        val web = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                calls += "web"
                // `WebFallbackHolder.fallThroughBack`: disabled only around the re-dispatch.
                isEnabled = false
                dispatcher.onBackPressed()
                isEnabled = true
            }
        }
        dispatcher.addCallback(web)

        dispatcher.onBackPressed()

        assertEquals(listOf("web", "shell"), calls)
    }

    @Test
    fun `a disabled shell callback lets the system handle Back`() {
        val dispatcher = OnBackPressedDispatcher()
        val calls = mutableListOf<String>()
        val shell = Recorder("shell", calls)
        dispatcher.addCallback(shell)
        shell.isEnabled = false

        dispatcher.onBackPressed()

        assertEquals(emptyList<String>(), calls)
    }
}
