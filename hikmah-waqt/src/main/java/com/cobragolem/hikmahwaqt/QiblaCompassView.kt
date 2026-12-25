package com.cobragolem.hikmahwaqt

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

class QiblaCompassView(context: Context) : View(context) {

    var qiblaBearing: Float = 280f
    var phoneAzimuth: Float = 0f
    var darkMode: Boolean = true

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    fun updateHeading(azimuthDeg: Float, qiblaDeg: Float, dark: Boolean) {
        phoneAzimuth = azimuthDeg
        qiblaBearing = qiblaDeg
        darkMode = dark
        invalidate()
    }

    fun angleDiffToQibla(): Float {
        var diff = (qiblaBearing - phoneAzimuth) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return diff
    }

    fun isAligned(): Boolean = abs(angleDiffToQibla()) <= 4.0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val r = min(w, h) * 0.42f
        val aligned = isAligned()

        val ringBg = if (darkMode) Color.parseColor("#181D1A") else Color.WHITE
        val ringStroke = if (aligned) Color.parseColor("#22B14C")
                         else if (darkMode) Color.parseColor("#324038") else Color.parseColor("#CBD5CF")
        val tickCol = if (darkMode) Color.parseColor("#6B7B72") else Color.parseColor("#94A3B8")
        val txtCol = if (darkMode) Color.parseColor("#E5ECE8") else Color.parseColor("#1E293B")

        /* Alignment Glow */
        if (aligned) {
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(
                cx, cy, r * 1.18f,
                intArrayOf(Color.argb(95, 34, 177, 76), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 1.18f, p)
            p.shader = null
        }

        /* Outer Compass Body */
        p.style = Paint.Style.FILL
        p.color = ringBg
        canvas.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = if (aligned) 7f else 4f
        p.color = ringStroke
        canvas.drawCircle(cx, cy, r, p)

        /* Fixed top phone-heading marker */
        p.style = Paint.Style.FILL
        p.color = if (aligned) Color.parseColor("#22B14C") else Color.parseColor("#F59E0B")
        path.reset()
        path.moveTo(cx, cy - r - 18f)
        path.lineTo(cx - 10f, cy - r - 3f)
        path.lineTo(cx + 10f, cy - r - 3f)
        path.close()
        canvas.drawPath(path, p)

        /* Rotating Dial (-phoneAzimuth) */
        canvas.save()
        canvas.rotate(-phoneAzimuth, cx, cy)

        /* 72 Degree Ticks */
        p.style = Paint.Style.STROKE
        for (deg in 0 until 360 step 5) {
            val rad = Math.toRadians(deg.toDouble() - 90.0)
            val major = (deg % 30 == 0)
            val inner = r * (if (major) 0.85f else 0.91f)
            p.color = if (deg == 0) Color.parseColor("#EF4444") else tickCol
            p.strokeWidth = if (major) 3.2f else 1.5f
            canvas.drawLine(
                (cx + cos(rad) * inner).toFloat(), (cy + sin(rad) * inner).toFloat(),
                (cx + cos(rad) * r * 0.96f).toFloat(), (cy + sin(rad) * r * 0.96f).toFloat(), p
            )
        }

        /* Cardinal Labels N / E / S / W */
        p.style = Paint.Style.FILL
        p.textAlign = Paint.Align.CENTER
        p.textSize = r * 0.145f
        p.typeface = Typeface.DEFAULT_BOLD
        val dirs = arrayOf("N" to 0.0, "E" to 90.0, "S" to 180.0, "W" to 270.0)
        for ((lbl, d) in dirs) {
            val rad = Math.toRadians(d - 90.0)
            p.color = if (lbl == "N") Color.parseColor("#EF4444") else txtCol
            val tx = (cx + cos(rad) * r * 0.72f).toFloat()
            val ty = (cy + sin(rad) * r * 0.72f).toFloat() + p.textSize * 0.35f
            canvas.drawText(lbl, tx, ty, p)
        }

        /* Qibla Direction Needle (rotated to qiblaBearing inside North-up dial) */
        canvas.save()
        canvas.rotate(qiblaBearing, cx, cy)

        /* Main Emerald Pointer Arrow */
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#22B14C")
        path.reset()
        path.moveTo(cx, cy - r * 0.78f)
        path.lineTo(cx - r * 0.085f, cy - r * 0.12f)
        path.lineTo(cx + r * 0.085f, cy - r * 0.12f)
        path.close()
        canvas.drawPath(path, p)

        /* Counterweight tail */
        p.color = if (darkMode) Color.parseColor("#3B4740") else Color.parseColor("#CBD5E1")
        path.reset()
        path.moveTo(cx, cy + r * 0.42f)
        path.lineTo(cx - r * 0.06f, cy + r * 0.10f)
        path.lineTo(cx + r * 0.06f, cy + r * 0.10f)
        path.close()
        canvas.drawPath(path, p)

        /* Miniature Kaaba Icon near needle tip */
        val kbS = r * 0.13f
        val kbY = cy - r * 0.85f
        p.color = Color.parseColor("#111111")
        canvas.drawRoundRect(RectF(cx - kbS * 0.5f, kbY - kbS * 0.5f, cx + kbS * 0.5f, kbY + kbS * 0.5f), 4f, 4f, p)
        p.color = Color.parseColor("#FACC15")
        canvas.drawRect(cx - kbS * 0.5f, kbY - kbS * 0.22f, cx + kbS * 0.5f, kbY - kbS * 0.06f, p)

        canvas.restore()
        canvas.restore()

        /* Center Pivot Cap */
        p.style = Paint.Style.FILL
        p.color = Color.parseColor("#22B14C")
        canvas.drawCircle(cx, cy, r * 0.075f, p)
        p.color = ringBg
        canvas.drawCircle(cx, cy, r * 0.032f, p)
    }
}


