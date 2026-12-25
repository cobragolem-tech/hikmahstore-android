package com.cobragolem.hikmahwaqt

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.*

enum class FiqhMazhab(val label: String, val shadowRule: String, val shadowFactor: Double) {
    HANAFI("Hanafi", "Misl-e-Sani (2× Shadow)", 2.0),
    SHAFII("Shafi'i", "Misl-e-Awwal (1× Shadow)", 1.0),
    MALIKI("Maliki", "Misl-e-Awwal (1× Shadow)", 1.0),
    HANBALI("Hanbali", "Misl-e-Awwal (1× Shadow)", 1.0)
}

enum class CalcMethod(
    val label: String,
    val shortLabel: String,
    val fajrAngle: Double,
    val ishaAngle: Double,
    val ishaMinutesAfterMaghrib: Int = 0
) {
    KARACHI("University of Islamic Sciences, Karachi", "Karachi (18° / 18°)", 18.0, 18.0, 0),
    MWL("Muslim World League", "MWL (18° / 17°)", 18.0, 17.0, 0),
    MAKKAH("Umm al-Qura University, Makkah", "Makkah (18.5° / 90m)", 18.5, 0.0, 90),
    EGYPT("Egyptian General Authority", "Egypt (19.5° / 17.5°)", 19.5, 17.5, 0),
    ISNA("Islamic Society of North America", "ISNA (15° / 15°)", 15.0, 15.0, 0)
}

enum class PrayerSlot(val key: String, val label: String) {
    FAJR("fajr", "Fajr"),
    ZUHR("zuhr", "Zuhr"),
    ASR("asr", "Asr"),
    MAGHRIB("maghrib", "Maghrib"),
    ISHA("isha", "Isha")
}

data class DailyPrayerTimes(
    val fajrMin: Int,         // Subh-e-Sadiq
    val sunriseMin: Int,      // Tulu-e-Aftab (Fajr ends here)
    val ishraqMin: Int,       // Sunrise + 20m (Makrooh sunrise ends)
    val chashtMin: Int,       // Duha (~Sunrise + 95m)
    val dahwaKubraMin: Int,   // Nisf-un-Nahar Shar'i (midway Subh-e-Sadiq to Sunset)
    val zawalStartMin: Int,   // Exact Makrooh Zawal start (~10m before solar noon)
    val zuhrMin: Int,         // Solar noon + 2m ehtiyat
    val asrMin: Int,          // Misl-e-Sani (Hanafi) or Misl-e-Awwal (Shafi'i/Maliki/Hanbali)
    val ghurubWarnMin: Int,   // Maghrib - 20m (Makrooh Sunset warning)
    val maghribMin: Int,      // Sunset
    val awwabinMin: Int,      // Maghrib + 12m (after Farz/Sunnat)
    val ishaMin: Int,         // Shafaq-e-Abyaz / Isha start
    val tahajjudMin: Int,     // Last third of night (Maghrib -> next Fajr)
    val sehriEndMin: Int,     // Ehtiyat 5 min before Fajr
    val nextFajrMin: Int      // Tomorrow's Fajr (for Isha end countdown)
)

data class HijriDateInfo(
    val day: Int,
    val monthIndex: Int, // 1..12
    val monthName: String,
    val year: Int,
    val arabicDayName: String,
    val urduDayName: String
)

data class LiveWaqtStatus(
    val currentTitle: String,
    val currentStartMin: Int,
    val elapsedSinceStartSec: Long,
    val currentEndsInSec: Long,
    val nextTitle: String,
    val nextStartMin: Int,
    val nextStartsInSec: Long,
    val activeFarz: PrayerSlot?,
    val makroohWarning: String?,
    val activeWazifaSlot: PrayerSlot
)

object PrayerTimeEngine {

    private const val KAABA_LAT = 21.422487
    private const val KAABA_LNG = 39.826206

    private val HIJRI_MONTHS = arrayOf(
        "Muharram", "Safar", "Rabi' al-Awwal", "Rabi' al-Thani",
        "Jumada al-Ula", "Jumada al-Thani", "Rajab", "Sha'ban",
        "Ramadan", "Shawwal", "Dhul-Qa'dah", "Dhul-Hijjah"
    )

