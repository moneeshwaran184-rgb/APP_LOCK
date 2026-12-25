package dev.quietlock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

class HttpsUpdateTransport(private val cacheDir: File) : UpdateTransport {
    private val maxRedirects = 3
    private val maxMetadataBytes = 64 * 1024

    override fun fetchMetadata(url: String): TransportResult<String> {
        return try {
            val conn = openHttps(url, connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
                ?: return TransportResult.Failure("Update metadata URL must use HTTPS.")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return TransportResult.HttpError(code, "HTTP $code")
                }
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(4096)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        total += read
                        if (total > maxMetadataBytes) {
                            return TransportResult.Failure("Update metadata response is unexpectedly large.")
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
                TransportResult.Success(String(bytes, Charsets.UTF_8))
            } finally {
                conn.disconnect()
            }
        } catch (_: UnknownHostException) {
            TransportResult.Offline("No internet connection.")
        } catch (_: SSLException) {
            TransportResult.Failure("Secure connection could not be established.")
        } catch (e: IOException) {
            TransportResult.Offline(e.message ?: "Unable to reach update server.")
        } catch (e: Exception) {
            TransportResult.Failure(e.message ?: "Update check failed.")
        }
    }

    override fun downloadApk(
        url: String,
        expectedSha256: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): TransportResult<DownloadedApk> {
        if (!UpdatePolicy.isValidHttpsUrl(url)) {
            return TransportResult.Failure("Download URL must use HTTPS.")
        }
        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        // Clean previous downloads to keep cache tidy.
        updatesDir.listFiles()?.forEach { runCatching { it.delete() } }
        val tempFile = File(updatesDir, "quietlock-update.apk.part")
        val finalFile = File(updatesDir, "quietlock-update.apk")

        return try {
            val conn = openHttps(url, connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
                ?: return TransportResult.Failure("Download URL must use HTTPS.")
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return TransportResult.HttpError(code, "HTTP $code")
                }
                val contentLength = conn.contentLengthLong
                if (contentLength > UpdatePolicy.MAX_APK_BYTES) {
                    return TransportResult.Failure("APK exceeds maximum allowed download size.")
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var totalRead = 0L
                conn.inputStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            totalRead += read
                            if (totalRead > UpdatePolicy.MAX_APK_BYTES) {
                                throw IOException("Downloaded file exceeded maximum allowed size.")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            onProgress(totalRead, contentLength)
                        }
                        output.fd.sync()
                    }
                }
                val actualSha = UpdatePolicy.bytesToHex(digest.digest())
                if (!actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
                    tempFile.delete()
                    return TransportResult.Failure("Downloaded APK checksum did not match the release metadata.")
                }
                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.delete()
                    return TransportResult.Failure("Could not save downloaded update.")
                }
                TransportResult.Success(DownloadedApk(finalFile.absolutePath, actualSha, totalRead))
            } finally {
                conn.disconnect()
            }
        } catch (_: UnknownHostException) {
            tempFile.delete()
            TransportResult.Offline("No internet connection.")
        } catch (_: SSLException) {
            tempFile.delete()
            TransportResult.Failure("Secure download connection failed.")
        } catch (e: IOException) {
            tempFile.delete()
            TransportResult.Offline(e.message ?: "Download failed.")
        } catch (e: Exception) {
            tempFile.delete()
            TransportResult.Failure(e.message ?: "Download failed.")
        }
    }

    private fun openHttps(
        initialUrl: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int
    ): HttpsURLConnection? {
        var current = initialUrl.trim()
        repeat(maxRedirects + 1) {
            if (!UpdatePolicy.isValidHttpsUrl(current)) return null
            val connection = (URL(current).openConnection() as? HttpsURLConnection) ?: return null
            connection.instanceFollowRedirects = false
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json, application/vnd.android.package-archive")
            val code = connection.responseCode
            if (code in setOf(
                    HttpURLConnection.HTTP_MOVED_PERM,
                    HttpURLConnection.HTTP_MOVED_TEMP,
                    HttpURLConnection.HTTP_SEE_OTHER,
                    307,
                    308
                )
            ) {
                val location = connection.getHeaderField("Location") ?: run {
                    connection.disconnect()
                    return null
                }
                connection.disconnect()
                current = try {
                    URI(current).resolve(location).toString()
                } catch (_: Exception) {
                    return null
                }
            } else {
                return connection
            }
        }
        return null
    }
}

object AndroidUpdateInstaller {
    const val PREF_AUTO_CHECK = "auto_update_check"
    const val PREF_LAST_CHECK_MS = "update_last_check_ms"
    const val PREF_DISMISSED_CODE = "update_dismissed_version_code"

    fun cleanupCache(context: Context) {
        val dir = File(context.cacheDir, "updates")
        if (dir.exists()) {
            dir.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun verifyApkFile(context: Context, apkFile: File, downloadedSha256: String, expectedSha256: String): ApkVerificationResult {
        val pm = context.packageManager
        val installedInfo = getInstalledPackageInfo(pm, context.packageName)
            ?: return ApkVerificationResult.Failed("Could not inspect installed QuietLock signature.")
        val installedVersionCode = getVersionCodeCompat(installedInfo)
        val installedCerts = getCertSha256Set(installedInfo)

        val archiveInfo = getArchivePackageInfo(pm, apkFile.absolutePath)
            ?: return ApkVerificationResult.Failed("Downloaded file is not a valid Android package.")
        val archiveVersionCode = getVersionCodeCompat(archiveInfo)
        val archiveCerts = getCertSha256Set(archiveInfo)

        return UpdatePolicy.verifyDownloadedApk(
            expectedPackage = context.packageName,
            installedVersionCode = installedVersionCode,
            installedCertSha256 = installedCerts,
            expectedSha256 = expectedSha256,
            actualSha256 = downloadedSha256,
            apkPackage = archiveInfo.packageName,
            apkVersionCode = archiveVersionCode,
            apkCertSha256 = archiveCerts
        )
    }

    fun canRequestPackageInstalls(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun launchSystemInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    @Suppress("DEPRECATION")
    private fun getInstalledPackageInfo(pm: PackageManager, packageName: String): PackageInfo? =
        runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            pm.getPackageInfo(packageName, flags)
        }.getOrNull()

    @Suppress("DEPRECATION")
    private fun getArchivePackageInfo(pm: PackageManager, path: String): PackageInfo? =
        runCatching {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                PackageManager.GET_SIGNATURES
            }
            pm.getPackageArchiveInfo(path, flags)
        }.getOrNull()

    @Suppress("DEPRECATION")
    private fun getVersionCodeCompat(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun getCertSha256Set(info: PackageInfo): Set<String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners
            else signingInfo.signingCertificateHistory
        } else {
            info.signatures ?: return emptySet()
        }
        return signatures.map { sig ->
            digest.reset()
            UpdatePolicy.bytesToHex(digest.digest(sig.toByteArray()))
        }.toSet()
    }
}
