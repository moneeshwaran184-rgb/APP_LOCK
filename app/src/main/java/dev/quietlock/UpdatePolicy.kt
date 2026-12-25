package dev.quietlock

import java.net.URI

data class UpdateMetadata(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val sha256: String,
    val releaseDate: String,
    val releaseNotes: String
)

sealed class UpdateDecision {
    data object UpToDate : UpdateDecision()
    data class Available(val metadata: UpdateMetadata) : UpdateDecision()
    data class Dismissed(val metadata: UpdateMetadata) : UpdateDecision()
    data class Invalid(val reason: String) : UpdateDecision()
}

sealed class TransportResult<out T> {
    data class Success<T>(val value: T) : TransportResult<T>()
    data class Offline(val reason: String) : TransportResult<Nothing>()
    data class HttpError(val code: Int, val reason: String) : TransportResult<Nothing>()
    data class Failure(val reason: String) : TransportResult<Nothing>()
}

sealed class CheckOutcome {
    data object Skipped : CheckOutcome()
    data object NotConfigured : CheckOutcome()
    data object UpToDate : CheckOutcome()
    data class UpdateAvailable(val metadata: UpdateMetadata) : CheckOutcome()
    data class UpdateDismissed(val metadata: UpdateMetadata) : CheckOutcome()
    data class Offline(val reason: String) : CheckOutcome()
    data class Failed(val reason: String) : CheckOutcome()
}

sealed class ApkVerificationResult {
    data object Verified : ApkVerificationResult()
    data class Failed(val reason: String) : ApkVerificationResult()
}

interface UpdateTransport {
    fun fetchMetadata(url: String): TransportResult<String>
    fun downloadApk(
        url: String,
        expectedSha256: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): TransportResult<DownloadedApk>
}

data class DownloadedApk(
    val path: String,
    val sha256: String,
    val sizeBytes: Long
)

object UpdatePolicy {
    const val DEFAULT_CHECK_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
    const val MAX_APK_BYTES: Long = 100L * 1024L * 1024L

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val PLACEHOLDER_HOSTS = setOf("example.com", "www.example.com", "localhost")

