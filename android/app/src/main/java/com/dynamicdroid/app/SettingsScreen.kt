package com.dynamicdroid.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

/**
 * The one colour set for the settings screen, resolved from the system theme.
 *
 * Everything on screen comes from here, so light and dark are the same composition with a
 * different set of values, and no view ever names a colour directly.
 */
class SettingsTokens private constructor(val dark: Boolean) {
    val grouped = if (dark) Color.rgb(0, 0, 0) else Color.rgb(242, 242, 247)
    val card = if (dark) Color.rgb(28, 28, 30) else Color.rgb(255, 255, 255)
    val label = if (dark) Color.rgb(255, 255, 255) else Color.rgb(0, 0, 0)
    val secondary = if (dark) Color.rgb(161, 161, 166) else Color.rgb(108, 108, 112)
    val separator = if (dark) Color.rgb(56, 56, 58) else Color.rgb(198, 198, 200)
    /** The single accent: switches, links and the one highlighted action. */
    val accent = if (dark) Color.rgb(48, 209, 88) else Color.rgb(52, 199, 89)
    val switchTrackOff = if (dark) Color.rgb(57, 57, 60) else Color.rgb(233, 233, 235)
    val switchThumb = Color.rgb(255, 255, 255)
    val ripple = if (dark) 0x33FFFFFF else 0x14000000
    /** The live preview sits on the card itself, so the pill reads against real card contrast. */
    val previewWell = card

    companion object {
        fun of(context: Context): SettingsTokens {
            val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            return SettingsTokens(night)
        }
    }
}

/**
 * iOS-Settings composition built out of plain views: 10 dp inset cards, 44 dp rows, hairline
 * dividers inset to the text, right-aligned values with chevrons and uppercase section captions.
 * Material stays underneath (the app's theme, ripple and accessibility) but none of it shows.
 */
class SettingsScreen(private val context: Context, val tokens: SettingsTokens) {

    private val density = context.resources.displayMetrics.density
    val sans: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val sansMedium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(value: Int): Int = (value * density).toInt()
    fun px(value: Float): Float = value * density

    // ------------------------------------------------------------------ header

