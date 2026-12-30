package com.dynamicdroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Order, ride and parcel cards: Android 16 progress data, text fallback and step derivation. */
class OrderTrackingTest {

    private fun style(progress: Int, max: Int = 100, points: List<Int> = listOf(0, 33, 66, 100)) =
        ProgressStyleData(progress, max, indeterminate = false, styledByProgress = false,
            pointPositions = points, segmentLengths = emptyList())

    @Test fun android16ProgressPointsMapStraightToTheSteps() {
        val signal = OrderSignal(
            packageName = "com.example.delivery", ongoing = true, liveUpdate = true,
            title = "Paneer wrap", text = "On the way", progress = 0.7f, shortText = "6 min",
            progressStyle = style(progress = 70),
        )
        val info = OrderTracking.info(signal)!!
        assertEquals(listOf("Placed", "Preparing", "On the way", "Arriving"), info.steps)
        assertEquals(2, info.currentStep)
        assertEquals("6 min", info.eta)
        assertEquals(0.7f, info.progress, 0.001f)
        // The track is done at 100 percent, so the end cap lights up.
        val done = OrderTracking.info(signal.copy(progressStyle = style(100), shortText = null))!!
        assertEquals(1f, done.progress, 0.001f)
        assertEquals(3, done.currentStep)
        // Fewer points means fewer steps.
        val two = OrderTracking.info(signal.copy(progressStyle = style(50, points = listOf(0, 100))))!!
        assertEquals(listOf("Placed", "Arriving"), two.steps)
    }

    @Test fun plainTextEtaAndStepsWorkOnOlderAndroid() {
        val arriving = OrderTracking.info(OrderSignal(
            packageName = "com.example.food", ongoing = true,
            title = "Order #42", text = "Your order is arriving in 12 mins",
        ))!!
        assertEquals("12 min", arriving.eta)
        assertEquals(3, arriving.currentStep)
        assertEquals("Arriving", arriving.steps[arriving.currentStep])
        assertEquals(0.875f, arriving.progress, 0.001f)

        val placed = OrderTracking.info(OrderSignal(
            packageName = "com.example.food", ongoing = true,
            title = "Order placed", text = "We have your order",
        ))!!
        assertEquals(0, placed.currentStep)
        assertEquals("", placed.eta)

        val preparing = OrderTracking.info(OrderSignal(
            packageName = "com.example.shop", ongoing = true,
            title = "Preparing your order", text = "Restaurant accepted",
        ))!!
        assertEquals(1, preparing.currentStep)

        val out = OrderTracking.info(OrderSignal(
            packageName = "com.example.parcel", ongoing = true,
            title = "Your parcel", text = "Out for delivery",
        ))!!
        assertEquals(2, out.currentStep)

        val clock = OrderTracking.info(OrderSignal(
            packageName = "com.example.parcel", ongoing = true,
            title = "Arriving at 7:45 PM", text = "Out for delivery",
        ))!!
        assertEquals("7:45 PM", clock.eta)
    }

    @Test fun deliveredOrderEndsAtTheLastStepWithAFullTrack() {
        val info = OrderTracking.info(OrderSignal(
            packageName = "com.example.parcel", ongoing = true,
            title = "Delivered", text = "Your parcel was delivered",
        ))!!
        assertEquals(1f, info.progress, 0.001f)
        assertEquals("Delivered", info.steps.last())
        assertEquals("Delivered", info.eta)
        assertEquals(info.steps.size - 1, info.currentStep)
    }

    @Test fun ridesUseTheSamePath() {
        val looking = OrderTracking.info(OrderSignal(
            packageName = "com.example.ride", ongoing = true,
            title = "Ride booked", text = "Looking for a driver",
        ))!!
        assertEquals(0, looking.currentStep)

        val onWay = OrderTracking.info(OrderSignal(
            packageName = "com.example.ride", ongoing = true,
            title = "Ride", text = "Driver is on the way, arriving in 3 min",
        ))!!
        assertEquals(3, onWay.currentStep)
        assertEquals("3 min", onWay.eta)
    }

    @Test fun anyAppWithOrderWordsOrProgressCountsAndJunkDoesNot() {
        // No brand list needed: a small new app with an order line is enough.
        assertTrue(OrderTracking.isOrder(OrderSignal(
            packageName = "com.tiny.startup.parcel", ongoing = true,
            title = "Your parcel", text = "Out for delivery",
        )))
        // The optional hint list helps apps that post only a track.
        assertTrue(OrderTracking.isOrder(OrderSignal(
            packageName = "in.swiggy.android", ongoing = true, progress = 0.4f,
            title = "Swiggy", text = "",
        )))
        // A promoted live update with an ETA and no brand name.
        assertTrue(OrderTracking.isOrder(OrderSignal(
            packageName = "com.foo.track", ongoing = true, liveUpdate = true,
            title = "Courier", text = "5 min",
        )))
        // Downloads, chats and generic ongoing posts stay out.
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.android.chrome", ongoing = true, progress = 0.4f,
            title = "Downloading", text = "Downloading order_invoice.pdf",
        )))
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.example.chat", ongoing = true,
            title = "Friend", text = "See you soon",
        )))
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.example.sync", ongoing = false,
            title = "Sync", text = "Order synced",
        )))
        assertNull(OrderTracking.info(OrderSignal(
            packageName = "com.example.sync", ongoing = true, progress = 0.5f,
            title = "Syncing", text = "50 percent",
        )))
        // Calls, timers and Maps navigation keep their own cards even with order-like words.
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.google.android.apps.maps", category = "navigation", ongoing = true,
            title = "Navigation", text = "Arriving at 5:30 PM, 5 min",
        )))
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.android.dialer", category = "call", ongoing = true,
            title = "Order support", text = "Incoming call",
        )))
        assertFalse(OrderTracking.isOrder(OrderSignal(
            packageName = "com.android.deskclock", category = "alarm", ongoing = true,
            title = "Order timer", text = "12 min left",
        )))
        // But an Android 16 progress track with points is still an order.
        assertTrue(OrderTracking.isOrder(OrderSignal(
            packageName = "com.example.ride", ongoing = true, liveUpdate = true,
            title = "Ride", progressStyle = style(50),
        )))
    }

    @Test fun ordersStayOnTheIslandAndOutrankMusicButStayInTheStack() {
        assertTrue(IslandQuiet.keeps(IslandMode.ORDER))
        assertTrue(IslandMode.ORDER in IslandQuiet.ongoing)
        for (mode in listOf(IslandMode.RINGER, IslandMode.SILENT, IslandMode.EVENT)) {
            assertFalse(IslandQuiet.keeps(mode))
        }
        assertTrue("A call still leads", IslandStack.rank(IslandMode.CALL) < IslandStack.rank(IslandMode.ORDER))
        assertTrue("An order leads over music", IslandStack.rank(IslandMode.ORDER) < IslandStack.rank(IslandMode.MUSIC))
        assertTrue("Music stays in the stack", IslandStack.rank(IslandMode.MUSIC) < IslandStack.rank(IslandMode.LIVE))
        // With music and an order live, the order takes the pill and music is second in the cycle.
        val order = IslandStack.order(listOf(IslandMode.MUSIC, IslandMode.ORDER))
        assertEquals(listOf(1, 0), order)
        assertNotNull(order)
    }
}
