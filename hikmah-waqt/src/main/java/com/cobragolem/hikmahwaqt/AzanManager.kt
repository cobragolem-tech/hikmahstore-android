package com.cobragolem.hikmahwaqt

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class RemoteAzanItem(
    val fileName: String,
    val displayName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val isFajr: Boolean
) {
    fun sizeLabel(): String {
        if (sizeBytes <= 0L) return "MP3"
        return if (sizeBytes >= 1024L * 1024L) {
            String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.0f KB", sizeBytes / 1024.0)
        }
    }
}

object AzanManager {
    private const val REPO_OWNER = "cobragolem-tech"
    private const val REPO_NAME = "hikmahstore-android"
    private const val AZAN_FOLDER = "hikmah-waqt/azan-sound"
    private const val INDEX_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$AZAN_FOLDER/index.json"
    private const val CONTENTS_API =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/$AZAN_FOLDER?ref=main"

    const val DEFAULT_ID = "default"

    private var previewPlayer: MediaPlayer? = null
    private var previewPlayingId: String? = null

    fun getAzanDir(context: Context): File {
        val dir = File(context.filesDir, "azans")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLocalFile(context: Context, fileName: String): File = File(getAzanDir(context), fileName)

    fun isDownloaded(context: Context, fileName: String): Boolean {
        val f = getLocalFile(context, fileName)
        return f.exists() && f.length() > 1024L
    }

    fun deleteDownloaded(context: Context, fileName: String, isFajr: Boolean) {
        val f = getLocalFile(context, fileName)
        if (f.exists()) f.delete()
        val prefs = WaqtPrefs(context)
        if (isFajr && prefs.selectedFajrAzan == fileName) {
            prefs.selectedFajrAzan = DEFAULT_ID
        } else if (!isFajr && prefs.selectedNormalAzan == fileName) {
            prefs.selectedNormalAzan = DEFAULT_ID
        }
        if (previewPlayingId == fileName) stopPreview()
    }

    /* Check if bundled default MP3 exists in res/raw/ (merged automatically at GitHub build time!) */
    fun getBundledDefaultRawId(context: Context, isFajr: Boolean): Int {
        val preferred = if (isFajr) "default_fajr_azan" else "default_azan"
        val resId = context.resources.getIdentifier(preferred, "raw", context.packageName)
        if (resId != 0) return resId
        /* Fallback to normal default_azan if fajr default wasn't uploaded yet */
        val fallback = context.resources.getIdentifier("default_azan", "raw", context.packageName)
        return fallback
    }

    fun resolveAudioSource(context: Context, isFajr: Boolean): Pair<File?, Int> {
        val prefs = WaqtPrefs(context)
        val sel = if (isFajr) prefs.selectedFajrAzan else prefs.selectedNormalAzan
        if (sel != DEFAULT_ID) {
            val f = getLocalFile(context, sel)
            if (f.exists() && f.length() > 1024L) {
                return Pair(f, 0)
            } else {
                /* File was deleted -> revert cleanly to default */
                if (isFajr) prefs.selectedFajrAzan = DEFAULT_ID else prefs.selectedNormalAzan = DEFAULT_ID
            }
        }
        return Pair(null, getBundledDefaultRawId(context, isFajr))
    }

    fun isPreviewing(id: String): Boolean = (previewPlayingId == id && previewPlayer?.isPlaying == true)

    fun stopPreview() {
        try {
            previewPlayer?.stop()
            previewPlayer?.release()
        } catch (_: Exception) {}
        previewPlayer = null
        previewPlayingId = null
    }

    fun togglePreview(context: Context, id: String, isFajr: Boolean, onStateChange: () -> Unit) {
        if (isPreviewing(id)) {
            stopPreview()
            onStateChange()
            return
        }
        stopPreview()
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
            }
            if (id == DEFAULT_ID) {
                val rawId = getBundledDefaultRawId(context, isFajr)
                if (rawId != 0) {
                    val afd = context.resources.openRawResourceFd(rawId)
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    afd.close()
                } else {
                    val uri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    mp.setDataSource(context, uri)
                }
            } else {
                val f = getLocalFile(context, id)
                if (!f.exists()) {
                    mp.release()
                    onStateChange()
                    return
                }
                mp.setDataSource(f.absolutePath)
            }
            mp.setOnCompletionListener {
                stopPreview()
                onStateChange()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopPreview()
                onStateChange()
                true
            }
            mp.prepare()
            mp.start()
            previewPlayer = mp
            previewPlayingId = id
            onStateChange()
        } catch (_: Exception) {
            stopPreview()
            onStateChange()
        }
    }

    private fun prettifyName(fileName: String): String {
        return fileName.substringBeforeLast(".")
            .replace("-", " ")
            .replace("_", " ")
            .split(" ")
            .filter { it.isNotBlank() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    private fun isAudioFile(name: String): Boolean {
        val low = name.lowercase(Locale.US)
        return low.endsWith(".mp3") || low.endsWith(".ogg") || low.endsWith(".m4a") || low.endsWith(".wav")
    }

    private fun isDefaultBuiltInFile(name: String): Boolean {
        val low = name.lowercase(Locale.US)
        return low == "default-azan.mp3" || low == "default-fajr-azan.mp3"
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.3")
            }
            if (conn.responseCode in 200..299) {
                val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                conn.disconnect()
                raw
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    /* Fetches all extra downloadable Azans from GitHub hikmah-waqt/azan-sound/ */
    fun fetchRemoteAzans(forFajr: Boolean): List<RemoteAzanItem> {
        val list = ArrayList<RemoteAzanItem>()
        val seen = HashSet<String>()

        /* 1. Try zero-rate-limit index.json first */
        val idxRaw = httpGet("$INDEX_URL?t=${System.currentTimeMillis()}")
        if (!idxRaw.isNullOrBlank()) {
            try {
                val trim = idxRaw.trim()
                if (trim.startsWith("{")) {
                    val obj = JSONObject(trim)
                    val arr = obj.optJSONArray(if (forFajr) "fajr" else "normal")
                        ?: obj.optJSONArray("files")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.get(i)
                            val fname: String
                            val sz: Long
                            if (item is JSONObject) {
                                fname = item.optString("name", "")
                                sz = item.optLong("size", 0L)
                            } else {
                                fname = item.toString()
                                sz = 0L
                            }
                            if (!isAudioFile(fname) || isDefaultBuiltInFile(fname)) continue
                            val itemIsFajr = fname.lowercase(Locale.US).contains("fajr")
                            if (itemIsFajr != forFajr) continue
                            if (!seen.add(fname)) continue
                            val enc = URLEncoder.encode(fname, "UTF-8").replace("+", "%20")
                            val dl = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$AZAN_FOLDER/$enc"
                            list.add(RemoteAzanItem(fname, prettifyName(fname), dl, sz, itemIsFajr))
                        }
                    }
                } else if (trim.startsWith("[")) {
                    val arr = JSONArray(trim)
                    for (i in 0 until arr.length()) {
                        val fname = arr.optString(i, "")
                        if (!isAudioFile(fname) || isDefaultBuiltInFile(fname)) continue
                        val itemIsFajr = fname.lowercase(Locale.US).contains("fajr")
                        if (itemIsFajr != forFajr) continue
                        if (!seen.add(fname)) continue
                        val enc = URLEncoder.encode(fname, "UTF-8").replace("+", "%20")
                        val dl = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$AZAN_FOLDER/$enc"
                        list.add(RemoteAzanItem(fname, prettifyName(fname), dl, 0L, itemIsFajr))
                    }
                }
            } catch (_: Exception) {}
        }

        /* 2. Fallback: live GitHub Contents API (auto-discovers any .mp3 immediately!) */
        if (list.isEmpty()) {
            val apiRaw = httpGet(CONTENTS_API)
            if (!apiRaw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(apiRaw)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optString("type") != "file") continue
                        val fname = o.optString("name", "")
                        if (!isAudioFile(fname) || isDefaultBuiltInFile(fname)) continue
                        val itemIsFajr = fname.lowercase(Locale.US).contains("fajr")
                        if (itemIsFajr != forFajr) continue
                        if (!seen.add(fname)) continue
                        val dl = o.optString("download_url", "")
                        val sz = o.optLong("size", 0L)
                        if (dl.isNotBlank()) {
                            list.add(RemoteAzanItem(fname, prettifyName(fname), dl, sz, itemIsFajr))
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        return list
    }

    fun downloadAzan(context: Context, item: RemoteAzanItem): Boolean {
        return try {
            val conn = (URL(item.downloadUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 25000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.3")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return false
            }
            val tmp = File(getAzanDir(context), "${item.fileName}.tmp")
            conn.inputStream.use { inp ->
                FileOutputStream(tmp).use { out ->
                    inp.copyTo(out)
                }
            }
            conn.disconnect()
            if (tmp.length() < 1024L) {
                tmp.delete()
                return false
            }
            val dest = getLocalFile(context, item.fileName)
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
            true
        } catch (_: Exception) {
            false
        }
    }
}

