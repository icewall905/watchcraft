package org.watchcraft.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What the page's `localStorage` read means: the one parsing rule between `evaluateJavascript` and a profile id.
 *
 * The page stores its choice as a string (`String(this.profileId)`, `persist()` in
 * `frontend/src/lib/session.svelte.ts`), so a real answer is the JSON string `"12"`; a page with no stored choice
 * answers the JSON literal `null`. Everything that is not a number is "no choice", never a guess — a wrong id is
 * another household member's feed.
 */
class PageProfileHintTest {

    @Test
    fun `the page's stored id is a json string`() {
        assertEquals(12L, pageProfileIdOf("\"12\""))
        assertEquals(12L, pageProfileIdOf(" \"12\" "))
    }

    @Test
    fun `a missing key is no choice`() {
        assertNull(pageProfileIdOf("null"))
        assertNull(pageProfileIdOf(""))
        assertNull(pageProfileIdOf(null))
    }

    @Test
    fun `anything that is not a number is no choice`() {
        assertNull(pageProfileIdOf("\"family\""))
        assertNull(pageProfileIdOf("{\"id\":12}"))
        assertNull(pageProfileIdOf("\"12.5\""))
    }

    @Test
    fun `a bare number is still a number`() {
        // Defensive: the page's own store is a string, but a key written by hand or by an older build may not be.
        assertEquals(12L, pageProfileIdOf("12"))
    }
}