    fun header(title: String, subtitle: String?): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(10), dp(16), dp(6))
        addView(text(title, 34f, tokens.label, sansMedium))
        if (subtitle != null) {
            addView(text(subtitle, 15f, tokens.secondary, sans).apply {
                setPadding(0, dp(2), 0, 0)
            })
        }
    }

    fun sectionHeader(title: String, topGap: Int = 24): View = text(
        title.uppercase(), 13f, tokens.secondary, sans
    ).apply {
        letterSpacing = 0.06f
        setPadding(dp(16), dp(topGap), dp(16), dp(7))
        setAccessibilityHeading(this)
    }

    private fun setAccessibilityHeading(view: View) {
        androidx.core.view.ViewCompat.setAccessibilityHeading(view, true)
    }

    // ------------------------------------------------------------------ card

    inner class Card internal constructor(val view: LinearLayout) {
        /** Adds a row, with a hairline divider above it unless it is the first. */
        fun add(row: View): Card {
            if (view.childCount > 0) view.addView(divider())
            view.addView(row)
            return this
        }
    }

    fun card(vararg rows: View): Card {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(16); marginEnd = dp(16) }
            background = rounded(tokens.card, 10f)
            clipToOutline = true
        }
        val card = Card(column)
        rows.forEach { card.add(it) }
        return card
    }

    /** A card whose single row is a full-width custom view (the live preview). */
    fun customCard(content: View): Card {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(16); marginEnd = dp(16) }
            background = rounded(tokens.card, 10f)
            clipToOutline = true
        }
        column.addView(content)
        column.addView(footnote("Tap the pill to expand it"))
        return Card(column)
    }

    private fun footnote(text: String): View = this.text(text, 13f, tokens.secondary, sans).apply {
        setPadding(dp(16), dp(2), dp(16), dp(10))
    }

    fun divider(inset: Int = 16): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, if (density >= 2f) 1 else dp(1)
        ).apply { marginStart = dp(inset) }
        setBackgroundColor(tokens.separator)
    }

    fun rounded(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = px(radiusDp)
        setColor(color)
    }

    fun text(value: String, sizeSp: Float, color: Int, face: Typeface): TextView = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = face
        includeFontPadding = false
    }

    private fun ripple(): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = px(10f)
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(tokens.ripple), null, mask)
    }

    private fun rowContainer(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(44)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun textColumn(title: String, subtitle: String?): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(text(title, 17f, tokens.label, sans))
            if (subtitle != null) {
                addView(text(subtitle, 13f, tokens.secondary, sans).apply {
                    setPadding(0, dp(2), 0, 0)
                })
            }
        }

    // ------------------------------------------------------------------ rows

    class SwitchRow internal constructor(
        val view: View,
        private val toggle: SwitchCompat,
        private val subtitle: TextView?,
        private val title: TextView,
        private val tokens: SettingsTokens,
    ) {
        fun setChecked(checked: Boolean) {
            toggle.setOnCheckedChangeListener(null)
            toggle.isChecked = checked
            toggle.setOnCheckedChangeListener(toggle.tag as? CompoundButtonListener)
        }

        fun setSubtitle(value: String?) {
            subtitle?.text = value
        }

        fun setTextColor(color: Int) = title.setTextColor(color)
    }

    /** Kept as its own type so [SwitchRow.setChecked] can rebind without losing the listener. */
    class CompoundButtonListener(
        val onChanged: (Boolean) -> Unit,
    ) : android.widget.CompoundButton.OnCheckedChangeListener {
        override fun onCheckedChanged(button: android.widget.CompoundButton?, checked: Boolean) =
            onChanged(checked)
    }

    fun switchRow(
        title: String,
        subtitle: String? = null,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): SwitchRow {
        val toggle = SwitchCompat(context).apply {
            isChecked = checked
            showText = false
            minimumWidth = 0
            minWidth = 0
            thumbTintList = ColorStateList.valueOf(tokens.switchThumb)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(tokens.accent, tokens.switchTrackOff)
            )
            contentDescription = title
            // The whole row is the hit target, so the switch must not also take the tap:
            // two handlers would toggle twice and land back where it started.
            isClickable = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(12) }
        }
        val listener = CompoundButtonListener(onChange)
        toggle.tag = listener
        toggle.setOnCheckedChangeListener(listener)
        val container = rowContainer()
        val column = textColumn(title, subtitle)
        container.addView(column)
        container.addView(toggle)
        container.background = ripple()
        container.isClickable = true
        container.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        return SwitchRow(
            container, toggle,
            column.getChildAt(1) as? TextView,
            column.getChildAt(0) as TextView,
            tokens,
        )
    }

    class ValueRow internal constructor(
        val view: View,
        private val valueView: TextView,
    ) {
        fun setValue(value: String) {
            valueView.text = value
        }
    }

    fun valueRow(
        title: String,
        value: String = "",
        subtitle: String? = null,
        onClick: () -> Unit,
    ): ValueRow {
        val container = rowContainer()
        container.addView(textColumn(title, subtitle))
        val valueView = text(value, 17f, tokens.secondary, sans).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        container.addView(valueView)
        container.addView(chevron())
        container.background = ripple()
        container.isClickable = true
        container.setOnClickListener { onClick() }
        return ValueRow(container, valueView)
    }

    /** Read-only fact: title on the left, its real status on the right, no chevron. */
    fun infoRow(title: String, status: String, statusColor: Int = tokens.secondary, subtitle: String? = null): View {
        val container = rowContainer()
        container.addView(textColumn(title, subtitle))
        container.addView(text(status, 15f, statusColor, sans).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
        })
        return container
    }

    fun actionRow(title: String, onClick: () -> Unit): View {
        val container = rowContainer()
        container.gravity = Gravity.CENTER
        container.addView(text(title, 17f, tokens.accent, sans))
        container.background = ripple()
        container.isClickable = true
        container.setOnClickListener { onClick() }
        return container
    }

    /** A tappable row whose value cycles (dwell time). */
    fun cycleRow(title: String, value: String, subtitle: String?, onClick: () -> Unit): ValueRow =
        valueRow(title, value, subtitle, onClick)

    fun sliderRow(
        name: String,
        min: Int,
        max: Int,
        value: Int,
        unit: String,
        spokenUnit: String,
        change: (Int) -> Unit,
    ): LinearLayout {
        val spoken = if (unit == "%") "percent" else "pixels"
        val container = rowContainer().apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.NO_GRAVITY
            setPadding(dp(16), dp(11), dp(16), dp(6))
        }
        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = text("$name  $value$unit", 17f, tokens.label, sans).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        head.addView(title)
        head.addView(text("$min–$max$unit", 13f, tokens.secondary, sans))
        container.addView(head)
        val slider = SeekBar(context).apply {
            id = View.generateViewId()
            this.max = max - min
            progress = value - min
            contentDescription = name
            androidx.core.view.ViewCompat.setStateDescription(this, "$value $spoken")
            progressTintList = ColorStateList.valueOf(tokens.accent)
            thumbTintList = ColorStateList.valueOf(tokens.accent)
            setPadding(0, dp(8), 0, dp(2))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    title.text = "$name  ${progress + min}$unit"
                    seekBar?.let {
                        androidx.core.view.ViewCompat.setStateDescription(it, "${progress + min} $spoken")
                    }
                    if (fromUser) change(progress + min)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        sliders.add(slider)
        container.addView(slider)
        return container
    }

    val sliders = ArrayList<SeekBar>()

    private fun chevron(): View = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = px(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = tokens.secondary
        }
        private val path = Path()

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(dp(7), dp(12))
        }

        override fun onDraw(canvas: Canvas) {
            path.reset()
            path.moveTo(px(0.5f), px(0.5f))
            path.lineTo(px(6f), px(6f))
            path.lineTo(px(0.5f), px(11.5f))
            canvas.drawPath(path, paint)
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(dp(7), dp(12)).apply { marginStart = dp(8) }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}
