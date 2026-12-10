package com.dynamicdroid.app

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextPaint
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import kotlin.math.abs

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

/**
 * The live island preview. The card keeps no height of its own: it is the island's current
 * height plus one even padding, and it follows the island's spring frame by frame, so a tap
 * that expands the island grows the card with it instead of leaving a pill in an empty box.
 */
class IslandPreviewCard(
    context: Context,
    private val island: IslandView,
    private val padding: Int,
    onTap: () -> Unit,
) : FrameLayout(context) {

    private var lastHeight = -1f

    init {
        addView(island, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // A preview, not the real island: one tap expands the card and one tap puts it back.
        addView(View(context).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "Island preview, tap to expand"
            setOnClickListener { onTap() }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        island.onShape = { height ->
            if (lastHeight < 0f || abs(height - lastHeight) > 0.5f) {
                lastHeight = height
                requestLayout()
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val zone = (island.shapeHeight + 2f * padding).toInt().coerceAtLeast(padding * 2)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(zone, MeasureSpec.EXACTLY))
        // Even air above and below the pill in every state: compact stays a shallow card.
        island.translationY = padding - island.shapeTop
    }
}

/**
 * iOS's navigation material, drawn by the app's own window. Rows that scroll up pass behind a
 * frosted strip: a downsampled copy of the content underneath, tinted and finished with a
 * hairline, with the small title centred in its 44 dp band. No system status-bar paint is
 * involved — the bar is a view, the clock stays the system's own.
 */
class FrostedBar(context: Context, private val tokens: SettingsTokens) : View(context) {

    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private var inset = 0
    private var progress = 0f
    private var backdrop: Bitmap? = null

    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val barPaint = Paint()
    private val hairPaint = Paint()
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 17f, context.resources.displayMetrics
        )
        textAlign = Paint.Align.CENTER
    }

    var title: String = ""

    /** The scrolling content itself, drawn at [offset] to make the copy under the bar. */
    var content: View? = null
    var offset: (() -> Int)? = null

    /** Status bar inset plus the 44 dp title band. */
    val barHeight: Int get() = inset + dp(44f).toInt()

    init {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setStatusInset(px: Int) {
        if (px == inset) return
        inset = px
        requestLayout()
        invalidate()
    }

    /** 0 at rest with the large title on screen, 1 once content is under the bar. */
    fun setProgress(value: Float) {
        val next = value.coerceIn(0f, 1f)
        if (abs(next - progress) < 0.01f) return
        progress = next
        invalidate()
    }

    /** Re-copies the content that is currently passing under the bar. */
    fun capture() {
        val source = content ?: return
        if (width <= 0 || height <= 0) return
        val top = offset?.invoke() ?: 0
        // A 1/10 capture scaled back up is the blur: soft, cheap, and always of what is really there.
        val scale = 0.10f
        val w = (width * scale).toInt().coerceAtLeast(1)
        val h = (height * scale).toInt().coerceAtLeast(1)
        val bitmap = backdrop?.takeIf { !it.isRecycled && it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                backdrop?.recycle()
                backdrop = it
            }
        val canvas = Canvas(bitmap)
        canvas.drawColor(tokens.grouped)
        canvas.save()
        canvas.scale(scale, scale)
        // Same offset the ScrollView is showing, so the copy is exactly what is behind the bar.
        canvas.translate(0f, (height - top).toFloat())
        source.draw(canvas)
        canvas.restore()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        // Solid black, both themes: the status bar sits on a black block and never shows the
        // wallpaper through it. This is a view in the app's own window — the island overlay and
        // the system bar itself are untouched.
        barPaint.color = Color.BLACK
        barPaint.alpha = 255
        canvas.drawRect(0f, 0f, width.toFloat(), inset.toFloat(), barPaint)
        val alpha = (progress * 255f).toInt()
        if (alpha <= 2) return
        // The 44 dp title band becomes the same black block once content scrolls under it.
        canvas.drawRect(0f, inset.toFloat(), width.toFloat(), height.toFloat(), barPaint)
        val bitmap = backdrop
        if (bitmap != null && !bitmap.isRecycled) {
            // Frost, don't hide: a dimmed copy of the rows under the bar keeps the sense of
            // content passing behind, over black rather than over a translucent tint.
            imagePaint.alpha = (alpha * 0.55f).toInt()
            canvas.drawBitmap(bitmap, null, Rect(0, 0, width, height), imagePaint)
        }
        hairPaint.color = Color.WHITE
        hairPaint.alpha = (alpha * 0.16f).toInt()
        val hair = (density * 0.75f).coerceAtLeast(1f)
        canvas.drawRect(0f, height - hair, width.toFloat(), height.toFloat(), hairPaint)
        if (title.isNotEmpty()) {
            val metrics = titlePaint.fontMetrics
            val baseline = inset + dp(44f) / 2f - (metrics.ascent + metrics.descent) / 2f
            // Light title on the black block, in light and dark alike.
            titlePaint.color = Color.WHITE
            titlePaint.alpha = alpha
            canvas.drawText(title, width / 2f, baseline, titlePaint)
        }
    }
}
