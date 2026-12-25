package com.cobragolem.hikmahstore

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

enum class InstallState {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE
}

data class InstalledMeta(
    val state: InstallState,
    val installedVersionName: String? = null,
    val installedVersionCode: Long = 0L
)

object ApkInstaller {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val cancelFlags = mutableMapOf<String, AtomicBoolean>()

    @Suppress("DEPRECATION")
    fun getInstalledMeta(context: Context, packageName: String, latestVersionCode: Int): InstalledMeta {
        if (packageName.isBlank()) return InstalledMeta(InstallState.NOT_INSTALLED)
        return try {
            val info: PackageInfo = context.packageManager.getPackageInfo(packageName, 0)
            val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                info.versionCode.toLong()
            }
            val state = if (latestVersionCode > 0 && latestVersionCode.toLong() > vCode) {
                InstallState.UPDATE_AVAILABLE
            } else {
                InstallState.INSTALLED
            }
            InstalledMeta(state, info.versionName ?: "1.0", vCode)
        } catch (_: Exception) {
            InstalledMeta(InstallState.NOT_INSTALLED)
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val i = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
    }

    fun openInstalledApp(context: Context, packageName: String): Boolean {
        val launch = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return true
    }

    fun uninstallApp(context: Context, packageName: String) {
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun cancelDownload(appId: String) {
        cancelFlags[appId]?.set(true)
    }

    fun getApkCacheDir(context: Context): File {
        val dir = File(context.cacheDir, "apks")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getCacheSizeLabel(context: Context): String {
        val dir = getApkCacheDir(context)
        val bytes = dir.listFiles()?.sumOf { it.length() } ?: 0L
        return if (bytes < 1024L * 1024L) {
            String.format("%.1f KB", bytes / 1024.0)
        } else {
            String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    fun clearApkCache(context: Context) {
        getApkCacheDir(context).listFiles()?.forEach { it.delete() }
    }

    fun downloadAndInstall(
        context: Context,
        appId: String,
        apkUrl: String,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (file: File) -> Unit,
        onError: (message: String) -> Unit
    ) {
        val cancelled = AtomicBoolean(false)
        cancelFlags[appId] = cancelled

        Thread {
            var conn: HttpURLConnection? = null
            try {
                var currentUrl = apkUrl
                var redirects = 0
                while (redirects < 6) {
                    val c = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000
                        readTimeout = 30000
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "HikmahStore-Android/1.0")
                    }
                    val code = c.responseCode
                    if (code == HttpURLConnection.HTTP_MOVED_TEMP ||
                        code == HttpURLConnection.HTTP_MOVED_PERM ||
                        code == HttpURLConnection.HTTP_SEE_OTHER ||
                        code == 307 || code == 308
                    ) {
                        val next = c.getHeaderField("Location")
                        c.disconnect()
                        if (next.isNullOrBlank()) throw Exception("Empty redirect URL")
                        currentUrl = URL(URL(currentUrl), next).toString()
                        redirects++
                    } else {
                        conn = c
                        break
                    }
                }

                val activeConn = conn ?: throw Exception("Too many redirects")
                if (activeConn.responseCode !in 200..299) {
                    val errCode = activeConn.responseCode
                    activeConn.disconnect()
                    throw Exception("Server returned HTTP $errCode (Release APK not uploaded yet?)")
                }

                val totalBytes = activeConn.contentLengthLong
                val outFile = File(getApkCacheDir(context), "$appId.apk")
                if (outFile.exists()) outFile.delete()

                activeConn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(16384)
                        var downloaded = 0L
                        var lastUiUpdate = 0L
                        while (true) {
                            if (cancelled.get()) {
                                outFile.delete()
                                mainHandler.post { onError("Download cancelled") }
                                return@Thread
                            }
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 80L || (totalBytes > 0 && downloaded >= totalBytes)) {
                                lastUiUpdate = now
                                val pct = if (totalBytes > 0) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                                val dCopy = downloaded
                                mainHandler.post { onProgress(pct, dCopy, totalBytes) }
                            }
                        }
                    }
                }
                activeConn.disconnect()

                if (outFile.length() < 1024L) {
                    outFile.delete()
                    throw Exception("Downloaded APK appears incomplete")
                }

                mainHandler.post {
                    onComplete(outFile)
                    launchPackageInstaller(context, outFile)
                }
            } catch (e: Exception) {
                conn?.disconnect()
                mainHandler.post { onError(e.message ?: "Download failed") }
            } finally {
                cancelFlags.remove(appId)
            }
        }.start()
    }

    fun launchPackageInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}

