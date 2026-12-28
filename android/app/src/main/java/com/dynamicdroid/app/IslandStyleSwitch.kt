package com.dynamicdroid.app

/**
 * A style change needs a new overlay window.
 *
 * Gravity, inset fitting, flags and size all follow the style. A running window was added for the
 * old style, so a style change used to only re-read the features and push the new values into that
 * old window. Taking the window down and adding it again gives the new style a window built for
 * it from the start, and `render()` then shows the same live activity in that window.
 */
internal object IslandStyleSwitch {

    /** True when the running window must be rebuilt for [next] instead of only relaid out. */
    fun needsNewWindow(previous: IslandStyle, next: IslandStyle): Boolean = previous != next
}
