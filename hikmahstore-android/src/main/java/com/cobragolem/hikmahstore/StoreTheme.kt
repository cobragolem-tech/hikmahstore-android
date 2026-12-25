package com.cobragolem.hikmahstore

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.min

data class StorePalette(
    val dark: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceElevated: Int,
    val navBg: Int,
    val navActivePill: Int,
    val navActiveIcon: Int,
    val navIdleIcon: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val accentBlue: Int,
    val primaryBtnBg: Int,
    val primaryBtnText: Int,
    val outlineStroke: Int,
    val divider: Int,
    val chipBg: Int,
    val chipActiveBg: Int,
    val chipActiveText: Int,
    val badgeRed: Int
)

object StoreTheme {
    /* Exact Material You Google Play Store Dark & Light Tokens */
    val DARK = StorePalette(
        dark = true,
        bg = Color.parseColor("#131314"),
        surface = Color.parseColor("#1E1F22"),
        surfaceElevated = Color.parseColor("#282A2D"),
        navBg = Color.parseColor("#1B1C1E"),
        navActivePill = Color.parseColor("#004A77"),
        navActiveIcon = Color.parseColor("#C2E7FF"),
        navIdleIcon = Color.parseColor("#C4C7C5"),
        textPrimary = Color.parseColor("#E3E3E3"),
        textSecondary = Color.parseColor("#9AA0A6"),
        accentBlue = Color.parseColor("#A8C7FA"),
        primaryBtnBg = Color.parseColor("#A8C7FA"),
        primaryBtnText = Color.parseColor("#062E6F"),
        outlineStroke = Color.parseColor("#444746"),
        divider = Color.parseColor("#2C2E30"),
        chipBg = Color.parseColor("#1E1F22"),
        chipActiveBg = Color.parseColor("#004A77"),
        chipActiveText = Color.parseColor("#C2E7FF"),
        badgeRed = Color.parseColor("#F2B8B5")
    )

    val LIGHT = StorePalette(
        dark = false,
        bg = Color.parseColor("#FFFFFF"),
        surface = Color.parseColor("#F0F4F9"),
        surfaceElevated = Color.parseColor("#E8EEF6"),
        navBg = Color.parseColor("#F3F6FA"),
        navActivePill = Color.parseColor("#C2E7FF"),
        navActiveIcon = Color.parseColor("#001D35"),
        navIdleIcon = Color.parseColor("#444746"),
        textPrimary = Color.parseColor("#1F1F1F"),
        textSecondary = Color.parseColor("#5F6368"),
        accentBlue = Color.parseColor("#0B57D0"),
        primaryBtnBg = Color.parseColor("#0B57D0"),
        primaryBtnText = Color.parseColor("#FFFFFF"),
        outlineStroke = Color.parseColor("#C4C7C5"),
        divider = Color.parseColor("#E1E3E1"),
        chipBg = Color.parseColor("#F0F4F9"),
        chipActiveBg = Color.parseColor("#C2E7FF"),
        chipActiveText = Color.parseColor("#001D35"),
        badgeRed = Color.parseColor("#B3261E")
    )

    fun roundedBox(fill: Int, radiusPx: Float, strokeCol: Int = 0, strokePx: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeCol)
        }
    }

    fun gradientCard(startCol: Int, endCol: Int, radiusPx: Float): GradientDrawable {
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startCol, endCol)).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
    }
}

