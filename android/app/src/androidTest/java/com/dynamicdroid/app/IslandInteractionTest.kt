package com.dynamicdroid.app

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Insets
import android.graphics.Color
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Gestures and controls on the polished island, straight on [IslandView]:
 *  - tap the pill opens the card
 *  - tap the expanded header collapses it
 *  - swipe up on the card dismisses the current activity
 *  - the +N bubble opens the stack list, and a row picks that activity
 *  - music and timer controls are at least 48 dp and fire their callbacks
 *  - an activity ending mid-expand or mid-swap still settles to idle
 */
@RunWith(AndroidJUnit4::class)
class IslandInteractionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private class Recorder : IslandView.Callbacks {
        val events = ArrayList<String>()
        override fun onOpen(activity: LiveActivity) { events += "open:${activity.key}" }
        override fun onExpandRequest() { events += "expand" }
        override fun onCollapseRequest() { events += "collapse" }
        override fun onDismiss(activity: LiveActivity) { events += "dismiss:${activity.key}" }
        override fun onCycle() { events += "cycle" }
        override fun onStackRequest() { events += "stack" }
        override fun onPickStack(activity: LiveActivity) { events += "pick:${activity.key}" }
        override fun onAction(activity: LiveActivity, action: IslandAction) { events += "action:${action.label}" }
        override fun onMedia(activity: LiveActivity, command: String, positionMs: Long?) { events += "media:$command" }
    }

    private fun live(key: String, mode: IslandMode, title: String, actions: List<IslandAction> = emptyList(), duration: Long = 0L) =
        LiveActivity(key, "test.$key", mode, title, "Sub", "Test", null, null, Color.WHITE,
            actions = actions, isPlaying = true, durationMs = duration, positionMs = 1_000L,
            chronometerCountDown = mode == IslandMode.TIMER,
            clockBaseElapsed = if (mode == IslandMode.TIMER) SystemClock.elapsedRealtime() + 180_000L else null)

    private fun pending() = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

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

    private fun touch(v: IslandView, downX: Float, downY: Float, upX: Float = downX, upY: Float = downY) {
        val t0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val d = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, downX, downY, 0)
            v.dispatchTouchEvent(d); d.recycle()
            for (i in 1..4) {
                val m = MotionEvent.obtain(t0, t0 + i * 8L, MotionEvent.ACTION_MOVE, downX + (upX - downX) * i / 4f, downY + (upY - downY) * i / 4f, 0)
                v.dispatchTouchEvent(m); m.recycle()
            }
            val u = MotionEvent.obtain(t0, t0 + 40L, MotionEvent.ACTION_UP, upX, upY, 0)
            v.dispatchTouchEvent(u); u.recycle()
        }
    }

    private fun bounds(v: IslandView) = RectF().also(v::islandBounds)

    private fun barRectFor(v: IslandView) =
        IslandView::class.java.getDeclaredField("gestureBarRect").apply { isAccessible = true }.get(v) as RectF

    /**
     * Regression: the bar's window used to take every touch in its frame, including the empty
     * padding over the keyboard's bottom rows, so keys there stopped working. Compact, only the
     * bar's own small box takes touches; the open card keeps its whole window.
     */
    @Test fun compactBarTakesTouchesOnlyOnTheBarNotOverTheKeyboard() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music, Presentation.COMPACT)
        }
        settle(v); draw(v)
        val region = Region()
        instrumentation.runOnMainSync { assertTrue("The bar publishes a touchable region", v.fillTouchableRegionForTest(region)) }
        val bar = barRectFor(v)
        val hit = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertTrue("The bar must take taps", region.contains(bar.centerX().toInt(), bar.centerY().toInt()))
        assertTrue("The tap box must stay small: ${hit.height() / density} dp", hit.height() <= 45f * density)
        assertTrue("The tap box must hold the bar", hit.contains(bar.centerX(), bar.centerY()))
        assertFalse("The space above the bar must pass through",
            region.contains(v.width / 2, v.height - (50f * density).toInt()))
        assertFalse("The space beside the bar must pass through",
            region.contains((v.width * 0.1f).toInt(), bar.centerY().toInt()))
        // The small box must not break the bar's own gestures.
        touch(v, bar.centerX(), bar.centerY(), bar.centerX(), bar.centerY() - 60f * density)
        assertTrue("Swipe up on the bar still expands: ${rec.events}", rec.events.contains("expand"))
        // An open card fills the window: no restriction is needed then.
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        val full = Region()
        instrumentation.runOnMainSync {
            assertFalse("An open card keeps the whole window touchable", v.fillTouchableRegionForTest(full))
        }
    }

    /**
     * The bar was hard to hit: the tap box was 26 dp tall, so a normal thumb missed it. It is now
     * a thumb-sized box around the bar, and a slightly high tap still lands.
     */
    @Test fun compactBarForgivesASlightlyMissedTap() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music, Presentation.COMPACT)
        }
        settle(v); draw(v)
        val bar = barRectFor(v)
        val hit = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertTrue("The tap box must hold the bar", hit.contains(bar.centerX(), bar.centerY()))
        assertTrue("The tap box must reach above the bar", hit.top <= bar.top - 8f * density)
        val region = Region()
        instrumentation.runOnMainSync { v.fillTouchableRegionForTest(region) }
        assertTrue("A tap just above the bar must land",
            region.contains(bar.centerX().toInt(), (bar.top - 6f * density).toInt()))
        assertFalse("A tap well above the bar must pass through",
            region.contains(bar.centerX().toInt(), (bar.top - 40f * density).toInt()))
        touch(v, bar.centerX(), bar.top - 6f * density)
        // A single tap waits out the double-tap window, then opens the card.
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertTrue("The high tap must open the card: ${rec.events}", rec.events.contains("expand"))
    }

    /**
     * Real phones kept the bar on the lock screen: it only faded for a keyguard the service had
     * already seen, and screen-off skipped the fade for the bottom style. Locking or turning the
     * screen off now drops every pixel at once, and unlocking brings the bar back.
     */
    @Test fun gestureBarHidesOnTheLockScreenAndReturnsOnUnlock() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music, Presentation.COMPACT)
        }
        settle(v); draw(v)
        val fade = IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }.get(v) as Spring
        assertTrue("The bar is visible before locking", fade.value > 0.99f)

        instrumentation.runOnMainSync { v.setScreenHidden(true) }
        val conceal = IslandView::class.java.getDeclaredField("concealS").apply { isAccessible = true }.get(v) as Spring
        assertEquals("The lock screen hides the island at once", 0f, conceal.value, 0.001f)
        assertEquals("The bar fades out at once", 0f, fade.value, 0.001f)
        var painted = 0
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            for (y in 0 until bmp.height) for (x in 0 until bmp.width step 2) {
                if (bmp.getPixel(x, y) ushr 24 > 8) painted++
            }
            bmp.recycle()
        }
        assertEquals("Nothing may be drawn over the lock screen", 0, painted)
        val region = Region()
        instrumentation.runOnMainSync { v.fillTouchableRegionForTest(region) }
        assertTrue("The locked bar must take no touches", region.isEmpty)

        // Unlocked and on: the bar comes back with the same activity.
        instrumentation.runOnMainSync { v.setScreenHidden(false); v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        assertTrue("The bar returns after unlock: ${fade.value}", fade.value > 0.99f)
        assertEquals("The same activity is still on the bar", music.key, v.activity?.key)
        var back = 0
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            for (y in 0 until bmp.height) for (x in 0 until bmp.width step 2) {
                if (bmp.getPixel(x, y) ushr 24 > 8) back++
            }
            bmp.recycle()
        }
        assertTrue("The bar paints again after unlock", back > 0)
    }

    @Test fun tapPillExpandsThenHeaderTapCollapses() {
        val rec = Recorder()
        val v = create(rec)
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        val b = bounds(v)
        touch(v, b.centerX(), b.centerY())
        SystemClock.sleep(400)
        assertTrue("Tap on the pill should expand it: ${rec.events}", rec.events.contains("expand"))
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        settle(v)
        draw(v)
        val band = IslandView::class.java.getDeclaredMethod("bandHeight").apply { isAccessible = true }.invoke(v) as Float
        // Header row sits below the status band, never over it.
        val eb = bounds(v)
        assertTrue("Expanded card must grow below the band", eb.height() > band + 100f)
        touch(v, eb.centerX(), band + 30f * context.resources.displayMetrics.density)
        SystemClock.sleep(100)
        assertTrue("Header tap should collapse: ${rec.events}", rec.events.contains("collapse"))
    }

    @Test fun swipeUpOnCardDismissesCurrentActivity() {
        val rec = Recorder()
        val v = create(rec)
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", pending()), IslandAction("Stop", pending())))
        instrumentation.runOnMainSync { v.show(timer, Presentation.EXPANDED) }
        settle(v)
        draw(v)
        val b = bounds(v)
        val density = context.resources.displayMetrics.density
        touch(v, b.centerX(), b.top + 70f * density, b.centerX(), b.top + 10f * density)
        SystemClock.sleep(100)
        assertTrue("Swipe up should dismiss the current activity: ${rec.events}", rec.events.contains("dismiss:t"))
    }

    @Test fun plusNBubbleOpensStackListAndRowPicksActivity() {
        val rec = Recorder()
        val v = create(rec)
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", pending())))
        val download = live("d", IslandMode.DOWNLOAD, "File")
        instrumentation.runOnMainSync { v.setStack(2); v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        val stackRect = IslandView::class.java.getDeclaredField("stackRect").apply { isAccessible = true }.get(v) as RectF
        touch(v, stackRect.centerX(), stackRect.centerY())
        SystemClock.sleep(400)
        assertTrue("+N bubble should open the stack list: ${rec.events}", rec.events.contains("stack"))

        instrumentation.runOnMainSync { v.setStackList(listOf(music, timer, download)) }
        settle(v)
        draw(v)
        @Suppress("UNCHECKED_CAST")
        val hits = IslandView::class.java.getDeclaredField("stackHits").apply { isAccessible = true }.get(v) as List<Pair<RectF, LiveActivity>>
        assertEquals("Stack list should show one row per activity", 3, hits.size)
        val second = hits[1].first
        touch(v, second.centerX(), second.centerY())
        SystemClock.sleep(100)
        assertTrue("Row tap should pick that activity: ${rec.events}", rec.events.contains("pick:t"))
    }

    @Test fun musicAndTimerControlsAreBigEnoughAndFire() {
        val rec = Recorder()
        val v = create(rec)
        val launcher = pending()
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", launcher), IslandAction("Stop", launcher)))
        instrumentation.runOnMainSync { v.show(timer, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(300); draw(v)
        @Suppress("UNCHECKED_CAST")
        val actions = IslandView::class.java.getDeclaredField("actionHits").apply { isAccessible = true }.get(v) as List<Pair<RectF, IslandAction>>
        val density = context.resources.displayMetrics.density
        assertTrue("Timer actions missing", actions.size == 2)
        actions.forEach { assertTrue("Action hit must be at least 48 dp tall: ${it.first.height() / density}", it.first.height() >= 48f * density - 1f) }
        val first = actions[0].first
        touch(v, first.centerX(), first.centerY())
        SystemClock.sleep(100)
        assertTrue("Timer pause should fire: ${rec.events}", rec.events.contains("action:Pause"))

        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(400); draw(v)
        @Suppress("UNCHECKED_CAST")
        val media = IslandView::class.java.getDeclaredField("mediaHits").apply { isAccessible = true }.get(v) as List<Pair<RectF, String>>
        assertTrue("Music should expose previous, play/pause and next", media.size == 3)
        media.forEach { assertTrue("Transport hit must be at least 48 dp", it.first.width() >= 48f * density - 1f && it.first.height() >= 48f * density - 1f) }
        val toggle = media.first { it.second == IslandBus.MEDIA_TOGGLE }.first
        touch(v, toggle.centerX(), toggle.centerY())
        SystemClock.sleep(100)
        assertTrue("Play/pause should fire: ${rec.events}", rec.events.contains("media:${IslandBus.MEDIA_TOGGLE}"))
    }

    @Test fun cameraRingShowsAroundCutoutAndFallsBackToPill() {
        val rec = Recorder()
        val v = create(rec)
        instrumentation.runOnMainSync { v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.CAMERA_RING)) }
        val density = context.resources.displayMetrics.density
        val cx = context.resources.displayMetrics.widthPixels / 2f
        val holeR = 14f * density
        val cy = 26f * density
        instrumentation.runOnMainSync { v.setCutoutForTest(cx - holeR, cy - holeR, cx + holeR, cy + holeR) }
        assertTrue("Ring mode must be active with a cutout", v.ringModeActive())

        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        val ring = bounds(v)
        assertTrue("Ring must be smaller than the pill: ${ring.height() / density} dp", ring.height() < 60f * density)
        assertEquals("Ring is centred on the cutout", cx, ring.centerX(), 1f)
        assertEquals("Ring is centred on the cutout vertically", cy, ring.centerY(), 1f)
        touch(v, cx, cy)
        SystemClock.sleep(50)
        assertTrue("Tap on the ring should expand: ${rec.events}", rec.events.contains("expand"))

        instrumentation.runOnMainSync { v.setStack(2); v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        val notch = IslandView::class.java.getDeclaredField("ringNotchHit").apply { isAccessible = true }.get(v) as RectF
        assertTrue("Ring notch must offer a 48 dp hit area", notch.width() >= 48f * density - 1f && notch.height() >= 48f * density - 1f)
        touch(v, notch.centerX(), notch.centerY())
        SystemClock.sleep(50)
        assertTrue("Ring notch should open the stack list: ${rec.events}", rec.events.contains("stack"))

        instrumentation.runOnMainSync { v.setStack(0); v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        touch(v, cx, cy, cx, cy - 40f * density)
        SystemClock.sleep(50)
        assertTrue("Swipe up on the ring should dismiss: ${rec.events}", rec.events.contains("dismiss:m"))

        // No cutout: the compact look is the pill again.
        instrumentation.runOnMainSync { v.clearCutoutForTest(); v.show(music, Presentation.COMPACT) }
        settle(v)
        draw(v)
        assertFalse("No cutout must fall back to the pill", v.ringModeActive())
        val band = IslandView::class.java.getDeclaredMethod("bandHeight").apply { isAccessible = true }.invoke(v) as Float
        assertEquals("Fallback pill height is the status row", band, bounds(v).height(), 0.5f)
    }

    @Test fun pillAndEveryExpandedCardUseTheCapsuleRadius() {
        val v = create(Recorder())
        val band = IslandView::class.java.getDeclaredMethod("bandHeight").apply { isAccessible = true }.invoke(v) as Float
        val capsule = band / 2f
        val modes = listOf(
            IslandMode.MUSIC, IslandMode.TIMER, IslandMode.CALL, IslandMode.DOWNLOAD, IslandMode.CHARGING,
            IslandMode.MESSAGE, IslandMode.RECORDING, IslandMode.HOTSPOT, IslandMode.NAVIGATION,
        )
        for (mode in modes) {
            val a = live("shape-$mode", mode, "Test", duration = 240_000L)
            instrumentation.runOnMainSync { v.show(a, Presentation.COMPACT) }
            settle(v)
            val compact = bounds(v)
            assertEquals("Pill height must match the status row ($mode)", band, compact.height(), 0.5f)
            assertEquals("Pill radius must be the capsule radius ($mode)", capsule, compact.height() / 2f, 0.5f)
            instrumentation.runOnMainSync { v.show(a, Presentation.EXPANDED) }
            settle(v)
            draw(v)
            val radiusS = IslandView::class.java.getDeclaredField("radiusS").apply { isAccessible = true }.get(v)
            val radius = radiusS.javaClass.getMethod("getValue").invoke(radiusS) as Float
            val pressS = IslandView::class.java.getDeclaredField("pressS").apply { isAccessible = true }.get(v)
            val press = pressS.javaClass.getMethod("getValue").invoke(pressS) as Float
            assertEquals("Expanded radius must be the capsule radius ($mode)", capsule, radius * press, 0.75f)
            val expanded = bounds(v)
            assertTrue("Expanded card must grow below the band ($mode)", expanded.height() > band + 80f)
        }
    }

    @Test fun gestureBarShowsBarHandleCardAndControls() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val inset = 24f * density

        // Button navigation: the style falls back to the pill.
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.clearGestureBarForTest()
        }
        assertFalse("Button navigation must fall back to the pill", v.gestureBarActive())

        // Gesture navigation with a measured bottom inset: the style is active.
        instrumentation.runOnMainSync { v.setGestureBarForTest(inset) }
        assertTrue("Gesture bar style active after measurement", v.gestureBarActive())

        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val handle = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        val bar = IslandView::class.java.getDeclaredField("gestureBarRect").apply { isAccessible = true }.get(v) as RectF
        assertTrue("The bar must offer a tap box", handle.width() >= bar.width() - 1f && handle.height() >= 24f * density)
        assertTrue("The tap box must stay small: ${handle.height() / density} dp", handle.height() <= 45f * density)
        assertTrue("The tap box must hold the bar", handle.contains(bar.centerX(), bar.centerY()))
        assertFalse("Nothing may float above the bar", handle.top < bar.top - bar.height())
        assertTrue("Bar must sit at the bottom inset", bar.bottom > v.height - inset - 1f && bar.bottom <= v.height)
        val frac = v.gestureBarFractionForTest(music)
        assertNotNull("Music shows progress on the bar", frac)
        assertTrue("Music progress must follow position", frac!! > 0f && frac < 0.01f)
        val call = live("c", IslandMode.CALL, "Mom")
        assertNull("Calls use the steady pulse, not progress", v.gestureBarFractionForTest(call))

        // Tap the handle: the compact card opens after the double-tap window.
        touch(v, handle.centerX(), handle.centerY())
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertTrue("Handle tap should expand: ${rec.events}", rec.events.contains("expand"))

        rec.events.clear()
        touch(v, handle.centerX(), handle.centerY(), handle.centerX(), handle.centerY() - 60f * density)
        assertTrue("Swipe up on handle expands: ${rec.events}", rec.events.contains("expand"))
        assertFalse("Swipe up must not dismiss", rec.events.any { it.startsWith("dismiss:") })

        // Card: about 320 dp wide, above the handle, with 48 dp transport controls.
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(300); draw(v)
        val card = IslandView::class.java.getDeclaredField("gestureCardRect").apply { isAccessible = true }.get(v) as RectF
        val handleRect = barRectFor(v)
        // The card is wide now (Kavin: the old one felt thin), and still keeps a margin from
        // both screen edges instead of becoming a full-width band.
        assertTrue("Compact card must be wide: ${card.width() / density}", card.width() in (340f * density)..(373f * density))
        assertTrue("Card must keep a margin at each side", card.left >= 8f * density - 1f && card.right <= v.width - 8f * density + 1f)
        assertTrue("Card must sit above the handle", card.bottom <= handleRect.top + 1f)
        assertTrue("Card must have content height", card.height() > 100f * density)
        @Suppress("UNCHECKED_CAST")
        val media = IslandView::class.java.getDeclaredField("mediaHits").apply { isAccessible = true }.get(v) as List<Pair<RectF, String>>
        assertEquals("Music card should show previous, play/pause and next", 3, media.size)
        media.forEach { assertTrue("Transport hit must be at least 48 dp", it.first.width() >= 48f * density - 1f && it.first.height() >= 48f * density - 1f) }
        val toggle = media.first { it.second == IslandBus.MEDIA_TOGGLE }.first
        touch(v, toggle.centerX(), toggle.centerY())
        SystemClock.sleep(100)
        assertTrue("Play/pause should fire: ${rec.events}", rec.events.contains("media:${IslandBus.MEDIA_TOGGLE}"))

        // Timer card: same controls as the expanded card.
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", pending()), IslandAction("Stop", pending())))
        instrumentation.runOnMainSync { v.show(timer, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(300); draw(v)
        @Suppress("UNCHECKED_CAST")
        val actions = IslandView::class.java.getDeclaredField("actionHits").apply { isAccessible = true }.get(v) as List<Pair<RectF, IslandAction>>
        assertEquals("Timer card should show its actions", 2, actions.size)
        actions.forEach { assertTrue("Action hit must be at least 48 dp tall", it.first.height() >= 48f * density - 1f) }
        touch(v, actions[0].first.centerX(), actions[0].first.centerY())
        SystemClock.sleep(100)
        assertTrue("Timer pause should fire: ${rec.events}", rec.events.contains("action:Pause"))

        // Swipe down on the card collapses it.
        val card2 = IslandView::class.java.getDeclaredField("gestureCardRect").apply { isAccessible = true }.get(v) as RectF
        touch(v, card2.centerX(), card2.top + 50f * density, card2.centerX(), card2.top + 130f * density)
        SystemClock.sleep(100)
        assertTrue("Swipe down on card should collapse: ${rec.events}", rec.events.contains("collapse"))

        // Scrolling up on the card must never dismiss the activity.
        instrumentation.runOnMainSync { v.show(timer, Presentation.EXPANDED) }
        settle(v); draw(v)
        val card3 = IslandView::class.java.getDeclaredField("gestureCardRect").apply { isAccessible = true }.get(v) as RectF
        touch(v, card3.centerX(), card3.top + 70f * density, card3.centerX(), card3.top + 10f * density)
        SystemClock.sleep(100)
        assertFalse("Swipe up on card must not dismiss: ${rec.events}", rec.events.contains("dismiss:t"))
        assertEquals("Activity remains available", timer.key, v.activity?.key)

        // Stack: two quick taps on the bar open the stack list, and nothing floats above the bar.
        instrumentation.runOnMainSync { v.setStack(2); v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val stackBar = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertFalse("The bar must still take touches with a stack", stackBar.isEmpty)
        rec.events.clear()
        val firstAt = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            for (i in 0..1) {
                val t = firstAt + i * 100L
                val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, stackBar.centerX(), stackBar.centerY(), 0)
                v.dispatchTouchEvent(d); d.recycle()
                val up = MotionEvent.obtain(t, t + 30L, MotionEvent.ACTION_UP, stackBar.centerX(), stackBar.centerY(), 0)
                v.dispatchTouchEvent(up); up.recycle()
            }
        }
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertTrue("A double tap on the bar opens the stack list: ${rec.events}", rec.events.contains("stack"))
        assertFalse("A double tap must not also open the card: ${rec.events}", rec.events.contains("expand"))

        rec.events.clear()
        touch(v, handle.centerX(), handle.centerY(), handle.centerX() + 60f * density, handle.centerY())
        assertTrue("Sideways swipe cycles: ${rec.events}", rec.events.contains("cycle"))
        assertFalse("Sideways swipe must not dismiss", rec.events.any { it.startsWith("dismiss:") })

        // Wake must not hide an existing bottom bar or move it to the camera.
        settle(v); draw(v)
        val fade = IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }.get(v) as Spring
        val beforeWake = fade.value
        instrumentation.runOnMainSync {
            v.hideForIntro(); v.playIntro()
            IslandView::class.java.getDeclaredMethod("widenIntro").apply { isAccessible = true }.invoke(v)
        }
        assertEquals("Wake preserves bar visibility", beforeWake, fade.value, 0.001f)
        val introS = IslandView::class.java.getDeclaredField("introS").apply { isAccessible = true }.get(v) as Spring
        assertEquals("Gesture bar skips the wake intro", 1f, introS.value, 0.001f)

        // A hold on the handle shows nothing at all.
        rec.events.clear()
        val t0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val d = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(d); d.recycle()
        }
        SystemClock.sleep(500)
        instrumentation.runOnMainSync {
            val up = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(up); up.recycle()
        }
        assertTrue("A hold on the handle must show nothing: ${rec.events}", rec.events.isEmpty())
    }

    /**
     * Kavin: a long press on the bar opened the phone's Assistant instead of our stack, so dual
     * activity switching moved to a double tap. A hold on the bar is now swallowed whole by the
     * view: no stack, no card, the activity stays live. A double tap opens only the stack list,
     * a single tap opens only the card, and the +N count on the bar opens the stack in one tap.
     */
    @Test fun barHoldShowsNothingAndDoubleTapOpensOnlyTheStackList() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.setStack(2)
            v.show(music, Presentation.COMPACT)
        }
        settle(v); draw(v)
        val handle = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertFalse("The bar must take touches with a stack", handle.isEmpty)

        // 1. A press and hold: the view consumes the whole stream and shows nothing.
        rec.events.clear()
        val pressAt = SystemClock.uptimeMillis()
        var downConsumed = false
        var movesConsumed = true
        var upConsumed = false
        instrumentation.runOnMainSync {
            val d = MotionEvent.obtain(pressAt, pressAt, MotionEvent.ACTION_DOWN, handle.centerX(), handle.centerY(), 0)
            downConsumed = v.dispatchTouchEvent(d); d.recycle()
            for (i in 1..5) {
                val m = MotionEvent.obtain(pressAt, pressAt + i * 80L, MotionEvent.ACTION_MOVE, handle.centerX(), handle.centerY(), 0)
                movesConsumed = movesConsumed && v.dispatchTouchEvent(m); m.recycle()
            }
        }
        SystemClock.sleep(500)
        instrumentation.runOnMainSync {
            val u = MotionEvent.obtain(pressAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, handle.centerX(), handle.centerY(), 0)
            upConsumed = v.dispatchTouchEvent(u); u.recycle()
        }
        assertTrue("The bar must take the hold's touch-down", downConsumed)
        assertTrue("The bar must keep every move of the hold", movesConsumed)
        assertTrue("The bar must take the hold's touch-up", upConsumed)
        assertTrue("A hold on the bar must show nothing: ${rec.events}", rec.events.isEmpty())
        assertEquals("The activity must stay live after a hold", music.key, v.activity?.key)
        assertEquals("The bar must stay compact after a hold", Presentation.COMPACT, v.presentation)
        assertTrue("The debug build must count the consumed hold", v.holdsConsumed >= 1)

        // 2. One tap: the card opens after the double-tap window, and never the stack.
        rec.events.clear()
        touch(v, handle.centerX(), handle.centerY())
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertEquals("A single tap opens only the card: ${rec.events}", listOf("expand"), rec.events)

        // 3. Two quick taps: the stack list opens at once, and never the card.
        rec.events.clear()
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val firstAt = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            for (i in 0..1) {
                val t = firstAt + i * 110L
                val d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, handle.centerX(), handle.centerY(), 0)
                v.dispatchTouchEvent(d); d.recycle()
                val u = MotionEvent.obtain(t, t + 30L, MotionEvent.ACTION_UP, handle.centerX(), handle.centerY(), 0)
                v.dispatchTouchEvent(u); u.recycle()
            }
        }
        SystemClock.sleep(IslandBarTap.DOUBLE_TAP_WINDOW_MS + 120)
        instrumentation.waitForIdleSync()
        assertEquals("A double tap opens only the stack list: ${rec.events}", listOf("stack"), rec.events)

        // 4. The +N count on the bar's right end opens the stack list with one tap, at once.
        rec.events.clear()
        draw(v)
        val stackHit = IslandView::class.java.getDeclaredField("barStackHit").apply { isAccessible = true }.get(v) as RectF
        assertFalse("The bar must publish a +N touch box when a stack waits", stackHit.isEmpty)
        assertTrue("The +N touch box must be a thumb target: ${stackHit.width() / density} x ${stackHit.height() / density} dp",
            stackHit.width() >= 44f * density - 1f && stackHit.height() >= 44f * density - 1f)
        touch(v, stackHit.centerX(), stackHit.centerY())
        SystemClock.sleep(80)
        assertEquals("One tap on +N opens the stack list at once: ${rec.events}", listOf("stack"), rec.events)
    }

    @Test fun gestureBarZeroInsetStaysActiveAndFitsItsWindow() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            // Gesture navigation with the gesture hint off: the measured inset is 0.
            v.setGestureBarForTest(0f)
        }
        assertTrue("Gesture nav with a zero inset must still show the bar", v.gestureBarActive())

        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val bar = IslandView::class.java.getDeclaredField("gestureBarRect").apply { isAccessible = true }.get(v) as RectF
        val handle = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertTrue("Bar must have a visible height at density $density: ${bar.height()}", bar.height() >= 2f)
        assertTrue("Bar width must stay in the spec range: ${bar.width() / density} dp",
            bar.width() >= IslandGestureBar.BAR_WIDTH_MIN_DP * density - 0.5f &&
                bar.width() <= IslandGestureBar.BAR_WIDTH_MAX_DP * density + 0.5f)
        assertTrue("Bar must sit at the bottom edge of the view", bar.bottom > v.height - 10f * density && bar.bottom <= v.height)
        assertTrue("The tap box must hold the bar", handle.contains(bar.centerX(), bar.centerY()))
        assertTrue("Bar must draw above the bottom edge, not off-screen", bar.top > 0f && bar.left > 0f && bar.right < v.width)

        // The real window size for this state holds the bar and the open card.
        val (compactW, compactH) = v.windowSizeFor(music, Presentation.COMPACT)
        assertTrue("Compact window must be at least the bar width", compactW >= bar.width())
        val needBar = (IslandGestureBar.BOTTOM_GAP_DP + IslandGestureBar.BAR_HEIGHT_DP +
            IslandGestureBar.CARD_GAP_DP) * density
        assertTrue("Compact window must cover the bar", compactH >= needBar)
        val (expandedW, expandedH) = v.windowSizeFor(music, Presentation.EXPANDED)
        instrumentation.runOnMainSync { v.show(music, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(300); draw(v)
        val card = IslandView::class.java.getDeclaredField("gestureCardRect").apply { isAccessible = true }.get(v) as RectF
        assertTrue("Expanded window must hold the card and the bar", expandedH >= card.height() + bar.height())
        assertTrue("Expanded window must hold the card width", expandedW >= card.width())
        assertTrue("Expanded window must be taller than the compact one", expandedH > compactH)
    }

    @Test fun gestureBarFallsBackToVisiblePillOnButtonNav() {
        val rec = Recorder()
        val v = create(rec)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            // Three-button navigation: gesture bar style is off.
            v.clearGestureBarForTest()
        }
        assertFalse("Button navigation must fall back to the pill", v.gestureBarActive())
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val b = bounds(v)
        assertFalse("Fallback pill must have bounds", b.isEmpty)
        assertTrue("Fallback pill must sit at the top, not stay at the bottom", b.top < 40f * context.resources.displayMetrics.density)
        var visible = 0
        instrumentation.runOnMainSync {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(bmp))
            for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
                if (android.graphics.Color.alpha(bmp.getPixel(x, y)) > 8) visible++
            }
            bmp.recycle()
        }
        assertTrue("Fallback pill must draw visible pixels", visible > 100)
    }

    @Test fun gestureBarActivityEndingMidOpenSettlesToIdle() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
        }
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.setStack(2)
            v.show(music, Presentation.COMPACT); repeat(12) { v.advanceForTest(1f / 60f) }
            v.show(music, Presentation.EXPANDED); repeat(4) { v.advanceForTest(1f / 60f) }
            v.show(null, Presentation.IDLE)
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
        settle(v); draw(v)
        assertEquals("Ending mid-open must land in idle", Presentation.IDLE, v.presentation)
        assertNull(v.activity)
        assertEquals(0, v.stackCount)
    }

    @Test fun gestureBarActivityArrivingDuringIntroShowsBarAndHandle() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
        }
        val timer = live("t", IslandMode.TIMER, "Tea", duration = 0L)
        instrumentation.runOnMainSync {
            // Intro is holding the shape hidden; a live activity arrives mid-intro.
            v.playIntro()
            v.show(timer, Presentation.COMPACT)
            val widen = IslandView::class.java.getDeclaredMethod("widenIntro").apply { isAccessible = true }
            widen.invoke(v)
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
        settle(v)
        val barFade = IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }.get(v)
        val fade = barFade.javaClass.getMethod("getValue").invoke(barFade) as Float
        assertTrue("Bar handle must be visible after an intro-arrival: fade=$fade", fade > 0.99f)
        draw(v)
    }

    @Test fun gestureBarInsetsAndResizePreserveActivityAndBottomAnchor() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music, Presentation.EXPANDED)
        }
        settle(v); draw(v)
        val card = IslandView::class.java.getDeclaredField("gestureCardRect").apply { isAccessible = true }.get(v) as RectF
        val gap = v.height - card.bottom
        val height = card.height()
        val fade = IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }.get(v) as Spring
        val before = fade.value
        instrumentation.runOnMainSync {
            if (Build.VERSION.SDK_INT >= 30) {
                for (bottom in listOf(0, (48 * density).toInt(), 0, (24 * density).toInt())) {
                    v.onApplyWindowInsets(WindowInsets.Builder()
                        .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, bottom)).build())
                }
            }
            v.layout(0, 0, v.width, v.height + (50 * density).toInt())
        }
        draw(v)
        assertEquals("Resize keeps distance from bottom", gap, v.height - card.bottom, 0.01f)
        assertEquals("Relayout does not snap shape springs", height, card.height(), 0.01f)
        assertEquals("Inset changes do not restart fade", before, fade.value, 0.001f)
        assertEquals("Nav inset changes keep the detected style", true,
            IslandView::class.java.getDeclaredField("gestureNavDetected").apply { isAccessible = true }.get(v) as Boolean?)
        assertEquals(music.key, v.activity?.key)
        assertEquals(Presentation.EXPANDED, v.presentation)
        assertFalse(rec.events.any { it.startsWith("dismiss:") })
    }

    @Test fun gestureBarTouchDownSnapsPressInSameFrame() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
        }
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync { v.show(music, Presentation.COMPACT) }
        settle(v); draw(v)
        val handle = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertFalse("The bar must have a tap box", handle.isEmpty)
        var pressAfterDown = 1f
        val t0 = SystemClock.uptimeMillis()
        instrumentation.runOnMainSync {
            val d = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(d); d.recycle()
            val pressS = IslandView::class.java.getDeclaredField("pressS").apply { isAccessible = true }.get(v)
            pressAfterDown = pressS.javaClass.getMethod("getValue").invoke(pressS) as Float
            val up = MotionEvent.obtain(t0, t0 + 30L, MotionEvent.ACTION_UP, handle.centerX(), handle.centerY(), 0)
            v.dispatchTouchEvent(up); up.recycle()
        }
        assertTrue("Press feedback must show in the touch-down frame: $pressAfterDown",
            pressAfterDown <= 0.94f + 0.0001f && pressAfterDown >= 0.9f)
    }

    @Test fun activityEndingMidExpandAndMidSwapSettlesToIdle() {
        val rec = Recorder()
        val v = create(rec)
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", pending())))
        // Ending mid-expand: only a few spring frames, then nothing is live.
        instrumentation.runOnMainSync {
            v.show(music, Presentation.COMPACT); repeat(20) { v.advanceForTest(1f / 60f) }
            v.show(music, Presentation.EXPANDED); repeat(3) { v.advanceForTest(1f / 60f) }
            v.show(null, Presentation.IDLE)
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
        settle(v)
        assertEquals("Ending mid-expand must land in idle", Presentation.IDLE, v.presentation)
        assertNull(v.activity)
        // Ending mid-swap: the new activity arrives, then ends while the content cross-fades.
        instrumentation.runOnMainSync {
            v.setStack(1)
            v.show(music, Presentation.COMPACT); repeat(240) { if (!v.settledForTest) v.advanceForTest(1f / 60f) else return@runOnMainSync }
        }
        settle(v)
        instrumentation.runOnMainSync {
            v.show(timer, Presentation.COMPACT)
            v.show(null, Presentation.IDLE)
            var frames = 0
            while (!v.settledForTest && frames++ < 300) v.advanceForTest(1f / 60f)
        }
        settle(v)
        assertEquals("Ending mid-swap must land in idle", Presentation.IDLE, v.presentation)
        assertNull(v.activity)
        instrumentation.runOnMainSync { v.setStackList(null); assertEquals(0, v.stackCount) }
    }

    private fun cover(primary: Int, accent: Int): Bitmap {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb(22, 18, 40))
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.color = primary
        c.drawRect(0f, 0f, 96f, 66f, p)
        p.color = accent
        c.drawCircle(68f, 30f, 25f, p)
        p.color = Color.rgb(70, 210, 220)
        c.drawRect(0f, 80f, 96f, 96f, p)
        return b
    }

    @Test fun musicArtworkColoursBarHandleRingAndCrossfadesOnTrackChange() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val art1 = cover(Color.rgb(238, 72, 128), Color.rgb(255, 172, 64))
        val art2 = cover(Color.rgb(40, 112, 238), Color.rgb(80, 218, 172))
        val style1 = ArtworkStyle.of(art1)!!
        val style2 = ArtworkStyle.of(art2)!!
        assertSame("Artwork colours must be cached per bitmap", style1, ArtworkStyle.of(art1))
        assertEquals("Wash thumb is built once", 12, style1.wash.width)
        val music1 = live("m", IslandMode.MUSIC, "Track One", duration = 240_000L).copy(artwork = art1)
        val music2 = live("m", IslandMode.MUSIC, "Track Two", duration = 180_000L).copy(artwork = art2)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music1, Presentation.COMPACT)
        }
        settle(v); draw(v)
        assertEquals("Album art colour drives the live bar", style1.primary, v.activeTintForTest())
        val barHit = IslandView::class.java.getDeclaredField("gestureBarHit").apply { isAccessible = true }.get(v) as RectF
        assertFalse("The bar must keep its own small tap box", barHit.isEmpty)
        assertTrue("The tap box must stay small", barHit.height() <= 45f * density)
        // Same notification key, new track: the colour cross-fades instead of cutting.
        instrumentation.runOnMainSync { v.show(music2, Presentation.COMPACT) }
        var mid = 0f
        instrumentation.runOnMainSync {
            v.advanceForTest(1f / 60f)
            mid = v.tintProgressForTest()
        }
        assertTrue("Track change must cross-fade the colour, progress=$mid", mid > 0f && mid < 1f)
        val oldCover = IslandView::class.java.getDeclaredField("prevArt").apply { isAccessible = true }.get(v)
        val artFade = IslandView::class.java.getDeclaredField("artFade").apply { isAccessible = true }.get(v) as Spring
        assertNotNull("The old cover must fade out under the new one", oldCover)
        assertTrue("The new cover must fade in, progress=${artFade.value}", artFade.value > 0f && artFade.value < 1f)
        draw(v)
        settle(v)
        assertEquals(style2.primary, v.activeTintForTest())
        // No artwork: the next fallback is used, never an empty value.
        val noArt = live("m2", IslandMode.MUSIC, "No Cover", duration = 120_000L)
        instrumentation.runOnMainSync { v.show(noArt, Presentation.COMPACT) }
        settle(v)
        assertTrue("Music without art still has a colour", v.activeTintForTest() != 0)
        // A quiet system activity has its own fixed tint.
        val timer = live("t", IslandMode.TIMER, "Tea")
        instrumentation.runOnMainSync { v.show(timer, Presentation.COMPACT) }
        settle(v)
        assertEquals(IslandIdentity.readable(IslandIdentity.TIMER), v.activeTintForTest())
    }

    /**
     * The card grows out of the pill on a liquid spring: mid-flight the shell sits between the two
     * sizes, it still lands on the full card, and a control tapped straight after the expand works
     * without waiting for the animation to end.
     */
    @Test fun liquidExpandReachesTheFullCardAndTakesTapsStraightAway() {
        val rec = Recorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val launcher = pending()
        val timer = live("t", IslandMode.TIMER, "Tea", listOf(IslandAction("Pause", launcher), IslandAction("Stop", launcher)))
        instrumentation.runOnMainSync { v.show(timer, Presentation.COMPACT) }
        settle(v); draw(v)
        val compact = RectF(bounds(v))
        instrumentation.runOnMainSync { v.show(timer, Presentation.EXPANDED) }
        settle(v); SystemClock.sleep(300); draw(v)
        val full = RectF(bounds(v))
        assertTrue("The open card must reach its full height: ${full.height()} vs ${compact.height()}",
            full.height() > compact.height() * 2f)
        assertEquals("The card must stay centred", v.width / 2f, full.centerX(), 2f * density)
        // Open again and look a few frames in: the shell must be between the pill and the card.
        instrumentation.runOnMainSync { v.show(timer, Presentation.COMPACT) }
        settle(v)
        instrumentation.runOnMainSync {
            v.show(timer, Presentation.EXPANDED)
            repeat(4) { v.advanceForTest(1f / 60f) }
        }
        val mid = RectF(bounds(v))
        assertTrue("The card must grow out of the pill, mid height ${mid.height()}",
            mid.height() > compact.height() + 1f && mid.height() < full.height() - 1f)
        // Keep opening, then tap a control while the springs are still moving. The content gate
        // (a 25 ms delay and a 110 ms fade) runs on the wall clock, so wait it out before drawing:
        // the shell is still on its 0.36 s open spring, well before it rests.
        instrumentation.runOnMainSync {
            repeat(12) { v.advanceForTest(1f / 60f) }
        }
        SystemClock.sleep(IslandMotion.CONTENT_IN_DELAY_MS + IslandMotion.CONTENT_IN_MS.toLong() + 20L)
        draw(v)
        @Suppress("UNCHECKED_CAST")
        val actions = IslandView::class.java.getDeclaredField("actionHits").apply { isAccessible = true }.get(v)
            as List<Pair<RectF, IslandAction>>
        assertTrue("Controls must register while the card is still opening: ${actions.size}", actions.isNotEmpty())
        val pause = actions.first { it.second.label == "Pause" }.first
        touch(v, pause.centerX(), pause.centerY())
        SystemClock.sleep(100)
        assertTrue("A tap right after the expand must fire: ${rec.events}", rec.events.contains("action:Pause"))
        // The card still lands on its full size after that tap.
        settle(v)
        val afterTap = RectF(bounds(v))
        assertEquals("The card must land on its full height", full.height(), afterTap.height(), 1.5f)
    }

    /** Only records the fullscreen reports the service would act on. */
    private class FullscreenRecorder : IslandView.Callbacks {
        val reports = ArrayList<Boolean>()
        override fun onFullscreenChanged(fullscreen: Boolean) { reports += fullscreen }
    }

    /**
     * Real phones hid the bottom bar at random: a fullscreen app, or its own bottom-anchored window
     * relayouting, made the status-bar inset say "hidden". The bar must ignore that entirely.
     */
    @Test fun gestureBarIgnoresHiddenStatusBarInsets() {
        val rec = FullscreenRecorder()
        val v = create(rec)
        val density = context.resources.displayMetrics.density
        val music = live("m", IslandMode.MUSIC, "Song", duration = 240_000L)
        instrumentation.runOnMainSync {
            v.applyFeatures(IslandFeatureSet(islandStyle = IslandStyle.GESTURE_BAR))
            v.setGestureBarForTest(24f * density)
            v.show(music, Presentation.COMPACT)
        }
        settle(v); draw(v)
        val fade = IslandView::class.java.getDeclaredField("barFade").apply { isAccessible = true }.get(v) as Spring
        val before = fade.value
        assertTrue("Bar must be visible while music is live", before > 0.99f)
        instrumentation.runOnMainSync {
            if (Build.VERSION.SDK_INT >= 30) {
                // A video hides the status bar and the overlay window relayouts: both used to
                // conceal the island for as long as the report stood.
                v.onApplyWindowInsets(WindowInsets.Builder()
                    .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 0, 0, 0))
                    .setVisible(WindowInsets.Type.statusBars(), false)
                    .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, (24 * density).toInt()))
                    .build())
            }
        }
        settle(v); draw(v)
        assertEquals("A hidden status bar must not fade the bottom bar", before, fade.value, 0.001f)
        assertFalse("A hidden status bar must not mean fullscreen for the bar", rec.reports.any { it })
        val drawnBar = barRectFor(v)
        assertFalse("The bar stays drawn", drawnBar.isEmpty)
        assertTrue("The bar stays inside the window", drawnBar.bottom <= v.height)
        assertEquals(music.key, v.activity?.key)
    }
}
