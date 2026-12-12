package org.watchcraft.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The formats a card prints, checked against the values `frontend/src/lib/util.ts` produces — not against what
 * looks reasonable. Each expectation below is the web function's own output for the same input, including the
 * awkward ones (`999_999` is `1000K`, not `1M`, because `fmtCount` scales without promoting).
 *
 * `java.time` is used by [HubFormat.millis]; the module's `minSdk` is 26, where it is available without
 * desugaring, and these tests run on the JVM anyway.
 */
class HubFormatTest {

    @Test
    fun aDurationIsMinutesAndSecondsUntilThereIsAnHour() {
        assertEquals("3:33", HubFormat.duration(213.0))
        assertEquals("0:09", HubFormat.duration(9.9))
        assertEquals("0:59", HubFormat.duration(59.9))
        assertEquals("1:01", HubFormat.duration(61.0))
        assertEquals("59:59", HubFormat.duration(3599.0))
        assertEquals("1:00:00", HubFormat.duration(3600.0))
        assertEquals("1:01:01", HubFormat.duration(3661.0))
    }

    @Test
    fun aMissingOrImpossibleDurationIsZero() {
        assertEquals("0:00", HubFormat.duration(null))
        assertEquals("0:00", HubFormat.duration(0.0))
        assertEquals("0:00", HubFormat.duration(-5.0))
        assertEquals("0:00", HubFormat.duration(Double.NaN))
    }

    @Test
    fun aCountKeepsOneDecimalBelowTenAndNoneAboveIt() {
        assertEquals("999", HubFormat.count(999))
        assertEquals("1.5K", HubFormat.count(1_500))
        assertEquals("15K", HubFormat.count(15_000))
        assertEquals("1.5M", HubFormat.count(1_500_000))
        assertEquals("25M", HubFormat.count(25_000_000))
        assertEquals("1B", HubFormat.count(1_000_000_000))
        assertEquals("-5", HubFormat.count(-5))
    }

    @Test
    fun aCountScalesWithoutPromoting() {
        // (999999 / 1000).toFixed(1) is "1000.0" on the web, which drops its ".0" and stays in K.
        assertEquals("1000K", HubFormat.count(999_999))
        // (10600000000 / 1e9).toFixed(0) rounds, so ten point six billions reads as eleven.
        assertEquals("11B", HubFormat.count(10_600_000_000))
    }

    @Test
    fun aMissingCountIsTheWebsEnDash() {
        assertEquals(HubFormat.NO_VALUE, HubFormat.count(null))
        assertEquals("–", HubFormat.count(null))
    }

    @Test
    fun aTimestampWithoutAZoneIsUtcLikeTheBackends() {
        val zoned = HubFormat.millis("2026-01-02T03:04:05Z")
        assertEquals(1_767_323_045_000L, zoned)
        assertEquals(zoned, HubFormat.millis("2026-01-02T03:04:05"))
        assertEquals(zoned, HubFormat.millis("2026-01-02T03:04:05.000000"))
        assertEquals(zoned, HubFormat.millis("2026-01-02T05:04:05+02:00"))
    }

    @Test
    fun anUnreadableTimestampIsNothingRatherThanAnException() {
        assertNull(HubFormat.millis("yesterday"))
        assertNull(HubFormat.millis(""))
        assertNull(HubFormat.millis(null))
        assertEquals("", HubFormat.timeAgo("not a date", NOW))
    }

    @Test
    fun timeAgoWalksFromJustNowToYears() {
        val then = 1_767_323_045_000L
        assertEquals("just now", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 30_000))
        assertEquals("10 min ago", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 600_000))
        assertEquals("3 h ago", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 10_800_000))
        assertEquals("5 d ago", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 432_000_000))
        assertEquals("2 mo ago", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 5_184_000_000))
        assertEquals("1 y ago", HubFormat.timeAgo("2026-01-02T03:04:05Z", then + 34_560_000_000))
    }

    @Test
    fun aFutureTimestampClampsToJustNow() {
        val then = 1_767_323_045_000L
        assertEquals("just now", HubFormat.timeAgo("2026-01-02T03:04:05Z", then - 60_000))
    }

    @Test
    fun progressIsAFractionOfTheDurationClampedToTheBar() {
        assertEquals(0.1995f, HubFormat.progress(42.5, 213.0), 0.0001f)
        assertEquals(1f, HubFormat.progress(300.0, 213.0), 0.0f)
        assertEquals(0f, HubFormat.progress(-4.0, 213.0), 0.0f)
        assertEquals(0f, HubFormat.progress(12.0, 0.0), 0.0f)
        assertEquals(0f, HubFormat.progress(null, 213.0), 0.0f)
        assertEquals(0f, HubFormat.progress(12.0, null), 0.0f)
    }

    private companion object {
        /** An arbitrary "now"; every case above measures against a timestamp of its own. */
        const val NOW = 1_767_323_045_000L
    }
}
