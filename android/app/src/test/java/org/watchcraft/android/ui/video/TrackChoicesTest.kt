package org.watchcraft.android.ui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two menus the overlay builds from what the player already has: the caption tracks it side-loaded and the
 * heights the prepared manifest delivered.
 */
class TrackChoicesTest {

    // ---- captions ---------------------------------------------------------------------------------

    @Test
    fun `off comes first, then the tracks in the server's order`() {
        val options = TrackChoices.textOptions(
            listOf(
                TextOption("en", "English"),
                TextOption("en-auto", "English (auto)"),
            )
        )

        assertEquals(listOf("", "en", "en-auto"), options.map { it.id })
        assertEquals("Off", options.first().label)
    }

    @Test
    fun `a track with no id is not offered`() {
        val options = TrackChoices.textOptions(listOf(TextOption("", "Blank"), TextOption(" ", "Spaces")))

        assertEquals(listOf(TrackChoices.Off), options)
    }

    @Test
    fun `a repeated track is offered once`() {
        val options = TrackChoices.textOptions(
            listOf(TextOption("en", "English"), TextOption("en", "English again")),
        )

        assertEquals(listOf("", "en"), options.map { it.id })
        assertEquals("English", options.last().label)
    }

    @Test
    fun `a blank label falls back to the track's key`() {
        val options = TrackChoices.textOptions(listOf(TextOption("pt-BR", "")))

        assertEquals("pt-BR", options.last().label)
    }

    // ---- quality ----------------------------------------------------------------------------------

    @Test
    fun `auto comes first, then every height once, tallest first`() {
        val options = TrackChoices.qualityOptions(listOf(360, 1080, 720, 1080, 480))

        assertEquals(listOf(null, 1080, 720, 480, 360), options.map { it.height })
        assertTrue(options.first().isAuto)
        assertFalse(options.last().isAuto)
    }

    @Test
    fun `heights the manifest did not state are not offered`() {
        assertEquals(listOf(null), TrackChoices.qualityOptions(listOf(0, -1, 0)).map { it.height })
        assertEquals(listOf(null), TrackChoices.qualityOptions(emptyList()).map { it.height })
    }

    @Test
    fun `the auto label names the ceiling this device plays with`() {
        val auto = QualityOption(null)

        assertEquals("Auto (up to 1080p)", TrackChoices.qualityLabel(auto, ceiling = 1080))
        assertEquals("Auto", TrackChoices.qualityLabel(auto, ceiling = null))
        assertEquals("Auto", TrackChoices.qualityLabel(auto, ceiling = 0))
    }

    @Test
    fun `a height is HD from 720 up`() {
        assertEquals("1080p HD", TrackChoices.qualityLabel(QualityOption(1080)))
        assertEquals("720p HD", TrackChoices.qualityLabel(QualityOption(720)))
        assertEquals("480p", TrackChoices.qualityLabel(QualityOption(480)))
    }

    // ---- reading the player's own ceiling back ----------------------------------------------------

    @Test
    fun `no ceiling and the maximum ceiling are both Auto`() {
        assertEquals(QualityOption(null), TrackChoices.selectedQuality(Int.MAX_VALUE))
        assertEquals(QualityOption(null), TrackChoices.selectedQuality(0))
        assertEquals(QualityOption(null), TrackChoices.selectedQuality(-1))
    }

    @Test
    fun `a ceiling is read back as the entry that set it`() {
        assertEquals(QualityOption(720), TrackChoices.selectedQuality(720))
        assertEquals(QualityOption(1080), TrackChoices.selectedQuality(1080))
    }
}
