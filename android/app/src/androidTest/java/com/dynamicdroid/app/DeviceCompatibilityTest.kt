package com.dynamicdroid.app

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Runs on API 26, 30 and 36; no OEM-specific APIs or screen-content access. */
@RunWith(AndroidJUnit4::class)
class DeviceCompatibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).let {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { input -> input.readBytes() }
        }
    }
    private fun button(view: View, text: String): Button? {
        if (view is Button && view.text.toString() == text) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) button(view.getChildAt(i), text)?.let { return it }
        return null
    }

    /**
     * The island is cut into the screen: its baseTop sits flush with the top edge (baseTop = 0),
     * and the system status bar stays native. So status_bar_height is the wrong baseline: check
     * the island against the top it configured for itself and against the window that holds it.
     */
    private fun clipReason(view: IslandView): String? {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val windowTop = location[1]
        val windowBottom = location[1] + view.height
        // Gesture bar style draws at the bottom of its own bottom-anchored window, so its bounds
        // are the bar, handle and open card, not the top pill's shell.
        if (view.gestureBarActive()) {
            val bounds = android.graphics.RectF().also(view::islandBounds)
            if (bounds.isEmpty) return "gesture bar island has no bounds"
            val top = windowTop + bounds.top
            val bottom = windowTop + bounds.bottom
            return when {
                bounds.top < 0f -> "gesture bar island starts above its window (top=${bounds.top})"
                bottom > windowBottom + 0.5f ->
                    "gesture bar island is taller than its window (bottom=$bottom windowBottom=$windowBottom)"
                top < windowTop - 0.5f -> "gesture bar island sits above the screen ($top)"
                else -> null
            }
        }
        val baseTop = IslandView::class.java.getDeclaredField("baseTop")
            .apply { isAccessible = true }.getFloat(view)
        val top = location[1] + view.shapeTop
        val bottom = top + view.shapeHeight
        return when {
            baseTop < 0f -> "configured baseTop sits above the screen edge (baseTop=$baseTop)"
            top < windowTop -> "island starts above its window (top=$top windowTop=$windowTop)"
            bottom > windowBottom -> "island is taller than its window (bottom=$bottom windowBottom=$windowBottom)"
            else -> null
        }
    }
    @Test fun pagesAndStandardOverlayRemainUsableOnLegacyAndCurrentAndroid() {
        val context = instrumentation.targetContext
        shell("appops set ${APP_ID} SYSTEM_ALERT_WINDOW allow")
        if (android.os.Build.VERSION.SDK_INT >= 33) shell("pm grant ${APP_ID} android.permission.POST_NOTIFICATIONS")
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                for (page in listOf("Home", "Islands", "Look", "More")) {
                    scenario.onActivity { activity ->
                        activity.openPage(page)
                        assertTrue("Page $page did not open", activity.page == page)
                    }
                    instrumentation.waitForIdleSync()
                }
                scenario.onActivity { activity ->
                    IslandPreferences.save(activity, IslandFit(placement = IslandPlacement.BELOW_STATUS_BAR))
                    androidx.core.content.ContextCompat.startForegroundService(activity,
                        Intent(activity, IslandOverlayService::class.java).setAction(IslandOverlayService.ACTION_FIT))
                    androidx.core.content.ContextCompat.startForegroundService(activity,
                        Intent(activity, IslandOverlayService::class.java).setAction(IslandOverlayService.ACTION_TEST))
                }
                val deadline = SystemClock.uptimeMillis() + 8000L
                var checked = false
                var clip: String? = null
                // The window is regrown on the layout pass after the card appears, so keep
                // sampling until the island fits (or the deadline shows it never did).
                while ((!checked || clip != null) && SystemClock.uptimeMillis() < deadline) {
                    instrumentation.runOnMainSync {
                        val service = IslandBus.listener as? IslandOverlayService
                        val view = service?.let { IslandOverlayService::class.java.getDeclaredField("island").apply { isAccessible = true }.get(it) as? IslandView }
                        if (view?.activity?.key == "placement-test") {
                            checked = true
                            clip = clipReason(view)
                        }
                    }
                    if (!checked || clip != null) SystemClock.sleep(100)
                }
                assertTrue("Placement test island never appeared", checked)
                assertNull("Island is clipped by its own window: $clip", clip)
            }
        } finally {
            context.stopService(Intent(context, IslandOverlayService::class.java))
            IslandPreferences.save(context, IslandFit())
        }
    }
}
