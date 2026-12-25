package com.cobragolem.hikmahstore

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class StoreSelfUpdate(
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val sizeLabel: String,
    val apkUrl: String,
    val changelog: String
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
    val iconType: String,
    val status: String, // "available" or "coming_soon"
    val apkUrl: String,
    val whatsNew: String,
    val description: String,
    val platforms: List<String>
) {
    fun isAvailable(): Boolean = status == "available" && apkUrl.isNotBlank()
}

data class MerchItem(
    val title: String,
    val price: String,
    val subtitle: String,
    val accentHex: String
)

data class StoreCatalog(
    val storeName: String,
    val updatedAt: String,
    val selfUpdate: StoreSelfUpdate?,
    val apps: List<StoreAppItem>,
    val merch: List<MerchItem>
)

object CatalogRepository {
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/cobragolem-tech/hikmahstore-android/main/catalog.json"
    private const val PREFS_NAME = "hikmah_store_prefs"
    private const val KEY_CACHED_JSON = "cached_catalog_json"

    private val FALLBACK_JSON = """
    {
      "storeName": "Hikmah Store (Android)",
      "updatedAt": "2026-12-25",
      "storeSelfUpdate": {
        "packageName": "com.cobragolem.hikmahstore.android",
        "versionName": "1.0.0",
        "versionCode": 1,
        "sizeLabel": "4.2 MB",
        "apkUrl": "https://github.com/cobragolem-tech/hikmahstore-android/releases/download/v1.0.0/hikmahstore-android.apk",
        "changelog": "Initial release of Hikmah Store (Android)."
      },
      "apps": [
        {
          "id": "hikmah-paint",
          "name": "Paint",
          "subtitle": "Creative • Drawing • Layers",
          "category": "Creative",
          "developer": "Hikma Foundation • Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahpaint",
          "versionName": "1.0.0",
          "versionCode": 1,
          "sizeLabel": "3.8 MB",
          "rating": "4.9",
          "tag": "Featured",
          "accentHex": "#2B9BF0",
          "iconType": "paint",
          "status": "available",
          "apkUrl": "https://github.com/cobragolem-tech/hikmahstore-android/releases/download/v1.0.0/hikmah-paint.apk",
          "whatsNew": "• Native Windows 11 style Paint for Android\n• Open any photo directly from Gallery / Files / WhatsApp\n• 9 artistic brushes, 23 shapes, layers & transparent PNG export",
          "description": "Fast, zero-ad native Android Paint built by Cobra Golem Tech for the Hikmah ecosystem. Open images directly from Gallery or File Manager using 'Open with Paint', draw smoothly with 9 artistic brushes, 23 vector shapes, layers, and save PNGs straight to Pictures/HikmahPaint.",
          "platforms": ["Android", "Hikmah OS (Linux)"]
        },
        {
          "id": "hikmah-waqt",
          "name": "Hikmah Waqt",
          "subtitle": "Deen • Hanafi Namaz • Qibla • Tasbih",
          "category": "Deen",
          "developer": "Hikma Foundation",
          "packageName": "com.cobragolem.hikmahwaqt",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~2.5 MB",
          "rating": "5.0",
          "tag": "Upcoming",
          "accentHex": "#22B14C",
          "iconType": "waqt",
          "status": "coming_soon",
          "apkUrl": "",
          "whatsNew": "• Launching soon exclusively on Hikmah Store",
          "description": "100% ad-free, offline Sunni Hanafi (Misl-e-Sani) Namaz timings, Qibla compass, Digital Tasbih, Masnoon Duas and Sehri/Iftar alerts.",
          "platforms": ["Android"]
        },
        {
          "id": "hikmah-connect",
          "name": "Hikmah Connect",
          "subtitle": "Ecosystem • PC ↔ Phone Wi-Fi Bridge",
          "category": "Ecosystem",
          "developer": "Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahconnect",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~3.0 MB",
          "rating": "4.9",
          "tag": "Upcoming",
          "accentHex": "#00A2E8",
          "iconType": "connect",
          "status": "coming_soon",
          "apkUrl": "",
          "whatsNew": "• Launching soon for Hikmah OS 2.0 + Android",
          "description": "Connect your Android phone seamlessly to Hikmah OS desktop over local Wi-Fi — instant file transfer, shared clipboard sync, and phone notifications.",
          "platforms": ["Android", "Hikmah OS (Linux)"]
        },
        {
          "id": "hikmah-scan",
          "name": "Hikmah Scan",
          "subtitle": "Utilities • Offline PDF & Doc Scanner",
          "category": "Utilities",
          "developer": "Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahscan",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~4.0 MB",
          "rating": "4.8",
          "tag": "Upcoming",
          "accentHex": "#FF7F27",
          "iconType": "scan",
          "status": "coming_soon",
          "apkUrl": "",
          "whatsNew": "• Zero-watermark student & teacher document scanner",
          "description": "Scan notes, books, and documents to crisp PDF completely offline with auto-crop and clean B&W filter — zero watermarks, zero subscriptions.",
          "platforms": ["Android"]
        },
        {
          "id": "hikma-hub",
          "name": "Hikma Hub & Focus",
          "subtitle": "Foundation • Seminars • Study Focus",
          "category": "Deen",
          "developer": "Hikma Foundation",
          "packageName": "com.cobragolem.hikmahub",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~3.2 MB",
          "rating": "5.0",
          "tag": "Upcoming",
          "accentHex": "#8E54E9",
          "iconType": "hub",
          "status": "coming_soon",
          "apkUrl": "",
          "whatsNew": "• Youth awareness talks, PDF study notes & distraction blocker",
          "description": "Official Hikma Foundation companion app with youth seminar schedules, downloadable study notes, Reels/Shorts focus timer, and Hikmah wallpapers.",
          "platforms": ["Android"]
        }
      ],
      "merch": [
        {
          "title": "Hikmah OS Developer Sticker Pack",
          "price": "₹99",
          "subtitle": "Waterproof matte vinyl laptop & phone stickers (6 pcs)",
          "accentHex": "#1E88E5"
        },
        {
          "title": "Hikma Foundation Youth Edition T-Shirt",
          "price": "₹499",
          "subtitle": "100% Cotton Bio-Wash • Minimal Dark Edition",
          "accentHex": "#22B14C"
        },
        {
          "title": "Cobra Golem × Hikmah Tech Diary",
          "price": "₹249",
          "subtitle": "Hardcover A5 ruled notebook for students & devs",
          "accentHex": "#8E54E9"
        }
      ]
    }
    """.trimIndent()

