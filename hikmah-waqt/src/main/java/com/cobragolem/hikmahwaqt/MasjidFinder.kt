package com.cobragolem.hikmahwaqt

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class NearbyMasjid(
    val name: String,
    val address: String,
    val lat: Double,
    val lng: Double,
    val distanceKm: Double,
    val isMadrasa: Boolean
)

object MasjidFinder {
    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    /*
     * Strict Sunni Filter (as explicitly requested):
     * Only keeps places whose name/alt_name/denomination explicitly contains "sunni" (case-insensitive).
     */
    fun fetchNearbySunniMasjids(lat: Double, lng: Double, radiusMeters: Int = 6000): Result<List<NearbyMasjid>> {
        val query = """
            [out:json][timeout:14];
            (
              node["amenity"="place_of_worship"]["religion"="muslim"](around:$radiusMeters,$lat,$lng);
              way["amenity"="place_of_worship"]["religion"="muslim"](around:$radiusMeters,$lat,$lng);
              node["name"~"[Ss]unni"](around:$radiusMeters,$lat,$lng);
              way["name"~"[Ss]unni"](around:$radiusMeters,$lat,$lng);
            );
            out center tags;
        """.trimIndent()

        val encoded = "data=" + URLEncoder.encode(query, "UTF-8")
        var lastErr: Exception? = null

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 12000
                    readTimeout = 16000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("User-Agent", "HikmahWaqt-Android/1.0")
                }
                conn.outputStream.use { it.write(encoded.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    conn.disconnect()
                    return Result.success(parseOverpass(raw, lat, lng))
                } else {
                    lastErr = Exception("OSM HTTP ${conn.responseCode}")
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }
        return Result.failure(lastErr ?: Exception("Network unavailable"))
    }

    private fun parseOverpass(raw: String, userLat: Double, userLng: Double): List<NearbyMasjid> {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("elements") ?: return emptyList()
        val seen = HashSet<String>()
        val list = ArrayList<NearbyMasjid>()

        for (i in 0 until arr.length()) {
            val el = arr.getJSONObject(i)
            val tags = el.optJSONObject("tags") ?: continue
            val name = tags.optString("name", "").trim()
            val altName = tags.optString("alt_name", "").trim()
            val denom = tags.optString("denomination", "").trim()
            val combined = "$name $altName $denom".lowercase()

            /* HARD STRICT FILTER: Must explicitly contain "sunni" */
            if (!combined.contains("sunni")) continue
            if (name.isBlank()) continue

            val mLat: Double
            val mLng: Double
            if (el.has("lat") && el.has("lon")) {
                mLat = el.getDouble("lat")
                mLng = el.getDouble("lon")
            } else {
                val ctr = el.optJSONObject("center") ?: continue
                mLat = ctr.optDouble("lat", 0.0)
                mLng = ctr.optDouble("lon", 0.0)
            }
            if (mLat == 0.0 && mLng == 0.0) continue

            val dedupKey = "${name.lowercase()}_${(mLat * 1000).toInt()}_${(mLng * 1000).toInt()}"
            if (!seen.add(dedupKey)) continue

            val street = tags.optString("addr:street", "").trim()
            val suburb = tags.optString("addr:suburb", "").trim()
            val city = tags.optString("addr:city", "").trim()
            val addr = listOf(street, suburb, city).filter { it.isNotEmpty() }.joinToString(", ")
                .ifBlank { "Tap for Google Maps directions" }

            val dist = PrayerTimeEngine.distanceKm(userLat, userLng, mLat, mLng)
            val isMadrasa = combined.contains("madrasa") || combined.contains("madarsa") || combined.contains("darul")
            list.add(NearbyMasjid(name, addr, mLat, mLng, dist, isMadrasa))
        }
        return list.sortedBy { it.distanceKm }
    }
}

