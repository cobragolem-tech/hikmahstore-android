package com.cobragolem.hikmahwaqt

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

data class WaqtPalette(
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
    val accent: Int,
    val primaryBtnBg: Int,
    val primaryBtnText: Int,
    val outlineStroke: Int,
    val divider: Int,
    val activeRowBg: Int,
    val warnBg: Int,
    val warnText: Int
)

object WaqtTheme {
    val DARK = WaqtPalette(
        dark = true,
        bg = Color.parseColor("#111312"),
        surface = Color.parseColor("#1B1E1C"),
        surfaceElevated = Color.parseColor("#242926"),
        navBg = Color.parseColor("#171A18"),
        navActivePill = Color.parseColor("#14452B"),
        navActiveIcon = Color.parseColor("#A7F3D0"),
        navIdleIcon = Color.parseColor("#9CA3AF"),
        textPrimary = Color.parseColor("#F1F5F3"),
        textSecondary = Color.parseColor("#9CA8A1"),
        accent = Color.parseColor("#34D399"),
        primaryBtnBg = Color.parseColor("#34D399"),
        primaryBtnText = Color.parseColor("#052E16"),
        outlineStroke = Color.parseColor("#36413B"),
        divider = Color.parseColor("#27302B"),
        activeRowBg = Color.parseColor("#133623"),
        warnBg = Color.parseColor("#3B2314"),
        warnText = Color.parseColor("#FDBA74")
    )

    val LIGHT = WaqtPalette(
        dark = false,
        bg = Color.parseColor("#F8FAF9"),
        surface = Color.parseColor("#FFFFFF"),
        surfaceElevated = Color.parseColor("#ECF3EF"),
        navBg = Color.parseColor("#FFFFFF"),
        navActivePill = Color.parseColor("#D1FAE5"),
        navActiveIcon = Color.parseColor("#065F46"),
        navIdleIcon = Color.parseColor("#525E57"),
        textPrimary = Color.parseColor("#111814"),
        textSecondary = Color.parseColor("#57655D"),
        accent = Color.parseColor("#15803D"),
        primaryBtnBg = Color.parseColor("#15803D"),
        primaryBtnText = Color.parseColor("#FFFFFF"),
        outlineStroke = Color.parseColor("#CBD5CF"),
        divider = Color.parseColor("#E3EAE6"),
        activeRowBg = Color.parseColor("#DCFCE7"),
        warnBg = Color.parseColor("#FEF3C7"),
        warnText = Color.parseColor("#92400E")
    )

    fun roundedBox(fill: Int, radiusPx: Float, strokeCol: Int = 0, strokePx: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, strokeCol)
        }
    }
}

enum class WaqtIconType {
    WAQT_CLOCK,
    MASJID,
    TASBIH,
    QIBLA,
    SUN,
    MOON,
    MENU_LINES,
    ARROW_BACK,
    PIN,
    BELL_ON,
    BELL_OFF,
    CHEVRON_RIGHT,
    CLOSE,
    FATIHA_BOOK,
    REFRESH
}

