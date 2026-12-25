package dev.quietlock

import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val validSha = "5ecc30310567fddeaf3cb1f2fe4b799a2a40d8bf1c3bf0a1c1d42b46e17a1038"
    private val otherSha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    private val certSha = "3ad5fdda9f1eb488f5fcbc0e6c04037abe83944cbf4f3a89113b8b2b28c0d3d8"
    private val otherCertSha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    private val validUrl = "https://releases.quietlock.app/version.json"
    private val validApkUrl = "https://releases.quietlock.app/downloads/QuietLock-1.1.0.apk"

    private fun sampleJson(
        versionName: String = "1.1.0",
        versionCode: String = "2",
        apkUrl: String = validApkUrl,
        sha256: String = validSha,
        releaseDate: String = "2026-12-25",
        releaseNotes: String = "Improved keypad layout and performance."
    ) = """
        {
          "versionName": "$versionName",
          "versionCode": $versionCode,
          "apkUrl": "$apkUrl",
          "sha256": "$sha256",
          "releaseDate": "$releaseDate",
          "releaseNotes": "$releaseNotes",
          "extra": { "nested": [1, 2, 3], "note": "ignored" }
        }
    """.trimIndent()

    private class FakeTransport(
        private val metadataResult: TransportResult<String>,
        private val downloadResult: TransportResult<DownloadedApk> = TransportResult.Offline("unused")
    ) : UpdateTransport {
        var metadataCalls = 0
        override fun fetchMetadata(url: String): TransportResult<String> {
            metadataCalls++
            return metadataResult
        }

        override fun downloadApk(
            url: String,
            expectedSha256: String,
            onProgress: (Long, Long) -> Unit
        ): TransportResult<DownloadedApk> = downloadResult
    }

    @Test fun parsesValidMetadataWithExtraNestedFields() {
        val meta = UpdatePolicy.parseMetadata(sampleJson(releaseNotes = "Line 1\\n\\\"quoted\\\""))
        assertNotNull(meta)
        assertEquals("1.1.0", meta!!.versionName)
        assertEquals(2, meta.versionCode)
        assertEquals(validApkUrl, meta.apkUrl)
        assertEquals(validSha, meta.sha256)
        assertEquals("2026-12-25", meta.releaseDate)
        assertEquals("Line 1\n\"quoted\"", meta.releaseNotes)
    }

    @Test fun rejectsMalformedOrIncompleteMetadata() {
        assertNull(UpdatePolicy.parseMetadata(""))
        assertNull(UpdatePolicy.parseMetadata("not json"))
        assertNull(UpdatePolicy.parseMetadata("""{"versionName":"1.1"}"""))
        assertNull(UpdatePolicy.parseMetadata(sampleJson(versionCode = "0")))
        assertNull(UpdatePolicy.parseMetadata(sampleJson(versionCode = "-2")))
        assertNull(UpdatePolicy.parseMetadata(sampleJson(versionCode = "1.5")))
        assertNull(UpdatePolicy.parseMetadata("""{"versionName":"1.1","versionCode":2,"apkUrl":"$validApkUrl","sha256":"$validSha"} trailing"""))
    }

    @Test fun enforcesStrictHttpsAndDetectsPlaceholderHosts() {
        assertTrue(UpdatePolicy.isValidHttpsUrl(validUrl))
        assertFalse(UpdatePolicy.isValidHttpsUrl("http://releases.quietlock.app/version.json"))
        assertFalse(UpdatePolicy.isValidHttpsUrl("file:///sdcard/version.json"))
        assertFalse(UpdatePolicy.isValidHttpsUrl("https://user:pass@releases.quietlock.app/version.json"))
        assertFalse(UpdatePolicy.isValidHttpsUrl(""))

        assertFalse(UpdatePolicy.isConfiguredUpdateUrl("https://example.com/version.json"))
        assertFalse(UpdatePolicy.isConfiguredUpdateUrl("https://sub.example.com/version.json"))
        assertFalse(UpdatePolicy.isConfiguredUpdateUrl("https://localhost/version.json"))
        assertTrue(UpdatePolicy.isConfiguredUpdateUrl(validUrl))
    }

    @Test fun throttlesAutomaticChecksTo24HoursAndRespectsToggle() {
        val day = UpdatePolicy.DEFAULT_CHECK_INTERVAL_MS
        assertFalse(UpdatePolicy.shouldCheckAutomatically(false, 0L, 1_000_000L))
        assertTrue(UpdatePolicy.shouldCheckAutomatically(true, 0L, 1_000_000L))
        assertFalse(UpdatePolicy.shouldCheckAutomatically(true, 10_000L, 10_000L + day - 1L))
        assertTrue(UpdatePolicy.shouldCheckAutomatically(true, 10_000L, 10_000L + day))
    }

    @Test fun evaluatesVersionCodeAndDismissalProperly() {
        val newer = UpdateMetadata("1.1.0", 2, validApkUrl, validSha, "2026-12-25", "Fixes")
        val same = newer.copy(versionCode = 1)
        val older = newer.copy(versionCode = 1)
        val insecure = newer.copy(apkUrl = "http://releases.quietlock.app/app.apk")
        val badHash = newer.copy(sha256 = "REPLACE_WITH_REAL_APK_SHA256")

        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.evaluateUpdate(1, same, 0, false))
        assertEquals(UpdateDecision.UpToDate, UpdatePolicy.evaluateUpdate(2, older, 0, false))
        assertTrue(UpdatePolicy.evaluateUpdate(1, insecure, 0, true) is UpdateDecision.Invalid)
        assertTrue(UpdatePolicy.evaluateUpdate(1, badHash, 0, true) is UpdateDecision.Invalid)
        assertTrue(UpdatePolicy.evaluateUpdate(1, newer, 2, false) is UpdateDecision.Dismissed)
        assertTrue(UpdatePolicy.evaluateUpdate(1, newer, 2, true) is UpdateDecision.Available)
        assertTrue(UpdatePolicy.evaluateUpdate(1, newer, 0, false) is UpdateDecision.Available)
    }

    @Test fun neverShowsUpdateDialogOverPinOrUnlockScreens() {
        val meta = UpdateMetadata("1.1.0", 2, validApkUrl, validSha, "2026-12-25", "")
        assertFalse(UpdatePolicy.shouldShowUpdateDialog(false, true, false, false, meta))
        assertFalse(UpdatePolicy.shouldShowUpdateDialog(true, false, false, false, meta))
        assertFalse(UpdatePolicy.shouldShowUpdateDialog(true, true, true, false, meta))
        assertFalse(UpdatePolicy.shouldShowUpdateDialog(true, true, false, true, meta))
        assertFalse(UpdatePolicy.shouldShowUpdateDialog(true, true, false, false, null))
        assertTrue(UpdatePolicy.shouldShowUpdateDialog(true, true, false, false, meta))
    }

    @Test fun verifiesApkChecksumPackageVersionAndSigningCertificate() {
        val ok = UpdatePolicy.verifyDownloadedApk(
            expectedPackage = "dev.quietlock",
            installedVersionCode = 1L,
            installedCertSha256 = setOf(certSha),
            expectedSha256 = validSha,
            actualSha256 = validSha.uppercase(),
            apkPackage = "dev.quietlock",
            apkVersionCode = 2L,
            apkCertSha256 = setOf(certSha.uppercase())
        )
        assertEquals(ApkVerificationResult.Verified, ok)

        assertTrue(
            UpdatePolicy.verifyDownloadedApk(
                "dev.quietlock", 1L, setOf(certSha), validSha, otherSha, "dev.quietlock", 2L, setOf(certSha)
            ) is ApkVerificationResult.Failed
        )
        assertTrue(
            UpdatePolicy.verifyDownloadedApk(
                "dev.quietlock", 1L, setOf(certSha), validSha, validSha, "com.other.app", 2L, setOf(certSha)
            ) is ApkVerificationResult.Failed
        )
        assertTrue(
            UpdatePolicy.verifyDownloadedApk(
                "dev.quietlock", 2L, setOf(certSha), validSha, validSha, "dev.quietlock", 2L, setOf(certSha)
            ) is ApkVerificationResult.Failed
        )
        assertTrue(
            UpdatePolicy.verifyDownloadedApk(
                "dev.quietlock", 1L, setOf(certSha), validSha, validSha, "dev.quietlock", 2L, setOf(otherCertSha)
            ) is ApkVerificationResult.Failed
        )
        assertTrue(
            UpdatePolicy.verifyDownloadedApk(
                "dev.quietlock", 1L, emptySet(), validSha, validSha, "dev.quietlock", 2L, setOf(certSha)
            ) is ApkVerificationResult.Failed
        )
    }

    @Test fun onlineUpdateAvailableAndUpToDateFlows() {
        val online = FakeTransport(TransportResult.Success(sampleJson(versionCode = "2")))
        val manager = UpdateManager(online)
        val available = manager.checkForUpdates(validUrl, 1, true, 0L, 0, 1_000L, false)
        assertTrue(available is CheckOutcome.UpdateAvailable)
        assertEquals(1, online.metadataCalls)

        val upToDate = manager.checkForUpdates(validUrl, 2, true, 0L, 0, 1_000L, true)
        assertEquals(CheckOutcome.UpToDate, upToDate)
        assertEquals(2, online.metadataCalls)
    }

    @Test fun offlineAndServerFailureDoNotRetryOrThrow() {
        val offline = FakeTransport(TransportResult.Offline("No internet connection"))
        val offlineOutcome = UpdateManager(offline).checkForUpdates(validUrl, 1, true, 0L, 0, 1_000L, false)
        assertTrue(offlineOutcome is CheckOutcome.Offline)
        assertEquals(1, offline.metadataCalls)

        val http500 = FakeTransport(TransportResult.HttpError(500, "Server error"))
        val httpOutcome = UpdateManager(http500).checkForUpdates(validUrl, 1, true, 0L, 0, 1_000L, true)
        assertTrue(httpOutcome is CheckOutcome.Failed)
        assertEquals(1, http500.metadataCalls)

        val corrupt = FakeTransport(TransportResult.Success("{broken"))
        val corruptOutcome = UpdateManager(corrupt).checkForUpdates(validUrl, 1, true, 0L, 0, 1_000L, true)
        assertTrue(corruptOutcome is CheckOutcome.Failed)
        assertEquals(1, corrupt.metadataCalls)
    }

    @Test fun autoCheckDisabledAndPlaceholderHostNeverHitNetwork() {
        val transport = FakeTransport(TransportResult.Success(sampleJson()))
        val manager = UpdateManager(transport)

        assertEquals(CheckOutcome.Skipped, manager.checkForUpdates(validUrl, 1, false, 0L, 0, 1_000L, false))
        assertEquals(CheckOutcome.Skipped, manager.checkForUpdates(validUrl, 1, true, 1_000L, 0, 5_000L, false))
        assertEquals(CheckOutcome.NotConfigured, manager.checkForUpdates("https://example.com/version.json", 1, true, 0L, 0, 1_000L, true))
        assertEquals(0, transport.metadataCalls)

        val manual = manager.checkForUpdates(validUrl, 1, false, 1_000L, 2, 5_000L, true)
        assertTrue(manual is CheckOutcome.UpdateAvailable)
        assertEquals(1, transport.metadataCalls)
    }

    @Test fun bytesToHexFormatsLowercaseDigest() {
        assertEquals("000a1bff", UpdatePolicy.bytesToHex(byteArrayOf(0x00, 0x0a, 0x1b, 0xff.toByte())))
    }
}
