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
            deviceClass(Configuration.UI_MODE_TYPE_TELEVISION, leanback = false, touchscreen = true, smallestScreenWidthDp = 360),
        )
    }

    @Test
    fun theLeanbackFeatureIsATelevisionEvenBeforeTheModeSettles() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = true, touchscreen = true, smallestScreenWidthDp = 960),
        )
    }

    @Test
    fun aTelevisionIsNeverMistakenForATablet() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_TELEVISION, leanback = true, touchscreen = true, smallestScreenWidthDp = 1280),
        )
    }

    @Test
    fun aPhoneStaysAPhone() {
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = true, smallestScreenWidthDp = 411),
        )
    }

    @Test
    fun theFirstWidthAndroidCallsATablet() {
        assertEquals(
            DeviceClass.TABLET,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = true, smallestScreenWidthDp = TABLET_MIN_WIDTH_DP),
        )
    }

    @Test
    fun aWideScreenIsATablet() {
        assertEquals(
            DeviceClass.TABLET,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = true, smallestScreenWidthDp = 800),
        )
    }

    @Test
    fun carModeIsNotATelevision() {
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(Configuration.UI_MODE_TYPE_CAR, leanback = false, touchscreen = true, smallestScreenWidthDp = 411),
        )
    }

    @Test
    fun aDeviceWithoutATouchscreenIsATelevision() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = false, smallestScreenWidthDp = 411),
        )
    }

    @Test
    fun touchModeOverridesEverySignalAndFallsBackToWidth() {
        assertEquals(
            DeviceClass.TABLET,
            deviceClass(
                Configuration.UI_MODE_TYPE_TELEVISION, leanback = true, touchscreen = false,
                smallestScreenWidthDp = 960, mode = DeviceMode.TOUCH,
            ),
        )
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(
                Configuration.UI_MODE_TYPE_TELEVISION, leanback = true, touchscreen = false,
                smallestScreenWidthDp = 411, mode = DeviceMode.TOUCH,
            ),
        )
    }

    @Test
    fun tvModeOverridesAPhone() {
        assertEquals(
            DeviceClass.TV,
            deviceClass(
                Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = true,
                smallestScreenWidthDp = 411, mode = DeviceMode.TV,
            ),
        )
    }

    @Test
    fun autoTrustsDetection() {
        assertEquals(
            DeviceClass.PHONE,
            deviceClass(
                Configuration.UI_MODE_TYPE_NORMAL, leanback = false, touchscreen = true,
                smallestScreenWidthDp = 411, mode = DeviceMode.AUTO,
            ),
        )
    }

    @Test
    fun modeCyclesAndParsesDefensively() {
        assertEquals(DeviceMode.TV, DeviceMode.AUTO.next())
        assertEquals(DeviceMode.TOUCH, DeviceMode.TV.next())
        assertEquals(DeviceMode.AUTO, DeviceMode.TOUCH.next())
        assertEquals(DeviceMode.AUTO, DeviceMode.parse(null))
        assertEquals(DeviceMode.AUTO, DeviceMode.parse("nonsense"))
        assertEquals(DeviceMode.TOUCH, DeviceMode.parse("TOUCH"))
    }
}
