package com.cobragolem.hikmahpaint

import android.content.ContentValues
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var canvasView: PaintCanvasView
    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var toolBarScroll: HorizontalScrollView
    private lateinit var toolBar: LinearLayout
    private lateinit var colorBarScroll: HorizontalScrollView
    private lateinit var colorBar: LinearLayout
    private lateinit var sliderBar: LinearLayout
    private lateinit var statusBar: LinearLayout

    private lateinit var layersDrawer: LinearLayout
    private lateinit var layersListBox: LinearLayout

    private lateinit var btnUndo: TextView
    private lateinit var btnRedo: TextView
    private lateinit var btnLayers: TextView
    private lateinit var btnColor1: View
    private lateinit var btnColor2: View
    private lateinit var lblSizeVal: TextView
    private lateinit var lblOpacTitle: TextView
    private lateinit var lblOpacVal: TextView
    private lateinit var seekSize: SeekBar
    private lateinit var seekOpac: SeekBar
    private lateinit var lblStatus: TextView
    private lateinit var lblZoom: TextView

    private val toolButtons = mutableMapOf<ToolType, TextView>()
    private var activeColorSlot = 1
    private var layersOpen = false
    private var updatingUi = false

    private val presetColors = intArrayOf(
        Color.parseColor("#000000"), Color.parseColor("#7F7F7F"), Color.parseColor("#880015"),
        Color.parseColor("#ED1C24"), Color.parseColor("#FF7F27"), Color.parseColor("#FFF200"),
        Color.parseColor("#22B14C"), Color.parseColor("#00A2E8"), Color.parseColor("#3F48CC"),
        Color.parseColor("#A349A4"), Color.parseColor("#FFFFFF"), Color.parseColor("#C3C3C3"),
        Color.parseColor("#B97A57"), Color.parseColor("#FFAEC9"), Color.parseColor("#FFC90E"),
        Color.parseColor("#EFE4B0"), Color.parseColor("#B5E61D"), Color.parseColor("#99D9EA"),
        Color.parseColor("#7092BE"), Color.parseColor("#C8BFE7")
    )

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) openImageFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        handleIncomingIntent(intent)
        syncUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    @Suppress("DEPRECATION")
    private fun handleIncomingIntent(inIntent: Intent?) {
        if (inIntent == null) return
        val action = inIntent.action
        val uri: Uri? = when (action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> inIntent.data
            Intent.ACTION_SEND -> inIntent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri != null) {
            openImageFromUri(uri)
        }
    }

    private fun openImageFromUri(uri: Uri) {
        try {
            contentResolver.openInputStream(uri)?.use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                if (bmp != null) {
                    canvasView.loadBitmapDocument(bmp)
                    Toast.makeText(this, "Image opened in Paint (${bmp.width}×${bmp.height})", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Unsupported image format", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Cannot open image: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /* ==================== BUILD WINDOWS 11 FLUENT TOUCH UI ==================== */

    private fun buildUi() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        /* 1. Top Header Bar */
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        val btnOpen = makeTopBtn("Open") { pickImageLauncher.launch("image/*") }
        val btnSave = makeTopBtn("Save") { saveImageToGallery() }
        btnUndo = makeTopBtn("↶") { canvasView.undo() }
        btnRedo = makeTopBtn("↷") { canvasView.redo() }
        btnLayers = makeTopBtn("Layers") { toggleLayersDrawer() }
        val btnTheme = makeTopBtn("◐") {
            canvasView.darkMode = !canvasView.darkMode
            applyTheme()
        }
        val btnMore = makeTopBtn("⋮") { showMoreMenu(it) }

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        topBar.addView(btnOpen)
        topBar.addView(btnSave)
        topBar.addView(btnUndo)
        topBar.addView(btnRedo)
        topBar.addView(spacer)
        topBar.addView(btnLayers)
        topBar.addView(btnTheme)
        topBar.addView(btnMore)
        rootLayout.addView(topBar)

        /* 2. Scrollable Touch Tools Bar */
        toolBarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        toolBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        addToolBtn(ToolType.BRUSH, "Brush ▾") {
            if (canvasView.tool == ToolType.BRUSH) showBrushPicker()
            else selectTool(ToolType.BRUSH)
        }
        addToolBtn(ToolType.PENCIL, "Pencil") { selectTool(ToolType.PENCIL) }
        addToolBtn(ToolType.ERASER, "Eraser") { selectTool(ToolType.ERASER) }
        addToolBtn(ToolType.FILL, "Fill") { selectTool(ToolType.FILL) }
        addToolBtn(ToolType.SHAPE, "Shapes ▾") {
            if (canvasView.tool == ToolType.SHAPE) showShapePicker()
            else {
                selectTool(ToolType.SHAPE)
                showShapePicker()
            }
        }
        addToolBtn(ToolType.TEXT, "Text") { selectTool(ToolType.TEXT) }
        addToolBtn(ToolType.PICKER, "Picker") { selectTool(ToolType.PICKER) }
        addToolBtn(ToolType.PAN, "Pan") { selectTool(ToolType.PAN) }

        toolBarScroll.addView(toolBar)
        rootLayout.addView(toolBarScroll)

        /* 3. Center Frame (Canvas + Slide-out Right Layers Panel) */
        val centerFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        canvasView = PaintCanvasView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            onStateChanged = { syncUi() }
            onColorPicked = { c ->
                color1 = c
                syncUi()
                Toast.makeText(this@MainActivity, "Color picked", Toast.LENGTH_SHORT).show()
            }
            onTextPlaceRequested = { cx, cy -> showTextDialog(cx, cy) }
        }
        centerFrame.addView(canvasView)

        /* Slide-out Layers Drawer on Right */
        layersDrawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            elevation = dp(8).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(230), FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val layHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val layTitle = TextView(this).apply {
            text = "Layers"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnAddLayer = makeAccentBtn("+ New") { canvasView.addLayer() }
        layHeader.addView(layTitle)
        layHeader.addView(btnAddLayer)
        layersDrawer.addView(layHeader)

        val layScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        layersListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layScroll.addView(layersListBox)
        layersDrawer.addView(layScroll)

        val layActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        layActions.addView(makeSmallBtn("↑") { canvasView.moveActiveLayer(1) })
        layActions.addView(makeSmallBtn("↓") { canvasView.moveActiveLayer(-1) })
        layActions.addView(makeSmallBtn("Dup") { canvasView.duplicateActiveLayer() })
        layActions.addView(makeSmallBtn("Merge") { canvasView.mergeDownActiveLayer() })
        layActions.addView(makeSmallBtn("Del") { canvasView.deleteActiveLayer() })
        layersDrawer.addView(layActions)

        centerFrame.addView(layersDrawer)
        rootLayout.addView(centerFrame)

        /* 4. Compact Size & Opacity/Tolerance Slider Strip */
        sliderBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        val lblSzT = TextView(this).apply { text = "Size"; textSize = 11f }
        seekSize = SeekBar(this).apply {
            max = 99
            progress = 9
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (updatingUi) return
                    canvasView.strokeSize = (p + 1).toFloat()
                    lblSizeVal.text = "${p + 1}px"
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        lblSizeVal = TextView(this).apply {
            text = "10px"; textSize = 11f
            setPadding(0, 0, dp(8), 0)
        }
        lblOpacTitle = TextView(this).apply { text = "Opac"; textSize = 11f }
        seekOpac = SeekBar(this).apply {
            max = 100
            progress = 100
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (updatingUi) return
                    if (canvasView.tool == ToolType.FILL) {
                        canvasView.fillTolerance = p
                        lblOpacVal.text = "$p%"
                    } else {
                        val v = p.coerceAtLeast(1)
                        canvasView.opacityPct = v
                        lblOpacVal.text = "$v%"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        lblOpacVal = TextView(this).apply { text = "100%"; textSize = 11f }

        sliderBar.addView(lblSzT)
        sliderBar.addView(seekSize)
        sliderBar.addView(lblSizeVal)
        sliderBar.addView(lblOpacTitle)
        sliderBar.addView(seekOpac)
        sliderBar.addView(lblOpacVal)
        rootLayout.addView(sliderBar)

        /* 5. Windows 11 Circular Color Palette Strip */
        colorBarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        colorBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        btnColor1 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(dp(2), 0, dp(4), 0) }
            setOnClickListener { activeColorSlot = 1; syncUi() }
        }
        btnColor2 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(0, 0, dp(6), 0) }
            setOnClickListener { activeColorSlot = 2; syncUi() }
        }
        val btnCustomColor = makeSmallBtn("+RGB") { showRgbColorDialog() }

        colorBar.addView(btnColor1)
        colorBar.addView(btnColor2)
        colorBar.addView(btnCustomColor)

        for (col in presetColors) {
            val dot = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                background = makeCircleDrawable(col, Color.parseColor("#666666"), dp(1))
                setOnClickListener {
                    if (activeColorSlot == 1) canvasView.color1 = col
                    else canvasView.color2 = col
                    syncUi()
                }
                setOnLongClickListener {
                    canvasView.color2 = col
                    syncUi()
                    true
                }
            }
            colorBar.addView(dot)
        }
        colorBarScroll.addView(colorBar)
        rootLayout.addView(colorBarScroll)

        /* 6. Bottom Status & Zoom Bar */
        statusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(3), dp(10), dp(4))
        }
        lblStatus = TextView(this).apply {
            text = "1080 × 1350px • Layer 1"
            textSize = 11f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnFit = makeSmallBtn("Fit") { canvasView.fitToScreen() }
        val btnZOut = makeSmallBtn("−") { canvasView.setZoomLevel(canvasView.zoom / 1.25f) }
        lblZoom = TextView(this).apply {
            text = "100%"
            textSize = 11f
            setPadding(dp(6), 0, dp(6), 0)
        }
        val btnZIn = makeSmallBtn("+") { canvasView.setZoomLevel(canvasView.zoom * 1.25f) }

        statusBar.addView(lblStatus)
        statusBar.addView(btnFit)
        statusBar.addView(btnZOut)
        statusBar.addView(lblZoom)
        statusBar.addView(btnZIn)
        rootLayout.addView(statusBar)

        setContentView(rootLayout)
        applyTheme()
    }

    private fun makeCircleDrawable(fill: Int, stroke: Int, strokePx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(strokePx, stroke)
        }
    }

    private fun makePillDrawable(fill: Int, stroke: Int, strokePx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(6).toFloat()
            setColor(fill)
            if (strokePx > 0) setStroke(strokePx, stroke)
        }
    }

    private fun makeTopBtn(label: String, onClick: (View) -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), 0, dp(2), 0) }
            setOnClickListener(onClick)
        }
    }

    private fun makeSmallBtn(label: String, onClick: (View) -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(2), 0, dp(2), 0) }
            setOnClickListener(onClick)
        }
    }

    private fun makeAccentBtn(label: String, onClick: (View) -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.BLACK)
            background = makePillDrawable(Color.parseColor("#60CDFF"), 0, 0)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener(onClick)
        }
    }

    private fun addToolBtn(t: ToolType, label: String, onClick: () -> Unit) {
        val btn = TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(7), dp(11), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(3), 0, dp(3), 0) }
            setOnClickListener { onClick() }
        }
        toolButtons[t] = btn
        toolBar.addView(btn)
    }

    private fun selectTool(t: ToolType) {
        if (t != ToolType.PICKER) canvasView.prevTool = canvasView.tool
        canvasView.tool = t
        syncUi()
    }

    private fun applyTheme() {
        val dark = canvasView.darkMode
        val bgTop = if (dark) Color.parseColor("#202020") else Color.parseColor("#F3F5F8")
        val bgBar = if (dark) Color.parseColor("#272727") else Color.parseColor("#FAFAFB")
        val fgTxt = if (dark) Color.parseColor("#F2F2F2") else Color.parseColor("#1A1A1A")

        window.statusBarColor = bgTop
        window.navigationBarColor = bgTop
        topBar.setBackgroundColor(bgTop)
        toolBarScroll.setBackgroundColor(bgBar)
        sliderBar.setBackgroundColor(bgBar)
        colorBarScroll.setBackgroundColor(bgBar)
        statusBar.setBackgroundColor(bgTop)
        layersDrawer.setBackgroundColor(bgBar)

        fun tintChildren(vg: ViewGroup) {
            for (i in 0 until vg.childCount) {
                val child = vg.getChildAt(i)
                if (child is TextView) child.setTextColor(fgTxt)
                else if (child is ViewGroup) tintChildren(child)
            }
        }
        tintChildren(topBar)
        tintChildren(sliderBar)
        tintChildren(statusBar)
        tintChildren(layersDrawer)
        syncUi()
        canvasView.invalidate()
    }

    private fun syncUi() {
        updatingUi = true
        val dark = canvasView.darkMode
        val accent = if (dark) Color.parseColor("#60CDFF") else Color.parseColor("#0067C0")
        val activeBg = if (dark) Color.parseColor("#1D496E") else Color.parseColor("#D8ECFF")
        val idleBg = if (dark) Color.parseColor("#323232") else Color.parseColor("#ECEFF3")
        val fgTxt = if (dark) Color.parseColor("#F2F2F2") else Color.parseColor("#1A1A1A")

        btnUndo.alpha = if (canvasView.canUndo()) 1f else 0.35f
        btnRedo.alpha = if (canvasView.canRedo()) 1f else 0.35f
        btnLayers.background = if (layersOpen) makePillDrawable(activeBg, accent, dp(2)) else null

        for ((t, btn) in toolButtons) {
            val active = (canvasView.tool == t)
            btn.background = if (active) makePillDrawable(activeBg, accent, dp(2))
                             else makePillDrawable(idleBg, Color.TRANSPARENT, 0)
            btn.setTextColor(if (active && !dark) Color.parseColor("#003A70") else fgTxt)
            if (t == ToolType.BRUSH) btn.text = "${canvasView.brush.label} ▾"
            if (t == ToolType.SHAPE) btn.text = "${canvasView.shape.label} ▾"
        }

        btnColor1.background = makeCircleDrawable(
            canvasView.color1,
            if (activeColorSlot == 1) accent else Color.GRAY,
            dp(if (activeColorSlot == 1) 3 else 1)
        )
        btnColor2.background = makeCircleDrawable(
            canvasView.color2,
            if (activeColorSlot == 2) accent else Color.GRAY,
            dp(if (activeColorSlot == 2) 3 else 1)
        )

        seekSize.progress = (canvasView.strokeSize.roundToInt() - 1).coerceIn(0, 99)
        lblSizeVal.text = "${canvasView.strokeSize.roundToInt()}px"
        if (canvasView.tool == ToolType.FILL) {
            lblOpacTitle.text = "Tol"
            seekOpac.progress = canvasView.fillTolerance
            lblOpacVal.text = "${canvasView.fillTolerance}%"
        } else {
            lblOpacTitle.text = "Opac"
            seekOpac.progress = canvasView.opacityPct
            lblOpacVal.text = "${canvasView.opacityPct}%"
        }

        val al = canvasView.activeLayer()
        lblStatus.text = "${canvasView.canvasW} × ${canvasView.canvasH}px • ${al.name}"
        lblZoom.text = "${(canvasView.zoom * 100f).roundToInt()}%"
        if (layersOpen) rebuildLayersList()
        updatingUi = false
    }

    private fun toggleLayersDrawer() {
        layersOpen = !layersOpen
        layersDrawer.visibility = if (layersOpen) View.VISIBLE else View.GONE
        syncUi()
    }

    private fun rebuildLayersList() {
        layersListBox.removeAllViews()
        val dark = canvasView.darkMode
        val accent = if (dark) Color.parseColor("#60CDFF") else Color.parseColor("#0067C0")
        val activeBg = if (dark) Color.parseColor("#1D496E") else Color.parseColor("#DCEEFF")
        val rowBg = if (dark) Color.parseColor("#2E2E2E") else Color.WHITE
        val fgTxt = if (dark) Color.WHITE else Color.parseColor("#1A1A1A")

        for (i in canvasView.layers.indices.reversed()) {
            val l = canvasView.layers[i]
            val active = (i == canvasView.activeLayerIndex)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(7), dp(8), dp(7))
                background = makePillDrawable(if (active) activeBg else rowBg,
                                              if (active) accent else Color.parseColor("#444444"),
                                              dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(3), 0, dp(3)) }
                setOnClickListener {
                    canvasView.activeLayerIndex = i
                    syncUi()
                }
            }
            val nm = TextView(this).apply {
                text = l.name
                textSize = 13f
                setTextColor(fgTxt)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val eye = TextView(this).apply {
                text = if (l.visible) "👁" else "⊘"
                textSize = 15f
                setTextColor(fgTxt)
                setPadding(dp(8), dp(2), dp(4), dp(2))
                setOnClickListener { canvasView.toggleLayerVisible(i) }
            }
            row.addView(nm)
            row.addView(eye)
            layersListBox.addView(row)
        }
    }

    /* ==================== PICKERS & DIALOGS ==================== */

    private fun showBrushPicker() {
        val names = BrushType.values().map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Choose Brush")
            .setSingleChoiceItems(names, canvasView.brush.ordinal) { dlg, which ->
                canvasView.brush = BrushType.values()[which]
                canvasView.tool = ToolType.BRUSH
                syncUi()
                dlg.dismiss()
            }
            .show()
    }

    private fun showShapePicker() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val toggles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chkOut = CheckBox(this).apply {
            text = "Outline (Color 1)"
            isChecked = canvasView.shapeOutline
            setOnCheckedChangeListener { _, v -> canvasView.shapeOutline = v }
        }
        val chkFill = CheckBox(this).apply {
            text = "Fill (Color 2)"
            isChecked = canvasView.shapeFill
            setOnCheckedChangeListener { _, v -> canvasView.shapeFill = v }
        }
        toggles.addView(chkOut)
        toggles.addView(chkFill)
        box.addView(toggles)

        val names = ShapeType.values().map { it.label }.toTypedArray()
        val list = ListView(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_single_choice, names)
            choiceMode = ListView.CHOICE_MODE_SINGLE
            setItemChecked(canvasView.shape.ordinal, true)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340))
        }
        box.addView(list)

        val dlg = AlertDialog.Builder(this)
            .setTitle("23 Windows 11 Shapes")
            .setView(box)
            .setNegativeButton("Close", null)
            .create()

        list.setOnItemClickListener { _, _, pos, _ ->
            canvasView.shape = ShapeType.values()[pos]
            canvasView.tool = ToolType.SHAPE
            syncUi()
            dlg.dismiss()
        }
        dlg.show()
    }

    private fun showTextDialog(cx: Float, cy: Float) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        val etText = EditText(this).apply { hint = "Type text here..." }
        val etSize = EditText(this).apply {
            hint = "Font size (e.g. 32)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(canvasView.pendingTextSize.toInt().toString())
        }
        val chkB = CheckBox(this).apply { text = "Bold"; isChecked = canvasView.pendingTextBold }
        val chkI = CheckBox(this).apply { text = "Italic"; isChecked = canvasView.pendingTextItalic }
        box.addView(etText)
        box.addView(etSize)
        box.addView(chkB)
        box.addView(chkI)

        AlertDialog.Builder(this)
            .setTitle("Insert Text")
            .setView(box)
            .setPositiveButton("Apply") { _, _ ->
                val sz = etSize.text.toString().toFloatOrNull()?.coerceIn(8f, 200f) ?: 32f
                canvasView.pendingTextSize = sz
                canvasView.pendingTextBold = chkB.isChecked
                canvasView.pendingTextItalic = chkI.isChecked
                canvasView.stampText(etText.text.toString(), cx, cy, sz, chkB.isChecked, chkI.isChecked)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRgbColorDialog() {
        val initCol = if (activeColorSlot == 1) canvasView.color1 else canvasView.color2
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(6))
        }
        val preview = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44))
            setBackgroundColor(initCol)
        }
        var r = Color.red(initCol); var g = Color.green(initCol); var b = Color.blue(initCol)
        val lblHex = TextView(this).apply {
            text = String.format("#%02X%02X%02X", r, g, b)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        fun refresh() {
            val c = Color.rgb(r, g, b)
            preview.setBackgroundColor(c)
            lblHex.text = String.format("#%02X%02X%02X", r, g, b)
        }
        fun makeChannel(name: String, initVal: Int, onChange: (Int) -> Unit): LinearLayout {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val t = TextView(this).apply { text = name; layoutParams = LinearLayout.LayoutParams(dp(24), ViewGroup.LayoutParams.WRAP_CONTENT) }
            val s = SeekBar(this).apply {
                max = 255; progress = initVal
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) { onChange(p); refresh() }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            row.addView(t); row.addView(s)
            return row
        }
        box.addView(preview)
        box.addView(lblHex)
        box.addView(makeChannel("R", r) { r = it })
        box.addView(makeChannel("G", g) { g = it })
        box.addView(makeChannel("B", b) { b = it })

        AlertDialog.Builder(this)
            .setTitle("Edit Color $activeColorSlot")
            .setView(box)
            .setPositiveButton("OK") { _, _ ->
                val c = Color.rgb(r, g, b)
                if (activeColorSlot == 1) canvasView.color1 = c else canvasView.color2 = c
                syncUi()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showResizeDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }
        val etW = EditText(this).apply {
            hint = "Width (px)"; inputType = InputType.TYPE_CLASS_NUMBER
            setText(canvasView.canvasW.toString())
        }
        val etH = EditText(this).apply {
            hint = "Height (px)"; inputType = InputType.TYPE_CLASS_NUMBER
            setText(canvasView.canvasH.toString())
        }
        val chkScale = CheckBox(this).apply { text = "Scale image content"; isChecked = true }
        box.addView(etW); box.addView(etH); box.addView(chkScale)

        AlertDialog.Builder(this)
            .setTitle("Resize Canvas")
            .setView(box)
            .setPositiveButton("Resize") { _, _ ->
                val nw = etW.text.toString().toIntOrNull() ?: canvasView.canvasW
                val nh = etH.text.toString().toIntOrNull() ?: canvasView.canvasH
                canvasView.resizeCanvas(nw, nh, chkScale.isChecked)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val m = popup.menu
        m.add(0, 1, 0, "New Blank Canvas")
        m.add(0, 2, 1, "Resize Canvas...")
        m.add(0, 3, 2, "Rotate Right 90°")
        m.add(0, 4, 3, "Rotate Left 90°")
        m.add(0, 5, 4, "Flip Horizontal")
        m.add(0, 6, 5, "Flip Vertical")
        m.add(0, 7, 6, "Remove Background (Transparent)")
        m.add(0, 8, 7, "Invert Colors")
        m.add(0, 9, 8, if (canvasView.showGrid) "Hide Gridlines" else "Show Gridlines")
        m.add(0, 10, 9, "Swap Color 1 & Color 2")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> canvasView.initDocument(1080, 1350)
                2 -> showResizeDialog()
                3 -> canvasView.rotateFlip(0)
                4 -> canvasView.rotateFlip(1)
                5 -> canvasView.rotateFlip(3)
                6 -> canvasView.rotateFlip(4)
                7 -> canvasView.removeBackground()
                8 -> canvasView.invertColors()
                9 -> { canvasView.showGrid = !canvasView.showGrid; canvasView.invalidate() }
                10 -> {
                    val t = canvasView.color1; canvasView.color1 = canvasView.color2; canvasView.color2 = t
                    syncUi()
                }
            }
            true
        }
        popup.show()
    }

    /* ==================== SAVE DIRECTLY TO ANDROID GALLERY ==================== */

    private fun saveImageToGallery() {
        try {
            val bmp = canvasView.compositeBitmap()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "HikmahPaint_$stamp.png"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/HikmahPaint")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    Toast.makeText(this, "Saved to Pictures/HikmahPaint/$fileName", Toast.LENGTH_LONG).show()
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "HikmahPaint")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                FileOutputStream(file).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Toast.makeText(this, "Saved: ${file.absolutePath}", Toast.LENGTH_LONG).show()
            }
            bmp.recycle()
        } catch (e: Exception) {
            Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