    /* Calendar.SUNDAY=1 ... Calendar.SATURDAY=7 */
    private val ARABIC_DAYS = arrayOf(
        "", "Al-Ahad", "Al-Ithnayn", "Ath-Thulatha", "Al-Arbi'a", "Al-Khamis", "Al-Jumu'ah", "As-Sabt"
    )
    private val URDU_DAYS = arrayOf(
        "", "Itwaar", "Peer", "Mangal", "Budh", "Jumeraat", "Jum'ah", "Haftah"
    )

    private fun fixAngle(a: Double): Double {
        val r = a - 360.0 * floor(a / 360.0)
        return if (r < 0.0) r + 360.0 else r
    }

    private fun fixHour(h: Double): Double {
        val r = h - 24.0 * floor(h / 24.0)
        return if (r < 0.0) r + 24.0 else r
    }

    private fun julianDay(year: Int, month: Int, day: Int): Double {
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = y / 100
        val b = 2 - a + a / 4
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5
    }

    /* Apparent Geocentric Solar Position (Earth-centric Ilm-e-Tawqeet perspective) */
    private fun sunPosition(jd: Double): Pair<Double, Double> {
        val d = jd - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * sin(Math.toRadians(g)) + 0.020 * sin(Math.toRadians(2.0 * g)))
        val e = 23.439 - 0.00000036 * d
        val ra = fixHour(
            Math.toDegrees(
                atan2(cos(Math.toRadians(e)) * sin(Math.toRadians(l)), cos(Math.toRadians(l)))
            ) / 15.0
        )
        val decl = Math.toDegrees(asin(sin(Math.toRadians(e)) * sin(Math.toRadians(l))))
        var eqt = (q / 15.0) - ra
        if (eqt > 12.0) eqt -= 24.0
        if (eqt < -12.0) eqt += 24.0
        return Pair(decl, eqt)
    }

    private fun hourAngle(latDeg: Double, altDeg: Double, declDeg: Double): Double {
        val cosH = (sin(Math.toRadians(altDeg)) - sin(Math.toRadians(latDeg)) * sin(Math.toRadians(declDeg))) /
                (cos(Math.toRadians(latDeg)) * cos(Math.toRadians(declDeg)))
        return Math.toDegrees(acos(cosH.coerceIn(-1.0, 1.0))) / 15.0
    }

    private fun toMin(hours: Double, offsetMin: Int): Int {
        val m = (hours * 60.0).roundToInt() + offsetMin
        return ((m % 1440) + 1440) % 1440
    }

    fun calculateForDate(
        cal: Calendar,
        lat: Double,
        lng: Double,
        fiqh: FiqhMazhab,
        method: CalcMethod,
        offsets: Map<String, Int> = emptyMap()
    ): DailyPrayerTimes {
        val tzOffsetHours = TimeZone.getDefault().getOffset(cal.timeInMillis) / 3600000.0
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        val jd = julianDay(y, m, d)

        val jMid = jd + 0.5 - lng / 360.0
        val (declMid, eqtMid) = sunPosition(jMid)
        val transit = 12.0 + tzOffsetHours - (lng / 15.0) - eqtMid

        fun refine(approxHour: Double, altDeg: Double, beforeNoon: Boolean): Double {
            val jt = jd + (approxHour - tzOffsetHours) / 24.0
            val (d2, eq2) = sunPosition(jt)
            val tr2 = 12.0 + tzOffsetHours - (lng / 15.0) - eq2
            val ha = hourAngle(lat, altDeg, d2)
            return if (beforeNoon) tr2 - ha else tr2 + ha
        }

        val fajrH = refine(transit - 6.0, -method.fajrAngle, true)
        val sunriseH = refine(transit - 5.5, -0.8333, true)
        val asrAlt = Math.toDegrees(atan(1.0 / (fiqh.shadowFactor + tan(Math.toRadians(abs(lat - declMid))))))
        val asrH = refine(transit + 3.5, asrAlt, false)
        val maghribH = refine(transit + 5.5, -0.8333, false)
        val ishaH = if (method.ishaMinutesAfterMaghrib > 0) {
            maghribH + method.ishaMinutesAfterMaghrib / 60.0
        } else {
            refine(transit + 6.5, -method.ishaAngle, false)
        }

        val fajrMin = toMin(fajrH, offsets["fajr"] ?: 0)
        val sunriseMin = toMin(sunriseH, offsets["sunrise"] ?: 0)
        val solarNoonMin = toMin(transit, 0)
        val zuhrMin = toMin(transit + (2.0 / 60.0), offsets["zuhr"] ?: 0)
        val asrMin = toMin(asrH, offsets["asr"] ?: 0)
        val maghribMin = toMin(maghribH, offsets["maghrib"] ?: 0)
        val ishaMin = toMin(ishaH, offsets["isha"] ?: 0)

        /* Shar'i Derived Timings (Bahar-e-Shariat / Classical Hanafi Tawqeet) */
        val ishraqMin = (sunriseMin + 20) % 1440
        val dayLenMin = ((maghribMin - sunriseMin) + 1440) % 1440
        val chashtMin = (sunriseMin + (dayLenMin * 0.25).roundToInt().coerceAtLeast(60)) % 1440
        val shariDayLen = ((maghribMin - fajrMin) + 1440) % 1440
        val dahwaKubraMin = (fajrMin + shariDayLen / 2) % 1440
        val zawalStartMin = (solarNoonMin - 10 + 1440) % 1440
        val ghurubWarnMin = (maghribMin - 20 + 1440) % 1440
        val awwabinMin = (maghribMin + 12) % 1440
        val sehriEndMin = (fajrMin - 5 + 1440) % 1440

        /* Night length (Maghrib -> next day Fajr) for Last Third (Tahajjud) */
        val nightLen = (1440 - maghribMin) + fajrMin
        val tahajjudMin = (maghribMin + (nightLen * 2) / 3) % 1440

        return DailyPrayerTimes(
            fajrMin = fajrMin,
            sunriseMin = sunriseMin,
            ishraqMin = ishraqMin,
            chashtMin = chashtMin,
            dahwaKubraMin = dahwaKubraMin,
            zawalStartMin = zawalStartMin,
            zuhrMin = zuhrMin,
            asrMin = asrMin,
            ghurubWarnMin = ghurubWarnMin,
            maghribMin = maghribMin,
            awwabinMin = awwabinMin,
            ishaMin = ishaMin,
            tahajjudMin = tahajjudMin,
            sehriEndMin = sehriEndMin,
            nextFajrMin = fajrMin
        )
    }

    fun getLiveStatus(now: Calendar, t: DailyPrayerTimes): LiveWaqtStatus {
        val nowSec = now.get(Calendar.HOUR_OF_DAY) * 3600L +
                now.get(Calendar.MINUTE) * 60L +
                now.get(Calendar.SECOND)

        val fajrS = t.fajrMin * 60L
        val sunriseS = t.sunriseMin * 60L
        val ishraqS = t.ishraqMin * 60L
        val zawalS = t.zawalStartMin * 60L
        val zuhrS = t.zuhrMin * 60L
        val asrS = t.asrMin * 60L
        val ghurubWarnS = t.ghurubWarnMin * 60L
        val maghribS = t.maghribMin * 60L
        val ishaS = t.ishaMin * 60L
        val dayS = 86400L

        val makrooh = when {
            nowSec in sunriseS until ishraqS -> "Makrooh Waqt: Tulu-e-Aftab (Sunrise +20 min) — Namaz na padhein"
            nowSec in zawalS until zuhrS -> "Makrooh Waqt: Zawal / Istiwa — Zuhr tak Namaz na padhein"
            nowSec in ghurubWarnS until maghribS -> "Makrooh Waqt: Ghurub-e-Aftab — Sirf aaj ki Asr Farz padh sakte hain"
            else -> null
        }

        return when {
            nowSec < fajrS -> LiveWaqtStatus(
                currentTitle = "Isha",
                currentStartMin = t.ishaMin,
                elapsedSinceStartSec = (dayS - ishaS) + nowSec,
                currentEndsInSec = fajrS - nowSec,
                nextTitle = "Fajr",
                nextStartMin = t.fajrMin,
                nextStartsInSec = fajrS - nowSec,
                activeFarz = PrayerSlot.ISHA,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.ISHA
            )
            nowSec < sunriseS -> LiveWaqtStatus(
                currentTitle = "Fajr",
                currentStartMin = t.fajrMin,
                elapsedSinceStartSec = nowSec - fajrS,
                currentEndsInSec = sunriseS - nowSec,
                nextTitle = "Zuhr",
                nextStartMin = t.zuhrMin,
                nextStartsInSec = zuhrS - nowSec,
                activeFarz = PrayerSlot.FAJR,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.FAJR
            )
            nowSec < zuhrS -> {
                val segTitle = if (nowSec < ishraqS) "Tulu (Makrooh)" else if (nowSec < zawalS) "Ishraq / Chasht" else "Zawal (Makrooh)"
                val segStartMin = if (nowSec < ishraqS) t.sunriseMin else if (nowSec < zawalS) t.ishraqMin else t.zawalStartMin
                val segStartS = segStartMin * 60L
                val segEndS = if (nowSec < ishraqS) ishraqS else zuhrS
                LiveWaqtStatus(
                    currentTitle = segTitle,
                    currentStartMin = segStartMin,
                    elapsedSinceStartSec = (nowSec - segStartS).coerceAtLeast(0L),
                    currentEndsInSec = (segEndS - nowSec).coerceAtLeast(0L),
                    nextTitle = "Zuhr",
                    nextStartMin = t.zuhrMin,
                    nextStartsInSec = zuhrS - nowSec,
                    activeFarz = null,
                    makroohWarning = makrooh,
                    activeWazifaSlot = PrayerSlot.FAJR
                )
            }
            nowSec < asrS -> LiveWaqtStatus(
                currentTitle = "Zuhr",
                currentStartMin = t.zuhrMin,
                elapsedSinceStartSec = nowSec - zuhrS,
                currentEndsInSec = asrS - nowSec,
                nextTitle = "Asr",
                nextStartMin = t.asrMin,
                nextStartsInSec = asrS - nowSec,
                activeFarz = PrayerSlot.ZUHR,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.ZUHR
            )
            nowSec < maghribS -> LiveWaqtStatus(
                currentTitle = "Asr",
                currentStartMin = t.asrMin,
                elapsedSinceStartSec = nowSec - asrS,
                currentEndsInSec = maghribS - nowSec,
                nextTitle = "Maghrib",
                nextStartMin = t.maghribMin,
                nextStartsInSec = maghribS - nowSec,
                activeFarz = PrayerSlot.ASR,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.ASR
            )
            nowSec < ishaS -> LiveWaqtStatus(
                currentTitle = "Maghrib",
                currentStartMin = t.maghribMin,
                elapsedSinceStartSec = nowSec - maghribS,
                currentEndsInSec = ishaS - nowSec,
                nextTitle = "Isha",
                nextStartMin = t.ishaMin,
                nextStartsInSec = ishaS - nowSec,
                activeFarz = PrayerSlot.MAGHRIB,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.MAGHRIB
            )
            else -> LiveWaqtStatus(
                currentTitle = "Isha",
                currentStartMin = t.ishaMin,
                elapsedSinceStartSec = nowSec - ishaS,
                currentEndsInSec = (dayS - nowSec) + fajrS,
                nextTitle = "Fajr",
                nextStartMin = t.fajrMin,
                nextStartsInSec = (dayS - nowSec) + fajrS,
                activeFarz = PrayerSlot.ISHA,
                makroohWarning = makrooh,
                activeWazifaSlot = PrayerSlot.ISHA
            )
        }
    }

    /*
     * Islamic Hijri Calendar & Weekday:
     * In Islam, the new date & weekday start immediately after MAGHRIB!
     * Pass `afterMaghrib = true` when current time >= today's Maghrib (before midnight)
     * so Hijri date & Arabic/Urdu weekday advance by +1 while Gregorian stays until 12:00 AM.
     */
    fun getHijriDate(cal: Calendar, adjustDays: Int, afterMaghrib: Boolean = false): HijriDateInfo {
        val islamicShift = if (afterMaghrib) 1 else 0
        val c = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, adjustDays + islamicShift) }
        val day = c.get(Calendar.DAY_OF_MONTH)
        val month = c.get(Calendar.MONTH) + 1
        val year = c.get(Calendar.YEAR)

        val jd = julianDay(year, month, day).toLong() + 1L
        val l = jd - 1948440L + 10632L
        val n = (l - 1L) / 10631L
        val l2 = l - 10631L * n + 354L
        val j = ((10985L - l2) / 5316L) * ((50L * l2) / 17719L) + (l2 / 5670L) * ((43L * l2) / 15238L)
        val l3 = l2 - ((30L - j) / 15L) * ((17719L * j) / 50L) - (j / 16L) * ((15238L * j) / 43L) + 29L
        val hMonth = ((24L * l3) / 709L).toInt().coerceIn(1, 12)
        val hDay = (l3 - (709L * hMonth) / 24L).toInt().coerceIn(1, 30)
        val hYear = (30L * n + j - 30L).toInt()

        /* Islamic weekday also shifts after Maghrib (e.g., Fri after Maghrib -> As-Sabt / Haftah) */
        val dayCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, islamicShift) }
        val dow = dayCal.get(Calendar.DAY_OF_WEEK).coerceIn(1, 7)
        return HijriDateInfo(
            day = hDay,
            monthIndex = hMonth,
            monthName = HIJRI_MONTHS[hMonth - 1],
            year = hYear,
            arabicDayName = ARABIC_DAYS[dow],
            urduDayName = URDU_DAYS[dow]
        )
    }

    fun isAfterMaghrib(now: Calendar, times: DailyPrayerTimes): Boolean {
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        return nowMin >= times.maghribMin
    }

    /* Great-circle Qibla Bearing (0..360 deg from True North) & Distance in km */
    fun qiblaBearingDegrees(lat: Double, lng: Double): Double {
        val phi1 = Math.toRadians(lat)
        val phi2 = Math.toRadians(KAABA_LAT)
        val dLambda = Math.toRadians(KAABA_LNG - lng)
        val y = sin(dLambda)
        val x = cos(phi1) * tan(phi2) - sin(phi1) * cos(dLambda)
        return fixAngle(Math.toDegrees(atan2(y, x)))
    }

    fun distanceToKaabaKm(lat: Double, lng: Double): Int {
        return distanceKm(lat, lng, KAABA_LAT, KAABA_LNG).roundToInt()
    }

    fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2.0) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2.0)
        return r * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
    }

    fun formatMinutes12h(totalMin: Int): String {
        val m = ((totalMin % 1440) + 1440) % 1440
        val hh = m / 60
        val mm = m % 60
        val ampm = if (hh < 12) "AM" else "PM"
        val h12 = if (hh % 12 == 0) 12 else hh % 12
        return String.format("%02d:%02d %s", h12, mm, ampm)
    }

    fun formatCountdown(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val hh = s / 3600L
        val mm = (s % 3600L) / 60L
        val ss = s % 60L
        return String.format("%02d:%02d:%02d", hh, mm, ss)
    }

    fun formatCompactTimer(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val hh = s / 3600L
        val mm = (s % 3600L) / 60L
        val ss = s % 60L
        return if (hh > 0L) String.format("%d:%02d:%02d", hh, mm, ss)
               else String.format("%02d:%02d", mm, ss)
    }

    fun formatMinutes24h(totalMin: Int): String {
        val m = ((totalMin % 1440) + 1440) % 1440
        return String.format("%02d:%02d", m / 60, m % 60)
    }


    fun rakaatBreakdownFor(prayerName: String): String {
        return when (prayerName.lowercase()) {
            "fajr" -> "2 Sunnat-e-Mu'akkadah  •  2 Farz"
            "zuhr", "dhuhr" -> "4 Sunnat  •  4 Farz  •  2 Sunnat  •  2 Nafl"
            "asr" -> "4 Sunnat (Ghair Mu'akkadah)  •  4 Farz"
            "maghrib" -> "3 Farz  •  2 Sunnat  •  2 Nafl"
            "isha" -> "4 Sunnat  •  4 Farz  •  2 Sunnat  •  2 Nafl  •  3 Witr  •  2 Nafl"
            else -> "Hayya 'alas-Salah  •  Hayya 'alal-Falah"
        }
    }
}