/* Crisp Custom Vector App Icon View — matches Hikmah OS icons natively! */
class AppBadgeIconView(
    context: Context,
    private val iconType: String,
    private val accentHex: String
) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h)
        val r = s * 0.22f
        val accent = try { Color.parseColor(accentHex) } catch (_: Exception) { Color.parseColor("#1E88E5") }

        rect.set(0f, 0f, w, h)

        when (iconType) {
            "store" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#152238")
                canvas.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.065f
                p.strokeCap = Paint.Cap.ROUND
                p.color = Color.parseColor("#9CD4FF")
                canvas.drawArc(RectF(s * 0.34f, s * 0.14f, s * 0.66f, s * 0.44f), 180f, 180f, false, p)
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#1E88E5")
                canvas.drawRoundRect(RectF(s * 0.16f, s * 0.34f, s * 0.84f, s * 0.84f), s * 0.10f, s * 0.10f, p)
                p.color = Color.WHITE
                canvas.drawRect(s * 0.33f, s * 0.49f, s * 0.42f, s * 0.72f, p)
                canvas.drawRect(s * 0.58f, s * 0.49f, s * 0.67f, s * 0.72f, p)
                canvas.drawRect(s * 0.33f, s * 0.57f, s * 0.67f, s * 0.64f, p)
            }
            "paint" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#1D2330")
                canvas.drawRoundRect(rect, r, r, p)
                p.color = Color.parseColor("#2B9BF0")
                canvas.drawCircle(s * 0.48f, s * 0.50f, s * 0.34f, p)
                p.color = Color.parseColor("#ED1C24"); canvas.drawCircle(s * 0.30f, s * 0.44f, s * 0.065f, p)
                p.color = Color.parseColor("#FFF200"); canvas.drawCircle(s * 0.42f, s * 0.30f, s * 0.065f, p)
                p.color = Color.parseColor("#22B14C"); canvas.drawCircle(s * 0.58f, s * 0.30f, s * 0.065f, p)
                p.color = Color.parseColor("#A349A4"); canvas.drawCircle(s * 0.68f, s * 0.44f, s * 0.065f, p)
                p.color = Color.WHITE; canvas.drawCircle(s * 0.35f, s * 0.63f, s * 0.065f, p)
                p.color = Color.parseColor("#FF9800")
                p.strokeWidth = s * 0.10f
                p.strokeCap = Paint.Cap.ROUND
                p.style = Paint.Style.STROKE
                canvas.drawLine(s * 0.60f, s * 0.62f, s * 0.80f, s * 0.42f, p)
            }
            "waqt" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#0F2E1D")
                canvas.drawRoundRect(rect, r, r, p)
                p.color = Color.parseColor("#22B14C")
                canvas.drawCircle(s * 0.52f, s * 0.50f, s * 0.30f, p)
                p.color = Color.parseColor("#0F2E1D")
                canvas.drawCircle(s * 0.62f, s * 0.45f, s * 0.25f, p)
                p.color = Color.parseColor("#A7F3D0")
                canvas.drawCircle(s * 0.68f, s * 0.36f, s * 0.055f, p)
            }
            "connect" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#0E293B")
                canvas.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.065f
                p.color = Color.parseColor("#60CDFF")
                canvas.drawRoundRect(RectF(s * 0.18f, s * 0.26f, s * 0.66f, s * 0.62f), s * 0.06f, s * 0.06f, p)
                p.color = Color.WHITE
                canvas.drawRoundRect(RectF(s * 0.54f, s * 0.42f, s * 0.82f, s * 0.78f), s * 0.06f, s * 0.06f, p)
            }
            "scan" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#331F0E")
                canvas.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.065f
                p.color = Color.parseColor("#FF9800")
                canvas.drawRoundRect(RectF(s * 0.26f, s * 0.20f, s * 0.74f, s * 0.80f), s * 0.06f, s * 0.06f, p)
                p.color = Color.parseColor("#FFD180")
                canvas.drawLine(s * 0.18f, s * 0.50f, s * 0.82f, s * 0.50f, p)
            }
            "hub" -> {
                p.style = Paint.Style.FILL
                p.color = Color.parseColor("#24173B")
                canvas.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = s * 0.07f
                p.color = Color.parseColor("#C084FC")
                canvas.drawCircle(s * 0.50f, s * 0.50f, s * 0.28f, p)
                p.style = Paint.Style.FILL
                p.color = Color.WHITE
                canvas.drawCircle(s * 0.50f, s * 0.50f, s * 0.10f, p)
            }
            else -> {
                p.style = Paint.Style.FILL
                p.color = accent
                canvas.drawRoundRect(rect, r, r, p)
                p.color = Color.WHITE
                p.textAlign = Paint.Align.CENTER
                p.textSize = s * 0.44f
                p.typeface = Typeface.DEFAULT_BOLD
                canvas.drawText("H", s * 0.50f, s * 0.66f, p)
            }
        }
    }
}

