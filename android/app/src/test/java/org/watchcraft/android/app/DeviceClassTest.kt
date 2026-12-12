package org.watchcraft.android.app

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Test

/** The decision only: no `UiModeManager`, no resources, so it runs on the JVM. */
class DeviceClassTest {
    @Test
    fun theSystemSayingTelevisionIsATelevision() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_TELEVISION, leanback = false, smallestScreenWidthDp = 360),
        )
    }

    @Test
    fun theLeanbackFeatureIsATelevisionEvenBeforeTheModeSettles() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = true, smallestScreenWidthDp = 960),
        )
    }

    @Test
    fun aTelevisionIsNeverMistakenForATablet() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_TELEVISION, leanback = true, smallestScreenWidthDp = 1280),
        )
    }

    @Test
    fun aPhoneStaysAPhone() {
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, smallestScreenWidthDp = 411),
        )
    }

    @Test
    fun theFirstWidthAndroidCallsATablet() {
        assertEquals(
            DeviceClass.TABLET,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, smallestScreenWidthDp = TABLET_MIN_WIDTH_DP),
        )
    }

    @Test
    fun aWideScreenIsATablet() {
        assertEquals(
            DeviceClass.TABLET,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, smallestScreenWidthDp = 800),
        )
    }

    @Test
    fun carModeIsNotATelevision() {
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(Configuration.UI_MODE_TYPE_CAR, leanback = false, smallestScreenWidthDp = 411),
        )
    }
}
