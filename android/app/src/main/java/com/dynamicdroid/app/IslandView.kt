package com.dynamicdroid.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

enum class Presentation { IDLE, COMPACT, EXPANDED, CIRCLE, BAR }

/**
 * The island. Shape and content are driven by springs stepped on every display frame, so
 * every change (new activity, expand, collapse, press, drag) morphs smoothly instead of
 * jumping. Gestures follow iOS:
 *  - compact: tap opens the app, double-tap / long-press / pull down expands
 *  - expanded: tap content opens the app, controls work in place, double-tap / swipe up / tap outside collapses
 */
class IslandView(context: Context) : View(context), Choreographer.FrameCallback {

    interface Callbacks {
        fun onOpen(activity: LiveActivity) {}
        /** Tapped a detached circle: promote it into the pill. */
        fun onSwap(activity: LiveActivity) {}
        /** Horizontal swipe: cycle which live activity holds the pill. */
        fun onCycle() {}
        /** Long press on the pill or tap on the +N bubble: show the stacked activities. */
        fun onStackRequest() {}
        /** Picked one activity from the stack list. */
        fun onPickStack(activity: LiveActivity) {}
        fun onAction(activity: LiveActivity, action: IslandAction) {}
        fun onMedia(activity: LiveActivity, command: String, positionMs: Long? = null) {}
        fun onExpandRequest() {}
        fun onCollapseRequest() {}
        fun onDismiss(activity: LiveActivity) {}
        fun onInteraction() {}
        /** A drag is in flight: keep the window tall enough that the pointer can't leave it. */
        fun onDragSpace(need: Boolean) {}
        fun onSettled() {}
        /** Another app went fullscreen (video, photos, games) or came back out of it. */
        fun onFullscreenChanged(fullscreen: Boolean) {}
        fun onReply(activity: LiveActivity) {}
        fun onRingerMode(state: RingerState) {}
        fun onSwitchActivity() {}
        /** Tapped the resting pill: show the home card (time, date, battery). */
        fun onHomeRequest() {}
    }

    var callbacks: Callbacks? = null
    var anchorToCutout = true

    var activity: LiveActivity? = null
        private set
    var presentation = Presentation.IDLE
        private set

    /** Detached minimal activities: left slot first, at most two. */
    var detached: List<LiveActivity> = emptyList()
        private set

