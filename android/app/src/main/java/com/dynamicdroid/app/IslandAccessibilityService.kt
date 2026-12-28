package com.dynamicdroid.app

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat

/**
 * Exists only to own an accessibility overlay window.
 *
 * Normal "display over other apps" windows sit *below* the status bar, so taps at the very top
 * of the screen go to the system and pull down the notification shade. Accessibility overlays
 * sit *above* the status bar, so the island gets its own touches there. It reads no screen content.
 * Volume keys are never intercepted, so the phone shows its own volume panel.
 */
class IslandAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        onChanged?.invoke()
        onKeyboardChanged?.invoke(isKeyboardVisible())
        // Bring the island up if it isn't running yet.
        runCatching { ContextCompat.startForegroundService(this, Intent(this, IslandOverlayService::class.java)) }
    }

    /**
     * The keyboard is an input-method window above our accessibility overlay. While it shows, the
     * bottom bar's window covers the keyboard's bottom rows, so it must pass touches through.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onKeyboardChanged?.invoke(isKeyboardVisible())
        }
    }

    override fun onInterrupt() = Unit

    /** True while an input-method window is on screen. Needs flagRetrieveInteractiveWindows. */
    fun isKeyboardVisible(): Boolean = runCatching {
        windows?.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD && it.isActive } == true
    }.getOrDefault(false)

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        if (instance === this) {
            instance = null
            onChanged?.invoke()
            onKeyboardChanged?.invoke(false)
        }
    }

    companion object {
        @Volatile var instance: IslandAccessibilityService? = null
            private set

        /** Set by the overlay service so it can move its window when this connects/disconnects. */
        var onChanged: (() -> Unit)? = null

        /** Set by the overlay service: true while the keyboard is on screen. */
        var onKeyboardChanged: ((Boolean) -> Unit)? = null

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val me = ComponentName(context, IslandAccessibilityService::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
        }
    }
}
