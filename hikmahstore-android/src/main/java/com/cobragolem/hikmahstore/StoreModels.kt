package com.cobragolem.hikmahstore

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class StoreSelfUpdate(
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val sizeLabel: String,
    val apkUrl: String,
    val changelog: String
)

data class FreshDropBanner(
    val appId: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val gradientStart: String,
    val gradientEnd: String
)

data class StoreAppItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: String,
    val developer: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val sizeLabel: String,
    val rating: String,
    val tag: String,
    val accentHex: String,
    val iconUrl: String,
    val status: String,
    val screenshotsFolder: String,
    val apkUrl: String,
    val whatsNew: String,
    val description: String,
    val platforms: List<String>
) {
    fun isAvailable(): Boolean = status == "available" && apkUrl.isNotBlank()
}

data class StoreCatalog(
    val storeName: String,
    val updatedAt: String,
    val selfUpdate: StoreSelfUpdate?,
    val freshDrop: FreshDropBanner?,
    val apps: List<StoreAppItem>
)

object CatalogRepository {
    private const val REPO_OWNER = "cobragolem-tech"
    private const val REPO_NAME = "hikmahstore-android"
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/catalog.json"
    private const val SCREENSHOTS_INDEX_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/screenshots/index.json"

    private const val PREFS_NAME = "hikmah_store_prefs"
    private const val KEY_CACHED_JSON = "cached_catalog_json"

    /* In-memory session cache for discovered screenshot URLs per folder */
    private val screenshotCache = mutableMapOf<String, List<String>>()

    /* Zero pre-defined or fake apps — everything is 100% auto-fetched from GitHub */
    private val EMPTY_FALLBACK_JSON = """
    {
      "storeName": "Hikmah Store (Android)",
      "updatedAt": "",
      "apps": []
    }
    """.trimIndent()

    private fun httpGetString(urlStr: String, timeoutMs: Int = 8000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("User-Agent", "HikmahStore-Android/1.2")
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

    private fun isImageFile(name: String): Boolean {
        val low = name.lowercase()
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp")
    }

    fun clearScreenshotCache() {
        screenshotCache.clear()
    }

    fun fetchAppScreenshots(folderName: String): List<String> {
        if (folderName.isBlank()) return emptyList()
        screenshotCache[folderName]?.let { return it }

        val urls = ArrayList<String>()

        /* Primary: zero-rate-limit raw index.json */
        val indexRaw = httpGetString(SCREENSHOTS_INDEX_URL)
        if (!indexRaw.isNullOrBlank()) {
            try {
                val root = JSONObject(indexRaw)
                val arr = root.optJSONArray(folderName)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val file = arr.optString(i, "")
                        if (isImageFile(file)) {
                            val enc = URLEncoder.encode(file, "UTF-8").replace("+", "%20")
                            urls.add("https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/screenshots/$folderName/$enc")
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        /* Fallback: live GitHub Contents API (discovers ANY filename instantly) */
        if (urls.isEmpty()) {
            val apiUrl = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/screenshots/$folderName?ref=main"
            val apiRaw = httpGetString(apiUrl)
            if (!apiRaw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(apiRaw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val type = obj.optString("type", "")
                        val name = obj.optString("name", "")
                        val dl = obj.optString("download_url", "")
                        if (type == "file" && isImageFile(name) && dl.isNotBlank()) {
                            urls.add(dl)
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        screenshotCache[folderName] = urls
        return urls
    }

    fun loadCachedOrEmpty(context: Context): StoreCatalog {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_CACHED_JSON, null)
        if (!cached.isNullOrBlank()) {
            try {
                return parseCatalog(cached)
            } catch (_: Exception) {}
        }
        return parseCatalog(EMPTY_FALLBACK_JSON)
    }

    fun fetchRemoteCatalog(context: Context): StoreCatalog? {
        val bust = "$CATALOG_URL?t=${System.currentTimeMillis()}"
        val raw = httpGetString(bust, 9000) ?: return null
        return try {
            val parsed = parseCatalog(raw)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_JSON, raw)
                .apply()
            clearScreenshotCache()
            parsed
        } catch (_: Exception) {
            null
        }
    }

    fun parseCatalog(jsonStr: String): StoreCatalog {
        val root = JSONObject(jsonStr)
        val storeName = root.optString("storeName", "Hikmah Store (Android)")
        val updatedAt = root.optString("updatedAt", "")

        val selfObj = root.optJSONObject("storeSelfUpdate")
        val selfUpdate = if (selfObj != null) {
            StoreSelfUpdate(
                packageName = selfObj.optString("packageName", "com.cobragolem.hikmahstore.android"),
                versionName = selfObj.optString("versionName", "1.2.0"),
                versionCode = selfObj.optInt("versionCode", 3),
                sizeLabel = selfObj.optString("sizeLabel", "5.6 MB"),
                apkUrl = selfObj.optString("apkUrl", ""),
                changelog = selfObj.optString("changelog", "")
            )
        } else null

        val fdObj = root.optJSONObject("freshDrop")
        val freshDrop = if (fdObj != null) {
            FreshDropBanner(
                appId = fdObj.optString("appId", ""),
                badge = fdObj.optString("badge", "Fresh drop • Hikma Foundation"),
                title = fdObj.optString("title", ""),
                subtitle = fdObj.optString("subtitle", ""),
                gradientStart = fdObj.optString("gradientStart", "#1D4ED8"),
                gradientEnd = fdObj.optString("gradientEnd", "#0EA5E9")
            )
        } else null

        val apps = ArrayList<StoreAppItem>()
        val arr = root.optJSONArray("apps")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pList = ArrayList<String>()
                val pArr = o.optJSONArray("platforms")
                if (pArr != null) {
                    for (j in 0 until pArr.length()) pList.add(pArr.getString(j))
                }
                if (pList.isEmpty()) pList.add("Android")
                val idVal = o.optString("id", "app_$i")
                val defaultIconUrl =
                    "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/$idVal/icon.png"
                apps.add(
                    StoreAppItem(
                        id = idVal,
                        name = o.optString("name", "Hikmah App"),
                        subtitle = o.optString("subtitle", ""),
                        category = o.optString("category", "Utilities"),
                        developer = o.optString("developer", "Hikma Foundation"),
                        packageName = o.optString("packageName", ""),
                        versionName = o.optString("versionName", "1.0.0"),
                        versionCode = o.optInt("versionCode", 1),
                        sizeLabel = o.optString("sizeLabel", "4 MB"),
                        rating = o.optString("rating", "5.0"),
                        tag = o.optString("tag", ""),
                        accentHex = o.optString("accentHex", "#1E88E5"),
                        iconUrl = o.optString("iconUrl", defaultIconUrl).ifBlank { defaultIconUrl },
                        status = o.optString("status", "available"),
                        screenshotsFolder = o.optString("screenshotsFolder", idVal),
                        apkUrl = o.optString("apkUrl", ""),
                        whatsNew = o.optString("whatsNew", ""),
                        description = o.optString("description", ""),
                        platforms = pList
                    )
                )
            }
        }
        return StoreCatalog(storeName, updatedAt, selfUpdate, freshDrop, apps)
    }
}