    // Activities waiting behind the pill: one small +N bubble attached to its right edge.
    private val stackS = Spring(0f, IslandMotion.SHAPE_K, IslandMotion.EXPAND_DAMPING_RATIO, 0.004f)
    private val stackRect = RectF()
    // Camera ring: fades and sweeps in around the cutout; fades out as the card takes over.
    private val ringFade = Spring(0f, 520f, 0.82f, 0.002f)
    private var lastRingActivity: LiveActivity? = null
    private val ringNotchHit = RectF()
    // Only the bar itself and the open card may take touches; the rest of the window passes them
    // through to the app below, so a keyboard under the window keeps every key.
    private val touchRegion = Region()
    private val touchRegionRect = Rect()
    // Gesture bar style: fades the bar in and out with the live activity.
    private val barFade = Spring(0f, 520f, 0.82f, 0.002f)
    private var lastBarActivity: LiveActivity? = null
    private var gestureNavInset = 0f
    private var gestureNavOverride: Boolean? = null
    private var gestureNavDetected: Boolean? = null
    private var gestureFallbackLogged = false
    // The system's navigation mode, read once per view. A readable mode is evidence and settles
    // the style; a guessed dimension is not, so it is never cached.
    private val navModeSetting = readNavigationMode()
    private val navModeResource = readConfigNavigationMode()
    private val navModeKnown = navModeSetting != -1 || navModeResource != -1
    private val gestureBarRect = RectF()
    /** The only part that takes touches while compact: a small box on the bar itself. */
    private val gestureBarHit = RectF()
    /** The +N count on the bar's right end: a direct tap target for the stack list. */
    private val barStackHit = RectF()
    private val gestureCardRect = RectF()
    private var gestureDownBar = false
    private var gestureDownCard = false
    private var gestureDownOnStack = false
    private var gestureDownAt = 0L
    /** Single tap opens the card, double tap opens the stack; a hold does nothing. */
    private val barTap = IslandBarTap()
    private var barTapTimeout: Runnable? = null
    private val barHandler = Handler(Looper.getMainLooper())
    private val debuggable = (context.applicationInfo.flags and
        android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    /** Holds swallowed by the island, for the debug check. */
    internal var holdsConsumed = 0
        private set
    private val cameraRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    /** Open stack list: rows of the stacked activities to pick from, or null when closed. */
    private var stackList: List<LiveActivity>? = null
    private val stackHits = ArrayList<Pair<RectF, LiveActivity>>()
    private val mediaHits = ArrayList<Pair<RectF, String>>()
    private var pressedAction: IslandAction? = null
    private var pressedMedia: String? = null
    private var pressedRow: LiveActivity? = null

    fun setStackList(items: List<LiveActivity>?) {
        if (items?.map { it.key } == stackList?.map { it.key }) return
        stackList = items
        // No live activity yet: keep the list until show() brings the card in.
        if (activity == null) { invalidate(); return }
        if (items != null && presentation != Presentation.EXPANDED) {
            presentation = Presentation.EXPANDED
        }
        show(activity, presentation)
        invalidate()
    }

    fun setDetached(next: List<LiveActivity>) {
        if (next.map { it.key } == detached.map { it.key }) { detached = next; return }
        detached = next
        settled = false
        show(activity, presentation)
        kick()
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    /**
     * Live geometry of the drawn shell, in view pixels. The settings screen's preview card
     * sizes itself from these so the card is always the island plus even padding, and grows
     * on the island's own spring instead of a second animation.
     */
    val shapeHeight: Float get() = (heightS.value + stretchS.value) * fit.scale
    val shapeTop: Float get() = topS.value * fit.scale

    /** Called every display frame the shape is moving, with [shapeHeight]. */
    var onShape: ((heightPx: Float) -> Unit)? = null

    /**
     * Crossfade only, no springs: the system's "Remove animations" (animator scale 0) or the
     * settings screen's own Reduce motion switch. Cached; [refreshMotion] re-reads it.
     */
    private var motionOff = Settings.Global.getFloat(
        context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
    ) == 0f || IslandPreferences.readSettings(context).reduceMotion
    private val reduceMotion: Boolean get() = motionOff

    /** Activities waiting behind the pill, drawn as a small +N bubble beside it. */
    var stackCount = 0
        private set

    /** One card at a time: the rest of the stack is a count, never a second card. */
    fun setStack(count: Int) {
        val next = count.coerceIn(0, 99)
        if (next == stackCount) return
        stackCount = next
        updateStackTarget()
        if (reduceMotion) stackS.snap(stackS.target)
        settled = false
        kick()
        invalidate()
        refreshContentDescription()
        publishTouchableRegion()
    }

    private fun updateStackTarget() {
        stackS.target = if (stackCount > 0 && presentation == Presentation.COMPACT) 1f else 0f
    }

    /** Main's optional feature set: idle pill, dot music, artwork backdrop, hide for media. */
    var features: IslandFeatureSet = IslandFeatureSet()

    fun applyFeatures(next: IslandFeatureSet) {
        features = next
        show(activity, presentation)
        invalidate()
    }

    // Wallpaper liquid glass: the user's own still image, refracted inside the island shape.
    private val wallpaperSkin = WallpaperSkinRenderer()
    private val liveScreenSkin = WallpaperSkinRenderer().apply {
        style = WallpaperStyle(enabled = true, glass = true, x = .5f, y = 0f, strength = .65f)
    }
    private val liquidGlass = WallpaperLiquidGlass(context)
    // Fixed area the wallpaper is laid out in, so it stays still while the island morphs.
    private val wallpaperStage = RectF()
    private var acceptsLiveScreenFrames = false
    private val liveFrameUpdatePosted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val liveFrameListener = LiveScreenFrames.Listener {
        if (liveFrameUpdatePosted.compareAndSet(false, true)) post {
            liveFrameUpdatePosted.set(false)
            if (acceptsLiveScreenFrames) {
                liveScreenSkin.image = LiveScreenFrames.latest()
                invalidate()
            }
        }
    }

    fun applyWallpaper(style: WallpaperStyle, image: Bitmap?) {
        wallpaperSkin.style = style.safe()
        wallpaperSkin.image = image
        liquidGlass.resetFailure()
        invalidate()
    }

    fun setLiveScreenCaptureEnabled(enabled: Boolean) {
        if (acceptsLiveScreenFrames == enabled) return
        acceptsLiveScreenFrames = enabled
        if (enabled) LiveScreenFrames.addListener(liveFrameListener)
        else {
            LiveScreenFrames.removeListener(liveFrameListener)
            liveScreenSkin.image = null
        }
        invalidate()
    }

    // Dot music: the album art becomes a spinning record of dots.
    private val compactDots = IslandDots(9)
    private val cardDots = IslandDots(15)
    private var dotsKey: String? = null
    private var dotsAt = 0L
    private fun usesDots(a: LiveActivity?) = features.dotMusic && a?.mode == IslandMode.MUSIC

    private fun advanceDots(a: LiveActivity) {
        val key = a.key + ":" + (a.artwork?.hashCode() ?: 0)
        val now = System.nanoTime()
        if (key != dotsKey) {
            dotsKey = key
            dotsAt = now
            compactDots.prepare(a.artwork, false, !reduceMotion)
            cardDots.prepare(a.artwork, false, !reduceMotion)
        }
        val dt = ((now - dotsAt) / 1_000_000_000f).coerceIn(0f, 0.05f)
        dotsAt = now
        compactDots.step(dt, a.isPlaying, null, reduceMotion)
        cardDots.step(dt, a.isPlaying, null, reduceMotion)
    }

    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val backdropMatrix = Matrix()
    private var backdropShader: BitmapShader? = null
    private var backdropSource: Bitmap? = null

    /** Artwork backdrop: the album cover, dark and stretched under the pill's content. */
    private fun drawArtBackdrop(canvas: Canvas, bounds: RectF, radius: Float, art: Bitmap, alpha: Int) {
        if (backdropSource !== art) {
            backdropSource = art
            backdropShader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        val shader = backdropShader ?: return
        val side = max(bounds.width(), bounds.height())
        val sx = side / art.width
        val sy = side / art.height
        backdropMatrix.setScale(sx, sy)
        backdropMatrix.postTranslate(
            bounds.centerX() - art.width * sx / 2f,
            bounds.centerY() - art.height * sy / 2f,
        )
        shader.setLocalMatrix(backdropMatrix)
        clip.reset()
        clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        backdropPaint.shader = shader
        backdropPaint.alpha = (alpha * 0.55f).toInt().coerceIn(0, 255)
        canvas.drawRect(bounds, backdropPaint)
        // A dark scrim keeps the white text readable over a bright cover.
        backdropPaint.shader = null
        backdropPaint.color = Color.BLACK
        backdropPaint.alpha = (alpha * 0.45f).toInt().coerceIn(0, 255)
        canvas.drawRect(bounds, backdropPaint)
        backdropPaint.color = Color.WHITE
        canvas.restore()
    }

    fun refreshMotion() {
        val off = Settings.Global.getFloat(
            context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f || IslandPreferences.readSettings(context).reduceMotion
        if (off == motionOff) return
        motionOff = off
        settled = false
        kick()
        invalidate()
    }

    private var baseTop = 0f
    private var fit = IslandFit()
    private var cameraX: Float? = null
    // System geometry read from the window resources and insets: the top band the status icons
    // live in, the camera cutout and the rounded screen corners. The island follows these
    // instead of hard-coded offsets, so it sits cut into the screen on every phone.
    private var statusBarInset = 0f
    private var cutoutTop = 0f
    private var cutoutBottom = 0f
    private var cutoutWidth = 0f
    private var cornerRadius = 0f
    private val statusBarRes = systemDimen("status_bar_height")
    private val statusBarSidePadding = systemDimen("status_bar_padding_start").let { if (it > 0f) it else dp(16f) }

    private fun systemDimen(name: String): Float {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id != 0) resources.getDimensionPixelSize(id).toFloat() else 0f
    }

    /** Height of the status band the system centres its icons in: cutout or status bar. */
    private fun bandHeight(): Float {
        val band = max(statusBarRes, max(statusBarInset, cutoutBottom))
        return (if (band > 0f) band else dp(IslandMotion.COMPACT_HEIGHT_DP)) / fit.scale
    }

    /** One capsule radius for every size: half the compact pill height. */
    private fun capsuleRadius() = bandHeight() / 2f

    /** A top cutout was reported: the camera ring can sit around it. */
    private fun hasCutout() = cutoutBottom > cutoutTop && cutoutWidth > 0f

    /** The camera ring is the compact look when that style is on and a top cutout exists. */
    fun ringModeActive() = features.islandStyle == IslandStyle.CAMERA_RING && hasCutout()

    /**
     * True when the phone uses gesture navigation. A reported gesture mode is enough even when
     * the measured bottom inset is 0: on real phones the "gesture hint" switch can be off, and
     * overlay windows often have their navigation-bar inset consumed (delivered as 0).
     */
    fun gestureBarActive(): Boolean {
        if (features.islandStyle != IslandStyle.GESTURE_BAR) return false
        val active = gestureNavOverride ?: isGestureNavigation()
        if (!active && gestureNavOverride == null && !gestureFallbackLogged) {
            gestureFallbackLogged = true
            android.util.Log.i(
                "DDIsland",
                "Island style gesture bar: button navigation detected; showing the pill instead",
            )
        }
        return active
    }

    private fun readNavigationMode(): Int = runCatching {
        Settings.Secure.getInt(context.contentResolver, "navigation_mode", -1)
    }.getOrDefault(-1)

    private fun readConfigNavigationMode(): Int = runCatching {
        val id = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
        if (id != 0) resources.getInteger(id) else -1
    }.getOrDefault(-1)

    /**
     * Keeps the answer only when it rests on evidence: a readable system mode or a real measured
     * bottom inset. A first guess from the navigation-bar dimension used to be cached before the
     * window had any insets, and on a real phone that guess could say "button navigation" for the
     * whole session, so the chosen bar style silently showed the top pill instead.
     */
    private fun isGestureNavigation(): Boolean {
        gestureNavDetected?.let { return it }
        val detected = detectGestureNavigation()
        if (navModeKnown || gestureNavInset > 0f) gestureNavDetected = detected
        return detected
    }

    private fun detectGestureNavigation(): Boolean = IslandGestureBar.isGestureNavigation(
        settingsMode = navModeSetting,
        resourceMode = navModeResource,
        // Only a measured inset is evidence; the dimension is a guess for the first frame.
        measuredInsetPx = if (gestureNavInset > 0f || navModeKnown) gestureNavInset
        else systemDimen("navigation_bar_height"),
        density = resources.displayMetrics.density,
    )

    /** Test hook: pretend the system uses gesture navigation with this bottom inset in px. */
    internal fun setGestureBarForTest(insetBottomPx: Float) {
        gestureNavOverride = true
        gestureNavInset = insetBottomPx
        gestureNavDetected = true
        show(activity, presentation)
        kick()
        invalidate()
    }

    internal fun clearGestureBarForTest() {
        gestureNavOverride = false
        gestureNavInset = 0f
        gestureNavDetected = false
        show(activity, presentation)
        kick()
        invalidate()
    }

    internal fun gestureBarFractionForTest(a: LiveActivity): Float? = gestureBarFraction(a)

    /**
     * Places the gesture bar capsule at the bottom edge of its window. Everything the style shows
     * lives on that one bar: the album art or activity colour, its progress and its glow. Nothing
     * floats above the bar, and the open card grows straight out of it.
     */
    private fun updateGestureGeometry() {
        val dm = resources.displayMetrics
        val viewW = (if (width > 0) width else dm.widthPixels) / fit.scale
        val viewH = (if (height > 0) height else dm.heightPixels) / fit.scale
        val screenW = dm.widthPixels / fit.scale
        val barW = IslandGestureBar.barWidthPx(screenW, viewW, density)
        val barH = IslandGestureBar.barHeightPx(density, fit.scale)
        val bottomGap = dp(IslandGestureBar.BOTTOM_GAP_DP)
        val cx = viewW / 2f
        val barBottom = viewH - bottomGap
        gestureBarRect.set(cx - barW / 2f, barBottom - barH, cx + barW / 2f, barBottom)
        // The bar is the only touch target while compact, and its box stays small on purpose.
        val hit = IslandGestureBar.barTouchBox(
            gestureBarRect.left, gestureBarRect.top, gestureBarRect.right, gestureBarRect.bottom,
            density, viewH,
        )
        gestureBarHit.set(hit.left, hit.top, hit.right, hit.bottom)
        // The +N count at the bar's right end is its own tap target for the stack list, with the
        // same 44 dp height as the bar's box, grown upward.
        barStackHit.setEmpty()
        if (stackCount > 0 && gestureBarRect.width() >= dp(IslandGestureBar.MIN_STACK_BADGE_BAR_WIDTH_DP)) {
            val w = max(dp(IslandGestureBar.STACK_TOUCH_DP), gestureBarHit.width() * 0.34f)
            barStackHit.set(gestureBarHit.right - w, gestureBarHit.top, gestureBarHit.right, gestureBarHit.bottom)
        }
    }

    private fun gestureCardWidth() = min(
        dp(IslandGestureBar.CARD_WIDTH_MAX_DP),
        resources.displayMetrics.widthPixels / fit.scale - dp(32f),
    )

    private fun gestureCardHeight(a: LiveActivity?, p: Presentation): Float {
        if (p != Presentation.EXPANDED || a == null) return dp(10f)
        stackList?.let { return dp(64f + 56f * it.size) }
        val hasActions = visibleActions(a).isNotEmpty()
        return when (a.mode) {
            IslandMode.MUSIC -> dp(164f)
            IslandMode.TIMER -> dp(if (hasActions) 176f else 124f)
            IslandMode.CALL -> callCardHeight(a)
            IslandMode.RECORDING, IslandMode.VOICE_MEMO -> dp(if (hasActions) 156f else 116f)
            IslandMode.DOWNLOAD, IslandMode.NAVIGATION, IslandMode.ALARM, IslandMode.CHARGING ->
                dp(if (hasActions) 156f else 120f)
            IslandMode.ORDER -> dp(if (hasActions) 188f else 132f)
            else -> dp(if (hasActions) 156f else 116f)
        }
    }

    private fun gestureCardBottom() = gestureBarRect.top - dp(IslandGestureBar.CARD_GAP_DP)

    /** Progress shown on the gesture bar; null means a steady glow with a slow pulse. */
    private fun gestureBarFraction(a: LiveActivity): Float? = when (a.mode) {
        IslandMode.TIMER -> if (isLiveTimer(a)) timerFraction(a).coerceIn(0f, 1f) else null
        IslandMode.DOWNLOAD -> a.progress?.coerceIn(0f, 1f)
        IslandMode.ORDER -> (a.order?.progress ?: a.progress)?.coerceIn(0f, 1f)
        IslandMode.MUSIC -> {
            if (a.durationMs > 0L) (a.livePositionMs().toFloat() / a.durationMs).coerceIn(0f, 1f) else null
        }
        else -> null
    }

    private data class Ring(val cx: Float, val cy: Float, val radius: Float, val hole: Float, val outer: Float, val top: Float)

    /** Ring around the real cutout bounds: 3 dp stroke, a small gap from the hole, kept on screen. */
    private fun ringGeometry(): Ring {
        val cx = cameraCenter()
        val top = cutoutTop / fit.scale
        val bottom = cutoutBottom / fit.scale
        val width = cutoutWidth / fit.scale
        val cy = (top + bottom) / 2f
        val hole = max(width, bottom - top) / 2f
        val stroke = dp(3f)
        val gap = dp(4f)
        val maxCenter = max(stroke, cy - stroke / 2f - dp(1f))
        val centerR = min(hole + gap + stroke / 2f, maxCenter)
        val outer = centerR + stroke / 2f
        return Ring(cx, cy, centerR, hole, outer, cy - outer)
    }

    /** Test hook: pretend the cutout sits at these pixels so the ring renders in render tests. */
    internal fun setCutoutForTest(left: Float, top: Float, right: Float, bottom: Float) {
        cutoutTop = top
        cutoutBottom = bottom
        cutoutWidth = right - left
        cameraX = (left + right) / 2f
        show(activity, presentation)
        invalidate()
    }

    internal fun clearCutoutForTest() {
        cutoutTop = 0f
        cutoutBottom = 0f
        cutoutWidth = 0f
        cameraX = null
        show(activity, presentation)
        invalidate()
    }

    /** Top of the compact shape: the ring sits around the cutout; the pill is flush with the top. */
    private fun topFor(p: Presentation, a: LiveActivity?): Float {
        if (gestureBarActive()) {
            updateGestureGeometry()
            return if (p == Presentation.EXPANDED) gestureCardBottom() - gestureCardHeight(a, p)
            else gestureBarRect.top
        }
        return if (ringModeActive() && p == Presentation.COMPACT && a != null) ringGeometry().top else baseTop
    }

    /** Widest compact pill: clear of the rounded corners and the status bar's glyph clusters. */
    private fun maxWidth(): Float {
        val dm = resources.displayMetrics
        val side = max(dp(IslandMotion.GLYPH_SIDE_MARGIN_DP), max(cornerRadius, 0f) + dp(8f))
        return (dm.widthPixels - 2f * side) / fit.scale
    }

    /** Expanded card keeps a clear margin from the screen corners, never a floating window. */
    private fun expandedMaxWidth(): Float {
        val dm = resources.displayMetrics
        val side = max(dp(IslandMotion.EXPANDED_SIDE_MARGIN_DP + 2f),
            max(cornerRadius, 0f) + dp(4f))
        return (dm.widthPixels - 2f * side) / fit.scale
    }

    fun applyFit(next: IslandFit) {
        fit = next.safe()
        updateAnchor()
        show(activity, presentation)
        invalidate()
    }

    // Wallpaper accent inside the black pill: the Material You primary from the system dynamic
    // colour (the same source the app's Material 3 theme uses). It paints the progress fills and
    // the waveform only. A neutral tone stands in when the phone has no dynamic colour.
    private var wallpaperAccent: Int? = null
    private val neutralAccent = 0xFFB3B3B3.toInt()
    private fun systemAccent(): Int = wallpaperAccent ?: run {
        val dynamic = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching {
            dynamicDarkColorScheme(context).primary.toArgb()
        }.getOrNull() else null
        (dynamic ?: neutralAccent).also { wallpaperAccent = it }
    }
    private var accent = systemAccent()
    // The live activity's own colour. A track change blends the old and new colour over a short
    // spring instead of cutting; the bar, handle, ring, wash and progress use tintNow().
    private var tintFrom = accent
    private var tintTo = accent
    private val tintMix = Spring(1f, MotionSpecs.tintBlend.stiffness(), MotionSpecs.tintBlend.dampingRatio(), 0.002f)
    private var tintKey: String? = null
    // The shell is always the screen's off-pixel black (#000000), in both themes and looks.
    private val baseColor = Color.BLACK

    fun applyTheme(theme: IslandTheme) {
        val t = theme.safe()
        accent = systemAccent()
        tintKey = null
        prepareIdentity(activity, null)
        invalidate()
    }

    /** Album art, then app icon, then Material You for music; quiet mode tints for the rest. */
    private fun modeTintFor(a: LiveActivity): Int {
        if (a.mode == IslandMode.MUSIC) {
            val artColor = ArtworkStyle.of(a.artwork)?.primary
            val iconColor = if (artColor == null) ArtworkStyle.colorOf(a.appIcon) else null
            return IslandIdentity.readable(IslandIdentity.musicTint(artColor, iconColor, accent))
        }
        val identity = IslandIdentity.modeTint(a.mode, a.chronometerCountDown)
        return if (identity != null) IslandIdentity.readable(identity) else accent
    }

    private fun identityKey(a: LiveActivity?): String = if (a == null) "" else
        "${a.mode}|${a.key}|${a.title}|${a.subtitle}|${a.chronometerCountDown}|" +
            "${System.identityHashCode(a.artwork)}|${System.identityHashCode(a.appIcon)}"

    /**
     * Runs from show(), never from onDraw. ArtworkStyle caches colours and the wash per bitmap,
     * so this only does string work except on a real track change.
     */
    private fun prepareIdentity(next: LiveActivity?, previous: LiveActivity?) {
        if (next == null) { tintKey = null; return }
        val key = identityKey(next)
        if (key == tintKey) return
        val newTint = modeTintFor(next)
        val trackChanged = previous != null && next.mode == IslandMode.MUSIC &&
            (previous.artwork !== next.artwork || previous.title != next.title || previous.subtitle != next.subtitle)
        if (tintKey != null && trackChanged && !reduceMotion) {
            tintFrom = tintNow()
            tintTo = newTint
            tintMix.snap(0f)
            tintMix.target = 1f
        } else {
            tintFrom = newTint
            tintTo = newTint
            tintMix.snap(1f)
        }
        tintKey = key
    }

    private fun tintNow(): Int =
        ColorUtils.blendARGB(tintFrom, tintTo, tintMix.value.coerceIn(0f, 1f))

    private fun tintFor(a: LiveActivity?): Int =
        if (a != null && a.key == activity?.key) tintNow() else a?.let(::modeTintFor) ?: accent

    /** Hide (fullscreen media) or bring back the island with a shrink-and-fade. */
    var isConcealed = false
        private set

    /** Screen off or the keyguard is showing: draw nothing at all, whatever else asks. */
    private var screenHidden = false

    fun setConcealed(hidden: Boolean) {
        if (hidden == isConcealed) return
        isConcealed = hidden
        if (hidden) {
            tracking = false; seeking = false
            cancelBarTap()
            pendingTap?.let { removeCallbacks(it) }; pendingTap = null
        }
        concealS.target = if (hidden) 0f else 1f
        settled = false
        kick()
        publishTouchableRegion()
    }

    /**
     * Screen off or the keyguard showing: the island goes away at once, with no fade, so nothing
     * can ever be seen over the lock screen. Unlocking hands it back to the conceal spring.
     */
    fun setScreenHidden(hidden: Boolean) {
        if (hidden == screenHidden) return
        screenHidden = hidden
        if (hidden) {
            tracking = false; seeking = false
            cancelBarTap()
            pendingTap?.let { removeCallbacks(it) }; pendingTap = null
            concealS.snap(0f)
            barFade.snap(0f)
            ringFade.snap(0f)
        } else if (!isConcealed) {
            // Unlocked: the island comes back unless something else hides it.
            concealS.target = 1f
            settled = false
            kick()
        }
        publishTouchableRegion()
        invalidate()
    }

    private var sawStatusBar = false
    private var lastFullscreen: Boolean? = null
    private fun reportFullscreen(full: Boolean) {
        if (lastFullscreen == full) return
        lastFullscreen = full
        callbacks?.onFullscreenChanged(full)
    }

    private fun updateAnchor() {
        // Cut into the screen: flush with the top edge, filling the status bar band.
        baseTop = max(0f, dp(fit.offsetY)) / fit.scale
        if (!isAbsorbing) topS.target = topFor(presentation, activity)
    }

    // Shape. Same interpolating springs as Sources/IslandUI (Skip / SwiftUI).
    private val widthS = Spring(dp(104f), IslandMotion.SHAPE_K, IslandMotion.WIDTH_DAMPING_RATIO, 0.5f)
    private val heightS = Spring(dp(32f), IslandMotion.SHAPE_K, IslandMotion.HEIGHT_DAMPING_RATIO, 0.5f)
    private val radiusS = Spring(dp(16f), IslandMotion.SHAPE_K, IslandMotion.RADIUS_DAMPING_RATIO, 0.5f)
    private val topS = Spring(baseTop, IslandMotion.SHAPE_K, 0.86f, 0.5f)
    private val centerS = Spring(resources.displayMetrics.widthPixels / 2f / fit.scale, IslandMotion.SHAPE_K, IslandMotion.CENTER_DAMPING_RATIO, 0.5f)
    // Content and gesture feedback
    private val expandedA = Spring(0f, IslandMotion.CONTENT_IN_K, 1f, 0.004f)
    private val compactA = Spring(0f, IslandMotion.CONTENT_IN_K, 1f, 0.004f)
    // Stiffer press so the squish lands on the finger's first frame.
    private val pressS = Spring(1f, 760f, 0.62f, 0.0008f)
    private val stretchS = Spring(0f, 360f, 0.62f, 0.5f)
    private val absorbS = Spring(0f, 120f, 1f, 0.004f)
    // Wake/unlock intro: 0 = hidden dot, 1 = fully present
    private val introS = Spring(1f, 160f, 0.7f, 0.002f)
    // 1 = shown, 0 = tucked away (fullscreen media)
    private val concealS = Spring(1f, 230f, 0.9f, 0.003f)
    // Sheen that sweeps across the pill once the intro lands
    private var sheenStart = 0L
    // While the intro's first stage (dot -> circle) runs, show() must not widen the shape yet.
    private var introHoldUntil = 0L
    private val introWiden = Runnable { widenIntro() }
    private val shapeSprings = listOf(widthS, heightS, radiusS, topS, centerS)
    // Detached minimal circles: scale in from the pill's edge and spring back when they leave.
    private val minimalS = Spring(0f, IslandMotion.SHAPE_K, IslandMotion.EXPAND_DAMPING_RATIO, 0.004f)
    // A swapped-out activity flies from the pill into its new circle.
    private val outgoingS = Spring(0f, 260f, 1f, 0.004f)
    // Horizontal carry between activities: follows the finger with rubber-band resistance.
    private val cycleS = Spring(0f, 300f, 0.85f, 0.4f)
    private val velocityTracker = VelocityTracker.obtain()
    // Haptics behind an interface: a recording fake can assert the pattern off-device.
    private val viewHaptics by lazy { ViewHaptics(this) }
    internal var hapticsOverride: Haptics? = null
    private val feedback: Haptics get() = hapticsOverride ?: viewHaptics
    // Drag-to-expand progress, 0 = pill, 1 = card. Snapped to the finger, committed on release.
    private var dragExpand = 0f
    // RenderEffect is immutable; cache by quantised radius so entry does not allocate per frame.
    private var blurCachedRadius = -1f
    // Where the shape was last drawn, so a frame can invalidate only old ∪ new bounds.
    private val lastDrawnRect = RectF()
    private val invalidateRect = RectF()
    private var drawMs = 0f
    private var outgoing: LiveActivity? = null
    private var contentNode: RenderNode? = null
    // A swapped activity (and Reduce Motion) crossfades the outgoing content under the incoming.
    private var prevActivity: LiveActivity? = null
    private var prevPresentation = Presentation.IDLE
    private var swapFade = false
    // A new cover fades in under the old one on a track change: the art cross-fades, never cuts.
    private var prevArt: Bitmap? = null
    private val artFade = Spring(1f, MotionSpecs.artFade.stiffness(), MotionSpecs.artFade.dampingRatio(), 0.004f)
    private val springs = listOf(
        widthS, heightS, radiusS, topS, centerS, expandedA, compactA,
        pressS, stretchS, absorbS, introS, concealS, minimalS, outgoingS, cycleS, stackS, ringFade, barFade, tintMix,
        artFade,
    )
    // Content trails the shell: out before the shape shrinks, in 150 ms after a 60 ms beat.
    private var contentShownAt = 0L

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val washFadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var washFade: LinearGradient? = null
    private var washFadeTop = Float.NaN
    private var washFadeBottom = Float.NaN
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    // System type, at the sizes the status bar and notification shade use: 16 sp medium titles,
    // 14 sp body, 12 sp labels and the 28 sp clock.
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = sp(16f) }
    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular; textSize = sp(14f) }
    private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = sp(12f) }
    // Compact pill type matches the status bar: 13 sp medium value, 13 sp regular label, one baseline.
    private val statusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = sp(13f) }
    private val statusNumberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = medium; fontFeatureSettings = "tnum"; textSize = sp(13f)
    }
    private val statusLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular; textSize = sp(13f) }
    private val bigPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = sp(28f) }
    private val letterPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    // Timer digits: tabular figures so the numbers don't wobble as they tick.
    private val digitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; fontFeatureSettings = "tnum"; textSize = sp(14f) }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arcRect = RectF()

    // Timer live state: rolling digits and the ring's total duration per timer
    private var rollKey: String? = null
    private var rollText = ""
    private var rollPrev = ""
    private var rollAt = 0L
    private val timerTotals = HashMap<String, Long>()

    private val rect = RectF()
    private val hit = RectF()
    private val clip = Path()
    private val iconPath = Path()
    private val matrix = Matrix()
    private val shaders = WeakHashMap<Bitmap, BitmapShader>()
    private val phoneIcon = context.getDrawable(android.R.drawable.ic_menu_call)?.mutate()

    // Hit-test geometry captured while drawing
    private var barLeft = 0f
    private var barRight = 0f
    private var barY = -1000f
    private val actionHits = ArrayList<Pair<RectF, IslandAction>>()
    // Speaker and mute do not fire a PendingIntent, so they keep their own hit list.
    private val audioHits = ArrayList<Pair<RectF, CallControl>>()
    private var pressedAudio: CallControl? = null
    // Rects for [actionHits], reused across frames so a live card draws without allocating.
    private val hitPool = ArrayList<RectF>()
    private var hitPoolIndex = 0

    private fun hitRect(l: Float, t: Float, r: Float, b: Float): RectF {
        val rect = if (hitPoolIndex < hitPool.size) hitPool[hitPoolIndex]
        else RectF().also { hitPool.add(it) }
        hitPoolIndex++
        rect.set(l, t, r, b)
        return rect
    }

    // Touch state
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var tracking = false
    private var dragging = false
    private var seeking = false
    private var seekFraction = 0f
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private var circleDownAt = 0L

    /** A press and hold: swallow it whole. No stack, no card, nothing from the system. */
    private fun swallowHold(where: String): Boolean {
        cancelBarTap()
        holdsConsumed++
        if (debuggable) android.util.Log.d("DDIsland", "$where hold consumed: no stack, no assistant")
        return true
    }

    private fun cancelBarTap() {
        barTapTimeout?.let { barHandler.removeCallbacks(it) }
        barTapTimeout = null
        barTap.reset()
    }

    /**
     * Tap timing on the bar: one tap opens the card once the double-tap window has passed, two
     * quick taps open the stack list at once. The first tap never fires the card when a second
     * tap follows, so the two actions never overlap.
     */
    private fun onBarTap(x: Float, y: Float) {
        barTapTimeout?.let { barHandler.removeCallbacks(it) }
        barTapTimeout = null
        when (barTap.onTap(SystemClock.uptimeMillis(), x, y, dp(IslandBarTap.DOUBLE_TAP_SLOP_DP))) {
            IslandBarTap.Action.STACK -> {
                feedback.firm()
                callbacks?.onStackRequest()
            }
            IslandBarTap.Action.WAIT -> {
                val r = Runnable {
                    barTapTimeout = null
                    if (barTap.onTimeout(SystemClock.uptimeMillis()) == IslandBarTap.Action.CARD) {
                        if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                        else callbacks?.onExpandRequest()
                    }
                }
                barTapTimeout = r
                barHandler.postDelayed(r, IslandBarTap.DOUBLE_TAP_WINDOW_MS + 20L)
            }
            else -> Unit
        }
    }

    // Double tap: a second tap within the window toggles expand/collapse instead of opening.
    // Kept short so a single tap still feels immediate.
    private val doubleTapMs = ViewConfiguration.getDoubleTapTimeout().toLong().coerceIn(160L, 210L)
    private var lastTapAt = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var pendingTap: Runnable? = null

    // Cached glow shader (rebuilding a RadialGradient every frame churns the GC)
    private var glowShader: RadialGradient? = null
    private var glowColor = 0
    private var glowRadius = 0f

    // Frame loop
    private var running = false
    private var delayedFrame = false
    private var lastFrame = 0L
    private var settled = true

    /** Reading order: RTL flips which slot is leading and which is trailing. */
    private val mirrored: Boolean get() = layoutDirection == LAYOUT_DIRECTION_RTL

    private var lastDescAt = 0L

    init {
        isClickable = true
        isFocusable = false
        // Live clocks change the description; polite keeps TalkBack from interrupting the user.
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        refreshContentDescription()
        // Pre-Android 11 fallback: legacy flag still reports when the foreground app hides the status bar.
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 30) setOnSystemUiVisibilityChangeListener { flags ->
            if (anchorToCutout) reportFullscreen(flags and View.SYSTEM_UI_FLAG_FULLSCREEN != 0)
        }
    }

    // ---------------------------------------------------------------- public API

    fun show(next: LiveActivity?, nextPresentation: Presentation, absorb: Boolean = false) {
        val p = if (next == null) Presentation.IDLE else nextPresentation
        val previousActivity = activity
        val previousKey = activity?.key
        val previousMode = activity?.mode
        val previousPresentation = presentation
        if (activity?.key != next?.key || presentation != p) {
            pendingTap?.let { removeCallbacks(it) }; pendingTap = null
        }
        activity = next
        prepareIdentity(next, previousActivity)
        presentation = p
        // Nothing waits beside a resting or empty island.
        if (next == null && stackCount != 0) {
            stackCount = 0
            stackS.target = 0f
        }
        if (next == null) {
            stackList = null
            pressedAction = null; pressedMedia = null; pressedRow = null
        }
        refreshContentDescription()
        // Keep the bar and camera ring in step with the activity even while the intro holds the
        // shape: an activity that arrives mid-intro must not leave them hidden after the intro.
        updateBarRing(next, p)
        // Mid-intro: the widen stage picks up the latest state itself.
        if (!absorb && SystemClock.uptimeMillis() < introHoldUntil) return
        if (introS.value < 0.001f && introS.target == 0f) return
        if (introHoldUntil == 0L && !sheenActive() && !isAbsorbing) restoreShapeSprings()
        val spec = specFor(p, next)
        // Liquid direction: a bigger shape opens on a soft spring with a small bounce, a smaller
        // one folds back quicker and flatter, like iOS.
        applyShapeSprings(expanding = spec.w * spec.h >= widthS.target * heightS.target)
        minimalS.target = if ((p == Presentation.COMPACT || p == Presentation.CIRCLE) &&
            detached.isNotEmpty()) 1f else 0f
        if (previousPresentation != p) cycleS.snap(0f)
        if (p != Presentation.COMPACT) dragExpand = 0f
        if (previousPresentation != p || previousKey != next?.key || previousMode != next?.mode) {
            restartContentGate()
            // A different activity inside the same card cross-fades instead of cutting.
            swapFade = !reduceMotion && previousActivity != null && next != null &&
                previousKey != next.key && previousPresentation == p
            if ((reduceMotion || swapFade) && previousActivity != null) {
                prevActivity = previousActivity
                prevPresentation = previousPresentation
            }
        }
        // Tapping a detached circle swaps it into the pill: the old pill flies into that slot.
        val swapped = previousPresentation == Presentation.COMPACT && p == Presentation.COMPACT &&
            previousActivity != null && next != null && next.key != previousActivity.key &&
            detached.any { it.key == previousActivity.key }
        if (swapped) {
            outgoing = previousActivity
            if (reduceMotion) outgoingS.snap(0f) else { outgoingS.snap(1f); outgoingS.target = 0f }
        }
        // A new cover cross-fades under the old one; the card itself does not move for it.
        val nextArt = next?.artwork
        if (nextArt != null && previousActivity?.artwork != null && previousActivity.artwork !== nextArt &&
            previousActivity.mode == next.mode
        ) {
            if (reduceMotion) {
                prevArt = null
                artFade.snap(1f)
            } else {
                prevArt = previousActivity.artwork
                artFade.snap(0f)
                artFade.target = 1f
            }
        }

        if (absorb && next != null && !gestureBarActive()) {
            removeCallbacks(introWiden); introHoldUntil = 0L; introS.snap(1f)
            val dm = resources.displayMetrics
            widthS.snap(dm.widthPixels * 0.84f)
            heightS.snap(dm.heightPixels * 0.58f)
            radiusS.snap(dp(46f))
            topS.snap(dm.heightPixels * 0.2f)
            absorbS.snap(1f)
            compactA.snap(0f)
            expandedA.snap(0f)
            shapeSprings.forEach { it.stiffness = 120f; it.dampingRatio = 0.82f }
        }
        widthS.target = spec.w
        heightS.target = spec.h
        radiusS.target = spec.r
        centerS.target = spec.cx
        topS.target = topFor(p, next)
        absorbS.target = 0f
        // (bar and ring targets are set by updateBarRing above)
        setContentTargets(p)
        if (reduceMotion) {
            // Crossfade only: the shell lands immediately, content still fades via the gate.
            shapeSprings.forEach { it.snap(it.target) }
            minimalS.snap(minimalS.target)
            compactA.snap(compactA.target)
            expandedA.snap(expandedA.target)
            outgoingS.snap(0f)
        }
        settled = false
        kick()
        publishTouchableRegion()
    }

    /** Fills [out] with the only parts of the bar window that may take touches. */
    internal fun fillTouchableRegion(out: Region): Boolean {
        out.setEmpty()
        if (!gestureBarActive()) return false
        // On the lock screen or with the screen off, no part of the bar takes a touch.
        if (screenHidden) return true
        if (isConcealed) return true
        updateGestureGeometry()
        // Nothing on the bar is interactive without an activity.
        if (activity == null) return true
        // The open card fills the window, so the whole window stays touchable.
        if (presentation == Presentation.EXPANDED) return false
        // Compact: the bar's own small box takes touches, never the space around it.
        addTouchRect(out, gestureBarHit)
        return true
    }

    private fun addTouchRect(out: Region, r: RectF) {
        if (r.isEmpty) return
        touchRegionRect.set(
            floor(r.left).toInt(), floor(r.top).toInt(),
            ceil(r.right).toInt(), ceil(r.bottom).toInt(),
        )
        out.union(touchRegionRect)
    }

    internal fun fillTouchableRegionForTest(out: Region): Boolean = fillTouchableRegion(out)

    /** Publishes the bar's touchable region; the rest of its window lets touches through. */
    internal fun publishTouchableRegion() {
        val restricted = fillTouchableRegion(touchRegion)
        IslandTouchRegion.publish(this, if (restricted) touchRegion else null)
    }

    /** Bar and camera ring follow the live activity, independent of the intro stage. */
    private fun updateBarRing(next: LiveActivity?, p: Presentation) {
        ringFade.target = if (ringModeActive() && p == Presentation.COMPACT && next != null) 1f else 0f
        if (next != null) lastRingActivity = next
        barFade.target = if (gestureBarActive() && next != null) 1f else 0f
        if (next != null) lastBarActivity = next
        if (reduceMotion) {
            ringFade.snap(ringFade.target)
            barFade.snap(barFade.target)
        }
    }

    /** Content fades in slowly once the shape has room, and fades out fast so it never squashes. */
    private fun setContentTargets(p: Presentation) {
        updateStackTarget()
        expandedA.target = if (p == Presentation.EXPANDED) 1f else 0f
        expandedA.stiffness = if (p == Presentation.EXPANDED) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
        val compactish = p == Presentation.COMPACT || p == Presentation.CIRCLE || p == Presentation.BAR
        compactA.target = if (compactish) 1f else 0f
        compactA.stiffness = if (compactish) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
    }

    /** Screen went off: collapse into an invisible dot so the next wake can grow out of it. */
    fun hideForIntro() {
        if (!IslandGestureBar.introAllowed(gestureBarActive())) {
            finishTouch()
            removeCallbacks(introWiden)
            introHoldUntil = 0L
            introS.snap(1f)
            return
        }
        Choreographer.getInstance().removeFrameCallback(this)
        running = false; delayedFrame = false; lastFrame = 0L
        tracking = false; seeking = false
        cancelBarTap()
        pendingTap?.let { removeCallbacks(it) }; pendingTap = null
        pressS.snap(1f); stretchS.snap(0f); absorbS.snap(0f)
        removeCallbacks(introWiden)
        introHoldUntil = 0L
        introS.snap(0f)
        widthS.snap(dp(10f)); heightS.snap(dp(10f)); radiusS.snap(dp(5f))
        centerS.snap(cameraCenter())
        topS.snap(baseTop + dp(12f))
        compactA.snap(0f); expandedA.snap(0f); minimalS.snap(0f)
        ringFade.snap(0f); barFade.snap(0f)
        contentShownAt = 0L
        sheenStart = 0L
        invalidate()
    }

    /**
     * Wake / unlock animation, in two stages:
     *  1. a dot appears in the camera hole and pops into a circle,
     *  2. the circle stretches sideways into the pill with a soft overshoot, content fades in
     *     and a sheen sweeps across.
     */
    fun playIntro() {
        if (!IslandGestureBar.introAllowed(gestureBarActive())) {
            introS.snap(1f)
            introHoldUntil = 0L
            show(activity, presentation)
            kick()
            return
        }
        if (isAbsorbing) return
        hideForIntro()
        val geoSpec = specFor(presentation, activity)
        val d = min(geoSpec.h, dp(34f))
        val spring = MotionSpecs.intro
        shapeSprings.forEach { it.tune(spring.responseS, spring.bounce) }
        widthS.target = d; heightS.target = d; radiusS.target = d / 2f
        centerS.target = cameraCenter()
        topS.target = topFor(presentation, activity)
        introS.target = 1f
        introHoldUntil = SystemClock.uptimeMillis() + INTRO_HOLD_MS
        postDelayed(introWiden, INTRO_HOLD_MS)
        settled = false
        kick()
    }

    private fun widenIntro() {
        if (!IslandGestureBar.introAllowed(gestureBarActive())) {
            introHoldUntil = 0L
            return
        }
    introHoldUntil = 0L
    val spec = specFor(presentation, activity)
    val expand = MotionSpecs.expand
    widthS.tune(expand.responseS, expand.bounce)
    heightS.tune(expand.responseS, expand.bounce)
    radiusS.tune(expand.responseS, expand.bounce)
    centerS.tune(expand.responseS, expand.bounce)
    topS.tune(expand.responseS, expand.bounce)
        widthS.target = spec.w; heightS.target = spec.h; radiusS.target = spec.r
        centerS.target = spec.cx
        topS.target = topFor(presentation, activity)
        setContentTargets(presentation)
        updateBarRing(activity, presentation)
        sheenStart = SystemClock.uptimeMillis() + 300L
        settled = false
        kick()
    }

    /** The calm rest spring, used once a shape has landed and between gestures. */
    private fun restoreShapeSprings() {
        val spec = MotionSpecs.shapeRest
        shapeSprings.forEach { it.tune(spec.responseS, spec.bounce) }
    }

    /**
     * One spring clock for every shape change, so the card and the pill it falls back to look like
     * the same object. Only the direction differs: opening carries a small bounce and takes a soft
     * beat, closing is quicker and flatter ([IslandLiquid]).
     */
    private fun applyShapeSprings(expanding: Boolean = true) {
        val timing = IslandLiquid.shape(expanding)
        shapeSprings.forEach { it.tune(timing.responseS, timing.bounce) }
    }

    private fun restartContentGate() {
        contentShownAt = SystemClock.uptimeMillis() + IslandMotion.CONTENT_IN_DELAY_MS
    }

    /**
     * 0 → 1 over CONTENT_IN_MS once the delay has passed; 1 when no gate is running. The curve is
     * eased at both ends, so content flows in after the shape and never pops in at full speed.
     */
    private fun contentGateAlpha(): Float {
        if (contentShownAt == 0L) return 1f
        val t = (SystemClock.uptimeMillis() - contentShownAt) / IslandMotion.CONTENT_IN_MS
        return IslandLiquid.ease(t)
    }

    private fun contentGateActive(): Boolean =
        contentShownAt != 0L && SystemClock.uptimeMillis() < contentShownAt + IslandMotion.CONTENT_IN_MS

    /** Pixel size the overlay window needs for the current target state. */
    /** Where the shell is right now, in view pixels, for main's onboarding highlight. */
    fun islandBounds(out: RectF) {
        if (gestureBarActive()) {
            updateGestureGeometry()
            out.set(gestureBarRect)
            if (activity != null && heightS.value > dp(12f)) {
                val card = RectF().also(::gestureCardNow)
                out.union(card)
            }
            if (out.isEmpty) out.set(gestureBarHit)
            return
        }
        val half = widthS.value / 2f
        val center = centerS.value
        out.set(center - half, topS.value, center + half, topS.value + heightS.value)
    }

    fun windowSizeFor(next: LiveActivity?, p: Presentation): Pair<Int, Int> {
        // The gesture bar sits at the bottom edge, so its window covers the screen. Touches
        // outside the handle and card pass through through the window touch region.
        if (gestureBarActive()) {
            // A bottom-anchored window just big enough for the bar, handle and card. The window
            // is fitted above the navigation bar, so its bottom edge is the visible anchor.
            // Touches outside it fall through, so apps and the system gesture area are not blocked.
            val dm = resources.displayMetrics
            val expanded = next != null && p == Presentation.EXPANDED
            val cardW = if (expanded) gestureCardWidth() else 0f
            val cardH = if (expanded) gestureCardHeight(next, p) else dp(IslandGestureBar.COMPACT_CARD_DP)
            val wPx = IslandGestureBar.windowWidthPx(cardW, density)
            val hPx = IslandGestureBar.windowHeightPx(cardH, density)
            return Pair(
                (min(wPx, dm.widthPixels / fit.scale) * fit.scale).toInt().coerceAtLeast(1),
                (min(hPx, dm.heightPixels / fit.scale) * fit.scale).toInt().coerceAtLeast(1),
            )
        }
        val effective = if (next == null) Presentation.IDLE else p
        val slack = if (activity == null) dp(14f) else dp(30f)
        // Ring mode: the compact window only has to cover the ring plus its 48 dp hit area.
        if (ringModeActive() && (next == null || p == Presentation.COMPACT)) {
            val g = ringGeometry()
            val hit = max(g.outer * 2f, dp(48f))
            val bottom = g.cy + hit / 2f
            return Pair(resources.displayMetrics.widthPixels, ((bottom + slack) * fit.scale).toInt())
        }
        val spec = specFor(effective, next)
        // A fixed horizontal origin avoids one-frame jumps when WindowManager relayouts.
        // Keep the idle slack tiny: the window eats touches wherever it covers, so a tall
        // idle window would deaden a strip of the screen under the island. With an activity
        // shown the strip is a deliberate gesture inset: SystemUI owns the status-bar gesture
        // zone, so a pull-down that starts on (or just under) the pill must stay inside our
        // window for the whole drag instead of being handed to the system mid-gesture.
        return Pair(
            resources.displayMetrics.widthPixels,
            ((baseTop + spec.h + slack) * fit.scale).toInt(),
        )
    }

    val isAbsorbing: Boolean get() = absorbS.value > 0.002f

    // ---------------------------------------------------------------- layout specs

    private data class Spec(val w: Float, val h: Float, val r: Float, val cx: Float)

    /** Idle pill hugs the sensor; compact and expanded stay between the corner glyphs. */
    private fun idleWidth() =
        min(IslandMotion.idleWidth(resources.displayMetrics.widthPixels.toFloat(), density, cutoutWidth) / fit.scale, maxWidth())

    /** Apple's 52.33 pt leading/trailing slot, one per end of the compact pill. */
    private fun compactSlot() =
        IslandMotion.compactSlotWidth(resources.displayMetrics.widthPixels.toFloat(), density) / fit.scale

    /** Pill/circle footprint for the current number of detached activities. */
    private fun layout(): IslandMotion.IslandLayout {
        val dm = resources.displayMetrics
        // Landscape with little vertical room: limited width, per Apple's height rule.
        val constrained = dm.widthPixels > dm.heightPixels &&
            dm.heightPixels / density < IslandMotion.HEIGHT_CONSTRAINED_DP
        val l = IslandMotion.islandLayout(
            dm.widthPixels.toFloat(), density, detached.size, fit.pillWidth, constrained
        )
        return if (l.limited) l else l.copy(pillWidth = min(l.pillWidth, maxWidth() * fit.scale))
    }

    private fun expandedWidth() =
        min(IslandMotion.expandedWidth(resources.displayMetrics.widthPixels.toFloat(), density) / fit.scale,
            expandedMaxWidth())

    private fun screenCenter() = resources.displayMetrics.widthPixels / 2f / fit.scale

    private fun cameraCenter(): Float {
        val viewX = if (anchorToCutout && fit.alignCamera) cameraX ?: (resources.displayMetrics.widthPixels / 2f)
        else resources.displayMetrics.widthPixels / 2f
        return (viewX + dp(fit.offsetX)) / fit.scale
    }

    private fun visibleActions(a: LiveActivity) = a.actions.take(3)

    private fun specFor(p: Presentation, a: LiveActivity?): Spec {
        val band = bandHeight()
        if (gestureBarActive()) {
            if (p == Presentation.EXPANDED && a != null) {
                return Spec(gestureCardWidth(), gestureCardHeight(a, p), dp(28f), viewCenter())
            }
            // Compact in this style is the bar: the card grows out of it and shrinks back.
            return Spec(dp(40f), dp(10f), dp(5f), viewCenter())
        }
        if (p == Presentation.IDLE || a == null) {
            return Spec(idleWidth(), band, band / 2f, cameraCenter())
        }
        if (p == Presentation.CIRCLE) {
            val l = layout()
            val s = (if (l.limited) l.circleSize else dp(IslandMotion.MINIMAL_SIZE_DP)) / fit.scale
            return Spec(s, s, s / 2f, cameraCenter())
        }
        if (p == Presentation.BAR) {
            val l = layout()
            val w = if (l.limited) l.circleSize / fit.scale
            else min(IslandMotion.compactWidth(
                resources.displayMetrics.widthPixels.toFloat(), density, fit.pillWidth
            ) / fit.scale, maxWidth())
            return Spec(w, band, band / 2f, cameraCenter())
        }
        if (p == Presentation.COMPACT) {
            // Camera ring: the compact shell starts as the ring around the cutout and grows
            // out of it into the card on expand.
            if (ringModeActive()) {
                val g = ringGeometry()
                val d = g.outer * 2f
                return Spec(d, d, g.outer, g.cx)
            }
            val l = layout()
            // Detached activities contract the pill; a cramped row falls back to a 28 pt circle.
            val w = min(l.pillWidth / fit.scale, maxWidth())
            val h = if (l.limited) l.circleSize / fit.scale else band
            return Spec(w, h, h / 2f, cameraCenter())
        }
        // The expanded card keeps the collapsed capsule's radius and grows with the spring.
        // It stays flush with the top edge; every card's height is the status band plus its
        // content, and the content is drawn below the band so the system clock and icons never
        // overlap text or controls.
        val w = expandedWidth()
        val r = capsuleRadius()
        stackList?.takeIf { p == Presentation.EXPANDED }?.let { items ->
            return Spec(w, band + dp(52f + 56f * items.size), r, screenCenter())
        }
        return when (a.mode) {
            IslandMode.MUSIC -> Spec(w, band + dp(176f), r, screenCenter())
            IslandMode.CALL -> Spec(w, band + callCardHeight(a), r, screenCenter())
            IslandMode.MESSAGE -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 100f else 148f), r, screenCenter())
            IslandMode.CHARGING -> Spec(w, band + dp(112f), r, screenCenter())
            // The peek is digits + ring only; with actions the island grows to a three-button card.
            IslandMode.TIMER -> Spec(
                w,
                band + dp(if (visibleActions(a).isEmpty()) 112f else 190f),
                r,
                screenCenter(),
            )
            // Capture cards carry a clock plus an optional stop button, so they need the taller band.
            IslandMode.RECORDING, IslandMode.VOICE_MEMO ->
                Spec(w, band + dp(if (visibleActions(a).isEmpty()) 112f else 160f), r, screenCenter())
            // System cards: two text rows and one bar; the scorecard and home card need more room.
            IslandMode.LIVE -> Spec(w, band + dp(when {
                a.scoreboard != null -> 148f
                visibleActions(a).isNotEmpty() -> 168f
                else -> 124f
            }), r, screenCenter())
            IslandMode.HOME -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 112f else 176f), r, screenCenter())
            IslandMode.DOWNLOAD -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 104f else 168f), r, screenCenter())
            IslandMode.ORDER -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 144f else 200f), r, screenCenter())
            IslandMode.NAVIGATION -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 112f else 168f), r, screenCenter())
            IslandMode.ALARM -> Spec(w, band + dp(if (visibleActions(a).isEmpty()) 112f else 168f), r, screenCenter())
            IslandMode.DEVICE, IslandMode.RINGER, IslandMode.EVENT,
            IslandMode.TORCH, IslandMode.SLEEP, IslandMode.HOTSPOT ->
                Spec(w, band + dp(IslandMotion.EXPANDED_MIN_HEIGHT_DP), r, screenCenter())
            else -> Spec(w, band + dp(IslandMotion.EXPANDED_MIN_HEIGHT_DP), r, screenCenter())
        }
    }

    // ---------------------------------------------------------------- frame loop

    private fun kick() {
        if (delayedFrame) {
            Choreographer.getInstance().removeFrameCallback(this)
            delayedFrame = false
            running = false
        }
        if (running) return
        running = true
        lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        delayedFrame = false
        if (!isAttachedToWindow || !isShown) { running = false; lastFrame = 0L; return }
        val dt = if (lastFrame == 0L) 1f / 60f else (frameTimeNanos - lastFrame) / 1_000_000_000f
        lastFrame = frameTimeNanos
        var rest = true
        for (s in springs) {
            s.step(dt)
            if (!s.isAtRest) rest = false
        }
        onShape?.invoke(shapeHeight)
        if (outgoing != null && outgoingS.isAtRest) outgoing = null
        if (prevArt != null && artFade.isAtRest && artFade.value >= 0.999f) prevArt = null
        if (traceMotion) {
            android.util.Log.d(
                "DDMotion",
                "${SystemClock.uptimeMillis()} ${widthS.value} ${heightS.value} " +
                    "${centerS.value} ${topS.value} ${contentGateAlpha()} ${compactA.value} " +
                    "${expandedA.value} ${minimalS.value} ${cycleS.value} ${stretchS.value}",
            )
            // Frame cost and cadence: the emulator's floor is visible here, not in the counts.
            android.util.Log.d("DDFrame", "${SystemClock.uptimeMillis()} ${dt * 1000f} $drawMs")
        }
        invalidateFrame()
        if (rest && !settled && !tracking) {
            settled = true
            restoreShapeSprings()
            callbacks?.onSettled()
        }
        if (contentShownAt != 0L && !contentGateActive()) contentShownAt = 0L
        val continuous = continuousDelay()
        when {
            !rest || tracking || sheenActive() || contentGateActive() -> Choreographer.getInstance().postFrameCallback(this)
            continuous != null -> {
                lastFrame = 0L; delayedFrame = true
                Choreographer.getInstance().postFrameCallbackDelayed(this, continuous)
            }
            else -> running = false
        }
    }

    private fun sheenActive(): Boolean {
        if (sheenStart == 0L) return false
        val t = SystemClock.uptimeMillis() - sheenStart
        if (t > SHEEN_MS) { sheenStart = 0L; return false }
        return true
    }

    /** Waveforms and clocks keep redrawing even when the shape is at rest. */
    private fun continuousDelay(): Long? {
        val a = activity ?: return null
        if (presentation == Presentation.IDLE) return null
        // Nothing of the island is on screen (keyguard, fullscreen video, window hidden): every
        // pixel this loop would draw is clipped away, so it must not keep waking. The wave is a
        // function of the clock, so it resumes at the right phase the moment the shape reappears.
        if (!isShown || concealS.value < 0.01f) return null
        if (gestureBarActive()) {
            if (gestureBarFraction(a) == null) return 50L
            if (a.mode == IslandMode.MUSIC && a.isPlaying) return 50L
        }
        return when {
            a.mode == IslandMode.MUSIC && a.isPlaying -> 16L
            // The recording meter animates, so it needs more than one wake per second.
            a.mode == IslandMode.VOICE_MEMO -> 100L
            a.mode == IslandMode.CALL -> 33L
            a.clockBaseElapsed != null && a.pausedTimerMs == null -> {
                // Smooth frames while a digit rolls, otherwise wake exactly at the next second.
                if (rollAt != 0L && SystemClock.uptimeMillis() - rollAt < ROLL_MS) return 16L
                val ms = a.clockMs() ?: return null
                if (a.chronometerCountDown && ms == 0L) return null
                ClockTimeline.nextTick(ms, a.chronometerCountDown).coerceIn(16L, 1000L)
            }
            else -> null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        kick()
        publishTouchableRegion()
    }

    /**
     * Gesture bar geometry is measured from the bottom edge, so a bottom-anchored window that
     * changes size keeps the island in the same place on screen.
     */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (!gestureBarActive() || oldw <= 0 || oldh <= 0) return
        // Geometry follows the bottom anchor directly; never snap moving springs on relayout.
        updateGestureGeometry()
        publishTouchableRegion()
        invalidate()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) kick()
    }

    override fun onDetachedFromWindow() {
        finishTouch()
        cancelBarTap()
        pendingTap?.let { removeCallbacks(it) }; pendingTap = null
        removeCallbacks(introWiden); introHoldUntil = 0L
        Choreographer.getInstance().removeFrameCallback(this)
        running = false
        super.onDetachedFromWindow()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        var navChanged = false
        if (Build.VERSION.SDK_INT >= 30) {
            val top = insets.getInsets(WindowInsets.Type.statusBars()).top
            if (top > 0) statusBarInset = top.toFloat()
            val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            if (nav != gestureNavInset.toInt()) {
                gestureNavInset = nav.toFloat()
                navChanged = true
            }
        }
        if (anchorToCutout && Build.VERSION.SDK_INT >= 28) {
            val dm = resources.displayMetrics
            val cut = insets.displayCutout?.boundingRects
                ?.filter { it.top <= dp(2f) && it.bottom > it.top && it.bottom < dp(120f) }
                ?.minByOrNull { abs(it.exactCenterX() - dm.widthPixels / 2f) }
            if (cut != null) {
                cutoutTop = cut.top.toFloat()
                cutoutBottom = cut.bottom.toFloat()
                cutoutWidth = cut.width().toFloat()
                cameraX = cut.exactCenterX()
            } else {
                // No cutout on the top edge (landscape, or a phone with no camera hole):
                // the island falls back to the pill, never the ring.
                cutoutTop = 0f
                cutoutBottom = 0f
                cutoutWidth = 0f
                cameraX = null
            }
            if (Build.VERSION.SDK_INT >= 31) {
                val tl = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0
                val tr = insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
                cornerRadius = max(tl, tr).toFloat()
            }
            updateAnchor()
            if (!gestureBarActive()) show(activity, presentation)
            kick()
        }
        if (navChanged && features.islandStyle == IslandStyle.GESTURE_BAR) {
            // Visibility/IME insets are not navigation-mode changes or new activities.
            updateGestureGeometry()
            invalidate()
        }
        // Videos, photos and games hide the system status bar; overlays see that in their insets.
        if (anchorToCutout && Build.VERSION.SDK_INT >= 30) {
            if (gestureBarActive()) {
                // The bottom bar is nowhere near the status bar, and its bottom-anchored window
                // does not fit the status bar, so the inset says nothing about fullscreen apps.
                // Reporting it hid the bar at random on real phones; clear any stale state instead.
                reportFullscreen(false)
            } else {
                // Some windows (accessibility overlays, no-limits overlays) never see the status bar
                // at all. Only trust "hidden" after this window has seen it visible, otherwise the
                // island would stay tucked away forever.
                val visible = insets.isVisible(WindowInsets.Type.statusBars())
                if (visible) sawStatusBar = true
                reportFullscreen(sawStatusBar && !visible)
            }
        }
        return super.onApplyWindowInsets(insets)
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val started = System.nanoTime()
        drawIsland(canvas)
        drawMs = (System.nanoTime() - started) / 1_000_000f
    }

    // The liquid shell: one path and one radii array, reused every frame (no per-frame allocation).
    private val shellPath = Path()
    private val shellRadii = FloatArray(8)

    /**
     * Draws the black shell. While it moves, its edges squash a little and its corners trail the
     * change, so the shape leaves and lands like a drop of liquid instead of a box that resizes.
     * At rest it is a plain round rect, which is the cheapest thing to draw.
     */
    private fun drawShell(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, alpha: Int) {
        val w = r - l
        val h = b - t
        if (w <= 0f || h <= 0f) return
        shapePaint.color = Color.BLACK
        shapePaint.alpha = alpha
        val squash = IslandLiquid.squash(widthS.speed, heightS.speed, widthS.value, heightS.value)
        val s = abs(squash)
        if (s < 0.0015f) {
            canvas.drawRoundRect(l, t, r, b, radius, radius, shapePaint)
            drawShellRim(canvas, l, t, r, b, radius, alpha)
            return
        }
        val cx = (l + r) / 2f
        val cy = (t + b) / 2f
        val hw = w / 2f * (1f + squash)
        val hh = h / 2f * (1f - squash)
        val rad = IslandLiquid.cornerRadius(radius, h, heightS.speed).coerceAtMost(hh)
        shellRadii.fill(rad)
        shellPath.reset()
        shellPath.addRoundRect(cx - hw, cy - hh, cx + hw, cy + hh, shellRadii, Path.Direction.CW)
        canvas.drawPath(shellPath, shapePaint)
        drawShellRim(canvas, cx - hw, cy - hh, cx + hw, cy + hh, rad, alpha)
    }

    /**
     * The shell's own light: a one pixel rim and a faint wash of the activity colour, so the body
     * reads as tinted glass on the wallpaper instead of a flat cut-out. Both are fixed values, so
     * the edge stays still and never flickers.
     */
    private fun drawShellRim(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, alpha: Int) {
        val rim = (alpha * 0.18f).toInt()
        if (rim < 4 || r - l < dp(6f)) return
        val inset = dp(0.5f)
        val rr = (radius - inset).coerceAtLeast(0f)
        fillPaint.color = withAlpha(tintNow(), (alpha * 0.06f).toInt())
        canvas.drawRoundRect(l + inset, t + inset, r - inset, b - inset, rr, rr, fillPaint)
        fillPaint.style = Paint.Style.STROKE
        fillPaint.strokeWidth = dp(1f)
        fillPaint.color = withAlpha(Color.WHITE, rim)
        canvas.drawRoundRect(l + inset, t + inset, r - inset, b - inset, rr, rr, fillPaint)
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = Color.WHITE
    }

    private fun drawIsland(canvas: Canvas) {
        // Fully hidden (fullscreen video/photos): draw nothing at all.
        val conceal = concealS.value.coerceIn(0f, 1f)
        if (conceal < 0.01f || screenHidden) return
        if (gestureBarActive()) {
            drawGestureBarIsland(canvas, conceal)
            return
        }
        // Camera ring mode: idle draws nothing at all (only the system status bar shows).
        val ringMode = ringModeActive()
        val ringMix = if (ringMode) ringFade.value.coerceIn(0f, 1f) else 0f
        if (activity == null && ringMode && ringMix <= 0.01f) { ringNotchHit.setEmpty(); return }
        // The user can turn the resting pill off: then an idle island is fully invisible.
        if (activity == null && !ringMode && !features.idlePill) return
        val layered = conceal < 0.995f
        if (layered) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (conceal * 255).toInt())
        canvas.save()
        canvas.scale(fit.scale, fit.scale)
        val a = activity
        // Center is a spring, same as width/height, so idle → compact (camera)
        // does not jump. Clamp so a wide pill cannot sit off-screen.
        val cx = IslandFit.center(
            width.toFloat() / fit.scale,
            widthS.value,
            centerS.value,
            dp(4f),
        )
        val intro = introS.value.coerceIn(0f, 1f)
        val press = pressS.value
        // Hiding shrinks the island back into the camera as it fades.
        val shrink = 0.35f + 0.65f * conceal
        val w = widthS.value * press * shrink
        val h = max(dp(if (intro < 1f) 1f else 26f), heightS.value + stretchS.value) * press * (0.6f + 0.4f * conceal)
        val top = topS.value
        rect.set(cx - w / 2f, top, cx + w / 2f, top + h)
        lastDrawnRect.set(rect)
        if (traceMotion) logGeometry()
        val r = min(radiusS.value * press, h / 2f)
        val absorb = absorbS.value.coerceIn(0f, 1f)

        shapePaint.color = Color.BLACK
        val bodyAlpha = (255 * (1f - absorb * 0.3f) * min(1f, intro * 2.5f)).toInt()
        val ringCompact = ringMode && presentation == Presentation.COMPACT && a != null
        val ringIdleFade = ringMode && a == null
        // In ring mode the black shell fades as the ring fades: the card grows out of the ring
        // and never sits as a black disc over the camera cutout.
        val shellAlpha = (bodyAlpha * (if (ringMode) 1f - ringMix else 1f)).toInt()
        if (!ringCompact && !ringIdleFade) {
            // The waiting-count bubble is drawn on top of the body, attached to the pill.
            drawStack(canvas, bodyAlpha)
            drawShell(canvas, rect.left, rect.top, rect.right, rect.bottom, r, shellAlpha)
            if (features.artworkBackdrop) a?.artwork?.let { drawArtBackdrop(canvas, rect, r, it, shellAlpha) }
            drawSheen(canvas, r)
        } else {
            stackRect.setEmpty()
        }
        drawMinimal(canvas, intro)
        drawOutgoing(canvas)
        if (ringMode && (ringCompact || ringIdleFade || presentation == Presentation.EXPANDED)) {
            val ringActivity = a ?: lastRingActivity
            drawCameraRing(canvas, ringActivity, (255 * ringMix * intro).toInt(), ringMix)
        } else {
            ringNotchHit.setEmpty()
        }
        if (a == null || ringCompact) { canvas.restore(); if (layered) canvas.restore(); return }

        clip.reset()
        clip.addRoundRect(rect, r, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        val ea = expandedA.value.coerceIn(0f, 1f)
        // Glass is an expanded-only highlight: at rest the pill is pure black, no gradient or
        // translucency. The skin is the user's own wallpaper, refracted subtly inside the card.
        if (presentation == Presentation.EXPANDED && ea > 0.05f &&
            wallpaperSkin.style.enabled && wallpaperSkin.image != null && absorb < 0.06f) {
            wallpaperStage.set(0f, 0f, width / fit.scale, max(baseTop + dp(320f), rect.bottom))
            val renderer = if (LiveScreenFrames.isActive && liveScreenSkin.image != null) liveScreenSkin else wallpaperSkin
            liquidGlass.draw(canvas, wallpaperStage, rect, r, bodyAlpha, renderer,
                resizing = shapeSprings.any { !it.isAtRest } || !pressS.isAtRest ||
                    !stretchS.isAtRest || !introS.isAtRest || !concealS.isAtRest,
                highlight = true,
                quality = renderer.style.glassQuality)
        }

        val ca = compactA.value.coerceIn(0f, 1f)
        val gate = contentGateAlpha()
        // Content lands into the shell: scale up from 0.92 with a short blur that clears.
        val entering = !reduceMotion && gate < 0.999f
        if (entering) {
            canvas.save()
            val sc = 0.92f + 0.08f * gate
            canvas.scale(sc, sc, rect.centerX(), rect.centerY())
        }

        // Crossfade: a swapped activity (or Reduce Motion) fades the old content out under the
        // incoming content, so a card never looks like a slideshow.
        if (prevActivity != null && gate < 0.999f) {
            canvas.saveLayerAlpha(
                0f, 0f, width / fit.scale, height / fit.scale, ((1f - gate) * 255).toInt()
            )
            drawPrevContent(canvas, prevActivity!!, prevPresentation)
            canvas.restore()
        }
        if (gate >= 0.999f) prevActivity = null

        // Drawn verbatim into either the window canvas or a RenderNode (for the entry blur).
        fun drawContent(canvas: Canvas) {
        @Suppress("NAME_SHADOWING")
        val liveTimer = isLiveTimer(a)
        actionHits.clear()
        audioHits.clear()
        mediaHits.clear()
        stackHits.clear()
        hitPoolIndex = 0
        if (presentation == Presentation.CIRCLE) {
            drawScenarioGlyph(canvas, a, rect.centerX(), rect.centerY(), dp(18f), (255 * intro * gate).toInt())
        } else if (presentation == Presentation.BAR) {
            drawHardwareBar(canvas, a, (255 * intro * gate).toInt())
        } else if (ea > 0.01f) {
            // Nothing-inspired island stays monochrome; no coloured content glow.
            val alpha = (((ea - 0.45f) / 0.55f).coerceIn(0f, 1f) * 255 * intro * gate).toInt()
            // Content rises and scales in slightly as the shape opens, like iOS.
            val lift = (1f - ea) * dp(10f)
            val sc = 0.94f + 0.06f * ea
            val band = bandHeight()
            val cardTop = rect.top
            canvas.save()
            canvas.translate(0f, -lift)
            canvas.scale(sc, sc, rect.centerX(), cardTop + band)
            if (alpha > 2) {
                // Every expanded card draws its content below the status band in one grid:
                // header row, body row, control row. rect.top moves to the content top for the
                // draw, so all text. offsets and hit rects are in view coordinates.
                rect.top = cardTop + band
                if (stackList != null) {
                    drawStackList(canvas, alpha)
                } else {
                    drawHeaderWash(canvas, a, headerWashHeight(a), alpha)
                    when (a.mode) {
                    // Secondary elements (progress, buttons) trail the header by a beat.
                    IslandMode.MUSIC -> drawMusicExpanded(canvas, a, alpha, stagger(ea, 0.3f))
                    IslandMode.MESSAGE -> drawMessageExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                    IslandMode.CALL -> drawCallExpanded(canvas, a, alpha)
                    IslandMode.CHARGING -> drawChargingExpanded(canvas, a, alpha)
                    IslandMode.TIMER -> if (liveTimer) drawTimerExpanded(canvas, a, alpha, stagger(ea, 0.22f)) else drawGenericExpanded(canvas, a, alpha)
                    IslandMode.RECORDING -> drawRecordingExpanded(canvas, a, alpha)
                    IslandMode.VOICE_MEMO -> drawVoiceMemoExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                    IslandMode.DEVICE, IslandMode.DOWNLOAD, IslandMode.ALARM, IslandMode.RINGER,
                    IslandMode.EVENT, IslandMode.TORCH, IslandMode.SLEEP, IslandMode.HOME,
                    IslandMode.LIVE, IslandMode.NAVIGATION, IslandMode.HOTSPOT, IslandMode.ORDER ->
                        drawExtraExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                    else -> drawGenericExpanded(canvas, a, alpha)
                    }
                }
                rect.top = cardTop
            }
            canvas.restore()
        } else {
            barY = -1000f
        }
        if (ca > 0.01f && !liveTimer &&
            presentation != Presentation.CIRCLE && presentation != Presentation.BAR) {
            val alpha = (((ca - 0.42f) / 0.58f).coerceIn(0f, 1f) * 255 * gate).toInt()
            if (alpha > 2) {
                // Compact glyphs slide in from the centre as the pill widens.
                canvas.save()
                canvas.scale(1f - (1f - ca) * 0.08f, 1f, rect.centerX(), rect.centerY())
                drawCompact(canvas, a, (alpha * intro).toInt())
                canvas.restore()
            }
        }
        // The timer's ring and digits are shared between compact and expanded and morph between them.
        if (liveTimer) drawTimerMorph(canvas, a, ea, ca, intro)
        if (absorb > 0.01f) drawAbsorb(canvas, a, absorb)
        }

        val cycleShift = cycleS.value / fit.scale
        if (abs(cycleShift) > 0.5f) {
            canvas.save()
            canvas.translate(cycleShift, 0f)
        }
        if (entering && Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
            // Blur lives on a RenderNode: blurs the incoming content, not the shell.
            // Software canvases (test bitmaps, fallback hosts) skip the blur.
            val node = contentNode ?: RenderNode("island-content").also { contentNode = it }
            // Quantise to 0.25 dp so the effect is rebuilt a handful of times, not every frame.
            val blur = max(0.25f, ((1f - gate) * dp(4f) * 4f).toInt() / 4f)
            if (blur != blurCachedRadius) {
                blurCachedRadius = blur
                node.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
            }
            val rec = node.beginRecording(width, height)
            drawContent(rec)
            node.endRecording()
            canvas.drawRenderNode(node)
        } else {
            contentNode?.setRenderEffect(null)
            drawContent(canvas)
        }
        if (abs(cycleShift) > 0.5f) canvas.restore()
        if (entering) canvas.restore()
        canvas.restore()
        canvas.restore()
        if (layered) canvas.restore()
    }

    /** Soft wash of the app's colour (WhatsApp green, Spotify green, YouTube red...). */
    private fun drawGlow(canvas: Canvas, a: LiveActivity, ea: Float) {
        val color = Color.WHITE
        val radius = max(expandedWidth() * 0.75f, 1f)
        var shader = glowShader
        if (shader == null || glowColor != color || glowRadius != radius) {
            shader = RadialGradient(
                0f, 0f, radius,
                intArrayOf(withAlpha(color, 0x66), withAlpha(color, 0x14), Color.TRANSPARENT),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            glowShader = shader; glowColor = color; glowRadius = radius
        }
        matrix.reset()
        matrix.setTranslate(rect.left + dp(48f), rect.top + dp(44f))
        shader.setLocalMatrix(matrix)
        glowPaint.shader = shader
        glowPaint.alpha = (255 * ea).toInt()
        canvas.drawRect(rect, glowPaint)
        glowPaint.shader = null
        glowPaint.alpha = 255
    }

    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sheenShader: LinearGradient? = null

    private fun drawSheen(canvas: Canvas, r: Float) {
        // The glass highlight only appears while expanded, and it stays subtle.
        if (presentation != Presentation.EXPANDED) return
        if (sheenStart == 0L) return
        val t = (SystemClock.uptimeMillis() - sheenStart).toFloat() / SHEEN_MS
        if (t < 0f || t > 1f) return
        val band = dp(60f)
        val shader = sheenShader ?: LinearGradient(
            0f, 0f, band, 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(22, 255, 255, 255), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        ).also { sheenShader = it }
        val eased = 1f - (1f - t) * (1f - t) * (1f - t)
        val x = rect.left - band + (rect.width() + band) * eased
        matrix.reset(); matrix.setTranslate(x, 0f)
        shader.setLocalMatrix(matrix)
        sheenPaint.shader = shader
        sheenPaint.alpha = (255 * sin(Math.PI * t).toFloat()).toInt()
        canvas.drawRoundRect(rect, r, r, sheenPaint)
    }

    private fun headerWashHeight(a: LiveActivity): Float = when (a.mode) {
        IslandMode.MUSIC -> dp(70f)
        IslandMode.TIMER -> dp(60f)
        else -> dp(64f)
    }

    /**
     * Soft colour wash behind the card header only. Music uses the blurred album art at low
     * opacity; other activities use their quiet mode tint. The bottom fades to pure black so the
     * card body stays solid black and text keeps its contrast.
     */
    private fun drawHeaderWash(canvas: Canvas, a: LiveActivity, headerH: Float, alpha: Int) {
        if (alpha <= 2 || headerH <= 1f) return
        val l = rect.left
        val r = rect.right
        val top = rect.top
        val bottom = top + headerH
        if (r <= l || bottom <= top) return
        val tint = tintNow()
        val style = if (a.mode == IslandMode.MUSIC) ArtworkStyle.of(a.artwork) else null
        canvas.save()
        canvas.clipRect(l, top, r, bottom)
        if (style != null) {
            val sh = shaders.getOrPut(style.wash) { BitmapShader(style.wash, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            matrix.reset()
            matrix.setScale((r - l) / style.wash.width.toFloat(), headerH / style.wash.height.toFloat())
            matrix.postTranslate(l, top)
            sh.setLocalMatrix(matrix)
            washPaint.shader = sh
            washPaint.alpha = (alpha * 0.42f).toInt()
            canvas.drawRect(l, top, r, bottom, washPaint)
            washPaint.shader = null
            fillPaint.color = withAlpha(style.secondary, (alpha * 0.12f).toInt())
            canvas.drawRect(l, top, r, bottom, fillPaint)
        } else {
            fillPaint.color = withAlpha(tint, (alpha * 0.15f).toInt())
            canvas.drawRect(l, top, r, bottom, fillPaint)
        }
        if (washFade == null || washFadeTop != top || washFadeBottom != bottom) {
            washFade = LinearGradient(
                0f, top, 0f, bottom,
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.BLACK),
                floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP,
            )
            washFadeTop = top
            washFadeBottom = bottom
        }
        washFadePaint.shader = washFade
        washFadePaint.alpha = alpha
        canvas.drawRect(l, top, r, bottom, washFadePaint)
        canvas.restore()
    }

    /**
     * Compact reads like the phone's own status row: one leading glyph, a short label, and one
     * trailing value, on one baseline with status-bar type (13 sp). The camera hole stays clear:
     * the label never crosses into it.
     */
    private fun drawCompact(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val cy = rect.centerY()
        if (layout().limited) {
            // Limited width: a 28 pt circle carrying one glyph.
            drawCompactGlyph(canvas, a, rect.centerX(), cy, dp(16f), alpha)
            return
        }
        // A live timer draws its icon, digits and ring through drawTimerMorph.
        if (a.mode == IslandMode.TIMER && a.clockMs() != null) return
        val pad = max(dp(12f), rect.height() * 0.30f)
        val glyph = dp(18f)
        val gap = dp(6f)
        val baseline = cy + dp(4.6f)
        val leadX = if (mirrored) rect.right - pad - glyph / 2f else rect.left + pad + glyph / 2f
        // Music leads with the album thumb; the quiet system activities lead with their own
        // tinted glyph. Other activities keep their app icon, then the mode glyph.
        val appIcon = a.appIcon
        when {
            a.mode == IslandMode.MUSIC && a.artwork != null ->
                drawImage(canvas, a.artwork, leadX - glyph / 2f, cy - glyph / 2f, glyph, dp(4.5f), alpha)
            IslandIdentity.usesGlyph(a.mode) && a.mode != IslandMode.TIMER ->
                drawIdentityTile(canvas, a, leadX, cy, glyph, alpha)
            appIcon != null ->
                drawImage(canvas, appIcon, leadX - glyph / 2f, cy - glyph / 2f, glyph, dp(4.5f), alpha)
            a.mode == IslandMode.MUSIC && usesDots(a) -> {
                advanceDots(a)
                compactDots.drawRecord(canvas, fillPaint, leadX, cy, dp(9f), a.isPlaying, alpha)
            }
            else -> drawCompactGlyph(canvas, a, leadX, cy, glyph, alpha)
        }
        val value = compactValue(a)
        val wave = value == null && compactWave(a)
        val waveW = if (wave) dp(22f) else 0f
        val trailEdge = if (mirrored) rect.left + pad else rect.right - pad
        var trailW = waveW
        if (value != null) {
            val vp = if (compactNumber(a)) statusNumberPaint else statusPaint
            vp.textAlign = Paint.Align.LEFT
            trailW = vp.measureText(value)
            val vx = if (mirrored) trailEdge else trailEdge - trailW
            text(canvas, value, vx, baseline, trailW + dp(2f), vp,
                if (compactBright(a)) Color.WHITE else GREY, alpha)
        } else if (wave) {
            val wc = tintNow()
            val wcx = if (mirrored) trailEdge + waveW / 2f else trailEdge - waveW / 2f
            drawWave(canvas, wcx - waveW / 2f, cy, waveW, dp(13f), wc, compactWaveActive(a), alpha)
        }
        val trailStart = if (mirrored) trailEdge + trailW + gap else trailEdge - trailW - gap
        val holeL = if (cutoutWidth > 0f) rect.centerX() - cutoutWidth / 2f - dp(6f) else rect.right
        val holeR = if (cutoutWidth > 0f) rect.centerX() + cutoutWidth / 2f + dp(6f) else rect.left
        val label = compactLabel(a)
        if (label.isNotEmpty()) {
            val labelLeft: Float
            val labelRight: Float
            if (mirrored) {
                labelRight = leadX - glyph / 2f - gap
                labelLeft = max(trailStart, holeR)
            } else {
                labelLeft = leadX + glyph / 2f + gap
                labelRight = min(trailStart, holeL)
            }
            if (labelRight - labelLeft > dp(18f)) {
                statusLabelPaint.textAlign = if (mirrored) Paint.Align.RIGHT else Paint.Align.LEFT
                text(canvas, label, if (mirrored) labelRight else labelLeft, baseline,
                    labelRight - labelLeft, statusLabelPaint, GREY, alpha, alignRight = mirrored)
                statusLabelPaint.textAlign = Paint.Align.LEFT
            }
        }
    }

    private fun compactLabel(a: LiveActivity): String = when (a.mode) {
        IslandMode.MUSIC, IslandMode.CALL, IslandMode.NAVIGATION, IslandMode.DOWNLOAD,
        IslandMode.LIVE, IslandMode.HOME, IslandMode.ORDER -> a.title
        IslandMode.CHARGING -> "Charging"
        IslandMode.RECORDING -> "Recording"
        IslandMode.VOICE_MEMO -> a.title.ifBlank { "Recording" }
        IslandMode.TIMER -> a.title
        else -> a.title.ifBlank { a.appLabel }
    }

    private fun compactValue(a: LiveActivity): String? = when (a.mode) {
        // The music pill shows the artwork-coloured waveform instead of a countdown.
        IslandMode.MUSIC -> null
        IslandMode.CALL -> a.chronometerText() ?: callStatusText(a)
        IslandMode.TIMER -> a.chronometerText()
        IslandMode.DOWNLOAD -> a.progress?.let { "${(it * 100f + 0.5f).toInt()}%" }
        IslandMode.CHARGING -> (a.batteryPercent ?: a.title.filter { it.isDigit() }.toIntOrNull())?.let { "$it%" }
        IslandMode.RECORDING, IslandMode.VOICE_MEMO -> a.chronometerText()
        IslandMode.NAVIGATION -> a.subtitle.substringBefore(" · ").ifBlank { a.chronometerText() }
        IslandMode.HOME -> a.batteryPercent?.let { "$it%" }
        IslandMode.LIVE -> a.shortText ?: a.chronometerText()
        IslandMode.ORDER -> orderShort(a).takeIf { it.isNotBlank() }
        IslandMode.EVENT, IslandMode.TORCH -> a.progress?.let { "${(it * 100f + 0.5f).toInt()}%" } ?: a.chronometerText()
        else -> a.chronometerText()
    }

    private fun compactWave(a: LiveActivity) = when (a.mode) {
        IslandMode.MUSIC, IslandMode.CALL, IslandMode.VOICE_MEMO -> true
        else -> false
    }

    private fun compactWaveActive(a: LiveActivity) = when (a.mode) {
        IslandMode.MUSIC -> a.isPlaying
        else -> true
    }

    private fun compactNumber(a: LiveActivity) = when (a.mode) {
        IslandMode.MUSIC, IslandMode.CALL, IslandMode.TIMER, IslandMode.DOWNLOAD,
        IslandMode.CHARGING, IslandMode.RECORDING, IslandMode.VOICE_MEMO,
        IslandMode.HOME, IslandMode.EVENT, IslandMode.TORCH, IslandMode.LIVE, IslandMode.ORDER -> true
        else -> false
    }

    private fun compactBright(a: LiveActivity) = when (a.mode) {
        IslandMode.CALL, IslandMode.MUSIC, IslandMode.HOME, IslandMode.LIVE -> false
        else -> true
    }

    /** Progress share the camera ring shows as an arc swept clockwise from the top. */
    private fun ringFraction(a: LiveActivity): Float = when (a.mode) {
        IslandMode.TIMER -> if (isLiveTimer(a)) timerFraction(a) else 1f
        IslandMode.DOWNLOAD -> a.progress?.coerceIn(0f, 1f) ?: 1f
        IslandMode.ORDER -> (a.order?.progress ?: a.progress)?.coerceIn(0f, 1f) ?: 1f
        IslandMode.MUSIC -> {
            if (a.durationMs > 0L) {
                val pos = if (seeking) a.durationMs * seekFraction else a.livePositionMs()
                (pos.toFloat() / a.durationMs).coerceIn(0f, 1f)
            } else 1f
        }
        else -> 1f
    }

    /**
     * The camera ring: a 3 dp accent ring around the cutout with a small gap from the hole, no
     * black disc. It sweeps in with [reveal]; progress activities sweep an arc from the top.
     * A stack count sits as a small accent notch at the lower right.
     */
    private fun drawCameraRing(canvas: Canvas, a: LiveActivity?, alpha: Int, reveal: Float) {
        val g = ringGeometry()
        ringNotchHit.setEmpty()
        if (a == null || alpha <= 2 || reveal <= 0.001f) return
        val sweepIn = reveal.coerceIn(0f, 1f)
        val sweep = 360f * ringFraction(a) * sweepIn
        arcRect.set(g.cx - g.radius, g.cy - g.radius, g.cx + g.radius, g.cy + g.radius)
        val stroke = dp(3f)
        val ringTint = tintFor(a)
        // A thin dark backing keeps the coloured arc readable on light wallpapers.
        cameraRingPaint.strokeWidth = stroke + dp(5f)
        cameraRingPaint.color = withAlpha(Color.BLACK, (alpha * 0.42f).toInt())
        if (sweep >= 359.5f) canvas.drawCircle(g.cx, g.cy, g.radius, cameraRingPaint)
        else canvas.drawArc(arcRect, -90f, sweep, false, cameraRingPaint)
        // A quiet glow under the pure accent line.
        cameraRingPaint.strokeWidth = stroke + dp(4f)
        cameraRingPaint.color = withAlpha(ringTint, (alpha * 0.28f).toInt())
        canvas.drawArc(arcRect, -90f, sweep, false, cameraRingPaint)
        cameraRingPaint.strokeWidth = stroke
        cameraRingPaint.color = withAlpha(ringTint, alpha)
        if (sweep >= 359.5f) canvas.drawCircle(g.cx, g.cy, g.radius, cameraRingPaint)
        else canvas.drawArc(arcRect, -90f, sweep, false, cameraRingPaint)
        // Stack notch on the lower right of the ring; long press or the notch opens the list.
        if (stackCount > 0 && sweepIn > 0.6f) {
            val ang = Math.toRadians(45.0).toFloat()
            val nx = g.cx + kotlin.math.cos(ang) * (g.radius + dp(2f))
            val ny = g.cy + sin(ang) * (g.radius + dp(2f))
            val dot = dp(8f)
            fillPaint.color = withAlpha(ringTint, alpha)
            canvas.drawCircle(nx, ny, dot, fillPaint)
            val label = if (stackCount > 9) "9+" else "$stackCount"
            smallPaint.textSize = dp(9f)
            val tp = smallPaint
            tp.textAlign = Paint.Align.CENTER
            tp.color = withAlpha(Color.BLACK, alpha)
            canvas.drawText(label, nx, ny + dp(3.2f), tp)
            tp.textAlign = Paint.Align.LEFT
            smallPaint.textSize = sp(12f)
            fillPaint.color = Color.WHITE
            val hit = dp(48f) / 2f
            ringNotchHit.set(nx - hit, ny - hit, nx + hit, ny + hit)
        }
    }

    // ---------------------------------------------------------------- gesture bar style

    /**
     * Gesture bar style: while live, the bar itself carries the activity. Its colour, its progress
     * and its album art are all on the one bar, and the compact card grows out of it. Nothing
     * floats above the bar, and idle draws nothing.
     */
    private fun drawGestureBarIsland(canvas: Canvas, conceal: Float) {
        val fade = barFade.value.coerceIn(0f, 1f)
        val shown = activity ?: lastBarActivity
        if (shown == null || fade <= 0.01f) {
            gestureBarHit.setEmpty(); gestureCardRect.setEmpty()
            return
        }
        val layered = conceal < 0.995f
        if (layered) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (conceal * 255).toInt())
        canvas.save()
        canvas.scale(fit.scale, fit.scale)
        updateGestureGeometry()
        gestureCardRect.setEmpty()
        val alpha = (255 * fade * conceal).toInt()
        drawGestureBarCapsule(canvas, shown, alpha)
        val a = activity
        if (a != null && heightS.value > dp(12f)) {
            val press = pressS.value
            gestureCardNow(rect)
            gestureCardRect.set(rect)
            val r = min(radiusS.value * press, dp(28f))
            val shellAlpha = (255 * fade * conceal).toInt()
            drawShell(canvas, rect.left, rect.top, rect.right, rect.bottom, r, shellAlpha)
            // The card is pulled out of the bar: while it moves, a liquid neck joins the two, so
            // the bar looks stretched open instead of a box appearing above it. The neck pinches
            // off as the card lands, and the settled card keeps its usual gap.
            val bridge = IslandLiquid.bridge(expandedA.value) * gestureBarRect.width() * 0.5f
            if (bridge > dp(3f) && rect.bottom < gestureBarRect.top) {
                val neck = min(bridge, rect.width() / 2f)
                fillPaint.color = Color.BLACK
                fillPaint.alpha = shellAlpha
                canvas.drawRoundRect(
                    rect.centerX() - neck, rect.bottom - dp(1f),
                    rect.centerX() + neck, gestureBarRect.top + dp(1f),
                    neck, neck, fillPaint,
                )
            }
            clip.reset()
            clip.addRoundRect(rect, r, r, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clip)
            val ea = expandedA.value.coerceIn(0f, 1f)
            if (ea > 0.01f) {
                val contentAlpha = (((ea - 0.3f) / 0.7f).coerceIn(0f, 1f) * 255).toInt()
                val content = (contentAlpha * contentGateAlpha()).toInt()
                if (content > 2) {
                    actionHits.clear(); mediaHits.clear(); stackHits.clear(); hitPoolIndex = 0
                    canvas.save()
                    val sc = 0.96f + 0.04f * ea
                    canvas.scale(sc, sc, rect.centerX(), rect.centerY())
                    drawGestureCardContent(canvas, a, content, stagger(ea, 0.2f))
                    canvas.restore()
                }
            }
            canvas.restore()
        }
        canvas.restore()
        if (layered) canvas.restore()
    }

    private fun gesturePulse(): Float {
        val phase = (SystemClock.uptimeMillis() % GESTURE_PULSE_MS) / GESTURE_PULSE_MS.toFloat()
        return 0.68f + 0.32f * (0.5f + 0.5f * sin((phase * 2f * Math.PI).toFloat()))
    }

    /**
     * The bar: one capsule that carries the whole activity. The album art (or the app icon, or a
     * dot) sits in its left cap, its progress fills it in the activity colour, and a soft glow
     * sits just behind it. A stack count shows at its right end.
     */
    private fun drawGestureBarCapsule(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val b = gestureBarRect
        val r = b.height() / 2f
        val pulse = gesturePulse()
        val frac = gestureBarFraction(a)
        val tint = tintFor(a)
        // Soft glow behind the bar, in the activity colour.
        fillPaint.color = withAlpha(tint, (alpha * (0.16f + 0.14f * pulse)).toInt())
        canvas.drawRoundRect(b.left - dp(3f), b.top - dp(6f), b.right + dp(3f), b.bottom + dp(6f),
            r + dp(6f), r + dp(6f), fillPaint)
        // Base track: dim enough that progress stands out, strong enough to read on wallpaper.
        fillPaint.color = withAlpha(tint, (alpha * 0.22f).toInt())
        canvas.drawRoundRect(b, r, r, fillPaint)
        if (frac != null) {
            // Progress: a bright portion of the bar, left-aligned, never a faint wash.
            fillPaint.color = withAlpha(lighten(tint), alpha)
            val fillW = max(b.height(), b.width() * frac).coerceAtMost(b.width())
            canvas.drawRoundRect(b.left, b.top, b.left + fillW, b.bottom, r, r, fillPaint)
            // Dim the unfilled remainder so the bar still reads as one filled track.
            fillPaint.color = withAlpha(tint, (alpha * 0.14f).toInt())
            canvas.drawRoundRect(b.left + fillW, b.top, b.right, b.bottom, r, r, fillPaint)
        } else {
            // No progress: the bar rests at a steady, subtle level.
            fillPaint.color = withAlpha(tint, (alpha * 0.30f).toInt())
            canvas.drawRoundRect(b, r, r, fillPaint)
        }
        // A hairline rim separates the bar from the background.
        val ink = if (ColorUtils.calculateLuminance(tint) > 0.55) Color.BLACK else Color.WHITE
        fillPaint.style = Paint.Style.STROKE
        fillPaint.strokeWidth = dp(1f)
        fillPaint.color = withAlpha(ink, (alpha * 0.24f).toInt())
        canvas.drawRoundRect(b, r, r, fillPaint)
        fillPaint.style = Paint.Style.FILL
        // A faint brighter line along the top edge: the bar is the island's handle — pull up.
        fillPaint.color = withAlpha(Color.WHITE, (alpha * 0.18f).toInt())
        canvas.drawLine(b.left + r, b.top, b.right - r, b.top, fillPaint)
        drawGestureBarArt(canvas, a, alpha)
        if (a.mode == IslandMode.ORDER) {
            val label = orderShort(a)
            if (label.isNotBlank()) {
                val right = b.right - (if (stackCount > 0 && b.width() >= dp(96f)) dp(22f) else dp(8f))
                val left = b.left + b.height() + dp(2f)
                if (right - left > dp(24f)) {
                    smallPaint.textSize = dp(10f)
                    smallPaint.textAlign = Paint.Align.LEFT
                    text(canvas, label, right, b.centerY() + dp(3.5f), right - left, smallPaint,
                        Color.WHITE, alpha, alignRight = true)
                    smallPaint.textSize = sp(12f)
                    smallPaint.textAlign = Paint.Align.LEFT
                }
            }
        }
        if (stackCount > 0 && b.width() >= dp(96f)) {
            smallPaint.textSize = dp(9.5f)
            smallPaint.textAlign = Paint.Align.RIGHT
            smallPaint.color = withAlpha(Color.WHITE, alpha)
            val label = if (stackCount > 9) "9+" else "+$stackCount"
            canvas.drawText(label, b.right - dp(6f), b.centerY() + dp(3.5f), smallPaint)
            smallPaint.textAlign = Paint.Align.LEFT
            smallPaint.textSize = sp(12f)
        }
    }

    /** Album art, app icon or a white dot in the bar's left cap: on the bar, never above it. */
    private fun drawGestureBarArt(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val b = gestureBarRect
        val r = IslandGestureBar.barArtRadiusPx(b.height(), density)
        val cx = b.left + max(r + dp(2f), b.height() / 2f)
        val cy = b.centerY()
        val img = a.artwork ?: a.appIcon
        if (img != null) {
            // The same cross-fade as the card: a new cover fades in under the old one.
            val mix = if (a.artwork != null) artFade.value.coerceIn(0f, 1f) else 1f
            prevArt?.let {
                if (mix < 0.999f && a.artwork != null) {
                    drawImage(canvas, it, cx - r, cy - r, r * 2f, r, (alpha * (1f - mix)).toInt())
                }
            }
            drawImage(canvas, img, cx - r, cy - r, r * 2f, r, (alpha * mix).toInt())
            // A thin white ring makes the art stand out from the colour behind it.
            fillPaint.style = Paint.Style.STROKE
            fillPaint.strokeWidth = dp(1f)
            fillPaint.color = withAlpha(Color.WHITE, (alpha * 0.55f).toInt())
            canvas.drawCircle(cx, cy, r - dp(0.5f), fillPaint)
            fillPaint.style = Paint.Style.FILL
        } else {
            fillPaint.color = withAlpha(Color.WHITE, (alpha * 0.95f).toInt())
            canvas.drawCircle(cx, cy, r * 0.6f, fillPaint)
        }
    }

    private fun gestureStatus(a: LiveActivity): String = when (a.mode) {
        IslandMode.MUSIC -> a.subtitle.ifBlank { a.appLabel }
        IslandMode.TIMER -> when {
            a.pausedTimerMs != null -> "Paused"
            a.chronometerCountDown -> "Timer"
            else -> "Stopwatch"
        }
        IslandMode.CALL, IslandMode.DOWNLOAD -> a.subtitle.ifBlank { a.appLabel }
        IslandMode.CHARGING -> a.subtitle.ifBlank { "Charging" }
        IslandMode.RECORDING -> a.appLabel.ifBlank { "Screen" }
        IslandMode.ORDER -> a.order?.let { it.steps.getOrNull(it.currentStep) }?.ifBlank { a.subtitle }
            ?: a.subtitle.ifBlank { a.appLabel }
        else -> a.subtitle.ifBlank { a.appLabel }
    }

    private fun gestureValue(a: LiveActivity): String? = when (a.mode) {
        IslandMode.MUSIC -> {
            val d = a.durationMs
            if (d > 0L) formatDuration((d - a.livePositionMs()).coerceAtLeast(0L)) else null
        }
        IslandMode.DOWNLOAD -> a.progress?.let { "${(it * 100f + 0.5f).toInt()}%" }
        IslandMode.CHARGING -> (a.batteryPercent ?: a.title.filter { it.isDigit() }.toIntOrNull())?.let { "$it%" }
        IslandMode.ORDER -> orderShort(a).takeIf { it.isNotBlank() }
        else -> a.chronometerText()
    }

    private fun gestureCardProgress(a: LiveActivity): Float? = when (a.mode) {
        IslandMode.MUSIC -> {
            if (a.durationMs > 0L) (a.livePositionMs().toFloat() / a.durationMs).coerceIn(0f, 1f) else null
        }
        IslandMode.TIMER -> if (isLiveTimer(a)) timerFraction(a).coerceIn(0f, 1f) else null
        IslandMode.DOWNLOAD -> a.progress?.coerceIn(0f, 1f)
        IslandMode.CHARGING -> (a.batteryPercent ?: a.title.filter { it.isDigit() }.toIntOrNull())?.let {
            (it / 100f).coerceIn(0f, 1f)
        }
        IslandMode.ORDER -> (a.order?.progress ?: a.progress)?.coerceIn(0f, 1f)
        else -> a.progress?.coerceIn(0f, 1f)
    }

    /** Compact card in gesture bar style: same content as the expanded card in a smaller layout. */
    private fun drawGestureCardContent(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        if (stackList != null) {
            drawStackList(canvas, alpha)
            return
        }
        drawHeaderWash(canvas, a, dp(78f), alpha)
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top
        val icon = dp(40f)
        val img = a.artwork ?: a.appIcon
        when {
            a.mode == IslandMode.MUSIC -> drawArtwork(canvas, a, l, top + dp(16f), icon, dp(10f), alpha)
            IslandIdentity.usesGlyph(a.mode) ->
                drawIdentityTile(canvas, a, l + icon / 2f, top + dp(16f) + icon / 2f, icon, alpha)
            img != null -> drawImage(canvas, img, l, top + dp(16f), icon, dp(10f), alpha)
            else -> drawCompactGlyph(canvas, a, l + icon / 2f, top + dp(16f) + icon / 2f, dp(24f), alpha)
        }
        val tx = l + icon + dp(12f)
        val value = gestureValue(a)
        val valueW = if (value != null) dp(64f) else 0f
        text(canvas, a.title.ifBlank { a.appLabel }, tx, top + dp(36f), rr - tx - valueW - dp(6f), titlePaint, Color.WHITE, alpha)
        if (value != null) {
            statusNumberPaint.textAlign = Paint.Align.RIGHT
            text(canvas, value, rr, top + dp(35f), valueW, statusNumberPaint,
                if (a.mode == IslandMode.CHARGING || a.mode == IslandMode.DOWNLOAD || a.mode == IslandMode.ORDER) Color.WHITE else GREY, alpha)
            statusNumberPaint.textAlign = Paint.Align.LEFT
        }
        text(canvas, gestureStatus(a), tx, top + dp(55f), rr - tx, bodyPaint, GREY, late)
        val progress = gestureCardProgress(a)
        if (progress != null) drawCardBar(canvas, l, rr, top + dp(76f), progress, late)
        if (a.mode == IslandMode.ORDER && a.order != null) drawOrderSteps(canvas, a.order, l, rr, top + dp(99f), late)
        val actions = visibleActions(a)
        if (a.mode == IslandMode.MUSIC) {
            val cy = rect.bottom - dp(16f) - dp(24f)
            val cx = rect.centerX()
            val tr = dp(48f)
            drawTransport(canvas, cx - dp(64f), cy, IslandBus.MEDIA_PREVIOUS, tr, late) {
                drawSkip(canvas, cx - dp(64f), cy, false, it)
            }
            drawTransport(canvas, cx, cy, IslandBus.MEDIA_TOGGLE, dp(48f), late) {
                drawPlayPause(canvas, cx, cy, a.isPlaying, it)
            }
            drawTransport(canvas, cx + dp(64f), cy, IslandBus.MEDIA_NEXT, tr, late) {
                drawSkip(canvas, cx + dp(64f), cy, true, it)
            }
        } else if (actions.isNotEmpty()) {
            drawActions(canvas, a, l, rect.bottom - dp(16f) - dp(48f), rr, late)
        }
    }

    /**
     * One card at a time. Any activity after the first becomes a +N bubble on the pill's edge,
     * with the capsule's own radius, so the two read as one shape. It grows out of the pill's
     * right edge on the same spring family and shrinks back when the stack empties.
     */
    private fun drawStack(canvas: Canvas, bodyAlpha: Int) {
        if (stackCount < 1) return
        val s = stackS.value.coerceIn(0f, 1f)
        if (s < 0.01f) return
        // Same radius as the capsule (half the pill height), never a floating dot.
        val r = max(1f, rect.height() / 2f) * (0.55f + 0.45f * s)
        // Sits on the capsule's edge and overlaps it so the outline stays one shape.
        val edge = max(dp(4f), cornerRadius) / fit.scale
        val limit = width / fit.scale - edge - r
        val cx = min(rect.right + r * 0.45f, limit).coerceAtLeast(rect.right - r * 0.4f)
        val cy = rect.centerY()
        stackRect.set(cx - r, cy - r, cx + r, cy + r)
        shapePaint.color = Color.BLACK
        shapePaint.alpha = bodyAlpha
        canvas.drawCircle(cx, cy, r, shapePaint)
        if (s < 0.45f) return
        val alpha = (((s - 0.45f) / 0.55f) * 255).toInt().coerceAtMost(bodyAlpha)
        val label = if (stackCount > 9) "9+" else "+$stackCount"
        statusNumberPaint.textAlign = Paint.Align.CENTER
        text(canvas, label, cx, cy + dp(4.6f), r * 2f - dp(4f), statusNumberPaint, Color.WHITE, alpha, center = true)
        statusNumberPaint.textAlign = Paint.Align.LEFT
    }

    /** The stacked activities: one row each (icon, title, app), current one marked. */
    private fun drawStackList(canvas: Canvas, alpha: Int) {
        val items = stackList ?: return
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + pad
        val headY = top + dp(16f)
        text(canvas, "Activities", l + dp(4f), headY, rr - l - dp(60f), titlePaint, Color.WHITE, alpha)
        text(canvas, "${items.size}", rr - dp(4f), headY, dp(36f), smallPaint, GREY, alpha, alignRight = true)
        var y = top + dp(32f)
        val rowH = dp(56f)
        for (item in items) {
            val pressed = pressedRow?.key == item.key
            if (pressed) {
                fillPaint.color = withAlpha(Color.WHITE, alpha * 28 / 255)
                canvas.drawRoundRect(l, y, rr, y + rowH, dp(16f), dp(16f), fillPaint)
            }
            val iconSize = dp(32f)
            val iy = y + (rowH - iconSize) / 2f
            val img = item.artwork ?: item.appIcon
            if (img != null) drawImage(canvas, img, l + dp(8f), iy, iconSize, iconSize * 0.24f, alpha)
            else drawLetterTile(canvas, item, l + dp(8f), iy, iconSize, iconSize * 0.24f, alpha)
            val tx = l + dp(8f) + iconSize + dp(12f)
            val current = item.key == activity?.key
            text(canvas, item.title.ifBlank { item.appLabel }, tx, y + rowH / 2f - dp(1f),
                rr - tx - dp(18f), titlePaint, Color.WHITE, alpha)
            text(canvas, item.appLabel, tx, y + rowH / 2f + dp(16f), rr - tx - dp(18f), smallPaint, GREY, alpha)
            if (current) {
                fillPaint.color = withAlpha(Color.WHITE, alpha)
                canvas.drawCircle(rr - dp(16f), y + rowH / 2f, dp(4.5f), fillPaint)
            }
            stackHits.add(hitRect(l, y, rr, y + rowH) to item)
            y += rowH
        }
    }

    private class MinimalCircle(var activity: LiveActivity?, var cx: Float, var cy: Float, var radius: Float)

    // Reused across frames: the draw loop allocates nothing for the detached row.
    private val circlePool = List(IslandMotion.MAX_DETACHED) { MinimalCircle(null, 0f, 0f, 0f) }
    private val circleList = ArrayList<MinimalCircle>(IslandMotion.MAX_DETACHED)

    /** Detached circles: slot 0 left of the pill, slot 1 right, at the current circle size. */
    private fun minimalCenters(): List<MinimalCircle> {
        circleList.clear()
        if (detached.isEmpty()) return circleList
        val l = layout()
        val mi = minimalS.value.coerceIn(0f, 1f)
        val radius = l.circleSize * (0.6f + 0.4f * mi) / fit.scale / 2f
        val gap = l.gap * mi / fit.scale
        for (i in 0 until min(detached.size, circlePool.size)) {
            val c = circlePool[i]
            c.activity = detached[i]
            c.cx = if (i == 0) rect.left - gap - radius else rect.right + gap + radius
            c.cy = rect.centerY()
            c.radius = radius
            circleList.add(c)
        }
        return circleList
    }

    /** Detached minimal presentation: up to two circles, one on each side of the pill. */
    private fun drawMinimal(canvas: Canvas, intro: Float) {
        if (presentation != Presentation.COMPACT && presentation != Presentation.CIRCLE) return
        val mi = minimalS.value.coerceIn(0f, 1f)
        if (mi < 0.02f) return
        val alpha = (((mi - 0.12f) / 0.88f).coerceIn(0f, 1f) * 255 * intro).toInt()
        if (alpha < 3) return
        for (c in minimalCenters()) {
            val s = c.activity ?: continue
            // While a swap morph is in flight only the flying shape exists, never a doubled one.
            if (s.key == outgoing?.key && outgoingS.value > 0.01f) {
                if (traceMotion) android.util.Log.d(
                    "DDSwap", "skip-circle ${s.key} outgoing=${outgoingS.value} view=${System.identityHashCode(this)}",
                )
                continue
            }
            fillPaint.color = Color.BLACK
            fillPaint.alpha = alpha
            canvas.drawCircle(c.cx, c.cy, c.radius, fillPaint)
            fillPaint.alpha = 255
            when {
                s.mode == IslandMode.TIMER && s.clockMs() != null ->
                    drawRing(canvas, c.cx, c.cy, c.radius * 0.58f, dp(2.2f), timerFraction(s), alpha)
                s.mode == IslandMode.MUSIC -> {
                    val g = c.radius * 1.15f
                    drawArtwork(canvas, s, c.cx - g / 2, c.cy - g / 2, g, g / 2, alpha)
                }
                s.mode == IslandMode.CALL -> drawPhone(canvas, c.cx, c.cy, c.radius * 1.1f, alpha, false)
                else -> {
                    val icon = s.appIcon
                    val g = c.radius * 1.15f
                    if (icon != null) drawImage(canvas, icon, c.cx - g / 2, c.cy - g / 2, g, g / 2, alpha)
                    else drawLetterTile(canvas, s, c.cx - g / 2, c.cy - g / 2, g, g / 2, alpha)
                }
            }
        }
    }

    /** One glyph for compact content, shared by the pill, the limited circle and a swap. */
    private fun drawCompactGlyph(canvas: Canvas, a: LiveActivity, cx: Float, cy: Float, s: Float, alpha: Int) {
        when (a.mode) {
            IslandMode.DOWNLOAD -> {
                val img = a.appIcon
                if (img != null) drawImage(canvas, img, cx - s / 2, cy - s / 2, s, dp(4.5f), alpha)
                else drawDownloadGlyph(canvas, cx, cy, s * 0.72f, withAlpha(Color.WHITE, alpha))
            }
            IslandMode.RECORDING -> drawRecordDot(canvas, cx, cy, s * 0.28f, alpha)
            IslandMode.MUSIC -> {
                val img = a.artwork ?: a.appIcon
                if (img != null) drawImage(canvas, img, cx - s / 2, cy - s / 2, s, if (a.artwork != null) dp(6f) else dp(4.5f), alpha)
                else drawArtwork(canvas, a, cx - s / 2, cy - s / 2, s, dp(6f), alpha)
            }
            IslandMode.CALL -> {
                val img = a.appIcon
                if (img != null) drawImage(canvas, img, cx - s / 2, cy - s / 2, s, dp(4.5f), alpha)
                else drawPhone(canvas, cx, cy, s * 0.82f, alpha, false)
            }
            IslandMode.TIMER -> {
                val img = a.appIcon
                if (img != null) drawImage(canvas, img, cx - s / 2, cy - s / 2, s, dp(4.5f), alpha)
                else drawClockGlyph(canvas, cx, cy, s * 0.84f, alpha)
            }
            IslandMode.CHARGING -> drawBolt(canvas, cx, cy, s * 0.64f, withAlpha(tintNow(), alpha))
            IslandMode.NAVIGATION -> drawTurnArrow(canvas, cx, cy, s * 0.72f, withAlpha(Color.WHITE, alpha))
            IslandMode.FACE_ID, IslandMode.FACE_FAIL, IslandMode.AIRPODS, IslandMode.WATCH,
            IslandMode.AIRDROP, IslandMode.RECORDING, IslandMode.HOTSPOT, IslandMode.CONNECT,
            IslandMode.SILENT, IslandMode.UNLOCK, IslandMode.BRIGHTNESS,
            IslandMode.CAR, IslandMode.STANDBY, IslandMode.CAST ->
                drawScenarioGlyph(canvas, a, cx, cy, s, alpha)
            else -> {
                val img = a.artwork ?: a.appIcon
                if (img != null) drawImage(canvas, img, cx - s / 2, cy - s / 2, s, s / 2, alpha)
                else drawLetterTile(canvas, a, cx - s / 2, cy - s / 2, s, s / 2, alpha)
            }
        }
    }

    private val glyphStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyphPath = Path()

    /** System clock glyph for the timer: same stroke weight as the status bar icons. */
    private fun drawClockGlyph(
        canvas: Canvas, cx: Float, cy: Float, s: Float, alpha: Int, color: Int = Color.WHITE,
    ) {
        val r = s / 2f
        glyphStroke.color = withAlpha(color, alpha)
        glyphStroke.strokeWidth = max(dp(1.8f), s * 0.11f)
        canvas.drawCircle(cx, cy, r, glyphStroke)
        canvas.drawLine(cx, cy, cx, cy - r * 0.55f, glyphStroke)
        canvas.drawLine(cx, cy, cx + r * 0.42f, cy + r * 0.12f, glyphStroke)
    }

    /** Turn-by-turn arrow for navigation's leading slot. */
    private fun drawTurnArrow(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        glyphStroke.color = color
        glyphStroke.strokeWidth = s * 0.16f
        glyphPath.reset()
        glyphPath.moveTo(cx - s * 0.22f, cy + s * 0.46f)
        glyphPath.lineTo(cx - s * 0.22f, cy - s * 0.05f)
        glyphPath.cubicTo(cx - s * 0.22f, cy - s * 0.36f, cx + s * 0.14f, cy - s * 0.36f, cx + s * 0.3f, cy - s * 0.3f)
        canvas.drawPath(glyphPath, glyphStroke)
        glyphPath.reset()
        glyphPath.moveTo(cx + s * 0.02f, cy - s * 0.5f)
        glyphPath.lineTo(cx + s * 0.34f, cy - s * 0.3f)
        glyphPath.lineTo(cx + s * 0.02f, cy - s * 0.1f)
        canvas.drawPath(glyphPath, glyphStroke)
    }

    /** One-glyph system pings: Face ID, AirPods, AirDrop, recording, hotspot, connect, silent, unlock. */
    private fun drawScenarioGlyph(
        canvas: Canvas, a: LiveActivity, cx: Float, cy: Float, s: Float, alpha: Int,
        color: Int = Color.WHITE,
    ) {
        val r = s / 2f
        val white = withAlpha(color, alpha)
        val red = withAlpha(0xFFFF453A.toInt(), alpha)
        fillPaint.color = white
        fillPaint.alpha = 255
        glyphStroke.color = white
        glyphStroke.strokeWidth = max(dp(2f), s * 0.09f)
        when (a.mode) {
            IslandMode.RECORDING -> {
                fillPaint.color = red
                canvas.drawCircle(cx, cy, r * 0.5f, fillPaint)
                glyphStroke.color = withAlpha(0xFFFF453A.toInt(), (alpha * 0.5f).toInt())
                glyphStroke.strokeWidth = max(dp(1.5f), s * 0.06f)
                canvas.drawCircle(cx, cy, r * 0.88f, glyphStroke)
            }
            IslandMode.HOTSPOT -> {
                canvas.drawCircle(cx, cy + r * 0.52f, r * 0.16f, fillPaint)
                glyphStroke.strokeWidth = max(dp(1.6f), s * 0.07f)
                for (i in 1..3) {
                    val rr = r * 0.4f * i
                    canvas.drawArc(
                        cx - rr, cy + r * 0.5f - rr, cx + rr, cy + r * 0.5f + rr,
                        205f, 130f, false, glyphStroke
                    )
                }
            }
            IslandMode.FACE_FAIL -> {
                // A red cross in a thin frame. At 28 pt a thick frame reads as a filled square,
                // so the outline is a hairline and the cross carries the state.
                glyphStroke.color = withAlpha(0xFFFF453A.toInt(), (alpha * 120 / 255))
                glyphStroke.strokeWidth = max(dp(1f), s * 0.045f)
                canvas.drawRoundRect(cx - r * 0.8f, cy - r * 0.84f, cx + r * 0.8f, cy + r * 0.84f, r * 0.3f, r * 0.3f, glyphStroke)
                glyphStroke.color = red
                glyphStroke.strokeWidth = max(dp(2f), s * 0.1f)
                canvas.drawLine(cx - r * 0.32f, cy - r * 0.32f, cx + r * 0.32f, cy + r * 0.32f, glyphStroke)
                canvas.drawLine(cx + r * 0.32f, cy - r * 0.32f, cx - r * 0.32f, cy + r * 0.32f, glyphStroke)
                glyphStroke.color = white
            }
            IslandMode.WATCH -> {
                // Connected wearable: watch body, crown and strap stubs.
                canvas.drawRoundRect(cx - r * 0.44f, cy - r * 0.56f, cx + r * 0.44f, cy + r * 0.56f, r * 0.22f, r * 0.22f, glyphStroke)
                canvas.drawRoundRect(cx - r * 0.16f, cy - r * 0.82f, cx + r * 0.16f, cy - r * 0.56f, r * 0.06f, r * 0.06f, fillPaint)
                canvas.drawRoundRect(cx - r * 0.16f, cy + r * 0.56f, cx + r * 0.16f, cy + r * 0.82f, r * 0.06f, r * 0.06f, fillPaint)
                canvas.drawRoundRect(cx + r * 0.46f, cy - r * 0.16f, cx + r * 0.62f, cy + r * 0.04f, r * 0.05f, r * 0.05f, fillPaint)
            }
            IslandMode.CAR -> {
                // Car mode / Android Auto: body, cabin and two wheels.
                glyphPath.reset()
                glyphPath.moveTo(cx - r * 0.7f, cy + r * 0.22f)
                glyphPath.lineTo(cx - r * 0.54f, cy - r * 0.16f)
                glyphPath.lineTo(cx - r * 0.24f, cy - r * 0.36f)
                glyphPath.lineTo(cx + r * 0.28f, cy - r * 0.36f)
                glyphPath.lineTo(cx + r * 0.56f, cy - r * 0.14f)
                glyphPath.lineTo(cx + r * 0.7f, cy + r * 0.22f)
                glyphPath.close()
                canvas.drawPath(glyphPath, glyphStroke)
                canvas.drawCircle(cx - r * 0.34f, cy + r * 0.42f, r * 0.16f, fillPaint)
                canvas.drawCircle(cx + r * 0.34f, cy + r * 0.42f, r * 0.16f, fillPaint)
            }
            IslandMode.STANDBY -> {
                // Crescent moon: charging idle, the StandBy analogue.
                val moon = Path()
                moon.addOval(cx - r * 0.62f, cy - r * 0.62f, cx + r * 0.62f, cy + r * 0.62f, Path.Direction.CW)
                val bite = Path()
                bite.addOval(cx - r * 0.1f, cy - r * 0.86f, cx + r * 1.14f, cy + r * 0.38f, Path.Direction.CW)
                moon.op(bite, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, fillPaint)
            }
            IslandMode.CAST -> {
                // Screen share starting: a display with signal waves.
                canvas.drawRoundRect(cx - r * 0.72f, cy - r * 0.56f, cx + r * 0.72f, cy + r * 0.34f, r * 0.1f, r * 0.1f, glyphStroke)
                canvas.drawLine(cx - r * 0.72f, cy + r * 0.66f, cx + r * 0.72f, cy + r * 0.66f, glyphStroke)
                canvas.drawCircle(cx - r * 0.52f, cy + r * 0.24f, r * 0.08f, fillPaint)
                glyphStroke.strokeWidth = max(dp(1.4f), s * 0.06f)
                for (i in 1..2) {
                    val rr = r * 0.22f * i
                    canvas.drawArc(cx - r * 0.52f - rr, cy + r * 0.24f - rr, cx - r * 0.52f + rr, cy + r * 0.24f + rr, 180f, 90f, false, glyphStroke)
                }
            }
            IslandMode.AIRPODS -> {
                val bw = s * 0.17f
                val bh = s * 0.46f
                canvas.drawRoundRect(cx - s * 0.28f, cy - bh / 2, cx - s * 0.28f + bw, cy + bh / 2, bw / 2, bw / 2, fillPaint)
                canvas.drawRoundRect(cx + s * 0.11f, cy - bh / 2, cx + s * 0.11f + bw, cy + bh / 2, bw / 2, bw / 2, fillPaint)
                canvas.drawCircle(cx - s * 0.195f, cy - bh / 2 + bw * 0.45f, bw * 0.6f, fillPaint)
                canvas.drawCircle(cx + s * 0.195f, cy - bh / 2 + bw * 0.45f, bw * 0.6f, fillPaint)
            }
            IslandMode.AIRDROP -> {
                canvas.drawCircle(cx, cy + r * 0.62f, r * 0.15f, fillPaint)
                glyphStroke.strokeWidth = max(dp(1.6f), s * 0.07f)
                for (i in 1..3) {
                    val rr = r * 0.32f * i
                    canvas.drawArc(cx - rr, cy + r * 0.62f - rr, cx + rr, cy + r * 0.62f + rr, 210f, 120f, false, glyphStroke)
                }
            }
            IslandMode.FACE_ID -> {
                canvas.drawRoundRect(cx - r * 0.8f, cy - r * 0.84f, cx + r * 0.8f, cy + r * 0.84f, r * 0.3f, r * 0.3f, glyphStroke)
                canvas.drawCircle(cx - r * 0.28f, cy - r * 0.2f, r * 0.09f, fillPaint)
                canvas.drawCircle(cx + r * 0.28f, cy - r * 0.2f, r * 0.09f, fillPaint)
                canvas.drawArc(cx - r * 0.34f, cy - r * 0.12f, cx + r * 0.34f, cy + r * 0.42f, 25f, 130f, false, glyphStroke)
            }
            IslandMode.CONNECT -> {
                glyphStroke.strokeWidth = max(dp(1.8f), s * 0.08f)
                glyphPath.reset()
                glyphPath.moveTo(cx - r * 0.1f, cy - r * 0.78f)
                glyphPath.lineTo(cx + r * 0.48f, cy - r * 0.3f)
                glyphPath.lineTo(cx - r * 0.44f, cy + r * 0.3f)
                glyphPath.lineTo(cx + r * 0.48f, cy + r * 0.76f)
                glyphPath.lineTo(cx - r * 0.1f, cy + r * 0.26f)
                glyphPath.moveTo(cx - r * 0.1f, cy - r * 0.78f)
                glyphPath.lineTo(cx - r * 0.1f, cy + r * 0.26f)
                canvas.drawPath(glyphPath, glyphStroke)
            }
            IslandMode.SILENT -> {
                glyphStroke.strokeWidth = max(dp(1.8f), s * 0.08f)
                glyphPath.reset()
                glyphPath.moveTo(cx - r * 0.46f, cy + r * 0.1f)
                glyphPath.lineTo(cx - r * 0.2f, cy - r * 0.05f)
                glyphPath.lineTo(cx - r * 0.2f, cy - r * 0.5f)
                glyphPath.lineTo(cx + r * 0.22f, cy - r * 0.5f)
                glyphPath.lineTo(cx + r * 0.22f, cy + r * 0.1f)
                glyphPath.lineTo(cx + r * 0.46f, cy + r * 0.1f)
                glyphPath.close()
                canvas.drawPath(glyphPath, glyphStroke)
                canvas.drawArc(cx - r * 0.24f, cy + r * 0.02f, cx + r * 0.24f, cy + r * 0.42f, 0f, 180f, false, glyphStroke)
                canvas.drawLine(cx - r * 0.55f, cy - r * 0.55f, cx + r * 0.55f, cy + r * 0.55f, glyphStroke)
            }
            IslandMode.UNLOCK -> {
                glyphStroke.strokeWidth = max(dp(1.8f), s * 0.08f)
                canvas.drawRoundRect(cx - r * 0.55f, cy - r * 0.02f, cx + r * 0.55f, cy + r * 0.62f, r * 0.16f, r * 0.16f, glyphStroke)
                canvas.drawArc(cx - r * 0.34f, cy - r * 0.62f, cx + r * 0.34f, cy + r * 0.1f, 180f, 160f, false, glyphStroke)
            }
            IslandMode.CAMERA -> {
                fillPaint.color = withAlpha(0xFF32D74B.toInt(), alpha)
                canvas.drawCircle(cx, cy, r * 0.56f, fillPaint)
                fillPaint.color = withAlpha(0xFF0B2C13.toInt(), alpha)
                canvas.drawCircle(cx, cy, r * 0.22f, fillPaint)
            }
            IslandMode.MICROPHONE -> {
                fillPaint.color = withAlpha(0xFFFF9F0A.toInt(), alpha)
                canvas.drawCircle(cx, cy, r * 0.56f, fillPaint)
                fillPaint.color = withAlpha(0xFF3A2200.toInt(), alpha)
                canvas.drawRoundRect(cx - r * 0.11f, cy - r * 0.32f, cx + r * 0.11f, cy + r * 0.04f, r * 0.11f, r * 0.11f, fillPaint)
                canvas.drawRect(cx - r * 0.26f, cy + r * 0.12f, cx + r * 0.26f, cy + r * 0.18f, fillPaint)
            }
            IslandMode.LOW_BATTERY -> {
                glyphStroke.color = red
                glyphStroke.strokeWidth = max(dp(1.6f), s * 0.07f)
                canvas.drawRoundRect(cx - r * 0.72f, cy - r * 0.38f, cx + r * 0.5f, cy + r * 0.38f, r * 0.14f, r * 0.14f, glyphStroke)
                fillPaint.color = red
                canvas.drawRect(cx + r * 0.5f, cy - r * 0.14f, cx + r * 0.68f, cy + r * 0.14f, fillPaint)
                canvas.drawRect(cx - r * 0.55f, cy - r * 0.2f, cx - r * 0.3f, cy + r * 0.2f, fillPaint)
                glyphStroke.color = red
            }
            IslandMode.BRIGHTNESS -> {
                fillPaint.color = white
                canvas.drawCircle(cx, cy, r * 0.3f, fillPaint)
                glyphStroke.strokeWidth = max(dp(1.6f), s * 0.06f)
                for (i in 0 until 8) {
                    val ang = Math.toRadians((i * 45).toDouble())
                    val ca = kotlin.math.cos(ang).toFloat()
                    val sa = kotlin.math.sin(ang).toFloat()
                    canvas.drawLine(cx + ca * r * 0.5f, cy + sa * r * 0.5f, cx + ca * r * 0.78f, cy + sa * r * 0.78f, glyphStroke)
                }
            }
            else -> canvas.drawCircle(cx, cy, r * 0.5f, fillPaint)
        }
        fillPaint.color = Color.WHITE
    }

    /** Brightness: leading glyph, thin level bar across the trailing area. */
    private fun drawHardwareBar(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val cy = rect.centerY()
        val slot = compactSlot()
        drawScenarioGlyph(canvas, a, rect.left + slot / 2f, cy, dp(18f), alpha)
        val left = rect.left + slot
        val right = rect.right - dp(16f)
        val h = dp(4f)
        val rr = h / 2f
        fillPaint.color = withAlpha(Color.WHITE, (alpha * 0.22f).toInt())
        canvas.drawRoundRect(left, cy - rr, right, cy + rr, rr, rr, fillPaint)
        val fill = (right - left) * a.level.coerceIn(0f, 1f)
        fillPaint.color = withAlpha(tintNow(), alpha)
        canvas.drawRoundRect(left, cy - rr, left + max(fill, h), cy + rr, rr, rr, fillPaint)
        fillPaint.color = Color.WHITE
    }

    /** Reduce Motion crossfade: the outgoing presentation's content, drawn under the new one. */
    private fun drawPrevContent(canvas: Canvas, a: LiveActivity, p: Presentation) {
        when (p) {
            Presentation.CIRCLE -> drawCompactGlyph(canvas, a, rect.centerX(), rect.centerY(), dp(18f), 255)
            Presentation.COMPACT -> drawCompact(canvas, a, 255)
            Presentation.BAR -> drawHardwareBar(canvas, a, 255)
            else -> Unit
        }
    }

    /** The activity that just lost the pill springs from its old rect into the tapped circle. */
    private fun drawOutgoing(canvas: Canvas) {
        val a = outgoing ?: return
        val t = outgoingS.value.coerceIn(0f, 1f)
        if (t <= 0.01f) { outgoing = null; return }
        val e = 1f - t
        val target = minimalCenters().firstOrNull { it.activity?.key == a.key }
        val tr = (layout().circleSize / fit.scale) / 2f
        val w = lerp(rect.width(), tr * 2f, e)
        val h = lerp(rect.height(), tr * 2f, e)
        val cx = lerp(rect.centerX(), target?.cx ?: (rect.left - tr), e)
        val cy = rect.centerY()
        val rr = h / 2f
        val alpha = (255 * t).toInt()
        if (traceMotion) android.util.Log.d(
            "DDSwap", "fly ${a.key} t=${outgoingS.value} w=$w h=$h cx=$cx to=${target?.cx} view=${System.identityHashCode(this)}",
        )
        fillPaint.color = Color.BLACK
        fillPaint.alpha = alpha
        canvas.drawRoundRect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f, rr, rr, fillPaint)
        fillPaint.alpha = 255
        val g = min(w, h) * 0.5f
        val img = a.artwork ?: a.appIcon
        if (img != null) drawImage(canvas, img, cx - g / 2f, cy - g / 2f, g, g / 2f, alpha)
        else drawLetterTile(canvas, a, cx - g / 2f, cy - g / 2f, g, g / 2f, alpha)
    }


    // ---------------------------------------------------------------- system cards
    // One grid for every expanded card: 16 dp side padding, a header row (40 dp icon, 16 sp title,
    // 12 sp status), a body row and a 48 dp control row. Nothing carries its own margin.
    private fun drawHeaderRow(
        canvas: Canvas, a: LiveActivity, title: String, status: String, alpha: Int,
        late: Int = alpha, icon: Boolean = true,
    ) {
        val l = rect.left + dp(16f)
        val rr = rect.right - dp(16f)
        val cy = rect.top + dp(36f)
        if (icon) drawModeIcon(canvas, a, l + dp(18f), cy, dp(20f), alpha)
        val tx = l + (if (icon) dp(46f) else 0f)
        val statusW = if (status.isNotBlank()) min(dp(110f), smallPaint.measureText(status) + dp(4f)) else 0f
        text(canvas, title, tx, cy + dp(5f), rr - tx - statusW - dp(8f), titlePaint, Color.WHITE, alpha)
        if (status.isNotBlank()) text(canvas, status, rr, cy + dp(4f), statusW, smallPaint, GREY, late, alignRight = true)
    }

    private fun drawExtraExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top
        val actions = visibleActions(a)
        val actionY = rect.bottom - dp(16f) - dp(48f)
        when (a.mode) {
            IslandMode.DOWNLOAD -> {
                val p = (a.progress ?: 0f).coerceIn(0f, 1f)
                drawHeaderRow(canvas, a, a.title, "${(p * 100).toInt()}%", alpha, late)
                text(canvas, a.subtitle.ifBlank { a.appLabel }, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                if (actions.isNotEmpty()) {
                    drawCardBar(canvas, l, rr, top + dp(96f), p, late)
                    drawActions(canvas, a, l, actionY, rr, late)
                } else drawCardBar(canvas, l, rr, rect.bottom - dp(16f), p, late)
            }
            IslandMode.NAVIGATION -> {
                drawHeaderRow(canvas, a, a.title, a.subtitle.substringBefore(" · "), alpha, late, icon = false)
                drawTurnArrow(canvas, l + dp(18f), top + dp(36f), dp(20f), withAlpha(Color.WHITE, alpha))
                val line = a.detail.ifBlank { a.subtitle }
                if (line.isNotBlank()) text(canvas, line, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                if (actions.isNotEmpty()) drawActions(canvas, a, l, actionY, rr, late)
            }
            IslandMode.DEVICE -> {
                drawHeaderRow(canvas, a, a.title, a.subtitle.ifBlank { a.appLabel }, alpha, late)
                a.progress?.let { drawCardBar(canvas, l, rr, rect.bottom - dp(16f), it, late) }
            }
            IslandMode.ALARM -> {
                val time = a.title.substringBefore(" —").substringBefore(" –").ifBlank { a.subtitle }
                drawHeaderRow(canvas, a, "Alarm", a.subtitle.ifBlank { "Ringing" }, alpha, late)
                text(canvas, time, l, top + dp(86f), rr - l, bigPaint, Color.WHITE, alpha)
                if (actions.isNotEmpty()) drawActions(canvas, a, l, actionY, rr, late)
            }
            IslandMode.RINGER -> drawHeaderRow(canvas, a, a.title.ifBlank { ringerLabel(a) }, "Ringer", alpha, late)
            IslandMode.EVENT -> {
                drawHeaderRow(canvas, a, a.title, a.appLabel, alpha, late)
                if (a.subtitle.isNotBlank()) text(canvas, a.subtitle, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                a.progress?.let { drawCardBar(canvas, l, rr, rect.bottom - dp(16f), it, late) }
            }
            IslandMode.TORCH -> {
                drawHeaderRow(canvas, a, a.title.ifBlank { "Flashlight" },
                    a.progress?.let { "${(it * 100).toInt()}%" }.orEmpty(), alpha, late)
                text(canvas, a.subtitle.ifBlank { "On" }, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                a.progress?.let { drawCardBar(canvas, l, rr, rect.bottom - dp(16f), it, late) }
            }
            IslandMode.SLEEP -> {
                drawHeaderRow(canvas, a, a.title, a.appLabel, alpha, late)
                text(canvas, a.subtitle.ifBlank { "Sleep" }, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
            }
            IslandMode.HOTSPOT -> {
                drawHeaderRow(canvas, a, a.title.ifBlank { "Hotspot" }, a.subtitle.ifBlank { "On" }, alpha, late)
                text(canvas, a.appLabel.ifBlank { "Tethering" }, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                if (actions.isNotEmpty()) drawActions(canvas, a, l, actionY, rr, late)
            }
            IslandMode.HOME -> {
                val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                val date = java.text.SimpleDateFormat("EEE d MMM", java.util.Locale.getDefault()).format(java.util.Date())
                drawHeaderRow(canvas, a, "Home", a.batteryPercent?.let { "$it%" }.orEmpty(), alpha, late)
                text(canvas, clock, l, top + dp(82f), dp(180f), bigPaint, Color.WHITE, alpha)
                text(canvas, date, l, top + dp(102f), rr - l - dp(70f), bodyPaint, GREY, alpha)
                if (a.batteryPercent != null) text(canvas, a.subtitle.ifBlank { "Battery" }, rr,
                    top + dp(82f), dp(70f), smallPaint, GREY, alpha, alignRight = true)
                if (actions.isNotEmpty()) drawActions(canvas, a, l, actionY, rr, late)
            }
            IslandMode.LIVE -> {
                a.scoreboard?.let { drawScoreCard(canvas, a, it, alpha); return }
                drawHeaderRow(canvas, a, a.title, a.shortText.orEmpty(), alpha, late, icon = false)
                val line = a.detail.ifBlank { a.subtitle }
                if (line.isNotBlank()) text(canvas, line, l, top + dp(80f), rr - l, bodyPaint, GREY, alpha)
                if (actions.isNotEmpty()) drawActions(canvas, a, l, actionY, rr, late)
                a.progress?.let { drawCardBar(canvas, l, rr, rect.bottom - dp(16f), it, late) }
            }
            IslandMode.ORDER -> drawOrderExpanded(canvas, a, alpha, late)
            else -> Unit
        }
    }

    private fun ringerLabel(a: LiveActivity) = when (a.ringer) {
        RingerState.VIBRATE -> "Vibrate"
        RingerState.SILENT -> "Silent"
        RingerState.DND_ON -> "Do Not Disturb"
        RingerState.DND_OFF -> "Do Not Disturb off"
        else -> "Ring"
    }

    /**
     * An order, ride or parcel: app icon and title, the ETA in the accent colour, the status line,
     * a progress track with step marks, the step names with the current one highlighted, and any
     * action the notification itself offers.
     */
    private fun drawOrderExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top
        val icon = dp(40f)
        val cy = top + dp(36f)
        val img = a.artwork ?: a.appIcon
        if (img != null) drawImage(canvas, img, l, cy - icon / 2f, icon, dp(10f), alpha)
        else drawLetterTile(canvas, a, l, cy - icon / 2f, icon, dp(10f), alpha)
        val tx = l + icon + dp(12f)
        val short = orderShort(a)
        val statusW = if (short.isNotBlank()) min(dp(110f), smallPaint.measureText(short) + dp(8f)) else 0f
        text(canvas, a.title.ifBlank { a.appLabel }, tx, cy + dp(5f), rr - tx - statusW - dp(8f),
            titlePaint, Color.WHITE, alpha)
        if (short.isNotBlank()) text(canvas, short, rr, cy + dp(4f), statusW, smallPaint, tintNow(), late,
            alignRight = true)
        val line = a.subtitle.ifBlank { a.detail }
        if (line.isNotBlank() && line != short) {
            text(canvas, line, l, top + dp(78f), rr - l, bodyPaint, GREY, alpha)
        }
        val order = a.order
        val fraction = (order?.progress ?: a.progress ?: 0f).coerceIn(0f, 1f)
        drawCardBar(canvas, l, rr, top + dp(98f), fraction, late)
        if (order != null) drawOrderSteps(canvas, order, l, rr, top + dp(118f), late)
        val actions = visibleActions(a)
        if (actions.isNotEmpty()) drawActions(canvas, a, l, rect.bottom - dp(16f) - dp(48f), rr, late)
    }

    /** Step names under the order track: the current step is highlighted in the accent colour. */
    private fun drawOrderSteps(canvas: Canvas, order: OrderInfo, l: Float, rr: Float, y: Float, alpha: Int) {
        val steps = order.steps
        if (steps.isEmpty()) return
        val n = steps.size
        val span = rr - l
        if (span <= dp(40f)) return
        val paint = smallPaint
        val base = paint.textSize
        paint.textSize = sp(10.5f)
        paint.textAlign = Paint.Align.LEFT
        val current = order.currentStep.coerceIn(0, n - 1)
        val tint = tintNow()
        val done = 0xCCFFFFFF.toInt()
        val future = 0x66FFFFFF.toInt()
        val maxW = max(dp(20f), span / n - dp(4f))
        for (i in 0 until n) {
            val color = when {
                i == current -> tint
                i < current -> done
                else -> future
            }
            when (i) {
                0 -> text(canvas, steps[i], l, y, maxW, paint, color, alpha)
                n - 1 -> text(canvas, steps[i], rr, y, maxW, paint, color, alpha, alignRight = true)
                else -> {
                    val frac = if (n == 1) 0f else i.toFloat() / (n - 1)
                    paint.textAlign = Paint.Align.CENTER
                    text(canvas, steps[i], l + span * frac, y, maxW, paint, color, alpha, center = true)
                    paint.textAlign = Paint.Align.LEFT
                }
            }
        }
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = base
    }

    /** The pill's short order text: the ETA, else the current step. */
    private fun orderShort(a: LiveActivity): String {
        val o = a.order
        o?.eta?.takeIf { it.isNotBlank() }?.let { return it }
        o?.let { info -> info.steps.getOrNull(info.currentStep)?.let { return it } }
        return a.shortText.orEmpty()
    }

    /**
     * One progress track for downloads, charging, timers and journeys, in the shape Android 16
     * uses for its progress notifications: a track, small step marks at the quarters so the
     * journey has a scale, and a round end state that lights up when the work is done.
     */
    private fun drawCardBar(canvas: Canvas, left: Float, right: Float, y: Float, fraction: Float, alpha: Int) {
        val h = dp(3f)
        val span = right - left
        fillPaint.color = withAlpha(Color.WHITE, alpha * 40 / 255)
        canvas.drawRoundRect(left, y - h / 2, right, y + h / 2, h / 2, h / 2, fillPaint)
        val f = fraction.coerceIn(0f, 1f)
        if (f <= 0f) return
        fillPaint.color = withAlpha(tintNow(), alpha)
        val fillRight = left + span * f
        canvas.drawRoundRect(left, y - h / 2, fillRight, y + h / 2, h / 2, h / 2, fillPaint)
        if (span < dp(60f)) return
        // Step marks: three ticks at the quarters. They sit behind the fill, so the filled part
        // stays one clean colour and the empty part shows the scale.
        val tick = dp(1f)
        val tall = h * 0.9f
        fillPaint.color = withAlpha(Color.WHITE, alpha * 70 / 255)
        for (i in 1..3) {
            val x = left + span * i / 4f
            if (x >= fillRight) canvas.drawRoundRect(x - tick / 2, y - tall, x + tick / 2, y + tall, tick / 2, tick / 2, fillPaint)
        }
        // End state: a round cap that lands on the end when the work is complete.
        if (f < 0.999f) return
        val end = h * 1.9f
        fillPaint.color = withAlpha(tintNow(), alpha)
        canvas.drawCircle(right - end / 2f, y, end / 2f, fillPaint)
        fillPaint.color = withAlpha(Color.BLACK, (alpha * 0.85f).toInt())
        val g = end * 0.22f
        canvas.drawRoundRect(right - end / 2f - g, y - g * 0.25f, right - end / 2f + g, y + g * 0.25f, g, g, fillPaint)
        fillPaint.color = Color.WHITE
    }

    /** A small accent tile with a simple symbol, shared by the system cards. */
    /** Small tinted tile with the activity's own quiet glyph, shared by the pill and cards. */
    private fun drawIdentityTile(canvas: Canvas, a: LiveActivity, cx: Float, cy: Float, diameter: Float, alpha: Int) {
        val tint = withAlpha(tintNow(), alpha)
        fillPaint.color = withAlpha(tintNow(), alpha * 42 / 255)
        canvas.drawCircle(cx, cy, diameter / 2f, fillPaint)
        val g = diameter * 0.58f
        when (a.mode) {
            IslandMode.TIMER -> drawClockGlyph(canvas, cx, cy, g, alpha, tint)
            IslandMode.DOWNLOAD -> drawDownloadGlyph(canvas, cx, cy, g, tint)
            IslandMode.CHARGING -> drawBolt(canvas, cx, cy, g, tint)
            IslandMode.HOTSPOT, IslandMode.RECORDING -> drawScenarioGlyph(canvas, a, cx, cy, g, alpha, tintNow())
            else -> drawCompactGlyph(canvas, a, cx, cy, g, alpha)
        }
        fillPaint.color = Color.WHITE
    }

    private fun drawModeIcon(canvas: Canvas, a: LiveActivity, cx: Float, cy: Float, size: Float, alpha: Int) {
        val tint = tintNow()
        fillPaint.color = withAlpha(tint, alpha * 32 / 255)
        canvas.drawCircle(cx, cy, size * 0.95f, fillPaint)
        val color = withAlpha(tint, alpha)
        fillPaint.color = color
        val s = size * 0.5f
        when (a.mode) {
            IslandMode.HOTSPOT, IslandMode.RECORDING -> drawScenarioGlyph(canvas, a, cx, cy, size * 0.74f, alpha, tint)
            IslandMode.TIMER, IslandMode.CHARGING -> {
                if (a.mode == IslandMode.TIMER) drawClockGlyph(canvas, cx, cy, size * 0.86f, alpha, color)
                else drawBolt(canvas, cx, cy, size * 0.8f, color)
            }
            IslandMode.TORCH -> drawBolt(canvas, cx, cy, size, color)
            IslandMode.DOWNLOAD -> {
                iconPath.reset()
                iconPath.moveTo(cx, cy + s)
                iconPath.lineTo(cx - s, cy)
                iconPath.lineTo(cx - s * 0.35f, cy)
                iconPath.lineTo(cx - s * 0.35f, cy - s)
                iconPath.lineTo(cx + s * 0.35f, cy - s)
                iconPath.lineTo(cx + s * 0.35f, cy)
                iconPath.lineTo(cx + s, cy)
                iconPath.close()
                canvas.drawPath(iconPath, fillPaint)
            }
            IslandMode.DEVICE -> {
                iconPath.reset()
                iconPath.moveTo(cx - s * 0.7f, cy - s)
                iconPath.lineTo(cx + s * 0.7f, cy)
                iconPath.lineTo(cx - s * 0.7f, cy + s)
                iconPath.lineTo(cx - s * 0.7f, cy - s)
                iconPath.moveTo(cx - s * 0.7f, cy + s)
                iconPath.lineTo(cx + s * 0.7f, cy)
                canvas.drawPath(iconPath, fillPaint)
            }
            IslandMode.RINGER -> {
                iconPath.reset()
                iconPath.moveTo(cx - s * 0.8f, cy + s * 0.55f)
                iconPath.lineTo(cx + s * 0.8f, cy + s * 0.55f)
                iconPath.lineTo(cx + s * 0.55f, cy + s * 0.15f)
                iconPath.lineTo(cx + s * 0.55f, cy - s * 0.25f)
                iconPath.quadTo(cx, cy - s, cx - s * 0.55f, cy - s * 0.25f)
                iconPath.lineTo(cx - s * 0.55f, cy + s * 0.15f)
                iconPath.close()
                canvas.drawPath(iconPath, fillPaint)
            }
            IslandMode.HOME -> {
                iconPath.reset()
                iconPath.moveTo(cx, cy - s)
                iconPath.lineTo(cx + s, cy)
                iconPath.lineTo(cx + s * 0.6f, cy)
                iconPath.lineTo(cx + s * 0.6f, cy + s)
                iconPath.lineTo(cx - s * 0.6f, cy + s)
                iconPath.lineTo(cx - s * 0.6f, cy)
                iconPath.lineTo(cx - s, cy)
                iconPath.close()
                canvas.drawPath(iconPath, fillPaint)
            }
            IslandMode.ALARM, IslandMode.SLEEP -> {
                ringPaint.color = color
                ringPaint.strokeWidth = dp(1.6f)
                canvas.drawCircle(cx, cy, s * 0.85f, ringPaint)
                canvas.drawLine(cx, cy, cx, cy - s * 0.55f, ringPaint)
                canvas.drawLine(cx, cy, cx + s * 0.45f, cy, ringPaint)
            }
            else -> canvas.drawCircle(cx, cy, s * 0.55f, fillPaint)
        }
    }

    /** Two teams, one on each side of the camera: code, score, overs, then one summary line. */
    private fun drawScoreCard(canvas: Canvas, a: LiveActivity, b: Scoreboard, alpha: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + dp(16f)
        text(canvas, b.league.ifBlank { a.appLabel }, l, top + dp(12f), rr - l - dp(40f), smallPaint, GREY, alpha)
        if (b.inPlay) text(canvas, "LIVE", rr, top + dp(12f), dp(36f), smallPaint, AppStyle.GREEN, alpha, alignRight = true)
        val rowCy = rect.top + dp(58f)
        scoreTeam(canvas, b.home, l, rowCy, (rr - l) / 2f - dp(14f), alpha, alignRight = false)
        scoreTeam(canvas, b.away, rr, rowCy, (rr - l) / 2f - dp(14f), alpha, alignRight = true)
        val cx = rect.centerX()
        val target = b.teams.firstNotNullOfOrNull { it.target }
        if (target != null) {
            text(canvas, "TGT $target", cx, rowCy + dp(5f), dp(60f), smallPaint, GREY, alpha, center = true)
        } else {
            text(canvas, "vs", cx, rowCy + dp(5f), dp(30f), smallPaint, GREY, alpha, center = true)
        }
        if (b.summary.isNotBlank()) {
            text(canvas, b.summary, l, rect.bottom - dp(14f), rr - l, smallPaint, Color.WHITE, alpha)
        }
    }

    private fun scoreTeam(canvas: Canvas, t: Scoreboard.Team, x: Float, cy: Float, room: Float, alpha: Int, alignRight: Boolean) {
        val dot = if (t.batting) " ●" else ""
        text(canvas, t.code + dot, x, cy - dp(14f), room, smallPaint, GREY, alpha, alignRight = alignRight)
        text(canvas, t.score.ifBlank { "–" }, x, cy + dp(11f), room, titlePaint, Color.WHITE, alpha, alignRight = alignRight)
        t.overs?.let { text(canvas, it, x, cy + dp(28f), room, smallPaint, GREY, alpha, alignRight = alignRight) }
    }

    /** A 48 dp transport target with a quiet round background and press feedback. */
    private fun drawTransport(canvas: Canvas, cx: Float, cy: Float, command: String, size: Float, alpha: Int, glyph: (Int) -> Unit) {
        val pressed = pressedMedia == command
        fillPaint.color = withAlpha(Color.WHITE, alpha * (if (pressed) 96 else 30) / 255)
        canvas.drawCircle(cx, cy, size / 2f, fillPaint)
        glyph(alpha)
        mediaHits.add(hitRect(cx - dp(24f), cy - dp(24f), cx + dp(24f), cy + dp(24f)) to command)
    }

    private fun drawMusicExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val t = rect.top + dp(16f)
        val rr = rect.right - pad
        // Narrow cards drop the artwork and the skips before they drop the title.
        val narrow = rect.width() < dp(200f)
        val art = if (rect.width() < dp(180f)) 0f else if (narrow) dp(32f) else dp(44f)
        // Header row: artwork, title, artist, app label as status.
        if (art > 0f) {
            if (usesDots(a)) {
                advanceDots(a)
                val acx = l + art / 2f
                val acy = t + art / 2f
                fillPaint.style = Paint.Style.FILL
                cardDots.drawRing(canvas, fillPaint, acx, acy, art / 2f - dp(1.5f), dp(2.4f), dp(1f),
                    3, tintNow(), a.isPlaying, alpha)
                cardDots.drawRecord(canvas, fillPaint, acx, acy, art / 2f - dp(4f), a.isPlaying, alpha)
            } else drawArtwork(canvas, a, l, t, art, dp(14f), alpha)
        }
        val tx = l + art + if (art > 0f) dp(12f) else 0f
        val appW = if (narrow) 0f else min(dp(84f), smallPaint.measureText(a.appLabel) + dp(4f))
        val nameW = rr - tx - appW - dp(6f)
        if (narrow) {
            text(canvas, a.title, tx, t + dp(15f), nameW, titlePaint, Color.WHITE, alpha)
            text(canvas, a.subtitle, tx, t + dp(34f), nameW, bodyPaint, GREY, alpha)
        } else {
            text(canvas, a.title, tx, t + dp(18f), nameW, titlePaint, Color.WHITE, alpha)
            text(canvas, a.subtitle, tx, t + dp(38f), nameW, bodyPaint, GREY, alpha)
            text(canvas, a.appLabel, rr, t + dp(14f), appW, smallPaint, GREY, late, alignRight = true)
        }
        drawRouteRow(canvas, tx, t + dp(56f), nameW, alpha)
        // Body row: elapsed and time left over the progress line.
        val pos = if (seeking) (a.durationMs * seekFraction).toLong() else a.livePositionMs()
        barY = t + dp(78f)
        barLeft = l
        barRight = rr
        if (a.durationMs > 0L) {
            text(canvas, formatDuration(pos), l, barY - dp(8f), dp(70f), smallPaint, GREY, late)
            if (!narrow) text(
                canvas, "-" + formatDuration((a.durationMs - pos).coerceAtLeast(0L)), rr,
                barY - dp(8f), dp(70f), smallPaint, GREY, late, alignRight = true,
            )
        }
        val thick = if (seeking) dp(6f) else dp(3f)
        val fraction = if (a.durationMs > 0L) (pos.toFloat() / a.durationMs).coerceIn(0f, 1f) else 0f
        val artTint = tintNow()
        fillPaint.color = withAlpha(artTint, late * 50 / 255)
        canvas.drawRoundRect(barLeft, barY - thick / 2, barRight, barY + thick / 2, thick / 2, thick / 2, fillPaint)
        fillPaint.color = withAlpha(artTint, late)
        if (fraction > 0f) canvas.drawRoundRect(
            barLeft, barY - thick / 2, barLeft + (barRight - barLeft) * fraction, barY + thick / 2,
            thick / 2, thick / 2, fillPaint
        )
        // Control row: previous, play/pause, next, each a 48 dp target.
        val cy = t + dp(124f)
        val cx = rect.centerX()
        if (!narrow) drawTransport(canvas, cx - dp(72f), cy, IslandBus.MEDIA_PREVIOUS, dp(48f), late) {
            drawSkip(canvas, cx - dp(72f), cy, false, it)
        }
        drawTransport(canvas, cx, cy, IslandBus.MEDIA_TOGGLE, dp(48f), late) {
            drawPlayPause(canvas, cx, cy, a.isPlaying, it)
        }
        if (!narrow) drawTransport(canvas, cx + dp(72f), cy, IslandBus.MEDIA_NEXT, dp(48f), late) {
            drawSkip(canvas, cx + dp(72f), cy, true, it)
        }
    }

    /**
     * Speaker + route name, drawn only when MediaRouter reports a selected remote route. The
     * emulator has none, so this row is absent there by design rather than faked.
     */
    private fun drawRouteRow(canvas: Canvas, x: Float, y: Float, maxW: Float, alpha: Int) {
        val name = MediaRoutes.any ?: return
        if (maxW < dp(40f)) return
        fillPaint.color = withAlpha(GREY, alpha)
        canvas.drawRoundRect(x, y - dp(4f), x + dp(8f), y + dp(1f), dp(1.5f), dp(1.5f), fillPaint)
        canvas.drawRoundRect(
            x + dp(2f), y + dp(1f), x + dp(6f), y + dp(6f), dp(1f), dp(1f), fillPaint,
        )
        val label = if (MediaRoutes.remoteDisplay != null && MediaRoutes.remoteAudio == null)
            "Cast · ${MediaRoutes.remoteDisplay}" else name
        text(canvas, label, x + dp(14f), y + dp(2f), maxW - dp(14f), smallPaint, GREY, alpha)
    }

    /** Screen recording: the red capture dot, shared by the pill and the card. */
    private fun drawRecordDot(canvas: Canvas, cx: Float, cy: Float, r: Float, alpha: Int) {
        fillPaint.color = withAlpha(IslandFeatures.phoneStyle(features.look).red, alpha)
        canvas.drawCircle(cx, cy, r, fillPaint)
    }

    /**
     * Recording level meter. Android exposes no amplitude for another app's input, so the bars
     * follow the capture clock: real recording state, synthetic peak shape (stated in the docs).
     */
    private fun drawLevelMeter(canvas: Canvas, cx: Float, cy: Float, h: Float, alpha: Int) {
        val bars = 4
        val bw = dp(2.5f)
        val gap = dp(3f)
        val total = bars * bw + (bars - 1) * gap
        val t = (SystemClock.uptimeMillis() % 1_200L) / 1_200f
        for (i in 0 until bars) {
            val phase = (t + i * 0.23f) % 1f
            val level = 0.3f + 0.7f * abs(sin(phase * Math.PI.toFloat()))
            val bh = h * level
            val x = cx - total / 2f + i * (bw + gap)
            fillPaint.color = withAlpha(tintNow(), alpha)
            canvas.drawRoundRect(x, cy - bh / 2, x + bw, cy + bh / 2, bw / 2, bw / 2, fillPaint)
        }
    }

    /** Stop affordance for captures; only drawn when the notification actually supplied one. */
    private fun drawStopButton(canvas: Canvas, alpha: Int) {
        val stop = findAction(activity ?: return, "stop", "end", "finish") ?: return
        val size = dp(48f)
        val x = rect.centerX() - size / 2f
        val y = rect.bottom - dp(16f) - size
        val pressed = pressedAction == stop
        fillPaint.color = withAlpha(IslandFeatures.phoneStyle(features.look).red, alpha * (if (pressed) 255 else 220) / 255)
        canvas.drawRoundRect(x, y, x + size, y + size, size / 2f, size / 2f, fillPaint)
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        val s = dp(14f)
        canvas.drawRoundRect(
            rect.centerX() - s / 2, y + size / 2f - s / 2, rect.centerX() + s / 2,
            y + size / 2f + s / 2, dp(2f), dp(2f), fillPaint,
        )
        actionHits.add(hitRect(x, y, x + size, y + size) to stop)
    }

    private fun drawRecordingExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val t = rect.top
        val rr = rect.right - pad
        // Header row: tinted recording tile, title, app label as status.
        val tint = tintNow()
        fillPaint.color = withAlpha(tint, alpha * 32 / 255)
        canvas.drawCircle(l + dp(18f), t + dp(36f), dp(19f), fillPaint)
        drawRecordDot(canvas, l + dp(18f), t + dp(36f), dp(6.5f), alpha)
        text(canvas, "Recording", l + dp(46f), t + dp(41f), rr - l - dp(110f), titlePaint, Color.WHITE, alpha)
        text(canvas, a.appLabel.ifBlank { "Screen" }, rr, t + dp(40f), dp(100f), smallPaint, GREY, alpha, alignRight = true)
        text(canvas, a.chronometerText() ?: "0:00", l, t + dp(90f), dp(160f), bigPaint, Color.WHITE, alpha)
        drawStopButton(canvas, alpha)
    }

    private fun drawVoiceMemoExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val t = rect.top
        val rr = rect.right - pad
        // Header row: red dot, name, app label.
        drawRecordDot(canvas, l + dp(6f), t + dp(36f), dp(5.5f), alpha)
        text(canvas, a.title.ifBlank { "Voice memo" }, l + dp(20f), t + dp(41f), rr - l - dp(120f), titlePaint, Color.WHITE, alpha)
        text(canvas, a.appLabel, rr, t + dp(40f), dp(110f), smallPaint, GREY, alpha, alignRight = true)
        text(canvas, a.chronometerText() ?: "0:00", l, t + dp(90f), dp(160f), bigPaint, Color.WHITE, alpha)
        drawLevelMeter(canvas, l + dp(16f), rect.bottom - dp(32f), dp(16f), late)
        drawStopButton(canvas, alpha)
    }

    private fun drawMessageExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val t = rect.top + dp(16f)
        val rr = rect.right - pad
        val av = dp(44f)
        drawAvatar(canvas, a, l, t, av, alpha)
        val tx = l + av + dp(12f)
        text(canvas, "now", rr, t + dp(12f), dp(40f), smallPaint, GREY, alpha, alignRight = true)
        text(canvas, a.appLabel, tx, t + dp(12f), rr - dp(44f) - tx, smallPaint, GREY, alpha)
        text(canvas, a.title, tx, t + dp(30f), rr - tx, titlePaint, Color.WHITE, alpha)
        text(canvas, a.subtitle, tx, t + dp(52f), rr - tx, bodyPaint, GREY, alpha)
        if (visibleActions(a).isNotEmpty()) {
            drawActions(canvas, a, l, rect.bottom - dp(16f) - dp(48f), rr, late)
        }
    }

    private fun callAction(a: LiveActivity, control: CallControl): IslandAction? =
        a.actions.firstOrNull { CallControls.controlOf(it.label) == control }

    private fun callStateOf(a: LiveActivity): CallState =
        a.callState ?: IslandSignals.callState(0, a.actions.map { it.label }, a.chronometerText() != null)

    private fun callStatusText(a: LiveActivity): String? = when (callStateOf(a)) {
        CallState.INCOMING -> "Incoming"
        CallState.CALLING -> "Calling…"
        else -> null
    }

    /** Room for the header plus one control row, or just the header when no control exists. */
    private fun callCardHeight(a: LiveActivity): Float {
        val state = callStateOf(a)
        val demo = a.key.startsWith("demo-")
        val canRoute = CallAudio.read(context, demo).canRoute
        val hasRow = if (state == CallState.INCOMING) {
            callAction(a, CallControl.ANSWER) != null || callAction(a, CallControl.DECLINE) != null ||
                callAction(a, CallControl.END) != null
        } else {
            CallControls.offersAudio(state, canRoute) ||
                callAction(a, CallControl.END) != null || callAction(a, CallControl.DECLINE) != null
        }
        return dp(if (hasRow) 170f else 112f)
    }

    /**
     * The call card: who it is with, the live status, and the buttons that make sense right now.
     * Speaker and mute are quiet until they are on (mute turns red when muted); end is red;
     * incoming calls get decline and answer. Every button does real work: the notification's own
     * action where the dialer offers one, otherwise the phone's real communication route and
     * microphone through AudioManager. A control the phone cannot offer is never drawn.
     */
    private fun drawCallExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val demo = a.key.startsWith("demo-")
        val state = callStateOf(a)
        val audio = CallAudio.read(context, demo)
        val answer = callAction(a, CallControl.ANSWER)
        val decline = callAction(a, CallControl.DECLINE)
        val end = callAction(a, CallControl.END) ?: decline
        val incomingDecline = decline ?: if (state == CallState.INCOMING) end else null

        // Header row: photo, name, live status, app label.
        val av = dp(44f)
        val top = rect.top + dp(16f)
        drawAvatar(canvas, a, l, top, av, alpha)
        val tx = l + av + dp(12f)
        text(canvas, a.appLabel, rr, top + dp(11f), dp(104f), smallPaint, GREY, alpha, alignRight = true)
        text(canvas, a.title.ifBlank { a.appLabel }, tx, top + dp(30f), rr - tx, titlePaint, Color.WHITE, alpha)
        var status = CallControls.status(state, a.chronometerText())
        if (state == CallState.INCOMING && answer == null) {
            status = "Incoming call · answer in ${a.appLabel}"
        }
        val connected = state == CallState.ACTIVE
        text(canvas, status, tx, top + dp(51f), rr - tx,
            if (connected) bodyPaint else titlePaint, if (connected) GREY else Color.WHITE, alpha)

        // Control row: 52 dp circles, evenly spaced and never wider than the card.
        val btn = dp(52f)
        val cy = rect.bottom - dp(16f) - btn / 2f
        val controls = CallControls.row(state) { control ->
            when (control) {
                CallControl.ANSWER -> answer != null
                CallControl.DECLINE -> incomingDecline != null
                CallControl.SPEAKER -> audio.canRoute || callAction(a, CallControl.SPEAKER) != null
                CallControl.MUTE -> audio.canRoute || callAction(a, CallControl.MUTE) != null
                CallControl.END -> end != null
                else -> false
            }
        }
        if (controls.isEmpty()) return
        val gap = dp(22f)
        val total = btn * controls.size + gap * (controls.size - 1)
        var cx = rect.centerX() - total / 2f + btn / 2f
        for (control in controls) {
            val half = btn / 2f
            when (control) {
                CallControl.ANSWER -> {
                    drawCallButton(canvas, cx - half, cy - half, btn, AppStyle.GREEN, false, alpha)
                    answer?.let { actionHits.add(hitRect(cx - half, cy - half, cx + half, cy + half) to it) }
                }
                CallControl.DECLINE, CallControl.END -> {
                    drawCallButton(canvas, cx - half, cy - half, btn, IslandFeatures.phoneStyle(features.look).red, true, alpha)
                    val target = if (control == CallControl.DECLINE) incomingDecline ?: end else end
                    target?.let { actionHits.add(hitRect(cx - half, cy - half, cx + half, cy + half) to it) }
                }
                else -> {
                    val on = when (control) {
                        CallControl.SPEAKER -> audio.speakerOn
                        CallControl.MUTE -> audio.muted
                        else -> false
                    }
                    val pressed = pressedAudio == control
                    fillPaint.color = when {
                        control == CallControl.MUTE && on -> withAlpha(IslandFeatures.phoneStyle(features.look).red, alpha * 210 / 255)
                        on -> withAlpha(Color.WHITE, alpha * 62 / 255)
                        pressed -> withAlpha(Color.WHITE, alpha * 40 / 255)
                        else -> withAlpha(Color.WHITE, alpha * 16 / 255)
                    }
                    canvas.drawCircle(cx, cy, half, fillPaint)
                    if (control == CallControl.SPEAKER) {
                        drawSpeakerIcon(canvas, cx, cy, dp(22f), withAlpha(Color.WHITE, alpha))
                    } else {
                        drawMicIcon(canvas, cx, cy, dp(20f), withAlpha(Color.WHITE, alpha), on)
                    }
                    audioHits.add(hitRect(cx - dp(26f), cy - dp(26f), cx + dp(26f), cy + dp(26f)) to control)
                }
            }
            cx += btn + gap
        }
    }

    /** Speaker and mute change the real route in place, then the button lights up. */
    private fun callAudioTap(control: CallControl) {
        val a = activity ?: return
        val demo = a.key.startsWith("demo-")
        val ok = if (control == CallControl.SPEAKER) CallAudio.toggleSpeaker(context, demo)
        else CallAudio.toggleMute(context, demo)
        if (ok) feedback.firm() else feedback.tick()
        settled = false
        kick()
    }

    /** A speaker cone with sound arcs; drawn for the call card's speaker button. */
    private fun drawSpeakerIcon(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        fillPaint.color = color
        fillPaint.style = Paint.Style.FILL
        iconPath.reset()
        iconPath.moveTo(cx - s * 0.46f, cy - s * 0.18f)
        iconPath.lineTo(cx - s * 0.16f, cy - s * 0.18f)
        iconPath.lineTo(cx + s * 0.18f, cy - s * 0.46f)
        iconPath.lineTo(cx + s * 0.18f, cy + s * 0.46f)
        iconPath.lineTo(cx - s * 0.16f, cy + s * 0.18f)
        iconPath.lineTo(cx - s * 0.46f, cy + s * 0.18f)
        iconPath.close()
        canvas.drawPath(iconPath, fillPaint)
        ringPaint.color = color
        ringPaint.strokeWidth = dp(1.7f)
        arcRect.set(cx + s * 0.02f, cy - s * 0.30f, cx + s * 0.62f, cy + s * 0.30f)
        canvas.drawArc(arcRect, -48f, 96f, false, ringPaint)
        arcRect.set(cx + s * 0.02f, cy - s * 0.50f, cx + s * 0.92f, cy + s * 0.50f)
        canvas.drawArc(arcRect, -44f, 88f, false, ringPaint)
    }

    /** A microphone; a slash across it means the call is muted. */
    private fun drawMicIcon(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int, muted: Boolean) {
        fillPaint.color = color
        fillPaint.style = Paint.Style.FILL
        canvas.drawRoundRect(cx - s * 0.22f, cy - s * 0.52f, cx + s * 0.22f, cy + s * 0.10f,
            s * 0.22f, s * 0.22f, fillPaint)
        ringPaint.color = color
        ringPaint.strokeWidth = dp(1.7f)
        arcRect.set(cx - s * 0.40f, cy - s * 0.30f, cx + s * 0.40f, cy + s * 0.34f)
        canvas.drawArc(arcRect, 12f, 156f, false, ringPaint)
        canvas.drawLine(cx, cy + s * 0.34f, cx, cy + s * 0.56f, ringPaint)
        if (muted) {
            ringPaint.strokeWidth = dp(2.1f)
            canvas.drawLine(cx - s * 0.52f, cy - s * 0.52f, cx + s * 0.52f, cy + s * 0.52f, ringPaint)
        }
    }

    /** Cancel, stop and end are destructive, so they wear a quiet red instead of grey. */
    private fun actionDanger(label: String): Boolean {
        val l = label.lowercase()
        return listOf("cancel", "stop", "end", "decline", "hang up", "dismiss", "disconnect", "turn off", "delete")
            .any { l.contains(it) }
    }

    private fun drawGenericExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val rr = rect.right - pad
        val s = dp(52f)
        val cy = rect.centerY()
        val img = a.artwork ?: a.appIcon
        if (img != null) drawImage(canvas, img, l, cy - s / 2, s, dp(IslandMotion.INNER_RADIUS_DP), alpha)
        else drawLetterTile(canvas, a, l, cy - s / 2, s, dp(IslandMotion.INNER_RADIUS_DP), alpha)
        val tx = l + s + dp(16f)
        val clock = a.chronometerText()
        if (clock != null) {
            text(canvas, clock, rr, cy + dp(11f), dp(150f), bigPaint, Color.WHITE, alpha, alignRight = true)
            text(canvas, a.title, tx, cy - dp(4f), rr - dp(130f) - tx, titlePaint, Color.WHITE, alpha)
            text(canvas, a.appLabel, tx, cy + dp(20f), rr - dp(130f) - tx, bodyPaint, GREY, alpha)
        } else {
            text(canvas, a.title, tx, cy - dp(4f), rr - tx, titlePaint, Color.WHITE, alpha)
            text(canvas, a.subtitle.ifBlank { a.appLabel }, tx, cy + dp(20f), rr - tx, bodyPaint, GREY, alpha)
        }
    }

    private fun drawChargingExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val l = rect.left + pad
        val t = rect.top
        val rr = rect.right - pad
        val pct = (a.batteryPercent ?: a.title.filter { it.isDigit() }.toIntOrNull() ?: 50)
            .coerceIn(0, 100)
        // Header row: bolt tile, title, percent.
        val tint = tintNow()
        fillPaint.color = withAlpha(tint, alpha * 32 / 255)
        canvas.drawCircle(l + dp(18f), t + dp(36f), dp(19f), fillPaint)
        drawBolt(canvas, l + dp(18f), t + dp(36f), dp(18f), withAlpha(tint, alpha))
        text(canvas, "Charging", l + dp(46f), t + dp(41f), rr - l - dp(110f), titlePaint, Color.WHITE, alpha)
        text(canvas, "$pct%", rr, t + dp(41f), dp(70f), titlePaint, Color.WHITE, alpha, alignRight = true)
        // Body row: the battery on the right, time to full on the left.
        val bw = dp(52f)
        val bh = dp(20f)
        val bl = rr - bw
        val by = t + dp(62f)
        fillPaint.color = withAlpha(Color.WHITE, alpha * 55 / 255)
        canvas.drawRoundRect(bl, by, rr, by + bh, dp(5f), dp(5f), fillPaint)
        fillPaint.color = withAlpha(tint, alpha)
        val inset = dp(2f)
        val fill = (bw - inset * 2) * pct / 100f
        if (fill > 0f) canvas.drawRoundRect(
            bl + inset, by + inset, bl + inset + fill, by + bh - inset,
            dp(3.5f), dp(3.5f), fillPaint,
        )
        val eta = a.chargeMinutes?.let {
            if (it >= 60) "${it / 60}h ${it % 60}m until full" else "${it}m until full"
        } ?: a.subtitle
        text(canvas, eta, l, t + dp(94f), rr - l - bw - dp(12f), bodyPaint, GREY, alpha)
    }

    // ---------------------------------------------------------------- timer

    private fun isLiveTimer(a: LiveActivity) = a.mode == IslandMode.TIMER && a.clockMs() != null

    /** Header row and controls; ring and digits are drawn by drawTimerMorph below the band. */
    private fun drawTimerExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val l = rect.left + dp(IslandMotion.EXPANDED_MARGIN_DP)
        val rr = rect.right - dp(IslandMotion.EXPANDED_MARGIN_DP)
        val label = if (a.pausedTimerMs != null) "Paused" else if (a.chronometerCountDown) "Timer" else "Stopwatch"
        val title = a.title.ifBlank { if (a.chronometerCountDown) "Timer" else "Stopwatch" }
        // Header row: clock tile, title, state.
        val hx = l + dp(18f)
        val hy = rect.top + dp(36f)
        val tint = tintNow()
        fillPaint.color = withAlpha(tint, alpha * 32 / 255)
        canvas.drawCircle(hx, hy, dp(19f), fillPaint)
        ringPaint.color = withAlpha(tint, alpha)
        ringPaint.strokeWidth = dp(2f)
        canvas.drawCircle(hx, hy, dp(8f), ringPaint)
        canvas.drawLine(hx, hy, hx, hy - dp(5f), ringPaint)
        canvas.drawLine(hx, hy, hx + dp(4f), hy, ringPaint)
        text(canvas, title, l + dp(46f), rect.top + dp(41f), rr - l - dp(96f), titlePaint, Color.WHITE, alpha)
        text(canvas, label, rr, rect.top + dp(40f), dp(86f), smallPaint, GREY, late, alignRight = true)
        if (visibleActions(a).isNotEmpty()) {
            drawActions(canvas, a, l, rect.bottom - dp(16f) - dp(48f), rr, late)
        }
    }

    private fun drawTimerMorph(canvas: Canvas, a: LiveActivity, ea: Float, ca: Float, intro: Float) {
        val vis = (ea + ca).coerceIn(0f, 1f)
        val alpha = (((vis - 0.2f) / 0.8f).coerceIn(0f, 1f) * 255 * intro * contentGateAlpha()).toInt()
        if (alpha < 3) return
        // 0 = compact layout, 1 = expanded layout
        val expandedHeight = specFor(Presentation.EXPANDED, a).h
        val compactHeight = bandHeight()
        val m = ((heightS.value - compactHeight) / (expandedHeight - compactHeight)).coerceIn(0f, 1f)
        // The gap cap is a fraction of the screen, so on a 320 dp-wide screen (large display size)
        // the card is narrower: ring, digits and offsets shrink together.
        val narrow = (rect.width() / dp(340f)).coerceIn(0.70f, 1f)
        val eRing = dp(20f) * narrow
        val ringR = lerp(dp(8.5f), eRing, m)
        val pad = dp(IslandMotion.EXPANDED_MARGIN_DP)
        val compactPad = max(dp(12f), rect.height() * 0.30f)
        // Compact timer reads like the other pills: clock/app icon, digits, then the ring.
        val iconSize = dp(18f)
        val iconX = if (mirrored) rect.right - compactPad - iconSize / 2f else rect.left + compactPad + iconSize / 2f
        val iconAlpha = (alpha * (1f - m)).toInt()
        if (iconAlpha > 2) drawIdentityTile(canvas, a, iconX, rect.centerY(), iconSize, iconAlpha)
        val lead = if (mirrored) rect.right - compactPad - dp(56f) else rect.left + compactPad + dp(56f)
        val trail = if (mirrored) rect.left + compactPad + dp(8.5f) else rect.right - compactPad - dp(8.5f)
        val ringX = lerp(
            trail,
            if (mirrored) rect.left + pad + eRing else rect.right - pad - eRing,
            m,
        )
        // The expanded body sits below the status band; with actions it lifts above the button row.
        val contentTop = rect.top + compactHeight
        val tall = visibleActions(a).isNotEmpty()
        val ringY = lerp(rect.centerY(), contentTop + dp(if (tall) 88f else 80f), m)
        drawRing(canvas, ringX, ringY, ringR, lerp(dp(2.6f), dp(4f), m), timerFraction(a), alpha)

        updateRoll(a)
        digitPaint.textSize = lerp(dp(13.5f), dp(28f) * narrow, m)
        val digitX = lerp(
            lead,
            if (mirrored) rect.right - pad - dp(70f) * narrow else rect.left + pad + dp(70f) * narrow,
            m,
        )
        val baseline = lerp(rect.centerY() + dp(4.6f), contentTop + dp(if (tall) 100f else 92f), m)
        drawRolling(canvas, digitX, baseline, alpha, a.chronometerCountDown, center = true)
    }

    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, r: Float, stroke: Float, fraction: Float, alpha: Int) {
        ringPaint.strokeWidth = stroke
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        ringPaint.color = withAlpha(tintNow(), alpha * 70 / 255)
        canvas.drawOval(arcRect, ringPaint)
        if (fraction > 0.001f) {
            ringPaint.color = withAlpha(tintNow(), alpha)
            canvas.drawArc(arcRect, -90f, 360f * fraction, false, ringPaint)
        }
    }

    /** Countdown: remaining share of the longest duration seen. Stopwatch: sweeps once a minute. */
    private fun timerFraction(a: LiveActivity): Float {
        val remaining = a.clockMs() ?: return 0f
        if (!a.chronometerCountDown) return remaining.mod(60_000L) / 60_000f
        if (timerTotals.size > 16 && a.key !in timerTotals) timerTotals.clear()
        val total = max(timerTotals[a.key] ?: 0L, remaining)
        timerTotals[a.key] = total
        return if (total <= 0L) 0f else remaining.toFloat() / total
    }

    private fun updateRoll(a: LiveActivity) {
        val t = a.chronometerText().orEmpty()
        if (a.key != rollKey) {
            rollKey = a.key; rollText = t; rollPrev = t; rollAt = 0L
        } else if (t != rollText) {
            rollPrev = rollText; rollText = t; rollAt = SystemClock.uptimeMillis()
            // Throttled inside: keeps a live duration readable without announcing every second.
            refreshContentDescription()
        }
    }

    /** Digits that change roll in (from above when counting down, from below when counting up). */
    private fun drawRolling(
        canvas: Canvas,
        right: Float,
        baseline: Float,
        alpha: Int,
        countDown: Boolean,
        center: Boolean = false,
    ) {
        val p = digitPaint
        val cur = rollText
        val prev = rollPrev
        val progress = if (rollAt == 0L) 1f
        else ((SystemClock.uptimeMillis() - rollAt).toFloat() / ROLL_MS).coerceIn(0f, 1f)
        val e = 1f - (1f - progress) * (1f - progress) * (1f - progress)
        val shift = p.textSize * 0.75f
        val dir = if (countDown) 1f else -1f
        val sameShape = prev.length == cur.length
        var x = if (center) right - p.measureText(cur) / 2f else right - p.measureText(cur)
        for (i in cur.indices) {
            val ch = cur[i]
            val s = ch.toString()
            val w = p.measureText(s)
            val old = if (sameShape) prev[i] else ch
            if (old != ch && e < 1f) {
                p.color = withAlpha(tintNow(), (alpha * (1f - e)).toInt())
                canvas.drawText(old.toString(), x, baseline + dir * e * shift, p)
                p.color = withAlpha(tintNow(), (alpha * e).toInt())
                canvas.drawText(s, x, baseline - dir * (1f - e) * shift, p)
            } else {
                p.color = withAlpha(tintNow(), alpha)
                canvas.drawText(s, x, baseline, p)
            }
            x += w
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Alpha that starts rising only after [at] of the open progress, for staggered content. */
    private fun stagger(ea: Float, at: Float) = (((ea - at) / (1f - at)).coerceIn(0f, 1f) * 255).toInt()



    /** While swiping away from an app, its art shrinks with the shape into the island. */
    private fun drawAbsorb(canvas: Canvas, a: LiveActivity, absorb: Float) {
        val img = a.artwork ?: a.appIcon
        val size = min(min(rect.width(), rect.height()) * 0.42f, dp(120f))
        val l = rect.centerX() - size / 2
        val t = rect.centerY() - size / 2
        val alpha = (absorb.coerceIn(0f, 1f) * 255).toInt()
        if (img != null) drawImage(canvas, img, l, t, size, size * 0.24f, alpha)
        else drawLetterTile(canvas, a, l, t, size, size * 0.24f, alpha)
    }

    private fun drawActions(canvas: Canvas, a: LiveActivity, l: Float, t: Float, r: Float, alpha: Int) {
        val actions = visibleActions(a)
        if (actions.isEmpty()) return
        val gap = dp(10f)
        val h = dp(48f)
        val w = (r - l - gap * (actions.size - 1)) / actions.size
        actions.forEachIndexed { i, action ->
            val x = l + i * (w + gap)
            val pressed = pressedAction == action
            fillPaint.color = if (actionDanger(action.label)) {
                withAlpha(IslandFeatures.phoneStyle(features.look).red, alpha * (if (pressed) 96 else 46) / 255)
            } else {
                withAlpha(Color.WHITE, alpha * (if (pressed) 110 else 56) / 255)
            }
            // Dock-style squish: the pressed button shrinks into its own shape. The hit rect below
            // stays the full button, so a tap never has to chase the shrinking paint.
            val sq = if (pressed) dp(1.5f) else 0f
            canvas.drawRoundRect(x + sq, t + sq, x + w - sq, t + h - sq, h / 2 - sq, h / 2 - sq, fillPaint)
            // Narrow cards (large display size) shrink the type, then drop to the first word, so a
            // three-button row never turns into three unlabelled circles.
            val base = smallPaint.textSize
            val room = w - dp(10f)
            var label = action.label
            smallPaint.textSize = base
            if (smallPaint.measureText(label) > room) smallPaint.textSize = base * 0.82f
            if (smallPaint.measureText(label) > room) {
                smallPaint.textSize = base * 0.82f
                label = label.substringBefore(' ')
            }
            smallPaint.textSize = base
            val glyph = if (smallPaint.measureText(label) > room) actionGlyph(canvas, action.label, x + w / 2, t + h / 2, alpha) else false
            if (!glyph) {
                smallPaint.textAlign = Paint.Align.CENTER
                text(canvas, label, x + w / 2, t + h / 2 + dp(4.5f), room, smallPaint, lighten(Color.WHITE), alpha, center = true)
                smallPaint.textAlign = Paint.Align.LEFT
            }
            actionHits.add(hitRect(x, t, x + w, t + h) to action)
        }
    }

    /**
     * Very narrow cards cannot fit three text buttons, so the standard timer verbs fall back to
     * their glyphs (pause, play, square) rather than to ellipsised words.
     */
    private fun actionGlyph(canvas: Canvas, label: String, cx: Float, cy: Float, alpha: Int): Boolean {
        val g = dp(9f)
        fillPaint.color = withAlpha(lighten(Color.WHITE), alpha)
        val l = label.lowercase()
        return when {
            l.contains("pause") -> {
                canvas.drawRoundRect(cx - g * 0.55f, cy - g * 0.8f, cx - g * 0.15f, cy + g * 0.8f, dp(1f), dp(1f), fillPaint)
                canvas.drawRoundRect(cx + g * 0.15f, cy - g * 0.8f, cx + g * 0.55f, cy + g * 0.8f, dp(1f), dp(1f), fillPaint)
                true
            }
            l.contains("resume") || l.contains("play") -> {
                glyphPath.reset()
                glyphPath.moveTo(cx - g * 0.45f, cy - g * 0.8f)
                glyphPath.lineTo(cx + g * 0.65f, cy)
                glyphPath.lineTo(cx - g * 0.45f, cy + g * 0.8f)
                glyphPath.close()
                canvas.drawPath(glyphPath, fillPaint)
                true
            }
            l.contains("stop") || l.contains("end") || l.contains("cancel") -> {
                canvas.drawRoundRect(cx - g * 0.6f, cy - g * 0.6f, cx + g * 0.6f, cy + g * 0.6f, dp(1.5f), dp(1.5f), fillPaint)
                true
            }
            else -> false
        }
    }

    // ---------------------------------------------------------------- drawing helpers

    // Placeholder-cover gradient, rebuilt only when its rect moves (a live pill redraws 60x/s).
    private var artShader: LinearGradient? = null
    private var artShaderKey = Float.NaN

    private fun drawArtwork(canvas: Canvas, a: LiveActivity, l: Float, t: Float, size: Float, radius: Float, alpha: Int) {
        val art = a.artwork
        if (art != null) {
            // A track change cross-fades: the old cover goes out under the new one.
            val mix = artFade.value.coerceIn(0f, 1f)
            prevArt?.let {
                if (mix < 0.999f) drawImage(canvas, it, l, t, size, radius, (alpha * (1f - mix)).toInt())
            }
            drawImage(canvas, art, l, t, size, radius, (alpha * mix).toInt())
            return
        }
        // No cover: keep the app icon, then a tinted tile with a music note. Never an empty box.
        val tint = tintNow()
        fillPaint.color = withAlpha(tint, alpha * 54 / 255)
        canvas.drawRoundRect(l, t, l + size, t + size, radius, radius, fillPaint)
        val icon = a.appIcon
        if (icon != null) {
            val inset = size * 0.14f
            drawImage(canvas, icon, l + inset, t + inset, size - inset * 2f, radius * 0.8f, alpha)
            return
        }
        val cx = l + size / 2f
        val cy = t + size / 2f
        fillPaint.color = withAlpha(tint, alpha)
        canvas.drawCircle(cx - size * 0.15f, cy + size * 0.20f, size * 0.10f, fillPaint)
        canvas.drawCircle(cx + size * 0.15f, cy + size * 0.13f, size * 0.10f, fillPaint)
        glyphStroke.color = withAlpha(tint, alpha)
        glyphStroke.strokeWidth = max(dp(1.4f), size * 0.07f)
        canvas.drawLine(cx + size * 0.02f, cy + size * 0.16f, cx + size * 0.02f, cy - size * 0.20f, glyphStroke)
        canvas.drawLine(cx + size * 0.26f, cy + size * 0.08f, cx + size * 0.26f, cy - size * 0.26f, glyphStroke)
        canvas.drawLine(cx + size * 0.02f, cy - size * 0.20f, cx + size * 0.26f, cy - size * 0.26f, glyphStroke)
    }

    /** Sender / caller photo with the app's icon as a badge, like iOS communication notifications. */
    private fun drawAvatar(canvas: Canvas, a: LiveActivity, l: Float, t: Float, size: Float, alpha: Int) {
        val photo = a.artwork
        if (photo != null) {
            drawImage(canvas, photo, l, t, size, size / 2, alpha)
            val icon = a.appIcon ?: return
            val b = size * 0.42f
            val bx = l + size - b * 0.8f
            val by = t + size - b * 0.8f
            fillPaint.color = withAlpha(baseColor, alpha)
            canvas.drawCircle(bx + b / 2, by + b / 2, b / 2 + dp(2f), fillPaint)
            drawImage(canvas, icon, bx, by, b, b / 2, alpha)
        } else {
            val icon = a.appIcon
            if (icon != null) drawImage(canvas, icon, l, t, size, size * 0.24f, alpha)
            else drawLetterTile(canvas, a, l, t, size, size * 0.24f, alpha)
        }
    }

    private fun drawLetterTile(canvas: Canvas, a: LiveActivity, l: Float, t: Float, size: Float, radius: Float, alpha: Int) {
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawRoundRect(l, t, l + size, t + size, radius, radius, fillPaint)
        letterPaint.textSize = size * 0.46f
        letterPaint.color = withAlpha(Color.WHITE, alpha)
        val letter = (a.title.firstOrNull { it.isLetterOrDigit() } ?: a.appLabel.firstOrNull() ?: '•').uppercase()
        canvas.drawText(letter, l + size / 2, t + size / 2 + size * 0.16f, letterPaint)
    }

    private fun drawImage(canvas: Canvas, bmp: Bitmap, l: Float, t: Float, size: Float, radius: Float, alpha: Int) {
        if (bmp.isRecycled || bmp.width == 0 || bmp.height == 0) return
        val shader = shaders.getOrPut(bmp) { BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val scale = size / min(bmp.width, bmp.height).toFloat()
        matrix.reset()
        matrix.setScale(scale, scale)
        matrix.postTranslate(l - (bmp.width * scale - size) / 2f, t - (bmp.height * scale - size) / 2f)
        shader.setLocalMatrix(matrix)
        imagePaint.shader = shader
        imagePaint.alpha = alpha
        canvas.drawRoundRect(l, t, l + size, t + size, radius, radius, imagePaint)
        imagePaint.shader = null
    }

    private fun drawWave(canvas: Canvas, left: Float, cy: Float, w: Float, maxH: Float, color: Int, active: Boolean, alpha: Int) {
        val bars = 5
        val bw = w / (bars * 2 - 1)
        fillPaint.color = withAlpha(color, alpha)
        val t = SystemClock.uptimeMillis() / 1000f
        for (i in 0 until bars) {
            val phase = sin(t * (6f + i * 1.7f) + i * 1.3f) * 0.5f + 0.5f
            val h = if (active) maxH * (0.25f + 0.75f * phase) else bw
            val x = left + i * bw * 2
            canvas.drawRoundRect(x, cy - h / 2, x + bw, cy + h / 2, bw / 2, bw / 2, fillPaint)
        }
    }

    private fun drawPlayPause(canvas: Canvas, cx: Float, cy: Float, playing: Boolean, alpha: Int) {
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        val s = dp(17f)
        if (playing) {
            val bw = dp(7f)
            canvas.drawRoundRect(cx - dp(10f), cy - s, cx - dp(10f) + bw, cy + s, dp(2f), dp(2f), fillPaint)
            canvas.drawRoundRect(cx + dp(3f), cy - s, cx + dp(3f) + bw, cy + s, dp(2f), dp(2f), fillPaint)
        } else {
            iconPath.reset()
            iconPath.moveTo(cx - dp(10f), cy - s)
            iconPath.lineTo(cx + dp(14f), cy)
            iconPath.lineTo(cx - dp(10f), cy + s)
            iconPath.close()
            canvas.drawPath(iconPath, fillPaint)
        }
    }

    /** iOS-style double triangle. */
    private fun drawSkip(canvas: Canvas, cx: Float, cy: Float, forward: Boolean, alpha: Int) {
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        val d = if (forward) 1f else -1f
        val s = dp(12f)
        iconPath.reset()
        for (offset in floatArrayOf(-s, 0f)) {
            val base = cx + d * offset
            iconPath.moveTo(base, cy - s)
            iconPath.lineTo(base + d * s, cy)
            iconPath.lineTo(base, cy + s)
            iconPath.close()
        }
        canvas.drawPath(iconPath, fillPaint)
    }

    private fun drawCallButton(canvas: Canvas, l: Float, t: Float, size: Float, color: Int, decline: Boolean, alpha: Int) {
        fillPaint.color = withAlpha(color, alpha)
        canvas.drawCircle(l + size / 2, t + size / 2, size / 2, fillPaint)
        drawPhone(canvas, l + size / 2, t + size / 2, size * 0.55f, alpha, decline)
    }

    private fun drawPhone(canvas: Canvas, cx: Float, cy: Float, size: Float, alpha: Int, rotated: Boolean) {
        val d = phoneIcon ?: return
        d.setTint(Color.WHITE)
        d.alpha = alpha
        d.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        canvas.save()
        if (rotated) canvas.rotate(135f, cx, cy)
        d.draw(canvas)
        canvas.restore()
    }

    private fun drawBolt(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        fillPaint.color = color
        val s = size / 2
        iconPath.reset()
        iconPath.moveTo(cx + s * 0.15f, cy - s)
        iconPath.lineTo(cx - s * 0.6f, cy + s * 0.12f)
        iconPath.lineTo(cx - s * 0.02f, cy + s * 0.12f)
        iconPath.lineTo(cx - s * 0.15f, cy + s)
        iconPath.lineTo(cx + s * 0.6f, cy - s * 0.12f)
        iconPath.lineTo(cx + s * 0.02f, cy - s * 0.12f)
        iconPath.close()
        canvas.drawPath(iconPath, fillPaint)
    }

    private fun drawDownloadGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        fillPaint.color = color
        val s = size / 2f
        glyphStroke.color = color
        glyphStroke.strokeWidth = max(dp(1.8f), size * 0.12f)
        glyphPath.reset()
        glyphPath.moveTo(cx, cy - s)
        glyphPath.lineTo(cx, cy + s * 0.35f)
        glyphPath.moveTo(cx - s * 0.55f, cy - s * 0.1f)
        glyphPath.lineTo(cx, cy + s * 0.38f)
        glyphPath.lineTo(cx + s * 0.55f, cy - s * 0.1f)
        glyphPath.moveTo(cx - s * 0.75f, cy + s * 0.72f)
        glyphPath.lineTo(cx + s * 0.75f, cy + s * 0.72f)
        canvas.drawPath(glyphPath, glyphStroke)
    }

    private fun text(
        canvas: Canvas, s: String, x: Float, y: Float, maxW: Float, p: TextPaint, color: Int, alpha: Int,
        alignRight: Boolean = false, center: Boolean = false,
    ) {
        if (maxW <= 0f || s.isBlank()) return
        // One line, shortened only when it really does not fit: ellipsize allocates, and this runs
        // for every label on every frame of a live card.
        var out: CharSequence = if (s.indexOf('\n') >= 0) s.replace('\n', ' ') else s
        p.color = withAlpha(color, alpha * Color.alpha(color) / 255)
        var width = p.measureText(out, 0, out.length)
        if (width > maxW) {
            out = TextUtils.ellipsize(out, p, maxW, TextUtils.TruncateAt.END)
            width = p.measureText(out, 0, out.length)
        }
        val dx = if (alignRight && !center) x - width else x
        canvas.drawText(out, 0, out.length, dx, y, p)
    }

    private fun withAlpha(color: Int, alpha: Int) = ColorUtils.setAlphaComponent(color, alpha.coerceIn(0, 255))
    private fun lighten(color: Int) = ColorUtils.blendARGB(color, Color.WHITE, 0.25f)

    private fun findAction(a: LiveActivity, vararg words: String) =
        a.actions.firstOrNull { act -> words.any { act.label.contains(it, ignoreCase = true) } }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val local = MotionEvent.obtain(e)
        local.setLocation(e.x / fit.scale, e.y / fit.scale)
        return try { handleTouch(local) } finally { local.recycle() }
    }

    /** A detached circle: a tap swaps it into the pill; a hold does nothing. */
    private var circleDown: LiveActivity? = null
    /** A touch that started on the +N bubble: it only ever counts as a tap. */
    private var bubbleDown = false

    private fun viewCenter() = (if (width > 0) width else resources.displayMetrics.widthPixels) / 2f / fit.scale

    private fun gestureCardNow(out: RectF) {
        val press = pressS.value
        val cx = viewCenter()
        val w = widthS.value * press
        val h = max(dp(1f), heightS.value + stretchS.value) * press
        val bottom = gestureCardBottom()
        out.set(cx - w / 2f, bottom - h, cx + w / 2f, bottom)
    }

    /**
     * Touches in gesture bar style: the bar and the open card act, and nothing else. The bar's box
     * is the only part of the window that takes touches while compact, so the system gesture area,
     * the app below and the keyboard keep theirs.
     */
    private fun handleGestureTouch(e: MotionEvent): Boolean {
        updateGestureGeometry()
        val card = RectF().also(::gestureCardNow)
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                if (isConcealed) return false
                if (activity == null) return false
                gestureDownBar = false; gestureDownCard = false
                gestureDownOnStack = false
                if (gestureBarHit.contains(e.x, e.y)) {
                    gestureDownBar = true
                    gestureDownOnStack = stackCount > 0 && barStackHit.contains(e.x, e.y)
                } else if (presentation == Presentation.EXPANDED && card.contains(e.x, e.y)) {
                    gestureDownCard = true
                    pressedAction = actionHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedAudio = audioHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedMedia = mediaHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedRow = stackHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                } else {
                    if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                    return false
                }
                tracking = true
                dragging = false
                downX = e.x
                downY = e.y
                gestureDownAt = SystemClock.uptimeMillis()
                cycleS.snap(0f)
                velocityTracker.clear()
                velocityTracker.addMovement(e)
                pressS.snap(if (gestureDownCard) 0.985f else 0.94f)
                callbacks?.onInteraction()
                settled = false
                kick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = e.x - downX
                val dy = e.y - downY
                velocityTracker.addMovement(e)
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    pressedAction = null; pressedMedia = null; pressedRow = null
                    cancelBarTap()
                }
                if (dragging) {
                    if (gestureDownBar && presentation != Presentation.EXPANDED && dy < 0f && abs(dy) > abs(dx)) {
                        callbacks?.onDragSpace(true)
                        previewExpand((-dy / dp(100f)).coerceIn(0f, 1f))
                    } else if (gestureDownCard) {
                        if (abs(dx) > abs(dy) && stackCount > 0) {
                            cycleS.snap(-dp(34f) * kotlin.math.tanh(dx / dp(34f)))
                        } else stretchS.snap(rubber(dy))
                    }
                    kick()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!tracking) return false
                val wasBar = gestureDownBar
                val wasCard = gestureDownCard
                val cancelled = e.actionMasked == MotionEvent.ACTION_CANCEL
                finishTouch()
                gestureDownBar = false; gestureDownCard = false
                val dx = e.x - downX
                val dy = e.y - downY
                cycleS.target = 0f
                if (dragging && wasBar) show(activity, presentation)
                val swipe = IslandGestureBar.swipe(dx / density, dy / density, stackCount > 0)
                when {
                    cancelled -> Unit
                    wasBar -> {
                        if (dragging) {
                            when (swipe) {
                                IslandGestureBar.Swipe.EXPAND -> { feedback.tick(); callbacks?.onExpandRequest() }
                                IslandGestureBar.Swipe.CYCLE -> { feedback.tick(); callbacks?.onCycle() }
                                IslandGestureBar.Swipe.COLLAPSE -> if (presentation == Presentation.EXPANDED) {
                                    feedback.tick(); callbacks?.onCollapseRequest()
                                }
                                IslandGestureBar.Swipe.NONE -> Unit
                            }
                        } else if (e.actionMasked != MotionEvent.ACTION_UP ||
                            SystemClock.uptimeMillis() - gestureDownAt >= LONG_PRESS_MS) {
                            // A press and hold on the bar is swallowed whole: no stack, no card
                            // and nothing for the system in our touch area.
                            swallowHold("Bar")
                        } else if (gestureDownOnStack) {
                            // The +N count on the bar opens the stack list at once.
                            cancelBarTap()
                            feedback.tick()
                            callbacks?.onStackRequest()
                        } else {
                            feedback.tick()
                            onBarTap(e.x, e.y)
                        }
                    }
                    wasCard -> {
                        if (dragging && swipe == IslandGestureBar.Swipe.CYCLE) {
                            feedback.tick()
                            callbacks?.onCycle()
                        } else if (dragging && swipe == IslandGestureBar.Swipe.COLLAPSE) {
                            feedback.tick()
                            callbacks?.onCollapseRequest()
                        } else if (!dragging) {
                            performClick()
                            gestureCardTap(e.x, e.y, card)
                        }
                    }
                }
                return true
            }
        }
        return false
    }

    private fun gestureCardTap(x: Float, y: Float, card: RectF) {
        val a = activity ?: return
        stackHits.firstOrNull { it.first.contains(x, y) }?.let {
            feedback.tick()
            callbacks?.onPickStack(it.second)
            return
        }
        if (stackList != null) { callbacks?.onCollapseRequest(); return }
        audioHits.firstOrNull { it.first.contains(x, y) }?.let {
            callAudioTap(it.second)
            return
        }
        actionHits.firstOrNull { it.first.contains(x, y) }?.let {
            callbacks?.onAction(a, it.second)
            feedback.tick()
            return
        }
        mediaHits.firstOrNull { it.first.contains(x, y) }?.let {
            val command = it.second
            feedback.tick()
            if (command == IslandBus.MEDIA_TOGGLE) {
                activity = a.copy(isPlaying = !a.isPlaying, positionMs = a.livePositionMs(),
                    positionUpdatedAt = SystemClock.elapsedRealtime())
                kick()
            }
            callbacks?.onMedia(a, command)
            return
        }
        if (y <= card.top + dp(64f)) {
            feedback.tick()
            callbacks?.onCollapseRequest()
            return
        }
        callbacks?.onOpen(a)
        feedback.tick()
    }

    private fun handleTouch(e: MotionEvent): Boolean {
        if (gestureBarActive()) return handleGestureTouch(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                if (presentation == Presentation.COMPACT) {
                    val c = minimalCenters().firstOrNull {
                        val dx = e.x - it.cx
                        val dy = e.y - it.cy
                        dx * dx + dy * dy <= (it.radius + dp(6f)) * (it.radius + dp(6f))
                    }
                    if (c != null) {
                        circleDown = c.activity
                        circleDownAt = SystemClock.uptimeMillis()
                        return true
                    }
                }
                // The +N bubble sits beside the pill, outside its gesture inset: a tap cycles.
                if (stackS.value > 0.5f && stackRect.contains(e.x, e.y)) {
                    bubbleDown = true
                    tracking = true
                    dragging = false
                    downX = e.x
                    downY = e.y
                    callbacks?.onInteraction()
                    return true
                }
                hit.set(rect)
                // Gesture inset: the pill itself sits inside SystemUI's status-bar pull-down zone,
                // which cancels any downward drag that starts there. Growing our own hit area
                // downward lets a pull that starts below the status row belong to the island.
                val inset = if (presentation == Presentation.COMPACT) dp(30f) else dp(10f)
                hit.inset(-inset, -inset)
                if (isConcealed) return false
                if (!hit.contains(e.x, e.y)) {
                    // A tap on the empty area beside an open card collapses it.
                    if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                    return false
                }
                tracking = true
                dragging = false
                downAt = SystemClock.uptimeMillis()
                downX = e.x
                downY = e.y
                cycleS.snap(0f)
                velocityTracker.clear()
                velocityTracker.addMovement(e)
                val a = activity
                seeking = presentation == Presentation.EXPANDED && a?.mode == IslandMode.MUSIC &&
                    a.durationMs > 0L && abs(e.y - barY) < dp(16f) &&
                    e.x >= barLeft - dp(12f) && e.x <= barRight + dp(12f)
                if (seeking) seekFraction = fractionAt(e.x)
                if (presentation == Presentation.EXPANDED) {
                    pressedAction = actionHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedAudio = audioHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedMedia = mediaHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                    pressedRow = stackHits.firstOrNull { it.first.contains(e.x, e.y) }?.second
                }
                // Growing the window mid-gesture makes WindowManager cancel the touch stream, so a
                // compact pull stays inside the fixed gesture inset below the pill. Only the
                // expanded card (seeking) needs the taller window, and it is already that tall.
                if (presentation != Presentation.COMPACT) callbacks?.onDragSpace(true)
                pressS.snap(if (presentation == Presentation.EXPANDED) 0.985f else 0.94f)
                callbacks?.onInteraction()
                settled = false
                kick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (bubbleDown) return true
                if (!tracking) return false
                val dx = e.x - downX
                val dy = e.y - downY
                velocityTracker.addMovement(e)
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    if (traceMotion) android.util.Log.d("DDMotion", "drag-start dx=$dx dy=$dy")
                    dragging = true
                    pressedAction = null; pressedMedia = null; pressedRow = null
                }
                if (seeking) {
                    seekFraction = fractionAt(e.x)
                    invalidate()
                } else if (dragging) {
                    when {
                        presentation == Presentation.COMPACT && abs(dx) > abs(dy) -> {
                            // The row resists past its ends instead of stopping dead.
                            cycleS.snap(-dp(34f) * kotlin.math.tanh(dx / dp(34f)))
                        }
                        presentation == Presentation.COMPACT && dy > dp(6f) -> {
                            // Drag-to-expand: the shell follows the finger and resists near the end,
                            // so pulling down grows the island progressively instead of waiting for UP.
                            dragExpand = 1f - exp(-dy / dp(110f))
                            previewExpand(dragExpand)
                        }
                        else -> stretchS.snap(rubber(dy))
                    }
                    kick()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val circle = circleDown
                if (circle != null) {
                    circleDown = null
                    if (SystemClock.uptimeMillis() - circleDownAt < LONG_PRESS_MS) {
                        feedback.tick()
                        callbacks?.onSwap(circle)
                    } else swallowHold("Circle")
                    return true
                }
                if (bubbleDown) {
                    bubbleDown = false
                    finishTouch()
                    onTapUp(e.x, e.y)
                    return true
                }
                if (!tracking) return false
                finishTouch()
                val dx = e.x - downX
                val dy = e.y - downY
                lastDragDy = dy
                val a = activity
                if (traceMotion) android.util.Log.d("DDMotion", "up drag=$dragging dx=$dx dy=$dy pres=$presentation")
                when {
                    dragging && abs(dx) > dp(36f) && abs(dx) > abs(dy) &&
                        presentation == Presentation.COMPACT -> {
                        feedback.tick()
                        // Carry the fling into the returning offset spring.
                        val vx = velocityTracker.xVelocity
                        cycleS.carry(-vx / fit.scale * 0.35f)
                        callbacks?.onCycle()
                        cycleS.target = 0f
                    }
                    // Side swipe on an open card cycles the stacked activities too.
                    dragging && abs(dx) > dp(36f) && abs(dx) > abs(dy) &&
                        presentation == Presentation.EXPANDED && stackCount > 0 -> {
                        feedback.tick()
                        callbacks?.onCycle()
                    }
                    seeking && a != null -> {
                        val pos = (a.durationMs * seekFraction).toLong()
                        activity = a.copy(positionMs = pos, positionUpdatedAt = SystemClock.elapsedRealtime())
                        callbacks?.onMedia(a, IslandBus.MEDIA_SEEK, pos)
                        feedback.tick()
                    }
                    dragging && dy < -dp(26f) -> swipeUp()
                    dragging && dy > dp(26f) && presentation == Presentation.COMPACT -> {
                        // The pull is capped by the gesture inset below the pill, so commit from
                        // inside that inset (about a third of the way, like iOS).
                        if (dragExpand > 0.28f) {
                            // Commit: the same expand spring carries the shape the rest of the way.
                            HapticPolicy.emit(IslandGesture.EXPAND, feedback)
                            dragExpand = 0f
                            callbacks?.onExpandRequest()
                        } else {
                            // Not far enough: the shape springs back to the pill.
                            dragExpand = 0f
                            show(activity, Presentation.COMPACT)
                        }
                    }
                    // A pull too short to commit must still spring back rather than park the
                    // shell at a preview size.
                    dragging && dragExpand > 0f -> {
                        dragExpand = 0f
                        show(activity, Presentation.COMPACT)
                    }
                    !dragging -> {
                        if (SystemClock.uptimeMillis() - downAt >= LONG_PRESS_MS) {
                            // A hold anywhere on the island shows nothing.
                            swallowHold("Island")
                        } else {
                            performClick()
                            onTapUp(e.x, e.y)
                        }
                    }
                }
                seeking = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                bubbleDown = false
                if (circleDown != null) {
                    circleDown = null
                    return true
                }
                // A downward pull leaves the window (SystemUI owns the zone above it and a taller
                // window would deaden the screen below), so the platform cancels the stream at the
                // edge of our gesture inset. That is the end of the pull: commit if it got far
                // enough, otherwise let the same springs carry the shell back.
                if (dragExpand > 0f) {
                    if (traceMotion) android.util.Log.d("DDEvent", "cancel dragExpand=$dragExpand")
                    // Any real pull (past slop, downward) that the system takes away counts as
                    // an expand: SystemUI claims this zone at an unpredictable point, so waiting
                    // for a larger travel would make the gesture feel dead.
                    if (dragExpand > 0.04f) {
                        dragExpand = 0f
                        HapticPolicy.emit(IslandGesture.EXPAND, feedback)
                        callbacks?.onExpandRequest()
                    } else {
                        dragExpand = 0f
                        show(activity, Presentation.COMPACT)
                    }
                }
                finishTouch()
                seeking = false
                return true
            }
        }
        return tracking
    }

    private fun finishTouch() {
        callbacks?.onDragSpace(false)
        tracking = false
        pressedAction = null; pressedMedia = null; pressedRow = null; pressedAudio = null
        cycleS.target = 0f
        pressS.target = 1f
        stretchS.target = 0f
        settled = false
        kick()
    }

    /**
     * Drag-to-expand preview: the shell tracks the finger between the two layouts and the
     * content crossfades, so releasing feels like the same spring finishing the move.
     */
    private fun previewExpand(f: Float) {
        val base = specFor(Presentation.COMPACT, activity)
        val grown = specFor(Presentation.EXPANDED, activity)
        widthS.snap(base.w + (grown.w - base.w) * f)
        heightS.snap(base.h + (grown.h - base.h) * f)
        radiusS.snap(base.r + (grown.r - base.r) * f)
        centerS.snap(base.cx + (grown.cx - base.cx) * f)
        topS.snap(topFor(Presentation.COMPACT, activity) + (baseTop - topFor(Presentation.COMPACT, activity)) * f)
        compactA.target = 1f - f
        expandedA.target = f
        compactA.stiffness = IslandMotion.CONTENT_OUT_K
        expandedA.stiffness = IslandMotion.CONTENT_IN_K
        settled = false
    }

    /**
     * Redraw only where the island was and is going. The window is full width but only as tall
     * as the island, so this skips the transparent strip beside the card and below the pill.
     * Falls back to a full invalidate whenever the shape is not simply spring-driven (intro,
     * conceal, absorb), where the drawn extent is not the settled rect.
     */
    private fun invalidateFrame() {
        if (gestureBarActive() || introS.value < 0.999f || concealS.value < 0.999f || isAbsorbing) {
            invalidate()
            return
        }
        val pad = dp(28f)
        val w = widthS.value * pressS.value
        val h = (heightS.value + stretchS.value) * pressS.value
        val cx = centerS.value
        invalidateRect.set(lastDrawnRect)
        invalidateRect.union(cx - w / 2f - pad, topS.value - pad, cx + w / 2f + pad, topS.value + h + pad)
        for (c in minimalCenters()) {
            invalidateRect.union(
                c.cx - c.radius - pad, c.cy - c.radius - pad,
                c.cx + c.radius + pad, c.cy + c.radius + pad,
            )
        }
        if (stackS.value > 0.01f) invalidateRect.union(stackRect)
        val s = fit.scale
        invalidate(
            (invalidateRect.left * s).toInt().coerceAtLeast(0),
            (invalidateRect.top * s).toInt().coerceAtLeast(0),
            kotlin.math.ceil(invalidateRect.right * s).toInt().coerceAtMost(width),
            kotlin.math.ceil(invalidateRect.bottom * s).toInt().coerceAtMost(height),
        )
        dragExpand = dragExpand.coerceIn(0f, 1f)
    }

    /** Debug instrument: measured rect, every detached circle and the gates for one frame. */
    private fun logGeometry() {
        val sb = StringBuilder(160)
        // View identity: MainActivity hosts its own demo island in the same process.
        sb.append(System.identityHashCode(this)).append(' ')
            .append(SystemClock.uptimeMillis()).append(' ')
            .append(rect.left).append(' ').append(rect.top).append(' ')
            .append(rect.right).append(' ').append(rect.bottom).append(' ')
            .append(presentation.name).append(' ')
            .append(contentGateAlpha()).append(' ')
            .append(compactA.value).append(' ').append(expandedA.value).append(' ')
            .append(minimalS.value).append(' ').append(outgoingS.value).append(' ')
            .append(detached.size)
        for (c in minimalCenters()) {
            sb.append(' ').append(c.activity?.key ?: "-").append(':')
                .append(c.cx).append(',').append(c.cy).append(',').append(c.radius)
        }
        android.util.Log.d("DDGeom", sb.toString())
    }

    private fun rubber(dy: Float): Float {
        val limit = dp(34f)
        return sign(dy) * limit * (1f - exp(-abs(dy) / dp(140f)))
    }

    private fun fractionAt(x: Float) = ((x - barLeft) / max(1f, barRight - barLeft)).coerceIn(0f, 1f)

    private fun swipeUp() {
        val a = activity ?: return
        // Swipe up on the card dismisses the current activity; on the pill it dismisses too.
        HapticPolicy.emit(IslandGesture.DISMISS, feedback)
        callbacks?.onDismiss(a)
    }

    private var lastDragDy = 0f

    /** TalkBack: Activate, Expand / Collapse and Dismiss, matching the touch gestures. */
    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val a = activity ?: return
        info.isClickable = true
        info.className = "android.widget.Button"
        when (presentation) {
            Presentation.COMPACT -> info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND)
            Presentation.EXPANDED -> info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE)
            else -> Unit
        }
        if (!a.isTransient) info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
    }

    override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean {
        val a = activity
        return when (action) {
            android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND -> {
                callbacks?.onExpandRequest(); true
            }
            android.view.accessibility.AccessibilityNodeInfo.ACTION_COLLAPSE -> {
                callbacks?.onCollapseRequest(); true
            }
            android.view.accessibility.AccessibilityNodeInfo.ACTION_DISMISS -> {
                if (a == null) return super.performAccessibilityAction(action, args)
                feedback.firm()
                callbacks?.onDismiss(a)
                true
            }
            else -> super.performAccessibilityAction(action, args)
        }
    }

    /** Hit on interactive controls (buttons, transport, header, stack rows) stays instant. */
    private fun isControlHit(x: Float, y: Float): Boolean {
        // The ring notch and the +N bubble beside the pill open the stack at once.
        if (stackCount > 0 && ringNotchHit.contains(x, y)) return true
        if (stackCount > 0 && stackS.value > 0.5f && stackRect.contains(x, y)) return true
        if (presentation != Presentation.EXPANDED) return false
        if (actionHits.any { it.first.contains(x, y) }) return true
        if (audioHits.any { it.first.contains(x, y) }) return true
        if (mediaHits.any { it.first.contains(x, y) }) return true
        if (stackHits.any { it.first.contains(x, y) }) return true
        // The header row collapses the card at once, never after a double-tap wait.
        return y <= bandHeight() + dp(60f)
    }

    private fun onTapUp(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        // A tap on the pill, the +N bubble, a control or the card header acts at once.
        // Only the card body waits for a possible double tap.
        if (isControlHit(x, y) || presentation == Presentation.IDLE || presentation == Presentation.COMPACT) {
            handleTap(x, y)
            return
        }
        val near = abs(x - lastTapX) < dp(48f) && abs(y - lastTapY) < dp(48f)
        if (pendingTap != null && now - lastTapAt <= doubleTapMs && near) {
            removeCallbacks(pendingTap); pendingTap = null; lastTapAt = 0L
            onDoubleTap()
            return
        }
        lastTapAt = now; lastTapX = x; lastTapY = y
        val r = Runnable { pendingTap = null; handleTap(x, y) }
        pendingTap = r
        postDelayed(r, doubleTapMs)
    }

    private fun onDoubleTap() {
        val a = activity ?: return
        if (traceMotion) android.util.Log.d("DDEvent", "double-tap pres=$presentation")
        feedback.tick()
        // Little squish so the gesture registers visually before the morph.
        // Preserve velocity rather than teleporting the whole island on the second tap.
        pressS.target = 1f
        when (presentation) {
            Presentation.COMPACT -> callbacks?.onExpandRequest()
            Presentation.EXPANDED -> if (!a.isTransient) callbacks?.onCollapseRequest() else callbacks?.onDismiss(a)
            Presentation.CIRCLE, Presentation.BAR -> callbacks?.onOpen(a)
            Presentation.IDLE -> Unit
        }
        settled = false
        kick()
    }

    private fun handleTap(x: Float, y: Float) {
        val a = activity
        if (a == null) { callbacks?.onHomeRequest(); return }
        // Camera ring notch: open the stack list at once.
        if (presentation == Presentation.COMPACT && stackCount > 0 && ringNotchHit.contains(x, y)) {
            feedback.tick()
            callbacks?.onStackRequest()
            return
        }
        // +N bubble: open the small list of stacked activities.
        if (stackS.value > 0.5f && stackCount > 0 && stackRect.contains(x, y)) {
            feedback.tick()
            callbacks?.onStackRequest()
            return
        }
        when (presentation) {
            Presentation.IDLE -> return
            // Tap the pill: open the current activity's card.
            Presentation.COMPACT -> callbacks?.onExpandRequest()
            Presentation.CIRCLE, Presentation.BAR -> callbacks?.onOpen(a)
            Presentation.EXPANDED -> {
                // Stack list row: pick that activity.
                stackHits.firstOrNull { it.first.contains(x, y) }?.let {
                    feedback.tick()
                    callbacks?.onPickStack(it.second)
                    return
                }
                if (stackList != null) { callbacks?.onCollapseRequest(); return }
                audioHits.firstOrNull { it.first.contains(x, y) }?.let {
                    callAudioTap(it.second)
                    return
                }
                actionHits.firstOrNull { it.first.contains(x, y) }?.let {
                    callbacks?.onAction(a, it.second)
                    feedback.tick()
                    return
                }
                mediaHits.firstOrNull { it.first.contains(x, y) }?.let {
                    val command = it.second
                    feedback.tick()
                    if (command == IslandBus.MEDIA_TOGGLE) {
                        // Flip instantly so the button feels responsive; the real state follows.
                        activity = a.copy(
                            isPlaying = !a.isPlaying,
                            positionMs = a.livePositionMs(),
                            positionUpdatedAt = SystemClock.elapsedRealtime(),
                        )
                        kick()
                    }
                    callbacks?.onMedia(a, command)
                    return
                }
                // Header row collapses; anywhere else in the card opens the app.
                if (y <= bandHeight() + dp(60f)) {
                    feedback.tick()
                    callbacks?.onCollapseRequest()
                    return
                }
                callbacks?.onOpen(a)
            }
        }
        feedback.tick()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** Debug: log what an accessibility service actually reads from this view. */
    fun logAccessibilityNode() {
        val n = createAccessibilityNodeInfo() ?: return
        val acts = n.actionList.joinToString(",") { it.id.toString() }
        android.util.Log.d(
            "DDA11y",
            "desc=${n.contentDescription} text=${n.text} class=${n.className} " +
                "live=${accessibilityLiveRegion} clickable=${n.isClickable} actions=[$acts]",
        )
    }

    /**
     * One readable sentence per card, not a reading of glyphs and meters. Clocks refresh on a
     * 5 s throttle so a polite live region does not announce every tick.
     */
    private fun refreshContentDescription() {
        val a = activity
        val now = SystemClock.uptimeMillis()
        val desc = when {
            a == null -> "Dynamic Island"
            a.mode == IslandMode.MUSIC -> "Now playing ${a.title} by ${a.subtitle}"
            a.mode == IslandMode.TIMER -> {
                val clock = a.chronometerText()
                val state = when {
                    a.pausedTimerMs != null -> "paused at $clock"
                    a.chronometerCountDown -> "$clock remaining"
                    else -> "$clock elapsed"
                }
                "${a.title.ifBlank { "Timer" }}, $state"
            }
            a.mode == IslandMode.CALL -> "Call from ${a.title}, ${a.chronometerText() ?: "connecting"}"
            a.mode == IslandMode.RECORDING ->
                "Screen recording${a.chronometerText()?.let { ", $it" } ?: ""}"
            a.mode == IslandMode.VOICE_MEMO -> {
                val app = a.appLabel.takeIf { it.isNotBlank() && it != "System" }
                "Recording ${a.title.ifBlank { "audio" }}, ${a.chronometerText() ?: "0:00"}" +
                    (app?.let { " in $it" } ?: "")
            }
            a.mode == IslandMode.ORDER -> {
                val o = a.order
                val step = o?.steps?.getOrNull(o.currentStep) ?: a.subtitle
                val eta = o?.eta?.takeIf { it.isNotBlank() }
                "${a.appLabel}: ${a.title}, $step" + (eta?.let { ", $it" } ?: "")
            }
            a.mode == IslandMode.CHARGING -> {
                val eta = a.chargeMinutes?.let { m ->
                    val h = m / 60
                    when {
                        h <= 0 -> ", $m minutes until full"
                        h == 1 -> ", 1 hour ${m % 60} minutes until full"
                        else -> ", $h hours ${m % 60} minutes until full"
                    }
                } ?: ""
                "Charging, ${a.batteryPercent ?: 50} percent$eta"
            }
            else -> "${a.appLabel}: ${a.title}" + (a.chronometerText()?.let { ", $it" } ?: "")
        } + if (stackCount > 0) " " + String.format(context.getString(R.string.cd_stack), stackCount) else ""
        if (desc == contentDescription) return
        // Shape changes and new cards refresh immediately; only live clocks are throttled.
        val isClock = a?.clockMs() != null
        if (isClock && now - lastDescAt < DESC_THROTTLE_MS) return
        lastDescAt = now
        contentDescription = desc
    }

    // ---------------------------------------------------------------- instrumented measurement

    /**
     * Steps every spring by a fixed frame without a display, so an instrumented test can measure
     * the real draw cost of expand, collapse and swap at a fixed cadence.
     */
    @androidx.annotation.VisibleForTesting
    internal fun activeTintForTest(): Int = tintNow()

    @androidx.annotation.VisibleForTesting
    internal fun tintProgressForTest(): Float = tintMix.value

    @androidx.annotation.VisibleForTesting
    internal fun advanceForTest(dtSeconds: Float) {
        for (s in springs) s.step(dtSeconds)
        settled = springs.all { it.isAtRest }
    }

    @androidx.annotation.VisibleForTesting
    internal val settledForTest: Boolean get() = settled

    companion object {
        /** Set only by the debug receiver: logs every frame's shell geometry for measurement. */
        var traceMotion = false

        /** Secondary text: the system's white at 70%, like the shade's supporting line. */
        private val GREY = 0xB3FFFFFF.toInt()
        private const val LONG_PRESS_MS = 350L
        private const val SHEEN_MS = 450L
        private const val INTRO_HOLD_MS = 190L
        private const val ROLL_MS = 320L
        private const val DESC_THROTTLE_MS = 5_000L
        private const val GESTURE_PULSE_MS = 2_400L

        /** The +N bubble that stands in for the rest of the stack beside the pill. */
        private const val STACK_RADIUS_DP = 13f
        private const val STACK_GAP_DP = 4f
    }
}

