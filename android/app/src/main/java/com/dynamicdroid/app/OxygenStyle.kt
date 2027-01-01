package com.dynamicdroid.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

/** OnePlus OxygenOS: red accent, minimal, clean, dark. */
object OxygenStyle : PhoneStyle {
    override val background = Color.rgb(8, 8, 10)
    override val surface = Color.rgb(22, 22, 26)
    override val surfaceLight = Color.rgb(36, 36, 42)
    override val foreground = Color.rgb(245, 245, 247)
    override val muted = Color.rgb(150, 150, 158)
    override val aqua = Color.rgb(239, 10, 45)
    override val aquaDeep = Color.rgb(160, 8, 32)
    override val sheen = Color.rgb(255, 140, 160)
    override val red = Color.rgb(239, 10, 45)
    override val line = Color.rgb(50, 50, 56)
    override val mono: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    override val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    override fun panel(color: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(surfaceLight, color, background),
    ).apply {
        cornerRadius = 20f
        setStroke(1, line)
    }
}
