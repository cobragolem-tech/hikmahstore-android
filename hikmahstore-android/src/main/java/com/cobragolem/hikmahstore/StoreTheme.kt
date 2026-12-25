package com.cobragolem.hikmahstore

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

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
    val chipActiveText: Int
)

object StoreTheme {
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
        chipActiveText = Color.parseColor("#C2E7FF")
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
        chipActiveText = Color.parseColor("#001D35")
    )

    fun roundedBox(fill: Int, radiusPx: Float, strokeCol: Int = 0, strokePx: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeCol)
        }
    }

    fun topRoundedBox(fill: Int, radiusPx: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f)
            setColor(fill)
        }
    }

    fun gradientCard(startCol: Int, endCol: Int, radiusPx: Float): GradientDrawable {
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startCol, endCol)).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
    }
}

enum class MaterialIconType {
    APPS,
    SEARCH,
    UPDATES,
    INFO_CIRCLE,
    THEME_SUN,
    THEME_MOON,
    DOWNLOAD_TRAY,
    MENU_LINES,
    ARROW_BACK,
    CLOSE,
    CHEVRON_RIGHT,
    CHEVRON_LEFT
}

/* Modern Material 3 Vector Icons */
class MaterialIconView(
    context: Context,
    private val type: MaterialIconType,
    private val tintColor: Int,
    private val filled: Boolean = false
) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val s = min(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s / 24f, s / 24f)

        p.color = tintColor
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = 1.95f

        when (type) {
            MaterialIconType.APPS -> {
                p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
                val r = 2.1f
                rect.set(3.5f, 3.5f, 10.5f, 10.5f); canvas.drawRoundRect(rect, r, r, p)
                rect.set(13.5f, 3.5f, 20.5f, 10.5f); canvas.drawRoundRect(rect, r, r, p)
                rect.set(3.5f, 13.5f, 10.5f, 20.5f); canvas.drawRoundRect(rect, r, r, p)
                rect.set(13.5f, 13.5f, 20.5f, 20.5f); canvas.drawRoundRect(rect, r, r, p)
            }
            MaterialIconType.SEARCH -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = if (filled) 2.35f else 1.95f
                canvas.drawCircle(10.5f, 10.5f, 6.5f, p)
                canvas.drawLine(15.4f, 15.4f, 20.2f, 20.2f, p)
            }
            MaterialIconType.UPDATES, MaterialIconType.DOWNLOAD_TRAY -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = if (filled) 2.25f else 1.95f
                canvas.drawLine(12f, 4.2f, 12f, 14.5f, p)
                path.reset()
                path.moveTo(7.8f, 10.6f)
                path.lineTo(12f, 14.8f)
                path.lineTo(16.2f, 10.6f)
                canvas.drawPath(path, p)
                path.reset()
                path.moveTo(4.5f, 16.5f)
                path.lineTo(4.5f, 18.2f)
                path.quadTo(4.5f, 19.8f, 6.2f, 19.8f)
                path.lineTo(17.8f, 19.8f)
                path.quadTo(19.5f, 19.8f, 19.5f, 18.2f)
                path.lineTo(19.5f, 16.5f)
                canvas.drawPath(path, p)
            }
            MaterialIconType.INFO_CIRCLE -> {
                /* Crisp Material 3 About / Info icon */
                p.style = Paint.Style.STROKE
                p.strokeWidth = if (filled) 2.25f else 1.95f
                canvas.drawCircle(12f, 12f, 8.6f, p)
                canvas.drawLine(12f, 11.2f, 12f, 16.2f, p)
                p.style = Paint.Style.FILL
                canvas.drawCircle(12f, 8.0f, 1.15f, p)
            }
            MaterialIconType.MENU_LINES -> {
                /* 3 crisp horizontal lines (Settings / Menu button) */
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.0f
                canvas.drawLine(4.5f, 7.0f, 19.5f, 7.0f, p)
                canvas.drawLine(4.5f, 12.0f, 19.5f, 12.0f, p)
                canvas.drawLine(4.5f, 17.0f, 19.5f, 17.0f, p)
            }
            MaterialIconType.ARROW_BACK -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.1f
                canvas.drawLine(19f, 12f, 5.5f, 12f, p)
                path.reset()
                path.moveTo(11.5f, 6.0f)
                path.lineTo(5.5f, 12.0f)
                path.lineTo(11.5f, 18.0f)
                canvas.drawPath(path, p)
            }
            MaterialIconType.THEME_SUN -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.9f
                canvas.drawCircle(12f, 12f, 4.2f, p)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    val x1 = (12.0 + cos(a) * 6.8).toFloat()
                    val y1 = (12.0 + sin(a) * 6.8).toFloat()
                    val x2 = (12.0 + cos(a) * 9.0).toFloat()
                    val y2 = (12.0 + sin(a) * 9.0).toFloat()
                    canvas.drawLine(x1, y1, x2, y2, p)
                }
            }
            MaterialIconType.THEME_MOON -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.95f
                path.reset()
                path.moveTo(19.2f, 14.4f)
                path.cubicTo(17.8f, 15.1f, 16.2f, 15.3f, 14.5f, 14.9f)
                path.cubicTo(11.1f, 14.1f, 9.0f, 10.6f, 9.8f, 7.2f)
                path.cubicTo(10.1f, 5.9f, 10.8f, 4.8f, 11.7f, 4.0f)
                path.cubicTo(7.3f, 4.2f, 3.9f, 7.9f, 4.1f, 12.4f)
                path.cubicTo(4.3f, 16.9f, 8.1f, 20.3f, 12.6f, 20.1f)
                path.cubicTo(15.7f, 20.0f, 18.2f, 17.8f, 19.2f, 14.4f)
                path.close()
                canvas.drawPath(path, p)
            }
            MaterialIconType.CLOSE -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.0f
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p)
                canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p)
            }
            MaterialIconType.CHEVRON_RIGHT -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.0f
                path.reset()
                path.moveTo(9.5f, 6.5f); path.lineTo(15.0f, 12.0f); path.lineTo(9.5f, 17.5f)
                canvas.drawPath(path, p)
            }
            MaterialIconType.CHEVRON_LEFT -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 2.0f
                path.reset()
                path.moveTo(14.5f, 6.5f); path.lineTo(9.0f, 12.0f); path.lineTo(14.5f, 17.5f)
                canvas.drawPath(path, p)
            }
        }
        canvas.restore()
    }
}

/* Hikmah Store's own brand icon (blue shopping bag) */
class StoreLogoView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width.toFloat(), height.toFloat())
        val r = s * 0.22f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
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
}