/**
 * Pure gesture-bar math and navigation-mode detection, shared by the overlay window placement
 * and the unit tests.
 *
 * The goal is that the style never disappears or falls back silently on a real phone:
 *  - A reported gesture navigation mode (2) wins even when the measured bottom inset is 0. The
 *    "gesture hint" switch can be off, and overlay windows often have their navigation-bar
 *    inset consumed (delivered as 0).
 *  - A tall bottom inset (three-button bar) is button navigation, so the style falls back to
 *    the pill (the service logs it).
 *  - The bar is placed at the bottom edge of its own window. The window is bottom-anchored and
 *    fitted above the system navigation bar, so the glow is visible next to the system bar
 *    instead of behind it.
 *  - Sizes stay at least a few physical pixels on low densities and small fit scales.
 */
internal object IslandGestureBar {
    enum class Swipe { NONE, EXPAND, COLLAPSE, CYCLE }

    /** The wake intro belongs to the top pill; the bottom gesture bar only fades with activity. */
    fun introAllowed(gestureBarActive: Boolean): Boolean = !gestureBarActive

    /** Dominant-axis swipes never dismiss a live activity. Distances are logical dp. */
    fun swipe(dx: Float, dy: Float, canCycle: Boolean): Swipe = when {
        !dx.isFinite() || !dy.isFinite() -> Swipe.NONE
        abs(dx) > abs(dy) -> if (canCycle && abs(dx) > 36f) Swipe.CYCLE else Swipe.NONE
        dy < -26f -> Swipe.EXPAND
        dy > 26f -> Swipe.COLLAPSE
        else -> Swipe.NONE
    }

