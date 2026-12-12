package org.watchcraft.android.model

import org.junit.Assert.assertEquals

/**
 * Compares a decoded floating-point value with the literal in its fixture.
 *
 * JUnit's two-argument `assertEquals(Double, Double)` is deprecated and fails at run time ("Use
 * assertEquals(expected, actual, delta)"), so every double check in these tests goes through here.
 * A `null` actual fails the assertion instead of being silently accepted.
 */
internal fun assertClose(expected: Double, actual: Double?, delta: Double = 0.0) {
    assertEquals(expected, actual ?: Double.NaN, delta)
}
