package com.ombhrum.fabushi

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidVersionTest {
    @Test
    fun newerSemanticVersionWinsEvenWithLowerBuildCode() {
        assertTrue(AndroidVersion.isNewer("1.0.5", 1, "1.0.4", 999_999))
        assertFalse(AndroidVersion.isNewer("1.0.3", 2_000_000, "1.0.4", 1))
    }

    @Test
    fun sameVersionUsesMonotonicAndroidVersionCode() {
        assertTrue(AndroidVersion.isNewer("1.0.4", 101, "1.0.4", 100))
        assertFalse(AndroidVersion.isNewer("1.0.4", 100, "1.0.4", 100))
    }

    @Test
    fun stableVersionSortsAfterPrerelease() {
        assertTrue(AndroidVersion.compare("2.0.0", "2.0.0-beta.4") > 0)
        assertTrue(AndroidVersion.compare("2.0.0-beta.10", "2.0.0-beta.2") > 0)
    }

    @Test
    fun v300MonotonicallySupersedesV280() {
        assertTrue(AndroidVersion.isNewer("3.0.0", 30000L, "2.8.0", 20800L))
        assertTrue(AndroidVersion.isNewer("v3.0.0", 30000L, "v2.8.0", 20800L))
        assertFalse(AndroidVersion.isNewer("2.8.0", 20800L, "3.0.0", 30000L))
    }

    @Test
    fun otaManifestValidatorAcceptsRenamedV300FabushiAndroidApk() {
        val sha = "a".repeat(64)
        val apkName = "Fabushi-Android-v3.0.0-githubRelease.apk"
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("repository", "fabushiandroid/fabushi-android")
            .put("tag", "v3.0.0")
            .put("version", "3.0.0")
            .put("versionCode", 30000)
            .put("apk", apkName)
            .put("sha256", sha)
            .put("size", 24_000_000)
        val assets = JSONArray().put(
            JSONObject()
                .put("name", apkName)
                .put("size", 24_000_000)
                .put(
                    "browser_download_url",
                    "https://github.com/fabushiandroid/fabushi-android/releases/download/v3.0.0/$apkName",
                ),
        )

        val candidate = AndroidUpdateValidator.parseReleaseManifest(
            manifest = manifest,
            expectedTag = "v3.0.0",
            currentVersion = "2.8.0",
            currentVersionCode = 20800L,
            assets = assets,
            notes = "v3.0.0 Single-Kernel Release",
            maxApkBytes = 768L * 1024L * 1024L,
        )
        assertNotNull(candidate)
        assertEquals("3.0.0", candidate!!.version)
        assertEquals(30000L, candidate.versionCode)
        assertEquals(apkName, candidate.apkName)

        // Untrusted repo rejected fail-closed
        val untrusted = AndroidUpdateValidator.parseReleaseManifest(
            manifest = JSONObject(manifest.toString()).put("repository", "evil/repo"),
            expectedTag = "v3.0.0",
            currentVersion = "2.8.0",
            currentVersionCode = 20800L,
            assets = assets,
            notes = null,
            maxApkBytes = 768L * 1024L * 1024L,
        )
        assertNull(untrusted)
    }

    @Test
    fun v310MonotonicallySupersedesV300AndPassesOtaValidator() {
        assertTrue(AndroidVersion.isNewer("3.1.0", 30100L, "3.0.0", 30000L))
        assertFalse(AndroidVersion.isNewer("3.0.0", 30000L, "3.1.0", 30100L))

        val sha = "b".repeat(64)
        val apkName = "Fabushi-Android-v3.1.0-githubRelease.apk"
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("repository", "fabu-android/fabushi-android")
            .put("tag", "v3.1.0")
            .put("version", "3.1.0")
            .put("versionCode", 30100)
            .put("apk", apkName)
            .put("sha256", sha)
            .put("size", 28_000_000)
        val assets = JSONArray().put(
            JSONObject()
                .put("name", apkName)
                .put("size", 28_000_000)
                .put(
                    "browser_download_url",
                    "https://github.com/fabu-android/fabushi-android/releases/download/v3.1.0/$apkName",
                ),
        )
        val candidate = AndroidUpdateValidator.parseReleaseManifest(
            manifest = manifest,
            expectedTag = "v3.1.0",
            currentVersion = "3.0.0",
            currentVersionCode = 30000L,
            assets = assets,
            notes = "v3.1.0 Desktop v2.60.2 Plugin System & Full Parity",
            maxApkBytes = 768L * 1024L * 1024L,
        )
        assertNotNull(candidate)
        assertEquals("3.1.0", candidate!!.version)
        assertEquals(30100L, candidate.versionCode)
    }

    @Test
    fun v320MonotonicallySupersedesV310AndPassesOtaValidator() {
        assertTrue(AndroidVersion.isNewer("3.2.0", 30200L, "3.1.0", 30100L))
        assertTrue(AndroidVersion.isNewer("v3.2.0", 30200L, "v3.1.0", 30100L))
        assertFalse(AndroidVersion.isNewer("3.1.0", 30100L, "3.2.0", 30200L))

        val sha = "c".repeat(64)
        val apkName = "Fabushi-Android-v3.2.0-githubRelease.apk"
        val manifest = JSONObject()
            .put("schemaVersion", 1)
            .put("repository", "fabushiandroid/fabushi-android")
            .put("tag", "v3.2.0")
            .put("version", "3.2.0")
            .put("versionCode", 30200)
            .put("apk", apkName)
            .put("sha256", sha)
            .put("size", 30_000_000)
        val assets = JSONArray().put(
            JSONObject()
                .put("name", apkName)
                .put("size", 30_000_000)
                .put(
                    "browser_download_url",
                    "https://github.com/fabushiandroid/fabushi-android/releases/download/v3.2.0/$apkName",
                ),
        )
        val candidate = AndroidUpdateValidator.parseReleaseManifest(
            manifest = manifest,
            expectedTag = "v3.2.0",
            currentVersion = "3.1.0",
            currentVersionCode = 30100L,
            assets = assets,
            notes = "v3.2.0 Desktop v2.64.0 刷一刷, 全球法布施 v1.6.7 & Web Apps Parity",
            maxApkBytes = 768L * 1024L * 1024L,
        )
        assertNotNull(candidate)
        assertEquals("3.2.0", candidate!!.version)
        assertEquals(30200L, candidate.versionCode)
        assertEquals(apkName, candidate.apkName)
    }
}
