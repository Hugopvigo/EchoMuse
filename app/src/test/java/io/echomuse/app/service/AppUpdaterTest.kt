package io.echomuse.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneOffset

class AppUpdaterTest {
    @Test
    fun versionComparisonWorks() {
        assertTrue(AppUpdater.isNewer("2.1.0", "2.0.0"))
        assertTrue(AppUpdater.isNewer("2.1.1", "2.1.0"))
        assertFalse(AppUpdater.isNewer("2.1.0", "2.1.0"))
        assertFalse(AppUpdater.isNewer("2.0.9", "2.1.0"))
        assertNull(AppUpdater.parseVersion("2.1"))
    }

    @Test
    fun parseReleaseExtractsApkAndSums() {
        val json = """
            {
              "tag_name": "v2.1.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-29T03:00:00Z",
              "assets": [
                {"name": "echomuse-v2.1.0.apk", "browser_download_url": "https://github.com/Hugopvigo/EchoMuse/releases/download/v2.1.0/echomuse-v2.1.0.apk"},
                {"name": "SHA256SUMS", "browser_download_url": "https://github.com/Hugopvigo/EchoMuse/releases/download/v2.1.0/SHA256SUMS"}
              ]
            }
        """.trimIndent()
        val rel = AppUpdater.parseRelease(json, ZoneOffset.UTC)
        assertNotNull(rel)
        assertEquals("2.1.0", rel!!.version)
        assertEquals("echomuse-v2.1.0.apk", rel.apkName)
        assertEquals("2026-12-29", rel.date)
    }

    @Test
    fun checksumForMatchesExactFilename() {
        val hash = "a".repeat(64)
        val sums = "$hash  echomuse-v2.1.0.apk\n"
        assertEquals(hash, AppUpdater.checksumFor(sums, "echomuse-v2.1.0.apk"))
        assertNull(AppUpdater.checksumFor(sums, "other.apk"))
    }

    @Test
    fun autoDueTriggersOncePerDayAtTargetHour() {
        assertTrue(AppUpdater.autoDue(3, LocalTime.of(3, 15), "2026-12-28", "2026-12-29"))
        assertFalse(AppUpdater.autoDue(3, LocalTime.of(3, 15), "2026-12-29", "2026-12-29"))
        assertFalse(AppUpdater.autoDue(3, LocalTime.of(4, 0), "2026-12-28", "2026-12-29"))
        assertFalse(AppUpdater.autoDue(AppUpdater.OFF, LocalTime.of(3, 0), null, "2026-12-29"))
    }
}
