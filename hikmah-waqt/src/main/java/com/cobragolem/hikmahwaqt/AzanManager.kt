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
    val storageKey: String,   // e.g. "normal__makkah-azan.mp3"
    val fileName: String,     // e.g. "makkah-azan.mp3"
    val displayName: String,  // e.g. "Makkah Azan"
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
    private const val AZAN_ROOT = "hikmah-waqt/azan-sound"
    private const val NORMAL_SUB = "normal-azan"
    private const val FAJR_SUB = "fajr-azan"
    private const val INDEX_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$AZAN_ROOT/index.json"

    const val DEFAULT_ID = "default"

    private var previewPlayer: MediaPlayer? = null
    private var previewPlayingId: String? = null

    fun getAzanDir(context: Context): File {
        val dir = File(context.filesDir, "azans")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getLocalFile(context: Context, storageKey: String): File = File(getAzanDir(context), storageKey)

    fun isDownloaded(context: Context, storageKey: String): Boolean {
        val f = getLocalFile(context, storageKey)
        return f.exists() && f.length() > 1024L
    }

    fun deleteDownloaded(context: Context, storageKey: String, isFajr: Boolean) {
        val f = getLocalFile(context, storageKey)
        if (f.exists()) f.delete()
        val prefs = WaqtPrefs(context)
        if (isFajr && prefs.selectedFajrAzan == storageKey) {
            prefs.selectedFajrAzan = DEFAULT_ID
        } else if (!isFajr && prefs.selectedNormalAzan == storageKey) {
            prefs.selectedNormalAzan = DEFAULT_ID
        }
        if (previewPlayingId == storageKey) stopPreview()
    }

    fun formatSelectedLabel(selectedId: String, isFajr: Boolean): String {
        if (selectedId == DEFAULT_ID) {
            return if (isFajr) "Default Fajr Azan (Offline Built-in)" else "Default Azan (Offline Built-in)"
        }
        val clean = selectedId.removePrefix("normal__").removePrefix("fajr__")
        return prettifyName(clean)
    }

    /* Check if bundled default MP3 exists in res/raw/ (hardcoded & auto-bundled at build time!) */
    fun getBundledDefaultRawId(context: Context, isFajr: Boolean): Int {
        val preferred = if (isFajr) "default_fajr_azan" else "default_azan"
        val resId = context.resources.getIdentifier(preferred, "raw", context.packageName)
        if (resId != 0) return resId
        return context.resources.getIdentifier("default_azan", "raw", context.packageName)
    }

    fun resolveAudioSource(context: Context, isFajr: Boolean): Pair<File?, Int> {
        val prefs = WaqtPrefs(context)
        val sel = if (isFajr) prefs.selectedFajrAzan else prefs.selectedNormalAzan
        if (sel != DEFAULT_ID) {
            val f = getLocalFile(context, sel)
            if (f.exists() && f.length() > 1024L) {
                return Pair(f, 0)
            } else {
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

    private fun encodePathSegments(relPath: String): String {
        return relPath.split("/").filter { it.isNotBlank() }
            .joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    }

    private fun httpGet(urlStr: String): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 10000
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.3.1")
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

    /*
     * Fetches extra downloadable Azans from GitHub:
     *  - Normal Azan: hikmah-waqt/azan-sound/normal-azan/ (and root non-fajr files)
     *  - Fajr Azan  : hikmah-waqt/azan-sound/fajr-azan/   (and root *fajr* files)
     * Excludes default-azan.mp3 & default-fajr-azan.mp3 since they are hardcoded offline inside APK!
     */
    fun fetchRemoteAzans(forFajr: Boolean): List<RemoteAzanItem> {
        val list = ArrayList<RemoteAzanItem>()
        val seen = HashSet<String>()
        val prefix = if (forFajr) "fajr__" else "normal__"
        val subFolder = if (forFajr) FAJR_SUB else NORMAL_SUB

        val addEntry: (String, String, Long) -> Unit = { fname, dlUrl, sz ->
            if (isAudioFile(fname) && !isDefaultBuiltInFile(fname) && dlUrl.isNotBlank()) {
                val key = prefix + fname
                if (seen.add(key)) {
                    list.add(
                        RemoteAzanItem(
                            storageKey = key,
                            fileName = fname,
                            displayName = prettifyName(fname),
                            downloadUrl = dlUrl,
                            sizeBytes = sz,
                            isFajr = forFajr
                        )
                    )
                }
            }
        }

        /* 1. Primary: fast zero-rate-limit index.json */
        val idxRaw = httpGet("$INDEX_URL?t=${System.currentTimeMillis()}")
        if (!idxRaw.isNullOrBlank()) {
            try {
                val trim = idxRaw.trim()
                if (trim.startsWith("{")) {
                    val obj = JSONObject(trim)
                    val arr = obj.optJSONArray(if (forFajr) "fajr" else "normal")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.get(i)
                            val fname: String
                            val relPath: String
                            val sz: Long
                            if (item is JSONObject) {
                                fname = item.optString("name", "")
                                relPath = item.optString("path", "$subFolder/$fname")
                                sz = item.optLong("size", 0L)
                            } else {
                                val s = item.toString()
                                fname = s.substringAfterLast("/")
                                relPath = if (s.contains("/")) s else "$subFolder/$s"
                                sz = 0L
                            }
                            val dl = "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$AZAN_ROOT/${encodePathSegments(relPath)}"
                            addEntry(fname, dl, sz)
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        /* 2. Live GitHub Contents API for dedicated subfolder (`normal-azan` or `fajr-azan`) + root fallback */
        if (list.isEmpty()) {
            val apiSubUrl = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/$AZAN_ROOT/$subFolder?ref=main"
            val subRaw = httpGet(apiSubUrl)
            if (!subRaw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(subRaw)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optString("type") != "file") continue
                        addEntry(o.optString("name", ""), o.optString("download_url", ""), o.optLong("size", 0L))
                    }
                } catch (_: Exception) {}
            }

            /* Also scan root `hikmah-waqt/azan-sound/` in case any mp3 was uploaded directly to root */
            val apiRootUrl = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/$AZAN_ROOT?ref=main"
            val rootRaw = httpGet(apiRootUrl)
            if (!rootRaw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(rootRaw)
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        if (o.optString("type") != "file") continue
                        val fname = o.optString("name", "")
                        val nameIsFajr = fname.lowercase(Locale.US).contains("fajr")
                        if (nameIsFajr == forFajr) {
                            addEntry(fname, o.optString("download_url", ""), o.optLong("size", 0L))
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
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.3.1")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return false
            }
            val tmp = File(getAzanDir(context), "${item.storageKey}.tmp")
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
            val dest = getLocalFile(context, item.storageKey)
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
            true
        } catch (_: Exception) {
            false
        }
    }
}

