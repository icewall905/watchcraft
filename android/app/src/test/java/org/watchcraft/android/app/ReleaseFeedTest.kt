package org.watchcraft.android.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The release scan (`MainActivity.java:597-611`): which `android-v*` tag wins, and which asset of it is used.
 *
 * The Java loop had three quirks worth keeping — it skips a tag that is not newer than the best candidate so
 * far, it ignores assets that do not end in `.apk`, and it treats a release whose APK asset has no
 * `browser_download_url` as "nothing to offer" — so each is pinned here. A feed that cannot be read must throw,
 * because the caller turns that into "Update check failed: …" rather than "up to date".
 */
class ReleaseFeedTest {

    private fun release(tag: String, vararg assets: String): String =
        """{"tag_name":"$tag","assets":[${assets.joinToString(",")}]}"""

    private fun asset(name: String, url: String? = "https://example.test/$name"): String =
        if (url == null) """{"name":"$name"}""" else """{"name":"$name","browser_download_url":"$url"}"""

    @Test
    fun theHighestAndroidTagWins() {
        val feed = "[${release("android-v0.2.0", asset("app.apk"))}," +
            "${release("android-v0.3.0", asset("app.apk"))}," +
            "${release("android-v0.1.30", asset("app.apk"))}]"

        assertEquals(UpdateRelease("0.3.0", "https://example.test/app.apk"), newestRelease(feed, "0.1.29"))
    }

    @Test
    fun orderInTheFeedDoesNotMatter() {
        val feed = "[${release("android-v0.1.30", asset("app.apk"))}," +
            "${release("android-v0.2.0", asset("app.apk"))}]"

        assertEquals("0.2.0", newestRelease(feed, "0.1.29")?.version)
    }

    @Test
    fun otherPlatformTagsAndOtherPrefixesAreIgnored() {
        val feed = "[${release("ios-v9.9.9", asset("app.apk"))}," +
            "${release("android-9.9.9", asset("app.apk"))}," +
            "${release("v9.9.9", asset("app.apk"))}," +
            "${release("android-v0.2.0", asset("app.apk"))}]"

        assertEquals("0.2.0", newestRelease(feed, "0.1.29")?.version)
    }

    @Test
    fun aReleaseWithoutAnApkIsSkippedForTheNextOne() {
        val feed = "[${release("android-v0.3.0", asset("notes.txt"))}," +
            "${release("android-v0.2.0", asset("app.apk"))}]"

        assertEquals("0.2.0", newestRelease(feed, "0.1.29")?.version)
    }

    @Test
    fun aReleaseWithoutAssetsIsSkippedForTheNextOne() {
        val feed = """[{"tag_name":"android-v0.3.0"},${release("android-v0.2.0", asset("app.apk"))}]"""

        assertEquals("0.2.0", newestRelease(feed, "0.1.29")?.version)
    }

    @Test
    fun theFirstApkAssetIsUsed() {
        val feed = "[${release("android-v0.2.0", asset("debug.apk", "https://example.test/debug"), asset("release.apk"))}]"

        assertEquals(UpdateRelease("0.2.0", "https://example.test/debug"), newestRelease(feed, "0.1.29"))
    }

    @Test
    fun anApkAssetWithoutADownloadUrlOffersNothing() {
        // The Java set `newest` and then took a null url, which ends the whole check as "up to date".
        val feed = "[${release("android-v0.3.0", asset("app.apk", url = null))}," +
            "${release("android-v0.2.0", asset("app.apk"))}]"

        assertNull(newestRelease(feed, "0.1.29"))
    }

    @Test
    fun nothingNewerOffersNothing() {
        val feed = "[${release("android-v0.1.29", asset("app.apk"))},${release("android-v0.1.28", asset("app.apk"))}]"

        assertNull(newestRelease(feed, "0.1.29"))
    }

    @Test
    fun anEmptyFeedOffersNothing() {
        assertNull(newestRelease("[]", "0.1.29"))
    }

    @Test
    fun unknownFieldsAreIgnored() {
        val feed = """[{"tag_name":"android-v0.2.0","draft":false,"body":"notes","assets":[""" +
            """{"name":"app.apk","size":123,"browser_download_url":"https://example.test/app.apk"}]}]"""

        assertEquals("0.2.0", newestRelease(feed, "0.1.29")?.version)
    }

    @Test
    fun aBodyThatIsNotAnArrayThrows() {
        assertThrows(IllegalArgumentException::class.java) { newestRelease("{}", "0.1.29") }
        assertThrows(IllegalArgumentException::class.java) { newestRelease("<html>rate limited</html>", "0.1.29") }
    }

    @Test
    fun anEntryThatIsNotAnObjectThrows() {
        // `releases.getJSONObject(i)` threw in the Java, so the whole check failed instead of quietly passing.
        assertThrows(IllegalArgumentException::class.java) { newestRelease("[1,2]", "0.1.29") }
    }

    @Test
    fun anAssetThatIsNotAnObjectThrows() {
        assertThrows(IllegalArgumentException::class.java) {
            newestRelease("""[{"tag_name":"android-v0.2.0","assets":["oops"]}]""", "0.1.29")
        }
    }

    @Test
    fun aTagWithNoNameIsIgnored() {
        assertNull(newestRelease("""[{"assets":[]}]""", "0.1.29"))
    }
}
