package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Order tracking, straight from the bus and on the island:
 *  - an ongoing order with steps and an ETA reaches the bus; ringer, Wi-Fi and silent stay out
 *  - the pill shows the ETA, a tap opens the card, the card carries the steps and actions
 *  - tapping the action fires the notification's own action intent
 *  - tapping the card body fires the notification's content intent
 *  - the gesture bar shows the same order with its progress and opens the same card
 */
@RunWith(AndroidJUnit4::class)
class IslandOrderActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private class BusRecorder : IslandBus.Listener {
        val seen = ArrayList<String>()
        var order: LiveActivity? = null
        override fun onActivity(activity: LiveActivity) {
            seen.add(activity.mode.name)
            if (activity.mode == IslandMode.ORDER) order = activity
        }
        override fun onRemoved(key: String) {}
    }

    private class Recorder : IslandView.Callbacks {
        val events = ArrayList<String>()
        override fun onOpen(activity: LiveActivity) {
            events += "open:${activity.key}"
            runCatching { activity.contentIntent?.send() }
        }
        override fun onExpandRequest() { events += "expand" }
        override fun onCollapseRequest() { events += "collapse" }
        override fun onDismiss(activity: LiveActivity) { events += "dismiss:${activity.key}" }
        override fun onCycle() { events += "cycle" }
        override fun onStackRequest() { events += "stack" }
        override fun onPickStack(activity: LiveActivity) { events += "pick:${activity.key}" }
        override fun onAction(activity: LiveActivity, action: IslandAction) {
            events += "action:${action.label}"
            runCatching { action.intent.send() }
        }
        override fun onMedia(activity: LiveActivity, command: String, positionMs: Long?) {}
    }

    private fun orderInfo(progress: Float = 0.62f) = OrderInfo(
        steps = listOf("Placed", "Preparing", "On the way", "Arriving"),
        currentStep = 2, eta = "8 min", progress = progress,
    )

    private fun order(
        key: String,
        contentIntent: PendingIntent? = null,
        actions: List<IslandAction> = emptyList(),
        progress: Float = 0.62f,
    ) = LiveActivity(
        key = key, packageName = "com.example.delivery", mode = IslandMode.ORDER,
        title = "Paneer wrap order", subtitle = "On the way", appLabel = "Delivery",
        appIcon = null, artwork = null, accent = AppStyle.GREEN,
        contentIntent = contentIntent, actions = actions, progress = progress,
        shortText = "8 min", detail = "On the way", order = orderInfo(progress),
    )

    private fun pending(action: String): PendingIntent = PendingIntent.getBroadcast(
        context, action.hashCode(),
        Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun create(callbacks: IslandView.Callbacks): IslandView {
        var view: IslandView? = null
        instrumentation.runOnMainSync {
            val v = IslandView(context).apply {
                anchorToCutout = false
                this.callbacks = callbacks
                applyFit(IslandFit(scale = 1f, alignCamera = false))
                applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.PILL))
            }
            val dm = context.resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels.coerceAtMost((600 * dm.density).toInt())
            v.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            v.layout(0, 0, w, h)
            view = v
        }
        return view!!
    }

    private fun settle(v: IslandView) {
        instrumentation.runOnMainSync {
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
    }

    private fun draw(v: IslandView) {
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            bmp.recycle()
        }
    }

    /** Settle the springs, then wait out the wall-clock content gate before drawing. */
    private fun settleAndDraw(v: IslandView) {
        settle(v)
        SystemClock.sleep(IslandMotion.CONTENT_IN_DELAY_MS + IslandMotion.CONTENT_IN_MS.toLong() + 60)
        draw(v)
    }

    private fun touch(v: IslandView, downX: Float, downY: Float) {
        val t0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val d = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, downX, downY, 0)
            v.dispatchTouchEvent(d); d.recycle()
            for (i in 1..4) {
                val m = MotionEvent.obtain(t0, t0 + i * 8L, MotionEvent.ACTION_MOVE, downX, downY, 0)
                v.dispatchTouchEvent(m); m.recycle()
            }
            val u = MotionEvent.obtain(t0, t0 + 40L, MotionEvent.ACTION_UP, downX, downY, 0)
            v.dispatchTouchEvent(u); u.recycle()
        }
    }

    private fun bounds(v: IslandView) = RectF().also(v::islandBounds)

    private fun barRectFor(v: IslandView) =
        IslandView::class.java.getDeclaredField("gestureBarRect").apply { isAccessible = true }.get(v) as RectF

    @Test fun orderActivityPassesTheBusWhileNoiseStaysDropped() {
        val rec = BusRecorder()
        instrumentation.runOnMainSync {
            IslandBus.listener = rec
            IslandBus.post(order("o:live"))
            IslandBus.post(LiveActivity(
                key = "o:ringer", packageName = "android", mode = IslandMode.RINGER, title = "Ring",
                subtitle = "", appLabel = "System", appIcon = null, artwork = null, accent = 0,
            ))
            IslandBus.post(LiveActivity(
                key = "o:wifi", packageName = "android", mode = IslandMode.EVENT, title = "Wi-Fi",
                subtitle = "", appLabel = "System", appIcon = null, artwork = null, accent = 0,
                glyph = Glyph.WIFI,
            ))
            IslandBus.post(LiveActivity(
                key = "o:silent", packageName = "android", mode = IslandMode.SILENT, title = "Silent",
                subtitle = "", appLabel = "System", appIcon = null, artwork = null, accent = 0,
            ))
        }
        instrumentation.waitForIdleSync()
        try {
            assertEquals(listOf("ORDER"), rec.seen)
            val o = rec.order!!
            val info = o.order!!
            assertEquals(4, info.steps.size)
            assertEquals("On the way", info.steps[info.currentStep])
            assertEquals("8 min", info.eta)
            assertEquals(0.62f, info.progress, 0.001f)
            assertFalse(IslandQuiet.isNoisy(IslandMode.ORDER))
        } finally {
            instrumentation.runOnMainSync {
                IslandBus.listener = null
                IslandBus.remove("o:live")
            }
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun orderPillOpensCardWithStepsAndTapFiresTheIntents() {
        val received = ArrayList<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) { received += i?.action.orEmpty() }
        }
        val filter = IntentFilter().apply {
            addAction("com.dynamicdroid.app.ORDER_OPEN")
            addAction("com.dynamicdroid.app.ORDER_TRACK")
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val band = IslandView::class.java.getDeclaredMethod("bandHeight").apply { isAccessible = true }.invoke(v) as Float
        val open = pending("com.dynamicdroid.app.ORDER_OPEN")
        val track = pending("com.dynamicdroid.app.ORDER_TRACK")
        val a = order("o:card", open, listOf(IslandAction("Track order", track)))
        try {
            // Compact: the pill carries the ETA.
            instrumentation.runOnMainSync { v.show(a, Presentation.COMPACT) }
            settleAndDraw(v)
            val pill = bounds(v)
            assertTrue("The order pill must be on screen", pill.width() > 40f * density && pill.height() > 8f)
            touch(v, pill.centerX(), pill.centerY())
            SystemClock.sleep(100)
            assertTrue("A tap on the order pill must expand: ${rec.events}", rec.events.contains("expand"))

            // Expanded: the card is taller, with the steps and the action row.
            instrumentation.runOnMainSync { v.show(a, Presentation.EXPANDED) }
            settleAndDraw(v)
            val card = bounds(v)
            assertTrue("The order card must grow below the band: ${card.height() / density} dp",
                card.height() > band + 120f * density)
            // The notification's own action fires its action intent. Tap the button's own hit
            // rect from the last draw, so the check does not depend on the bar's height.
            val actionHit = (IslandView::class.java.getDeclaredField("actionHits")
                .apply { isAccessible = true }.get(v) as List<*>)
                .firstOrNull() as? Pair<*, *>
            assertTrue("The card must publish a hit rect for the action", actionHit != null)
            val hitRect = actionHit!!.first as RectF
            touch(v, hitRect.centerX(), hitRect.centerY())
            SystemClock.sleep(120)
            assertTrue("The action button must fire: ${rec.events}", rec.events.contains("action:Track order"))
            assertTrue("The action PendingIntent must be sent: $received", received.contains("com.dynamicdroid.app.ORDER_TRACK"))
            // A tap on the card body opens the source app through the content intent. The body
            // waits out the double-tap window before it acts, so run that pending tap now (the
            // view is not attached to a window, so a posted runnable would never run here).
            touch(v, card.centerX(), card.top + band + 70f * density)
            instrumentation.runOnMainSync {
                val field = IslandView::class.java.getDeclaredField("pendingTap").apply { isAccessible = true }
                val pending = field.get(v) as? Runnable
                assertTrue("A card body tap must wait for the double-tap window", pending != null)
                pending!!.run()
            }
            SystemClock.sleep(50)
            assertTrue("The card body must open the app: ${rec.events}", rec.events.contains("open:o:card"))
            assertTrue("The content PendingIntent must be sent: $received", received.contains("com.dynamicdroid.app.ORDER_OPEN"))
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    @Test fun gestureBarShowsTheOrderTrackAndOpensTheSameCard() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val a = order("o:bar", actions = listOf(IslandAction("Open", pending("com.dynamicdroid.app.ORDER_OPEN"))))
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(a, Presentation.COMPACT)
        }
        settleAndDraw(v)
        assertEquals("The bar shows the order's track fill", 0.62f, v.gestureBarFractionForTest(a) ?: -1f, 0.001f)
        val bar = barRectFor(v)
        assertTrue("The bar must be visible with an order", bar.width() > 80f * density)
        touch(v, bar.centerX(), bar.centerY())
        // A single tap waits out the double-tap window before it opens the card.
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertTrue("A tap on the bar must open the card: ${rec.events}", rec.events.contains("expand"))
        instrumentation.runOnMainSync { v.show(a, Presentation.EXPANDED) }
        settleAndDraw(v)
        val card = bounds(v)
        assertTrue("The open order card must be tall with steps: ${card.height() / density} dp",
            card.height() > 160f * density)
    }
}