    const val BAR_WIDTH_MIN_DP = 130f
    const val BAR_WIDTH_MAX_DP = 156f
    /** Height of the live bar: tall enough to read at a glance and tap comfortably. */
    const val BAR_HEIGHT_DP = 30f
    const val BOTTOM_GAP_DP = 5f
    /**
     * The bar's tap target: a comfortable thumb height, small so it blocks little. It grows upward
     * into the empty space above the compact bar, never inward over the keyboard's keys.
     */
    const val BAR_TOUCH_HEIGHT_DP = 44f
    const val BAR_TOUCH_PAD_X_DP = 12f
    const val CARD_GAP_DP = 8f
    /** The +N count on the bar opens the stack list; its tap target is a normal thumb box. */
    const val STACK_TOUCH_DP = 44f
    /** Below this bar width the +N count is not drawn, so it is not a target either. */
    const val MIN_STACK_BADGE_BAR_WIDTH_DP = 96f
    const val WINDOW_PAD_DP = 24f
    /** The open card: wide enough to read as a card, never a full-width band. */
    const val CARD_WIDTH_MAX_DP = 372f
    const val WINDOW_WIDTH_DP = 160f
    const val COMPACT_CARD_DP = 10f
    /** A navigation bar taller than this is three-button navigation, not a gesture hint. */
    const val BUTTON_NAV_DP = 30f
    /** Smallest drawn bar height in physical pixels, whatever the density or fit scale. */
    const val MIN_BAR_PX = 2f

