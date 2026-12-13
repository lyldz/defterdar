package com.example.defterdar.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class AppReleaseInfo(
    val tag: String = "",
    val versionName: String = "",
    val versionCode: Int = 0,
    val releaseNotes: String = "",
    val apkName: String = "",
    val apkSize: Long = 0L,
    val hasApk: Boolean = false,
    val publishedAt: String = "",
    val downloadPath: String = ""
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    NEEDS_INSTALL_PERMISSION,
    ERROR
}

data class UpdaterStatus(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val release: AppReleaseInfo? = null,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val apkFile: File? = null,
    val message: String = "",
    val lastCheckedAtMs: Long = 0L
)

object UpdateManager {
    private const val PREFS_NAME = "defterdar_prefs"
    private const val KEY_LAST_NOTIFIED_VERSION = "last_notified_version_code"

    fun isUpdateAvailable(info: AppReleaseInfo): Boolean {
        return info.versionCode > com.example.defterdar.BuildConfig.VERSION_CODE &&
            info.hasApk &&
            info.downloadPath.isNotBlank()
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else "${bytes / 1024} KB"
    }

    fun getLastNotifiedVersion(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_LAST_NOTIFIED_VERSION, 0)
    }

    fun markVersionNotified(context: Context, versionCode: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LAST_NOTIFIED_VERSION, versionCode)
            .apply()
    }

    private fun safeApkName(release: AppReleaseInfo): String {
        return release.apkName.ifBlank { "defterdar-${release.tag}.apk" }
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
    }

    private fun parseDetailMessage(text: String): String {
        return try {
            JSONObject(text).optString("detail", "").trim()
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun fetchLatestRelease(baseUrl: String, force: Boolean = false): Result<AppReleaseInfo> =
        withContext(Dispatchers.IO) {
            try {
                val cleanBase = baseUrl.trim().trimEnd('/')
                val url = URL("$cleanBase/api/app/latest-release${if (force) "?force=true" else ""}")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", "application/json")
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val text = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() } } ?: ""
                conn.disconnect()

                if (code !in 200..299) {
                    val detail = parseDetailMessage(text)
                    val friendly = when {
                        code == 404 && detail.equals("Not Found", ignoreCase = true) ->
                            "Sunucudaki Defterdar API eski sürümde (HTTP 404). Sunucuda git pull yapıp servisi yeniden başlatın."
                        detail.isNotBlank() -> detail
                        else -> "Sürüm kontrolü başarısız (HTTP $code)"
                    }
                    return@withContext Result.failure(Exception(friendly))
                }

                val obj = JSONObject(text)
                val info = AppReleaseInfo(
                    tag = obj.optString("tag"),
                    versionName = obj.optString("version_name"),
                    versionCode = obj.optInt("version_code", 0),
                    releaseNotes = obj.optString("release_notes"),
                    apkName = obj.optString("apk_name"),
                    apkSize = obj.optLong("apk_size", 0L),
                    hasApk = obj.optBoolean("has_apk", false),
                    publishedAt = obj.optString("published_at"),
                    downloadPath = obj.optString("download_path")
                )
                Result.success(info)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Result.failure(Exception("Güncelleme sunucusuna ulaşılamadı: ${e.message ?: "Ağ hatası"}"))
            }
        }

    fun verifyApkArchive(context: Context, apkFile: File, expectedMinVersionCode: Int): Result<Unit> {
        if (!apkFile.isFile || apkFile.length() < 100_000L) {
            return Result.failure(Exception("İndirilen APK dosyası eksik veya çok küçük."))
        }
        val header = ByteArray(4)
        val headerLen = runCatching { apkFile.inputStream().use { it.read(header) } }.getOrDefault(0)
        val isZip = headerLen == 4 &&
            header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
        if (!isZip) {
            return Result.failure(Exception("İndirilen dosya geçerli bir APK arşivi değil."))
        }

        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } ?: return Result.failure(Exception("APK paketi okunamadı veya bozuk."))

        if (pkgInfo.packageName != context.packageName) {
            return Result.failure(Exception("APK paket kimliği uyuşmuyor (${pkgInfo.packageName})."))
        }
        val pkgVersion = PackageInfoCompat.getLongVersionCode(pkgInfo)
        if (expectedMinVersionCode > 0 && pkgVersion < expectedMinVersionCode.toLong()) {
            return Result.failure(Exception("APK sürümü beklenenden eski ($pkgVersion < $expectedMinVersionCode)."))
        }
        return Result.success(Unit)
    }

    fun getCachedVerifiedApk(context: Context, release: AppReleaseInfo): File? {
        val updatesDir = File(context.filesDir, "updates")
        if (!updatesDir.isDirectory) return null
        val candidate = File(updatesDir, safeApkName(release))
        if (!candidate.isFile) return null
        if (release.apkSize > 0L && candidate.length() != release.apkSize) return null
        return if (verifyApkArchive(context, candidate, release.versionCode).isSuccess) candidate else null
    }

    suspend fun downloadApk(
        context: Context,
        baseUrl: String,
        release: AppReleaseInfo,
        onProgress: (progress: Float, downloaded: Long, total: Long) -> Unit,
        onVerifying: () -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.filesDir, "updates").apply { mkdirs() }
        val safeName = safeApkName(release)
        val outFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")
        var conn: HttpURLConnection? = null

        try {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val path = release.downloadPath.ifBlank { "/api/app/download-apk/${release.tag}" }
            val url = URL("$cleanBase$path")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = 15_000
                readTimeout = 90_000
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                val errText = conn.errorStream?.let {
                    BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
                } ?: ""
                val detail = parseDetailMessage(errText)
                val msg = if (detail.isNotBlank()) detail else "APK indirilemedi (HTTP $code)"
                return@withContext Result.failure(Exception(msg))
            }

            val expectedSha256 = conn.getHeaderField("X-APK-SHA256")?.trim()?.lowercase(Locale.US).orEmpty()
            val headerContentLength = conn.contentLengthLong
            val totalBytes = headerContentLength.takeIf { it > 0L } ?: release.apkSize
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            partFile.delete()
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(32 * 1024)
                    var read: Int
                    var lastReport = 0L
                    while (input.read(buf).also { read = it } != -1) {
                        currentCoroutineContext().ensureActive()
                        output.write(buf, 0, read)
                        digest.update(buf, 0, read)
                        downloaded += read
                        if (downloaded - lastReport >= 64 * 1024 || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastReport = downloaded
                            val p = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                            onProgress(p, downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            onVerifying()
            val expectedLen = headerContentLength.takeIf { it > 0L } ?: release.apkSize
            if (expectedLen > 0L && downloaded != expectedLen) {
                runCatching { partFile.delete() }
                return@withContext Result.failure(
                    Exception("APK dosyası eksik indirildi (${formatFileSize(downloaded)} / ${formatFileSize(expectedLen)}).")
                )
            }

            if (expectedSha256.isNotBlank()) {
                val actualSha256 = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                if (actualSha256 != expectedSha256) {
                    runCatching { partFile.delete() }
                    return@withContext Result.failure(Exception("APK bütünlük doğrulaması (SHA-256) başarısız oldu."))
                }
            }

            val verifyRes = verifyApkArchive(context, partFile, release.versionCode)
            if (verifyRes.isFailure) {
                runCatching { partFile.delete() }
                return@withContext Result.failure(
                    verifyRes.exceptionOrNull() ?: Exception("APK paketi doğrulanamadı.")
                )
            }

            updatesDir.listFiles()?.forEach { f ->
                if (f != partFile) runCatching { f.delete() }
            }
            if (!partFile.renameTo(outFile)) {
                partFile.copyTo(outFile, overwrite = true)
                runCatching { partFile.delete() }
            }

            onProgress(1f, outFile.length(), outFile.length())
            Result.success(outFile)
        } catch (e: Exception) {
            runCatching { partFile.delete() }
            if (e is CancellationException) throw e
            Result.failure(Exception("APK indirme hatası: ${e.message ?: "Bilinmeyen hata"}"))
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    fun launchApkInstaller(context: Context, apkFile: File): Result<Unit> {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            }
            context.startActivity(intent)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(Exception("Kurulum ekranı açılamadı: ${e.message ?: "Bilinmeyen hata"}"))
        }
    }
}
