package app.spar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test
    fun versionComparisonHandlesSemverAndTags() {
        assertTrue(SparUpdater.isNewerVersion("v0.1.1", "0.1.0"))
        assertTrue(SparUpdater.isNewerVersion("0.10.0", "0.2.0"))
        assertTrue(SparUpdater.isNewerVersion("1.0.0", "0.9.9"))
        assertTrue(SparUpdater.isNewerVersion("0.2.0", "0.2.0-beta.1"))
        assertTrue(SparUpdater.isNewerVersion("0.2.0-rc.2", "0.2.0-rc.1"))
        assertFalse(SparUpdater.isNewerVersion("v0.1.0", "0.1.0"))
        assertFalse(SparUpdater.isNewerVersion("0.0.9", "0.1.0"))
        assertFalse(SparUpdater.isNewerVersion("0.2.0-alpha", "0.2.0"))
        assertFalse(SparUpdater.isNewerVersion("invalid", "0.1.0"))
        assertFalse(SparUpdater.isNewerVersion("0.1.0", "invalid"))
    }

    @Test
    fun parseReleaseSelectsHttpsApkAsset() {
        val json = """
            {
              "tag_name": "v0.2.0",
              "name": "Spår v0.2.0",
              "body": null,
              "html_url": "https://github.com/Zy-zz/spar/releases/tag/v0.2.0",
              "assets": [
                {
                  "name": "Spar-0.2.0-ios-release-unsigned.ipa",
                  "browser_download_url": "https://github.com/Zy-zz/spar/releases/download/v0.2.0/Spar-0.2.0-ios-release-unsigned.ipa",
                  "size": 3700000
                },
                {
                  "name": "Spar-0.2.0-android-release.apk",
                  "browser_download_url": "https://github.com/Zy-zz/spar/releases/download/v0.2.0/Spar-0.2.0-android-release.apk",
                  "size": 72000000
                }
              ]
            }
        """.trimIndent()
        val info = SparUpdater.parseRelease(json)
        assertEquals("0.2.0", info.version)
        assertEquals("v0.2.0", info.tag)
        assertEquals("", info.notes)
        assertEquals("https://github.com/Zy-zz/spar/releases/download/v0.2.0/Spar-0.2.0-android-release.apk", info.apkUrl)
        assertEquals(72000000L, info.apkSize)
    }

    @Test
    fun parseReleaseRejectsInsecureUrls() {
        val json = """
            {
              "tag_name": "v0.2.0",
              "html_url": "http://example.com/release",
              "assets": [
                {
                  "name": "Spar.apk",
                  "browser_download_url": "http://example.com/Spar.apk",
                  "size": 1234
                }
              ]
            }
        """.trimIndent()
        val info = SparUpdater.parseRelease(json)
        assertNull(info.apkUrl)
        assertEquals(SparUpdater.RELEASES_URL, info.pageUrl)
    }
}