class WaqtIconView(
    context: Context,
    private val type: WaqtIconType,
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
        canvas.save()
        canvas.translate((w - s) * 0.5f, (h - s) * 0.5f)
        canvas.scale(s / 24f, s / 24f)

        p.color = tintColor
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = if (filled) 2.2f else 1.9f

        when (type) {
            WaqtIconType.WAQT_CLOCK -> {
                p.style = Paint.Style.STROKE
                canvas.drawCircle(12f, 12f, 8.6f, p)
                canvas.drawLine(12f, 7.2f, 12f, 12.2f, p)
                canvas.drawLine(12f, 12.2f, 15.8f, 14.2f, p)
            }
            WaqtIconType.MASJID -> {
                p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
                path.reset()
                path.moveTo(5.5f, 13.5f)
                path.cubicTo(5.5f, 8.8f, 9.5f, 7.5f, 12f, 4.5f)
                path.cubicTo(14.5f, 7.5f, 18.5f, 8.8f, 18.5f, 13.5f)
                path.close()
                canvas.drawPath(path, p)
                p.style = Paint.Style.STROKE
                canvas.drawRect(4.5f, 13.5f, 19.5f, 19.8f, p)
                canvas.drawLine(3.2f, 19.8f, 20.8f, 19.8f, p)
            }
            WaqtIconType.TASBIH -> {
                /* Clean ring of prayer beads */
                p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
                val count = 8
                for (i in 0 until count) {
                    val a = i * 2.0 * Math.PI / count - Math.PI / 2.0
                    val bx = (12.0 + cos(a) * 6.8).toFloat()
                    val by = (11.2 + sin(a) * 6.8).toFloat()
                    canvas.drawCircle(bx, by, 1.55f, p)
                }
                p.style = Paint.Style.STROKE
                canvas.drawLine(12f, 18.0f, 12f, 21.2f, p)
            }
            WaqtIconType.QIBLA -> {
                p.style = Paint.Style.STROKE
                canvas.drawCircle(12f, 12f, 8.6f, p)
                p.style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
                path.reset()
                path.moveTo(15.8f, 8.2f)
                path.lineTo(13.2f, 13.8f)
                path.lineTo(8.2f, 15.8f)
                path.lineTo(10.8f, 10.2f)
                path.close()
                canvas.drawPath(path, p)
            }
            WaqtIconType.SUN -> {
                p.style = Paint.Style.STROKE
                canvas.drawCircle(12f, 12f, 4.2f, p)
                for (i in 0 until 8) {
                    val a = i * Math.PI / 4.0
                    canvas.drawLine(
                        (12.0 + cos(a) * 6.8).toFloat(), (12.0 + sin(a) * 6.8).toFloat(),
                        (12.0 + cos(a) * 9.0).toFloat(), (12.0 + sin(a) * 9.0).toFloat(), p
                    )
                }
            }
            WaqtIconType.MOON -> {
                p.style = Paint.Style.STROKE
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
            WaqtIconType.MENU_LINES -> {
                p.style = Paint.Style.STROKE
                canvas.drawLine(4.5f, 7.0f, 19.5f, 7.0f, p)
                canvas.drawLine(4.5f, 12.0f, 19.5f, 12.0f, p)
                canvas.drawLine(4.5f, 17.0f, 19.5f, 17.0f, p)
            }
            WaqtIconType.ARROW_BACK -> {
                p.style = Paint.Style.STROKE
                canvas.drawLine(19f, 12f, 5.5f, 12f, p)
                path.reset(); path.moveTo(11.5f, 6f); path.lineTo(5.5f, 12f); path.lineTo(11.5f, 18f)
                canvas.drawPath(path, p)
            }
            WaqtIconType.PIN -> {
                p.style = Paint.Style.STROKE
                path.reset()
                path.moveTo(12f, 20.5f)
                path.cubicTo(12f, 20.5f, 18f, 14.4f, 18f, 9.8f)
                path.cubicTo(18f, 6.2f, 15.3f, 3.6f, 12f, 3.6f)
                path.cubicTo(8.7f, 3.6f, 6f, 6.2f, 6f, 9.8f)
                path.cubicTo(6f, 14.4f, 12f, 20.5f, 12f, 20.5f)
                path.close()
                canvas.drawPath(path, p)
                canvas.drawCircle(12f, 9.8f, 2.2f, p)
            }
            WaqtIconType.BELL_ON, WaqtIconType.BELL_OFF -> {
                p.style = Paint.Style.STROKE
                path.reset()
                path.moveTo(6.2f, 16.5f)
                path.lineTo(17.8f, 16.5f)
                path.lineTo(16.5f, 14.5f)
                path.lineTo(16.5f, 10.2f)
                path.cubicTo(16.5f, 7.4f, 14.5f, 5.2f, 12f, 5.2f)
                path.cubicTo(9.5f, 5.2f, 7.5f, 7.4f, 7.5f, 10.2f)
                path.lineTo(7.5f, 14.5f)
                path.close()
                canvas.drawPath(path, p)
                canvas.drawArc(RectF(10.2f, 17.0f, 13.8f, 20.0f), 0f, 180f, false, p)
                if (type == WaqtIconType.BELL_OFF) {
                    canvas.drawLine(4.5f, 4.5f, 19.5f, 19.5f, p)
                }
            }
            WaqtIconType.CHEVRON_RIGHT -> {
                p.style = Paint.Style.STROKE
                path.reset(); path.moveTo(9.5f, 6.5f); path.lineTo(15f, 12f); path.lineTo(9.5f, 17.5f)
                canvas.drawPath(path, p)
            }
            WaqtIconType.CLOSE -> {
                p.style = Paint.Style.STROKE
                canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, p)
                canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, p)
            }
            WaqtIconType.FATIHA_BOOK -> {
                p.style = Paint.Style.STROKE
                path.reset()
                path.moveTo(12f, 6.5f)
                path.quadTo(8.5f, 4.8f, 4.2f, 6.2f)
                path.lineTo(4.2f, 18.2f)
                path.quadTo(8.5f, 16.8f, 12f, 18.5f)
                path.quadTo(15.5f, 16.8f, 19.8f, 18.2f)
                path.lineTo(19.8f, 6.2f)
                path.quadTo(15.5f, 4.8f, 12f, 6.5f)
                canvas.drawPath(path, p)
                canvas.drawLine(12f, 6.5f, 12f, 18.5f, p)
            }
            WaqtIconType.REFRESH -> {
                p.style = Paint.Style.STROKE
                rect.set(5f, 5f, 19f, 19f)
                canvas.drawArc(rect, -35f, 290f, false, p)
                path.reset(); path.moveTo(16.2f, 4.5f); path.lineTo(19.4f, 7.8f); path.lineTo(15.2f, 8.6f)
                canvas.drawPath(path, p)
            }
        }
        canvas.restore()
    }
}

class WaqtLogoView(context: Context) : View(context) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val starPath = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = min(width.toFloat(), height.toFloat())
        val r = s * 0.24f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#0F2E1D")
        canvas.drawRoundRect(rect, r, r, p)
        p.color = Color.parseColor("#22B14C")
        canvas.drawCircle(s * 0.48f, s * 0.50f, s * 0.30f, p)
        p.color = Color.parseColor("#0F2E1D")
        canvas.drawCircle(s * 0.59f, s * 0.45f, s * 0.24f, p)
        p.color = Color.parseColor("#A7F3D0")
        val cx = s * 0.67f; val cy = s * 0.37f
        starPath.reset()
        for (i in 0 until 8) {
            val a = -Math.PI / 2.0 + i * Math.PI / 4.0
            val rad = if (i % 2 == 0) s * 0.09f else s * 0.032f
            val px = (cx + cos(a) * rad).toFloat()
            val py = (cy + sin(a) * rad).toFloat()
            if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
        }
        starPath.close()
        canvas.drawPath(starPath, p)
    }
}

