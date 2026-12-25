package com.cobragolem.hikmahwaqt

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CityOption(val name: String, val region: String, val lat: Double, val lng: Double)

data class WazifaItem(
    val slot: PrayerSlot,
    val arabic: String,
    val translit: String,
    val meaning: String,
    val target: Int = 100
)

data class GeneralZikr(
    val id: String,
    val title: String,
    val arabic: String,
    val target: Int,
    val isCustom: Boolean = false
)

data class FatihaStep(
    val stepNo: String,
    val title: String,
    val arabic: String,
    val romanHindi: String,
    val note: String
)

object WaqtData {
    const val DUROOD_GHAUSIA_TITLE = "Durood-e-Ghausia (11× Awwal o Aakhir)"
    const val DUROOD_GHAUSIA_ARABIC =
        "اَللّٰهُمَّ صَلِّ عَلٰى سَيِّدِنَا وَمَوْلَانَا مُحَمَّدٍ مَّعْدِنِ الْجُوْدِ وَالْكَرَمِ وَعَلٰى اٰلِهٖ وَصَحْبِهٖ وَبَارِكْ وَسَلِّمْ"
    const val DUROOD_GHAUSIA_ROMAN =
        "Allahumma salli 'ala Sayyidina wa Mawlana Muhammadin ma'dinil-joodi wal-karami wa 'ala aalihi wa sahbihi wa barik wa sallim."

    /* Verified Panj Ganj-e-Qadriya (Silsila-e-Aaliya Qadriya Barakatiya Razawiyya) */
    val PANJ_GANJ = listOf(
        WazifaItem(PrayerSlot.FAJR,    "یَا عَزِیْزُ یَا اَللّٰہُ",  "Ya Azeezu Ya Allah",    "Aye Izzat o Ghalbe Wale, Aye Allah (Fajr ke baad)", 100),
        WazifaItem(PrayerSlot.ZUHR,    "یَا کَرِیْمُ یَا اَللّٰہُ",  "Ya Kareemu Ya Allah",   "Aye Karam Farmane Wale, Aye Allah (Zuhr ke baad)", 100),
        WazifaItem(PrayerSlot.ASR,     "یَا جَبَّارُ یَا اَللّٰہُ",  "Ya Jabbaaru Ya Allah",  "Aye Zabardast Qudrat Wale, Aye Allah (Asr ke baad)", 100),
        WazifaItem(PrayerSlot.MAGHRIB, "یَا سَتَّارُ یَا اَللّٰہُ",  "Ya Sattaaru Ya Allah",  "Aye Aib Chhupane Wale, Aye Allah (Maghrib ke baad)", 100),
        WazifaItem(PrayerSlot.ISHA,    "یَا غَفَّارُ یَا اَللّٰہُ",  "Ya Ghaffaaru Ya Allah", "Aye Bada Bakhshne Wale, Aye Allah (Isha ke baad)", 100)
    )

    val GENERAL_ZIKR = listOf(
        GeneralZikr("builtin_subhan", "SubhanAllah", "سُبْحَانَ اللّٰہِ", 33),
        GeneralZikr("builtin_alhamd", "Alhamdulillah", "اَلْحَمْدُ لِلّٰہِ", 33),
        GeneralZikr("builtin_akbar", "Allahu Akbar", "اَللّٰہُ اَکْبَرُ", 34),
        GeneralZikr("builtin_astaghfir", "Astaghfirullah", "اَسْتَغْفِرُ اللّٰہَ", 100),
        GeneralZikr("builtin_durood", "Durood-e-Ghausia", DUROOD_GHAUSIA_ARABIC, 11)
    )