    fun isGestureNavigation(
        settingsMode: Int,
        resourceMode: Int,
        measuredInsetPx: Float,
        density: Float,
    ): Boolean {
        if (settingsMode == 2 || resourceMode == 2) return true
        if (settingsMode == 0 || resourceMode == 0) return false
        if (measuredInsetPx > BUTTON_NAV_DP * density) return false
        if (measuredInsetPx > 0f) return true
        // No measurement at all: the hint is off or the window consumed the inset. Trust the
        // chosen style unless the system explicitly says button navigation is on.
        return true
    }

    /** Bar width in view pixels: 108-128 dp, about a third of the screen, kept inside the window. */
    fun barWidthPx(screenWidthPx: Float, windowWidthPx: Float, density: Float): Float {
        val minW = BAR_WIDTH_MIN_DP * density
        val maxW = BAR_WIDTH_MAX_DP * density
        val wanted = (screenWidthPx * 0.34f).coerceIn(minW, maxW)
        val room = (windowWidthPx - 8f * density).coerceAtLeast(1f)
        return wanted.coerceAtMost(room).coerceAtLeast(minOf(minW, room))
    }

    /** Bar height in view pixels (before the fit scale): 7 dp, never below the minimum pixels. */
    fun barHeightPx(density: Float, fitScale: Float): Float =
        max(BAR_HEIGHT_DP * density, MIN_BAR_PX / fitScale)

