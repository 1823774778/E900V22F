// Adapted from HaloTV 6.0 (498) ui/components/HaloSettingsMaterial.kt.
// MIT, see assets/HaloTV-MIT.txt. Launcher glyph mapping omitted.
package cn.tide.tv

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable

/** Surfaces shared by the native dialogs and Lite, including pre-Lollipop TVs. */
internal object HaloSettingsMaterial {
    const val ink = 0xFF101A31.toInt()
    const val muted = 0xFF394B68.toInt()
    const val noticePlate = 0xB9EEF3FD.toInt()
    const val railFocus = 0xFF0862DB.toInt()
    const val railCurrent = 0x27516EA8.toInt()
    // Five appearance settings fit below the preview on a 960 x 540 dp TV.
    const val previewRadius = 18f
    const val groupRadius = 23f
    const val inset = 7f
    const val rowRadius = groupRadius - inset
    const val rowHeight = 42f
    const val rowInset = 16f
    const val valueSize = 14f
    const val rowGap = 9f
    const val valueArrow = 13f
    const val selectionMark = 16f
    const val rowValue = 0xFF425574.toInt()
    const val arrow = 0xFF647997.toInt()
    const val toggleOn = 0xFF2ABB69.toInt()
    const val toggleOff = 0x604C668B
    const val hintInk = 0xFF445977.toInt()
    const val hintColor = 0x54F4F8FF
    const val hintRadius = 15f
    const val profileHeight = 144f
    const val panelRadius = 30f
    const val blueStart = 0xFF0677ED.toInt()
    const val blueEnd = 0xFF034DC7.toInt()
    const val panelTop = 0xFFF4F7FF.toInt()
    const val panelBottom = 0xFFDBE5FA.toInt()
    const val tabCurrent = 0xB8F7FBFF.toInt()
    const val tabTrack = 0x165470A8
    const val backdropStart = 0xFFDBE4F9.toInt()
    const val backdropLilac = 0xFFDCDCF7.toInt()
    const val backdropBlue = 0xFFCCDEF9.toInt()
    const val backdropEnd = 0xFFD7E2F9.toInt()

    // The three tabs share one stationary banner. Header changes must not move the list.
    fun dockPreviewHeight(@Suppress("UNUSED_PARAMETER") page: Int) = 84
    fun profilePreviewHeight(hasRemoval: Boolean) = if (hasRemoval) 114f else profileHeight