    /* Minimal, Easy, Authentic Fatiha ka Tareeqa */
    val FATIHA_STEPS = listOf(
        FatihaStep(
            stepNo = "1",
            title = "Adab aur Tayyari",
            arabic = "",
            romanHindi = "Ba-wuzu hokar Qibla rukh baithein. Agar khana ya paani saamne rakha ho to dhakkan khol dein aur Isaal-e-Sawab ki niyyat karein.",
            note = "Pakeezgi aur khushoo ke saath shuru karein."
        ),
        FatihaStep(
            stepNo = "2",
            title = "Awwal Durood Sharif (3 martaba)",
            arabic = DUROOD_GHAUSIA_ARABIC,
            romanHindi = DUROOD_GHAUSIA_ROMAN,
            note = "Durood-e-Ibrahimi ya Durood-e-Ghausia kam az kam 3 baar padhein."
        ),
        FatihaStep(
            stepNo = "3",
            title = "Surah Al-Fatiha (1 martaba)",
            arabic = "بِسْمِ اللّٰهِ الرَّحْمٰنِ الرَّحِیْمِ ۝ اَلْحَمْدُ لِلّٰهِ رَبِّ الْعٰلَمِیْنَ ۝ الرَّحْمٰنِ الرَّحِیْمِ ۝ مٰلِكِ یَوْمِ الدِّیْنِ ۝ اِیَّاكَ نَعْبُدُ وَ اِیَّاكَ نَسْتَعِیْنُ ۝ اِهْدِنَا الصِّرَاطَ الْمُسْتَقِیْمَ ۝ صِرَاطَ الَّذِیْنَ اَنْعَمْتَ عَلَیْهِمْ غَیْرِ الْمَغْضُوْبِ عَلَیْهِمْ وَ لَا الضَّآلِّیْنَ ۝ اٰمِیْن",
            romanHindi = "A'uzu Billahi minash-shaitanir-rajeem. Bismillahir-Rahmanir-Raheem. Alhamdu lillahi Rabbil-'aalameen, Ar-Rahmanir-Raheem, Maliki yawmid-deen, Iyyaka na'budu wa iyyaka nasta'een, Ihdinas-siratal-mustaqeem, Siratal-lazeena an'amta 'alayhim ghayril-maghdubi 'alayhim wa lad-daalleen. Ameen.",
            note = "Aahista aur sahi talaffuz ke saath 1 baar padhein."
        ),
        FatihaStep(
            stepNo = "4",
            title = "Surah Al-Ikhlas (3 martaba)",
            arabic = "بِسْمِ اللّٰهِ الرَّحْمٰنِ الرَّحِیْمِ ۝ قُلْ هُوَ اللّٰهُ اَحَدٌ ۝ اَللّٰهُ الصَّمَدُ ۝ لَمْ یَلِدْ وَ لَمْ یُوْلَدْ ۝ وَ لَمْ یَكُنْ لَّهٗ كُفُوًا اَحَدٌ",
            romanHindi = "Bismillahir-Rahmanir-Raheem. Qul Huwallahu Ahad, Allahus-Samad, Lam yalid wa lam yulad, Wa lam yakul-lahu kufuwan ahad.",
            note = "Har baar Bismillah ke saath 3 martaba padhein. (Agar aati ho to Surah Al-Falaq aur Surah An-Nas bhi 1-1 baar shaamil kar sakte hain.)"
        ),
        FatihaStep(
            stepNo = "5",
            title = "Aakhir Durood Sharif (3 martaba)",
            arabic = DUROOD_GHAUSIA_ARABIC,
            romanHindi = DUROOD_GHAUSIA_ROMAN,
            note = "3 martaba Durood Sharif padh kar haath uthayein."
        ),
        FatihaStep(
            stepNo = "6",
            title = "Aasan Isaal-e-Sawab ki Dua",
            arabic = "رَبَّنَا تَقَبَّلْ مِنَّا اِنَّكَ اَنْتَ السَّمِیْعُ الْعَلِیْمُ",
            romanHindi = "Ya Allah! Jo kuch humne padha (aur jo khana/paani pesh kiya) isme jo galti-kotahi hui use maaf farma, aur iska sawab sabse pehle Huzoor Nabi-e-Kareem ﷺ ki bargah mein nazr farma. Phir tamam Ambiya, Sahaba-e-Kiram, Ahle Bait-e-Athar, tamam Auliya-e-Kiram (khas kar Huzoor Ghaus-e-Azam, Khwaja Garib Nawaz, Ala Hazrat aur hamare Mashaikh-e-Kiram) aur hamare walidain, marhumeen aur tamam Ummat-e-Muslima ki arwah ko pahuncha de. Ameen.",
            note = "Aakhir mein Durood Sharif padh kar chehre par haath pher lein."
        )
    )

