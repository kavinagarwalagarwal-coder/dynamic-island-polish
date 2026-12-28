package com.dynamicdroid.app

import android.graphics.Region
import android.os.Build
import android.view.AttachedSurfaceControl
import android.view.View

/**
 * Limits the island window's touchable area so the app below (and its keyboard) keeps its touches.
 *
 * An overlay window takes every touch inside its frame, even where it draws nothing. The gesture
 * bar's window holds the handle, the +N badge and the card, plus their padding. When the bar is
 * compact only the handle and the badge are interactive, so the rest of the frame must pass
 * through. Without this the window sat over the keyboard's bottom rows and swallowed the keys.
 *
 * `AttachedSurfaceControl.setTouchableRegion` is public from Android 13 (API 33) and present since
 * API 29; older versions use the same call by reflection. A null region restores the whole window.
 */
internal object IslandTouchRegion {

    /** First Android version where a window can publish a partial touchable region. */
    const val MIN_SDK = 29

    /** True when this Android can restrict the window's touchable area. */
    fun available(sdk: Int): Boolean = sdk >= MIN_SDK

    /** Publishes [region] (view pixels), or null for the whole window. False when unsupported. */
    fun publish(view: View, region: Region?, sdk: Int = Build.VERSION.SDK_INT): Boolean {
        if (!available(sdk)) return false
        return runCatching {
            val control: AttachedSurfaceControl? = if (sdk >= 31) {
                view.rootSurfaceControl
            } else {
                @Suppress("UNCHECKED_CAST")
                View::class.java.getMethod("getRootSurfaceControl").invoke(view) as? AttachedSurfaceControl
            }
            if (control == null) return@runCatching false
            if (sdk >= 33) {
                control.setTouchableRegion(region)
            } else {
                Class.forName("android.view.AttachedSurfaceControl")
                    .getMethod("setTouchableRegion", Region::class.java)
                    .invoke(control, region)
            }
            true
        }.getOrDefault(false)
    }
}