    /** Window width for the style in view pixels: card width plus padding, or the compact width. */
    fun windowWidthPx(cardWidthPx: Float, density: Float): Float =
        if (cardWidthPx > 0f) cardWidthPx + WINDOW_PAD_DP * density else WINDOW_WIDTH_DP * density

    /** Window height in view pixels for the bar, the card and their padding. */
    fun windowHeightPx(cardHeightPx: Float, density: Float): Float =
        (BOTTOM_GAP_DP + BAR_HEIGHT_DP + CARD_GAP_DP + WINDOW_PAD_DP) * density + cardHeightPx

    /** A rectangle in view pixels: plain values, so the rules can be checked without a device. */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        fun contains(x: Float, y: Float): Boolean = x >= left && x <= right && y >= top && y <= bottom
    }

    /**
     * The bar's touch box: the bar plus room to tap. It is [BAR_TOUCH_HEIGHT_DP] dp tall (a normal
     * thumb target) and a few dp wider than the bar, so the rest of the window, the app below and
     * the keyboard keep their touches. The box grows upward around the bar, so a slightly missed
     * tap still lands, and it always holds the bar itself.
     */
    fun barTouchBox(barLeft: Float, barTop: Float, barRight: Float, barBottom: Float,
                    density: Float, windowHeightPx: Float): Box {
        val padX = BAR_TOUCH_PAD_X_DP * density
        val height = BAR_TOUCH_HEIGHT_DP * density
        val cy = (barTop + barBottom) / 2f
        var top = cy - height / 2f
        var bottom = cy + height / 2f
        // Keep the box inside the window; the bar's own place sets the rest.
        if (bottom > windowHeightPx) { bottom = windowHeightPx; top = max(0f, bottom - height) }
        if (top < 0f) { top = 0f; bottom = minOf(height, windowHeightPx) }
        return Box(barLeft - padX, top, barRight + padX, bottom)
    }

    /** Radius of the album art on the bar: it fills the bar's height and never pokes out. */
    fun barArtRadiusPx(barHeightPx: Float, density: Float): Float =
        max(1f, barHeightPx / 2f - 1f * density)
}