    fun group(radius: Float, unit: Float, rail: Boolean = false): Drawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, if (rail)
            intArrayOf(0x59FCFEFF, 0x1C8DA2DB, 0x45EDF3FF)
        else intArrayOf(0xAAFAFCFF.toInt(), 0x8CEDF3FF.toInt(), 0x99F4F8FF.toInt())).apply {
            cornerRadius = radius
            setStroke((unit * .60f + .5f).toInt().coerceAtLeast(1), if (rail) 0x71FFFFFF else 0x85FFFFFF.toInt())
        }
    /** Native equivalent of SettingsGroup. Draw the seam once, between two
     * visible resting rows. No extra separator views in the keyboard focus tree. */
    class OptionColumn(context: android.content.Context, unit: Float) : android.widget.LinearLayout(context) {
        // Layout previews have no TV scale. The launcher passes its own scale explicitly.
        constructor(context: android.content.Context) : this(context, context.resources.displayMetrics.density)

        private val paint = android.graphics.Paint().apply { color = divider }
        private val insetPx = (rowInset * unit + .5f).toInt()
        var active: (android.view.View) -> Boolean = { it.isFocused || it.isPressed }
        init {
            orientation = VERTICAL
            val pad = (inset * unit + .5f).toInt()
            @Suppress("DEPRECATION")
            setBackgroundDrawable(group(groupRadius * unit, unit))
            setPadding(pad, pad, pad, pad)
            setWillNotDraw(false)
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val start = (paddingLeft + insetPx).toFloat()
            val end = (width - paddingRight - insetPx).toFloat()
            if (start >= end) return
            var previous = -1
            for (i in 0 until childCount) {
                val row = getChildAt(i)
                if (row.visibility != VISIBLE || row.height <= 0) continue
                if (active(row)) { previous = -1; continue }
                if (previous == row.top) canvas.drawRect(start, previous - 1f, end, previous.toFloat(), paint)
                previous = row.bottom
            }
        }
    }

    /** Native text choices keep their accessibility properties and click handlers. */
    @Suppress("DEPRECATION")
    fun styleOption(view: android.widget.TextView, unit: Float) {
        val focused = intArrayOf(android.R.attr.state_focused)
        val pressed = intArrayOf(android.R.attr.state_pressed)
        view.setBackgroundDrawable(android.graphics.drawable.StateListDrawable().apply {
            addState(focused, selection(rowRadius * unit))
            addState(pressed, selection(rowRadius * unit))
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        })
        view.setTextColor(android.content.res.ColorStateList(arrayOf(focused, pressed, intArrayOf()),
            intArrayOf(Color.WHITE, Color.WHITE, ink)))
        view.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        val side = (rowInset * unit + .5f).toInt()
        val vertical = (5f * unit + .5f).toInt()
        view.setPadding(side, vertical, side, vertical)
        view.minimumHeight = (rowHeight * unit + .5f).toInt()
        view.includeFontPadding = false
        if (android.os.Build.VERSION.SDK_INT >= 26) view.setDefaultFocusHighlightEnabled(false)
        view.setOnFocusChangeListener { v, _ -> (v.parent as? OptionColumn)?.invalidate() }
    }

    fun selection(radius: Float) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(blueStart, blueEnd)).apply { cornerRadius = radius }

    val surface = noticePlate
    // Inter-row rules are exactly one physical pixel at every TV density.
    const val divider = 0x28576A8B
    val chip = 0xB9EEF3FD.toInt()
    val selected = 0xFFE5EFFF.toInt()
    val navSelected = 0xFFBFD8FF.toInt()
    val row = 0xFFEEF3FD.toInt()
    val activeRow = 0xFFCADEFF.toInt()
    val focus = railFocus
    val accent = 0xFF145DC6.toInt()
    val permissionNotice = 0xFF834710.toInt()
    val light = Color.rgb(244, 248, 255)

    fun background(): Drawable = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(backdropStart, backdropLilac, backdropBlue, backdropEnd))

    fun panel(radius: Float): Drawable = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(panelTop, panelBottom)).apply { cornerRadius = radius }

    // DeviceDefault.Light.Dialog.Alert only exists on Android 5.1 and later.
    val dialogTheme: Int
        get() = if (android.os.Build.VERSION.SDK_INT >= 22) android.R.style.Theme_DeviceDefault_Light_Dialog_Alert
                else android.R.style.Theme_DeviceDefault_Light_Dialog

    fun styleDialog(dialog: android.app.Dialog) {
        val window = dialog.window ?: return
        // Keep OEM confirmation buttons, check marks and their original click handling.
        if (dialog is android.app.AlertDialog) dialog.listView?.let { choices ->
            choices.isVerticalScrollBarEnabled = false
            val side = (rowInset * dialog.context.resources.displayMetrics.density + .5f).toInt()
            choices.divider = android.graphics.drawable.InsetDrawable(
                android.graphics.drawable.ColorDrawable(divider), side, 0, side, 0)
            choices.dividerHeight = 1
        }
        val decor = window.decorView
        val left = decor.paddingLeft
        val top = decor.paddingTop
        val right = decor.paddingRight
        val bottom = decor.paddingBottom
        window.setBackgroundDrawable(panel(dialog.context.resources.displayMetrics.density * panelRadius))
        decor.setPadding(left, top, right, bottom)
    }
}
