package com.cobragolem.hikmahwaqt

import android.content.Context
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

data class AzanAudioStatus(
    val normalFileName: String?,
    val fajrFileName: String?
)

object AzanAudioRepository {
    private const val REPO_OWNER = "cobragolem-tech"
    private const val REPO_NAME = "hikmahstore-android"
    private const val INDEX_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/hikmah-waqt/azan-sound/index.json"
    private const val RAW_BASE =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/hikmah-waqt/azan-sound"

    private const val PREFS = "hikmah_waqt_azan_cache"
    private const val KEY_NORMAL_NAME = "normal_name"
    private const val KEY_FAJR_NAME = "fajr_name"

    private val AUDIO_EXTS = listOf(".mp3", ".m4a", ".ogg", ".wav", ".aac", ".opus", ".flac")

    private fun isAudioFile(name: String): Boolean {
        val low = name.lowercase(Locale.US)
        return AUDIO_EXTS.any { low.endsWith(it) }
    }

    private fun azanDir(context: Context): File {
        val d = File(context.filesDir, "azan_audio")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun getLocalAzanFile(context: Context, isFajr: Boolean): File? {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedName = sp.getString(if (isFajr) KEY_FAJR_NAME else KEY_NORMAL_NAME, null)
        if (savedName.isNullOrBlank()) return null
        val prefix = if (isFajr) "fajr_" else "normal_"
        val f = File(azanDir(context), prefix + savedName)
        return if (f.exists() && f.length() > 1024L) f else null
    }

    fun getCachedStatus(context: Context): AzanAudioStatus {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val nFile = getLocalAzanFile(context, false)
        val fFile = getLocalAzanFile(context, true)
        return AzanAudioStatus(
            normalFileName = if (nFile != null) sp.getString(KEY_NORMAL_NAME, null) else null,
            fajrFileName = if (fFile != null) sp.getString(KEY_FAJR_NAME, null) else null
        )
    }

    private fun httpGetString(urlStr: String, timeoutMs: Int = 8000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.1")
                setRequestProperty("Cache-Control", "no-cache")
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

    private fun discoverAudioFromApi(subFolder: String): Pair<String, String>? {
        val apiUrl = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/hikmah-waqt/azan-sound/$subFolder?ref=main"
        val raw = httpGetString(apiUrl) ?: return null
        return try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val type = o.optString("type", "")
                val name = o.optString("name", "")
                val dl = o.optString("download_url", "")
                if (type == "file" && isAudioFile(name) && dl.isNotBlank()) {
                    return Pair(name, dl)
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun syncOneFolder(context: Context, subFolder: String, isFajr: Boolean, indexObj: JSONObject?) {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = if (isFajr) KEY_FAJR_NAME else KEY_NORMAL_NAME
        val prefix = if (isFajr) "fajr_" else "normal_"

        var foundName: String? = null
        var foundUrl: String? = null

        /* 1. Try fast zero-rate-limit index.json */
        val arr = indexObj?.optJSONArray(subFolder)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val fn = arr.optString(i, "")
                if (isAudioFile(fn)) {
                    foundName = fn
                    val enc = URLEncoder.encode(fn, "UTF-8").replace("+", "%20")
                    foundUrl = "$RAW_BASE/$subFolder/$enc"
                    break
                }
            }
        }

        /* 2. Fallback to GitHub Contents API (works instantly even before bot runs!) */
        if (foundName == null) {
            val apiHit = discoverAudioFromApi(subFolder)
            if (apiHit != null) {
                foundName = apiHit.first
                foundUrl = apiHit.second
            }
        }

        /* If folder is empty on GitHub -> clear cached file so app falls back to system Alarm/Ringtone */
        if (foundName == null || foundUrl == null) {
            azanDir(context).listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
            sp.edit().remove(key).apply()
            return
        }

        val targetFile = File(azanDir(context), prefix + foundName)
        if (targetFile.exists() && targetFile.length() > 1024L && sp.getString(key, null) == foundName) {
            return // Already cached locally!
        }

        /* Download audio file cleanly to offline storage */
        try {
            val conn = (URL(foundUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 12000
                readTimeout = 30000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahWaqt-Android/1.1")
            }
            if (conn.responseCode in 200..299) {
                val tmp = File(azanDir(context), "${prefix}tmp_dl")
                conn.inputStream.use { inp ->
                    FileOutputStream(tmp).use { out ->
                        inp.copyTo(out, 16384)
                    }
                }
                conn.disconnect()
                if (tmp.length() > 1024L) {
                    azanDir(context).listFiles()?.filter { it.name.startsWith(prefix) && it != tmp }?.forEach { it.delete() }
                    tmp.renameTo(targetFile)
                    sp.edit().putString(key, foundName).apply()
                } else {
                    tmp.delete()
                }
            } else {
                conn.disconnect()
            }
        } catch (_: Exception) {}
    }

    fun syncFromGitHubBlocking(context: Context): AzanAudioStatus {
        val rawIndex = httpGetString("$INDEX_URL?t=${System.currentTimeMillis()}")
        val indexObj = try { if (!rawIndex.isNullOrBlank()) JSONObject(rawIndex) else null } catch (_: Exception) { null }
        syncOneFolder(context, "normal-azan", false, indexObj)
        syncOneFolder(context, "fajr-azan", true, indexObj)
        return getCachedStatus(context)
    }
}