    fun loadCachedOrFallback(context: Context): StoreCatalog {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_CACHED_JSON, null)
        if (!cached.isNullOrBlank()) {
            try {
                return parseCatalog(cached)
            } catch (_: Exception) {}
        }
        return parseCatalog(FALLBACK_JSON)
    }

    fun fetchRemoteCatalog(context: Context): StoreCatalog? {
        return try {
            val conn = (URL(CATALOG_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahStore-Android/1.0")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode in 200..299) {
                val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                conn.disconnect()
                val parsed = parseCatalog(raw)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CACHED_JSON, raw)
                    .apply()
                parsed
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun parseCatalog(jsonStr: String): StoreCatalog {
        val root = JSONObject(jsonStr)
        val storeName = root.optString("storeName", "Hikmah Store (Android)")
        val updatedAt = root.optString("updatedAt", "2026-12-25")

        val selfObj = root.optJSONObject("storeSelfUpdate")
        val selfUpdate = if (selfObj != null) {
            StoreSelfUpdate(
                packageName = selfObj.optString("packageName", "com.cobragolem.hikmahstore.android"),
                versionName = selfObj.optString("versionName", "1.0.0"),
                versionCode = selfObj.optInt("versionCode", 1),
                sizeLabel = selfObj.optString("sizeLabel", "4.2 MB"),
                apkUrl = selfObj.optString("apkUrl", ""),
                changelog = selfObj.optString("changelog", "")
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
                apps.add(
                    StoreAppItem(
                        id = o.optString("id", "app_$i"),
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
                        iconType = o.optString("iconType", "default"),
                        status = o.optString("status", "coming_soon"),
                        apkUrl = o.optString("apkUrl", ""),
                        whatsNew = o.optString("whatsNew", ""),
                        description = o.optString("description", ""),
                        platforms = pList
                    )
                )
            }
        }

        val merch = ArrayList<MerchItem>()
        val mArr = root.optJSONArray("merch")
        if (mArr != null) {
            for (i in 0 until mArr.length()) {
                val m = mArr.getJSONObject(i)
                merch.add(
                    MerchItem(
                        title = m.optString("title", ""),
                        price = m.optString("price", ""),
                        subtitle = m.optString("subtitle", ""),
                        accentHex = m.optString("accentHex", "#1E88E5")
                    )
                )
            }
        }
        return StoreCatalog(storeName, updatedAt, selfUpdate, apps, merch)
    }
}