/* Clean Vector Figure-8 (∞) Phone Calibration Diagram shown whenever compass accuracy is Low or Medium */
class Figure8CalibrationView(context: Context) : View(context) {
    var darkMode: Boolean = true
    var accentColor: Int = Color.parseColor("#F59E0B")

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rx = w * 0.34f
        val ry = h * 0.32f

        /* Infinity / Figure-8 trajectory */
        path.reset()
        path.moveTo(cx, cy)
        path.cubicTo(cx + rx * 0.65f, cy - ry * 1.15f, cx + rx * 1.15f, cy + ry * 1.15f, cx, cy)
        path.cubicTo(cx - rx * 0.65f, cy - ry * 1.15f, cx - rx * 1.15f, cy + ry * 1.15f, cx, cy)

        p.style = Paint.Style.STROKE
        p.strokeWidth = 5f
        p.strokeCap = Paint.Cap.ROUND
        p.color = accentColor
        p.pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
        canvas.drawPath(path, p)
        p.pathEffect = null

        /* Direction arrowheads on both loops */
        p.style = Paint.Style.FILL
        fun drawArrow(ax: Float, ay: Float, dirX: Float) {
            path.reset()
            path.moveTo(ax + dirX * 10f, ay)
            path.lineTo(ax - dirX * 5f, ay - 7f)
            path.lineTo(ax - dirX * 5f, ay + 7f)
            path.close()
            canvas.drawPath(path, p)
        }
        drawArrow(cx + rx * 0.58f, cy - ry * 0.42f, 1f)
        drawArrow(cx - rx * 0.58f, cy + ry * 0.42f, -1f)

        /* Tilted Smartphone icon in center of Figure-8 */
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(-22f)
        val pw = min(w, h) * 0.24f
        val ph = pw * 1.75f
        p.style = Paint.Style.FILL
        p.color = if (darkMode) Color.parseColor("#1E293B") else Color.parseColor("#334155")
        canvas.drawRoundRect(RectF(-pw * 0.5f, -ph * 0.5f, pw * 0.5f, ph * 0.5f), 8f, 8f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = accentColor
        canvas.drawRoundRect(RectF(-pw * 0.5f, -ph * 0.5f, pw * 0.5f, ph * 0.5f), 8f, 8f, p)
        /* Screen glow */
        p.style = Paint.Style.FILL
        p.color = if (darkMode) Color.parseColor("#0F2E1D") else Color.parseColor("#D1FAE5")
        canvas.drawRoundRect(RectF(-pw * 0.38f, -ph * 0.36f, pw * 0.38f, ph * 0.34f), 4f, 4f, p)
        canvas.restore()
    }
}

