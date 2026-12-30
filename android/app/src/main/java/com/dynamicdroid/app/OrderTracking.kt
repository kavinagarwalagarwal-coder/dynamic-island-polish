package com.dynamicdroid.app

/**
 * Android 16's ProgressStyle data, read from a notification's extras.
 * [pointPositions] are the step positions on the track (0..max); [segmentLengths] are the track parts.
 */
data class ProgressStyleData(
    val progress: Int,
    val max: Int,
    val indeterminate: Boolean,
    val styledByProgress: Boolean,
    val pointPositions: List<Int>,
    val segmentLengths: List<Int>,
)

/** What an order live activity shows: the steps, where it is now, the ETA and the track fill. */
data class OrderInfo(
    val steps: List<String>,
    val currentStep: Int,
    val eta: String,
    val progress: Float,
)

/** Everything an order card is built from, so the rule stays pure and unit tested. */
data class OrderSignal(
    val packageName: String,
    val category: String? = null,
    val ongoing: Boolean,
    val liveUpdate: Boolean = false,
    val title: String = "",
    val text: String = "",
    val subText: String = "",
    val progress: Float? = null,
    val shortText: String? = null,
    val progressStyle: ProgressStyleData? = null,
)

/**
 * Turns an app's ongoing order, ride or parcel notification into a live activity,
 * the Android side of an iPhone Live Activity.
 *
 * Android 16 apps may give a track with points through Notification.ProgressStyle; those points
 * map straight to the steps. On older Android the same card is built from what the notification
 * says: progress numbers, the title, text, subtext, an ETA and the step words in them. No app is
 * named for the rule to work; [deliveryHints] is only an extra hint for apps that post no words.
 */
object OrderTracking {

    /** Optional hint list of known delivery and ride apps. Any look-alike notification works too. */
    val deliveryHints = setOf(
        // Rides
        "com.ubercab", "com.olacabs.customer", "com.rapido.passenger", "com.lyft.android",
        "ee.mtakso.client", "com.blablacar.android",
        // Food and groceries
        "com.ubercab.eats", "in.swiggy.android", "com.application.zomato", "com.zeptoconsumerapp",
        "com.grofers.customerapp", "com.bigbasket.mobileapp", "com.dunzo.user", "com.dd.doordash",
        "com.grubhub.android", "com.deliveroo.orderapp", "com.global.foodpanda.android",
        "com.talabat", "com.instacart.client",
        // Parcels and shops
        "in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping",
        "com.flipkart.android", "com.myntra.android", "com.bluedart", "com.delhivery.customerapp",
        "com.ekart.customer", "com.bigbasket.mobileapp",
    )

    private val standardSteps = listOf("Placed", "Preparing", "On the way", "Arriving")

    private val orderWords = Regex(
        "\\b(order|orders|ordered|delivery|deliver|delivering|delivered|dispatch|dispatched|" +
            "out for delivery|on the way|on its way|way to you|arriving|arrives|arrival|" +
            "rider|courier|driver|captain|parcel|package|shipment|shipped|in transit|tracking|" +
            "track order|track|trip|ride|pickup|picked up|pick up|preparing|prepared|packing|" +
            "packed|kitchen|restaurant|eta|reaching|near you|at your door|grocer|food)\\b",
        RegexOption.IGNORE_CASE,
    )
    // Words that name an order even when the same post also says "update" or "download".
    private val strongOrder = Regex(
        "\\b(out for delivery|on the way|on its way|arriving|delivery|your order|order placed|" +
            "order confirmed|parcel|shipment|picked up|rider|courier|ride|trip)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val navigationOrderWords = Regex(
        "\\b(order|delivery|parcel|shipment|rider|courier|ride|trip|picked up|restaurant|kitchen|grocer)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val downloadWords = Regex(
        "\\b(download|downloading|installing|system update|updating|extracting|copying)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val downloadPackages = setOf(
        "com.android.chrome", "com.android.vending", "com.android.packageinstaller",
        "com.google.android.packageinstaller", "com.android.providers.downloads",
        "org.mozilla.firefox", "com.microsoft.emmx", "com.brave.browser",
    )

