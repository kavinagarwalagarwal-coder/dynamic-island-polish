package com.dynamicdroid.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

/** Samsung One UI: rounded, bold type, blue accent, clean shapes. */
object OneUIStyle : PhoneStyle {
    override val background = Color.rgb(18, 18, 20)
    override val surface = Color.rgb(34, 36, 40)
    override val surfaceLight = Color.rgb(52, 55, 62)
    override val foreground = Color.rgb(242, 244, 248)
    override val muted = Color.rgb(158, 164, 176)
    override val aqua = Color.rgb(30, 120, 255)
    override val aquaDeep = Color.rgb(15, 70, 180)
    override val sheen = Color.rgb(180, 210, 255)
    override val red = Color.rgb(255, 90, 95)
    override val line = Color.rgb(60, 64, 72)
    override val mono: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    override val body: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    override fun panel(color: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(surfaceLight, color, background),
    ).apply {
        cornerRadius = 28f
        setStroke(1, line)
    }
}
