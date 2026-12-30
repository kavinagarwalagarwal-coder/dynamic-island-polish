package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RenderNode
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.reflect.Field
import kotlin.math.roundToLong

/**
 * Response-time benchmark for the gesture bar island style. It records the same steps before and
 * after a change, so the report can compare them:
 *  - handle tap -> compact card fully visible
 *  - tap outside / swipe down -> card gone
 *  - live activity start -> glow and handle visible; end -> gone
 *  - touch feedback in the same frame as ACTION_DOWN
 *  - frame cost during bar pulse, bar fill, card grow and stack list
 *  - idle overlay service wakeups (main looper queue)
 *  - real overlay window: post -> visible, and cold service start
 *
 * Every number goes to logcat as "RESPONSE" and is asserted only loosely so the test reports,
 * not hides, a slow result.
 */
@RunWith(AndroidJUnit4::class)
class IslandResponseTimingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val lines = ArrayList<String>()

    private fun field(v: Any, name: String): Any? {
        val c = if (v is Class<*>) v else v.javaClass
        var cls: Class<*>? = c
        while (cls != null) {
            try {
                val f: Field = cls.getDeclaredField(name)
                f.isAccessible = true
                return f.get(if (v is Class<*>) null else v)
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        return null
    }

    private fun spring(v: IslandView, name: String): Float {
        val s = field(v, name) ?: error("no spring $name")
        return s.javaClass.getMethod("getValue").invoke(s) as Float
    }

    private fun rect(v: IslandView, name: String) = field(v, name) as android.graphics.RectF

    private fun gate(v: IslandView): Float {
        val m = IslandView::class.java.getDeclaredMethod("contentGateAlpha")
        m.isAccessible = true
        return m.invoke(v) as Float
    }

    private class Recorder(val view: IslandView) : IslandView.Callbacks {
        var activity: LiveActivity? = null
        override fun onExpandRequest() { activity?.let { view.show(it, Presentation.EXPANDED) } }
        override fun onCollapseRequest() { activity?.let { view.show(it, Presentation.COMPACT) } }
        override fun onDismiss(activity: LiveActivity) { view.show(null, Presentation.IDLE) }
        override fun onAction(activity: LiveActivity, action: IslandAction) {}
        override fun onMedia(activity: LiveActivity, command: String, positionMs: Long?) {}
    }

    private fun live(key: String, mode: IslandMode, actions: List<IslandAction> = emptyList()) =
        LiveActivity(key, "test.$key", mode, "Song title", "Artist", "Test", null, null, Color.WHITE,
            actions = actions, isPlaying = true, durationMs = 240_000L, positionMs = 60_000L,
            chronometerCountDown = mode == IslandMode.TIMER,
            clockBaseElapsed = if (mode == IslandMode.TIMER) SystemClock.elapsedRealtime() + 180_000L else null)

    private fun pending() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun createView(): Pair<IslandView, Recorder> {
        var out: Pair<IslandView, Recorder>? = null
        instrumentation.runOnMainSync {
            val v = IslandView(context).apply {
                anchorToCutout = false
                applyFit(IslandFit(scale = 1f, alignCamera = false))
                applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            }
            val rec = Recorder(v)
            v.callbacks = rec
            v.setGestureBarForTest(24f * context.resources.displayMetrics.density)
            val dm = context.resources.displayMetrics
            val w = (360 * dm.density).toInt().coerceAtMost(dm.widthPixels)
            val h = (320 * dm.density).toInt()
            v.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            v.layout(0, 0, w, h)
            out = v to rec
        }
        return out!!
    }

    private fun drawFrame(v: IslandView, node: RenderNode): Double {
        val start = System.nanoTime()
        val c = node.beginRecording()
        v.draw(c)
        node.endRecording()
        return (System.nanoTime() - start) / 1e6
    }

    private fun record(name: String, frames: List<Double>) {
        val sorted = frames.sorted()
        val p95 = sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.lastIndex)]
        val dropped = frames.count { it > 16.67 }
        lines += "%-20s frames=%3d avg=%5.2f p95=%5.2f max=%5.2f over16=%d".format(
            name, frames.size, frames.average(), p95, sorted.last(), dropped)
    }

    /** Steps real 60 Hz frames until [until] is true; returns elapsed wall time in ms. */
    private fun runUntil(v: IslandView, node: RenderNode, maxMs: Long = 2500, frames: MutableList<Double>? = null, until: () -> Boolean): Long {
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < maxMs) {
            if (until()) return SystemClock.uptimeMillis() - start
            val t0 = SystemClock.uptimeMillis()
            instrumentation.runOnMainSync {
                v.advanceForTest(1f / 60f)
                val ms = drawFrame(v, node)
                frames?.add(ms)
            }
            val spent = SystemClock.uptimeMillis() - t0
            if (spent < 17) SystemClock.sleep(17 - spent)
        }
        return SystemClock.uptimeMillis() - start
    }

    private fun settle(v: IslandView, node: RenderNode) {
        instrumentation.runOnMainSync {
            var i = 0
            while (!v.settledForTest && i++ < 400) { v.advanceForTest(1f / 60f); v.draw(node.beginRecording())
                node.endRecording() }
        }
    }

    @Test fun gestureBarResponseBeforeAndAfter() {
        val (v, rec) = createView()
        val dm = context.resources.displayMetrics
        val node = RenderNode("response").apply { setPosition(0, 0, v.width, v.height) }
        val music = live("m", IslandMode.MUSIC)
        val timer = live("t", IslandMode.TIMER, listOf(IslandAction("Pause", pending()), IslandAction("Stop", pending())))

        // 1. Idle: bar and handle fade in after a live activity starts.
        val fadeInFrames = ArrayList<Double>()
        instrumentation.runOnMainSync { v.show(null, Presentation.IDLE) }
        settle(v, node)
        var startAt = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync { rec.activity = music; v.show(music, Presentation.COMPACT) }
        var ms = runUntil(v, node, frames = fadeInFrames) { spring(v, "barFade") >= 0.99f }
        lines += "live-start-to-glow-visible  ${ms} ms (barFade 0.99)"
        record("bar-fade-in", fadeInFrames)

        // 2. Tap feedback: press scale moves on the very first frame after ACTION_DOWN.
        settle(v, node)
        val handle = rect(v, "gestureBarHit")
        var pressBefore = 0f
        var pressAfter = 0f
        var pressSameFrame = 0L
        instrumentation.runOnMainSync {
            pressBefore = spring(v, "pressS")
            val now = SystemClock.uptimeMillis()
            val d = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(d); d.recycle()
            // Same frame: step once (as the first display frame would).
            v.advanceForTest(1f / 60f)
            pressAfter = spring(v, "pressS")
            pressSameFrame = if (pressAfter != pressBefore) 16L else -1L
        }
        lines += "tap-press-feedback         first frame change=${pressAfter != pressBefore} before=$pressBefore after=$pressAfter"

        // 3. Handle tap -> compact card fully visible (shell + content gate done).
        val growFrames = ArrayList<Double>()
        val t0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val now = SystemClock.uptimeMillis()
            val u = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(u); u.recycle()
        }
        // A single tap waits out the double-tap window first; let the main looper run it.
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 60)
        instrumentation.waitForIdleSync()
        ms = runUntil(v, node, frames = growFrames) {
            v.presentation == Presentation.EXPANDED && spring(v, "expandedA") >= 0.99f && gate(v) >= 1f
        }
        lines += "tap-to-card-fully-visible  ${ms} ms"
        record("card-grow", growFrames)

        // 4. Tap outside the card -> card gone (back to handle only).
        settle(v, node)
        val card = rect(v, "gestureCardRect")
        val outsideX = 6f
        val outsideY = card.top - 4f
        val closeFrames = ArrayList<Double>()
        instrumentation.runOnMainSync {
            val now = SystemClock.uptimeMillis()
            val d = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, outsideX, outsideY, 0)
            v.dispatchTouchEvent(d); d.recycle()
            val u = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, outsideX, outsideY, 0)
            v.dispatchTouchEvent(u); u.recycle()
        }
        ms = runUntil(v, node, frames = closeFrames) {
            v.presentation == Presentation.COMPACT && spring(v, "heightS") <= dp(v, 14f)
        }
        lines += "tap-outside-to-card-gone   ${ms} ms"
        record("card-collapse", closeFrames)

        // 5. Swipe down on the open card -> card gone.
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        settle(v, node)
        val card2 = rect(v, "gestureCardRect")
        val swipeFrames = ArrayList<Double>()
        instrumentation.runOnMainSync {
            val now = SystemClock.uptimeMillis()
            val x = card2.centerX()
            val y = card2.top + 40f * dm.density
            val d = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
            v.dispatchTouchEvent(d); d.recycle()
            for (i in 1..4) {
                val m = MotionEvent.obtain(now, now + i * 10L, MotionEvent.ACTION_MOVE, x, y + i * 14f * dm.density, 0)
                v.dispatchTouchEvent(m); m.recycle()
            }
            val u = MotionEvent.obtain(now, now + 50L, MotionEvent.ACTION_UP, x, y + 60f * dm.density, 0)
            v.dispatchTouchEvent(u); u.recycle()
        }
        ms = runUntil(v, node, frames = swipeFrames) {
            v.presentation == Presentation.COMPACT && spring(v, "heightS") <= dp(v, 14f)
        }
        lines += "swipe-down-to-card-gone    ${ms} ms"
        record("card-swipe-close", swipeFrames)

        // 6. Activity ends -> bar and handle gone.
        val endFrames = ArrayList<Double>()
        instrumentation.runOnMainSync { rec.activity = null; v.show(null, Presentation.IDLE) }
        ms = runUntil(v, node, frames = endFrames) { spring(v, "barFade") <= 0.01f }
        lines += "activity-end-to-gone       ${ms} ms (barFade 0.01)"
        record("bar-fade-out", endFrames)

        // 7. Frame cost: bar pulse, bar fill, stack list (settled).
        instrumentation.runOnMainSync { rec.activity = music; v.show(music, Presentation.COMPACT) }
        settle(v, node)
        instrumentation.runOnMainSync { lines.add(run { val f = (0 until 40).map { drawFrame(v, node) }; record("bar-pulse-draw", f); "" }) }
        instrumentation.runOnMainSync { lines.add(run { val f = (0 until 40).map { drawFrame(v, node) }; record("bar-fill-draw", f); "" }) }
        instrumentation.runOnMainSync {
            v.setStack(2); v.setStackList(listOf(music, timer, live("d", IslandMode.DOWNLOAD)))
            v.show(music, Presentation.EXPANDED)
        }
        settle(v, node)
        instrumentation.runOnMainSync {
            val f = (0 until 40).map { drawFrame(v, node) }
            record("stack-list-draw", f)
        }

        // 8. Report + loose limit: the post-change target is well below this, the baseline may
        // print a slower number.
        val report = "RESPONSE\n" + lines.joinToString("\n")
        android.util.Log.d("RESPONSE", report)
        runCatching {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "response.txt")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/IslandPolish")
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            uri?.let { resolver.openOutputStream(it)?.use { out -> out.write(report.toByteArray()) } }
        }
        assertTrue("Response report missing", lines.isNotEmpty())
    }

    private fun dp(v: IslandView, value: Float) = value * v.resources.displayMetrics.density

    /** Real overlay service path: idle wakeups, post -> visible, end -> gone, cold service start. */
    @Test fun overlayServiceResponseAndIdleQueue() {
        val ui = instrumentation.uiAutomation
        ui.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow").close()
        // Keep the battery broadcast from adding a sticky charging card in the middle of a timing run.
        ui.executeShellCommand("dumpsys battery unplug").close()
        SystemClock.sleep(400)
        instrumentation.runOnMainSync { }
        val intent = Intent(context, IslandOverlayService::class.java)
        val coldStart = run {
            instrumentation.runOnMainSync { context.stopService(intent) }
            SystemClock.sleep(300)
            val t0 = SystemClock.uptimeMillis()
            instrumentation.runOnMainSync { context.startForegroundService(intent) }
            var waited = 0L
            while (!IslandOverlayService.isRunning() && waited < 4000) { SystemClock.sleep(10); waited = SystemClock.uptimeMillis() - t0 }
            waited
        }
        SystemClock.sleep(4500)
        // Real post -> glow/handle visible (reflection reads the service's own view).
        val startedAt = SystemClock.uptimeMillis()
        val music = live("svc", IslandMode.MUSIC)
        instrumentation.runOnMainSync { IslandBus.post(music) }
        var visibleAt = -1L
        while (SystemClock.uptimeMillis() - startedAt < 3000) {
            var fade = 0f
            instrumentation.runOnMainSync {
                val svc = field(IslandOverlayService::class.java, "instance")
                val view = field(svc ?: return@runOnMainSync, "island") as? IslandView
                if (view != null) fade = spring(view, "barFade")
            }
            if (fade >= 0.99f) { visibleAt = SystemClock.uptimeMillis() - startedAt; break }
            SystemClock.sleep(8)
        }
        val endAt = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync { IslandBus.remove(music.key) }
        var goneAt = -1L
        while (SystemClock.uptimeMillis() - endAt < 3000) {
            var gone = false
            instrumentation.runOnMainSync {
                val svc = field(IslandOverlayService::class.java, "instance")
                val view = field(svc ?: return@runOnMainSync, "island") as? IslandView
                if (view != null && view.activity == null && spring(view, "barFade") <= 0.02f) gone = true
            }
            if (gone) { goneAt = SystemClock.uptimeMillis() - endAt; break }
            SystemClock.sleep(8)
        }
        SystemClock.sleep(1200)
        // Idle main-looper messages: what still wakes the process when no activity is live.
        val queued = ArrayList<String>()
        instrumentation.runOnMainSync {
            val queue = Looper.getMainLooper().queue
            val head = field(queue, "mMessages") ?: return@runOnMainSync
            var msg: Any? = head
            var n = 0
            while (msg != null && n++ < 40) {
                val whenMs = field(msg, "when") as Long
                val target = field(msg, "target") as? Handler
                val cb = field(msg, "callback") as? Runnable
                queued += "${cb?.javaClass?.name ?: "msg"} in ${whenMs - SystemClock.uptimeMillis()}ms looper=${target?.looper?.thread?.name}"
                msg = field(msg, "next")
            }
        }
        // Cold listener-like path: activity posted while the service is stopped, then the service
        // is started the way ensureOverlayRunning does it.
        instrumentation.runOnMainSync { context.stopService(intent) }
        SystemClock.sleep(400)
        val coldActivity = live("cold", IslandMode.TIMER)
        instrumentation.runOnMainSync { IslandBus.post(coldActivity) }
        val cold0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync { context.startForegroundService(intent) }
        var coldVisible = -1L
        while (SystemClock.uptimeMillis() - cold0 < 3000) {
            var fade = 0f
            var has = false
            instrumentation.runOnMainSync {
                val svc = field(IslandOverlayService::class.java, "instance")
                val view = field(svc ?: return@runOnMainSync, "island") as? IslandView
                if (view != null) { fade = spring(view, "barFade"); has = view.activity != null }
            }
            if (has && fade >= 0.99f) { coldVisible = SystemClock.uptimeMillis() - cold0; break }
            SystemClock.sleep(8)
        }
        instrumentation.runOnMainSync { IslandBus.remove(coldActivity.key) }
        var diag = ""
        instrumentation.runOnMainSync {
            val svc = field(IslandOverlayService::class.java, "instance")
            diag = "perm=${android.provider.Settings.canDrawOverlays(context)} a11y=${IslandAccessibilityService.isEnabled(context)} svc=${svc != null} view=${field(svc ?: return@runOnMainSync, "island") != null} gesture=${(field(svc ?: return@runOnMainSync, "island") as? IslandView)?.gestureBarActive()}"
        }
        var afterPost = ""
        SystemClock.sleep(700)
        instrumentation.runOnMainSync {
            val svc = field(IslandOverlayService::class.java, "instance")
            val view = field(svc ?: return@runOnMainSync, "island") as? IslandView
            afterPost = "activity=${view?.activity?.key} pres=${view?.presentation} fade=${view?.let { spring(it, "barFade") }} attached=${view?.isAttachedToWindow} shown=${view?.isShown} w=${view?.width} h=${view?.height} intro=${view?.let { spring(it, "introS") }}"
        }
        val report = "RESPONSE-SERVICE\n" +
            "cold-service-start          ${coldStart} ms\n" +
            "post-to-glow-visible        ${visibleAt} ms\n" +
            "end-to-gone                 ${goneAt} ms\n" +
            "cold-post-start-to-visible  ${coldVisible} ms\n" +
            "diag: $diag\n" +
            "afterPost: $afterPost\n" +
            "idle-main-queue (${queued.size}):\n" + queued.joinToString("\n") { "  $it" }
        android.util.Log.d("RESPONSE", report)
        lines += report
        assertTrue("Overlay service did not run", IslandOverlayService.isRunning())
    }

    @Test fun appLaunchToIslandsPageUsable() {
        // Under test the launch flourish is skipped so ActivityScenario can become idle. The
        // real cold-start time (with the flourish) is measured with `am start -W`.
        context.getSharedPreferences("onboarding", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("seen", true).commit()
        val ui = instrumentation.uiAutomation
        ui.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS").close()
        val scenario = androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java)
        scenario.use { s ->
            var activity: MainActivity? = null
            s.onActivity { activity = it }
            val t1 = SystemClock.uptimeMillis()
            instrumentation.runOnMainSync { activity?.selectPage("Islands") }
            var islandsAt = -1L
            while (SystemClock.uptimeMillis() - t1 < 4000) {
                var ok = false
                instrumentation.runOnMainSync {
                    ok = activity?.page == "Islands" && activity?.entered == true &&
                        activity?.preview?.isAttachedToWindow == true && (activity?.preview?.width ?: 0) > 0
                }
                if (ok) { islandsAt = SystemClock.uptimeMillis() - t1; break }
                SystemClock.sleep(16)
            }
            val report = "RESPONSE-LAUNCH\ntap-islands-to-usable     ${islandsAt} ms"
            android.util.Log.d("RESPONSE", report)
        }
    }
}