    private val searchingWords = Regex(
        "\\b(looking for a driver|finding a driver|finding your|searching for|assigning|looking for)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val placedWords = Regex(
        "\\b(placed|confirmed|received|accepted|booked|booking confirmed|order received|" +
            "we have your order|got your order)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val preparingWords = Regex(
        "\\b(preparing|preparation|prepared|packing|packed|being prepared|cooking|kitchen|" +
            "picking|shopping|ready for pickup|ready|restaurant accepted|driver assigned|" +
            "rider assigned|captain assigned)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val onWayWords = Regex(
        "\\b(on the way|on its way|out for delivery|picked up|shipped|in transit|dispatched|" +
            "heading|en route|on route|rider|driver|captain|trip started|started|coming)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val arrivingWords = Regex(
        "\\b(arriving|arrives|arrival|nearby|near you|almost there|reaching|at your door|" +
            "doorstep|few minutes|min away|mins away|minutes away|almost)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val deliveredWords = Regex(
        "\\b(delivered|dropped off|handed over|completed|ride complete|trip complete|reached)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val minuteEta = Regex("\\b(\\d{1,3})\\s*(?:min|mins|minute|minutes)\\b", RegexOption.IGNORE_CASE)
    private val clockEta = Regex(
        "\\b(?:arriving|arrive|arrives|eta|by|at|around)\\s+(?:at\\s+|by\\s+|in\\s+)?" +
            "([01]?\\d|2[0-3])[:.]([0-5]\\d)(?:\\s?([ap])\\.?m\\.?)?",
        RegexOption.IGNORE_CASE,
    )

    /** True when the notification reads as an ongoing order, ride or parcel. */
    fun isOrder(signal: OrderSignal): Boolean {
        if (!signal.ongoing && !signal.liveUpdate) return false
        // Calls, alarms, timers, media and turn-by-turn navigation have their own cards.
        if (signal.category in otherCategories) return false
        // Android 16 progress points are steps: that is a live order or trip by itself.
        if (signal.progressStyle?.pointPositions?.size ?: 0 >= 2) return true
        val all = lines(signal)
        val hint = signal.packageName in deliveryHints
        if (all.isBlank()) return hint && (signal.ongoing || signal.liveUpdate)
        val style = signal.progressStyle
        if (hint) return true
        val strong = strongOrder.containsMatchIn(all)
        // Turn-by-turn navigation says "arriving" and "on the way" too: only order nouns
        // (a ride, a parcel, an order) make a navigation-category post an order.
        if (signal.category == "navigation" && !navigationOrderWords.containsMatchIn(all)) return false
        // A browser or store download that happens to say "order" stays a download.
        if (!strong && (signal.packageName in downloadPackages || downloadWords.containsMatchIn(all))) return false
        if (orderWords.containsMatchIn(all)) return true
        // A promoted Live Update with a track or an ETA is an order even without the word.
        return signal.ongoing && (signal.liveUpdate || style != null) &&
            (minuteEta.containsMatchIn(all) || clockEta.containsMatchIn(all) || signal.shortText != null)
    }

    private val otherCategories = setOf("call", "alarm", "transport", "stopwatch", "msg", "email", "social")

    /** Maps a notification to the order card, or null when it is not an order. */
    fun info(signal: OrderSignal): OrderInfo? {
        if (!isOrder(signal)) return null
        val style = signal.progressStyle
        val all = lines(signal)
        val delivered = deliveredWords.containsMatchIn(all)
        val styleSteps = style?.pointPositions?.takeIf { it.size >= 2 }
        val count = styleSteps?.size ?: standardSteps.size
        val steps = labelsFor(count, delivered)
        val textStep = stepFromText(all)
        val current = when {
            delivered -> steps.size - 1
            styleSteps != null -> {
                val max = (style.max.takeIf { it > 0 } ?: 100).toFloat()
                val p = style.progress.coerceAtLeast(0)
                var at = 0
                for (i in styleSteps.indices) {
                    if (styleSteps[i].toFloat() / max <= p / max + 0.0001f) at = i
                }
                at
            }
            textStep >= 0 -> mapTextStep(textStep, count)
            signal.progress != null -> (signal.progress.coerceIn(0f, 0.999f) * (count - 1)).toInt()
            else -> 0
        }.coerceIn(0, steps.size - 1)
        val progress = when {
            delivered -> 1f
            style != null && style.max > 0 && !style.indeterminate ->
                (style.progress.toFloat() / style.max).coerceIn(0f, 1f)
            signal.progress != null -> signal.progress.coerceIn(0f, 1f)
            else -> (current + 0.5f) / count
        }.coerceIn(0f, 1f)
        return OrderInfo(
            steps = steps,
            currentStep = current,
            eta = etaFor(signal.shortText, signal.title, signal.text, signal.subText, delivered),
            progress = progress,
        )
    }

    /** Step labels for a track with [count] steps; the last one says "Delivered" once done. */
    fun labelsFor(count: Int, delivered: Boolean): List<String> {
        val base = when (count) {
            0, 1 -> listOf("Order")
            2 -> listOf("Placed", "Arriving")
            3 -> listOf("Placed", "On the way", "Arriving")
            4 -> standardSteps
            5 -> listOf("Placed", "Confirmed", "Preparing", "On the way", "Arriving")
            else -> listOf("Placed") + (2 until count).map { "Step $it" } + "Arriving"
        }
        return if (delivered && base.size >= 2) base.dropLast(1) + "Delivered" else base
    }

    /** The current step for a text line: 0 placed, 1 preparing, 2 on the way, 3 arriving, -1 none. */
    fun stepFromText(all: String): Int = when {
        deliveredWords.containsMatchIn(all) -> 3
        searchingWords.containsMatchIn(all) -> 0
        arrivingWords.containsMatchIn(all) -> 3
        onWayWords.containsMatchIn(all) -> 2
        preparingWords.containsMatchIn(all) -> 1
        placedWords.containsMatchIn(all) -> 0
        else -> -1
    }

    /** Maps a four-step text position onto a track with [count] steps. */
    private fun mapTextStep(step: Int, count: Int): Int =
        if (count <= 1) 0 else (step * (count - 1) + 1) / 3

    private fun lines(signal: OrderSignal): String =
        listOf(signal.title, signal.text, signal.subText)
            .filter { it.isNotBlank() }
            .joinToString(" ")

    /** "12 min", "7:45 PM", the app's own short text, or "Delivered" when done. */
    private fun etaFor(explicit: String?, title: String, text: String, subText: String, delivered: Boolean): String {
        explicit?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.take(14) }
        if (delivered) return "Delivered"
        val lines = listOf(text, subText, title)
        for (s in lines) minuteEta.find(s)?.let { m -> return "${m.groupValues[1]} min" }
        for (s in lines) clockEta.find(s)?.let { m ->
            val hour = m.groupValues[1]
            val minute = m.groupValues[2]
            val ampm = m.groupValues[3].takeIf { it.isNotEmpty() }
            return if (ampm != null) "$hour:$minute ${ampm.uppercase()}M" else "$hour:$minute"
        }
        return ""
    }
}
