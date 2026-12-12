package org.watchcraft.android.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `newerThan` (`MainActivity.java:744`) for every shape a release tag can take.
 *
 * This comparison is the only thing between a television and a build that never updates, and it is also the
 * one that can nag forever, so each rule the Java encoded gets a case: numeric per part, missing parts are
 * zero, a part keeps its leading digits, and equality is not newer.
 */
class UpdaterVersionTest {

    @Test
    fun aHigherFirstPartIsNewer() {
        assertTrue(newerThan("0.2.0", "0.1.29"))
        assertTrue(newerThan("1.0.0", "0.9.9"))
    }

    @Test
    fun partsAreComparedNumericallyAndNotAsText() {
        // "10" < "9" as text; the shell must offer 0.10.0 to a 0.9.9 install.
        assertTrue(newerThan("0.10.0", "0.9.9"))
        assertFalse(newerThan("0.9.9", "0.10.0"))
    }

    @Test
    fun theInstalledVersionIsNotNewerThanItself() {
        assertFalse(newerThan("0.1.29", "0.1.29"))
        assertFalse(newerThan("0.2.0", "0.2.0"))
    }

    @Test
    fun aMissingPartCountsAsZero() {
        assertFalse(newerThan("0.2", "0.2.0"))
        assertFalse(newerThan("0.2.0", "0.2"))
        assertTrue(newerThan("0.2.1", "0.2"))
        assertTrue(newerThan("0.2", "0.1.9"))
    }

    @Test
    fun aSuffixKeepsOnlyTheLeadingDigits() {
        // A pre-release tag compares as its release: 0.2.0-rc1 is 0.2.0, not 0.2.0-something-newer.
        assertFalse(newerThan("0.2.0-rc1", "0.2.0"))
        assertFalse(newerThan("0.2.0-rc1", "0.2.0-rc2"))
        assertTrue(newerThan("0.2.1-rc1", "0.2.0"))
        assertTrue(newerThan("1-beta", "0.9.9"))
    }

    @Test
    fun aPartWithoutDigitsIsZero() {
        assertFalse(newerThan("next", "0.1.29"))
        assertTrue(newerThan("0.0.1", "next"))
    }

    @Test
    fun anEmptyVersionIsZero() {
        assertFalse(newerThan("", "0.1.29"))
        assertTrue(newerThan("0.0.1", ""))
        assertFalse(newerThan("", ""))
    }

    @Test
    fun aPartTooLargeForAnIntIsZero() {
        // Integer.parseInt threw in the Java and `number` answered 0; toIntOrNull() must answer the same.
        assertFalse(newerThan("0.99999999999999.0", "0.2.0"))
    }

    @Test
    fun trailingEmptyPartsAreZero() {
        assertFalse(newerThan("0.2.0.", "0.2.0"))
        assertTrue(newerThan("0.2.0.1", "0.2.0"))
    }
}
