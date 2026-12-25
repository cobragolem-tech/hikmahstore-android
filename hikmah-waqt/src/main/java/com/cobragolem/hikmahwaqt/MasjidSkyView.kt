package com.cobragolem.hikmahwaqt

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/*
 * Ultra-fast 2.5D Layered Masjid + Garden + Real-Time Sun/Moon Sky Canvas.
 * Smoothly shifts lighting across Fajr, Sunrise, Morning, Noon, Asr, Maghrib (crimson-orange), and Night!
 * Zero bitmap bloat, silky 60 FPS on any Android phone.
 */
class MasjidSkyView(context: Context) : View(context) {

    private var currentMinOfDay: Float = 720f
    private var sunriseMin: Float = 420f
    private var maghribMin: Float = 1080f
    private var fajrMin: Float = 345f
    private var ishaMin: Float = 1160f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val clipRect = RectF()
    private val clipPath = Path()

    private val starSeeds = floatArrayOf(
        0.08f, 0.14f, 0.16f, 0.28f, 0.25f, 0.11f, 0.34f, 0.22f,
        0.46f, 0.09f, 0.57f, 0.18f, 0.68f, 0.12f, 0.78f, 0.25f,
        0.87f, 0.14f, 0.93f, 0.29f, 0.41f, 0.31f, 0.63f, 0.27f
    )

    fun updateSky(nowMinOfDay: Float, times: DailyPrayerTimes) {
        currentMinOfDay = nowMinOfDay
        fajrMin = times.fajrMin.toFloat()
        sunriseMin = times.sunriseMin.toFloat()
        maghribMin = times.maghribMin.toFloat()
        ishaMin = times.ishaMin.toFloat()
        invalidate()
    }

