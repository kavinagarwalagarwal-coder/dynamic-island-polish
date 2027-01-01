package com.dynamicdroid.app

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

/** Common contract for a phone-OS visual style: colours, type and a panel drawable. */
interface PhoneStyle {
    val background: Int
    val surface: Int
    val surfaceLight: Int
    val foreground: Int
    val muted: Int
    val aqua: Int
    val aquaDeep: Int
    val sheen: Int
    val red: Int
    val line: Int
    val mono: Typeface
    val body: Typeface
    fun panel(color: Int): GradientDrawable
}

/** Midnight-water palette and type, drawn with platform primitives and no bundled brand assets. */
object NothingStyle : PhoneStyle {
    override val background = Color.rgb(5, 17, 26)
    override val surface = Color.rgb(12, 34, 47)
    override val surfaceLight = Color.rgb(19, 54, 70)
    override val foreground = Color.rgb(229, 248, 253)
    override val muted = Color.rgb(137, 172, 185)
    override val aqua = Color.rgb(99, 220, 244)
    override val aquaDeep = Color.rgb(34, 122, 151)
    override val sheen = Color.rgb(180, 245, 255)
    override val red = Color.rgb(244, 100, 105)
    override val line = Color.rgb(45, 91, 108)
    override val mono: Typeface = Typeface.create("monospace", Typeface.NORMAL)
    override val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    override fun panel(color: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.rgb(21, 58, 74), color, Color.rgb(8, 27, 39)),
    ).apply {
        cornerRadius = 24f
        setStroke(1, line)
    }
}
