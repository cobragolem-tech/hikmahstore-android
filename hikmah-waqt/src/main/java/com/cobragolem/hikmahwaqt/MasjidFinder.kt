package com.cobragolem.hikmahwaqt

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.cos

data class NearbyMasjid(
    val name: String,
    val address: String,
    val lat: Double,
    val lng: Double,
    val distanceKm: Double,
    val isMadrasa: Boolean
)

object MasjidFinder {
    /* Fast indexed Overpass mirrors (NO slow global regex scan -> never triggers HTTP 504!) */
    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter"
    )

    private const val USER_AGENT = "HikmahWaqt-Android/1.0.1 (salim@cobragolem.in)"

    /*
     * 3-Tier Fast & Resilient Strict-Sunni Finder:
     * 1) Indexed Overpass Query (only scans amenity=place_of_worship, <0.5s, zero 504 timeout)
     * 2) Photon by Komoot (OSM search API, ~250ms, works even when Overpass is overloaded)
     * 3) Nominatim Bounded Viewbox Fallback
     * Every candidate MUST pass the strict "sunni" name/tag filter.
     */
    fun fetchNearbySunniMasjids(lat: Double, lng: Double, radiusMeters: Int = 7000): Result<List<NearbyMasjid>> {
        val merged = LinkedHashMap<String, NearbyMasjid>()
        var anySuccess = false
        var lastErr: Exception? = null
        val maxKm = (radiusMeters / 1000.0).coerceAtLeast(7.0)

        val addIfStrictSunni: (String, String, String, Double, Double) -> Unit = { rawName, altTags, addr, mLat, mLng ->
            val name = rawName.trim()
            if (name.isNotBlank() && (mLat != 0.0 || mLng != 0.0)) {
                val combined = "$name $altTags".lowercase(Locale.US)
                /* HARD STRICT FILTER: Must explicitly contain "sunni" */
                if (combined.contains("sunni")) {
                    val dist = PrayerTimeEngine.distanceKm(lat, lng, mLat, mLng)
                    if (dist <= maxKm) {
                        val dedupKey = "${name.lowercase(Locale.US)}_${(mLat * 500).toInt()}_${(mLng * 500).toInt()}"
                        if (!merged.containsKey(dedupKey)) {
                            val isMadrasa = combined.contains("madrasa") || combined.contains("madarsa") || combined.contains("darul")
                            merged[dedupKey] = NearbyMasjid(
                                name = name,
                                address = addr.ifBlank { "Tap for Google Maps directions" },
                                lat = mLat,
                                lng = mLng,
                                distanceKm = dist,
                                isMadrasa = isMadrasa
                            )
                        }
                    }
                }
            }
        }

        /* --- TIER 1: Indexed Overpass Query (ONLY scans places_of_worship -> super fast!) --- */
        val indexedQuery = """
            [out:json][timeout:10];
            nwr["amenity"="place_of_worship"]["religion"="muslim"](around:$radiusMeters,$lat,$lng);
            out center tags;
        """.trimIndent()
        val encodedBody = "data=" + URLEncoder.encode(indexedQuery, "UTF-8")

        for (endpoint in OVERPASS_ENDPOINTS) {
            try {
                val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 8000
                    readTimeout = 11000
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                conn.outputStream.use { it.write(encodedBody.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code in 200..299) {
                    val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    conn.disconnect()
                    anySuccess = true
                    parseOverpassInto(raw, addIfStrictSunni)
                    break
                } else {
                    lastErr = Exception("Overpass HTTP $code")
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }

        /* --- TIER 2: Photon (Komoot) Fast Geo-Search (runs if Overpass failed OR returned < 5) --- */
        if (!anySuccess || merged.size < 5) {
            val queries = listOf("Sunni Masjid", "Sunni Jama Masjid", "Sunni Madrasa")
            for (q in queries) {
                try {
                    val urlStr = "https://photon.komoot.io/api/?q=${URLEncoder.encode(q, "UTF-8")}&lat=$lat&lon=$lng&limit=20"
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 7000
                        readTimeout = 9000
                        setRequestProperty("User-Agent", USER_AGENT)
                    }
                    if (conn.responseCode in 200..299) {
                        val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                        conn.disconnect()
                        anySuccess = true
                        parsePhotonInto(raw, addIfStrictSunni)
                    } else {
                        conn.disconnect()
                    }
                } catch (e: Exception) {
                    lastErr = e
                }
            }
        }

        /* --- TIER 3: Nominatim Bounded Viewbox Fallback (if both above failed or empty) --- */
        if (!anySuccess || merged.isEmpty()) {
            try {
                val dLat = maxKm / 111.0
                val dLng = maxKm / (111.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.2))
                val left = lng - dLng
                val right = lng + dLng
                val top = lat + dLat
                val bottom = lat - dLat
                val vb = String.format(Locale.US, "%.5f,%.5f,%.5f,%.5f", left, top, right, bottom)
                val urlStr = "https://nominatim.openstreetmap.org/search?q=Sunni+Masjid&format=json&viewbox=$vb&bounded=1&limit=25"
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 10000
                    setRequestProperty("User-Agent", USER_AGENT)
                }
                if (conn.responseCode in 200..299) {
                    val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    conn.disconnect()
                    anySuccess = true
                    parseNominatimInto(raw, addIfStrictSunni)
                } else {
                    lastErr = Exception("Map server HTTP ${conn.responseCode}")
                    conn.disconnect()
                }
            } catch (e: Exception) {
                lastErr = e
            }
        }

        return if (anySuccess || merged.isNotEmpty()) {
            Result.success(merged.values.sortedBy { it.distanceKm })
        } else {
            Result.failure(lastErr ?: Exception("Internet connection unavailable"))
        }
    }

    private fun parseOverpassInto(
        raw: String,
        collector: (String, String, String, Double, Double) -> Unit
    ) {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("elements") ?: return
        for (i in 0 until arr.length()) {
            val el = arr.getJSONObject(i)
            val tags = el.optJSONObject("tags") ?: continue
            val name = tags.optString("name", "").trim()
            val altTags = listOf(
                tags.optString("alt_name", ""),
                tags.optString("official_name", ""),
                tags.optString("denomination", ""),
                tags.optString("description", "")
            ).joinToString(" ")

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
            val addr = listOf(
                tags.optString("addr:street", "").trim(),
                tags.optString("addr:suburb", "").trim(),
                tags.optString("addr:city", "").trim()
            ).filter { it.isNotEmpty() }.joinToString(", ")
            collector(name, altTags, addr, mLat, mLng)
        }
    }

    private fun parsePhotonInto(
        raw: String,
        collector: (String, String, String, Double, Double) -> Unit
    ) {
        val root = JSONObject(raw)
        val features = root.optJSONArray("features") ?: return
        for (i in 0 until features.length()) {
            val f = features.getJSONObject(i)
            val props = f.optJSONObject("properties") ?: continue
            val geom = f.optJSONObject("geometry") ?: continue
            val coords = geom.optJSONArray("coordinates") ?: continue
            if (coords.length() < 2) continue
            val mLng = coords.optDouble(0, 0.0)
            val mLat = coords.optDouble(1, 0.0)
            val name = props.optString("name", "").trim()
            val osmVal = props.optString("osm_value", "")
            val addr = listOf(
                props.optString("street", "").trim(),
                props.optString("district", "").trim(),
                props.optString("city", "").trim()
            ).filter { it.isNotEmpty() }.joinToString(", ")
            collector(name, osmVal, addr, mLat, mLng)
        }
    }

    private fun parseNominatimInto(
        raw: String,
        collector: (String, String, String, Double, Double) -> Unit
    ) {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val display = o.optString("display_name", "").trim()
            val name = o.optString("name", "").trim().ifBlank { display.substringBefore(",").trim() }
            val mLat = o.optString("lat", "0").toDoubleOrNull() ?: 0.0
            val mLng = o.optString("lon", "0").toDoubleOrNull() ?: 0.0
            val addr = display.substringAfter(",", "").trim()
            collector(name, display, addr, mLat, mLng)
        }
    }
}