    private fun lerpColor(c1: Int, c2: Int, tIn: Float): Int {
        val t = tIn.coerceIn(0f, 1f)
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t).roundToInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t).roundToInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t).roundToInt()
        return Color.rgb(r, g, b)
    }

    private fun computeSkyPalette(): Triple<Int, Int, Float> {
        /* Returns (topColor, horizonColor, nightFactor 0..1) */
        val m = currentMinOfDay
        val noon = (sunriseMin + maghribMin) * 0.5f
        return when {
            m < fajrMin -> Triple(Color.parseColor("#07101E"), Color.parseColor("#11223A"), 1.0f)
            m < sunriseMin -> {
                val t = (m - fajrMin) / max(1f, sunriseMin - fajrMin)
                Triple(
                    lerpColor(Color.parseColor("#0D1B38"), Color.parseColor("#3B5B8C"), t),
                    lerpColor(Color.parseColor("#2B355C"), Color.parseColor("#F59E6C"), t),
                    1.0f - t * 0.85f
                )
            }
            m < sunriseMin + 75f -> {
                val t = (m - sunriseMin) / 75f
                Triple(
                    lerpColor(Color.parseColor("#3B5B8C"), Color.parseColor("#1565A6"), t),
                    lerpColor(Color.parseColor("#F59E6C"), Color.parseColor("#6BB6E8"), t),
                    (0.15f - t * 0.15f).coerceAtLeast(0f)
                )
            }
            m < noon + (maghribMin - noon) * 0.45f -> {
                Triple(Color.parseColor("#0F528A"), Color.parseColor("#4EA3DC"), 0.0f)
            }
            m < maghribMin - 25f -> {
                val span = max(1f, (maghribMin - 25f) - (noon + (maghribMin - noon) * 0.45f))
                val t = (m - (noon + (maghribMin - noon) * 0.45f)) / span
                Triple(
                    lerpColor(Color.parseColor("#0F528A"), Color.parseColor("#29426B"), t),
                    lerpColor(Color.parseColor("#4EA3DC"), Color.parseColor("#EA8B56"), t),
                    t * 0.15f
                )
            }
            m < maghribMin + 25f -> {
                /* Classic Maghrib crimson-orange twilight */
                val t = (m - (maghribMin - 25f)) / 50f
                Triple(
                    lerpColor(Color.parseColor("#29426B"), Color.parseColor("#1A1736"), t),
                    lerpColor(Color.parseColor("#EA8B56"), Color.parseColor("#B84A39"), t),
                    0.15f + t * 0.55f
                )
            }
            m < ishaMin -> {
                val t = (m - (maghribMin + 25f)) / max(1f, ishaMin - (maghribMin + 25f))
                Triple(
                    lerpColor(Color.parseColor("#1A1736"), Color.parseColor("#07101E"), t),
                    lerpColor(Color.parseColor("#B84A39"), Color.parseColor("#142642"), t),
                    0.70f + t * 0.30f
                )
            }
            else -> Triple(Color.parseColor("#07101E"), Color.parseColor("#11223A"), 1.0f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val (topCol, botCol, night) = computeSkyPalette()

        /* Rounded clipping mask */
        val cornerR = resources.displayMetrics.density * 20f
        clipRect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(clipRect, cornerR, cornerR, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)

        /* 1. Real-time Sky Gradient */
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, h, topCol, botCol, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, p)
        p.shader = null

        /* 2. Twinkling Stars during Night / Fajr / Maghrib dusk */
        if (night > 0.25f) {
            val starAlpha = ((night - 0.25f) / 0.75f * 210f).roundToInt().coerceIn(0, 220)
            p.color = Color.argb(starAlpha, 240, 248, 255)
            for (i in starSeeds.indices step 2) {
                val sx = starSeeds[i] * w
                val sy = starSeeds[i + 1] * h * 0.72f
                val sr = if ((i / 2) % 3 == 0) 2.2f else 1.3f
                canvas.drawCircle(sx, sy, sr, p)
            }
        }

        /* 3. Live Sun or Crescent Moon moving across the sky arc */
        val isDay = currentMinOfDay in sunriseMin..maghribMin
        val arcProgress = if (isDay) {
            ((currentMinOfDay - sunriseMin) / max(1f, maghribMin - sunriseMin)).coerceIn(0f, 1f)
        } else {
            val nightLen = (1440f - maghribMin) + sunriseMin
            val elapsed = if (currentMinOfDay >= maghribMin) currentMinOfDay - maghribMin
                          else (1440f - maghribMin) + currentMinOfDay
            (elapsed / max(1f, nightLen)).coerceIn(0f, 1f)
        }

        val cx = w * (0.10f + 0.80f * arcProgress)
        val cy = h * (0.58f - 0.44f * sin(arcProgress * Math.PI).toFloat())

        if (isDay) {
            val sunR = min(w, h) * 0.085f
            val sunColor = if (arcProgress < 0.12f || arcProgress > 0.88f)
                Color.parseColor("#FDBA74") else Color.parseColor("#FEF08A")
            p.shader = RadialGradient(
                cx, cy, sunR * 3.0f,
                intArrayOf(Color.argb(120, Color.red(sunColor), Color.green(sunColor), Color.blue(sunColor)), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, sunR * 3.0f, p)
            p.shader = null
            p.color = sunColor
            canvas.drawCircle(cx, cy, sunR, p)
        } else {
            val moonR = min(w, h) * 0.068f
            p.shader = RadialGradient(
                cx, cy, moonR * 2.8f,
                intArrayOf(Color.argb(85, 226, 232, 240), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, moonR * 2.8f, p)
            p.shader = null
            p.color = Color.parseColor("#F8FAFC")
            canvas.drawCircle(cx, cy, moonR, p)
            p.color = lerpColor(topCol, botCol, (cy / h).coerceIn(0f, 1f))
            canvas.drawCircle(cx + moonR * 0.40f, cy - moonR * 0.18f, moonR * 0.86f, p)
        }

        /* 4. Distant Layered Hills */
        val hillFar = lerpColor(Color.parseColor("#184E36"), Color.parseColor("#0B2018"), night)
        val hillNear = lerpColor(Color.parseColor("#113D29"), Color.parseColor("#081711"), night)
        p.color = hillFar
        path.reset()
        path.moveTo(0f, h)
        path.lineTo(0f, h * 0.76f)
        path.quadTo(w * 0.28f, h * 0.64f, w * 0.56f, h * 0.74f)
        path.quadTo(w * 0.80f, h * 0.82f, w, h * 0.70f)
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, p)

        /* 5. Classic Multi-Dome Masjid Silhouette on Right-Center */
        val masjidColor = lerpColor(Color.parseColor("#123022"), Color.parseColor("#0A1713"), night)
        val domeHighlight = lerpColor(Color.parseColor("#1C4733"), Color.parseColor("#11261E"), night)
        val mx = w * 0.74f
        val baseY = h * 0.86f
        val mw = w * 0.34f
        val mh = h * 0.24f

        /* Left & Right Minarets */
        p.color = masjidColor
        val minW = mw * 0.09f
        val minH = mh * 1.65f
        for (sign in listOf(-1f, 1f)) {
            val lx = mx + sign * mw * 0.44f - minW * 0.5f
            canvas.drawRect(lx, baseY - minH, lx + minW, baseY, p)
            /* Minaret balcony & spire */
            canvas.drawRect(lx - minW * 0.25f, baseY - minH * 0.78f, lx + minW * 1.25f, baseY - minH * 0.72f, p)
            path.reset()
            path.moveTo(lx, baseY - minH)
            path.lineTo(lx + minW * 0.5f, baseY - minH - minW * 1.5f)
            path.lineTo(lx + minW, baseY - minH)
            path.close()
            canvas.drawPath(path, p)
        }

        /* Main Masjid Body */
        canvas.drawRect(mx - mw * 0.36f, baseY - mh * 0.78f, mx + mw * 0.36f, baseY, p)

        /* Center Onion Dome + 2 Side Domes */
        p.color = domeHighlight
        path.reset()
        path.moveTo(mx - mw * 0.22f, baseY - mh * 0.76f)
        path.cubicTo(mx - mw * 0.22f, baseY - mh * 1.28f, mx - mw * 0.05f, baseY - mh * 1.38f, mx, baseY - mh * 1.60f)
        path.cubicTo(mx + mw * 0.05f, baseY - mh * 1.38f, mx + mw * 0.22f, baseY - mh * 1.28f, mx + mw * 0.22f, baseY - mh * 0.76f)
        path.close()
        canvas.drawPath(path, p)

        for (sign in listOf(-1f, 1f)) {
            val sx = mx + sign * mw * 0.25f
            canvas.drawArc(
                RectF(sx - mw * 0.09f, baseY - mh * 1.05f, sx + mw * 0.09f, baseY - mh * 0.55f),
                180f, 180f, true, p
            )
        }

        /* Warm Golden Lit Masjid Arches at Evening/Night */
        val winAlpha = (80 + night * 170).roundToInt().coerceIn(70, 245)
        p.color = Color.argb(winAlpha, 253, 224, 130)
        val archW = mw * 0.09f
        val archH = mh * 0.38f
        for (i in -1..1) {
            val ax = mx + i * mw * 0.16f
            canvas.drawRoundRect(
                RectF(ax - archW * 0.5f, baseY - archH - mh * 0.08f, ax + archW * 0.5f, baseY - mh * 0.06f),
                archW * 0.5f, archW * 0.5f, p
            )
        }

        /* 6. Foreground Garden Lawn + Trees */
        p.color = hillNear
        path.reset()
        path.moveTo(0f, h)
        path.lineTo(0f, h * 0.84f)
        path.quadTo(w * 0.32f, h * 0.78f, w * 0.65f, h * 0.85f)
        path.quadTo(w * 0.84f, h * 0.89f, w, h * 0.83f)
        path.lineTo(w, h)
        path.close()
        canvas.drawPath(path, p)

        /* Soft Cypress Garden Trees on Left & Far Right */
        val treeCol = lerpColor(Color.parseColor("#0D3322"), Color.parseColor("#06120D"), night)
        p.color = treeCol
        val trees = arrayOf(0.08f to 0.14f, 0.15f to 0.18f, 0.22f to 0.12f, 0.94f to 0.16f)
        for ((txFrac, thFrac) in trees) {
            val tx = w * txFrac
            val ty = h * 0.88f
            val tw = w * 0.032f
            val th = h * thFrac
            canvas.drawOval(RectF(tx - tw, ty - th, tx + tw, ty), p)
        }

        /* 7. Bottom readability scrim so white hero text stays 100% crisp at Noon AND Night! */
        p.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(Color.argb(95, 6, 18, 12), Color.argb(65, 6, 18, 12), Color.argb(155, 6, 18, 12)),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, p)
        p.shader = null
        canvas.restore()
    }
}