    fun isValidHttpsUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            uri.scheme?.equals("https", ignoreCase = true) == true &&
                !uri.host.isNullOrBlank() &&
                uri.userInfo == null
        } catch (_: Exception) {
            false
        }
    }

    fun isConfiguredUpdateUrl(raw: String): Boolean {
        if (!isValidHttpsUrl(raw)) return false
        return try {
            val host = URI(raw.trim()).host?.lowercase() ?: return false
            host !in PLACEHOLDER_HOSTS && !host.endsWith(".example.com")
        } catch (_: Exception) {
            false
        }
    }

    fun isValidSha256Hex(value: String): Boolean = SHA256_REGEX.matches(value.trim())

    fun shouldCheckAutomatically(
        autoCheckEnabled: Boolean,
        lastCheckedMs: Long,
        nowMs: Long,
        intervalMs: Long = DEFAULT_CHECK_INTERVAL_MS
    ): Boolean {
        if (!autoCheckEnabled) return false
        if (lastCheckedMs <= 0L) return true
        val elapsed = nowMs - lastCheckedMs
        return elapsed >= intervalMs
    }

    fun evaluateUpdate(
        installedVersionCode: Int,
        metadata: UpdateMetadata,
        dismissedVersionCode: Int,
        isManualCheck: Boolean
    ): UpdateDecision {
        if (metadata.versionCode <= installedVersionCode) {
            return UpdateDecision.UpToDate
        }
        if (metadata.versionName.isBlank()) {
            return UpdateDecision.Invalid("Update metadata is missing a version name.")
        }
        if (!isValidHttpsUrl(metadata.apkUrl)) {
            return UpdateDecision.Invalid("Update download link must use HTTPS.")
        }
        if (!isValidSha256Hex(metadata.sha256)) {
            return UpdateDecision.Invalid("Update metadata is missing a valid SHA-256 checksum.")
        }
        if (!isManualCheck && metadata.versionCode == dismissedVersionCode) {
            return UpdateDecision.Dismissed(metadata)
        }
        return UpdateDecision.Available(metadata)
    }

    fun shouldShowUpdateDialog(
        isConfigured: Boolean,
        isAuthenticated: Boolean,
        isUnlockScreen: Boolean,
        isOtherDialogVisible: Boolean,
        available: UpdateMetadata?
    ): Boolean =
        isConfigured && isAuthenticated && !isUnlockScreen && !isOtherDialogVisible && available != null

    fun verifyDownloadedApk(
        expectedPackage: String,
        installedVersionCode: Long,
        installedCertSha256: Set<String>,
        expectedSha256: String,
        actualSha256: String,
        apkPackage: String?,
        apkVersionCode: Long,
        apkCertSha256: Set<String>
    ): ApkVerificationResult {
        if (!isValidSha256Hex(expectedSha256) || !actualSha256.equals(expectedSha256.trim(), ignoreCase = true)) {
            return ApkVerificationResult.Failed("Downloaded file checksum did not match the release metadata.")
        }
        if (apkPackage != expectedPackage) {
            return ApkVerificationResult.Failed("Downloaded package identity does not match QuietLock.")
        }
        if (apkVersionCode <= installedVersionCode) {
            return ApkVerificationResult.Failed("Downloaded APK is not newer than the installed version.")
        }
        val normalizedInstalled = installedCertSha256.map { it.lowercase() }.toSet()
        val normalizedApk = apkCertSha256.map { it.lowercase() }.toSet()
        if (normalizedInstalled.isEmpty() || normalizedApk.isEmpty() || normalizedApk != normalizedInstalled) {
            return ApkVerificationResult.Failed("Downloaded APK is not signed with the same QuietLock release certificate.")
        }
        return ApkVerificationResult.Verified
    }

    fun bytesToHex(bytes: ByteArray): String {
        val chars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = chars[v ushr 4]
            out[i * 2 + 1] = chars[v and 0x0F]
        }
        return String(out)
    }

    /**
     * Parses a flat JSON metadata object without relying on Android's org.json runtime stub
     * so unit tests execute identically on the JVM and on Android devices.
     */
    fun parseMetadata(json: String): UpdateMetadata? {
        val fields = parseFlatJsonObject(json) ?: return null
        val versionName = (fields["versionName"] as? String)?.trim().orEmpty()
        val versionCode = when (val raw = fields["versionCode"]) {
            is Long -> if (raw in 1L..Int.MAX_VALUE.toLong()) raw.toInt() else return null
            else -> return null
        }
        val apkUrl = (fields["apkUrl"] as? String)?.trim().orEmpty()
        val sha256 = (fields["sha256"] as? String)?.trim()?.lowercase().orEmpty()
        val releaseDate = (fields["releaseDate"] as? String)?.trim().orEmpty()
        val releaseNotes = (fields["releaseNotes"] as? String)?.trim().orEmpty()
        if (versionName.isEmpty() || apkUrl.isEmpty() || sha256.isEmpty()) return null
        return UpdateMetadata(
            versionName = versionName,
            versionCode = versionCode,
            apkUrl = apkUrl,
            sha256 = sha256,
            releaseDate = releaseDate,
            releaseNotes = releaseNotes
        )
    }

    private fun parseFlatJsonObject(input: String): Map<String, Any?>? {
        val s = input.trim()
        if (s.length < 2 || s[0] != '{' || s[s.length - 1] != '}') return null
        var i = 1
        val result = mutableMapOf<String, Any?>()

        fun skipWs() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\n' || s[i] == '\r' || s[i] == '\t')) i++
        }

        fun readString(): String? {
            if (i >= s.length || s[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val ch = s[i++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) return null
                        when (val esc = s[i++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) return null
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> return null
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            return null
        }

        fun skipBalanced(open: Char, close: Char): Boolean {
            var depth = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '"') {
                    if (readString() == null) return false
                    continue
                }
                i++
                if (ch == open) depth++
                else if (ch == close) {
                    depth--
                    if (depth == 0) return true
                }
            }
            return false
        }

        fun readValue(): Pair<Boolean, Any?> {
            skipWs()
            if (i >= s.length) return false to null
            return when (s[i]) {
                '"' -> {
                    val v = readString() ?: return false to null
                    true to v
                }
                '-', in '0'..'9' -> {
                    val start = i
                    if (s[i] == '-') i++
                    while (i < s.length && s[i] in '0'..'9') i++
                    var isFloat = false
                    if (i < s.length && s[i] == '.') {
                        isFloat = true
                        i++
                        while (i < s.length && s[i] in '0'..'9') i++
                    }
                    if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                        isFloat = true
                        i++
                        if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                        while (i < s.length && s[i] in '0'..'9') i++
                    }
                    val token = s.substring(start, i)
                    if (isFloat) true to token.toDoubleOrNull()
                    else {
                        val parsed = token.toLongOrNull() ?: return false to null
                        true to parsed
                    }
                }
                't' -> if (s.startsWith("true", i)) { i += 4; true to true } else false to null
                'f' -> if (s.startsWith("false", i)) { i += 5; true to false } else false to null
                'n' -> if (s.startsWith("null", i)) { i += 4; true to null } else false to null
                '{' -> if (skipBalanced('{', '}')) true to null else false to null
                '[' -> if (skipBalanced('[', ']')) true to null else false to null
                else -> false to null
            }
        }

        skipWs()
        if (i < s.length && s[i] == '}') return result

        while (i < s.length) {
            skipWs()
            val key = readString() ?: return null
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++
            val (ok, value) = readValue()
            if (!ok) return null
            result[key] = value
            skipWs()
            if (i >= s.length) return null
            when (s[i]) {
                ',' -> i++
                '}' -> {
                    i++
                    skipWs()
                    return if (i == s.length) result else null
                }
                else -> return null
            }
        }
        return null
    }
}

