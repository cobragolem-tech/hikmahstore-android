package com.cobragolem.hikmahpaint

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import java.util.ArrayDeque
import kotlin.math.*
import kotlin.random.Random

enum class ToolType {
    PENCIL, FILL, TEXT, ERASER, PICKER, PAN, BRUSH, SHAPE
}

enum class BrushType(val label: String) {
    ROUND("Brush"),
    CALLIGRAPHY_1("Calligraphy brush"),
    CALLIGRAPHY_2("Calligraphy pen"),
    AIRBRUSH("Airbrush"),
    OIL("Oil brush"),
    CRAYON("Crayon"),
    MARKER("Marker"),
    NATURAL_PENCIL("Natural pencil"),
    WATERCOLOR("Watercolor brush")
}

enum class ShapeType(val label: String) {
    LINE("Line"),
    CURVE("Curve"),
    OVAL("Oval"),
    RECT("Rectangle"),
    ROUNDED_RECT("Rounded Rect"),
    POLYGON("Polygon"),
    TRIANGLE("Triangle"),
    RIGHT_TRIANGLE("Right Triangle"),
    DIAMOND("Diamond"),
    PENTAGON("Pentagon"),
    HEXAGON("Hexagon"),
    ARROW_RIGHT("Right Arrow"),
    ARROW_LEFT("Left Arrow"),
    ARROW_UP("Up Arrow"),
    ARROW_DOWN("Down Arrow"),
    STAR_4("4-Point Star"),
    STAR_5("5-Point Star"),
    STAR_6("6-Point Star"),
    CALLOUT_RECT("Rect Callout"),
    CALLOUT_OVAL("Oval Callout"),
    CALLOUT_CLOUD("Cloud Callout"),
    HEART("Heart"),
    LIGHTNING("Lightning")
}

data class PaintLayer(
    var name: String,
    var bitmap: Bitmap,
    var visible: Boolean = true,
    var opacity: Int = 255,
    var isBackground: Boolean = false
) {
    fun deepCopy(): PaintLayer = PaintLayer(
        name,
        bitmap.copy(Bitmap.Config.ARGB_8888, true),
        visible,
        opacity,
        isBackground
    )
}

data class UndoState(
    val width: Int,
    val height: Int,
    val activeLayer: Int,
    val layers: List<PaintLayer>
)

class PaintCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var canvasW: Int = 1080
        private set
    var canvasH: Int = 1350
        private set

    val layers = ArrayList<PaintLayer>()
    var activeLayerIndex: Int = 1
    private var layerCounter: Int = 1

    private val undoStack = ArrayDeque<UndoState>()
    private val redoStack = ArrayDeque<UndoState>()
    private val maxUndo = 25

    var tool: ToolType = ToolType.BRUSH
    var prevTool: ToolType = ToolType.BRUSH
    var brush: BrushType = BrushType.ROUND
    var shape: ShapeType = ShapeType.RECT
    var shapeOutline: Boolean = true
    var shapeFill: Boolean = false

    var color1: Int = Color.BLACK
    var color2: Int = Color.WHITE
    var strokeSize: Float = 10f
    var opacityPct: Int = 100
    var fillTolerance: Int = 20

    var darkMode: Boolean = true
    var showGrid: Boolean = false

    /* Viewport pan & zoom */
    var zoom: Float = 1f
        private set
    var panX: Float = 0f
        private set
    var panY: Float = 0f
        private set
    private var needsInitialFit = true

    /* Drawing & Gesture state */
    private var isDrawing = false
    private var isMultiTouch = false
    private var twoFingerDownTime = 0L
    private var twoFingerMoved = false
    private var prevPinchDist = 1f
    private var prevMidX = 0f
    private var prevMidY = 0f

    private var startCx = 0f
    private var startCy = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var curCx = 0f
    private var curCy = 0f
    private var oilDist = 0f

    /* Draft Shape */
    private var shapeDraftActive = false
    private var shX1 = 0f
    private var shY1 = 0f
    private var shX2 = 0f
    private var shY2 = 0f

    /* Draft Text */
    var pendingText: String? = null
    var pendingTextSize: Float = 48f
    var pendingTextBold: Boolean = false
    var pendingTextItalic: Boolean = false
    var textX: Float = 100f
    var textY: Float = 200f

    /* Callbacks */
    var onStateChanged: (() -> Unit)? = null
    var onColorPicked: ((Int) -> Unit)? = null
    var onTextPlaceRequested: ((Float, Float) -> Unit)? = null

    private val paintTmp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val shadowPaint = Paint().apply {
        color = Color.argb(90, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint().apply {
        color = Color.argb(100, 120, 120, 140)
        strokeWidth = 1f
        style = Paint.Style.STROKE
    }
    private val checkerPaintDark = Paint()
    private val checkerPaintLight = Paint()

    init {
        checkerPaintDark.shader = makeCheckerShader(true)
        checkerPaintLight.shader = makeCheckerShader(false)
        initDocument(1080, 1350)
    }

    private fun makeCheckerShader(dark: Boolean): BitmapShader {
        val sz = 24
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val c1 = if (dark) Color.rgb(52, 52, 56) else Color.rgb(218, 218, 218)
        val c2 = if (dark) Color.rgb(68, 68, 72) else Color.WHITE
        val p = Paint()
        p.color = c1
        c.drawRect(0f, 0f, sz.toFloat(), sz.toFloat(), p)
        p.color = c2
        c.drawRect(0f, 0f, sz / 2f, sz / 2f, p)
        c.drawRect(sz / 2f, sz / 2f, sz.toFloat(), sz.toFloat(), p)
        return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    fun initDocument(w: Int, h: Int) {
        canvasW = w.coerceIn(16, 4096)
        canvasH = h.coerceIn(16, 4096)
        layers.clear()
        val bg = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        Canvas(bg).drawColor(Color.WHITE)
        val l1 = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        layers.add(PaintLayer("Background", bg, true, 255, true))
        layers.add(PaintLayer("Layer 1", l1, true, 255, false))
        activeLayerIndex = 1
        layerCounter = 1
        undoStack.clear()
        redoStack.clear()
        shapeDraftActive = false
        needsInitialFit = true
        invalidate()
        onStateChanged?.invoke()
    }

    fun loadBitmapDocument(src: Bitmap) {
        val maxSide = 3072
        val scale = min(1f, maxSide.toFloat() / max(src.width, src.height).toFloat())
        val tw = max(1, (src.width * scale).roundToInt())
        val th = max(1, (src.height * scale).roundToInt())
        val scaled = if (tw != src.width || th != src.height) {
            Bitmap.createScaledBitmap(src, tw, th, true)
        } else {
            src.copy(Bitmap.Config.ARGB_8888, true)
        }

        canvasW = tw
        canvasH = th
        layers.clear()
        val bg = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        Canvas(bg).drawColor(Color.WHITE)
        val l1 = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        Canvas(l1).drawBitmap(scaled, 0f, 0f, null)
        layers.add(PaintLayer("Background", bg, !src.hasAlpha(), 255, true))
        layers.add(PaintLayer("Image", l1, true, 255, false))
        activeLayerIndex = 1
        layerCounter = 1
        undoStack.clear()
        redoStack.clear()
        shapeDraftActive = false
        needsInitialFit = true
        fitToScreen()
        invalidate()
        onStateChanged?.invoke()
    }

    fun activeLayer(): PaintLayer {
        if (layers.isEmpty()) initDocument(canvasW, canvasH)
        activeLayerIndex = activeLayerIndex.coerceIn(0, layers.size - 1)
        return layers[activeLayerIndex]
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()

    private fun captureState(): UndoState = UndoState(
        canvasW, canvasH, activeLayerIndex,
        layers.map { it.deepCopy() }
    )

    private fun restoreState(st: UndoState) {
        canvasW = st.width
        canvasH = st.height
        layers.clear()
        layers.addAll(st.layers.map { it.deepCopy() })
        activeLayerIndex = st.activeLayer.coerceIn(0, max(0, layers.size - 1))
        invalidate()
        onStateChanged?.invoke()
    }

    fun pushUndo() {
        redoStack.clear()
        if (undoStack.size >= maxUndo) undoStack.removeFirst()
        undoStack.addLast(captureState())
        onStateChanged?.invoke()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        if (redoStack.size >= maxUndo) redoStack.removeFirst()
        redoStack.addLast(captureState())
        restoreState(undoStack.removeLast())
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        if (undoStack.size >= maxUndo) undoStack.removeFirst()
        undoStack.addLast(captureState())
        restoreState(redoStack.removeLast())
    }

    fun addLayer() {
        if (layers.size >= 16) return
        pushUndo()
        layerCounter++
        val bmp = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        layers.add(activeLayerIndex + 1, PaintLayer("Layer $layerCounter", bmp, true, 255, false))
        activeLayerIndex++
        invalidate()
        onStateChanged?.invoke()
    }

    fun duplicateActiveLayer() {
        if (layers.size >= 16) return
        pushUndo()
        val copy = activeLayer().deepCopy()
        copy.name = "${copy.name} Copy"
        copy.isBackground = false
        layers.add(activeLayerIndex + 1, copy)
        activeLayerIndex++
        invalidate()
        onStateChanged?.invoke()
    }

    fun moveActiveLayer(delta: Int) {
        val target = activeLayerIndex + delta
        if (target !in layers.indices) return
        pushUndo()
        val tmp = layers[activeLayerIndex]
        layers[activeLayerIndex] = layers[target]
        layers[target] = tmp
        activeLayerIndex = target
        invalidate()
        onStateChanged?.invoke()
    }

    fun mergeDownActiveLayer() {
        if (activeLayerIndex <= 0 || layers.size < 2) return
        pushUndo()
        val top = layers[activeLayerIndex]
        val bot = layers[activeLayerIndex - 1]
        if (top.visible) {
            val p = Paint().apply { alpha = top.opacity }
            Canvas(bot.bitmap).drawBitmap(top.bitmap, 0f, 0f, p)
        }
        layers.removeAt(activeLayerIndex)
        activeLayerIndex--
        invalidate()
        onStateChanged?.invoke()
    }

    fun deleteActiveLayer() {
        if (layers.size <= 1) return
        pushUndo()
        layers.removeAt(activeLayerIndex)
        activeLayerIndex = activeLayerIndex.coerceIn(0, layers.size - 1)
        invalidate()
        onStateChanged?.invoke()
    }

    fun toggleLayerVisible(idx: Int) {
        if (idx !in layers.indices) return
        pushUndo()
        layers[idx].visible = !layers[idx].visible
        invalidate()
        onStateChanged?.invoke()
    }

    fun fitToScreen() {
        if (width <= 0 || height <= 0) {
            needsInitialFit = true
            return
        }
        val pad = 40f
        val availW = max(100f, width - pad * 2f)
        val availH = max(100f, height - pad * 2f)
        zoom = min(availW / canvasW.toFloat(), availH / canvasH.toFloat()).coerceIn(0.2f, 4f)
        panX = (width - canvasW * zoom) * 0.5f
        panY = (height - canvasH * zoom) * 0.5f
        needsInitialFit = false
        invalidate()
        onStateChanged?.invoke()
    }

    fun setZoomLevel(z: Float) {
        val oldZ = zoom
        val newZ = z.coerceIn(0.2f, 8f)
        val cx = width * 0.5f
        val cy = height * 0.5f
        panX = cx - (cx - panX) * (newZ / oldZ)
        panY = cy - (cy - panY) * (newZ / oldZ)
        zoom = newZ
        invalidate()
        onStateChanged?.invoke()
    }

    fun compositeBitmap(): Bitmap {
        val out = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        for (l in layers) {
            if (!l.visible) continue
            p.alpha = l.opacity
            c.drawBitmap(l.bitmap, 0f, 0f, p)
        }
        return out
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (needsInitialFit && w > 0 && h > 0) fitToScreen()
    }

    private fun screenToCanvas(sx: Float, sy: Float): Pair<Float, Float> {
        return Pair((sx - panX) / zoom, (sy - panY) / zoom)
    }

    /* ==================== DRAWING ENGINE ==================== */

    private fun drawStrokeSegment(target: Bitmap, x0: Float, y0: Float, x1: Float, y1: Float) {
        val c = Canvas(target)
        val al = activeLayer()
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        val alphaVal = ((opacityPct / 100f) * 255f).roundToInt().coerceIn(2, 255)

        if (tool == ToolType.ERASER) {
            val p = Paint().apply {
                isAntiAlias = false
                style = Paint.Style.FILL
                if (al.isBackground) {
                    color = color2
                } else {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
            }
            val steps = max(1, ceil(dist / max(1f, strokeSize * 0.25f)).toInt())
            val half = strokeSize * 0.5f
            for (i in 0..steps) {
                val t = i.toFloat() / steps.toFloat()
                val px = x0 + dx * t
                val py = y0 + dy * t
                c.drawRect(px - half, py - half, px + half, py + half, p)
            }
            return
        }

        if (tool == ToolType.PENCIL) {
            val p = Paint().apply {
                isAntiAlias = false
                color = color1
                alpha = alphaVal
                style = Paint.Style.STROKE
                strokeWidth = strokeSize
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            c.drawLine(x0, y0, x1, y1, p)
            return
        }

        /* 9 Windows 11 Artistic Brushes */
        when (brush) {
            BrushType.ROUND -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = color1; alpha = alphaVal; style = Paint.Style.STROKE
                    strokeWidth = strokeSize; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                }
                c.drawLine(x0, y0, x1, y1, p)
            }
            BrushType.CALLIGRAPHY_1, BrushType.CALLIGRAPHY_2 -> {
                val ang = if (brush == BrushType.CALLIGRAPHY_1) (-PI / 4.0) else (PI / 4.0)
                val nx = (cos(ang) * strokeSize * 0.65).toFloat()
                val ny = (sin(ang) * strokeSize * 0.65).toFloat()
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = color1; alpha = alphaVal; style = Paint.Style.STROKE
                    strokeWidth = max(1.8f, strokeSize * 0.24f); strokeCap = Paint.Cap.BUTT
                }
                val steps = max(1, ceil(dist * 1.2f).toInt())
                for (i in 0..steps) {
                    val t = i.toFloat() / steps.toFloat()
                    val px = x0 + dx * t; val py = y0 + dy * t
                    c.drawLine(px - nx, py - ny, px + nx, py + ny, p)
                }
            }
            BrushType.AIRBRUSH -> {
                val p = Paint().apply { color = color1; alpha = (alphaVal * 0.45f).toInt(); style = Paint.Style.FILL }
                val rad = max(6f, strokeSize * 1.6f)
                val steps = max(1, ceil(dist / max(4f, strokeSize * 0.5f)).toInt())
                val dots = (rad * 1.8f).toInt() + 10
                for (s in 0..steps) {
                    val t = s.toFloat() / steps.toFloat()
                    val bx = x0 + dx * t; val by = y0 + dy * t
                    for (k in 0 until dots) {
                        val a = Random.nextDouble(0.0, 2.0 * PI)
                        val r = sqrt(Random.nextDouble()) * rad
                        c.drawRect(
                            (bx + cos(a) * r).toFloat(),
                            (by + sin(a) * r).toFloat(),
                            (bx + cos(a) * r + 1.8).toFloat(),
                            (by + sin(a) * r + 1.8).toFloat(),
                            p
                        )
                    }
                }
            }
            BrushType.OIL -> {
                oilDist += dist
                val fade = (1f - oilDist / (350f + strokeSize * 20f)).coerceAtLeast(0.10f)
                val bristles = if (strokeSize < 8f) 5 else if (strokeSize < 18f) 8 else 12
                val px = if (dist > 0.1f) -dy / dist else 0f
                val py = if (dist > 0.1f)  dx / dist else 1f
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = color1; alpha = (alphaVal * fade * 0.68f).toInt()
                    style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
                    strokeWidth = max(1.5f, strokeSize / bristles * 1.35f)
                }
                for (i in 0 until bristles) {
                    val frac = i.toFloat() / max(1, bristles - 1) - 0.5f
                    val off = frac * strokeSize * 0.95f
                    c.drawLine(x0 + px * off, y0 + py * off, x1 + px * off, y1 + py * off, p)
                }
            }
            BrushType.CRAYON -> {
                val p = Paint().apply { color = color1; alpha = (alphaVal * 0.65f).toInt(); style = Paint.Style.FILL }
                val rad = max(3f, strokeSize * 0.55f)
                val steps = max(1, ceil(dist / 2.2f).toInt())
                val grains = (rad * 2.0f).toInt() + 8
                for (s in 0..steps) {
                    val t = s.toFloat() / steps.toFloat()
                    val bx = x0 + dx * t; val by = y0 + dy * t
                    for (g in 0 until grains) {
                        val ox = (Random.nextFloat() * 2f - 1f) * rad
                        val oy = (Random.nextFloat() * 2f - 1f) * rad
                        if (ox * ox + oy * oy > rad * rad) continue
                        val gx = (bx + ox).toInt(); val gy = (by + oy).toInt()
                        if (((gx * 17 xor gy * 31) and 3) == 0) continue
                        c.drawRect(bx + ox, by + oy, bx + ox + 2f, by + oy + 2f, p)
                    }
                }
            }
            BrushType.MARKER -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = color1; alpha = (alphaVal * 0.34f).toInt()
                    style = Paint.Style.STROKE; strokeWidth = max(6f, strokeSize * 1.2f)
                    strokeCap = Paint.Cap.SQUARE; strokeJoin = Paint.Join.ROUND
                }
                c.drawLine(x0, y0, x1, y1, p)
            }
            BrushType.NATURAL_PENCIL -> {
                val p = Paint().apply { color = color1; alpha = (alphaVal * 0.40f).toInt(); style = Paint.Style.FILL }
                val rad = max(2f, strokeSize * 0.45f)
                val steps = max(1, ceil(dist / 1.8f).toInt())
                val grains = (rad * 1.8f).toInt() + 5
                for (s in 0..steps) {
                    val t = s.toFloat() / steps.toFloat()
                    val bx = x0 + dx * t; val by = y0 + dy * t
                    for (g in 0 until grains) {
                        val ox = (Random.nextFloat() * 2f - 1f) * rad
                        val oy = (Random.nextFloat() * 2f - 1f) * rad
                        if (ox * ox + oy * oy > rad * rad) continue
                        c.drawRect(bx + ox, by + oy, bx + ox + 1.4f, by + oy + 1.4f, p)
                    }
                }
            }
            BrushType.WATERCOLOR -> {
                oilDist += dist
                val fade = (1f - oilDist / (400f + strokeSize * 20f)).coerceAtLeast(0.14f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = color1; alpha = (alphaVal * fade * 0.24f).toInt()
                    style = Paint.Style.STROKE; strokeWidth = max(4f, strokeSize * 1.15f)
                    strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                }
                c.drawLine(x0, y0, x1, y1, p)
            }
        }
    }

    /* ==================== ALL 23 WINDOWS 11 SHAPES (INCLUDING SMOOTH CLOUD!) ==================== */

    fun buildShapePath(type: ShapeType, x1: Float, y1: Float, x2: Float, y2: Float): Path {
        val path = Path()
        val x = min(x1, x2)
        val y = min(y1, y2)
        val w = abs(x2 - x1)
        val h = abs(y2 - y1)
        val cx = x + w * 0.5f
        val cy = y + h * 0.5f
        val rx = w * 0.5f
        val ry = h * 0.5f

        fun addPoly(sides: Int) {
            for (i in 0 until sides) {
                val a = -PI / 2.0 + i * 2.0 * PI / sides
                val px = (cx + cos(a) * rx).toFloat()
                val py = (cy + sin(a) * ry).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }

        fun addStar(pts: Int, inner: Double) {
            val total = pts * 2
            for (i in 0 until total) {
                val a = -PI / 2.0 + i * PI / pts
                val s = if (i % 2 == 0) 1.0 else inner
                val px = (cx + cos(a) * rx * s).toFloat()
                val py = (cy + sin(a) * ry * s).toFloat()
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }

        when (type) {
            ShapeType.LINE -> {
                path.moveTo(x1, y1); path.lineTo(x2, y2)
            }
            ShapeType.CURVE -> {
                path.moveTo(x1, y1)
                path.cubicTo(x1 + (x2 - x1) * 0.25f, y1 - h * 0.45f,
                             x1 + (x2 - x1) * 0.75f, y2 + h * 0.45f, x2, y2)
            }
            ShapeType.OVAL -> path.addOval(RectF(x, y, x + w, y + h), Path.Direction.CW)
            ShapeType.RECT -> path.addRect(RectF(x, y, x + w, y + h), Path.Direction.CW)
            ShapeType.ROUNDED_RECT -> {
                val r = min(min(w, h) * 0.22f, 36f)
                path.addRoundRect(RectF(x, y, x + w, y + h), r, r, Path.Direction.CW)
            }
            ShapeType.POLYGON -> {
                path.moveTo(x + w * 0.15f, y)
                path.lineTo(x + w * 0.65f, y)
                path.lineTo(x + w * 0.48f, y + h * 0.50f)
                path.lineTo(x + w, y + h * 0.50f)
                path.lineTo(x + w * 0.85f, y + h)
                path.lineTo(x, y + h)
                path.close()
            }
            ShapeType.TRIANGLE -> {
                path.moveTo(cx, y); path.lineTo(x + w, y + h); path.lineTo(x, y + h); path.close()
            }
            ShapeType.RIGHT_TRIANGLE -> {
                path.moveTo(x, y); path.lineTo(x + w, y + h); path.lineTo(x, y + h); path.close()
            }
            ShapeType.DIAMOND -> {
                path.moveTo(cx, y); path.lineTo(x + w, cy); path.lineTo(cx, y + h); path.lineTo(x, cy); path.close()
            }
            ShapeType.PENTAGON -> addPoly(5)
            ShapeType.HEXAGON -> addPoly(6)
            ShapeType.ARROW_RIGHT -> {
                path.moveTo(x, y + h * 0.28f); path.lineTo(x + w * 0.52f, y + h * 0.28f)
                path.lineTo(x + w * 0.52f, y); path.lineTo(x + w, cy)
                path.lineTo(x + w * 0.52f, y + h); path.lineTo(x + w * 0.52f, y + h * 0.72f)
                path.lineTo(x, y + h * 0.72f); path.close()
            }
            ShapeType.ARROW_LEFT -> {
                path.moveTo(x + w, y + h * 0.28f); path.lineTo(x + w * 0.48f, y + h * 0.28f)
                path.lineTo(x + w * 0.48f, y); path.lineTo(x, cy)
                path.lineTo(x + w * 0.48f, y + h); path.lineTo(x + w * 0.48f, y + h * 0.72f)
                path.lineTo(x + w, y + h * 0.72f); path.close()
            }
            ShapeType.ARROW_UP -> {
                path.moveTo(cx, y); path.lineTo(x + w, y + h * 0.48f)
                path.lineTo(x + w * 0.72f, y + h * 0.48f); path.lineTo(x + w * 0.72f, y + h)
                path.lineTo(x + w * 0.28f, y + h); path.lineTo(x + w * 0.28f, y + h * 0.48f)
                path.lineTo(x, y + h * 0.48f); path.close()
            }
            ShapeType.ARROW_DOWN -> {
                path.moveTo(x + w * 0.28f, y); path.lineTo(x + w * 0.72f, y)
                path.lineTo(x + w * 0.72f, y + h * 0.52f); path.lineTo(x + w, y + h * 0.52f)
                path.lineTo(cx, y + h); path.lineTo(x, y + h * 0.52f)
                path.lineTo(x + w * 0.28f, y + h * 0.52f); path.close()
            }
            ShapeType.STAR_4 -> addStar(4, 0.34)
            ShapeType.STAR_5 -> addStar(5, 0.40)
            ShapeType.STAR_6 -> addStar(6, 0.54)
            ShapeType.CALLOUT_RECT -> {
                val bh = h * 0.74f
                val r = min(min(w, bh) * 0.2f, 20f)
                path.moveTo(x + r, y); path.lineTo(x + w - r, y)
                path.quadTo(x + w, y, x + w, y + r)
                path.lineTo(x + w, y + bh - r)
                path.quadTo(x + w, y + bh, x + w - r, y + bh)
                path.lineTo(x + w * 0.42f, y + bh)
                path.lineTo(x + w * 0.20f, y + h)
                path.lineTo(x + w * 0.26f, y + bh)
                path.lineTo(x + r, y + bh)
                path.quadTo(x, y + bh, x, y + bh - r)
                path.lineTo(x, y + r)
                path.quadTo(x, y, x + r, y)
                path.close()
            }
            ShapeType.CALLOUT_OVAL -> {
                val bh = h * 0.76f
                path.addArc(RectF(x, y, x + w, y + bh), 135f, 330f)
                path.lineTo(x + w * 0.16f, y + h)
                path.close()
            }
            ShapeType.CALLOUT_CLOUD -> {
                val bh = h * 0.76f
                val ccy = y + bh * 0.48f
                val rxIn = w * 0.38; val ryIn = bh * 0.36
                val rxOut = w * 0.52; val ryOut = bh * 0.53
                val lobes = 10
                if (rxIn > 1.0 && ryIn > 1.0) {
                    for (i in 0 until lobes) {
                        val a0 = -PI / 2.0 + i * 2.0 * PI / lobes
                        val a1 = -PI / 2.0 + (i + 1) * 2.0 * PI / lobes
                        val da = a1 - a0
                        val sx = (cx + cos(a0) * rxIn).toFloat()
                        val sy = (ccy + sin(a0) * ryIn).toFloat()
                        val ex = (cx + cos(a1) * rxIn).toFloat()
                        val ey = (ccy + sin(a1) * ryIn).toFloat()
                        val c1x = (cx + cos(a0 + da * 0.22) * rxOut).toFloat()
                        val c1y = (ccy + sin(a0 + da * 0.22) * ryOut).toFloat()
                        val c2x = (cx + cos(a1 - da * 0.22) * rxOut).toFloat()
                        val c2y = (ccy + sin(a1 - da * 0.22) * ryOut).toFloat()
                        if (i == 0) path.moveTo(sx, sy)
                        path.cubicTo(c1x, c1y, c2x, c2y, ex, ey)
                    }
                    path.close()
                }
                path.addCircle(x + w * 0.30f, y + h * 0.84f, max(2f, min(w, h) * 0.068f), Path.Direction.CW)
                path.addCircle(x + w * 0.17f, y + h * 0.94f, max(1.5f, min(w, h) * 0.042f), Path.Direction.CW)
            }
            ShapeType.HEART -> {
                path.moveTo(cx, y + h * 0.28f)
                path.cubicTo(cx, y, x, y, x, y + h * 0.32f)
                path.cubicTo(x, y + h * 0.62f, cx, y + h * 0.80f, cx, y + h)
                path.cubicTo(cx, y + h * 0.80f, x + w, y + h * 0.62f, x + w, y + h * 0.32f)
                path.cubicTo(x + w, y, cx, y, cx, y + h * 0.28f)
                path.close()
            }
            ShapeType.LIGHTNING -> {
                path.moveTo(x + w * 0.42f, y); path.lineTo(x + w * 0.08f, y + h * 0.48f)
                path.lineTo(x + w * 0.40f, y + h * 0.50f); path.lineTo(x + w * 0.22f, y + h)
                path.lineTo(x + w * 0.92f, y + h * 0.46f); path.lineTo(x + w * 0.56f, y + h * 0.44f)
                path.lineTo(x + w * 0.76f, y); path.close()
            }
        }
        return path
    }

    private fun drawShapeOnCanvas(c: Canvas, type: ShapeType, x1: Float, y1: Float, x2: Float, y2: Float) {
        val path = buildShapePath(type, x1, y1, x2, y2)
        val alphaVal = ((opacityPct / 100f) * 255f).roundToInt().coerceIn(2, 255)
        val isOpen = (type == ShapeType.LINE || type == ShapeType.CURVE)
        if (!isOpen && shapeFill) {
            val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = color2; alpha = alphaVal; style = Paint.Style.FILL
            }
            c.drawPath(path, fp)
        }
        if (shapeOutline) {
            val op = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = color1; alpha = alphaVal; style = Paint.Style.STROKE
                strokeWidth = strokeSize; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }
            c.drawPath(path, op)
        }
    }

    /* ==================== FLOOD FILL & IMAGE TOOLS ==================== */

    private fun colorWithinTol(a: Int, b: Int, tol: Int): Boolean {
        return abs(Color.alpha(a) - Color.alpha(b)) <= tol &&
               abs(Color.red(a) - Color.red(b)) <= tol &&
               abs(Color.green(a) - Color.green(b)) <= tol &&
               abs(Color.blue(a) - Color.blue(b)) <= tol
    }

    private fun floodFill(bmp: Bitmap, sx: Int, sy: Int, fillColor: Int) {
        val w = bmp.width; val h = bmp.height
        if (sx !in 0 until w || sy !in 0 until h) return
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val seed = pixels[sy * w + sx]
        val alphaVal = ((opacityPct / 100f) * 255f).roundToInt().coerceIn(2, 255)
        val targetCol = Color.argb(alphaVal, Color.red(fillColor), Color.green(fillColor), Color.blue(fillColor))
        if (seed == targetCol && fillTolerance == 0) return

        val tol255 = (fillTolerance * 255) / 100
        val visited = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        stack[sp++] = sy * w + sx
        visited[sy * w + sx] = true

        while (sp > 0) {
            val idx = stack[--sp]
            val y = idx / w
            val x = idx - y * w
            pixels[idx] = targetCol
            if (x > 0 && !visited[idx - 1] && colorWithinTol(pixels[idx - 1], seed, tol255)) {
                visited[idx - 1] = true; stack[sp++] = idx - 1
            }
            if (x + 1 < w && !visited[idx + 1] && colorWithinTol(pixels[idx + 1], seed, tol255)) {
                visited[idx + 1] = true; stack[sp++] = idx + 1
            }
            if (y > 0 && !visited[idx - w] && colorWithinTol(pixels[idx - w], seed, tol255)) {
                visited[idx - w] = true; stack[sp++] = idx - w
            }
            if (y + 1 < h && !visited[idx + w] && colorWithinTol(pixels[idx + w], seed, tol255)) {
                visited[idx + w] = true; stack[sp++] = idx + w
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    fun removeBackground() {
        val al = activeLayer()
        pushUndo()
        al.isBackground = false
        val bmp = al.bitmap
        val w = bmp.width; val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val tol255 = max(32, (fillTolerance * 255) / 100)
        val visited = BooleanArray(w * h)
        val stack = IntArray(w * h)

        val corners = arrayOf(0 to 0, (w - 1) to 0, 0 to (h - 1), (w - 1) to (h - 1))
        for ((sx, sy) in corners) {
            val start = sy * w + sx
            if (visited[start]) continue
            val seed = pixels[start]
            if (Color.alpha(seed) == 0) continue
            var sp = 0
            stack[sp++] = start
            visited[start] = true
            while (sp > 0) {
                val idx = stack[--sp]
                val y = idx / w
                val x = idx - y * w
                pixels[idx] = Color.TRANSPARENT
                if (x > 0 && !visited[idx - 1] && colorWithinTol(pixels[idx - 1], seed, tol255)) {
                    visited[idx - 1] = true; stack[sp++] = idx - 1
                }
                if (x + 1 < w && !visited[idx + 1] && colorWithinTol(pixels[idx + 1], seed, tol255)) {
                    visited[idx + 1] = true; stack[sp++] = idx + 1
                }
                if (y > 0 && !visited[idx - w] && colorWithinTol(pixels[idx - w], seed, tol255)) {
                    visited[idx - w] = true; stack[sp++] = idx - w
                }
                if (y + 1 < h && !visited[idx + w] && colorWithinTol(pixels[idx + w], seed, tol255)) {
                    visited[idx + w] = true; stack[sp++] = idx + w
                }
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        if (activeLayerIndex > 0 && layers.isNotEmpty() && layers[0].isBackground) {
            layers[0].visible = false
        }
        invalidate()
        onStateChanged?.invoke()
    }

    fun invertColors() {
        val bmp = activeLayer().bitmap
        pushUndo()
        val w = bmp.width; val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val px = pixels[i]
            val a = Color.alpha(px)
            if (a == 0) continue
            pixels[i] = Color.argb(a, 255 - Color.red(px), 255 - Color.green(px), 255 - Color.blue(px))
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        invalidate()
    }

    fun rotateFlip(mode: Int) {
        /* 0=90CW, 1=90CCW, 2=180, 3=FlipH, 4=FlipV */
        pushUndo()
        val m = Matrix()
        when (mode) {
            0 -> m.postRotate(90f)
            1 -> m.postRotate(-90f)
            2 -> m.postRotate(180f)
            3 -> m.postScale(-1f, 1f)
            4 -> m.postScale(1f, -1f)
        }
        for (l in layers) {
            val nb = Bitmap.createBitmap(l.bitmap, 0, 0, l.bitmap.width, l.bitmap.height, m, true)
            l.bitmap = nb.copy(Bitmap.Config.ARGB_8888, true)
        }
        if (mode == 0 || mode == 1) {
            val tmp = canvasW; canvasW = canvasH; canvasH = tmp
        }
        fitToScreen()
        invalidate()
        onStateChanged?.invoke()
    }

    fun resizeCanvas(newW: Int, newH: Int, scaleContent: Boolean) {
        val nw = newW.coerceIn(16, 4096)
        val nh = newH.coerceIn(16, 4096)
        pushUndo()
        for (l in layers) {
            l.bitmap = if (scaleContent) {
                Bitmap.createScaledBitmap(l.bitmap, nw, nh, true).copy(Bitmap.Config.ARGB_8888, true)
            } else {
                val nb = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
                val c = Canvas(nb)
                if (l.isBackground) c.drawColor(color2)
                c.drawBitmap(l.bitmap, 0f, 0f, null)
                nb
            }
        }
        canvasW = nw; canvasH = nh
        fitToScreen()
        invalidate()
        onStateChanged?.invoke()
    }

    fun stampText(txt: String, cx: Float, cy: Float, sizeSp: Float, bold: Boolean, italic: Boolean) {
        if (txt.isBlank()) return
        pushUndo()
        val c = Canvas(activeLayer().bitmap)
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = color1
            alpha = ((opacityPct / 100f) * 255f).roundToInt().coerceIn(2, 255)
            textSize = sizeSp * 2f
            typeface = Typeface.create(Typeface.SANS_SERIF, style)
        }
        var y = cy
        for (line in txt.split("\n")) {
            c.drawText(line, cx, y, p)
            y += p.textSize * 1.25f
        }
        invalidate()
        onStateChanged?.invoke()
    }

    /* ==================== RENDER & MULTI-TOUCH HANDLING ==================== */

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(if (darkMode) Color.parseColor("#191919") else Color.parseColor("#EEF1F5"))

        val sw = canvasW * zoom
        val sh = canvasH * zoom

        /* Drop shadow */
        canvas.drawRect(panX + 5f, panY + 6f, panX + sw + 5f, panY + sh + 6f, shadowPaint)

        /* Canvas interior */
        canvas.save()
        canvas.clipRect(panX, panY, panX + sw, panY + sh)

        canvas.save()
        canvas.translate(panX, panY)
        canvas.drawRect(0f, 0f, sw, sh, if (darkMode) checkerPaintDark else checkerPaintLight)
        canvas.scale(zoom, zoom)

        paintTmp.isFilterBitmap = zoom < 2f
        for (i in layers.indices) {
            val l = layers[i]
            if (!l.visible) continue
            paintTmp.alpha = l.opacity
            canvas.drawBitmap(l.bitmap, 0f, 0f, paintTmp)
            if (i == activeLayerIndex && shapeDraftActive) {
                drawShapeOnCanvas(canvas, shape, shX1, shY1, shX2, shY2)
            }
        }
        canvas.restore()

        /* Optional pixel grid */
        if (showGrid) {
            val step = if (zoom >= 4f) 1f else if (zoom >= 2f) 4f else 20f
            var gx = 0f
            while (gx <= canvasW) {
                val px = panX + gx * zoom
                canvas.drawLine(px, panY, px, panY + sh, gridPaint)
                gx += step
            }
            var gy = 0f
            while (gy <= canvasH) {
                val py = panY + gy * zoom
                canvas.drawLine(panX, py, panX + sw, py, gridPaint)
                gy += step
            }
        }
        canvas.restore()

        /* Crisp canvas outline */
        borderPaint.color = if (darkMode) Color.parseColor("#4A4A4D") else Color.parseColor("#B8BEC8")
        canvas.drawRect(panX, panY, panX + sw, panY + sh, borderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked

        /* 2-Finger Pinch-to-Zoom + Pan + 2-Finger Tap Undo */
        if (event.pointerCount >= 2) {
            if (action == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2) {
                isDrawing = false
                shapeDraftActive = false
                isMultiTouch = true
                twoFingerDownTime = System.currentTimeMillis()
                twoFingerMoved = false
                prevPinchDist = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)).coerceAtLeast(10f)
                prevMidX = (event.getX(0) + event.getX(1)) * 0.5f
                prevMidY = (event.getY(0) + event.getY(1)) * 0.5f
            } else if (action == MotionEvent.ACTION_MOVE && isMultiTouch) {
                val dist = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)).coerceAtLeast(10f)
                val midX = (event.getX(0) + event.getX(1)) * 0.5f
                val midY = (event.getY(0) + event.getY(1)) * 0.5f
                if (abs(dist - prevPinchDist) > 8f || hypot(midX - prevMidX, midY - prevMidY) > 8f) {
                    twoFingerMoved = true
                }
                val factor = dist / prevPinchDist
                val newZ = (zoom * factor).coerceIn(0.2f, 8f)
                val applied = newZ / zoom
                panX = midX - (midX - panX) * applied + (midX - prevMidX)
                panY = midY - (midY - panY) * applied + (midY - prevMidY)
                zoom = newZ
                prevPinchDist = dist
                prevMidX = midX
                prevMidY = midY
                invalidate()
                onStateChanged?.invoke()
            } else if (action == MotionEvent.ACTION_POINTER_UP && event.pointerCount == 2) {
                if (!twoFingerMoved && (System.currentTimeMillis() - twoFingerDownTime) < 260L) {
                    undo()
                }
            }
            return true
        }

        if (isMultiTouch) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                isMultiTouch = false
            }
            return true
        }

        val (cx, cy) = screenToCanvas(event.x, event.y)
        curCx = cx; curCy = cy

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                startCx = cx; startCy = cy
                lastCx = cx; lastCy = cy
                prevMidX = event.x; prevMidY = event.y

                when (tool) {
                    ToolType.PAN -> isDrawing = true
                    ToolType.PENCIL, ToolType.BRUSH, ToolType.ERASER -> {
                        pushUndo()
                        isDrawing = true
                        oilDist = 0f
                        drawStrokeSegment(activeLayer().bitmap, cx, cy, cx, cy)
                        invalidate()
                    }
                    ToolType.FILL -> {
                        pushUndo()
                        floodFill(activeLayer().bitmap, cx.toInt(), cy.toInt(), color1)
                        invalidate()
                    }
                    ToolType.PICKER -> {
                        val ix = cx.toInt(); val iy = cy.toInt()
                        if (ix in 0 until canvasW && iy in 0 until canvasH) {
                            val comp = compositeBitmap()
                            val picked = comp.getPixel(ix, iy)
                            comp.recycle()
                            if (Color.alpha(picked) > 0) {
                                color1 = Color.rgb(Color.red(picked), Color.green(picked), Color.blue(picked))
                                onColorPicked?.invoke(color1)
                            }
                        }
                        tool = prevTool
                        onStateChanged?.invoke()
                    }
                    ToolType.TEXT -> {
                        onTextPlaceRequested?.invoke(cx, cy)
                    }
                    ToolType.SHAPE -> {
                        isDrawing = true
                        shapeDraftActive = true
                        shX1 = cx; shY1 = cy; shX2 = cx; shY2 = cy
                        invalidate()
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDrawing) return true
                when (tool) {
                    ToolType.PAN -> {
                        panX += event.x - prevMidX
                        panY += event.y - prevMidY
                        prevMidX = event.x; prevMidY = event.y
                        invalidate()
                    }
                    ToolType.PENCIL, ToolType.BRUSH, ToolType.ERASER -> {
                        drawStrokeSegment(activeLayer().bitmap, lastCx, lastCy, cx, cy)
                        lastCx = cx; lastCy = cy
                        invalidate()
                    }
                    ToolType.SHAPE -> {
                        shX2 = cx; shY2 = cy
                        invalidate()
                    }
                    else -> {}
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDrawing && tool == ToolType.SHAPE && shapeDraftActive) {
                    if (hypot(shX2 - shX1, shY2 - shY1) >= 4f) {
                        pushUndo()
                        drawShapeOnCanvas(Canvas(activeLayer().bitmap), shape, shX1, shY1, shX2, shY2)
                    }
                    shapeDraftActive = false
                    invalidate()
                }
                isDrawing = false
                onStateChanged?.invoke()
            }
        }
        return true
    }
}