/**
 * Tap timing for the gesture bar. One tap opens the compact card, two quick taps within the
 * platform's double-tap window open the stack list. The single tap waits out that window, so a
 * double tap never fires the card and a single tap never fires the stack.
 */
internal class IslandBarTap(private val windowMs: Long = DOUBLE_TAP_WINDOW_MS) {
    enum class Action { NONE, WAIT, CARD, STACK }

    private var firstAt = -1L
    private var firstX = 0f
    private var firstY = 0f

    /** A tap finished at ([now], [x], [y]); [slopPx] is the farthest a double tap may drift. */
    fun onTap(now: Long, x: Float, y: Float, slopPx: Float): Action {
        val second = firstAt >= 0L && now - firstAt in 0L..windowMs &&
            abs(x - firstX) <= slopPx && abs(y - firstY) <= slopPx
        if (second) {
            reset()
            return Action.STACK
        }
        firstAt = now
        firstX = x
        firstY = y
        return Action.WAIT
    }

    /** The double-tap window ran out: a waiting single tap opens the card. */
    fun onTimeout(now: Long): Action {
        if (firstAt < 0L || now - firstAt < windowMs) return Action.NONE
        reset()
        return Action.CARD
    }

    fun reset() {
        firstAt = -1L
    }

    companion object {
        /** The platform's normal double-tap window: quick, yet forgiving for two taps. */
        const val DOUBLE_TAP_WINDOW_MS = 300L
        const val DOUBLE_TAP_SLOP_DP = 48f
    }
}