class UpdateManager(private val transport: UpdateTransport) {
    fun checkForUpdates(
        metadataUrl: String,
        installedVersionCode: Int,
        autoCheckEnabled: Boolean,
        lastCheckedMs: Long,
        dismissedVersionCode: Int,
        nowMs: Long,
        isManualCheck: Boolean
    ): CheckOutcome {
        if (!UpdatePolicy.isConfiguredUpdateUrl(metadataUrl)) {
            return CheckOutcome.NotConfigured
        }
        if (!isManualCheck && !UpdatePolicy.shouldCheckAutomatically(autoCheckEnabled, lastCheckedMs, nowMs)) {
            return CheckOutcome.Skipped
        }
        val response = transport.fetchMetadata(metadataUrl)
        val body = when (response) {
            is TransportResult.Success -> response.value
            is TransportResult.Offline -> return CheckOutcome.Offline(response.reason)
            is TransportResult.HttpError -> return CheckOutcome.Failed("Update server returned HTTP ${response.code}.")
            is TransportResult.Failure -> return CheckOutcome.Failed(response.reason)
        }
        val metadata = UpdatePolicy.parseMetadata(body)
            ?: return CheckOutcome.Failed("Update information could not be read.")
        return when (val decision = UpdatePolicy.evaluateUpdate(installedVersionCode, metadata, dismissedVersionCode, isManualCheck)) {
            UpdateDecision.UpToDate -> CheckOutcome.UpToDate
            is UpdateDecision.Available -> CheckOutcome.UpdateAvailable(decision.metadata)
            is UpdateDecision.Dismissed -> CheckOutcome.UpdateDismissed(decision.metadata)
            is UpdateDecision.Invalid -> CheckOutcome.Failed(decision.reason)
        }
    }
}