    val OFFLINE_CITIES = listOf(
        CityOption("Nalasopara", "Maharashtra, India", 19.4154, 72.8113),
        CityOption("Vasai", "Maharashtra, India", 19.3919, 72.8397),
        CityOption("Virar", "Maharashtra, India", 19.4559, 72.8114),
        CityOption("Mira-Bhayandar", "Maharashtra, India", 19.2952, 72.8544),
        CityOption("Mumbai", "Maharashtra, India", 19.0760, 72.8777),
        CityOption("Thane", "Maharashtra, India", 19.2183, 72.9781),
        CityOption("Bhiwandi", "Maharashtra, India", 19.2813, 73.0483),
        CityOption("Navi Mumbai", "Maharashtra, India", 19.0330, 73.0297),
        CityOption("Pune", "Maharashtra, India", 18.5204, 73.8567),
        CityOption("Malegaon", "Maharashtra, India", 20.5579, 74.5287),
        CityOption("Nashik", "Maharashtra, India", 19.9975, 73.7898),
        CityOption("Aurangabad", "Maharashtra, India", 19.8762, 75.3433),
        CityOption("Nagpur", "Maharashtra, India", 21.1458, 79.0882),
        CityOption("Surat", "Gujarat, India", 21.1702, 72.8311),
        CityOption("Ahmedabad", "Gujarat, India", 23.0225, 72.5714),
        CityOption("Vadodara", "Gujarat, India", 22.3072, 73.1812),
        CityOption("Bareilly Sharif", "Uttar Pradesh, India", 28.3670, 79.4304),
        CityOption("Lucknow", "Uttar Pradesh, India", 26.8467, 80.9462),
        CityOption("Kanpur", "Uttar Pradesh, India", 26.4499, 80.3319),
        CityOption("Aligarh", "Uttar Pradesh, India", 27.8974, 78.0880),
        CityOption("Moradabad", "Uttar Pradesh, India", 28.8386, 78.7733),
        CityOption("Delhi", "Delhi, India", 28.6139, 77.2090),
        CityOption("Ranchi", "Jharkhand, India", 23.3441, 85.3096),
        CityOption("Jamshedpur", "Jharkhand, India", 22.8046, 86.2029),
        CityOption("Patna", "Bihar, India", 25.5941, 85.1376),
        CityOption("Kolkata", "West Bengal, India", 22.5726, 88.3639),
        CityOption("Hyderabad", "Telangana, India", 17.3850, 78.4867),
        CityOption("Bengaluru", "Karnataka, India", 12.9716, 77.5946),
        CityOption("Chennai", "Tamil Nadu, India", 13.0827, 80.2707),
        CityOption("Ajmer Sharif", "Rajasthan, India", 26.4499, 74.6399),
        CityOption("Jaipur", "Rajasthan, India", 26.9124, 75.7873),
        CityOption("Bhopal", "Madhya Pradesh, India", 23.2599, 77.4126),
        CityOption("Indore", "Madhya Pradesh, India", 22.7196, 75.8577),
        CityOption("Srinagar", "Jammu & Kashmir, India", 34.0837, 74.7973),
        CityOption("Makkah Al-Mukarramah", "Saudi Arabia", 21.4225, 39.8262),
        CityOption("Madinah Al-Munawwarah", "Saudi Arabia", 24.4672, 39.6112),
        CityOption("Riyadh", "Saudi Arabia", 24.7136, 46.6753),
        CityOption("Dubai", "UAE", 25.2048, 55.2708),
        CityOption("Karachi", "Pakistan", 24.8607, 67.0011),
        CityOption("Lahore", "Pakistan", 31.5204, 74.3587),
        CityOption("Dhaka", "Bangladesh", 23.8103, 90.4125),
        CityOption("London", "United Kingdom", 51.5074, -0.1278),
        CityOption("New York", "USA", 40.7128, -74.0060)
    )
}

class WaqtPrefs(context: Context) {
    private val sp = context.getSharedPreferences("hikmah_waqt_prefs", Context.MODE_PRIVATE)

    var darkMode: Boolean
        get() = sp.getBoolean("dark_mode", true)
        set(v) = sp.edit().putBoolean("dark_mode", v).apply()

    var cityName: String
        get() = sp.getString("city_name", "Nalasopara") ?: "Nalasopara"
        set(v) = sp.edit().putString("city_name", v).apply()

    var lat: Double
        get() = sp.getFloat("lat", 19.4154f).toDouble()
        set(v) = sp.edit().putFloat("lat", v.toFloat()).apply()

    var lng: Double
        get() = sp.getFloat("lng", 72.8113f).toDouble()
        set(v) = sp.edit().putFloat("lng", v.toFloat()).apply()

    var fiqh: FiqhMazhab
        get() = FiqhMazhab.values().getOrElse(sp.getInt("fiqh_idx", 0)) { FiqhMazhab.HANAFI }
        set(v) = sp.edit().putInt("fiqh_idx", v.ordinal).apply()

    var calcMethod: CalcMethod
        get() = CalcMethod.values().getOrElse(sp.getInt("method_idx", 0)) { CalcMethod.KARACHI }
        set(v) = sp.edit().putInt("method_idx", v.ordinal).apply()

    var hijriAdjust: Int
        get() = sp.getInt("hijri_adj", 0).coerceIn(-2, 2)
        set(v) = sp.edit().putInt("hijri_adj", v.coerceIn(-2, 2)).apply()

