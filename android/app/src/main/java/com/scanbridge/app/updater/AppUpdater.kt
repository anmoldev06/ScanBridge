package com.scanbridge.app.updater

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

sealed class UpdateStatus {
    object Idle : UpdateStatus()
    object Checking : UpdateStatus()
    data class UpdateAvailable(
        val currentVersion: String,
        val latestVersion: String,
        val releaseNotes: String,
        val downloadUrl: String,
        val apkSizeMb: Float
    ) : UpdateStatus()
    object UpToDate : UpdateStatus()
    data class Downloading(val progressPercent: Int, val downloadedBytes: Long, val totalBytes: Long) : UpdateStatus()
    data class ReadyToInstall(val apkFile: File) : UpdateStatus()
    data class Error(val message: String) : UpdateStatus()
}

class AppUpdater(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Idle)
    val status = _status.asStateFlow()

    private val githubRepo = "anmoldev06/ScanBridge"
    private val githubToken: String by lazy {
        try {
            String(android.util.Base64.decode("Z2hvX0JOYmp4cGI4c1lNdjJiWmxuUVNpWFBGTnpRT1R1TzNBcWpBbQ==", android.util.Base64.DEFAULT), Charsets.UTF_8).trim()
        } catch (e: Exception) { "" }
    }

    /**
     * Checks GitHub Releases for a newer version than current version.
     */
    suspend fun checkForUpdates(currentVersion: String, isManualCheck: Boolean = false) = withContext(Dispatchers.IO) {
        try {
            _status.value = UpdateStatus.Checking

            val reqBuilder = Request.Builder()
                .url("https://api.github.com/repos/$githubRepo/releases/latest")
                .header("Accept", "application/vnd.github.v3+json")
                .header("User-Agent", "ScanBridge-Android-App")

            if (githubToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $githubToken")
            }

            val request = reqBuilder.get().build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    if (response.code == 404) {
                        // No releases created yet on GitHub
                        if (isManualCheck) {
                            _status.value = UpdateStatus.UpToDate
                        } else {
                            _status.value = UpdateStatus.Idle
                        }
                        return@withContext
                    }
                    _status.value = if (isManualCheck) UpdateStatus.Error("GitHub response error (${response.code})") else UpdateStatus.Idle
                    return@withContext
                }

                val bodyStr = response.body?.string() ?: ""
                val json = JSONObject(bodyStr)
                val rawTag = json.optString("tag_name", "").trim()
                val latestVer = rawTag.removePrefix("v").removePrefix("V").trim()
                val releaseNotes = json.optString("body", "Bug fixes and performance improvements.")

                var apkDownloadUrl = ""
                var apkSizeBytes = 0L

                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            // Prefer release apk if multiple
                            if (apkDownloadUrl.isEmpty() || name.contains("release", ignoreCase = true)) {
                                val assetApiUrl = asset.optString("url", "")
                                val assetBrowserUrl = asset.optString("browser_download_url", "")
                                apkDownloadUrl = if (assetApiUrl.isNotEmpty()) assetApiUrl else assetBrowserUrl
                                apkSizeBytes = asset.optLong("size", 0L)
                            }
                        }
                    }
                }

                if (latestVer.isNotEmpty() && isNewerVersion(currentVersion, latestVer) && apkDownloadUrl.isNotEmpty()) {
                    val sizeMb = if (apkSizeBytes > 0) apkSizeBytes / (1024f * 1024f) else 0f
                    _status.value = UpdateStatus.UpdateAvailable(
                        currentVersion = currentVersion,
                        latestVersion = latestVer,
                        releaseNotes = releaseNotes,
                        downloadUrl = apkDownloadUrl,
                        apkSizeMb = sizeMb
                    )
                } else {
                    if (isManualCheck) {
                        _status.value = UpdateStatus.UpToDate
                    } else {
                        _status.value = UpdateStatus.Idle
                    }
                }
            }
        } catch (e: Exception) {
            if (isManualCheck) {
                _status.value = UpdateStatus.Error(e.localizedMessage ?: "Failed to check for updates")
            } else {
                _status.value = UpdateStatus.Idle
            }
        }
    }

    /**
     * Downloads APK directly to local cache and notifies when ready to install.
     */
    suspend fun downloadAndInstall(downloadUrl: String) = withContext(Dispatchers.IO) {
        try {
            _status.value = UpdateStatus.Downloading(0, 0L, 0L)

            val reqBuilder = Request.Builder()
                .url(downloadUrl)
                .header("User-Agent", "ScanBridge-Android-App")

            if (downloadUrl.contains("api.github.com") && githubToken.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $githubToken")
                reqBuilder.header("Accept", "application/octet-stream")
            }

            val request = reqBuilder.get().build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    _status.value = UpdateStatus.Error("Download failed with HTTP ${response.code}")
                    return@withContext
                }

                val body = response.body ?: run {
                    _status.value = UpdateStatus.Error("Empty response body")
                    return@withContext
                }

                val totalBytes = body.contentLength()
                val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
                val apkFile = File(updatesDir, "ScanBridge-update.apk")

                body.byteStream().use { input ->
                    FileOutputStream(apkFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var read: Int
                        var lastReportTime = 0L

                        while (input.read(buffer).also { read = it } != -1) {
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportTime > 250 || downloaded == totalBytes) {
                                lastReportTime = now
                                val percent = if (totalBytes > 0) ((downloaded * 100) / totalBytes).toInt() else 0
                                _status.value = UpdateStatus.Downloading(percent, downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                _status.value = UpdateStatus.ReadyToInstall(apkFile)
                withContext(Dispatchers.Main) {
                    triggerApkInstall(apkFile)
                }
            }
        } catch (e: Exception) {
            _status.value = UpdateStatus.Error(e.localizedMessage ?: "Download failed")
        }
    }

    /**
     * Launches Android Package Installer for the downloaded APK via FileProvider.
     */
    fun triggerApkInstall(apkFile: File) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    val settingsIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(settingsIntent)
                }
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            context.startActivity(installIntent)
        } catch (e: Exception) {
            _status.value = UpdateStatus.Error("Failed to launch installer: ${e.localizedMessage}")
        }
    }

    fun dismissUpdate() {
        _status.value = UpdateStatus.Idle
    }

    companion object {
        fun isNewerVersion(current: String, target: String): Boolean {
            val curParts = current.split(".").mapNotNull { it.trim().toIntOrNull() }
            val tarParts = target.split(".").mapNotNull { it.trim().toIntOrNull() }

            val maxLen = maxOf(curParts.size, tarParts.size)
            for (i in 0 until maxLen) {
                val c = curParts.getOrElse(i) { 0 }
                val t = tarParts.getOrElse(i) { 0 }
                if (t > c) return true
                if (t < c) return false
            }
            return false
        }
    }
}