    var tasbihVibration: Boolean
        get() = sp.getBoolean("tasbih_vib", true)
        set(v) = sp.edit().putBoolean("tasbih_vib", v).apply()

    var tasbihVolumeKey: Boolean
        get() = sp.getBoolean("tasbih_vol_key", true)
        set(v) = sp.edit().putBoolean("tasbih_vol_key", v).apply()

    fun getOffset(key: String): Int = sp.getInt("off_$key", 0).coerceIn(-10, 10)
    fun setOffset(key: String, min: Int) = sp.edit().putInt("off_$key", min.coerceIn(-10, 10)).apply()

    fun allOffsets(): Map<String, Int> = mapOf(
        "fajr" to getOffset("fajr"),
        "sunrise" to getOffset("sunrise"),
        "zuhr" to getOffset("zuhr"),
        "asr" to getOffset("asr"),
        "maghrib" to getOffset("maghrib"),
        "isha" to getOffset("isha")
    )

    fun isAlertEnabled(slot: PrayerSlot): Boolean = sp.getBoolean("alert_${slot.key}", true)
    fun setAlertEnabled(slot: PrayerSlot, on: Boolean) = sp.edit().putBoolean("alert_${slot.key}", on).apply()

    fun getTasbihCount(id: String): Int = sp.getInt("tsb_$id", 0)
    fun setTasbihCount(id: String, v: Int) = sp.edit().putInt("tsb_$id", v.coerceAtLeast(0)).apply()

    var totalTasbihLifetime: Int
        get() = sp.getInt("tsb_total_all", 0)
        set(v) = sp.edit().putInt("tsb_total_all", v.coerceAtLeast(0)).apply()

    var bgSetupPrompted: Boolean
        get() = sp.getBoolean("bg_setup_prompted", false)
        set(v) = sp.edit().putBoolean("bg_setup_prompted", v).apply()

    var initialLocationDone: Boolean
        get() = sp.getBoolean("init_loc_done", false)
        set(v) = sp.edit().putBoolean("init_loc_done", v).apply()

    var batteryStepCompleted: Boolean
        get() = sp.getBoolean("battery_step_done", false)
        set(v) = sp.edit().putBoolean("battery_step_done", v).apply()

    var liveNotificationEnabled: Boolean
        get() = sp.getBoolean("live_notif_enabled", true)
        set(v) = sp.edit().putBoolean("live_notif_enabled", v).apply()

    var selectedGeneralZikrId: String
        get() = sp.getString("sel_gen_zikr_id", "none") ?: "none"
        set(v) = sp.edit().putString("sel_gen_zikr_id", v).apply()

    fun getCustomZikrs(): List<GeneralZikr> {
        val raw = sp.getString("custom_zikr_json", "[]") ?: "[]"
        val out = ArrayList<GeneralZikr>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id", "cust_$i")
                val title = o.optString("title", "").trim()
                val arabic = o.optString("arabic", "").trim()
                val target = o.optInt("target", 0).coerceAtLeast(0)
                if (title.isNotBlank()) {
                    out.add(GeneralZikr(id, title, arabic, target, isCustom = true))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun saveCustomZikrs(list: List<GeneralZikr>) {
        val arr = JSONArray()
        for (z in list) {
            arr.put(JSONObject().apply {
                put("id", z.id)
                put("title", z.title)
                put("arabic", z.arabic)
                put("target", z.target)
            })
        }
        sp.edit().putString("custom_zikr_json", arr.toString()).apply()
    }

    fun addCustomZikr(title: String, arabic: String, target: Int): GeneralZikr {
        val list = getCustomZikrs().toMutableList()
        val item = GeneralZikr(
            id = "cust_${System.currentTimeMillis()}",
            title = title.trim(),
            arabic = arabic.trim(),
            target = target.coerceAtLeast(0),
            isCustom = true
        )
        list.add(0, item)
        saveCustomZikrs(list)
        return item
    }

    var azanMasterEnabled: Boolean
        get() = sp.getBoolean("azan_master_on", true)
        set(v) = sp.edit().putBoolean("azan_master_on", v).apply()

    var selectedNormalAzan: String
        get() = sp.getString("sel_normal_azan", "default") ?: "default"
        set(v) = sp.edit().putString("sel_normal_azan", v).apply()

    var selectedFajrAzan: String
        get() = sp.getString("sel_fajr_azan", "default") ?: "default"
        set(v) = sp.edit().putString("sel_fajr_azan", v).apply()

    fun deleteCustomZikr(id: String) {
        val list = getCustomZikrs().filterNot { it.id == id }
        saveCustomZikrs(list)
        if (selectedGeneralZikrId == id) {
            selectedGeneralZikrId = "none"
        }
    }
}

