package com.dynamicdroid.app

import android.annotation.SuppressLint

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.roundToInt
import android.graphics.BlurMaskFilter
import android.graphics.Rect
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.view.RoundedCorner
import android.text.TextPaint
import android.text.TextUtils
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import androidx.core.graphics.ColorUtils
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

enum class Presentation { IDLE, COMPACT, EXPANDED }

/**
 * The island. Shape and content are driven by springs stepped on every display frame, so
 * every change (new activity, expand, collapse, press, drag) morphs smoothly instead of
 * jumping. Gestures follow iOS:
 *  - compact/minimal: tap opens its app, hold or pull down expands that activity
 *  - expanded: controls work in place; swipe up or tap outside collapses
 */
class IslandView(context: Context) : View(context), Choreographer.FrameCallback {

    interface Callbacks {
        fun onOpen(activity: LiveActivity) {}
        fun onAction(activity: LiveActivity, action: IslandAction) {}
        fun onMedia(activity: LiveActivity, command: String, positionMs: Long? = null) {}
        fun onExpandRequest() {}
        fun onSecondaryExpand(activity: LiveActivity) {}
        fun onSwitchActivity() {}
        fun onCollapseRequest() {}
        fun onDismiss(activity: LiveActivity) {}
        fun onInteraction() {}
        fun onSettled() {}
        fun onAnchorChanged() {}
        fun onGlassFrame() {}
        /** Another app went fullscreen (video, photos, games) or came back out of it. */
        fun onFullscreenChanged(fullscreen: Boolean) {}
        /** The message's Reply pill was tapped. */
        fun onReply(activity: LiveActivity) {}
        /** The volume island's bar was dragged to [fraction] of the stream's range. */
        fun onVolumeChange(fraction: Float) {}
        /** The album art on the open music card was tapped: show the full-screen dot player. */
        fun onDotPlayer() {}
        /** The music card's output button: choose where the sound plays (Android's AirPlay). */
        fun onMediaOutput(activity: LiveActivity) {}
        /** Swiped down on the resting pill: bring back what was put away. */
        fun onUntuck() {}
        /** A ring / vibrate / silent / Do Not Disturb button, or the ringer island, was tapped. */
        fun onRingerMode(state: RingerState) {}
        /** The resting pill was tapped (home card). */
        fun onIdleTap() {}
        /** The flashlight card's brightness slider was dragged to [fraction]. */
        fun onTorchLevel(fraction: Float) {}
        fun onTorchOff() {}
    }

    var callbacks: Callbacks? = null
    var anchorToCutout = true
    var accessibilityHost = true
    // Accessibility overlays sit above the system status bar, so the real status bar can be
    // veiled to make the island's own mini status bar the only one on screen.
    var coverStatusBar = false
    /** The home screen is in front, so the strip behind the island really is the wallpaper. */
    var overHome = false
    private var statusBarHeight = 0f
    private var windowOriginY = 0f
    private var unsafeCutout = false
    private val windowLocation = IntArray(2)

    var activity: LiveActivity? = null
        private set
    var presentation = Presentation.IDLE
        private set

    private var secondary: LiveActivity? = null
    private var userAccent: Int? = null
    private var mediaActions = setOf(IslandBus.MEDIA_PREVIOUS, IslandBus.MEDIA_TOGGLE, IslandBus.MEDIA_NEXT, IslandBus.MEDIA_SEEK)
    private fun showsMediaAction(action: String) = action in mediaActions
    private var departingSecondary: LiveActivity? = null
    private var departingActivity: LiveActivity? = null
    private val presenceS = Spring(0f, 240f, 0.9f, 0.003f)
    private val bubbleCenterS = Spring(0f, 220f, 0.82f, 0.5f)
    private val dropS = Spring(0f, IslandMotion.DROP_K, IslandMotion.DROP_DAMPING_RATIO, 0.003f)
    private val dropImpact = Spring(0f, 95f, 0.86f, 0.003f)
    private var dropImpactArmed = false
    private val dropGeometry = IslandDropGeometry()
    private val dropLiquidGlass = WallpaperLiquidGlass(context)
    private val dropNeck = Path()
    private val secondaryRect = RectF()
    private val dropBody = Path()
    private val dropGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dropSpecularPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val dropImpactPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dropGradientMatrix = Matrix()
    private val dropGradient = RadialGradient(0f, 0f, 1f,
        intArrayOf(Color.argb(54, 238, 248, 255), Color.argb(18, 110, 190, 238), Color.TRANSPARENT),
        floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
    private val dropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = dropGradient }
    private val dropRefraction = Path()
    private var touchingSecondary = false
    private val secondaryHit = RectF()
    private val bubblePress = Spring(1f, 760f, 0.72f, 0.0008f)
    private val secondaryA = Spring(0f, 240f, 0.84f, 0.003f)
    private val timerFeedback = Spring(0f, 280f, 0.85f, 0.003f)

    fun timerDidComplete() {
        timerFeedback.snap(1f); timerFeedback.target = 0f
        haptic(HapticGesture.HOLD, HapticFeedbackConstants.LONG_PRESS)
        kick()
    }

    // ---------------------------------------------------------------- optional features

    private var features = IslandFeatureSet()

    // ---------------------------------------------------------------- look (Apple / Nothing)

    private val apple get() = features.look == IslandLook.APPLE
    private val GREY: Int get() = if (apple) APPLE_GREY else NOTHING_GREY
    private val cMuted: Int get() = if (apple) APPLE_GREY else NothingStyle.muted
    private val cFg: Int get() = if (apple) Color.WHITE else NothingStyle.foreground
    private val cRed: Int get() = if (apple) APPLE_RED else NothingStyle.red
    /** Apple's calls and charging are green; Nothing keeps them grey unless a theme colours them. */
    private val cGreen: Int get() = if (apple) AppStyle.GREEN else accentSoft

    /** SF-like: the system sans at semibold, which Apple asks for in the island (medium or heavier). */
    private val appleSemibold: Typeface by lazy {
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.DEFAULT, 600, false)
        else Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun applyLook() {
        val face = if (apple) appleSemibold else NothingStyle.mono
        listOf(titlePaint, smallPaint, bigPaint, secondaryTimerPaint, digitPaint, statusPaint, scorePaint).forEach { it.typeface = face }
        compactScorePaint.typeface = Typeface.DEFAULT_BOLD
        scorePaint.textSize = dp(if (apple) 26f else 22f)
        bodyPaint.typeface = if (apple) Typeface.DEFAULT else null
        // Apple's compact labels are 15pt; the monospace face was set smaller because it runs wide.
        smallPaint.textSize = dp(if (apple) 13f else 11.5f)
        compactScorePaint.textSize = dp(if (apple) 14f else 12.5f)
        titlePaint.textSize = dp(if (apple) 16.5f else 16f)
        bodyPaint.textSize = dp(if (apple) 15f else 14f)
    }

    /** Apple tints a song's waveform with its artwork; very dark covers fall back to a lighter tint. */
    private fun artTint(a: LiveActivity): Int {
        userAccent?.let { return it }
        if (!apple || wallpaperAccents) return waveColor
        val c = a.accent
        return if (ColorUtils.calculateLuminance(c) < 0.18) ColorUtils.blendARGB(c, Color.WHITE, 0.55f) else c
    }

    /** Dark mode on the phone: iOS draws a thin key line around the island so it stands apart. */
    private fun darkSystem() =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    private var secondaryAccent: Int? = null
    private var screenCorner = 0f
    private var lockDim = false
    private var eventOutlineUntil = 0L
    /** When the current ringer state first showed; drives its one-shot glyph animation. */
    private var ringerAnimAt = 0L
    /** One-shot cricket highlight inferred from a real scoreboard change, never from redraws. */
    private var cricketEvent: String? = null
    private var cricketEventAt = 0L
    private val CRICKET_EVENT_MS = 2_100L

    private fun detectCricketEvent(old: LiveActivity?, next: LiveActivity?): String? {
        if (old == null || next == null || old.key != next.key ||
            old.mode != IslandMode.LIVE || next.mode != IslandMode.LIVE) return null
        val before = old.scoreboard ?: return null
        val after = next.scoreboard ?: return null
        val oldBat = before.batting ?: return null
        val newBat = after.batting ?: return null
        if (!oldBat.abbr.equals(newBat.abbr, true)) return null
        val oldRuns = oldBat.runs ?: return null
        val newRuns = newBat.runs ?: return null
        val oldWickets = oldBat.score.substringAfter('/', "").takeWhile { it.isDigit() }.toIntOrNull()
        val newWickets = newBat.score.substringAfter('/', "").takeWhile { it.isDigit() }.toIntOrNull()
        if (oldWickets != null && newWickets != null && newWickets > oldWickets) return "WICKET"
        return when (newRuns - oldRuns) { 4 -> "FOUR"; 6 -> "SIX"; else -> null }
    }

    private fun cricketEventActive(now: Long = SystemClock.uptimeMillis()) =
        cricketEvent != null && now - cricketEventAt < CRICKET_EVENT_MS

    private val moonCut = Path()
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dimPaint = Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }
    // Levels glide to new values: critically damped, so they settle without wobbling.
    private val levelS = Spring(0f, 340f, 1f, 0.0015f)
    // The flashlight level follows the finger a touch behind; sliders stretch past either end, as on iOS.
    private val torchS = Spring.apple(1f, 0.3f, 0.1f, 0.002f)
    private val sliderStretchS = Spring.apple(0f, 0.38f, 0.32f, 0.3f)
    /** Where the ringer highlight sits: 0 ring, 1 vibrate, 2 silent. It slides between buttons. */
    private val modeS = Spring(0f, 420f, 0.86f, 0.002f)
    /** Album-art backdrop: how much shows (fades with play/pause) and the crossfade between covers. */
    private val artA = Spring(0f, 120f, 1f, 0.003f)
    private val artMix = Spring(1f, 140f, 1f, 0.003f)
    /** Tiny pre-blurred covers; drawn scaled up with filtering, they read as a soft blur for free. */
    private var artBlur: Bitmap? = null
    private var artBlurPrev: Bitmap? = null
    private var artSource: Bitmap? = null
    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artSrc = Rect()
    private val modeHits = ArrayList<Pair<RectF, RingerState>>()
    // ---------------------------------------------------------------- dot music
    private val compactDots = IslandDots(9)
    private val cardDots = IslandDots(15)
    private val dotField = IslandDotField()
    /** How strongly the dot field shows: full while playing, faint when paused. */
    private val fieldA = Spring(0f, 120f, 1f, 0.003f)
    /** Real band levels from the visualizer while the music card is open (null: steady pulse). */
    @Volatile var dotSpectrum: FloatArray? = null
    private var dotMono = false
    private var dotSong: String? = null
    private var dotsAt = 0L

    private fun usesDots(a: LiveActivity?) = features.dotMusic && a?.mode == IslandMode.MUSIC
    /** The open music card is a night drive (the pixel scenes look) unless the dot player is on. */
    private fun showsDrive(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.MUSIC && !usesDots(a) && "drive" !in brokenScenes
    private var driveRef: MusicDrive? = null
    private val drive get() = driveRef ?: MusicDrive(resources).also { driveRef = it }
    /** Scenes that failed to draw (a picture that wouldn't decode, say): their cards fall back to the plain look. */
    private val brokenScenes = HashSet<String>()
    private val sceneDim = Paint()
    private val warmed = HashSet<String>()

    /**
     * Decodes a scene's pictures on a worker thread as soon as its activity arrives, so the
     * first frame never waits on decoding a 1024-pixel picture.
     */
    private fun prewarmScene(a: LiveActivity?) {
        val job: (() -> Unit) = when {
            a == null -> return
            showsDrive(a) -> drive::prewarm
            showsHomeScene(a) -> homeScene::prewarm
            showsTimerScene(a) -> timerScene::prewarm
            showsDndScene(a) -> dndScene::prewarm
            showsAuroraScene(a) -> auroraScene::prewarm
            showsWizard(a) -> wizard::prewarm
            else -> return
        }
        val tag = if (showsDrive(a)) "drive" else a.mode.name + a.ringer
        if (!warmed.add(tag)) return
        Thread({ runCatching(job) }, "scene-warm").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /**
     * Which glovebox button a tap means. The whole glovebox row counts, split between the three
     * buttons, so a slightly-off tap still skips instead of opening the app.
     */
    private fun drivePick(x: Float, y: Float): String? {
        driveHits.firstOrNull { it.first.contains(x, y) }?.let { return it.second }
        if (driveHits.isEmpty()) return null
        val top = driveHits.minOf { it.first.top } - dp(10f)
        val left = driveHits.minOf { it.first.left } - dp(16f)
        if (y < top || x < left) return null
        return driveHits.minByOrNull { abs(it.first.centerX() - x) }?.second
    }

    /**
     * The picture scenes, behind both the open card and the small pill. The zoom always comes
     * from the open card's size, so the pill is a window onto the same scene and opening simply
     * reveals more of it. The pill gets a darker veil so its text stays clear.
     */
    private fun sceneKind(a: LiveActivity?): String? = when {
        a == null -> null
        showsDrive(a) -> "drive"
        showsHomeScene(a) -> "home"
        showsTimerScene(a) -> "timer"
        showsDndScene(a) -> "bedroom"
        showsAuroraScene(a) -> "aurora"
        showsWizard(a) -> "wizard"
        else -> null
    }
    private var sceneKindNow: String? = null
    private var sceneNow: LiveActivity? = null
    private var scenePrev: LiveActivity? = null
    private var sceneSwapAt = 0L
    private val sceneSwapping get() = scenePrev != null && SystemClock.uptimeMillis() - sceneSwapAt < SCENE_FADE_MS

    private fun drawScene(canvas: Canvas, a: LiveActivity, bodyAlpha: Int, reveal: Float) {
        val kind = sceneKind(a)
        // A different scene crossfades in over the old one instead of cutting.
        if (kind != sceneKindNow) {
            scenePrev = if (sceneKindNow != null && !reduceMotion) sceneNow else null
            sceneSwapAt = SystemClock.uptimeMillis()
            sceneKindNow = kind
        }
        sceneNow = if (kind != null) a else null
        val prev = scenePrev?.takeIf { sceneSwapping }
        if (prev == null) scenePrev = null
        if (kind == null && prev == null) return
        val open = expandedA.value.coerceIn(0f, 1f)
        val vis = max(open, compactA.value.coerceIn(0f, 1f)) * reveal
        val sa = (bodyAlpha * ((vis - .2f) / .8f).coerceIn(0f, 1f)).toInt()
        if (sa <= 2) return
        val t = if (prev == null) 1f else ((SystemClock.uptimeMillis() - sceneSwapAt) / SCENE_FADE_MS.toFloat()).coerceIn(0f, 1f)
        if (prev != null) safeScene(canvas, prev, (sa * (1f - t)).toInt())
        if (kind != null) safeScene(canvas, a, (sa * t).toInt())
        if (prev != null) kick()
        if (open < 1f) {
            sceneDim.color = Color.BLACK
            sceneDim.alpha = ((1f - open) * 120f * sa / 255f).toInt()
            canvas.drawRect(rect, sceneDim)
        }
        drawCameraWell(canvas, sa)
    }

    /**
     * Draws a scene, and if it ever fails (out of memory decoding a picture, say) switches that
     * scene off for this run and records why, so the card carries on in its plain look instead of
     * the whole island going blank every frame.
     */
    private fun safeScene(canvas: Canvas, a: LiveActivity, sa: Int) {
        val save = canvas.save()
        try { drawSceneOf(canvas, a, sa) } catch (t: Throwable) {
            sceneKind(a)?.let { brokenScenes += it }
            CrashLog.caught(context, "scene ${sceneKind(a)}", t)
            trimScenes()
        } finally { canvas.restoreToCount(save) }
    }

    private fun drawSceneOf(canvas: Canvas, a: LiveActivity, sa: Int) {
        if (sa <= 2) return
        val card = specFor(Presentation.EXPANDED, a)
        val sw = card.w; val sh = card.h
        when {
            showsDrive(a) -> this.drive.draw(canvas, rect, sw, sh, sa, a.isPlaying, reduceMotion, a.title, a.subtitle)
            showsHomeScene(a) -> homeScene.draw(canvas, rect, sw, sh, sa, reduceMotion)
            showsTimerScene(a) -> {
                val f = timerFraction(a)
                timerScene.draw(canvas, rect, sw, sh, sa, if (a.chronometerCountDown) f else 1f - f,
                    a.pausedTimerMs == null && (a.clockMs() ?: 0L) > 0L, reduceMotion)
            }
            showsDndScene(a) -> dndScene.draw(canvas, rect, sw, sh, sa, reduceMotion,
                android.text.format.DateFormat.is24HourFormat(context), dim = a.ringer == RingerState.SILENT)
            showsAuroraScene(a) -> auroraScene.draw(canvas, rect, sw, sh, sa, reduceMotion)
            showsWizard(a) -> wizard.draw(canvas, rect, sw, sh, sa, levelS.value, a.ringer?.let { modeS.value }, a.dndOn, reduceMotion)
        }
    }

    private val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var wellR = -1f

    /**
     * A picture behind the island would show around the camera, so the scenes fade to black in a
     * soft circle there: the lens sits in a little dark well, like the island itself.
     */
    private fun drawCameraWell(canvas: Canvas, alpha: Int) {
        if (!onCamera()) return
        val r = restingDiameter() / 2f
        val outer = r * 2.4f
        if (outer != wellR) {
            wellR = outer
            wellPaint.shader = RadialGradient(0f, 0f, outer, intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, r * 1.2f / outer, 1f), Shader.TileMode.CLAMP)
        }
        wellPaint.alpha = alpha
        canvas.save()
        canvas.translate(cameraCenter(), restingTop() + r)
        canvas.drawCircle(0f, 0f, outer, wellPaint)
        canvas.restore()
    }
    /** The home card is a mountain valley that follows the time of day (the pixel scenes look). */
    private fun showsHomeScene(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.HOME && "home" !in brokenScenes
    private var homeRef: HomeScene? = null
    private val homeScene get() = homeRef ?: HomeScene(resources).also { homeRef = it }
    // The user's pictures for the timer (hourglass desert), Do Not Disturb (sleeping cat) and
    // Bluetooth (aurora forest), in the pixel scenes look.
    private fun showsTimerScene(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.TIMER && isLiveTimer(a) && "timer" !in brokenScenes
    private fun showsDndScene(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.RINGER &&
        (a.ringer == RingerState.DND_ON || a.ringer == RingerState.SILENT) && "bedroom" !in brokenScenes
    private fun showsAuroraScene(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.DEVICE && !a.lost && "aurora" !in brokenScenes
    private fun showsPictureScene(a: LiveActivity?) = showsTimerScene(a) || showsDndScene(a) || showsAuroraScene(a)
    private var timerRef: TimerScene? = null
    private val timerScene get() = timerRef ?: TimerScene(resources).also { timerRef = it }
    private var dndRef: DndScene? = null
    private val dndScene get() = dndRef ?: DndScene(resources).also { dndRef = it }
    private var auroraRef: AuroraScene? = null
    private val auroraScene get() = auroraRef ?: AuroraScene(resources).also { auroraRef = it }
    /** The volume card as the wizard's desk: the tube is the volume, the rune stones the modes. */
    private fun showsWizard(a: LiveActivity?) = features.pixelScenes && a?.mode == IslandMode.VOLUME && "wizard" !in brokenScenes
    private var wizardRef: WizardScene? = null
    private val wizard get() = wizardRef ?: WizardScene(resources).also { wizardRef = it }

    /**
     * Lets go of the scenes' pictures (about 2 MB each) so Android can reclaim them when memory is
     * short; whichever scene shows next decodes its pictures again. The one on screen is kept.
     */
    fun trimScenes() {
        val keep = sceneKind(activity)
        if (keep != "drive") driveRef = null
        if (keep != "home") homeRef = null
        if (keep != "timer") timerRef = null
        if (keep != "bedroom") dndRef = null
        if (keep != "aurora") auroraRef = null
        if (keep != "wizard") wizardRef = null
        warmed.clear()
    }
    private var volumeDragBottom = 0f
    private val driveHits = ArrayList<Pair<RectF, String>>()

    /** Once per frame: feed the cover to both records and move them along. */
    private fun advanceDots(a: LiveActivity) = DrawProfile.span("step") { advanceDotsNow(a) }

    private fun advanceDotsNow(a: LiveActivity) {
        val now = SystemClock.uptimeMillis()
        val song = a.key + "|" + a.title + "|" + a.subtitle
        val changed = dotSong != null && dotSong != song
        dotSong = song
        compactDots.prepare(a.artwork, dotMono, animate = changed)
        cardDots.prepare(a.artwork, dotMono, animate = changed)
        dotField.prepare(a.artwork, animate = changed)
        if (changed && !reduceMotion) { cardDots.ripple(1.3f); compactDots.ripple(1.3f) }
        if (now == dotsAt) return
        val dt = if (dotsAt == 0L) 1f / 60f else ((now - dotsAt) / 1000f).coerceIn(0f, 0.1f)
        dotsAt = now
        val spectrum = dotSpectrum
        compactDots.step(dt, a.isPlaying, spectrum, reduceMotion)
        cardDots.step(dt, a.isPlaying, spectrum, reduceMotion)
        dotField.step(dt)
    }

    /** The open music card's album art, which opens the dot player. */
    private val musicArtHit = RectF()
    private val musicOutputHit = RectF()
    private val recordingDot = RectF()

    /** An activity was put away (swiped up); the resting pill can be swiped down to bring it back. */
    var hasTucked = false
        set(value) { field = value; invalidate() }
    private val bubbleLevelS = Spring(0f, 300f, 1f, 0.0015f)
    private val musicBarS = Spring(0f, 420f, 1f, 0.0008f)
    // A brief thickening of the volume bar on each key press.
    private val barPulse = Spring(0f, 260f, 0.85f, 0.004f)
    // Waveform energy: eases to still dots on pause instead of snapping.
    private val waveS = Spring(0f, 160f, 1f, 0.003f)
    private val burnInTick = Runnable { invalidate() }
    private val outlineTick = Runnable { invalidate() }
    private var cameraScanStartedAt = 0L
    private val cameraScanPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun applyFeatures(next: IslandFeatureSet) {
        features = next.safe()
        applyLook()
        restoreShapeSprings()
        dotMono = DotPrefs.mono(context)
        if (!features.burnInCare) removeCallbacks(burnInTick)
        show(activity, presentation)
        invalidate()
    }

    /** Lock screen: grey content until the phone is unlocked. */
    fun setLockDim(dim: Boolean) {
        if (lockDim == dim) return
        lockDim = dim
        invalidate()
    }

    /** Separate haptics per gesture, silenced in Do Not Disturb when the user asks for that. */
    private fun haptic(gesture: HapticGesture, constant: Int) {
        if (!features.haptic(gesture)) return
        if (features.quietHapticsInDnd && IslandFeatures.dndActive(context)) return
        performHapticFeedback(constant)
    }

    private fun compactHeight() = dp(features.compactHeightDp)
    private fun bubbleDiameter() = if (apple) dp(36.67f) else compactHeight()

    private fun setDropTarget(target: Float) {
        if (target > 0f && dropS.target <= 0f) dropImpactArmed = !reduceMotion
        if (target <= 0f) {
            dropImpactArmed = false
            dropImpact.snap(0f)
            dropImpact.target = 0f
        }
        dropS.target = target
    }

    fun setSecondary(next: LiveActivity?) {
        secondaryAccent = next?.let { IslandCustomization.customAccent(context, it.packageName) ?: it.accent }
        next?.progress?.let { if (next.key != secondary?.key) bubbleLevelS.snap(it) else bubbleLevelS.target = it }
        val fresh = next != null && secondary == null && dropS.value < 0.01f
        if (next != null) departingSecondary = next
        secondary = next
        if (fresh) bubbleCenterS.snap(compactCluster().bubbleCenter)
        setDropTarget(if (next != null && presentation == Presentation.COMPACT) 1f else 0f)
        secondaryA.target = if (next != null && presentation == Presentation.COMPACT) 1f else 0f
        refreshContentDescription()
        settled = false
        kick()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var baseTop = dp(8f)
    private var fit = IslandFit()
    private var cameraX: Float? = null
    private var cameraTop: Float? = null
    private var cutoutCenterY: Float? = null
    private var cutoutDiameter: Float? = null

    private fun restingDiameter() = (cutoutDiameter ?: dp(14f)) / fit.scale
    private fun restingTop() = (cutoutCenterY?.let { it + dp(fit.offsetY) } ?: (baseTop * fit.scale + dp(18f))) / fit.scale - restingDiameter() / 2
    private fun targetTop(p: Presentation) = if (p == Presentation.IDLE && !features.idlePill) restingTop() else baseTop


    fun applyFit(next: IslandFit) {
        fit = next.safe()
        updateAnchor()
        show(activity, presentation)
        invalidate()
    }

    // Wallpaper theme: accents (timer ring, waves, progress, supporting buttons) take the
    // wallpaper's colours when enabled, and the pill body itself becomes a very dark
    // version of the wallpaper's main colour instead of plain black.
    private var accent = NothingStyle.red
    private var accentSoft = NothingStyle.muted
    private var waveColor = NothingStyle.foreground
    private var baseColor = NothingStyle.background
    private var wallpaperAccents = false
    private val timerColor: Int get() = userAccent ?: if (wallpaperAccents) accent else Color.rgb(255, 159, 10)

    fun applyTheme(theme: IslandTheme) {
        val t = theme.safe()
        wallpaperAccents = t.enabled
        accent = if (t.enabled) t.accent else NothingStyle.red
        accentSoft = if (t.enabled) t.secondary else NothingStyle.muted
        waveColor = if (t.enabled) t.accent else NothingStyle.foreground
        baseColor = Color.BLACK
        invalidate()
    }

    private val wallpaperSkin = WallpaperSkinRenderer()
    private val liveScreenSkin = WallpaperSkinRenderer().apply {
        style = WallpaperStyle(enabled = true, glass = true, x = .5f, y = 0f, strength = .65f)
    }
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
    private val liquidGlass = WallpaperLiquidGlass(context)
    var nativeGlassEnabled = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    // Fixed area the wallpaper is laid out in, so it stays still while the island morphs over it.
    private val wallpaperStage = RectF()

    fun applyWallpaper(style: WallpaperStyle, image: Bitmap?) {
        wallpaperSkin.style = style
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

    // Idle status bar data (time, network, battery). Redrawn only when it actually changes.
    private var status = StatusInfo()
    private val statusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = NothingStyle.mono; textSize = v(15f); fontFeatureSettings = "tnum"
    }
    private val statusVeilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val statusVeilImagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val statusVeilMatrix = Matrix()
    private var veilWallpaper: Bitmap? = null
    private var veilLoading = false
    // A light wallpaper needs dark glyphs on the band, the way iOS flips its status bar. Over an
    // app there is no wallpaper behind the band, so it is black and the glyphs stay light.
    private var veilLight = false
    private val bandIsLight: Boolean get() = veilLight && overHome && veilWallpaper != null
    private val statusFg: Int get() = if (bandIsLight) Color.BLACK else cFg
    private val statusMuted: Int get() = if (bandIsLight) Color.argb(150, 0, 0, 0) else cMuted
    private val statusOff: Int get() = if (bandIsLight) Color.argb(64, 0, 0, 0) else NothingStyle.line
    private fun v(x: Float) = x * resources.displayMetrics.density

    fun applyStatus(next: StatusInfo) {
        if (next == status) return
        status = next
        if (presentation == Presentation.IDLE || idleA.value > 0.01f) invalidate()
    }

    /** Hide (fullscreen media) or bring back the island with a shrink-and-fade. */
    var isConcealed = false
        private set

    fun setConcealed(hidden: Boolean) {
        if (hidden == isConcealed) return
        isConcealed = hidden
        if (hidden) abortTouch()
        concealS.target = if (hidden) 0f else 1f
        settled = false
        kick()
    }

    /** False until the band has been shown once, so a new window does not fly it in. */
    private var bandSettled = false
    private var sawStatusBar = false
    private var lastFullscreen: Boolean? = null
    private fun reportFullscreen(full: Boolean) {
        if (lastFullscreen == full) return
        lastFullscreen = full
        callbacks?.onFullscreenChanged(full)
    }

    private fun updateAnchor() {
        val physicalTop = if (anchorToCutout && fit.alignCamera) cameraTop ?: dp(8f) else dp(8f)
        val below = anchorToCutout && IslandPlacementPolicy.belowStatusBar(fit.placement,
            accessibilityHost, unsafeCutout, resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
        val statusBottom = max(0f, statusBarHeight - windowOriginY)
        baseTop = IslandPlacementPolicy.top(physicalTop, statusBottom, below, dp(fit.offsetY), dp(6f)) / fit.scale
        if (!isAbsorbing) {
            topS.target = targetTop(presentation)
            centerS.target = specFor(presentation, activity).cx
        }
    }

    // Shape: interpolating springs, tuned to flow like a liquid (see IslandMotion.FLUID_*).
    private val widthS = Spring(dp(104f), IslandMotion.SHAPE_K, IslandMotion.FLUID_WIDTH_DAMPING, 0.5f)
    private val heightS = Spring(dp(32f), IslandMotion.SHAPE_K, IslandMotion.FLUID_HEIGHT_DAMPING, 0.5f)
    private val radiusS = Spring(dp(16f), IslandMotion.SHAPE_K, IslandMotion.FLUID_RADIUS_DAMPING, 0.5f)
    private val topS = Spring(baseTop, IslandMotion.SHAPE_K, 0.86f, 0.5f)
    private val centerS = Spring(resources.displayMetrics.widthPixels / 2f / fit.scale, IslandMotion.SHAPE_K, IslandMotion.FLUID_CENTER_DAMPING, 0.5f)
    // Content and gesture feedback
    private val expandedA = Spring(0f, IslandMotion.CONTENT_IN_K, 0.92f, 0.004f)
    private val compactA = Spring(0f, IslandMotion.CONTENT_IN_K, 0.92f, 0.004f)
    // Stiffer press so the squish lands on the finger's first frame.
    private val pressS = Spring(1f, 760f, 0.76f, 0.0008f)
    private val stretchS = Spring(0f, 360f, 0.78f, 0.5f)
    private val absorbS = Spring(0f, 78f, 0.94f, 0.003f)
    // Water-drop extras: a lightly damped jiggle once the shape lands, a tap ripple, and a
    // tilt-following glint. All are springs so any gesture can interrupt them.
    private val wobbleS = Spring(0f, IslandMotion.WATER_WOBBLE_K, IslandMotion.WATER_WOBBLE_DAMPING, 0.0006f)
    private val rippleS = Spring(1f, 70f, 1f, 0.003f)
    private val tiltS = Spring(0f, 60f, 0.9f, 0.004f)
    private var rippleX = 0f
    private var rippleY = 0f
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }
    private val glintMatrix = Matrix()
    private val glintShader = RadialGradient(0f, 0f, 1f, intArrayOf(0x55FFFFFF, 0x14FFFFFF, 0x00FFFFFF),
        floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
    private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = glintShader }
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as? android.hardware.SensorManager
    private var tiltRegistered = false
    private val tiltListener = object : android.hardware.SensorEventListener {
        override fun onSensorChanged(e: android.hardware.SensorEvent) {
            if (activity == null || reduceMotion || !isShown || isConcealed) return
            val t = (-e.values[0] / 9.81f).coerceIn(-1f, 1f)
            if (abs(t - tiltS.target) > 0.08f) { tiltS.target = t; settled = false; kick() }
        }
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
    }
    private val appMorph = AppMorphGeometry()
    private var morphCard: Bitmap? = null
    /** Fly-in from an app: start time (uptime ms), 0 when not flying. Time-driven, so it is exact. */
    private var morphStart = 0L
    private var morphQueuedAt = 0L
    /** The flight's screen, fixed when it starts so a window resize mid-flight can't jolt it. */
    private var morphScreenW = 0f
    /** The app's icon on the home screen, in island coordinates; where the flight lifts off. */
    private var morphOrigin: IconSpot? = null
    private var morphSceneH = 0f
    private var morphSpec: Spec? = null
    /** Where the card's art sits, as a fraction of its height; the crop keeps it in view. */
    private var morphFocusY = .42f
    private val morphSrc = Rect()
    private var softMorphCard: Bitmap? = null
    private val morphPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    // Wake/unlock intro: 0 = hidden dot, 1 = fully present
    private val introS = Spring(1f, 160f, 0.7f, 0.002f)
    // Status-bar content of the idle pill
    private val idleA = Spring(0f, IslandMotion.CONTENT_IN_K, 0.92f, 0.004f)
    // The strip's own clock, network and battery. They stay on the band while the island rests
    // or sits compact, and slide away as a card opens, leaving it clear. The time leads and the
    // cluster follows a hair behind, so the two fly out together instead of as one block.
    private val statusA = Spring(0f, IslandMotion.CONTENT_IN_K, 0.92f, 0.004f)
    private val statusIconsA = Spring(0f, IslandMotion.CONTENT_IN_K, 0.92f, 0.004f)
    // 1 = shown, 0 = tucked away (fullscreen media)
    private val concealS = Spring(1f, 230f, 0.9f, 0.003f)
    // Sheen that sweeps across the pill once the intro lands
    private var sheenStart = 0L
    // While the intro's first stage (dot -> circle) runs, show() must not widen the shape yet.
    private var introHoldUntil = 0L
    private val introWiden = Runnable { widenIntro() }
    private val shapeSprings = listOf(widthS, heightS, radiusS, topS, centerS)
    private val springs = listOf(widthS, heightS, radiusS, topS, centerS, expandedA, compactA, pressS, stretchS, absorbS, introS, idleA, statusA, statusIconsA, concealS, secondaryA, timerFeedback, bubblePress, presenceS, bubbleCenterS, dropS, dropImpact, levelS, torchS, sliderStretchS, bubbleLevelS, musicBarS, barPulse, waveS, modeS, artA, artMix, fieldA, wobbleS, rippleS, tiltS)

    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return Color.rgb(ch(Color.red(a), Color.red(b)), ch(Color.green(a), Color.green(b)), ch(Color.blue(a), Color.blue(b)))
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val medium = NothingStyle.mono
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = dp(16f) }
    private val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(14f) }
    private val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = dp(11.5f) }
    // Dedicated paint for the compact cricket score so we never mutate shared paints.
    private val compactScorePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD; textSize = dp(13f); fontFeatureSettings = "tnum" }
    private val bigPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = dp(26f) }
    // Scoreboard runs: tabular figures, so a ticking score never shifts its neighbours.
    private val scorePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = dp(24f); fontFeatureSettings = "tnum" }
    private val letterPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
    }
    // Timer digits: tabular figures so the numbers don't wobble as they tick.
    private val secondaryTimerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; fontFeatureSettings = "tnum" }
    private val digitPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; fontFeatureSettings = "tnum" }
    init { applyLook() }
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
    private val arrowHead = Path()
    private val matrix = Matrix()
    private val shaders = WeakHashMap<Bitmap, BitmapShader>()
    private val phoneIcon = context.getDrawable(android.R.drawable.ic_menu_call)?.mutate()

    // Hit-test geometry captured while drawing
    private var barLeft = 0f
    private var barRight = 0f
    private var barY = -1000f
    private val actionHits = ArrayList<Pair<RectF, IslandAction>>()
    private val replyHit = RectF()
    private var volumeLeft = 0f
    private var volumeRight = 0f
    private var volumeDragging = false

    // Touch state
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var tracking = false
    private var dragging = false
    private var longFired = false
    private var seeking = false
    private var seekFraction = 0f
    private var downX = 0f
    private var downY = 0f
    private var downAt = 0L
    private val longPress = Runnable {
        if (tracking && !dragging && presentation == Presentation.COMPACT) {
            longFired = true
            haptic(HapticGesture.HOLD, HapticFeedbackConstants.LONG_PRESS)
            pressS.target = 1f
            bubblePress.target = 1f
            if (touchingSecondary) secondary?.let { callbacks?.onSecondaryExpand(it) }
            else callbacks?.onExpandRequest()
            kick()
        }
    }

    // Cached glow shader (rebuilding a RadialGradient every frame churns the GC)
    private var glowShader: RadialGradient? = null
    private var glowColor = 0
    private var glowRadius = 0f

    // Frame loop
    private var running = false
    private var delayedFrame = false
    private var lastFrame = 0L
    private var settled = true
    private var reduceMotion = false

    init {
        isClickable = true
        isFocusable = false
        refreshContentDescription()
        // Pre-Android 11 fallback: legacy flag still reports when the foreground app hides the status bar.
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 30) setOnSystemUiVisibilityChangeListener { flags ->
            if (anchorToCutout) reportFullscreen(flags and View.SYSTEM_UI_FLAG_FULLSCREEN != 0)
        }
    }

    // ---------------------------------------------------------------- public API

    fun show(next: LiveActivity?, nextPresentation: Presentation, absorb: Boolean = false) {
        reduceMotion = android.provider.Settings.Global.getFloat(context.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val p = if (next == null) Presentation.IDLE else nextPresentation
        prewarmScene(next)
        // Nothing showing: the next scene appears fresh rather than fading from an old one.
        if (next == null) { sceneKindNow = null; sceneNow = null; scenePrev = null }
        val old = activity
        if (next?.glyph == Glyph.CAMERA && next.key != old?.key) cameraScanStartedAt = SystemClock.uptimeMillis()
        detectCricketEvent(old, next)?.let { event ->
            cricketEvent = event
            cricketEventAt = SystemClock.uptimeMillis()
        }
        if (old != null && next != null && old.key == next.key && next.mode == IslandMode.TIMER &&
            ((old.pausedTimerMs == null) != (next.pausedTimerMs == null) ||
                (old.clockMs() ?: 0L) > 0L && next.clockMs() == 0L)) {
            timerFeedback.snap(1f); timerFeedback.target = 0f
        }
        val playing = next?.mode == IslandMode.MUSIC && next.isPlaying
        if (next?.key != old?.key) waveS.snap(if (playing) 1f else 0f) else waveS.target = if (playing) 1f else 0f
        if (next == null && activity != null) departingActivity = activity
        if (next != null) departingActivity = null
        if (next?.mode == IslandMode.RINGER && (old?.mode != IslandMode.RINGER || old.ringer != next.ringer)) {
            ringerAnimAt = SystemClock.uptimeMillis()
            eventOutlineUntil = ringerAnimAt + OUTLINE_EVENT_MS
            removeCallbacks(outlineTick); postDelayed(outlineTick, OUTLINE_EVENT_MS + 32L)
        }
        if (next != null && next.key != old?.key) {
            eventOutlineUntil = SystemClock.uptimeMillis() + OUTLINE_EVENT_MS
            removeCallbacks(outlineTick); postDelayed(outlineTick, OUTLINE_EVENT_MS + 32L)
            next.progress?.let { levelS.snap(it) }
            if (next.mode == IslandMode.TORCH) torchS.snap(next.progress ?: 1f)
            ringerIndex(next.ringer)?.let { modeS.snap(it) }
        }
        next?.progress?.let { level ->
            if (!volumeDragging) levelS.target = level
            if (next.mode == IslandMode.VOLUME && old?.key == next.key && old.progress != level && !reduceMotion) {
                barPulse.snap(1f); barPulse.target = 0f
            }
        }
        activity = next
        if (cricketEventActive() && next?.mode == IslandMode.LIVE && next.scoreboard != null) kick()
        userAccent = next?.let { IslandCustomization.customAccent(context, it.packageName) }
        mediaActions = next?.let { activity -> IslandCustomization.mediaSelection(context, activity.packageName)
            ?: setOf(IslandBus.MEDIA_PREVIOUS, IslandBus.MEDIA_TOGGLE, IslandBus.MEDIA_NEXT, IslandBus.MEDIA_SEEK) }
            ?: setOf(IslandBus.MEDIA_PREVIOUS, IslandBus.MEDIA_TOGGLE, IslandBus.MEDIA_NEXT, IslandBus.MEDIA_SEEK)
        // Appearing out of nothing (no resting pill on screen): grow out of the camera instead of
        // fading in a shape left over from whatever was shown last.
        if (next?.mode == IslandMode.TORCH && !torchDragging) torchLive = null
        val fromNothing = next != null && presenceS.value < 0.05f
        presenceS.target = if (next != null || features.idlePill) 1f else 0f
        updateArtBackdrop(next)
        presentation = p
        // Our status icons belong to the band, which the open card takes over. Both fly on
        // springs, so a tap mid-flight catches them instead of restarting a tween.
        val bandIn = p != Presentation.EXPANDED && features.idlePill
        statusA.target = if (bandIn) 1f else 0f
        statusA.stiffness = if (bandIn) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
        statusIconsA.target = statusA.target
        statusIconsA.stiffness = if (bandIn) IslandMotion.CONTENT_IN_K * 0.8f else IslandMotion.CONTENT_OUT_K * 0.86f
        // A freshly hosted window opens with the band already in place; only a card opening or
        // closing after that flies it out and back.
        if (bandIn && !bandSettled) { statusA.snap(1f); statusIconsA.snap(1f) }
        secondaryA.target = if (secondary != null && p == Presentation.COMPACT) 1f else 0f
        setDropTarget(secondaryA.target)
        val cluster = compactCluster()
        if (secondary != null && p == Presentation.COMPACT) bubbleCenterS.target = cluster.bubbleCenter
        refreshContentDescription()
        // Mid-intro: the widen stage picks up the latest state itself.
        if (!absorb && SystemClock.uptimeMillis() < introHoldUntil) return
        if (introS.value < 0.001f && introS.target == 0f) {
            // Nothing to grow out of. A settled island still has to settle whatever this call
            // just retargeted (the band's clock and icons, for one), so start the loop again.
            if (springs.any { !it.isAtRest }) { settled = false; kick() }
            return
        }
        if (introHoldUntil == 0L && !sheenActive() && !isAbsorbing) restoreShapeSprings()
        presenceS.stiffness = 240f
        val spec = specFor(p, next)
        next?.let { activity ->
            val speed = IslandCustomization.motionSpeed(context, activity.packageName)
            shapeSprings.forEach { it.stiffness = IslandMotion.SHAPE_K / (speed * speed) }
            leadAxes(spec, speed)
        }

        if (isAbsorbing && (next?.key != old?.key || p != Presentation.COMPACT)) {
            clearAppMorph()
        }
        if (absorb && next != null && !reduceMotion && features.appMorph) {
            // Back from the app it belongs to: the app flies up into the island.
            playAppMorph(spec, p, next)
            return
        }
        if ((absorb || fromNothing) && next != null && !reduceMotion) {
            // Back from an app, or something new with nothing on screen: the island grows out of
            // the camera as one smooth motion, a dot that pops round and stretches into the pill
            // with its content fading in once there's room. No stand-in shape, no swap midway.
            playReturn(spec, p)
            return
        }
        if (next == null && !features.idlePill && !reduceMotion && old != null) {
            // Leaving: shrink back into the camera while fading, the reverse of appearing.
            val d = dp(12f)
            widthS.target = d; heightS.target = d; radiusS.target = d / 2f
            centerS.target = cameraCenter(); topS.target = baseTop + dp(8f)
            absorbS.target = 0f
            setContentTargets(p)
            softExit(old, next)
            settled = false
            kick()
            return
        }
        widthS.target = spec.w
        heightS.target = spec.h
        radiusS.target = spec.r
        centerS.target = spec.cx
        topS.target = targetTop(p)
        absorbS.target = 0f
        setContentTargets(p)
        softExit(old, next)
        settled = false
        kick()
    }

    /**
     * The volume, ringer and device islands slide away at the same unhurried pace they arrive
     * with, instead of snapping shut: content fades at the entrance speed and the shape settles
     * on softer springs.
     */
    private fun softExit(old: LiveActivity?, next: LiveActivity?) {
        if (old == null || next?.key == old.key || reduceMotion) return
        if (old.mode != IslandMode.VOLUME && old.mode != IslandMode.RINGER && old.mode != IslandMode.DEVICE) return
        expandedA.stiffness = IslandMotion.CONTENT_IN_K
        shapeSprings.forEach { it.stiffness = IslandMotion.SHAPE_K * 0.55f }
        presenceS.stiffness = 110f
    }

    /**
     * Where the app's icon is on screen (from the launcher, via accessibility), or null when it
     * isn't on the home screen. Set before showing with absorb; used by the next flight only.
     */
    fun setMorphOrigin(screen: android.graphics.Rect?) {
        if (screen == null || screen.isEmpty) { morphOrigin = null; return }
        val at = IntArray(2).also { getLocationOnScreen(it) }
        morphOrigin = IconSpot((screen.exactCenterX() - at[0]) / fit.scale, (screen.exactCenterY() - at[1]) / fit.scale,
            screen.width() / fit.scale, screen.height() / fit.scale)
    }

    fun cancelAppMorph() {
        if (!isAbsorbing) return
        clearAppMorph()
        restoreFlightBubble()
        settled = false; kick(); invalidate()
    }

    private fun clearAppMorph() {
        absorbS.snap(0f)
        morphCard = null; softMorphCard = null; morphStart = 0L; morphQueuedAt = 0L
        morphSpec = null; morphOrigin = null
    }

    private fun restoreFlightBubble() {
        secondaryA.target = if (secondary != null && presentation == Presentation.COMPACT) 1f else 0f
        setDropTarget(secondaryA.target)
        if (secondaryA.target > 0f) bubbleCenterS.target = compactCluster().bubbleCenter
    }

    /** Content fades in slowly once the shape has room, and fades out fast so it never squashes. */
    private fun setContentTargets(p: Presentation) {
        expandedA.target = if (p == Presentation.EXPANDED) 1f else 0f
        expandedA.stiffness = if (p == Presentation.EXPANDED) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
        compactA.target = if (p == Presentation.COMPACT) 1f else 0f
        compactA.stiffness = if (p == Presentation.COMPACT) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
        idleA.target = 0f
        idleA.stiffness = if (p == Presentation.IDLE) IslandMotion.CONTENT_IN_K else IslandMotion.CONTENT_OUT_K
    }

    /** Screen went off: collapse into an invisible dot so the next wake can grow out of it. */
    fun hideForIntro() {
        // The window's GPU resources may be dropped while the screen is off; re-record on wake.
        liquidGlass.invalidateContent()
        Choreographer.getInstance().removeFrameCallback(this)
        running = false; delayedFrame = false; lastFrame = 0L
        abortTouch()
        pressS.snap(1f); stretchS.snap(0f); absorbS.snap(0f)
        bubblePress.snap(1f); sliderStretchS.snap(0f); wobbleS.snap(0f); rippleS.snap(1f)
        clearAppMorph()
        removeCallbacks(introWiden)
        introHoldUntil = 0L
        introS.snap(0f)
        presenceS.snap(0f)
        secondaryA.snap(0f)
        dropS.snap(0f); dropImpact.snap(0f); dropImpact.target = 0f; dropImpactArmed = false
        widthS.snap(dp(10f)); heightS.snap(dp(10f)); radiusS.snap(dp(5f))
        centerS.snap(cameraCenter())
        topS.snap(baseTop + dp(12f))
        compactA.snap(0f); expandedA.snap(0f); idleA.snap(0f)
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
        if (isAbsorbing) return
        if (activity == null) {
            hideForIntro()
            introS.snap(1f)
            val resting = specFor(Presentation.IDLE, null)
            widthS.snap(resting.w); heightS.snap(resting.h); radiusS.snap(resting.r)
            centerS.snap(cameraCenter()); topS.snap(targetTop(Presentation.IDLE))
            if (features.idlePill) presenceS.snap(1f)
            callbacks?.onSettled()
            return
        }
        hideForIntro()
        presenceS.target = 1f
        val spec = specFor(presentation, activity)
        val d = min(spec.h, dp(34f))
        shapeSprings.forEach { it.stiffness = 260f; it.dampingRatio = 0.55f }
        widthS.target = d; heightS.target = d; radiusS.target = d / 2f
        centerS.target = cameraCenter()
        topS.target = baseTop
        introS.target = 1f
        introHoldUntil = SystemClock.uptimeMillis() + INTRO_HOLD_MS
        postDelayed(introWiden, INTRO_HOLD_MS)
        settled = false
        kick()
    }

    private fun landscape() = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    private fun seeThrough() = features.landscapeSeeThrough && landscape()

    /** True when the island sits on a real camera hole we know the position of. */
    private fun onCamera() = anchorToCutout && fit.alignCamera && cameraX != null && !landscape()

    private val fadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var fadeShader: RadialGradient? = null
    private var fadeShaderR = 0f

    /**
     * Content, cover art and dots darken smoothly into black around the camera hole, so nothing
     * ever sits half-hidden behind it and the hole reads as part of the island.
     */
    private fun drawCameraFade(canvas: Canvas, bodyAlpha: Int) {
        if (!features.cameraFade || !onCamera() || bodyAlpha < 4) return
        val r = restingDiameter() / 2f
        val cx = cameraCenter()
        val cy = restingTop() + r
        // Just past the hole's edge: content now keeps clear of it, so the fade only softens the
        // rim instead of darkening the room beside the camera (it used to reach 2.6 radii).
        val outer = r + cameraGap() + dp(6f)
        if (!(outer > 1f)) return
        if (cx + outer < rect.left || cx - outer > rect.right || cy + outer < rect.top || cy - outer > rect.bottom) return
        var shader = fadeShader
        if (shader == null || fadeShaderR != outer) {
            shader = RadialGradient(0f, 0f, outer,
                intArrayOf(Color.BLACK, Color.BLACK, Color.argb(150, 0, 0, 0), Color.TRANSPARENT),
                floatArrayOf(0f, r / outer, (r + cameraGap()) / outer, 1f), Shader.TileMode.CLAMP)
            fadeShader = shader; fadeShaderR = outer
        }
        matrix.reset(); matrix.setTranslate(cx, cy); shader.setLocalMatrix(matrix)
        fadePaint.shader = shader
        fadePaint.alpha = bodyAlpha
        canvas.drawCircle(cx, cy, outer, fadePaint)
        fadePaint.shader = null
    }

    /** Space kept clear around the camera hole, beyond its edge. */
    private fun cameraGap() = dp(4f)

    /**
     * Half the width to keep clear of the camera for a line of content spanning [top]..[bottom],
     * or 0 when the line passes above or below the hole. Uses the hole's round shape, so a line
     * that only grazes its edge loses only a little room.
     */
    private fun cameraHalfWidth(top: Float, bottom: Float): Float {
        if (!onCamera() || seeThrough()) return 0f
        val r = restingDiameter() / 2f
        val cy = restingTop() + r
        val reach = r + cameraGap()
        val d = when { cy < top -> top - cy; cy > bottom -> cy - bottom; else -> 0f }
        return if (d >= reach) 0f else sqrt(reach * reach - d * d)
    }

    /** Below the camera hole (and its gap), or null when the island isn't on a camera. */
    private fun belowCamera(): Float? = if (!onCamera() || seeThrough()) null
        else restingTop() + restingDiameter() + cameraGap()

    /** While true, every line of text keeps clear of the camera hole (set while content draws). */
    private var guardCamera = false

    /**
     * Medium pills (a device connecting, a system event, the flashlight) put their two lines of
     * text below the camera, so they grow a little taller on a phone with a camera hole.
     */
    private fun mediumRowHeight(): Float {
        val below = belowCamera() ?: return dp(MEDIUM_HEIGHT_DP)
        return max(dp(MEDIUM_HEIGHT_DP), below - baseTop + dp(MEDIUM_TEXT_BLOCK_DP))
    }

    /** Baselines for a medium pill's title and detail: below the camera when there is one. */
    private fun mediumBaselines(rowTop: Float, rowH: Float): Pair<Float, Float> {
        val below = belowCamera()
        if (below == null) { val cy = rowTop + rowH / 2f; return (cy - dp(2f)) to (cy + dp(16f)) }
        val top = max(rowTop + dp(8f), below - (baseTop - rowTop))
        return (top + dp(15f)) to (top + dp(33f))
    }

    /** How far right content left of the camera may reach, and where content right of it may start. */
    private fun cameraKeepOut(): Pair<Float, Float>? {
        if (!onCamera()) return null
        val r = restingDiameter() / 2f + dp(5f)
        val cx = cameraCenter()
        return (cx - r) to (cx + r)
    }

    private val body = Path()
    private val corner = RectF()

    /**
     * The island's outline: a rounded rectangle whose top and bottom edges bow by [bendY] and
     * whose sides bow by [bendX] (positive = outward). Plain rounded rect when both are tiny.
     */
    private fun buildBody(path: Path, box: RectF, radius: Float, bendY: Float, bendX: Float, sag: Float = 0f) {
        path.reset()
        if (!(box.width() > 0f && box.height() > 0f)) return
        val rad = min(radius, min(box.width(), box.height()) / 2f).coerceAtLeast(0f)
        if (abs(bendY) < 0.3f && abs(bendX) < 0.3f && sag < 0.3f) { path.addRoundRect(box, rad, rad, Path.Direction.CW); return }
        val l = box.left; val t = box.top; val rr = box.right; val b = box.bottom
        val cx = box.centerX(); val cy = box.centerY()
        val d = rad * 2f
        // A quadratic's control point sits twice as far out as the curve's peak.
        val by = bendY.coerceIn(-box.height() * 0.2f, box.height() * 0.2f) * 2f
        val bx = bendX.coerceIn(-box.width() * 0.1f, box.width() * 0.1f) * 2f
        path.moveTo(l + rad, t)
        path.quadTo(cx, t - by, rr - rad, t)
        corner.set(rr - d, t, rr, t + d); path.arcTo(corner, -90f, 90f, false)
        path.quadTo(rr + bx, cy, rr, b - rad)
        corner.set(rr - d, b - d, rr, b); path.arcTo(corner, 0f, 90f, false)
        // A pulled drop sags into a tear: the bottom bulges more than the top.
        path.quadTo(cx, b + by + sag * 2f, l + rad, b)
        corner.set(l, b - d, l + d, b); path.arcTo(corner, 90f, 90f, false)
        path.quadTo(l - bx, cy, l, t + rad)
        corner.set(l, t, l + d, t + d); path.arcTo(corner, 180f, 90f, false)
        path.close()
    }

    /** Tilt-following glint on the dome plus the expanding ring from a tap, both inside the clip. */
    private fun drawWaterSurface(canvas: Canvas, alpha: Int) {
        if (alpha <= 0 || rect.isEmpty) return
        val gx = rect.centerX() + tiltS.value * rect.width() * 0.38f
        val gy = rect.top + rect.height() * 0.22f
        glintMatrix.setScale(rect.height() * 0.9f, rect.height() * 0.45f); glintMatrix.postTranslate(gx, gy)
        glintShader.setLocalMatrix(glintMatrix)
        glintPaint.alpha = alpha
        canvas.drawRect(rect, glintPaint)
        val v = rippleS.value
        if (v < 0.995f) {
            ripplePaint.strokeWidth = dp(1.6f) * (1f - v) + dp(0.4f)
            ripplePaint.alpha = (alpha * 0.4f * (1f - v)).toInt()
            canvas.drawCircle(rippleX, rippleY, max(rect.width(), rect.height()) * 0.8f * v, ripplePaint)
        }
    }

    /** 0 while the shape is under ~70% of where it's heading, easing to 1 by ~92%. */
    private fun roomFor(now: Float, target: Float): Float {
        if (target <= 1f) return 1f
        val k = ((now / target - 0.7f) / 0.22f).coerceIn(0f, 1f)
        return k * k * (3f - 2f * k)
    }

    /**
     * The app flies into the island: a card wearing the app's face (its album art, or its icon on
     * its colour) starts where Android's close animation leaves the app, shrinks into a pill on
     * one curve, merges with the resting pill and lands as the compact island.
     */
    private fun playAppMorph(spec: Spec, p: Presentation, next: LiveActivity) {
        removeCallbacks(introWiden)
        introHoldUntil = 0L
        alpha = 1f
        concealS.snap(1f); introS.snap(1f); presenceS.snap(1f)
        expandedA.snap(0f); idleA.snap(0f)
        compactA.snap(if (p == Presentation.COMPACT) 1f else 0f)
        secondaryA.snap(0f); dropS.snap(0f)
        // The shape springs wait at the landing spot; the flight draws over them.
        widthS.snap(spec.w); heightS.snap(spec.h); radiusS.snap(spec.r)
        centerS.snap(spec.cx); topS.snap(targetTop(p))
        setContentTargets(p)
        val screenW = width / fit.scale
        val sceneH = (if (anchorToCutout) resources.displayMetrics.heightPixels else height).toFloat() / fit.scale
        morphScreenW = screenW; morphSceneH = sceneH
        morphCard = makeMorphCard(next)
        morphSpec = spec
        morphStart = SystemClock.uptimeMillis()
        morphQueuedAt = morphStart
        absorbS.snap(1f)
        settled = false
        kick()
    }

    /** Advances the fly-in; true while it is still in the air. */
    private fun stepAppMorph(): Boolean {
        if (morphStart == 0L) return false
        val now = SystemClock.uptimeMillis()
        // The window grows to full screen for the flight; start the clock once it has, so the
        // first frames are never drawn into the small window and clipped.
        if (anchorToCutout && height < resources.displayMetrics.heightPixels * .8f && now - morphQueuedAt < 150L) {
            morphStart = now; absorbS.snap(1f); return true
        }
        val t = (now - morphStart) / APP_MORPH_MS.toFloat()
        if (t < 1f) { absorbS.snap(1f - t.coerceAtLeast(0f)); return true }
        // Land at the exact flight endpoint; momentum supplies the soft overshoot without
        // snapping the body six percent wider in a single frame.
        morphStart = 0L
        absorbS.snap(0f)
        morphCard = null
        morphOrigin = null
        morphSpec?.let { spec ->
            widthS.snap(spec.w); widthS.fling(spec.w * 0.8f)
            heightS.snap(spec.h); heightS.fling(-spec.h * 0.6f)
        }
        morphSpec = null; morphQueuedAt = 0L
        restoreFlightBubble()
        settled = false
        return true
    }

    /**
     * The card's face: the app's own icon, because that is exactly what Android's close animation
     * just shrank the app into, so the flight starts looking like the thing the eye is following.
     * (A song's cover stands in when the app's icon is missing.)
     */
    private fun makeMorphCard(a: LiveActivity): Bitmap? = runCatching {
        val src = a.appIcon ?: a.artwork ?: return@runCatching null
        val size = 192
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        // Icons with transparent edges sit on the app's colour, like a home-screen icon.
        c.drawColor(ColorUtils.blendARGB(a.accent, Color.BLACK, .35f))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawBitmap(src, null, Rect(0, 0, size, size), paint)
        morphFocusY = .5f
        out
    }.getOrNull()

    private fun playReturn(spec: Spec, p: Presentation) {
        removeCallbacks(introWiden)
        absorbS.snap(0f); morphCard = null; softMorphCard = null; morphStart = 0L
        alpha = 1f
        concealS.snap(1f) // Home is visible; avoid a full-screen alpha layer left over from fullscreen media.
        introS.snap(1f); presenceS.snap(1f)
        compactA.snap(0f); expandedA.snap(0f); idleA.snap(0f)
        secondaryA.snap(0f); dropS.snap(0f); dropImpact.snap(0f); dropImpact.target = 0f; dropImpactArmed = false
        val d = min(spec.h, dp(34f))
        // Start from a small dot in the camera hole, already on screen (never a flash of black).
        widthS.snap(d * 0.45f); heightS.snap(d * 0.45f); radiusS.snap(d * 0.225f)
        centerS.snap(cameraCenter()); topS.snap(baseTop + d * 0.275f)
        shapeSprings.forEach { it.stiffness = 320f; it.dampingRatio = 0.6f }
        widthS.target = d; heightS.target = d; radiusS.target = d / 2f
        topS.target = baseTop
        introHoldUntil = SystemClock.uptimeMillis() + RETURN_HOLD_MS
        postDelayed(introWiden, RETURN_HOLD_MS)
        settled = false
        kick()
    }

    private fun widenIntro() {
        introHoldUntil = 0L
        val spec = specFor(presentation, activity)
        widthS.stiffness = 150f; widthS.dampingRatio = 0.6f
        heightS.stiffness = 170f; heightS.dampingRatio = 0.72f
        radiusS.stiffness = 170f; radiusS.dampingRatio = 0.85f
        centerS.stiffness = IslandMotion.SHAPE_K; centerS.dampingRatio = IslandMotion.CENTER_DAMPING_RATIO
        widthS.target = spec.w; heightS.target = spec.h; radiusS.target = spec.r
        centerS.target = spec.cx
        topS.target = targetTop(presentation)
        setContentTargets(presentation)
        secondaryA.target = if (secondary != null && presentation == Presentation.COMPACT) 1f else 0f
        setDropTarget(secondaryA.target)
        if (secondary != null) bubbleCenterS.target = compactCluster().bubbleCenter
        sheenStart = SystemClock.uptimeMillis() + 300L
        settled = false
        kick()
    }

    /**
     * Width, height and corners move on their own springs. Opening, the width leads so the pill
     * stretches outward before it blooms down; closing, the height leads so it folds up first.
     * In Apple style the springs use Apple's duration-and-bounce numbers.
     */
    private fun leadAxes(spec: Spec, speed: Float) {
        if (reduceMotion) return
        val growing = spec.h > heightS.value + dp(2f)
        val shrinking = spec.h < heightS.value - dp(2f)
        if (!growing && !shrinking) return
        if (features.motion == MotionStyle.APPLE) {
            val d = IslandMotion.APPLE_DURATION * speed
            if (growing) {
                val b = IslandMotion.APPLE_OPEN_BOUNCE
                widthS.tune(d, b); centerS.tune(d, b / 2f); topS.tune(d, b / 2f)
                heightS.tune(d * IslandMotion.AXIS_LAG, b * .8f); radiusS.tune(d * IslandMotion.AXIS_LAG, 0f)
            } else {
                val b = IslandMotion.APPLE_CLOSE_BOUNCE
                heightS.tune(d / IslandMotion.AXIS_LAG, b); radiusS.tune(d / IslandMotion.AXIS_LAG, 0f); topS.tune(d, 0f)
                widthS.tune(d, b); centerS.tune(d, 0f)
            }
        } else {
            val lag = 1f / (IslandMotion.AXIS_LAG * IslandMotion.AXIS_LAG)
            if (growing) { heightS.stiffness *= lag; radiusS.stiffness *= lag }
            else { widthS.stiffness *= lag; centerS.stiffness *= lag }
        }
    }

    private fun restoreShapeSprings() {
        shapeSprings.forEach { it.stiffness = IslandMotion.SHAPE_K }
        // Liquid flows just past its mark; bouncy wobbles like jelly; smooth never overshoots.
        val (wd, hd, rd, cd) = when (features.motion) {
            // Apple's island: one soft overshoot when it opens, settling quickly, no wobble.
            MotionStyle.APPLE -> listOf(0.8f, 0.84f, 0.9f, 0.9f)
            MotionStyle.LIQUID -> listOf(IslandMotion.FLUID_WIDTH_DAMPING, IslandMotion.FLUID_HEIGHT_DAMPING,
                IslandMotion.FLUID_RADIUS_DAMPING, IslandMotion.FLUID_CENTER_DAMPING)
            MotionStyle.BOUNCY -> listOf(0.55f, 0.6f, 0.7f, 0.72f)
            MotionStyle.SMOOTH -> listOf(1f, 1f, 1f, 1f)
        }
        widthS.dampingRatio = wd
        heightS.dampingRatio = hd
        radiusS.dampingRatio = rd
        centerS.dampingRatio = cd
        topS.dampingRatio = 0.86f
    }

    /** How much the shape squashes and its edges flow with its speed, per motion style. */
    private fun squash() = when (features.motion) { MotionStyle.APPLE -> 0f; MotionStyle.LIQUID -> 1f; MotionStyle.BOUNCY -> 1.7f; MotionStyle.SMOOTH -> 0f }

    /** Pixel size the overlay window needs for the current target state. */
    fun windowSizeFor(next: LiveActivity?, p: Presentation): Pair<Int, Int> {
        val effective = if (next == null) Presentation.IDLE else p
        val spec = specFor(effective, next)
        // A fixed horizontal origin avoids one-frame jumps when WindowManager relayouts.
        // Keep the bottom slack tiny: the window eats touches wherever it covers, so a tall
        // idle window would deaden a strip of the screen under the island.
        return Pair(resources.displayMetrics.widthPixels, ((baseTop + spec.h + dp(14f)) * fit.scale).toInt())
    }

    val isAbsorbing: Boolean get() = absorbS.value > 0.002f

    // ---------------------------------------------------------------- layout specs

    private data class Spec(val w: Float, val h: Float, val r: Float, val cx: Float)

    /** Idle bar is edge-to-edge; expanded cards keep a slightly larger inset. */
    private fun idleWidth() = IslandMotion.idleWidth(resources.displayMetrics.widthPixels.toFloat(), density) / fit.scale

    private fun layoutWidth() = (if (width > 0) width else resources.displayMetrics.widthPixels).toFloat()
    /** Apple's expanded island is 371 points on a 393-point screen: 11 points from each edge. */
    private fun expandedWidth() = (layoutWidth() - dp(if (apple) 22f else 16f)) / fit.scale

    private fun screenCenter() = layoutWidth() / 2f / fit.scale

    /**
     * Opened islands span the screen, edge to edge with a small margin, so they never look
     * lopsided when the small pill has been nudged to sit on an off-centre camera.
     */
    private fun openWidth(small: Float) = if (features.fullWidthOpen) expandedWidth() else min(expandedWidth(), small)
    private fun openCenter() = if (features.fullWidthOpen) screenCenter() else cameraCenter()

    private fun cameraCenter(): Float {
        val viewX = if (anchorToCutout && fit.alignCamera) cameraX ?: (resources.displayMetrics.widthPixels / 2f)
        else layoutWidth() / 2f
        return (viewX + dp(fit.offsetX)) / fit.scale
    }

    private fun compactCluster() = IslandCluster.layout(layoutWidth() / fit.scale,
        dp(when {
            features.shortCompact && secondary == null -> SHORT_COMPACT_WIDTH_DP
            features.shortCompact -> SHORT_SPLIT_WIDTH_DP
            secondary == null -> IslandMotion.COMPACT_WIDTH_DP
            // Apple's attached minimal island: the resting pill plus one 36.67-point minimal view.
            apple -> APPLE_SPLIT_WIDTH_DP
            else -> IslandMotion.SPLIT_WIDTH_DP
        }) * fit.pillWidth,
        cameraCenter(), secondary != null, bubbleDiameter(), dp(8f), dp(4f))

    /** Full-width cards follow the phone's own screen corners, inset by the card margin. */
    /**
     * Apple's concentric corners: something tucked into the card's corner rounds by the card's
     * radius minus its margin, so both curves share one centre. Kept within a tile's shape.
     */
    private fun concentric(margin: Float, size: Float): Float {
        val outer = min(radiusS.value, rect.height() / 2f)
        return (outer - margin).coerceIn(dp(8f), size * 0.3f)
    }

    private fun cardRadius(fallback: Float): Float {
        // Apple: 44 points, concentric with the screen corner across the 11-point margin.
        val margin = dp(if (apple) 11f else 8f)
        if (!features.phoneCorners || screenCorner <= 0f) return if (apple) dp(44f) else fallback
        return max(dp(22f), screenCorner / fit.scale - margin)
    }

    private fun hasMessageButtons(a: LiveActivity) = visibleActions(a).isNotEmpty() || a.reply != null

    private fun visibleActions(a: LiveActivity) = a.actions.take(if (a.mode == IslandMode.HOME) 4 else 3)

    private fun specFor(p: Presentation, a: LiveActivity?): Spec {
        if (p == Presentation.IDLE || a == null) {
            if (features.idlePill) {
                // A small resting pill around the camera, the same height as the live one.
                val h = compactHeight()
                // Apple's resting pill is 126 x 37.33 points: about 3.4 times as wide as tall.
                val w = if (apple) max(h * 3.4f, dp(APPLE_PILL_WIDTH_DP) * fit.pillWidth)
                    else max(h * 2.4f, dp(IDLE_PILL_WIDTH_DP) * fit.pillWidth)
                return Spec(w, h, h / 2f, cameraCenter())
            }
            val d = restingDiameter()
            return Spec(d, d, d / 2f, cameraCenter())
        }
        if (p == Presentation.COMPACT) {
            // A new message first arrives as a medium island; holding it grows the full card.
            if (a.mode == IslandMode.MESSAGE) {
                val h = dp(MEDIUM_HEIGHT_DP)
                return Spec(openWidth(dp(MEDIUM_WIDTH_DP)), h, h / 2f, openCenter())
            }
            val h = compactHeight()
            val cluster = compactCluster()
            return Spec(cluster.width, h, h / 2f, cluster.center)
        }
        val w = expandedWidth()
        return when (a.mode) {
            IslandMode.MUSIC -> Spec(w, if (showsDrive(a)) max(dp(178f), drive.heightFor(w)) else dp(178f), cardRadius(dp(46f)), screenCenter())
            IslandMode.CALL -> Spec(w, dp(88f), cardRadius(dp(44f)), screenCenter())
            IslandMode.MESSAGE -> Spec(w, dp(if (hasMessageButtons(a)) 134f else 84f), cardRadius(dp(40f)), screenCenter())
            IslandMode.CHARGING -> Spec(w, dp(64f), cardRadius(dp(32f)), screenCenter())
            IslandMode.TIMER -> Spec(w, if (showsTimerScene(a)) max(dp(138f), PictureScene.heightFor(w))
                else dp(if (visibleActions(a).isEmpty()) 88f else 138f), cardRadius(dp(44f)), screenCenter())
            IslandMode.ALARM -> Spec(w, dp(88f), cardRadius(dp(44f)), screenCenter())
            IslandMode.DOWNLOAD -> Spec(w, dp(100f), cardRadius(dp(40f)), screenCenter())
            IslandMode.VOLUME -> {
                if (showsWizard(a)) return Spec(w, WizardScene.heightFor(w), cardRadius(dp(44f)), screenCenter())
                val h = volumeHeight() + if (a.ringer != null) dp(RINGER_ROW_DP) else 0f
                Spec(openWidth(dp(VOLUME_WIDTH_DP)), h, min(h / 2f, volumeHeight() / 2f), openCenter())
            }
            IslandMode.DEVICE, IslandMode.EVENT -> {
                if (showsAuroraScene(a)) return Spec(w, PictureScene.heightFor(w), cardRadius(dp(44f)), screenCenter())
                val h = mediumRowHeight()
                Spec(openWidth(dp(MEDIUM_WIDTH_DP)), h, min(h / 2f, cardRadius(dp(MEDIUM_HEIGHT_DP) / 2f)), openCenter())
            }
            IslandMode.TORCH -> {
                val h = if (a.progress != null) max(dp(128f), mediumRowHeight() + dp(68f)) else mediumRowHeight()
                Spec(openWidth(dp(MEDIUM_WIDTH_DP)), h, if (a.progress != null) cardRadius(dp(40f)) else min(h / 2f, cardRadius(h / 2f)), openCenter())
            }
            IslandMode.SLEEP -> Spec(w, dp(150f), cardRadius(dp(44f)), screenCenter())
            IslandMode.HOME -> Spec(w, dp(162f), cardRadius(dp(44f)), screenCenter())
            IslandMode.RINGER -> {
                if (showsDndScene(a)) return Spec(w, PictureScene.heightFor(w), cardRadius(dp(44f)), screenCenter())
                // Just wide enough for the glyph and its word, like a small switch label.
                val h = dp(RINGER_HEIGHT_DP)
                val word = titlePaint.measureText(a.title)
                // On a camera, the glyph sits left of the hole and the word right of it, so the pill
                // is as wide on both sides as the word side needs.
                val keep = if (onCamera()) restingDiameter() / 2f + cameraGap() else 0f
                val want = if (keep > 0f) 2f * (keep + dp(8f) + word + dp(20f))
                    else h + dp(14f) + word + dp(22f)
                if (features.fullWidthOpen) Spec(w, h, h / 2f, screenCenter())
                else Spec(want.coerceIn(dp(136f), w), h, h / 2f, cameraCenter())
            }
            IslandMode.NAVIGATION -> Spec(w, dp(128f), cardRadius(dp(44f)), screenCenter())
            IslandMode.LIVE -> if (a.scoreboard != null) Spec(w, scoreHeight(a, a.scoreboard), cardRadius(dp(44f)), screenCenter()) else {
                val h = dp(LIVE_BASE_DP) + (if (a.progress != null) dp(26f) else 0f) +
                    (if (visibleActions(a).isNotEmpty()) dp(52f) else 0f) + (if (a.detail.isNotBlank()) dp(18f) else 0f)
                Spec(w, h, cardRadius(dp(44f)), screenCenter())
            }
            IslandMode.RECORDING -> Spec(w, dp(if (visibleActions(a).isEmpty()) 88f else 140f), cardRadius(dp(44f)), screenCenter())
            else -> Spec(w, dp(84f), cardRadius(dp(42f)), screenCenter())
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
        try { frame(frameTimeNanos) } catch (t: Throwable) {
            // Never let one bad frame stop the island: record it, settle, and keep going.
            CrashLog.caught(context, "frame", t)
            springs.forEach { if (!it.value.isFinite()) it.snap(if (it.target.isFinite()) it.target else 0f) }
            running = false; lastFrame = 0L; delayedFrame = false
            postDelayed({ kick() }, 32L)
        }
    }

    private fun frame(frameTimeNanos: Long) {
        delayedFrame = false
        if (!isAttachedToWindow || !isShown) { running = false; lastFrame = 0L; return }
        val dt = if (lastFrame == 0L) 1f / 60f else (frameTimeNanos - lastFrame) / 1_000_000_000f
        lastFrame = frameTimeNanos
        var rest = true
        syncTiltSensor()
        // Let the surface follow the morph's momentum and relax with it. A delayed kick at
        // rest made a finished transition jump back into motion and delayed touch restoration.
        wobbleS.target = if (reduceMotion || tracking || isAbsorbing) 0f else
            IslandMotion.waterWobble(widthS.speed, heightS.speed, widthS.value, heightS.value, squash())
        for (s in springs) {
            if (reduceMotion) s.snap(s.target) else s.step(dt)
            if (!s.isAtRest) rest = false
        }
        if (!reduceMotion && dropImpactArmed && dropS.target > 0f && dropS.value >= 0.96f) {
            dropImpactArmed = false
            dropImpact.snap(0f)
            dropImpact.target = 1f
            rest = false
        }
        if (stepAppMorph()) rest = false
        invalidate()
        if (rest && !settled && !tracking) {
            settled = true
            if (activity == null) departingActivity = null
            if (!isAbsorbing) { morphCard = null; softMorphCard = null }
            restoreShapeSprings()
            callbacks?.onSettled()
        }
        val continuous = continuousDelay()
        when {
            !rest || sheenActive() -> Choreographer.getInstance().postFrameCallback(this)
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
        if (SystemClock.uptimeMillis() < rollingUntil) return 16L
        if (sceneSwapping) return 16L
        val a = activity ?: return null
        if (presentation == Presentation.IDLE) return null
        if (isConcealed || introS.value < 0.01f || !isShown) return null
        val other = secondary
        if (other != null && secondaryA.value > 0.01f &&
            (other.mode == IslandMode.MUSIC && other.isPlaying ||
                other.mode == IslandMode.TIMER && other.pausedTimerMs == null && (other.clockMs() ?: 0L) > 0L)) return BUBBLE_FRAME_MS
        // Scheduling runs before onDraw updates rollAt. Include a pending text change so the
        // last 0:01 → 0:00 roll (and paused updates) gets frames all the way to completion.
        if (isLiveTimer(a) && (a.chronometerText() != rollText ||
                rollAt != 0L && SystemClock.uptimeMillis() - rollAt < ROLL_MS)) return 16L
        if (a.mode == IslandMode.RINGER && SystemClock.uptimeMillis() - ringerAnimAt < RINGER_ANIM_MS + 50L) return 16L
        return when {
            // The small island's waveform reads fine at 30 fps; the open card's progress bar gets 60.
            // Battery: the small waveform is a few short bars and reads as smooth at 20 fps.
            // The night drive runs at 30 fps, and keeps going while the car rolls to a stop.
            // The small pill just freezes when paused; only the open card lets the car roll to a stop.
            showsDrive(a) && !reduceMotion && presentation == Presentation.EXPANDED && (a.isPlaying || drive.moving) -> 33L
            showsDrive(a) && !reduceMotion && a.isPlaying -> COMPACT_WAVE_FRAME_MS
            // The valley's glitter, stars and birds are slow; 15 fps is plenty.
            showsHomeScene(a) && presentation == Presentation.EXPANDED && !reduceMotion -> 66L
            // The silent pill can stay up for hours, so its sleeping cat ticks at a gentle 8 fps.
            (showsDndScene(a) || showsAuroraScene(a)) && !reduceMotion -> if (presentation == Presentation.EXPANDED) 66L else 125L
            a.mode == IslandMode.MUSIC && a.isPlaying -> if (presentation == Presentation.EXPANDED) 16L else COMPACT_WAVE_FRAME_MS
            // A tap's ripple (or a burst between songs) finishes even while paused.
            usesDots(a) && (cardDots.beatGlow > 0.01f || cardDots.rippling || fieldFading) -> 16L
            a.mode == IslandMode.CALL -> 50L
            // Pixel scenes tick at a retro 15 fps while their card is open.
            features.pixelScenes && !reduceMotion && presentation == Presentation.EXPANDED &&
                a.mode == IslandMode.LIVE && a.scoreboard != null && cricketEventActive() -> 66L
            // Live cricket: the batting glow, LIVE dot and ball pulse breathe smoothly.
            !reduceMotion && a.mode == IslandMode.LIVE && a.scoreboard != null && a.scoreboard.live -> 50L
            features.pixelScenes && !reduceMotion && presentation == Presentation.EXPANDED &&
                (a.mode == IslandMode.VOLUME || a.mode == IslandMode.DOWNLOAD || a.mode == IslandMode.CHARGING) -> 66L
            a.mode == IslandMode.ALARM -> 33L
            a.clockBaseElapsed != null && a.pausedTimerMs == null -> {
                val ms = a.clockMs() ?: return null
                if (a.chronometerCountDown && ms == 0L) return null
                // The open card's ring moves smoothly; the small pill's ring and the recording dot
                // move so slowly that a few frames a second look the same and cost far less.
                // Digits still roll on time: a pending change asks for frames above.
                when {
                    presentation == Presentation.EXPANDED -> 33L
                    a.mode == IslandMode.RECORDING -> 66L
                    else -> COMPACT_CLOCK_FRAME_MS
                }
            }
            else -> null
        }
    }

    /** No sensor work for an empty, concealed or reduced-motion island. */
    private fun syncTiltSensor() {
        val manager = sensors ?: return
        val wanted = isAttachedToWindow && isShown && activity != null && !isConcealed && !reduceMotion
        if (wanted == tiltRegistered) return
        if (wanted) {
            val sensor = manager.getDefaultSensor(android.hardware.Sensor.TYPE_GRAVITY)
                ?: manager.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)
                ?: return
            tiltRegistered = manager.registerListener(tiltListener, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)
        } else {
            manager.unregisterListener(tiltListener)
            tiltRegistered = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        liquidGlass.invalidateContent()
        dropLiquidGlass.invalidateContent()
        syncTiltSensor()
        kick()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        // View can invoke this callback from its constructor, before fields are initialized.
        if (visibility != VISIBLE) { sensors?.unregisterListener(tiltListener); tiltRegistered = false }
        if (visibility == VISIBLE) { liquidGlass.invalidateContent(); dropLiquidGlass.invalidateContent(); kick() }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        syncTiltSensor()
        // Screen-off and lock hide the overlay window; HWUI may free its display lists meanwhile.
        if (visibility == VISIBLE) { liquidGlass.invalidateContent(); dropLiquidGlass.invalidateContent(); invalidate() }
    }

    override fun onDetachedFromWindow() {
        bandSettled = false
        sensors?.unregisterListener(tiltListener)
        tiltRegistered = false
        abortTouch()
        lastFrame = 0L; delayedFrame = false
        removeCallbacks(introWiden); introHoldUntil = 0L
        Choreographer.getInstance().removeFrameCallback(this)
        running = false
        liquidGlass.release()
        dropLiquidGlass.release()
        morphCard = null; softMorphCard = null
        fieldCompact.release(); fieldCard.release(); oldCompact.release(); oldCard.release(); fieldVersion = -1
        super.onDetachedFromWindow()
    }

    /** Set by [simulateCameraForTest]: window insets then leave the pretend camera alone. */
    private var simulatedCamera = false

    /**
     * Tests only: pretend the screen has a camera hole of [diameter] at ([centerX], [centerY]) in
     * this view's pixels, so layouts that keep clear of the camera can be checked on emulators
     * without one.
     */
    @androidx.annotation.VisibleForTesting
    internal fun simulateCameraForTest(centerX: Float, centerY: Float, diameter: Float) {
        simulatedCamera = true
        anchorToCutout = true; accessibilityHost = true; unsafeCutout = false
        cameraX = centerX; cutoutCenterY = centerY; cutoutDiameter = diameter
        cameraTop = max(dp(4f), centerY - dp(18f))
        updateAnchor()
        show(activity, presentation)
    }

    /** Tests only: the camera hole in this view's pixels (centre x, centre y, radius), if on one. */
    @androidx.annotation.VisibleForTesting
    internal fun cameraHoleForTest(): FloatArray? = if (!onCamera()) null else {
        val r = restingDiameter() / 2f
        floatArrayOf(cameraCenter() * fit.scale, (restingTop() + r) * fit.scale, r * fit.scale)
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        if (anchorToCutout && !simulatedCamera) {
            getLocationOnScreen(windowLocation)
            windowOriginY = windowLocation[1].toFloat()
            val fallbackId = resources.getIdentifier("status_bar_height", "dimen", "android")
            val fallback = if (fallbackId != 0) resources.getDimensionPixelSize(fallbackId).toFloat() else dp(24f)
            statusBarHeight = if (Build.VERSION.SDK_INT >= 30)
                max(fallback, insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top.toFloat())
                else max(fallback, insets.systemWindowInsetTop.toFloat())
            cameraX = null; cameraTop = null; cutoutCenterY = null; cutoutDiameter = null; unsafeCutout = false
            if (Build.VERSION.SDK_INT >= 28) {
                // Ignore side and bottom cutouts after rotation. Rects are relative to this window.
                val cut = insets.displayCutout?.boundingRects?.filter { it.top <= dp(80f) && it.height() <= dp(80f) && it.width() > 0 && it.height() > 0 }
                    ?.minByOrNull { abs(it.exactCenterX() - resources.displayMetrics.widthPixels / 2f) }
                if (cut != null) {
                    unsafeCutout = cut.width() > dp(96f) ||
                        abs(cut.exactCenterX() - resources.displayMetrics.widthPixels / 2f) > resources.displayMetrics.widthPixels * .20f
                    cutoutCenterY = cut.exactCenterY()
                    cutoutDiameter = min(cut.width(), cut.height()).toFloat().coerceIn(dp(8f), dp(40f))
                    cameraTop = max(dp(4f), cut.exactCenterY() - dp(18f))
                    cameraX = cut.exactCenterX()
                    statusBarHeight = max(statusBarHeight, cut.bottom + windowOriginY)
                }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                screenCorner = listOfNotNull(insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT),
                    insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)).maxOfOrNull { it.radius }?.toFloat() ?: 0f
            }
            val previousTop = baseTop
            updateAnchor()
            // Reserve space before moving downward; otherwise a short idle window clips on OEMs.
            if (abs(previousTop - baseTop) > .5f) callbacks?.onAnchorChanged()
            settled = false; kick()
        }
        // Videos, photos and games hide the system status bar; overlays see that in their insets.
        if (anchorToCutout && Build.VERSION.SDK_INT >= 30) {
            // Some windows (accessibility overlays, no-limits overlays) never see the status bar
            // at all. Only trust "hidden" after this window has seen it visible, otherwise the
            // island would stay tucked away forever.
            val visible = insets.isVisible(WindowInsets.Type.statusBars())
            if (visible) sawStatusBar = true
            reportFullscreen(sawStatusBar && !visible)
        }
        return super.onApplyWindowInsets(insets)
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val saves = canvas.saveCount
        try { DrawProfile.span("total") { drawIsland(canvas) } } catch (t: Throwable) {
            // A drawing error loses one frame, not the island.
            CrashLog.caught(context, "draw ${activity?.mode} ${presentation}", t)
        } finally {
            canvas.restoreToCount(saves)
            callbacks?.onGlassFrame()
            if (activity?.glyph == Glyph.CAMERA && SystemClock.uptimeMillis() - cameraScanStartedAt < 1_600L) {
                postInvalidateOnAnimation()
            }
        }
    }

    private fun drawIsland(canvas: Canvas) {
        // Fully hidden (fullscreen video/photos): draw nothing at all.
        val conceal = concealS.value.coerceIn(0f, 1f)
        if (conceal < 0.01f) return
        val layered = conceal < 0.995f
        if (layered) {
            canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (conceal * 255).toInt())
            // Hiding for a video or photo and coming back: the island sinks into the camera and
            // rises out of it, rather than only fading.
            if (!reduceMotion) {
                val k = 0.8f + 0.2f * conceal
                canvas.scale(k, k, cameraCenter() * fit.scale, rect.top * fit.scale)
            }
        }
        // Lock screen: the whole island renders in grey until unlock.
        val dimmed = lockDim
        if (dimmed) canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        canvas.save()
        canvas.scale(fit.scale, fit.scale)
        // Accessibility overlay only: the band owns the whole status bar. It paints over the
        // phone's own strip (wallpaper on the home screen, smoked black elsewhere) and carries
        // our clock, network and battery, so the system's icons are never seen.
        val a = activity ?: departingActivity
        val onBand = coverStatusBar && !seeThrough() && !landscape() && features.idlePill
        if (onBand && conceal > 0.9f) {
            val presence = presenceS.value.coerceIn(0f, 1f)
            // Fades with the body, so a wake intro brings the band in with the pill.
            val fade = presence * min(1f, introS.value * 2.5f)
            val veilBottom = max(0f, statusBarHeight - windowOriginY) / fit.scale
            if (veilBottom > 1f && presence > 0.35f) {
                drawStatusVeil(canvas, width / fit.scale, veilBottom, (255 * fade).toInt())
            }
        }
        // Center is a spring, same as width/height, so idle (full-width) → compact (camera)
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
        var w = widthS.value * press * shrink
        var h = max(dp(1f), heightS.value + stretchS.value) * press * (0.6f + 0.4f * conceal)
        // Like a drop of liquid keeping its volume: while the island widens fast it thins a
        // little, while it grows taller it narrows, and it fills back out as it settles.
        val flowX = if (reduceMotion) 0f else (widthS.speed / dp(1500f)).coerceIn(-1f, 1f) * squash()
        val flowY = if (reduceMotion) 0f else (heightS.speed / dp(1500f)).coerceIn(-1f, 1f) * squash()
        h = max(dp(1f), h * (1f - 0.11f * flowX + 0.03f * flowY))
        w *= 1f - 0.05f * flowY + 0.015f * flowX
        // Pulling the drop down pinches its waist so its volume stays constant.
        val base = max(dp(1f), heightS.value)
        w *= (1f - 0.4f * (stretchS.value / base) * squash()).coerceIn(0.7f, 1.15f)
        // Settle jiggle: the drop wobbles wide/flat then tall/narrow, keeping its volume.
        val wob = if (reduceMotion || squash() == 0f) 0f else wobbleS.value.coerceIn(-0.08f, 0.08f)
        w /= 1f - wob
        h = max(dp(1f), h * (1f - wob))
        val top = topS.value
        rect.set(cx - w / 2f, top, cx + w / 2f, top + h)
        var r = min(radiusS.value * press, h / 2f)
        val absorb = absorbS.value.coerceIn(0f, 1f)
        if (isAbsorbing) {
            val sceneHeight = (if (anchorToCutout) resources.displayMetrics.heightPixels else height).toFloat() / fit.scale
            val flightW = if (morphStart != 0L && morphScreenW > 0f) morphScreenW else width / fit.scale
            val flightH = if (morphStart != 0L && morphSceneH > 0f) morphSceneH else sceneHeight
            appMorph.update(1f - absorb, flightW, flightH, cx, top, w, h, density, morphOrigin)
            // The resting pill stays at the camera until the card arrives and merges into it.
            if (morphStart != 0L && features.idlePill && appMorph.top > top + h) {
                val pill = specFor(Presentation.IDLE, null)
                shapePaint.color = Color.BLACK
                shapePaint.alpha = (255 * presenceS.value.coerceIn(0f, 1f)).toInt()
                val pt = baseTop
                canvas.drawRoundRect(pill.cx - pill.w / 2f, pt, pill.cx + pill.w / 2f, pt + pill.h, pill.r, pill.r, shapePaint)
            }
            rect.set(appMorph.left, appMorph.top, appMorph.left + appMorph.width, appMorph.top + appMorph.height)
            r = appMorph.radius
        }
        // Content waits for the shape to make room, so it never shows squashed or clipped while
        // the island grows (appearing, widening, opening) and leaves before it shrinks.
        // Measured on the springs, not the drawn (squashed) shape, so the liquid squash never makes
        // the content flicker.
        val room = if (isAbsorbing) 1f else min(roomFor(widthS.value, widthS.target), roomFor(heightS.value, heightS.target))
        val reveal = (if (isAbsorbing) appMorph.reveal else 1f) * room

        val bodyAlpha = (255 * presenceS.value.coerceIn(0f, 1f) * min(1f, intro * 2.5f)).toInt()
        drawSecondary(canvas, intro * reveal)
        if (a != null) {
            val glowAlpha = if (features.glowOpenOnly) (bodyAlpha * expandedA.value.coerceIn(0f, 1f)).toInt() else bodyAlpha
            drawGlow(canvas, a, r, glowAlpha)
        }
        shapePaint.color = Color.BLACK
        // In landscape there's no camera to cover, so the body lets the game or video show through.
        shapePaint.alpha = if (seeThrough()) (bodyAlpha * LANDSCAPE_BODY).toInt() else bodyAlpha
        // The edges flow too: they pinch in while the island stretches and bow out as it
        // shrinks, so a morph reads as liquid rather than a rubber rectangle.
        buildBody(body, rect, r, -flowX * dp(2.4f) - wob * dp(10f), -flowY * dp(3f) + wob * dp(8f),
            sag = if (reduceMotion) 0f else (stretchS.value * 0.35f + dropGeometry.neck * dp(1.8f)).coerceIn(0f, dp(14f)))
        canvas.drawPath(body, shapePaint)
        if (a == null) {
            // Nothing live. On a host with no band (in-app preview, or an overlay that sits
            // below the status bar) the resting pill carries the readout itself.
            if (features.idlePill && !onBand) drawStatus(canvas, bodyAlpha, idleA.value.coerceIn(0f, 1f))
            drawBandReadout(canvas)
            canvas.restore(); if (dimmed) canvas.restore(); if (layered) canvas.restore(); return
        }
        drawOutline(canvas, a, r, bodyAlpha)

        clip.set(body)
        canvas.save()
        canvas.clipPath(clip)
        // System blur-behind is not reliably clipped on overlay windows, so keep glass inside the island.
        if (absorb < .06f) {
            wallpaperStage.set(0f, 0f, width / fit.scale, max(baseTop + dp(WALLPAPER_STAGE_DP), rect.bottom))
            val renderer = if (LiveScreenFrames.isActive && liveScreenSkin.image != null) liveScreenSkin else wallpaperSkin
            liquidGlass.draw(canvas, wallpaperStage, rect, r, bodyAlpha, renderer,
                resizing = shapeSprings.any { !it.isAtRest } || !pressS.isAtRest || !stretchS.isAtRest || !wobbleS.isAtRest)
        }
        val backdrop = bodyAlpha * (1f - absorb) * (0.25f + 0.75f * room)
        if (usesDots(a)) drawDotField(canvas, a, backdrop) else if (!showsDrive(a)) drawArtBackdrop(canvas, backdrop)
        if (!reduceMotion) drawWaterSurface(canvas, bodyAlpha)
        driveHits.clear()
        drawScene(canvas, a, bodyAlpha, reveal)

        val ea = expandedA.value.coerceIn(0f, 1f) * reveal
        val ca = compactA.value.coerceIn(0f, 1f) * reveal
        val liveTimer = isLiveTimer(a)
        actionHits.clear()
        musicArtHit.setEmpty()
        modeHits.clear()
        if (ea > 0.01f) {
            // No coloured content glow in either look (Apple's island has none either).
            val alpha = (((ea - 0.45f) / 0.55f).coerceIn(0f, 1f) * 255 * intro).toInt()
            // Content rises and scales in slightly as the shape opens, like iOS.
            // Apple's content grows out of the island's middle a little more and rises less.
            val lift = (1f - ea) * dp(if (apple) 3f else 7f)
            val sc = if (apple) 0.92f + 0.08f * ea else 0.97f + 0.03f * ea
            canvas.save()
            canvas.translate(0f, -lift)
            canvas.scale(sc, sc, rect.centerX(), rect.top)
            guardCamera = true
            if (alpha > 2) when (a.mode) {
                // Secondary elements (progress, buttons) trail the header by a beat.
                IslandMode.MUSIC -> drawMusicExpanded(canvas, a, alpha, stagger(ea, 0.3f))
                IslandMode.MESSAGE -> drawMessageExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.CALL -> drawCallExpanded(canvas, a, alpha)
                IslandMode.CHARGING -> drawChargingExpanded(canvas, a, alpha)
                IslandMode.TIMER -> if (liveTimer) drawTimerExpanded(canvas, a, alpha, stagger(ea, 0.22f)) else drawGenericExpanded(canvas, a, alpha)
                IslandMode.VOLUME -> drawVolumeExpanded(canvas, a, alpha)
                IslandMode.DEVICE -> drawDeviceExpanded(canvas, a, alpha)
                IslandMode.EVENT -> drawEventExpanded(canvas, a, alpha)
                IslandMode.TORCH -> drawTorchExpanded(canvas, a, alpha)
                IslandMode.SLEEP -> drawSleepExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.HOME -> drawHomeExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.RINGER -> drawRingerExpanded(canvas, a, alpha)
                IslandMode.DOWNLOAD -> drawDownloadExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.ALARM -> drawAlarmExpanded(canvas, a, alpha)
                IslandMode.NAVIGATION -> drawNavigationExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.LIVE -> drawLiveExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                IslandMode.RECORDING -> drawRecordingExpanded(canvas, a, alpha, stagger(ea, 0.22f))
                else -> drawGenericExpanded(canvas, a, alpha)
            }
            guardCamera = false
            canvas.restore()
        } else {
            barY = -1000f
        }
        if (ca > 0.01f && !liveTimer) {
            val alpha = (((ca - 0.42f) / 0.58f).coerceIn(0f, 1f) * 255).toInt()
            if (alpha > 2) {
                // Compact glyphs slide in from the centre as the pill widens.
                canvas.save()
                canvas.scale(1f - (1f - ca) * 0.08f, 1f, rect.centerX(), rect.centerY())
                burnInShift(canvas)
                guardCamera = true
                if (a.mode == IslandMode.MESSAGE) drawMessageMedium(canvas, a, (alpha * intro).toInt())
                else drawCompact(canvas, a, (alpha * intro).toInt())
                guardCamera = false
                canvas.restore()
            }
        }
        // The timer's ring and digits are shared between compact and expanded and morph between them.
        if (liveTimer) drawTimerMorph(canvas, a, ea, ca, intro)
        drawCameraFade(canvas, bodyAlpha)
        if (absorb > 0.01f) drawAbsorb(canvas, absorb)
        canvas.restore()
        // The readout is laid out against the resting pill and drawn last, so the opaque pill
        // can never cover it; expanding flies it out and it springs back on the way home.
        drawBandReadout(canvas)
        canvas.restore()
        if (dimmed) canvas.restore()
        if (layered) canvas.restore()
    }

    /** Thin rim: always, or only for a few seconds when something new arrives. */
    private fun drawOutline(canvas: Canvas, a: LiveActivity, r: Float, alpha: Int) {
        if (features.outline == OutlineMode.OFF && apple && darkSystem() && !isAbsorbing) {
            // iOS key line: a hairline tinted to the content, so the black island reads on dark screens.
            outlinePaint.strokeWidth = dp(0.8f)
            val tint = if (a.mode == IslandMode.MUSIC) artTint(a) else a.accent
            outlinePaint.color = withAlpha(ColorUtils.blendARGB(tint, Color.WHITE, 0.25f), alpha * 70 / 255)
            val k = outlinePaint.strokeWidth / 2f
            canvas.drawRoundRect(rect.left + k, rect.top + k, rect.right - k, rect.bottom - k,
                max(0f, r - k), max(0f, r - k), outlinePaint)
            return
        }
        val on = when (features.outline) {
            OutlineMode.OFF -> false
            OutlineMode.ALWAYS -> true
            OutlineMode.EVENTS -> a.isTransient || SystemClock.uptimeMillis() < eventOutlineUntil
        }
        if (!on || isAbsorbing) return
        outlinePaint.strokeWidth = dp(1f)
        outlinePaint.color = withAlpha(userAccent ?: lighten(NothingStyle.line), alpha * 150 / 255)
        val inset = outlinePaint.strokeWidth / 2f
        canvas.drawRoundRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset,
            max(0f, r - inset), max(0f, r - inset), outlinePaint)
    }

    /**
     * Burn-in care: static compact glyphs drift by up to a pixel or two each minute, so the same
     * pixels are not lit for hours. The island body itself is black and lights no pixels.
     */
    private fun burnInShift(canvas: Canvas) {
        if (!features.burnInCare || presentation != Presentation.COMPACT) return
        val minute = System.currentTimeMillis() / 60_000L
        val dx = ((minute % 3) - 1) * dp(1f)
        val dy = (((minute / 3) % 3) - 1) * dp(0.5f)
        canvas.translate(dx, dy)
        removeCallbacks(burnInTick)
        postDelayed(burnInTick, 60_000L - System.currentTimeMillis() % 60_000L + 50L)
    }

    private fun drawSecondary(canvas: Canvas, intro: Float) {
        secondaryRect.setEmpty()
        dropNeck.reset()
        val a = secondary ?: departingSecondary ?: return
        if (dropS.value < 0.01f && dropS.target == 0f) {
            if (secondary == null) departingSecondary = null
            return
        }
        val diameter = bubbleDiameter()
        dropGeometry.update(dropS.value, rect.right - diameter * .42f, bubbleCenterS.value,
            baseTop + compactHeight() / 2f, diameter, width / fit.scale, dp(4f), bubblePress.value)
        val center = dropGeometry.centerX
        val cy = dropGeometry.centerY
        secondaryRect.set(center - dropGeometry.radiusX, cy - dropGeometry.radiusY,
            center + dropGeometry.radiusX, cy + dropGeometry.radiusY)
        val surfaceAlpha = (255 * intro * presenceS.value.coerceIn(0f, 1f)).toInt()
        val impact = dropImpact.value.coerceIn(0f, 1f)
        if (!reduceMotion && impact < 0.995f) {
            dropImpactPaint.color = Color.argb((surfaceAlpha * 0.34f * (1f - impact)).toInt(), 205, 235, 255)
            dropImpactPaint.strokeWidth = dp(1.1f) * (1f - impact) + dp(0.35f)
            canvas.drawCircle(center, cy, diameter * (0.24f + 0.62f * impact), dropImpactPaint)
            val secondWave = ((impact - 0.2f) / 0.8f).coerceIn(0f, 1f)
            if (impact > 0.2f && secondWave < 0.995f) {
                dropImpactPaint.color = Color.argb((surfaceAlpha * 0.2f * (1f - secondWave)).toInt(), 228, 248, 255)
                dropImpactPaint.strokeWidth = dp(0.75f) * (1f - secondWave) + dp(0.3f)
                canvas.drawCircle(center, cy, diameter * (0.12f + 0.72f * secondWave), dropImpactPaint)
            }
        }
        fillPaint.color = withAlpha(Color.BLACK, surfaceAlpha)
        drawDropNeck(canvas, surfaceAlpha)
        buildDropBody(dropBody, secondaryRect, dropGeometry.teardrop)
        canvas.drawPath(dropBody, fillPaint)
        canvas.save()
        canvas.clipPath(dropBody)
        if (wallpaperSkin.enabled && !isAbsorbing) {
            wallpaperStage.set(0f, 0f, width / fit.scale, max(baseTop + dp(WALLPAPER_STAGE_DP), rect.bottom))
            dropLiquidGlass.draw(canvas, wallpaperStage, secondaryRect, min(dropGeometry.radiusX, dropGeometry.radiusY),
                surfaceAlpha, wallpaperSkin,
                resizing = !dropS.isAtRest || !dropImpact.isAtRest || !bubblePress.isAtRest)
        }
        dropGradientMatrix.setScale(dropGeometry.radiusX * 1.35f, dropGeometry.radiusY * 1.45f)
        dropGradientMatrix.postTranslate(center - dropGeometry.radiusX * 0.28f, cy - dropGeometry.radiusY * 0.34f)
        dropGradient.setLocalMatrix(dropGradientMatrix)
        dropFillPaint.alpha = surfaceAlpha
        canvas.drawPath(dropBody, dropFillPaint)
        dropFillPaint.alpha = 255
        drawDropGlass(canvas, surfaceAlpha)
        val alpha = (surfaceAlpha * dropGeometry.content).toInt()
        if (features.colouredBubbles && alpha > 2) drawBubbleRing(canvas, a, alpha)
        when (a.mode) {
            IslandMode.TIMER -> {
                val timerAlpha = if (a.pausedTimerMs != null) alpha / 2 else alpha
                val digits = a.chronometerText() ?: "–:–"
                val paint = secondaryTimerPaint
                paint.textSize = dp(10f)
                val textWidth = paint.measureText(digits)
                if (textWidth > dp(29f)) paint.textSize *= dp(29f) / textWidth
                rolling(canvas, "bubble", digits, center - paint.measureText(digits) / 2,
                    cy - (paint.ascent() + paint.descent()) / 2, paint, timerColor, timerAlpha, travel = .7f)
            }
            IslandMode.MUSIC -> if (usesDots(a)) {
                advanceDots(a)
                compactDots.drawMeter(canvas, fillPaint, center - dp(9f), cy, dp(18f), dp(14f), 3, 7,
                    userAccent ?: waveColor, if (a.isPlaying) 1f else 0f, alpha)
            } else drawWave(canvas, center - dp(9f), cy, dp(18f), dp(14f), userAccent ?: waveColor, a.isPlaying, alpha)
            IslandMode.CALL -> drawPhone(canvas, center, cy, dp(18f), alpha, false)
            IslandMode.ALARM -> drawAlarmGlyph(canvas, center, cy, dp(15f), withAlpha(ALARM, alpha))
            IslandMode.DOWNLOAD -> drawMiniProgress(canvas, center, cy, dp(10f), bubbleLevelS.value, alpha)
            else -> text(canvas, a.appLabel.take(1), center - dp(4f), cy + dp(5f), dp(15f), bodyPaint, Color.WHITE, alpha)
        }
        canvas.restore()
    }

    private fun buildDropBody(path: Path, bounds: RectF, pointiness: Float) {
        path.reset()
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val rx = bounds.width() * 0.5f
        val ry = bounds.height() * 0.5f
        val p = pointiness.coerceIn(0f, 1f)
        val tipX = cx - rx * (1f + 0.14f * p)
        val shoulderX = cx - rx * (0.68f - 0.34f * p)
        path.moveTo(tipX, cy)
        path.quadTo(shoulderX, cy - ry * 0.92f, cx - rx * 0.05f * p, cy - ry)
        path.cubicTo(cx + rx * 0.66f, cy - ry, cx + rx, cy - ry * 0.54f, cx + rx, cy)
        path.cubicTo(cx + rx, cy + ry * 0.54f, cx + rx * 0.66f, cy + ry, cx - rx * 0.05f * p, cy + ry)
        path.quadTo(shoulderX, cy + ry * 0.92f, tipX, cy)
        path.close()
    }

    private fun drawDropGlass(canvas: Canvas, alpha: Int) {
        val rx = dropGeometry.radiusX
        val ry = dropGeometry.radiusY
        if (rx <= 0f || ry <= 0f) return
        val progress = dropS.value.coerceIn(0f, 1f)
        val highlightAlpha = (alpha * (0.38f + 0.3f * sin(progress * PI).toFloat())).toInt()

        arcRect.set(secondaryRect)
        arcRect.inset(dp(1.4f), dp(1.4f))
        dropGlassPaint.color = Color.argb((alpha * 0.32f).toInt(), 255, 255, 255)
        dropGlassPaint.strokeWidth = dp(0.7f)
        canvas.drawOval(arcRect, dropGlassPaint)

        val drift = (progress - 0.5f) * rx * 0.22f
        dropSpecularPaint.color = Color.argb(highlightAlpha, 255, 255, 255)
        dropSpecularPaint.strokeWidth = dp(1.25f)
        dropRefraction.reset()
        dropRefraction.moveTo(secondaryRect.centerX() - rx * 0.58f + drift, secondaryRect.centerY() - ry * 0.48f)
        dropRefraction.cubicTo(
            secondaryRect.centerX() - rx * 0.40f + drift, secondaryRect.centerY() - ry * 0.78f,
            secondaryRect.centerX() + rx * 0.06f + drift, secondaryRect.centerY() - ry * 0.78f,
            secondaryRect.centerX() + rx * 0.28f + drift, secondaryRect.centerY() - ry * 0.55f
        )
        canvas.drawPath(dropRefraction, dropSpecularPaint)

        dropGlassPaint.color = Color.argb((alpha * 0.16f).toInt(), 190, 225, 255)
        dropGlassPaint.strokeWidth = dp(1.1f)
        arcRect.set(secondaryRect)
        arcRect.inset(rx * 0.12f, ry * 0.12f)
        canvas.drawArc(arcRect, 32f + progress * 18f, 105f, false, dropGlassPaint)
        dropSpecularPaint.color = Color.argb((alpha * 0.42f).toInt(), 255, 255, 255)
        dropSpecularPaint.strokeWidth = dp(0.8f)
        canvas.drawLine(secondaryRect.centerX() - rx * 0.66f, secondaryRect.centerY() - ry * 0.22f,
            secondaryRect.centerX() - rx * 0.55f, secondaryRect.centerY() - ry * 0.38f, dropSpecularPaint)
    }

    /** Each bubble wears its activity's colour; a timer's ring shows the time left. */
    private fun drawBubbleRing(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val stroke = dp(1.6f)
        arcRect.set(secondaryRect)
        arcRect.inset(stroke / 2f, stroke / 2f)
        ringPaint.strokeWidth = stroke
        if (a.mode == IslandMode.TIMER && a.clockMs() != null) {
            ringPaint.color = withAlpha(timerColor, alpha * 60 / 255)
            canvas.drawOval(arcRect, ringPaint)
            val fraction = timerFraction(a)
            ringPaint.color = withAlpha(timerColor, if (a.pausedTimerMs != null) alpha / 2 else alpha)
            if (fraction > 0.001f) canvas.drawArc(arcRect, -90f, 360f * fraction, false, ringPaint)
        } else {
            ringPaint.color = withAlpha(secondaryAccent ?: a.accent, alpha * 200 / 255)
            canvas.drawOval(arcRect, ringPaint)
        }
    }

    /** Two cubic edges pinch down before the droplet detaches. Draw behind both surfaces. */
    private fun drawDropNeck(canvas: Canvas, alpha: Int) {
        dropNeck.reset()
        val gap = secondaryRect.left - rect.right
        if (reduceMotion || dropGeometry.neck < .01f || gap < -dp(8f) || gap > dp(36f) || rect.height() > dp(64f)) return
        val half = min(rect.height() * .32f, dropGeometry.radiusY * .65f) * dropGeometry.neck
        val x1 = rect.right - dp(5f)
        val x2 = secondaryRect.left + dropGeometry.radiusX * .18f
        val y1 = rect.centerY()
        val y2 = dropGeometry.centerY
        val middle = (x1 + x2) / 2f
        dropNeck.moveTo(x1, y1 - half)
        dropNeck.cubicTo(middle, y1 - half * .12f, middle, y2 - half * .12f, x2, y2 - half)
        dropNeck.lineTo(x2, y2 + half)
        dropNeck.cubicTo(middle, y2 + half * .12f, middle, y1 + half * .12f, x1, y1 + half)
        dropNeck.close()
        fillPaint.color = withAlpha(Color.BLACK, alpha)
        canvas.drawPath(dropNeck, fillPaint)
    }

    /**
     * The band's own readout: the clock at the pill's left edge, network and battery at its
     * right edge, both centred on it. [t] and [c] are their fly-out springs (1 = in place,
     * 0 = flown out), so the time leads and the cluster trails by a few frames.
     */
    private fun drawBandReadout(canvas: Canvas) {
        if (!coverStatusBar || seeThrough() || landscape() || !features.idlePill) return
        if (concealS.value.coerceIn(0f, 1f) <= 0.9f) return
        val presence = presenceS.value.coerceIn(0f, 1f) * min(1f, introS.value * 2.5f)
        val t = statusA.value.coerceIn(0f, 1f)
        val c = statusIconsA.value.coerceIn(0f, 1f)
        if ((t > 0.01f || c > 0.01f) && presence > 0.01f) {
            bandSettled = true
            drawStatusStrip(canvas, presence, t, c)
        }
    }

    private fun drawStatusStrip(canvas: Canvas, presence: Float, t: Float, c: Float) {
        val idle = specFor(Presentation.IDLE, null)
        val idleCx = IslandFit.center(width.toFloat() / fit.scale, idle.w, idle.cx, dp(4f))
        val left = idleCx - idle.w / 2f
        val right = idleCx + idle.w / 2f
        val cy = baseTop + idle.h / 2f
        val timeAlpha = (255 * presence * t * t).toInt()
        if (timeAlpha > 2 && status.time.isNotEmpty()) {
            val fly = 1f - t
            canvas.save()
            canvas.translate(-dp(34f) * fly, -dp(10f) * fly)
            val k = 1f - 0.1f * fly
            canvas.scale(k, k, left + dp(13f), cy)
            statusPaint.color = withAlpha(statusFg, timeAlpha)
            canvas.drawText(status.time, left + dp(13f), cy + statusPaint.textSize * 0.36f, statusPaint)
            canvas.restore()
        }
        val iconsAlpha = (255 * presence * c * c).toInt()
        if (iconsAlpha > 2) {
            val fly = 1f - c
            canvas.save()
            canvas.translate(dp(34f) * fly, -dp(10f) * fly)
            val k = 1f - 0.1f * fly
            canvas.scale(k, k, right - dp(13f), cy)
            drawStatusCluster(canvas, right - dp(13f), cy, iconsAlpha)
            canvas.restore()
        }
    }

    /** Idle island as a status bar: time on the left, network and battery on the right. */
    private fun drawStatus(canvas: Canvas, alpha: Int, t: Float,
                           left: Float = rect.left, right: Float = rect.right, cy: Float = rect.centerY()) {
        val s = status
        // Glyphs drift in from the centre (where the camera is) as the pill widens.
        val inset = dp(13f) + (1f - t) * dp(10f)
        if (s.time.isNotEmpty()) {
            statusPaint.color = withAlpha(statusFg, alpha)
            canvas.drawText(s.time, left + inset, cy + statusPaint.textSize * 0.36f, statusPaint)
        }
        drawStatusCluster(canvas, right - inset, cy, alpha)
    }

    /**
     * The band over the phone's own status bar. On the home screen it is the wallpaper's top
     * slice, so the strip reads as part of the wallpaper; over an app (where no wallpaper
     * shows behind it) it falls back to the island's black.
     */
    private fun drawStatusVeil(canvas: Canvas, w: Float, h: Float, alpha: Int) {
        val photo = veilWallpaper
        if (!overHome || photo == null || photo.width <= 0) {
            statusVeilPaint.alpha = alpha
            canvas.drawRect(0f, 0f, w, h, statusVeilPaint)
            return
        }
        // The cached copy is already centre-cropped to the screen, so its top edge is the strip's.
        val k = w / photo.width
        statusVeilMatrix.setScale(k, k)
        statusVeilImagePaint.alpha = alpha
        val save = canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawBitmap(photo, statusVeilMatrix, statusVeilImagePaint)
        canvas.restoreToCount(save)
    }

    /**
     * Reads the phone's wallpaper once, shrunk to about two thirds of the screen, for the veil's
     * band. Safe to call repeatedly: a running load is never started twice.
     */
    fun refreshStatusVeil() {
        if (!coverStatusBar || veilLoading) return
        veilLoading = true
        val screen = resources.displayMetrics
        Thread({
            val band = runCatching { loadStatusVeil(screen.widthPixels, screen.heightPixels) }.getOrNull()
            val light = band != null && runCatching { veilIsLight(band) }.getOrDefault(false)
            post {
                veilLoading = false
                if (band == null) { veilLight = false; return@post }
                if (!isAttachedToWindow) { band.recycle(); return@post }
                veilWallpaper?.recycle()
                veilWallpaper = band
                veilLight = light
                invalidate()
            }
        }, "status-veil").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /** The screen's wallpaper, centre-cropped the way the launcher shows it, kept small: only the
     * top strip is ever drawn from it. */
    private fun loadStatusVeil(screenW: Int, screenH: Int): Bitmap? {
        val w = (screenW * 0.7f).roundToInt().coerceIn(360, 1080)
        val h = max(1, (w.toLong() * screenH / screenW).toInt())
        // Dynamic Droid's own wallpaper keeps the photo it draws, so that band is exact.
        WallpaperPhoto.load(context)?.let { return cropStatusVeil(it, w, h) }
        val wm = android.app.WallpaperManager.getInstance(context)
        val still = runCatching { wallpaperStill(wm, w) }.getOrNull()
        if (still != null) {
            val crop = cropStatusVeil(still, w, h)
            still.recycle()
            return crop
        }
        // Android keeps another app's wallpaper picture to itself (the file and the drawable are
        // both withheld), so fall back to its colours: a dark band in the wallpaper's own hue.
        val colors = runCatching { wm.getWallpaperColors(android.app.WallpaperManager.FLAG_SYSTEM) }.getOrNull()
        val base = colors?.primaryColor?.toArgb() ?: return null
        return statusVeilTint(base, w, h)
    }

    /** [src] laid out to cover [w]×[h] and centre-cropped, as the launcher shows a wallpaper. */
    private fun cropStatusVeil(src: Bitmap, w: Int, h: Int): Bitmap? {
        if (src.width <= 0 || src.height <= 0) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val k = max(w / src.width.toFloat(), h / src.height.toFloat())
        val iw = src.width * k
        val ih = src.height * k
        val l = (w - iw) / 2f
        val t = (h - ih) / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(out).drawBitmap(src, null, RectF(l, t, l + iw, t + ih), paint)
        return out
    }

    /** Average brightness of the band, so its readout can turn dark on a light wallpaper. */
    private fun veilIsLight(bitmap: Bitmap): Boolean {
        val cols = 20
        val rows = 6
        val stepX = max(1, bitmap.width / cols)
        val stepY = max(1, bitmap.height / 8)
        var sum = 0.0
        var n = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = min(bitmap.width - 1, c * stepX)
            val y = min(bitmap.height - 1, r * stepY)
            sum += ColorUtils.calculateLuminance(bitmap.getPixel(x, y))
            n++
        }
        return n > 0 && sum / n > 0.55
    }

    /** A band in the wallpaper's own colour: the island's strip reads as part of it. */
    private fun statusVeilTint(base: Int, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val top = ColorUtils.blendARGB(base, Color.BLACK, 0.45f)
        val bottom = ColorUtils.blendARGB(base, Color.BLACK, 0.62f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        return out
    }

    /**
     * A still of the wallpaper. Android's own static wallpaper is an image wallpaper that keeps
     * the picture on disk, so read that at a small sample; a true live wallpaper only offers its
     * preview frame, which still beats a black band.
     */
    private fun wallpaperStill(wm: android.app.WallpaperManager, targetW: Int): Bitmap? {
        runCatching {
            // Two handles: reading the header leaves the first one at its end.
            val bounds = wm.getWallpaperFile(android.app.WallpaperManager.FLAG_SYSTEM)?.use { file ->
                BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
                    BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, it)
                }
            }
            if (bounds != null && bounds.outWidth > 0 && bounds.outHeight > 0) {
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetW) sample *= 2
                wm.getWallpaperFile(android.app.WallpaperManager.FLAG_SYSTEM)?.use { file ->
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    BitmapFactory.decodeFileDescriptor(file.fileDescriptor, null, opts)?.let { return it }
                }
            }
        }
        // Android draws its own static wallpapers as an image wallpaper, and the only picture of
        // one an app may read is the wallpaper's preview thumbnail.
        val thumb = runCatching { wm.wallpaperInfo?.loadThumbnail(context.packageManager) }.getOrNull()
        drawableStill(thumb, targetW)?.let { return it }
        return drawableStill(runCatching { wm.drawable }.getOrNull(), targetW)
    }

    /** A wallpaper picture painted small into a bitmap, so only the strip it feeds stays in memory. */
    private fun drawableStill(drawable: android.graphics.drawable.Drawable?, targetW: Int): Bitmap? {
        if (drawable == null) return null
        val dw = drawable.intrinsicWidth
        val dh = drawable.intrinsicHeight
        if (dw <= 1 || dh <= 1) return null
        val k = (targetW.toFloat() / dw).coerceIn(0.05f, 1f)
        val bmp = Bitmap.createBitmap(max(1, (dw * k).roundToInt()), max(1, (dh * k).roundToInt()),
            Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, bmp.width, bmp.height)
        drawable.draw(Canvas(bmp))
        return bmp
    }

    /**
     * Battery + network (and optionally the time), right-aligned at [rightEdge].
     * Shared by the idle pill and the compact music pill, which shortens its music
     * content to make room for this readout. Returns the left edge of what was drawn.
     */
    private fun drawStatusCluster(canvas: Canvas, rightEdge: Float, cy: Float, alpha: Int, withTime: Boolean = false): Float {
        val s = status
        // Battery: outline, cap, level fill.
        var right = rightEdge
        if (s.battery >= 0) {
            val bw = dp(21f); val bh = dp(10.5f)
            val l = right - bw - dp(2f)
            arcRect.set(l, cy - bh / 2f, l + bw, cy + bh / 2f)
            fillPaint.style = Paint.Style.STROKE
            fillPaint.strokeWidth = dp(1.2f)
            fillPaint.color = withAlpha(statusMuted, alpha)
            canvas.drawRoundRect(arcRect, dp(3f), dp(3f), fillPaint)
            fillPaint.style = Paint.Style.FILL
            canvas.drawRoundRect(l + bw + dp(0.6f), cy - dp(2.2f), l + bw + dp(2f), cy + dp(2.2f), dp(1f), dp(1f), fillPaint)
            val level = s.battery.coerceIn(0, 100) / 100f
            val color = when {
                s.charging -> accentSoft
                s.battery <= 15 -> cRed
                else -> statusFg
            }
            fillPaint.color = withAlpha(color, alpha)
            val pad = dp(2.1f)
            canvas.drawRoundRect(l + pad, cy - bh / 2f + pad, l + pad + (bw - pad * 2) * max(0.08f, level), cy + bh / 2f - pad, dp(1.5f), dp(1.5f), fillPaint)
            if (s.charging) drawBolt(canvas, l + bw / 2f, cy, dp(8f), withAlpha(baseColor, alpha))
            right = l - dp(7f)
        }
        // Network: wifi fan or four signal bars; a dim "x" style empty bars when offline.
        if (s.wifi) {
            ringPaint.strokeWidth = dp(1.6f)
            val ox = right - dp(7f); val oy = cy + dp(4.5f)
            for (i in 1..3) {
                val rr = dp(3.2f) * i
                val lit = s.bars >= i + 1 || (i == 1 && s.bars >= 0)
                ringPaint.color = withAlpha(if (lit) statusFg else statusOff, alpha)
                arcRect.set(ox - rr, oy - rr, ox + rr, oy + rr)
                canvas.drawArc(arcRect, 225f, 90f, false, ringPaint)
            }
            fillPaint.color = withAlpha(statusFg, alpha)
            canvas.drawCircle(ox, oy - dp(0.4f), dp(1.3f), fillPaint)
            right -= dp(24f)
        } else {
            val bw = dp(2.6f); val gap = dp(1.5f)
            for (i in 0 until 4) {
                val l = right - (4 - i) * (bw + gap)
                val bh = dp(3.5f) + i * dp(2.2f)
                fillPaint.color = withAlpha(if (s.bars > i) statusFg else statusOff, alpha)
                canvas.drawRoundRect(l, cy + dp(5f) - bh, l + bw, cy + dp(5f), dp(1f), dp(1f), fillPaint)
            }
            right -= 4 * (bw + gap) + dp(7f)
        }
        if (withTime && s.time.isNotEmpty()) {
            statusPaint.color = withAlpha(statusFg, alpha)
            val w = statusPaint.measureText(s.time)
            canvas.drawText(s.time, right - w, cy + statusPaint.textSize * 0.36f, statusPaint)
            right -= w + dp(10f)
        }
        return right
    }

    /** Soft wash of the app's colour (WhatsApp green, Spotify green, YouTube red...). */
    private fun drawGlow(canvas: Canvas, a: LiveActivity, ea: Float) {
        val color = cFg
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
        haloPaint.shader = shader
        haloPaint.alpha = (255 * ea).toInt()
        canvas.drawRect(rect, haloPaint)
        haloPaint.shader = null
        haloPaint.alpha = 255
    }

    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var sheenShader: LinearGradient? = null

    private fun drawSheen(canvas: Canvas, r: Float) {
        if (sheenStart == 0L) return
        val t = (SystemClock.uptimeMillis() - sheenStart).toFloat() / SHEEN_MS
        if (t < 0f || t > 1f) return
        val band = dp(60f)
        val shader = sheenShader ?: LinearGradient(
            0f, 0f, band, 0f,
            intArrayOf(Color.TRANSPARENT, Color.argb(46, 255, 255, 255), Color.TRANSPARENT),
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

    private fun drawCompact(canvas: Canvas, a: LiveActivity, alpha: Int) {
        if (a.mode == IslandMode.LIVE && a.scoreboard != null) { drawScoreCompact(canvas, a.scoreboard, alpha); return }
        val cy = rect.centerY()
        val s = dp(22f)
        val l = rect.left + dp(10f)
        // A new glyph or icon for the same activity replaces the old one with a small
        // scale-and-fade (Apple's symbol "replace"), never a hard swap.
        val swap = leadingSwap(a)
        val leadAlpha = if (swap < 1f) (alpha * swap).toInt() else alpha
        if (swap < 1f) { canvas.save(); val k = .6f + .4f * swap; canvas.scale(k, k, l + s / 2, cy) }
        when (a.mode) {
            IslandMode.MUSIC -> if (usesDots(a)) {
                advanceDots(a)
                compactDots.drawRecord(canvas, fillPaint, l + s / 2, cy, s / 2 + dp(1.5f), a.isPlaying, leadAlpha)
            } else drawArtwork(canvas, a, l, cy - s / 2, s, dp(6f), leadAlpha)
            IslandMode.CALL -> {
                fillPaint.color = withAlpha(if (apple) AppStyle.GREEN else cMuted, leadAlpha)
                canvas.drawCircle(l + s / 2, cy, s / 2, fillPaint)
                drawPhone(canvas, l + s / 2, cy, dp(13f), leadAlpha, false)
            }
            IslandMode.CHARGING -> drawBolt(canvas, l + s / 2, cy, dp(14f), withAlpha(cGreen, leadAlpha))
            IslandMode.RINGER -> {
                val c = withAlpha(if (a.ringer == RingerState.SILENT) SILENT_RED else DND_PURPLE, leadAlpha)
                if (a.ringer == RingerState.SILENT) { drawBell(canvas, l + s / 2, cy, dp(17f), c); drawSlash(canvas, l + s / 2, cy, dp(17f), c, 1f) }
                else drawCrescent(canvas, l + s / 2, cy, dp(17f), c)
            }
            IslandMode.ALARM -> drawAlarmGlyph(canvas, l + s / 2, cy, dp(16f), withAlpha(ALARM, leadAlpha))
            IslandMode.RECORDING -> {
                // A red recording dot that breathes, like the iPhone's screen-recording indicator.
                fillPaint.color = withAlpha(REC_RED, pulse(leadAlpha))
                canvas.drawCircle(l + s / 2, cy, dp(6.5f), fillPaint)
            }
            IslandMode.LIVE -> a.glyph?.let { IslandGlyphs.draw(canvas, it, l + s / 2, cy, dp(17f), withAlpha(liveTint(a), leadAlpha)) }
                ?: run {
                    val img = a.appIcon ?: a.artwork
                    if (img != null) drawImage(canvas, img, l, cy - s / 2, s, s / 2, leadAlpha) else drawLetterTile(canvas, a, l, cy - s / 2, s, s / 2, leadAlpha)
                }
            IslandMode.NAVIGATION -> {
                val turn = NavigationStep.turnOf(a.title, a.subtitle)
                val img = a.appIcon
                if (turn != null || img == null) drawTurnArrow(canvas, turn ?: Turn.STRAIGHT, l + s / 2, cy, dp(20f), withAlpha(navTint(a), leadAlpha))
                else drawImage(canvas, img, l, cy - s / 2, s, s / 2, leadAlpha)
            }
            IslandMode.EVENT, IslandMode.TORCH, IslandMode.SLEEP -> {
                val glyph = when (a.mode) { IslandMode.TORCH -> Glyph.TORCH; IslandMode.SLEEP -> Glyph.MOON; else -> a.glyph ?: Glyph.ALARM }
                IslandGlyphs.draw(canvas, glyph, l + s / 2, cy, dp(17f), withAlpha(a.accent, leadAlpha))
            }
            else -> {
                val img = a.artwork ?: a.appIcon
                if (img != null) drawImage(canvas, img, l, cy - s / 2, s, s / 2, leadAlpha)
                else drawLetterTile(canvas, a, l, cy - s / 2, s, s / 2, leadAlpha)
            }
        }
        if (swap < 1f) canvas.restore()
        val right = rect.right - dp(10f)
        // Text on the right never runs in behind the camera (narrow "small island" pills too).
        val roomRight = cameraKeepOut()?.let { right - it.second }?.takeIf { it < rect.width() } ?: rect.width() / 2f - dp(24f)
        when (a.mode) {
            IslandMode.RINGER -> text(canvas, a.title, right, cy + dp(4.5f), roomRight, smallPaint,
                if (a.ringer == RingerState.SILENT) SILENT_RED else DND_PURPLE, alpha, alignRight = true)
            IslandMode.MUSIC -> {
                // Artwork and waveform flank the camera, matching the SwiftUI compact layout.
                if (usesDots(a)) compactDots.drawMeter(canvas, fillPaint, right - dp(22f), cy, dp(22f), dp(17f), 4, 7,
                    userAccent ?: waveColor, waveS.value, alpha)
                else drawWave(canvas, right - dp(20f), cy, dp(20f), dp(14f), artTint(a), waveS.value, alpha)
            }
            IslandMode.CALL -> {
                val t = a.chronometerText()
                when {
                    a.callState == CallState.CALLING ->
                        text(canvas, callingLabel(), right, cy + dp(4.5f), min(dp(90f), roomRight), smallPaint, callTint, pulse(alpha), alignRight = true)
                    t != null && smallPaint.measureText(t) <= roomRight ->
                        rolling(canvas, "call", t, right, cy + dp(4.5f), smallPaint, callTint, alpha, alignRight = true)
                    t != null -> drawWave(canvas, right - dp(20f), cy, dp(20f), dp(12f), callTint, true, alpha)
                    else -> drawWave(canvas, right - dp(20f), cy, dp(20f), dp(12f), callTint, true, alpha)
                }
            }
            IslandMode.TORCH -> {
                val level = a.progress
                if (level != null && smallPaint.measureText("100%") <= roomRight)
                    rolling(canvas, "torch-c", "${IslandSignals.percent(level)}%", right, cy + dp(4.5f), smallPaint, a.accent, alpha, alignRight = true)
                else text(canvas, if (level != null) "${IslandSignals.percent(level)}%" else context.getString(R.string.torch_on),
                    right, cy + dp(4.5f), roomRight, smallPaint, a.accent, alpha, alignRight = true)
            }
            IslandMode.DOWNLOAD -> {
                val fraction = levelS.value
                drawMiniProgress(canvas, right - dp(9f), cy, dp(8.5f), fraction, alpha)
                // The number only shows when it fits beside the camera; the ring alone says enough.
                val percent = "${IslandSignals.percent(a.progress ?: 0f)}%"
                if (smallPaint.measureText("100%") <= roomRight - dp(24f))
                    rolling(canvas, "download", percent, right - dp(24f), cy + dp(4.5f),
                        smallPaint, cFg, alpha, alignRight = true)
            }
            IslandMode.ALARM -> fadeText(canvas, a, 0, a.title, right, cy + dp(4.5f), roomRight, smallPaint, ALARM, alpha, alignRight = true)
            IslandMode.NAVIGATION -> {
                // Distance to the turn, as iOS Maps shows beside the camera.
                val step = NavigationStep.parse(a.title, a.subtitle)
                val label = a.shortText ?: step.distance ?: step.instruction
                if (smallPaint.measureText(label) <= roomRight) rolling(canvas, "nav", label, right, cy + dp(4.5f), smallPaint, cFg, alpha, alignRight = true)
                else text(canvas, label, right, cy + dp(4.5f), roomRight, smallPaint, cFg, alpha, alignRight = true)
            }
            IslandMode.RECORDING -> a.chronometerText()?.let {
                rolling(canvas, "rec", it, right, cy + dp(4.5f), smallPaint, REC_RED, alpha, alignRight = true)
            }
            IslandMode.LIVE -> {
                // The status chip ("5 min", "2–1"), else a progress ring, else the title.
                val short = a.shortText ?: if (a.glyph == Glyph.HOTSPOT) context.getString(R.string.live_hotspot_short) else null
                val progress = a.progress
                when {
                    short != null && smallPaint.measureText(short) <= roomRight ->
                        rolling(canvas, "live", short, right, cy + dp(4.5f), smallPaint, liveTint(a), alpha, alignRight = true)
                    progress != null -> drawMiniProgress(canvas, right - dp(9f), cy, dp(8.5f), progress, alpha)
                    else -> fadeText(canvas, a, 0, a.title, right, cy + dp(4.5f), roomRight, smallPaint, cFg, alpha, alignRight = true)
                }
            }
            else -> {
                val label = a.chronometerText() ?: a.title
                text(canvas, label, right, cy + dp(4.5f), roomRight, smallPaint, cFg, alpha, alignRight = true)
            }
        }
    }

    private fun drawMusicExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        if (showsDrive(a)) { drawMusicDrive(canvas, a, alpha, late); return }
        val pad = dp(16f)
        val l = rect.left + pad
        val t = rect.top + pad
        val rr = rect.right - pad
        val art = dp(56f)
        if (usesDots(a)) {
            // The record spins inside its ring of bouncing dots.
            advanceDots(a)
            val acx = l + art / 2f
            val acy = t + art / 2f
            DrawProfile.span("record") {
            cardDots.drawRing(canvas, fillPaint, acx, acy, dp(23.5f), dp(2.6f), dp(1.05f), 3, userAccent ?: a.accent, a.isPlaying, alpha)
            cardDots.drawRecord(canvas, fillPaint, acx, acy, dp(21.5f), a.isPlaying, alpha)
            }
        } else drawArtwork(canvas, a, l, t, art, concentric(pad, art), alpha)
        musicArtHit.set(l - dp(6f), t - dp(6f), l + art + dp(6f), t + art + dp(6f))
        val tx = l + art + dp(12f)
        val waveW = dp(24f)
        if (usesDots(a)) cardDots.drawMeter(canvas, fillPaint, rr - waveW, t + dp(20f), waveW, dp(20f), 5, 7,
            userAccent ?: waveColor, waveS.value, alpha)
        else drawWave(canvas, rr - waveW, t + dp(20f), waveW, dp(18f), artTint(a), waveS.value, alpha)
        fadeText(canvas, a, 0, a.title, tx, t + dp(25f), rr - waveW - dp(12f) - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, t + dp(46f), rr - tx, bodyPaint, GREY, alpha)

        // Progress (fades in a beat after the header, so the open doesn't pop all at once)
        barY = rect.top + dp(108f)
        val pos = if (seeking) (a.durationMs * seekFraction).toLong() else a.livePositionMs()
        val elapsed = formatDuration(pos)
        val remaining = "-" + formatDuration((a.durationMs - pos).coerceAtLeast(0L))
        barLeft = l + dp(44f)
        barRight = rr - dp(48f)
        if (showsMediaAction(IslandBus.MEDIA_SEEK)) {
            rolling(canvas, "elapsed", elapsed, l, barY + dp(4f), smallPaint, GREY, late, travel = .4f)
            rolling(canvas, "remaining", remaining, rr, barY + dp(4f), smallPaint, GREY, late, alignRight = true, travel = .4f)
            val fraction = if (a.durationMs > 0L) (pos.toFloat() / a.durationMs).coerceIn(0f, 1f) else 0f
            // Steady playback is followed exactly; jumps (seek, next track) glide instead of snapping.
            if (seeking || abs(musicBarS.value - fraction) < .004f || reduceMotion) musicBarS.snap(fraction)
            else { musicBarS.target = fraction; kick() }
            drawBar(canvas, barLeft, barRight, barY, musicBarS.value, userAccent ?: if (apple) Color.WHITE else waveColor, late,
                if (seeking) dp(7f) else dp(4f))
        }

        // Controls
        val cy = rect.top + dp(146f)
        val cx = rect.centerX()
        if (showsMediaAction(IslandBus.MEDIA_PREVIOUS))
            drawSkip(canvas, cx - dp(72f), cy, false, late)
        if (showsMediaAction(IslandBus.MEDIA_TOGGLE))
            drawPlayPause(canvas, cx, cy, a.isPlaying, late)
        if (showsMediaAction(IslandBus.MEDIA_NEXT))
            drawSkip(canvas, cx + dp(72f), cy, true, late)
        // Where the sound plays (Android's output switcher): Apple's AirPlay button, same place.
        val ox = rect.right - dp(34f)
        drawOutputGlyph(canvas, ox, cy, dp(20f), withAlpha(GREY, late))
        musicOutputHit.set(ox - dp(22f), cy - dp(22f), ox + dp(22f), cy + dp(22f))
    }

    /**
     * The night-drive music card: the song over the sky, the scrubber along the top of the
     * dashboard, and the buttons on the glovebox. The radio scrolls the song too.
     */
    private fun drawMusicDrive(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(18f)
        val l = rect.left + pad
        val t = rect.top + dp(16f)
        val rr = rect.right - pad
        val art = dp(44f)
        drawArtwork(canvas, a, l, t, art, concentric(pad, art), alpha)
        musicArtHit.set(l - dp(6f), t - dp(6f), l + art + dp(6f), t + art + dp(6f))
        val tx = l + art + dp(12f)
        val ox = rr - dp(10f)
        val oy = t + art / 2f
        drawOutputGlyph(canvas, ox, oy, dp(20f), withAlpha(Color.WHITE, late * 200 / 255))
        musicOutputHit.set(ox - dp(22f), oy - dp(22f), ox + dp(22f), oy + dp(22f))
        val waveW = dp(20f)
        val wx = ox - dp(22f) - waveW
        drawWave(canvas, wx, t + dp(13f), waveW, dp(16f), artTint(a), waveS.value, alpha)
        fadeText(canvas, a, 0, a.title, tx, t + dp(19f), wx - dp(10f) - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, t + dp(38f), wx - dp(10f) - tx, bodyPaint, Color.argb(220, 220, 210, 235), alpha)

        // Scrubber along the top of the dashboard.
        barY = drive.y(MusicDrive.BAR_Y)
        barLeft = drive.x(MusicDrive.BAR_L)
        barRight = drive.x(MusicDrive.BAR_R)
        val pos = if (seeking) (a.durationMs * seekFraction).toLong() else a.livePositionMs()
        if (showsMediaAction(IslandBus.MEDIA_SEEK)) {
            val above = barY - dp(7f)
            rolling(canvas, "elapsed", formatDuration(pos), barLeft, above, smallPaint, Color.argb(210, 230, 220, 240), late, travel = .4f)
            rolling(canvas, "remaining", "-" + formatDuration((a.durationMs - pos).coerceAtLeast(0L)), barRight, above, smallPaint,
                Color.argb(210, 230, 220, 240), late, alignRight = true, travel = .4f)
            val fraction = if (a.durationMs > 0L) (pos.toFloat() / a.durationMs).coerceIn(0f, 1f) else 0f
            if (seeking || abs(musicBarS.value - fraction) < .004f || reduceMotion) musicBarS.snap(fraction)
            else { musicBarS.target = fraction; kick() }
            drawBar(canvas, barLeft, barRight, barY, musicBarS.value, userAccent ?: Color.rgb(255, 150, 92), late,
                if (seeking) dp(6f) else dp(3.5f))
        }

        // Buttons on the glovebox, a little smaller than the plain card's.
        val cy = drive.y(MusicDrive.CONTROLS_Y)
        val gap = drive.len(MusicDrive.CONTROLS_GAP)
        val cx = drive.x(MusicDrive.CONTROLS_X)
        val hit = max(gap / 2f, dp(22f))
        fun button(x: Float, cmd: String, draw: () -> Unit) {
            if (!showsMediaAction(cmd)) return
            canvas.save()
            canvas.scale(.72f, .72f, x, cy)
            draw()
            canvas.restore()
            driveHits.add(RectF(x - hit, cy - dp(22f), x + hit, cy + dp(22f)) to cmd)
        }
        button(cx - gap, IslandBus.MEDIA_PREVIOUS) { drawSkip(canvas, cx - gap, cy, false, late) }
        button(cx, IslandBus.MEDIA_TOGGLE) { drawPlayPause(canvas, cx, cy, a.isPlaying, late) }
        button(cx + gap, IslandBus.MEDIA_NEXT) { drawSkip(canvas, cx + gap, cy, true, late) }
    }

    private val outputPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val outputTri = Path()

    /** Speaker-to-screen output glyph: a triangle under nested arcs, like AirPlay audio. */
    private fun drawOutputGlyph(canvas: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        outputPaint.color = color; outputPaint.strokeWidth = s * .09f
        for (k in 0..1) {
            val r = s * (.28f + .2f * k)
            canvas.drawArc(cx - r, cy - r - s * .08f, cx + r, cy + r - s * .08f, 200f, 140f, false, outputPaint)
        }
        fillPaint.color = color
        outputTri.rewind()
        outputTri.moveTo(cx, cy + s * .02f); outputTri.lineTo(cx + s * .26f, cy + s * .42f); outputTri.lineTo(cx - s * .26f, cy + s * .42f); outputTri.close()
        canvas.drawPath(outputTri, fillPaint)
    }

    private fun liveTint(a: LiveActivity) = userAccent ?: if (a.glyph == Glyph.HOTSPOT) AppStyle.GREEN else
        if (ColorUtils.calculateLuminance(a.accent) < 0.12) Color.WHITE else a.accent

    /**
     * Turn-by-turn directions: the next turn's arrow, how far it is, the street, and the ETA.
     */
    /**
     * iOS Maps' Live Activity: the turn arrow on the left, the distance to it big, the instruction
     * under it, and the trip (ETA, distance left) along the bottom.
     */
    private fun drawNavigationExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + dp(16f)
        val arrow = dp(56f)
        val step = NavigationStep.parse(a.title, a.subtitle)
        val img = a.artwork
        when {
            img != null -> drawImage(canvas, img, l, top, arrow, concentric(l - rect.left, arrow), alpha)
            step.turn != null || a.appIcon == null ->
                drawTurnArrow(canvas, step.turn ?: Turn.STRAIGHT, l + arrow / 2, top + arrow / 2, arrow * .82f, withAlpha(navTint(a), alpha))
            else -> drawImage(canvas, a.appIcon, l, top, arrow, concentric(l - rect.left, arrow), alpha)
        }
        val tx = l + arrow + dp(16f)
        fadeText(canvas, a, 0, step.distance ?: step.instruction, tx, top + dp(26f), rr - tx, bigPaint, Color.WHITE, alpha)
        if (step.distance != null) fadeText(canvas, a, 1, step.instruction, tx, top + dp(48f), rr - tx, bodyPaint, GREY, alpha)
        val bottom = rect.bottom - dp(20f)
        if (a.detail.isNotBlank()) text(canvas, a.detail, l, bottom, rr - l - dp(70f), smallPaint, cFg, late)
        text(canvas, a.appLabel, rr, bottom, dp(70f), smallPaint, GREY, late, alignRight = true)
    }

    /** Maps arrows are white on iOS; the Nothing look keeps its monochrome foreground. */
    private fun navTint(a: LiveActivity) = if (apple) Color.WHITE else cFg

    /** A rounded Maps-style manoeuvre arrow: the stem comes up from below and bends the way you turn. */
    private fun drawTurnArrow(canvas: Canvas, turn: Turn, cx: Float, cy: Float, size: Float, color: Int) {
        val w = size * .13f
        ringPaint.strokeWidth = w
        ringPaint.color = color
        ringPaint.strokeJoin = Paint.Join.ROUND
        fillPaint.color = color
        val bottom = cy + size * .46f
        val head = size * .2f
        iconPath.reset()
        fun headAt(x: Float, y: Float, angle: Double) {
            val c = kotlin.math.cos(angle).toFloat(); val sn = kotlin.math.sin(angle).toFloat()
            // Tip at (x, y) pointing along angle; base sits back by the head length.
            val bx = x - c * head; val by = y - sn * head
            arrowHead.reset()
            arrowHead.moveTo(x + c * w * .3f, y + sn * w * .3f)
            arrowHead.lineTo(bx - sn * head * .85f, by + c * head * .85f)
            arrowHead.lineTo(bx + sn * head * .85f, by - c * head * .85f)
            arrowHead.close()
            canvas.drawPath(arrowHead, fillPaint)
        }
        val up = -Math.PI / 2
        when (turn) {
            Turn.STRAIGHT -> {
                iconPath.moveTo(cx, bottom); iconPath.lineTo(cx, cy - size * .26f)
                canvas.drawPath(iconPath, ringPaint); headAt(cx, cy - size * .46f, up)
            }
            Turn.LEFT, Turn.RIGHT -> {
                val d = if (turn == Turn.RIGHT) 1f else -1f
                val sx = cx - d * size * .16f
                iconPath.moveTo(sx, bottom); iconPath.lineTo(sx, cy)
                iconPath.quadTo(sx, cy - size * .2f, sx + d * size * .2f, cy - size * .2f)
                iconPath.lineTo(cx + d * size * .2f, cy - size * .2f)
                canvas.drawPath(iconPath, ringPaint); headAt(cx + d * size * .44f, cy - size * .2f, if (d > 0) 0.0 else Math.PI)
            }
            Turn.SLIGHT_LEFT, Turn.SLIGHT_RIGHT, Turn.SHARP_LEFT, Turn.SHARP_RIGHT -> {
                val d = if (turn == Turn.SLIGHT_RIGHT || turn == Turn.SHARP_RIGHT) 1f else -1f
                val sharp = turn == Turn.SHARP_LEFT || turn == Turn.SHARP_RIGHT
                val sx = cx - d * size * .1f
                val ang = if (sharp) (if (d > 0) Math.PI / 4 else Math.PI * 3 / 4) else (if (d > 0) -Math.PI / 4 else -Math.PI * 3 / 4)
                val len = size * .3f
                val ex = sx + kotlin.math.cos(ang).toFloat() * len; val ey = cy - size * .02f + kotlin.math.sin(ang).toFloat() * len
                iconPath.moveTo(sx, bottom); iconPath.lineTo(sx, cy - size * .02f); iconPath.lineTo(ex, ey)
                canvas.drawPath(iconPath, ringPaint)
                headAt(ex + kotlin.math.cos(ang).toFloat() * head * .9f, ey + kotlin.math.sin(ang).toFloat() * head * .9f, ang)
            }
            Turn.U_TURN -> {
                val r = size * .17f
                val rx = cx + size * .17f; val lx = rx - 2 * r
                iconPath.moveTo(rx, bottom); iconPath.lineTo(rx, cy - size * .1f)
                arcRect.set(lx, cy - size * .1f - r, rx, cy - size * .1f + r)
                iconPath.arcTo(arcRect, 0f, -180f)
                iconPath.lineTo(lx, cy + size * .14f)
                canvas.drawPath(iconPath, ringPaint); headAt(lx, cy + size * .36f, Math.PI / 2)
            }
            Turn.ROUNDABOUT -> {
                // The ring, entered from below and left by the exit you take (straight on).
                val r = size * .16f
                val ry = cy + size * .04f
                canvas.drawCircle(cx, ry, r, ringPaint)
                iconPath.moveTo(cx, bottom); iconPath.lineTo(cx, ry + r)
                iconPath.moveTo(cx, ry - r); iconPath.lineTo(cx, cy - size * .26f)
                canvas.drawPath(iconPath, ringPaint); headAt(cx, cy - size * .46f, up)
            }
            Turn.ARRIVE -> {
                // A destination flag on its pole.
                iconPath.moveTo(cx - size * .16f, bottom); iconPath.lineTo(cx - size * .16f, cy - size * .42f)
                canvas.drawPath(iconPath, ringPaint)
                arrowHead.reset()
                arrowHead.moveTo(cx - size * .16f, cy - size * .44f)
                arrowHead.lineTo(cx + size * .3f, cy - size * .28f)
                arrowHead.lineTo(cx - size * .16f, cy - size * .1f)
                arrowHead.close()
                canvas.drawPath(arrowHead, fillPaint)
            }
        }
        ringPaint.strokeJoin = Paint.Join.MITER
    }

    /**
     * A live trip, order, score or flight: who and what at the top, the status chip on the right,
     * a picture (the driver, the car, the teams) when the app gives one, the trip's progress with
     * a marker riding along it, and the app's own buttons.
     */
    private fun drawLiveExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        a.scoreboard?.let { drawScoreExpanded(canvas, a, it, alpha, late); return }
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + dp(16f)
        val tint = liveTint(a)
        val icon = dp(20f)
        val glyph = a.glyph
        if (glyph != null) IslandGlyphs.draw(canvas, glyph, l + icon / 2, top + icon / 2, icon, withAlpha(tint, alpha))
        else a.appIcon?.let { drawImage(canvas, it, l, top, icon, icon / 2, alpha) }
        text(canvas, a.appLabel, l + icon + dp(8f), top + dp(14.5f), rr - l - icon - dp(90f), smallPaint, GREY, alpha)
        val chip = a.shortText ?: if (glyph == Glyph.HOTSPOT) context.getString(R.string.live_hotspot_short) else null
        chip?.let { rolling(canvas, "live-x", it, rr, top + dp(15f), titlePaint, tint, alpha, alignRight = true) }
        val pic = a.artwork?.takeIf { it !== a.appIcon }
        val picS = dp(46f)
        val textR = if (pic != null) rr - picS - dp(12f) else rr
        if (pic != null) drawImage(canvas, pic, rr - picS, top + dp(26f), picS, dp(12f), alpha)
        fadeText(canvas, a, 0, a.title, l, top + dp(46f), textR - l, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, l, top + dp(66f), textR - l, bodyPaint, GREY, alpha)
        var y = top + dp(LIVE_BASE_DP - 18f)
        if (a.detail.isNotBlank()) {
            text(canvas, a.detail, l, y + dp(4f), rr - l, smallPaint, cFg, late); y += dp(18f)
        }
        a.progress?.let { fraction ->
            val barY = y + dp(10f)
            drawBar(canvas, l, rr, barY, fraction, tint, late, dp(5f))
            // The marker rides the bar, like the car on a ride's route.
            val mx = l + (rr - l) * fraction.coerceIn(0f, 1f)
            fillPaint.color = withAlpha(Color.BLACK, late)
            canvas.drawCircle(mx, barY, dp(8f), fillPaint)
            fillPaint.color = withAlpha(tint, late)
            canvas.drawCircle(mx, barY, dp(5.5f), fillPaint)
            y += dp(26f)
        }
        if (visibleActions(a).isNotEmpty()) drawActions(canvas, a, l, y + dp(4f), rr, late)
    }

    // ---------------------------------------------------------------- scoreboard (two teams)

    private fun scoreHeight(a: LiveActivity, b: Scoreboard): Float =
        dp(SCORE_BASE_DP) + (if (b.chase != null) dp(SCORE_CHASE_DP) else 0f) +
            (if (b.summary.isNotBlank()) dp(SCORE_SUMMARY_DP) else 0f) + (if (features.pixelScenes) dp(34f) else 0f) + (if (visibleActions(a).isNotEmpty()) dp(52f) else 0f)

    /** A team's colour on the black island: Apple keeps team colours (lifted if too dark); Nothing stays monochrome. */
    private fun teamColor(t: Scoreboard.Team): Int {
        if (!apple) return NOTHING_BADGE
        val c = t.tint
        return if (Scoreboard.brightness(c) < 0.22f) ColorUtils.blendARGB(c, Color.WHITE, 0.28f) else c
    }

    /** Flag colours for known teams, drawn as simple horizontal bands inside the badge. */
    private fun flagBands(abbr: String): List<Int>? = when (abbr.substringBefore('-').uppercase()) {
        "IND" -> listOf(0xFF138808.toInt(), 0xFFFFFFFF.toInt(), 0xFF000080.toInt())
        "AUS" -> listOf(0xFF00247D.toInt(), 0xFFFFFFFF.toInt())
        "ENG" -> listOf(0xFFCF142B.toInt(), 0xFFFFFFFF.toInt())
        "PAK" -> listOf(0xFF01411C.toInt(), 0xFFFFFFFF.toInt())
        "SA"  -> listOf(0xFF007A4D.toInt(), 0xFF001489.toInt(), 0xFFDE3831.toInt())
        "NZ"  -> listOf(0xFF00247D.toInt(), 0xFFFFFFFF.toInt(), 0xFFC8102E.toInt())
        "SL"  -> listOf(0xFFFFB81C.toInt(), 0xFF8D153A.toInt(), 0xFF00534E.toInt())
        "BAN" -> listOf(0xFF006A4E.toInt(), 0xFFF42A41.toInt())
        "WI"  -> listOf(0xFF7B3F00.toInt(), 0xFFFFD100.toInt())
        "AFG" -> listOf(0xFF000000.toInt(), 0xFFD32011.toInt(), 0xFF00A651.toInt())
        "ZIM" -> listOf(0xFF004200.toInt(), 0xFFFFFF00.toInt(), 0xFFC8102E.toInt())
        "IRE" -> listOf(0xFF169B62.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF883E.toInt())
        else -> null
    }

    /** The round team badge with flag-inspired bands and a subtle inner ring for depth. */
    private fun drawTeamBadge(canvas: Canvas, t: Scoreboard.Team, cx: Float, cy: Float, d: Float, alpha: Int) {
        val c = teamColor(t)
        val r = d / 2f
        val bands = if (apple) flagBands(t.code) else null
        if (bands != null && bands.size >= 2) {
            val bandH = d / bands.size
            val saveCount = canvas.save()
            val clipPath = flagClipPath
            clipPath.reset()
            clipPath.addCircle(cx, cy, r, Path.Direction.CW)
            canvas.clipPath(clipPath)
            for (i in bands.indices) {
                fillPaint.color = withAlpha(bands[i], alpha)
                canvas.drawRect(cx - r, cy - r + i * bandH, cx + r, cy - r + (i + 1) * bandH, fillPaint)
            }
            canvas.restoreToCount(saveCount)
        } else {
            fillPaint.color = withAlpha(c, alpha)
            canvas.drawCircle(cx, cy, r, fillPaint)
        }
        ringPaint.strokeWidth = max(dp(0.8f), d * 0.04f)
        ringPaint.color = withAlpha(if (apple) Color.argb(50, 255, 255, 255) else c, alpha)
        canvas.drawCircle(cx, cy, r - ringPaint.strokeWidth / 2f, ringPaint)
        val code = t.code
        letterPaint.textSize = d * when (code.length) { 1, 2 -> .4f; 3 -> .32f; else -> .26f }
        val light = apple && (bands != null || Scoreboard.brightness(c) > .62f)
        letterPaint.color = withAlpha(if (!apple) cFg else if (light) Color.BLACK else Color.WHITE, alpha)
        val textY = cy - (letterPaint.ascent() + letterPaint.descent()) / 2f
        if (bands != null) {
            fillPaint.color = withAlpha(Color.argb(160, 0, 0, 0), alpha)
            canvas.drawRect(cx - r, textY + letterPaint.ascent() - dp(1f), cx + r, textY + letterPaint.descent() + dp(1f), fillPaint)
        }
        canvas.drawText(code, cx, textY, letterPaint)
    }

    private val flagClipPath = Path()

    /** Pulsing glow ring around the batting team's badge, like an iOS sports Live Activity. */
    private fun drawBattingGlow(canvas: Canvas, t: Scoreboard.Team, cx: Float, cy: Float, d: Float, alpha: Int) {
        if (!apple) return
        val now = SystemClock.uptimeMillis()
        val phase = (now % 1800L) / 1800f
        val breathe = 0.5f + 0.5f * sin(phase * 2f * PI.toFloat())
        val glowR = d / 2f + dp(3f) + dp(2.5f) * breathe
        val glowA = (alpha * (0.18f + 0.16f * breathe)).toInt().coerceIn(0, 255)
        ringPaint.strokeWidth = dp(2f)
        ringPaint.color = withAlpha(teamColor(t), glowA)
        canvas.drawCircle(cx, cy, glowR, ringPaint)
    }

    /** The side that is not batting reads a step quieter, so who is batting shows at a glance. */
    private fun scoreAlpha(b: Scoreboard, t: Scoreboard.Team, alpha: Int) =
        if (b.batting != null && !t.batting && b.live) (alpha * .62f).toInt() else alpha

    /**
     * The small island for a match, like an iPhone sports Live Activity: one team's badge and runs
     * left of the camera, the other's runs and badge right of it.
     */
    private fun drawScoreCompact(canvas: Canvas, b: Scoreboard, alpha: Int) {
        val cy = rect.centerY()
        val d = min(dp(26f), rect.height() - dp(12f))
        val inset = (rect.height() - d) / 2f
        val l = rect.left + inset
        val r = rect.right - inset
        val keep = cameraKeepOut()
        val midL = keep?.first ?: (rect.centerX() - dp(10f))
        val midR = keep?.second ?: (rect.centerX() + dp(10f))
        val gap = dp(6f)
        if (b.home.batting && b.live) drawBattingGlow(canvas, b.home, l + d / 2f, cy, d, alpha)
        if (b.away.batting && b.live) drawBattingGlow(canvas, b.away, r - d / 2f, cy, d, alpha)
        drawTeamBadge(canvas, b.home, l + d / 2f, cy, d, alpha)
        drawTeamBadge(canvas, b.away, r - d / 2f, cy, d, alpha)
        compactScore(canvas, "cric-h", b, b.home, l + d + gap, midL - (l + d + gap), cy, alpha, alignRight = false)
        compactScore(canvas, "cric-a", b, b.away, r - d - gap, (r - d - gap) - midR, cy, alpha, alignRight = true)
    }

    private fun compactScore(canvas: Canvas, slot: String, b: Scoreboard, t: Scoreboard.Team, x: Float, room: Float, cy: Float,
                             alpha: Int, alignRight: Boolean) {
        if (room <= dp(8f)) return
        val baseline = cy + dp(4f)
        if (t.score.isBlank()) {
            val yet = context.getString(R.string.score_yet_to_bat)
            text(canvas, if (smallPaint.measureText(yet) <= room) yet else "–", x, baseline, room, smallPaint, GREY, alpha, alignRight)
            return
        }
        val a = scoreAlpha(b, t, alpha)
        // Clean, prominent score like an iOS sports live activity: bold, readable, no clutter.
        if (compactScorePaint.measureText(t.score) <= room) rolling(canvas, slot, t.score, x, baseline, compactScorePaint, cFg, a, alignRight)
        else text(canvas, t.score, x, baseline, room, compactScorePaint, cFg, a, alignRight)
    }

    /**
     * The open island for a match: the league and a LIVE badge on top, then both teams facing each
     * other (badge, code, runs, overs) with the target between them, the chase bar and one line
     * about the match.
     */
    private fun drawScoreExpanded(canvas: Canvas, a: LiveActivity, b: Scoreboard, alpha: Int, late: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + dp(18f)
        val headY = top + dp(12f)
        // Status first, right-aligned, so the league takes whatever room is left.
        val statusW = if (b.inPlay) {
            val word = context.getString(R.string.score_live)
            val red = if (apple) APPLE_RED else cRed
            val ww = smallPaint.measureText(word)
            text(canvas, word, rr, headY, ww + dp(2f), smallPaint, red, alpha, alignRight = true)
            fillPaint.color = withAlpha(red, pulse(alpha))
            val dotPulse = dp(3.5f) + dp(1.2f) * (0.5f + 0.5f * sin((SystemClock.uptimeMillis() % 1400L) / 1400f * 2f * PI.toFloat()))
            canvas.drawCircle(rr - ww - dp(7f), headY - dp(4f), dotPulse, fillPaint)
            ww + dp(16f)
        } else {
            val word = b.status.ifBlank { a.appLabel }
            text(canvas, word, rr, headY, (rr - l) * .4f, smallPaint, GREY, alpha, alignRight = true)
            min(smallPaint.measureText(word), (rr - l) * .4f) + dp(10f)
        }
        text(canvas, b.league.ifBlank { a.appLabel }, l, headY, rr - l - statusW - dp(8f), smallPaint, GREY, alpha)

        val badge = dp(40f)
        val rowCy = top + dp(56f)
        if (b.home.batting && b.live) drawBattingGlow(canvas, b.home, l + badge / 2f, rowCy, badge, alpha)
        if (b.away.batting && b.live) drawBattingGlow(canvas, b.away, rr - badge / 2f, rowCy, badge, alpha)
        drawTeamBadge(canvas, b.home, l + badge / 2f, rowCy, badge, alpha)
        drawTeamBadge(canvas, b.away, rr - badge / 2f, rowCy, badge, alpha)
        val centreW = dp(64f)
        val colW = (rr - l - centreW) / 2f - badge - dp(10f)
        scoreColumn(canvas, a, "cric-xh", b, b.home, l + badge + dp(10f), rowCy, colW, alpha, alignRight = false)
        scoreColumn(canvas, a, "cric-xa", b, b.away, rr - badge - dp(10f), rowCy, colW, alpha, alignRight = true)

        // Between the teams: the target being chased, else a quiet "vs".
        val cx = rect.centerX()
        val target = b.teams.firstNotNullOfOrNull { it.target }
        if (target != null) {
            val label = context.getString(R.string.score_target)
            val lw = smallPaint.measureText(label)
            text(canvas, label, cx - lw / 2f, rowCy - dp(6f), lw + dp(2f), smallPaint, GREY, alpha, center = true)
            val tv = target.toString()
            val tw = titlePaint.measureText(tv)
            text(canvas, tv, cx - tw / 2f, rowCy + dp(14f), tw + dp(2f), titlePaint, cFg, alpha, center = true)
        } else {
            val vs = context.getString(R.string.score_vs)
            val vw = bodyPaint.measureText(vs)
            text(canvas, vs, cx - vw / 2f, rowCy + dp(5f), vw + dp(2f), bodyPaint, GREY, alpha, center = true)
        }

        var y = top + dp(SCORE_BASE_DP - 30f)
        b.chase?.let { fraction ->
            val bat = b.teams.first { it.target != null }
            drawBar(canvas, l, rr, y + dp(6f), fraction, if (apple) teamColor(bat) else accentSoft, late, dp(4f))
            y += dp(SCORE_CHASE_DP)
        }
        if (b.summary.isNotBlank()) {
            fadeText(canvas, a, 1, b.summary, l, y + dp(16f), rr - l, bodyPaint, cFg, late)
            y += dp(SCORE_SUMMARY_DP)
        }
        if (features.pixelScenes && cricketEventActive()) {
            val elapsed = ((SystemClock.uptimeMillis() - cricketEventAt).toFloat() / CRICKET_EVENT_MS).coerceIn(0f, 1f)
            val eventRect = RectF(l, rect.bottom - dp(31f), rr, rect.bottom - dp(5f))
            pixels.cricket(canvas, eventRect, cricketEvent ?: "FOUR", elapsed, SystemClock.uptimeMillis(), late)
            val label = when (cricketEvent) { "WICKET" -> "WICKET!"; "SIX" -> "SIX!"; else -> "FOUR!" }
            val labelColor = when (cricketEvent) { "WICKET" -> 0xFFFF7468.toInt(); "SIX" -> 0xFFFFD76A.toInt(); else -> 0xFF8FE3A0.toInt() }
            text(canvas, label, rr, eventRect.top - dp(2f), dp(68f), smallPaint, labelColor, late, alignRight = true)
        }
        if (visibleActions(a).isNotEmpty()) drawActions(canvas, a, l, y + dp(6f), rr, late)
    }

    /** One team's column: code (with a dot while batting), runs, then overs and any earlier innings. */
    private fun scoreColumn(canvas: Canvas, a: LiveActivity, slot: String, b: Scoreboard, t: Scoreboard.Team, x: Float, cy: Float,
                            room: Float, alpha: Int, alignRight: Boolean) {
        if (room <= dp(12f)) return
        val codeY = cy - dp(12f)
        val cw = min(smallPaint.measureText(t.abbr), room)
        text(canvas, t.abbr, x, codeY, room, smallPaint, GREY, alpha, alignRight)
        if (t.batting && b.live) {
            // The ball: a small pulsing red dot beside whoever is batting.
            val dx = if (alignRight) x - cw - dp(7f) else x + cw + dp(7f)
            val ballPulse = dp(3f) + dp(0.8f) * (0.5f + 0.5f * sin((SystemClock.uptimeMillis() % 1200L) / 1200f * 2f * PI.toFloat()))
            fillPaint.color = withAlpha(if (apple) BALL_RED else cFg, alpha)
            canvas.drawCircle(dx, codeY - dp(4f), ballPulse, fillPaint)
        }
        val scoreY = cy + dp(13f)
        if (t.score.isBlank()) {
            text(canvas, context.getString(R.string.score_yet_to_bat), x, cy + dp(9f), room, bodyPaint, GREY, alpha, alignRight)
            return
        }
        val sa = scoreAlpha(b, t, alpha)
        // Scores shrink to fit their half rather than lose digits, as iOS scoreboards do.
        val size = scorePaint.textSize
        val w = scorePaint.measureText(t.score)
        if (w > room) scorePaint.textSize = max(size * room / w, size * .6f)
        if (scorePaint.measureText(t.score) <= room) rolling(canvas, slot, t.score, x, scoreY, scorePaint, cFg, sa, alignRight)
        else text(canvas, t.score, x, scoreY, room, scorePaint, cFg, sa, alignRight)
        scorePaint.textSize = size
        val prev = t.previous?.let { "& $it" }
        val sub = listOfNotNull(listOfNotNull(t.overs, prev).joinToString(" · "), prev, t.overs)
            .firstOrNull { it.isNotEmpty() && smallPaint.measureText(it) <= room }
        if (sub != null) text(canvas, sub, x, cy + dp(30f), room, smallPaint, GREY, alpha, alignRight)
    }

    /** Recording the screen or a voice memo: a breathing red dot, the time so far, and Stop. */
    private fun drawRecordingExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(20f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val cy = rect.top + dp(44f)
        val d = dp(44f)
        fillPaint.color = withAlpha(REC_RED, alpha * 50 / 255)
        canvas.drawCircle(l + d / 2, cy, d / 2, fillPaint)
        IslandGlyphs.draw(canvas, a.glyph ?: Glyph.MIC, l + d / 2, cy, d * .5f, withAlpha(REC_RED, alpha))
        fillPaint.color = withAlpha(REC_RED, pulse(alpha))
        canvas.drawCircle(l + d - dp(4f), cy - d / 2 + dp(4f), dp(5f), fillPaint)
        val tx = l + d + dp(14f)
        val clock = a.chronometerText()
        val clockW = if (clock != null) bigPaint.measureText(clock) else 0f
        clock?.let { rolling(canvas, "rec-x", it, rr, cy + dp(12f), bigPaint, REC_RED, alpha, alignRight = true) }
        fadeText(canvas, a, 0, a.title, tx, cy - dp(3f), rr - clockW - dp(12f) - tx, titlePaint, Color.WHITE, alpha)
        text(canvas, a.appLabel, tx, cy + dp(17f), rr - clockW - dp(12f) - tx, bodyPaint, GREY, alpha)
        if (visibleActions(a).isNotEmpty()) drawActions(canvas, a, l, rect.top + dp(88f), rr, late)
    }

    private fun drawMessageExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val t = rect.top + dp(16f)
        val rr = rect.right - pad
        val av = dp(40f)
        drawAvatar(canvas, a, l, t, av, alpha)
        val tx = l + av + dp(12f)
        text(canvas, context.getString(R.string.island_now), rr, t + dp(11f), dp(40f), smallPaint, GREY, alpha, alignRight = true)
        text(canvas, a.appLabel, tx, t + dp(11f), rr - dp(40f) - tx, smallPaint, cFg, alpha)
        fadeText(canvas, a, 0, a.title, tx, t + dp(30f), rr - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, t + dp(48f), rr - tx, bodyPaint, GREY, alpha)
        drawActions(canvas, a, l, rect.top + dp(84f), rr, late)
    }

    /** Medium island: who and what, on one line each. Hold to open the full card with Reply. */
    private fun drawMessageMedium(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val av = rect.height() - dp(20f)
        val l = rect.left + dp(10f)
        val cy = rect.centerY()
        drawAvatar(canvas, a, l, cy - av / 2, av, alpha)
        val tx = l + av + dp(10f)
        val rr = rect.right - dp(18f)
        // The short app name goes on top, where the camera is, and stops before it; the message
        // itself (who, then what) runs along the bottom line, clear of the camera.
        val keep = cameraKeepOut()
        val topRoom = if (keep != null && tx < keep.first) keep.first - tx else rr - tx
        text(canvas, a.appLabel.ifBlank { a.title }, tx, cy - dp(5f), topRoom, smallPaint, GREY, alpha)
        val who = if (a.appLabel.isBlank()) "" else a.title
        val what = a.subtitle
        val y = cy + dp(14f)
        when {
            who.isNotBlank() && what.isNotBlank() -> {
                val whoW = min(titlePaint.measureText(who), (rr - tx) * 0.45f)
                text(canvas, who, tx, y, whoW, titlePaint, Color.WHITE, alpha)
                val gap = dp(6f)
                text(canvas, what, tx + whoW + gap, y, rr - tx - whoW - gap, bodyPaint, GREY, alpha)
            }
            who.isNotBlank() -> text(canvas, who, tx, y, rr - tx, titlePaint, Color.WHITE, alpha)
            else -> text(canvas, what, tx, y, rr - tx, bodyPaint, Color.WHITE, alpha)
        }
    }

    private val callTint: Int get() = if (apple) AppStyle.GREEN else cMuted

    private fun drawCallExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val av = dp(40f)
        val cy = rect.centerY()
        drawAvatar(canvas, a, l, cy - av / 2, av, alpha)
        val decline = findAction(a, "decline", "reject", "hang up", "end", "dismiss")
        val accept = findAction(a, "answer", "accept")
        val btn = dp(36f)
        var buttonsLeft = rr
        // iOS order: red decline on the left, green answer on the far right.
        for ((action, isDecline) in listOf(accept to false, decline to true)) {
            if (action == null) continue
            val x = buttonsLeft - btn
            drawCallButton(canvas, x, cy - btn / 2, btn, if (isDecline) cRed else cGreen, isDecline, alpha)
            actionHits.add(RectF(x, cy - btn / 2, x + btn, cy + btn / 2) to action)
            buttonsLeft = x - dp(12f)
        }
        val tx = l + av + dp(12f)
        val clock = a.chronometerText()
        if (a.callState != CallState.CALLING && clock != null) {
            // App name, then a timer whose digits roll as the seconds tick.
            val prefix = "${a.appLabel} · "
            val prefixWidth = min(smallPaint.measureText(prefix), (buttonsLeft - tx) * .6f)
            text(canvas, prefix, tx, cy - dp(6f), prefixWidth, smallPaint, cMuted, alpha)
            rolling(canvas, "call-x", clock, tx + prefixWidth, cy - dp(6f), smallPaint, if (apple) AppStyle.GREEN else cFg, alpha)
        } else {
            val sub = if (a.callState == CallState.CALLING) "${a.appLabel} · ${callingLabel()}" else a.subtitle.ifBlank { a.appLabel }
            val subAlpha = if (a.callState == CallState.CALLING) pulse(alpha) else alpha
            // Incoming: the number's label ("mobile") is a quiet caption above the name.
            val subColor = if (a.callState == CallState.INCOMING) GREY else cFg
            text(canvas, sub, tx, cy - dp(6f), buttonsLeft - tx, smallPaint, subColor, subAlpha)
        }
        fadeText(canvas, a, 0, a.title, tx, cy + dp(14f), buttonsLeft - tx, titlePaint, Color.WHITE, alpha)
    }

    private fun drawGenericExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val s = dp(40f)
        val cy = rect.centerY()
        val img = a.artwork ?: a.appIcon
        if (img != null) drawImage(canvas, img, l, cy - s / 2, s, dp(12f), alpha)
        else drawLetterTile(canvas, a, l, cy - s / 2, s, dp(12f), alpha)
        val tx = l + s + dp(14f)
        val clock = a.chronometerText()
        if (clock != null) {
            text(canvas, clock, rr, cy + dp(10f), dp(140f), bigPaint, cFg, alpha, alignRight = true)
            fadeText(canvas, a, 0, a.title, tx, cy - dp(3f), rr - dp(120f) - tx, titlePaint, Color.WHITE, alpha)
            text(canvas, a.appLabel, tx, cy + dp(16f), rr - dp(120f) - tx, bodyPaint, GREY, alpha)
        } else {
            fadeText(canvas, a, 0, a.title, tx, cy - dp(3f), rr - tx, titlePaint, Color.WHITE, alpha)
            fadeText(canvas, a, 1, a.subtitle.ifBlank { a.appLabel }, tx, cy + dp(16f), rr - tx, bodyPaint, GREY, alpha)
        }
    }

    private fun drawChargingExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val cy = rect.centerY()
        val l = rect.left + dp(16f)
        val rr = rect.right - dp(16f)
        drawBolt(canvas, l + dp(9f), cy, dp(18f), withAlpha(cGreen, alpha))
        text(canvas, context.getString(R.string.island_charging), l + dp(26f), cy + dp(6f), dp(140f), titlePaint, Color.WHITE, alpha)
        // Battery pill
        val bw = dp(34f)
        val bh = dp(16f)
        var bl = rr - bw
        val level = a.title.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 100) ?: 50
        val levelColor = if (!apple) cMuted else if (level <= 20) APPLE_RED else AppStyle.GREEN
        if (features.pixelScenes && !reduceMotion) {
            // A pixel battery filling column by column, with a spark running through the charge.
            bl = pixels.battery(canvas, rr, cy, dp(16f), level, SystemClock.uptimeMillis(),
                if (level <= 20) APPLE_RED else AppStyle.GREEN, alpha)
        } else {
            fillPaint.color = withAlpha(Color.WHITE, alpha * 60 / 255)
            canvas.drawRoundRect(bl, cy - bh / 2, rr, cy + bh / 2, dp(5f), dp(5f), fillPaint)
            fillPaint.color = withAlpha(levelColor, alpha)
            canvas.drawRoundRect(bl + dp(2f), cy - bh / 2 + dp(2f), bl + dp(2f) + (bw - dp(4f)) * level / 100f, cy + bh / 2 - dp(2f), dp(3.5f), dp(3.5f), fillPaint)
        }
        rolling(canvas, "charging", a.title, bl - dp(10f), cy + dp(6f), titlePaint, levelColor, alpha, alignRight = true)
    }

    // ---------------------------------------------------------------- volume, devices, downloads, alarms

    private fun callingLabel() = context.getString(R.string.island_calling)

    /** Slow breathing alpha for states that are waiting on something (Calling…). */
    private fun pulse(alpha: Int): Int {
        val t = (SystemClock.uptimeMillis() % 1600L) / 1600f
        return (alpha * (0.55f + 0.45f * (0.5f + 0.5f * sin(t * 2f * Math.PI.toFloat())))).toInt()
    }

    /**
     * Volume: icon and percent sit either side of the camera, the level bar runs underneath.
     * Drag the bar to set the level directly.
     */
    private val stoneRect = RectF()

    /**
     * The wizard's desk volume card: the tube is the slider (drag along it), the four rune stones
     * are ring, vibrate, silent and Do Not Disturb. The picture itself is drawn with the scenes.
     */
    private fun drawWizardVolume(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val level = levelS.value.coerceIn(0f, 1f)
        val rowY = rect.top + dp(22f)
        drawSpeaker(canvas, rect.left + dp(26f), rowY, dp(15f), level, alpha)
        rolling(canvas, "volume", "${IslandSignals.percent(a.progress ?: level)}", rect.right - dp(22f), rowY + dp(4.5f),
            smallPaint, Color.WHITE, alpha, alignRight = true)
        volumeLeft = wizard.tubeLeft
        volumeRight = wizard.tubeRight
        volumeDragBottom = wizard.tubeBottom
        val current = a.ringer ?: return
        ringerIndex(current)?.let { modeS.target = it }
        for (i in 0 until 4) {
            wizard.stoneRect(i, stoneRect)
            val state = when (i) {
                0 -> RingerState.RING; 1 -> RingerState.VIBRATE; 2 -> RingerState.SILENT
                else -> if (a.dndOn) RingerState.DND_OFF else RingerState.DND_ON
            }
            modeHits.add(RectF(stoneRect) to state)
        }
    }

    private fun drawVolumeExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        if (showsWizard(a)) { drawWizardVolume(canvas, a, alpha); return }
        val level = levelS.value.coerceIn(0f, 1f)
        val rowY = rect.top + compactHeight() / 2f
        drawSpeaker(canvas, rect.left + dp(24f), rowY, dp(15f), level, alpha)
        // The shown number follows the stream's real step, so it never lags the key press.
        rolling(canvas, "volume", "${IslandSignals.percent(a.progress ?: level)}", rect.right - dp(20f), rowY + dp(4.5f),
            smallPaint, cFg, alpha, alignRight = true)
        volumeLeft = rect.left + dp(18f)
        volumeRight = rect.right - dp(18f)
        val pulse = barPulse.value.coerceIn(0f, 1f)
        val thick = dp(4f) + (if (volumeDragging) dp(3f) else dp(2f) * pulse)
        if (features.pixelScenes) {
            // A road trip through a pixel landscape: the car is the slider. Drag it, or press
            // the volume keys, and it drives along the road with its wheels rolling.
            sceneRect.set(rect.left + dp(10f), rect.top + compactHeight() + dp(2f), rect.right - dp(10f), rect.top + volumeHeight() - dp(10f))
            if (sceneRect.width() > dp(60f) && sceneRect.height() > dp(24f)) {
                val cell = sceneRect.height() / 32f
                val sign = cell * 12f
                val half = cell * 25f / 2f
                volumeLeft = sceneRect.left + sign + half
                volumeRight = sceneRect.right - sign - half
                val carX = volumeLeft + (volumeRight - volumeLeft) * level
                val corner = dp(14f)
                sceneClip.rewind()
                sceneClip.addRoundRect(sceneRect, corner, corner, Path.Direction.CW)
                canvas.save(); canvas.clipPath(sceneClip)
                pixels.roadTrip(canvas, sceneRect, max(dp(60f), widthS.target - dp(20f)),
                    volumeHeight() - compactHeight() - dp(12f), carX, level, SystemClock.uptimeMillis(),
                    PixelScenes.accentFor(userAccent ?: a.accent), alpha)
                val signY = sceneRect.top + sceneRect.height() * pixels.roadTop - cell * 5f
                pixels.endSign(canvas, sceneRect.left + cell * 2f, signY, cell, false, alpha)
                pixels.endSign(canvas, sceneRect.right - cell * 12f, signY, cell, true, alpha)
                canvas.restore()
            }
        } else {
            val stretch = sliderStretchS.value
            drawBar(canvas, volumeLeft - max(0f, -stretch), volumeRight + max(0f, stretch), rect.top + volumeHeight() - dp(14f),
                level, userAccent ?: waveColor, alpha, thick - abs(stretch) * 0.08f)
        }
        if (a.ringer != null) drawRingerControls(canvas, a, alpha)
    }

    /** The volume card grows a little to fit the street when pixel scenes are on. */
    private fun volumeHeight() = dp(VOLUME_HEIGHT_DP) + if (features.pixelScenes) dp(VOLUME_SCENE_EXTRA_DP) else 0f

    private val pixels by lazy { PixelScenes(density) }
    private val sceneRect = RectF()
    private val sceneClip = Path()

    private fun ringerIndex(state: RingerState?) = when (state) {
        RingerState.RING -> 0f; RingerState.VIBRATE -> 1f; RingerState.SILENT -> 2f; else -> null
    }

    private fun ringerTint(state: RingerState) = when (state) {
        RingerState.SILENT -> SILENT_RED
        RingerState.DND_ON, RingerState.DND_OFF -> DND_PURPLE
        else -> Color.WHITE
    }

    /**
     * Ring / Vibrate / Silent share one highlight that slides between them; Do Not Disturb is its
     * own switch at the end, since it can be on with any ringer mode.
     */
    private fun drawRingerControls(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val current = a.ringer ?: return
        val top = rect.top + volumeHeight() + dp(2f)
        val h = dp(40f)
        val gap = dp(8f)
        val l = rect.left + dp(14f)
        val r = rect.right - dp(14f)
        val bw = (r - l - gap * 3) / 4f
        if (bw <= h * 0.8f || rect.bottom < top + h) return
        val cy = top + h / 2f
        // Pixel scenes: chunky square-cornered buttons with a pixel frame, like the road trip above.
        val pixel = features.pixelScenes
        val br = if (pixel) dp(5f) else h / 2f
        val off = Color.rgb(30, 30, 30)
        ringerIndex(current)?.let { modeS.target = it }
        val pos = modeS.value.coerceIn(0f, 2f)
        val hx = l + pos * (bw + gap)
        val from = floor(pos).toInt().coerceIn(0, 2)
        val to = ceil(pos).toInt().coerceIn(0, 2)
        val highlight = ColorUtils.blendARGB(ringerTint(RINGER_ORDER[from]), ringerTint(RINGER_ORDER[to]), pos - from)
        for (i in 0 until 4) {
            val x = l + i * (bw + gap)
            fillPaint.color = withAlpha(off, alpha)
            canvas.drawRoundRect(x, top, x + bw, top + h, br, br, fillPaint)
            if (pixel) {
                // Stepped pixel frame: top/bottom and side edges, corners left open.
                val c = dp(2f)
                fillPaint.color = withAlpha(Color.WHITE, alpha * 70 / 255)
                canvas.drawRect(x + c, top, x + bw - c, top + c, fillPaint)
                canvas.drawRect(x + c, top + h - c, x + bw - c, top + h, fillPaint)
                canvas.drawRect(x, top + c, x + c, top + h - c, fillPaint)
                canvas.drawRect(x + bw - c, top + c, x + bw, top + h - c, fillPaint)
            }
        }
        // One highlight slides between ring, vibrate and silent.
        fillPaint.color = withAlpha(highlight, alpha)
        canvas.drawRoundRect(hx, top, hx + bw, top + h, br, br, fillPaint)
        if (a.dndOn) {
            val x = l + 3 * (bw + gap)
            fillPaint.color = withAlpha(DND_PURPLE, alpha)
            canvas.drawRoundRect(x, top, x + bw, top + h, br, br, fillPaint)
        }
        val g = dp(20f)
        for (i in 0 until 4) {
            val x = l + i * (bw + gap)
            val gx = x + bw / 2f
            // A glyph turns dark as the highlight slides under it.
            val covered = if (i < 3) 1f - abs(pos - i).coerceIn(0f, 1f) else if (a.dndOn) 1f else 0f
            val glyph = withAlpha(ColorUtils.blendARGB(Color.rgb(150, 150, 150), Color.BLACK, covered), alpha)
            val under = if (covered > 0.5f) (if (i < 3) highlight else DND_PURPLE) else off
            when (i) {
                0 -> drawBell(canvas, gx, cy, g, glyph)
                1 -> drawVibrate(canvas, gx, cy, g, glyph, 0f)
                2 -> { drawBell(canvas, gx, cy, g, glyph); drawSlash(canvas, gx, cy, g, glyph, 1f, under) }
                else -> drawCrescent(canvas, gx, cy, g, glyph)
            }
            val state = when (i) {
                0 -> RingerState.RING; 1 -> RingerState.VIBRATE; 2 -> RingerState.SILENT
                else -> if (a.dndOn) RingerState.DND_OFF else RingerState.DND_ON
            }
            modeHits.add(RectF(x, top - gap / 2f, x + bw, top + h + gap / 2f) to state)
        }
    }

    /** Headphones arriving, or any Bluetooth audio device dropping away. */
    private fun drawDeviceExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        // Over the aurora picture the device row sits at the top of the card.
        val scene = showsAuroraScene(a)
        val rowH = if (scene) mediumRowHeight() else rect.height()
        val rowTop = if (scene) rect.top + dp(6f) else rect.top
        val cy = rowTop + rowH / 2f
        val icon = min(rowH, dp(MEDIUM_HEIGHT_DP)) - dp(20f)
        val l = rect.left + dp(if (scene) 16f else 10f)
        val tint = if (a.lost) cRed else (userAccent ?: AppStyle.GREEN)
        fillPaint.color = withAlpha(tint, alpha * 45 / 255)
        canvas.drawCircle(l + icon / 2, cy, icon / 2, fillPaint)
        if (a.lost) drawBluetoothGlyph(canvas, l + icon / 2, cy, icon * .48f, withAlpha(tint, alpha))
        else drawHeadphones(canvas, l + icon / 2, cy, icon * .5f, withAlpha(tint, alpha))
        val tx = l + icon + dp(10f)
        var right = rect.right - dp(18f)
        val (titleY, detailY) = mediumBaselines(rowTop, rowH)
        val battery = a.progress
        if (battery != null && !a.lost) {
            val label = "${IslandSignals.percent(battery)}%"
            right = rolling(canvas, "battery", label, right, (titleY + detailY) / 2f + dp(3f), titlePaint, tint, alpha, alignRight = true) - dp(10f)
        }
        fadeText(canvas, a, 0, a.title, tx, titleY, right - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, detailY, right - tx, smallPaint,
            if (a.lost) cRed else if (scene) Color.argb(225, 225, 235, 250) else GREY, alpha)
    }

    // ---------------------------------------------------------------- events, flashlight, sleep, home

    /** A short system notice: a coloured glyph, what happened and a detail line. */
    private fun drawEventExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val cy = rect.centerY()
        val icon = min(rect.height(), dp(MEDIUM_HEIGHT_DP)) - dp(20f)
        val l = rect.left + dp(10f)
        val cx = l + icon / 2
        fillPaint.color = withAlpha(a.accent, alpha * 45 / 255)
        canvas.drawCircle(cx, cy, icon / 2, fillPaint)
        if (a.glyph == Glyph.CAMERA) {
            val progress = ((SystemClock.uptimeMillis() - cameraScanStartedAt) / 1_600f).coerceIn(0f, 1f)
            cameraScanPaint.color = withAlpha(a.accent, (alpha * (1f - progress) * 0.8f).toInt())
            cameraScanPaint.strokeWidth = dp(1.5f)
            for (ring in 0..1) {
                val phase = (progress + ring * 0.5f) % 1f
                canvas.drawCircle(cx, cy, dp(8f) + dp(19f) * phase, cameraScanPaint)
            }
            val scanY = cy - icon * 0.38f + icon * 0.76f * progress
            canvas.drawLine(cx - icon * 0.27f, scanY, cx + icon * 0.27f, scanY, cameraScanPaint)
        }
        IslandGlyphs.draw(canvas, a.glyph ?: Glyph.ALARM, cx, cy, icon * 0.56f, withAlpha(a.accent, alpha))
        val tx = l + icon + dp(10f)
        var right = rect.right - dp(18f)
        a.progress?.let { level ->
            right = rolling(canvas, "event", "${IslandSignals.percent(level)}%", right, (mediumBaselines(rect.top, rect.height()).let { (it.first + it.second) / 2f }) + dp(3f), titlePaint, a.accent, alpha,
                alignRight = true) - dp(10f)
        }
        val (titleY, detailY) = mediumBaselines(rect.top, rect.height())
        fadeText(canvas, a, 0, a.title, tx, titleY, right - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, detailY, right - tx, smallPaint, GREY, alpha)
    }

    private val torchBar = RectF()
    private val torchTouch = RectF()
    private val torchOffHit = RectF()
    private val torchBeam = Path()
    private var torchDragging = false
    private var torchLive: Float? = null
    private var torchStart = 1f
    private var torchStep = -1
    private var torchSentAt = 0L
    private val torchClip = Path()
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** iOS-inspired flashlight intensity card: a live beam and a vertical, touch-friendly slider. */
    /**
     * The flashlight, after iOS: the light's own beam fans out of the button and grows longer and
     * brighter with the level; a Control Center slider on the right follows a drag anywhere on the card.
     */
    private fun drawTorchExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val hasLevels = a.progress != null
        val want = (torchLive ?: a.progress ?: 1f).coerceIn(0f, 1f)
        if (!torchDragging) torchS.target = want
        val level = if (reduceMotion) want else torchS.value.coerceIn(0f, 1f)
        val cy = rect.centerY()
        val icon = dp(44f)
        val l = rect.left + dp(18f)
        val cx = l + icon / 2f
        val sliderX = rect.right - dp(36f)
        val beamEnd = if (hasLevels) sliderX - dp(30f) else rect.right - dp(14f)

        // The beam: a soft cone out of the lamp, fading with distance.
        val apex = cx + icon * 0.28f
        val len = max(0f, (beamEnd - apex) * (0.45f + 0.55f * level))
        val spread = rect.height() * (0.2f + 0.16f * level)
        torchBeam.reset()
        torchBeam.moveTo(apex, cy - icon * 0.18f)
        torchBeam.lineTo(apex + len, cy - spread)
        torchBeam.quadTo(apex + len + spread * 0.4f, cy, apex + len, cy + spread)
        torchBeam.lineTo(apex, cy + icon * 0.18f)
        torchBeam.close()
        if (len > 1f) {
            beamPaint.shader = LinearGradient(apex, cy, apex + len, cy,
                withAlpha(a.accent, (alpha * (0.14f + 0.42f * level) * (if (hasLevels) 1f else 0.45f)).toInt()), withAlpha(a.accent, 0), Shader.TileMode.CLAMP)
            canvas.drawPath(torchBeam, beamPaint)
            // Wavefronts across the beam, fainter further out.
            ringPaint.strokeWidth = dp(1.5f)
            for (i in 1..3) {
                val f = i / 4f
                val x = apex + len * f
                val h = icon * 0.18f + (spread - icon * 0.18f) * f
                ringPaint.color = withAlpha(a.accent, (alpha * level * (0.36f - 0.09f * i)).toInt())
                arcRect.set(x - h * 0.5f, cy - h, x + h * 0.5f, cy + h)
                canvas.drawArc(arcRect, -60f, 120f, false, ringPaint)
            }
        }
        // The lamp: a lit button with a halo that grows with the level; tapping it turns the light off.
        fillPaint.color = withAlpha(a.accent, (alpha * 0.22f * level).toInt())
        canvas.drawCircle(cx, cy, icon / 2f + dp(7f) * level, fillPaint)
        fillPaint.color = withAlpha(a.accent, alpha)
        canvas.drawCircle(cx, cy, icon / 2f, fillPaint)
        IslandGlyphs.draw(canvas, Glyph.TORCH, cx, cy, icon * 0.52f, withAlpha(Color.BLACK, alpha))
        torchOffHit.set(l - dp(6f), cy - icon / 2 - dp(6f), l + icon + dp(6f), cy + icon / 2 + dp(6f))

        if (!hasLevels) {
            val tx = l + icon + dp(12f)
            val textRight = rect.right - dp(18f)
            fadeText(canvas, a, 0, a.title, tx, cy - dp(3f), textRight - tx, titlePaint, Color.WHITE, alpha)
            fadeText(canvas, a, 1, a.subtitle, tx, cy + dp(19f), textRight - tx, smallPaint, GREY, alpha)
            torchBar.setEmpty(); torchTouch.setEmpty(); return
        }
        // Above the beam: the name, and the level as a rolling number.
        val headY = rect.top + dp(26f)
        text(canvas, a.title, l, headY, beamEnd - l - dp(52f), smallPaint, GREY, alpha)
        rolling(canvas, "torch", "${IslandSignals.percent(want)}%", beamEnd, headY, smallPaint, a.accent, alpha, alignRight = true)

        // The slider stretches past its ends like iOS's, thinning a little as it does.
        val stretch = sliderStretchS.value
        val half = dp(17f) - abs(stretch) * 0.18f
        torchBar.set(sliderX - half, rect.top + dp(16f) - max(0f, stretch), sliderX + half, rect.bottom - dp(16f) + max(0f, -stretch))
        torchTouch.set(torchBar.left - dp(12f), torchBar.top - dp(10f), torchBar.right + dp(12f), torchBar.bottom + dp(10f))
        val radius = half * 0.62f
        fillPaint.color = withAlpha(Color.WHITE, alpha * 40 / 255)
        canvas.drawRoundRect(torchBar, radius, radius, fillPaint)
        val fillTop = torchBar.bottom - torchBar.height() * level
        torchClip.reset()
        torchClip.addRoundRect(torchBar, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(torchClip)
        fillPaint.color = withAlpha(if (apple) Color.WHITE else a.accent, alpha)
        canvas.drawRect(torchBar.left, fillTop, torchBar.right, torchBar.bottom, fillPaint)
        canvas.restore()
        val gy = torchBar.bottom - dp(15f)
        val covered = torchBar.bottom - fillTop > dp(24f)
        IslandGlyphs.draw(canvas, Glyph.TORCH, sliderX, gy, dp(15f),
            withAlpha(if (covered) Color.BLACK else Color.WHITE, if (covered) alpha else alpha * 160 / 255))
    }

    /** How far a slider stretches when dragged past its end: quick at first, then resisting. */
    private fun rubberBand(over: Float) =
        if (reduceMotion || over == 0f) 0f else Math.signum(over) * dp(12f) * (1f - 1f / (1f + abs(over) / dp(48f)))

    /** A drag anywhere on the card moves the level from where it was, as iOS's flashlight does. */
    private fun dragTorch(y: Float) {
        val h = max(1f, torchBar.height())
        val raw = torchStart + (downY - y) / h
        val level = raw.coerceIn(0.05f, 1f)
        val over = (raw - level) * h
        sliderStretchS.snap(rubberBand(over))
        torchLive = level
        torchS.target = level
        val step = (level * 10f).roundToInt()
        if (step != torchStep) {
            if (torchStep >= 0) haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
            torchStep = step
        }
        val now = SystemClock.uptimeMillis()
        if (now - torchSentAt > TORCH_SEND_MS) { torchSentAt = now; callbacks?.onTorchLevel(level) }
        settled = false
        kick()
    }

    private fun torchFraction(y: Float) = ((torchBar.bottom - y) / max(1f, torchBar.height())).coerceIn(0.05f, 1f)

    /**
     * Sleep before an alarm: a dial where the arc runs from now to the alarm (a 12-hour face),
     * the wake-up time in the middle, and how much sleep is left beside it.
     */
    private fun drawSleepExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, later: Int) {
        val at = a.alarmAt ?: return
        val pad = dp(22f)
        val d = rect.height() - pad * 2
        val cx = rect.left + pad + d / 2
        val cy = rect.centerY()
        val r = d / 2 - dp(6f)
        ringPaint.strokeWidth = dp(9f)
        ringPaint.color = withAlpha(Color.WHITE, alpha * 30 / 255)
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(arcRect, 0f, 360f, false, ringPaint)
        // Angles on a 12-hour face, 12 o'clock at the top.
        fun angle(ms: Long): Float {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = ms }
            val hours = cal.get(java.util.Calendar.HOUR) + cal.get(java.util.Calendar.MINUTE) / 60f
            return hours / 12f * 360f - 90f
        }
        val now = System.currentTimeMillis()
        val start = angle(now)
        val sweep = ((at - now).coerceIn(0L, 12 * 3_600_000L) / (12f * 3_600_000f)) * 360f
        ringPaint.color = withAlpha(a.accent, alpha)
        canvas.drawArc(arcRect, start, max(2f, sweep), false, ringPaint)
        // A moon at "now" and a sun dot at the alarm.
        val endA = Math.toRadians((start + sweep).toDouble())
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        canvas.drawCircle(cx + r * kotlin.math.cos(endA).toFloat(), cy + r * kotlin.math.sin(endA).toFloat(), dp(5.5f), fillPaint)
        val startA = Math.toRadians(start.toDouble())
        IslandGlyphs.draw(canvas, Glyph.MOON, cx + r * kotlin.math.cos(startA).toFloat(), cy + r * kotlin.math.sin(startA).toFloat(),
            dp(13f), withAlpha(Color.WHITE, alpha))
        IslandGlyphs.draw(canvas, Glyph.ALARM, cx, cy, dp(26f), withAlpha(a.accent, alpha))
        val tx = rect.left + pad + d + dp(20f)
        val rr = rect.right - pad
        text(canvas, a.appLabel, tx, cy - dp(26f), rr - tx, smallPaint, GREY, alpha)
        fadeText(canvas, a, 0, a.title, tx, cy + dp(8f), rr - tx, bigPaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle, tx, cy + dp(32f), rr - tx, bodyPaint, a.accent, alpha * later / 255)
    }

    /** The resting pill's card: the time, the date, the battery and quick buttons. */
    private fun drawHomeExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, later: Int) {
        val pad = dp(16f)
        val l = rect.left + pad
        val rr = rect.right - pad
        val top = rect.top + dp(16f)
        fadeText(canvas, a, 0, a.title, l, top + dp(34f), rr - l - dp(90f), bigPaint.apply { textSize = dp(34f) }, Color.WHITE, alpha)
        bigPaint.textSize = dp(26f)
        fadeText(canvas, a, 1, a.subtitle, l, top + dp(56f), rr - l - dp(90f), bodyPaint,
            if (showsHomeScene(a)) Color.argb(225, 235, 240, 250) else GREY, alpha)
        // Battery, top right.
        val level = a.progress ?: 0f
        val bw = dp(30f); val bh = dp(14f)
        val bl = rr - bw
        val by = top + dp(16f)
        outlinePaint.strokeWidth = dp(1.4f)
        outlinePaint.color = withAlpha(Color.WHITE, alpha * 150 / 255)
        canvas.drawRoundRect(bl, by, rr, by + bh, dp(4f), dp(4f), outlinePaint)
        fillPaint.color = withAlpha(if (level <= 0.15f) cRed else AppStyle.GREEN, alpha)
        canvas.drawRoundRect(bl + dp(2.5f), by + dp(2.5f), bl + dp(2.5f) + (bw - dp(5f)) * level, by + bh - dp(2.5f), dp(2f), dp(2f), fillPaint)
        text(canvas, "${IslandSignals.percent(level)}%", bl - dp(8f), by + bh - dp(2f), dp(60f), smallPaint,
            if (showsHomeScene(a)) Color.argb(235, 240, 244, 250) else GREY, alpha, alignRight = true)
        drawActions(canvas, a, l, rect.bottom - dp(18f) - dp(36f), rr, alpha * later / 255)
    }

    /**
     * The cover shows only while music is actually playing; pausing fades it back to black. A new
     * cover crossfades from the old one. All the blurring happens once per cover, off the frame path.
     */
    @SuppressLint("WrongThread")
    private fun updateArtBackdrop(next: LiveActivity?) {
        val art = next?.takeIf { it.mode == IslandMode.MUSIC }?.artwork
        val on = features.artworkBackdrop && art != null && next.isPlaying
        if (art != null && art !== artSource && features.artworkBackdrop) {
            artSource = art
            val blurred = blurredCover(art)
            if (blurred != null && artBlur?.sameAs(blurred) != true) {
                if (artA.value > 0.02f && artBlur != null) {
                    artBlurPrev = artBlur
                    artMix.snap(0f); artMix.target = 1f
                } else {
                    artBlurPrev = null
                    artMix.snap(1f)
                }
                artBlur = blurred
            }
        }
        artA.target = if (on) 1f else 0f
        if (!on && artA.value < 0.01f && !features.artworkBackdrop) { artBlur = null; artBlurPrev = null; artSource = null }
    }

    /** Two small downscales: a cheap, smooth blur that costs nothing per frame. */
    private fun blurredCover(src: Bitmap): Bitmap? = runCatching {
        if (src.width < 2 || src.height < 2 || src.isRecycled) return null
        val tiny = Bitmap.createScaledBitmap(src, ART_BLUR_TINY, ART_BLUR_TINY, true)
        Bitmap.createScaledBitmap(tiny, ART_BLUR_SIZE, ART_BLUR_SIZE, true).also { if (it !== tiny) tiny.recycle() }
    }.getOrNull()

    /**
     * Dot music: the whole island in white dots with the cover carved into them, breathing and
     * rippling with the record. Kept faint enough that the title and controls read on top.
     */
    // The field is baked once per island size and cover into two layers (the small pill and the
    // open card) and crossfaded as the island opens, so its dots stay put while the shape flows
    // over them; only the beat ripples are drawn live. A new cover fades in over the old layers.
    private var fieldCompact = IslandDotField.Layer()
    private var fieldCard = IslandDotField.Layer()
    private var oldCompact = IslandDotField.Layer()
    private var oldCard = IslandDotField.Layer()
    private var fieldVersion = -1
    private var fieldFadeAt = 0L
    private val fieldFading get() = SystemClock.uptimeMillis() - fieldFadeAt < FIELD_FADE_MS

    private fun drawDotField(canvas: Canvas, a: LiveActivity, bodyAlpha: Float) {
        fieldA.target = if (a.isPlaying) 1f else 0.4f
        val show = fieldA.value.coerceIn(0f, 1f)
        if (show < 0.01f || bodyAlpha < 2f) return
        advanceDots(a)
        val version = dotField.coverVersion
        if (version != fieldVersion) {
            if (fieldVersion != -1 && !reduceMotion) {
                oldCompact.release(); oldCard.release()
                oldCompact = fieldCompact.also { fieldCompact = oldCompact }
                oldCard = fieldCard.also { fieldCard = oldCard }
                fieldFadeAt = SystemClock.uptimeMillis()
            }
            fieldVersion = version
        }
        val open = expandedA.value.coerceIn(0f, 1f)
        val compact = specFor(Presentation.COMPACT, a)
        val card = specFor(Presentation.EXPANDED, a)
        val scale = fit.scale
        // Drawn on a worker thread, so a new song or size never costs a frame here.
        DrawProfile.span("bake") {
        dotField.bake(fieldCompact, compact.w, compact.h, dp(4.5f), dp(18f), compact.h / 2f, dp(14.5f), scale, async = true, onReady = ::kick)
        dotField.bake(fieldCard, card.w, card.h, dp(6.3f), dp(51f), dp(51f), dp(33f), scale, async = true, onReady = ::kick)
        }
        val fade = if (fieldFading) ((SystemClock.uptimeMillis() - fieldFadeAt) / FIELD_FADE_MS.toFloat()).coerceIn(0f, 1f)
            else { oldCompact.release(); oldCard.release(); 1f }
        // Anchored to the island's centre and top, so the dots hold still as the shape grows.
        val cx = rect.centerX()
        val top = rect.top
        val compactAlpha = bodyAlpha * 0.6f * show * (1f - open)
        val cardAlpha = bodyAlpha * 0.36f * show * open
        DrawProfile.span("layers") {
        if (fade < 1f) {
            dotField.drawLayer(canvas, fillPaint, oldCompact, cx - oldCompact.w / 2f, top, (compactAlpha * (1f - fade)).toInt())
            dotField.drawLayer(canvas, fillPaint, oldCard, cx - oldCard.w / 2f, top, (cardAlpha * (1f - fade)).toInt())
        }
        dotField.drawLayer(canvas, fillPaint, fieldCompact, cx - compact.w / 2f, top, (compactAlpha * fade).toInt())
        dotField.drawLayer(canvas, fillPaint, fieldCard, cx - card.w / 2f, top, (cardAlpha * fade).toInt())
        }
        // Ripples start at the record (left of the small island, top-left of the open card).
        val ox = rect.left + dp(18f) + (dp(51f) - dp(18f)) * open
        val oy = rect.centerY() + (rect.top + dp(51f) - rect.centerY()) * open
        val reach = max(1f, kotlin.math.hypot(max(ox - rect.left, rect.right - ox), max(oy - rect.top, rect.bottom - oy)))
        val layer = if (open > 0.5f) fieldCard else fieldCompact
        DrawProfile.span("ripples") { dotField.drawRipples(canvas, fillPaint, layer, cx - layer.w / 2f, top, cardDots, ox, oy, reach,
            (bodyAlpha * 0.95f * show).toInt()) }
    }

    private fun drawArtBackdrop(canvas: Canvas, bodyAlpha: Float) {
        val show = artA.value.coerceIn(0f, 1f)
        val cover = artBlur ?: return
        if (show < 0.01f || bodyAlpha < 2f) return
        // Centre-crop the square cover to the island's shape.
        val aspect = rect.width() / max(1f, rect.height())
        val n = cover.width
        if (aspect >= 1f) {
            val h = (n / aspect).toInt().coerceIn(1, n)
            artSrc.set(0, (n - h) / 2, n, (n - h) / 2 + h)
        } else {
            val w = (n * aspect).toInt().coerceIn(1, n)
            artSrc.set((n - w) / 2, 0, (n - w) / 2 + w, n)
        }
        val base = bodyAlpha * show
        val mix = artMix.value.coerceIn(0f, 1f)
        artBlurPrev?.takeIf { mix < 0.99f }?.let {
            artPaint.alpha = (base * (1f - mix)).toInt()
            canvas.drawBitmap(it, artSrc, rect, artPaint)
        }
        artPaint.alpha = (base * if (artBlurPrev != null) mix else 1f).toInt()
        canvas.drawBitmap(cover, artSrc, rect, artPaint)
        if (mix >= 0.99f) artBlurPrev = null
        // Dim it so white text and controls stay easy to read; a touch more when open.
        fillPaint.color = Color.BLACK
        fillPaint.alpha = (base * (ART_DIM + 0.12f * expandedA.value.coerceIn(0f, 1f))).toInt()
        canvas.drawRect(rect, fillPaint)
    }

    /**
     * Soft halo: a few rings stepping outward and fading, so it costs no blur and looks the same on
     * every Android version. It brightens for a few seconds when something new arrives.
     */
    private fun drawGlow(canvas: Canvas, a: LiveActivity, r: Float, alpha: Int) {
        if (!features.edgeGlow || isAbsorbing || alpha < 8) return
        val base = ColorUtils.blendARGB(userAccent ?: a.accent.takeIf { ColorUtils.calculateLuminance(it) > .08 } ?: Color.WHITE,
            Color.WHITE, 0.3f)
        val now = SystemClock.uptimeMillis()
        val flare = if (now < eventOutlineUntil) 1f + 0.7f * ((eventOutlineUntil - now) / OUTLINE_EVENT_MS.toFloat()) else 1f
        // Many hairline rings with a smooth falloff read as one soft halo, not separate lines.
        val step = dp(GLOW_REACH_DP) / GLOW_STEPS
        haloPaint.strokeWidth = step * 1.25f
        for (i in 0 until GLOW_STEPS) {
            val d = (i + 0.5f) / GLOW_STEPS
            val o = (i + 0.5f) * step
            val f = exp(-d * d * 4.2f)
            haloPaint.color = withAlpha(base, (alpha * 0.2f * flare * f).toInt())
            canvas.drawRoundRect(rect.left - o, rect.top - o, rect.right + o, rect.bottom + o, r + o, r + o, haloPaint)
        }
    }

    /** Ring / vibrate / silent / Do Not Disturb: a glyph that moves once, and the state's name. */
    private fun drawRingerExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val state = a.ringer ?: return
        val t = ((SystemClock.uptimeMillis() - ringerAnimAt) / RINGER_ANIM_MS.toFloat()).coerceIn(0f, 1f)
        val settle = 1f - t
        val tint = when (state) {
            RingerState.SILENT -> SILENT_RED
            RingerState.DND_ON -> DND_PURPLE
            else -> Color.WHITE
        }
        val color = withAlpha(tint, alpha)
        // Over the bedroom picture the glyph and word sit in a row at the top.
        val scene = showsDndScene(a)
        val rowH = if (scene) dp(RINGER_HEIGHT_DP) else rect.height()
        val cy = if (scene) rect.top + dp(10f) + rowH / 2f else rect.centerY()
        val icon = rowH - dp(14f)
        val gx = rect.left + dp(7f) + icon / 2f
        fillPaint.color = withAlpha(tint, alpha * 40 / 255)
        canvas.drawCircle(gx, cy, icon / 2f, fillPaint)
        val g = icon * 0.56f
        when (state) {
            RingerState.RING -> {
                // A few swings that die away, hinged at the top of the bell.
                canvas.save()
                canvas.rotate(sin(t * PI.toFloat() * 6f) * 22f * settle, gx, cy - g * .5f)
                drawBell(canvas, gx, cy, g, color)
                canvas.restore()
            }
            RingerState.VIBRATE -> drawVibrate(canvas, gx + sin(t * PI.toFloat() * 14f) * dp(1.6f) * settle, cy, g, color, settle)
            RingerState.SILENT -> {
                drawBell(canvas, gx, cy, g, color)
                drawSlash(canvas, gx, cy, g, color, easeOut(t * 1.6f))
            }
            RingerState.DND_ON, RingerState.DND_OFF -> {
                val m = if (state == RingerState.DND_ON) 1f + 0.12f * sin(t * PI.toFloat()) else 1f
                drawCrescent(canvas, gx, cy, g * m, color)
                if (state == RingerState.DND_OFF) drawSlash(canvas, gx, cy, g, color, easeOut(t * 1.6f))
            }
        }
        val right = rect.right - dp(18f)
        val half = cameraHalfWidth(cy + dp(5.5f) + titlePaint.ascent(), cy + dp(5.5f) + titlePaint.descent())
        val tx = max(gx + icon / 2f + dp(12f), if (half > 0f) cameraCenter() + half + dp(4f) else 0f)
        // The word slides in a touch behind the glyph.
        val lag = easeOut(((t - 0.05f) * 2.5f).coerceIn(0f, 1f))
        // Centred in the space beside the glyph, so short words don't float off to one side.
        val room = right - tx
        val textW = min(titlePaint.measureText(a.title), room)
        fadeText(canvas, a, 0, a.title, tx + (room - textW) / 2f + (1f - lag) * dp(6f), cy + dp(5.5f), room, titlePaint, tint,
            (alpha * lag).toInt())
    }

    private fun easeOut(x: Float): Float { val c = x.coerceIn(0f, 1f); return 1f - (1f - c) * (1f - c) * (1f - c) }

    private fun drawBell(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2f
        val top = cy - s * .95f
        val rim = cy + s * .55f
        iconPath.reset()
        iconPath.moveTo(cx - s * .78f, rim)
        iconPath.cubicTo(cx - s * .62f, rim - s * .3f, cx - s * .72f, top + s * .1f, cx, top)
        iconPath.cubicTo(cx + s * .72f, top + s * .1f, cx + s * .62f, rim - s * .3f, cx + s * .78f, rim)
        iconPath.close()
        fillPaint.color = color
        canvas.drawPath(iconPath, fillPaint)
        canvas.drawRoundRect(cx - s * .92f, rim - dp(.6f), cx + s * .92f, rim + dp(1.6f), dp(1f), dp(1f), fillPaint)
        canvas.drawCircle(cx, rim + s * .32f, s * .17f, fillPaint)
    }

    private fun drawVibrate(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int, energy: Float) {
        val s = size / 2f
        ringPaint.color = color
        ringPaint.strokeWidth = dp(1.7f)
        canvas.drawRoundRect(cx - s * .42f, cy - s * .78f, cx + s * .42f, cy + s * .78f, dp(2.5f), dp(2.5f), ringPaint)
        // Buzz marks either side, stronger while it shakes.
        ringPaint.color = withAlpha(color, (Color.alpha(color) * (0.55f + 0.45f * energy)).toInt())
        ringPaint.strokeWidth = dp(1.4f)
        for (k in 0..1) {
            val side = if (k == 0) -1f else 1f
            val x = cx + side * s * .72f
            val w = side * s * .16f
            iconPath.reset()
            iconPath.moveTo(x, cy - s * .48f)
            iconPath.lineTo(x + w, cy - s * .24f)
            iconPath.lineTo(x, cy)
            iconPath.lineTo(x + w, cy + s * .24f)
            iconPath.lineTo(x, cy + s * .48f)
            canvas.drawPath(iconPath, ringPaint)
        }
    }

    private fun drawCrescent(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2f
        iconPath.reset()
        iconPath.addCircle(cx, cy, s * .82f, Path.Direction.CW)
        moonCut.reset()
        moonCut.addCircle(cx + s * .48f, cy - s * .36f, s * .68f, Path.Direction.CW)
        iconPath.op(moonCut, Path.Op.DIFFERENCE)
        fillPaint.color = color
        canvas.drawPath(iconPath, fillPaint)
    }

    /** A diagonal strike drawn in over [progress], with a dark gap so it reads over the glyph. */
    private fun drawSlash(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int, progress: Float, gap: Int = Color.BLACK) {
        if (progress <= 0f) return
        val s = size / 2f
        val x0 = cx - s * .85f; val y0 = cy - s * .85f
        val x1 = x0 + (s * 1.7f) * progress; val y1 = y0 + (s * 1.7f) * progress
        ringPaint.strokeWidth = dp(4.2f)
        ringPaint.color = withAlpha(gap, Color.alpha(color))
        canvas.drawLine(x0, y0, x1, y1, ringPaint)
        ringPaint.strokeWidth = dp(1.8f)
        ringPaint.color = color
        canvas.drawLine(x0, y0, x1, y1, ringPaint)
    }

    private fun drawDownloadExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val l = rect.left + dp(20f)
        val rr = rect.right - dp(20f)
        val s = dp(40f)
        val top = rect.top + dp(16f)
        val img = a.appIcon ?: a.artwork
        val corner = concentric(l - rect.left, s)
        if (img != null) drawImage(canvas, img, l, top, s, corner, alpha) else drawLetterTile(canvas, a, l, top, s, corner, alpha)
        val tx = l + s + dp(12f)
        val percentLeft = rolling(canvas, "download-x", "${IslandSignals.percent(a.progress ?: 0f)}%", rr, top + dp(16f),
            titlePaint, cFg, alpha, alignRight = true)
        val textRight = percentLeft - dp(12f)
        fadeText(canvas, a, 0, a.title, tx, top + dp(16f), textRight - tx, titlePaint, Color.WHITE, alpha)
        fadeText(canvas, a, 1, a.subtitle.ifBlank { a.appLabel }, tx, top + dp(35f), rr - tx, bodyPaint, GREY, alpha)
        if (features.pixelScenes && !reduceMotion)
            pixels.launch(canvas, l, rr, rect.bottom - dp(19f), dp(18f), levelS.value, SystemClock.uptimeMillis(),
                PixelScenes.accentFor(userAccent ?: a.accent), late)
        else drawBar(canvas, l, rr, rect.bottom - dp(20f), levelS.value, userAccent ?: waveColor, late)
    }

    /** Ringing alarm: Snooze and Dismiss come from the clock app's own notification buttons. */
    private fun drawAlarmExpanded(canvas: Canvas, a: LiveActivity, alpha: Int) {
        val cy = rect.centerY()
        val l = rect.left + dp(20f)
        val rr = rect.right - dp(20f)
        val av = dp(48f)
        fillPaint.color = withAlpha(ALARM, alpha * 40 / 255)
        canvas.drawCircle(l + av / 2, cy, av / 2, fillPaint)
        drawAlarmGlyph(canvas, l + av / 2, cy, dp(24f), withAlpha(ALARM, pulse(alpha)))
        val labels = a.actions.map { it.label }
        val dismiss = IslandSignals.alarmDismissIndex(labels).takeIf { it >= 0 }?.let { a.actions[it] }
        val snooze = IslandSignals.alarmSnoozeIndex(labels).takeIf { it >= 0 }?.let { a.actions[it] }
        val btn = dp(44f)
        var buttonsLeft = rr
        if (dismiss != null) {
            val x = buttonsLeft - btn
            fillPaint.color = withAlpha(ALARM, alpha)
            canvas.drawCircle(x + btn / 2, cy, btn / 2, fillPaint)
            ringPaint.color = withAlpha(Color.BLACK, alpha); ringPaint.strokeWidth = dp(2.4f)
            canvas.drawLine(x + btn / 2 - dp(6f), cy - dp(6f), x + btn / 2 + dp(6f), cy + dp(6f), ringPaint)
            canvas.drawLine(x + btn / 2 - dp(6f), cy + dp(6f), x + btn / 2 + dp(6f), cy - dp(6f), ringPaint)
            actionHits.add(RectF(x, cy - btn / 2, x + btn, cy + btn / 2) to dismiss)
            buttonsLeft = x - dp(12f)
        }
        if (snooze != null) {
            val x = buttonsLeft - btn
            fillPaint.color = withAlpha(cFg, alpha * 45 / 255)
            canvas.drawCircle(x + btn / 2, cy, btn / 2, fillPaint)
            drawMoon(canvas, x + btn / 2, cy, dp(9f), withAlpha(Color.WHITE, alpha))
            actionHits.add(RectF(x, cy - btn / 2, x + btn, cy + btn / 2) to snooze)
            buttonsLeft = x - dp(12f)
        }
        val tx = l + av + dp(12f)
        text(canvas, a.appLabel.ifBlank { context.getString(R.string.island_alarm) }, tx, cy - dp(6f), buttonsLeft - tx, smallPaint, ALARM, alpha)
        fadeText(canvas, a, 0, a.title, tx, cy + dp(14f), buttonsLeft - tx, titlePaint, Color.WHITE, alpha)
    }

    private fun drawMiniProgress(canvas: Canvas, cx: Float, cy: Float, r: Float, fraction: Float, alpha: Int) {
        ringPaint.strokeWidth = dp(2.2f)
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        ringPaint.color = withAlpha(cFg, alpha * 60 / 255)
        canvas.drawOval(arcRect, ringPaint)
        if (fraction > 0.001f) {
            ringPaint.color = withAlpha(userAccent ?: waveColor, alpha)
            canvas.drawArc(arcRect, -90f, 360f * fraction.coerceIn(0f, 1f), false, ringPaint)
        }
    }

    /** Speaker with 0–2 sound waves; a cross when muted. */
    private fun drawSpeaker(canvas: Canvas, cx: Float, cy: Float, size: Float, level: Float, alpha: Int) {
        val s = size / 2
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        iconPath.reset()
        iconPath.moveTo(cx - s, cy - s * .35f)
        iconPath.lineTo(cx - s * .45f, cy - s * .35f)
        iconPath.lineTo(cx + s * .1f, cy - s * .9f)
        iconPath.lineTo(cx + s * .1f, cy + s * .9f)
        iconPath.lineTo(cx - s * .45f, cy + s * .35f)
        iconPath.lineTo(cx - s, cy + s * .35f)
        iconPath.close()
        canvas.drawPath(iconPath, fillPaint)
        ringPaint.color = withAlpha(Color.WHITE, alpha)
        ringPaint.strokeWidth = dp(1.6f)
        if (level <= 0.001f) {
            canvas.drawLine(cx + s * .45f, cy - s * .35f, cx + s * 1.1f, cy + s * .35f, ringPaint)
            canvas.drawLine(cx + s * .45f, cy + s * .35f, cx + s * 1.1f, cy - s * .35f, ringPaint)
            return
        }
        val waves = if (level > .5f) 2 else 1
        for (i in 1..waves) {
            val rr = s * (.35f + .4f * i)
            arcRect.set(cx + s * .1f - rr, cy - rr, cx + s * .1f + rr, cy + rr)
            canvas.drawArc(arcRect, -45f, 90f, false, ringPaint)
        }
    }

    private fun drawHeadphones(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2
        ringPaint.color = color
        ringPaint.strokeWidth = dp(2f)
        arcRect.set(cx - s, cy - s, cx + s, cy + s)
        canvas.drawArc(arcRect, 180f, 180f, false, ringPaint)
        fillPaint.color = color
        canvas.drawRoundRect(cx - s - dp(1.5f), cy - dp(1f), cx - s + dp(4f), cy + s, dp(2f), dp(2f), fillPaint)
        canvas.drawRoundRect(cx + s - dp(4f), cy - dp(1f), cx + s + dp(1.5f), cy + s, dp(2f), dp(2f), fillPaint)
    }

    private fun drawBluetoothGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val s = size / 2
        ringPaint.color = color
        ringPaint.strokeWidth = dp(1.8f)
        iconPath.reset()
        iconPath.moveTo(cx - s * .55f, cy - s * .5f)
        iconPath.lineTo(cx + s * .5f, cy + s * .45f)
        iconPath.lineTo(cx, cy + s)
        iconPath.lineTo(cx, cy - s)
        iconPath.lineTo(cx + s * .5f, cy - s * .45f)
        iconPath.lineTo(cx - s * .55f, cy + s * .5f)
        val style = ringPaint.style
        ringPaint.style = Paint.Style.STROKE
        canvas.drawPath(iconPath, ringPaint)
        ringPaint.style = style
    }

    /** Clock face with two bells. */
    private fun drawAlarmGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val r = size * .38f
        ringPaint.color = color
        ringPaint.strokeWidth = max(dp(1.4f), size * .09f)
        canvas.drawCircle(cx, cy + size * .04f, r, ringPaint)
        canvas.drawLine(cx, cy + size * .04f, cx, cy - r * .5f, ringPaint)
        canvas.drawLine(cx, cy + size * .04f, cx + r * .45f, cy + size * .04f + r * .3f, ringPaint)
        arcRect.set(cx - size * .55f, cy - size * .6f, cx - size * .1f, cy - size * .15f)
        canvas.drawArc(arcRect, 200f, 90f, false, ringPaint)
        arcRect.set(cx + size * .1f, cy - size * .6f, cx + size * .55f, cy - size * .15f)
        canvas.drawArc(arcRect, 250f, 90f, false, ringPaint)
    }

    private fun drawMoon(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconPath.reset()
        iconPath.addCircle(cx, cy, r, Path.Direction.CW)
        moonCut.reset()
        moonCut.addCircle(cx + r * .55f, cy - r * .45f, r * .85f, Path.Direction.CW)
        iconPath.op(moonCut, Path.Op.DIFFERENCE)
        fillPaint.color = color
        canvas.drawPath(iconPath, fillPaint)
    }

    // ---------------------------------------------------------------- timer

    private fun isLiveTimer(a: LiveActivity) = a.mode == IslandMode.TIMER && a.clockMs() != null

    /** Title and buttons; the ring and digits are drawn by drawTimerMorph. */
    private fun drawTimerExpanded(canvas: Canvas, a: LiveActivity, alpha: Int, late: Int) {
        val l = rect.left + dp(16f)
        val rr = rect.right - dp(16f)
        // iOS: 44x44 ring on the left, title + 22sp monospaced countdown on the right.
        val ringCx = l + dp(22f)
        val ringCy = rect.top + dp(16f) + dp(22f)
        drawRing(canvas, ringCx, ringCy, dp(22f), dp(5f), timerFraction(a), alpha)
        val tx = l + dp(44f) + dp(12f)
        fadeText(canvas, a, 0, a.title, tx, rect.top + dp(27f), rr - tx, titlePaint, Color.WHITE, alpha)
        val status = when {
            a.pausedTimerMs != null -> context.getString(R.string.timer_paused)
            a.chronometerCountDown && a.clockMs() == 0L -> context.getString(R.string.timer_done)
            a.chronometerCountDown -> context.getString(R.string.timer_label)
            else -> context.getString(R.string.timer_stopwatch)
        }
        text(canvas, status, tx, rect.top + dp(64f), dp(76f), smallPaint,
            if (showsTimerScene(a)) Color.argb(235, 255, 236, 214) else GREY, alpha)
        drawTimerActions(canvas, a, l, rect.top + dp(86f), rr, late)
    }

    /** Real notification actions only; no local fake pause or guessed PendingIntent. */
    private fun drawTimerActions(canvas: Canvas, a: LiveActivity, left: Float, top: Float, right: Float, alpha: Int) {
        val toggle = findAction(a, "pause", "resume", "start", "continue")
        val stop = findAction(a, "cancel", "stop", "delete", "dismiss", "reset")
        if (toggle == null && stop == null) { drawActions(canvas, a, left, top, right, alpha); return }
        val items = listOfNotNull(stop, toggle).distinct()
        val size = dp(44f)
        items.forEachIndexed { index, action ->
            val cx = if (index == 0) left + size / 2 else right - size / 2
            val cy = top + size / 2
            fillPaint.color = withAlpha(if (action == toggle) timerColor else Color.DKGRAY, alpha * 55 / 255)
            canvas.drawCircle(cx, cy, size / 2, fillPaint)
            if (action == toggle) {
                val paused = a.pausedTimerMs != null || action.label.contains("resume", true) || action.label.contains("start", true)
                // drawPlayPause takes a playing flag.
                drawPlayPause(canvas, cx, cy, !paused, alpha, if (apple) timerColor else Color.WHITE)
            } else {
                ringPaint.color = withAlpha(Color.WHITE, alpha)
                ringPaint.strokeWidth = dp(2f)
                canvas.drawLine(cx - dp(5f), cy - dp(5f), cx + dp(5f), cy + dp(5f), ringPaint)
                canvas.drawLine(cx - dp(5f), cy + dp(5f), cx + dp(5f), cy - dp(5f), ringPaint)
            }
            actionHits.add(RectF(cx - size / 2, top, cx + size / 2, top + size) to action)
        }
    }

    private fun drawTimerMorph(canvas: Canvas, a: LiveActivity, ea: Float, ca: Float, intro: Float) {
        val vis = (ea + ca).coerceIn(0f, 1f)
        val alpha = (((vis - 0.2f) / 0.8f).coerceIn(0f, 1f) * 255 * intro).toInt()
        if (alpha < 3) return
        val expandedHeight = specFor(Presentation.EXPANDED, a).h
        val m = ((heightS.value - compactHeight()) / (expandedHeight - compactHeight())).coerceIn(0f, 1f)
        val ringR = lerp(dp(8.5f), dp(11f), m)
        val ringX = lerp(rect.left + dp(18f), rect.left + dp(31f), m)
        val ringY = lerp(rect.centerY(), rect.top + dp(60f), m)
        val feedback = timerFeedback.value.coerceIn(0f, 1f)
        val timerAlpha = if (a.pausedTimerMs != null) (alpha * 0.55f).toInt() else alpha
        drawRing(canvas, ringX, ringY, ringR * (1f + feedback * 0.08f), dp(2.6f), timerFraction(a), timerAlpha)
        updateRoll(a)
        val right = lerp(rect.right - dp(13f), rect.right - dp(20f), m)
        digitPaint.textSize = lerp(dp(14f), dp(36f), m)
        // Fit hours without clipping the label or the camera cutout in the compact layout.
        val available = lerp(max(dp(64f), rect.width() / 2f - dp(20f)), max(dp(70f), rect.width() - dp(150f)), m)
        val measured = digitPaint.measureText(rollText)
        if (measured > available) digitPaint.textSize *= available / measured
        val baseline = lerp(rect.centerY() + dp(4.8f), rect.top + dp(72f), m)
        canvas.save()
        canvas.clipRect(right - available, baseline + digitPaint.ascent(), right + dp(1f), baseline + digitPaint.descent())
        drawRolling(canvas, right, baseline, timerAlpha, a.chronometerCountDown)
        canvas.restore()
    }

    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, r: Float, stroke: Float, fraction: Float, alpha: Int) {
        ringPaint.strokeWidth = stroke
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        ringPaint.color = withAlpha(timerColor, alpha * 70 / 255)
        canvas.drawOval(arcRect, ringPaint)
        if (fraction > 0.001f) {
            ringPaint.color = withAlpha(timerColor, alpha)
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
        }
    }

    /** Digits that change roll in (from above when counting down, from below when counting up). */
    private fun drawRolling(canvas: Canvas, right: Float, baseline: Float, alpha: Int, countDown: Boolean) {
        val p = digitPaint
        val cur = rollText
        val prev = rollPrev
        val progress = if (rollAt == 0L) 1f
        else ((SystemClock.uptimeMillis() - rollAt).toFloat() / ROLL_MS).coerceIn(0f, 1f)
        val e = 1f - (1f - progress) * (1f - progress) * (1f - progress)
        val shift = p.textSize * 0.75f
        val dir = if (countDown) 1f else -1f
        val sameShape = prev.length == cur.length
        var x = right - p.measureText(cur)
        for (i in cur.indices) {
            val ch = cur[i]
            val s = ch.toString()
            val w = p.measureText(s)
            val old = if (sameShape) prev[i] else ch
            if (old != ch && e < 1f) {
                p.color = withAlpha(timerColor, (alpha * (1f - e)).toInt())
                canvas.drawText(old.toString(), x, baseline + dir * e * shift, p)
                p.color = withAlpha(timerColor, (alpha * e).toInt())
                canvas.drawText(s, x, baseline - dir * (1f - e) * shift, p)
            } else {
                p.color = withAlpha(timerColor, alpha)
                canvas.drawText(s, x, baseline, p)
            }
            x += w
        }
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /** Alpha that starts rising only after [at] of the open progress, for staggered content. */
    private fun stagger(ea: Float, at: Float) = (((ea - at) / (1f - at)).coerceIn(0f, 1f) * 255).toInt()




    private fun drawAbsorb(canvas: Canvas, absorb: Float) {
        val image = morphCard ?: return
        val alpha = (appMorph.face * 255).toInt().coerceIn(0, 255)
        if (alpha < 2 || rect.width() < 1f || rect.height() < 1f) return
        // Crop the card to the shape's proportions around its art, so as the card becomes a pill
        // it shows a band through the cover instead of squashing it.
        val iw = image.width.toFloat(); val ih = image.height.toFloat()
        val shape = rect.width() / rect.height()
        if (iw / ih > shape) {
            val sw = ih * shape
            morphSrc.set(((iw - sw) / 2f).toInt(), 0, ((iw + sw) / 2f).toInt(), ih.toInt())
        } else {
            val sh = iw / shape
            val top = (ih * morphFocusY - sh / 2f).coerceIn(0f, ih - sh)
            morphSrc.set(0, top.toInt(), iw.toInt(), (top + sh).toInt())
        }
        morphPaint.alpha = alpha
        canvas.drawBitmap(image, morphSrc, rect, morphPaint)
    }

    private fun drawActions(canvas: Canvas, a: LiveActivity, l: Float, t: Float, r: Float, alpha: Int) {
        val reply = a.reply
        val actions = if (reply != null) visibleActions(a).take(2) else visibleActions(a)
        replyHit.setEmpty()
        val count = actions.size + if (reply != null) 1 else 0
        if (count == 0) return
        val gap = dp(8f)
        val h = dp(36f)
        val w = (r - l - gap * (count - 1)) / count
        var first = 0
        if (reply != null) {
            // The reply pill is filled white so it reads as the main action.
            fillPaint.color = withAlpha(cFg, alpha)
            canvas.drawRoundRect(l, t, l + w, t + h, h / 2, h / 2, fillPaint)
            smallPaint.textAlign = Paint.Align.CENTER
            text(canvas, reply.label, l + w / 2, t + h / 2 + dp(4.5f), w - dp(16f), smallPaint, NothingStyle.background, alpha, center = true)
            smallPaint.textAlign = Paint.Align.LEFT
            replyHit.set(l, t, l + w, t + h)
            first = 1
        }
        actions.forEachIndexed { index, action ->
            val i = index + first
            val x = l + i * (w + gap)
            fillPaint.color = withAlpha(cFg, alpha * 60 / 255)
            canvas.drawRoundRect(x, t, x + w, t + h, h / 2, h / 2, fillPaint)
            smallPaint.textAlign = Paint.Align.CENTER
            text(canvas, action.label, x + w / 2, t + h / 2 + dp(4.5f), w - dp(16f), smallPaint, lighten(cFg), alpha, center = true)
            smallPaint.textAlign = Paint.Align.LEFT
            actionHits.add(RectF(x, t, x + w, t + h) to action)
        }
    }

    // ---------------------------------------------------------------- drawing helpers

    private val artworkPlaceholder = LinearGradient(0f, 0f, 1f, 1f, cFg,
        ColorUtils.blendARGB(cFg, Color.BLACK, 0.6f), Shader.TileMode.CLAMP)

    private fun drawArtwork(canvas: Canvas, a: LiveActivity, l: Float, t: Float, size: Float, radius: Float, alpha: Int) {
        val art = a.artwork
        if (art != null) { drawImage(canvas, art, l, t, size, radius, alpha); return }
        // Unit gradient stretched per call: music placeholders redraw every frame without allocating.
        matrix.setScale(size, size); matrix.postTranslate(l, t)
        artworkPlaceholder.setLocalMatrix(matrix)
        fillPaint.shader = artworkPlaceholder
        fillPaint.alpha = alpha
        canvas.drawRoundRect(l, t, l + size, t + size, radius, radius, fillPaint)
        fillPaint.shader = null
        a.appIcon?.let { drawImage(canvas, it, l + size * 0.22f, t + size * 0.22f, size * 0.56f, size * 0.16f, alpha) }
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
        fillPaint.color = withAlpha(cFg, alpha)
        canvas.drawRoundRect(l, t, l + size, t + size, radius, radius, fillPaint)
        letterPaint.textSize = size * 0.46f
        // Dark letter on the light tile; white-on-white was unreadable.
        letterPaint.color = withAlpha(NothingStyle.background, alpha)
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

    private fun drawWave(canvas: Canvas, left: Float, cy: Float, w: Float, maxH: Float, color: Int, active: Boolean, alpha: Int) =
        drawWave(canvas, left, cy, w, maxH, color, if (active) 1f else 0f, alpha)

    /**
     * Five bars, mirrored round [cy], tallest in the middle. Each follows two slow, offset sines
     * plus a soft pulse, so they sway together like a voice rather than jitter. [energy] eases
     * them between still dots (0) and full motion (1), so play and pause fade rather than snap.
     */
    private fun drawWave(canvas: Canvas, left: Float, cy: Float, w: Float, maxH: Float, color: Int, energy: Float, alpha: Int) {
        val bars = 5
        val bw = w / (bars * 2 - 1)
        fillPaint.color = withAlpha(color, alpha)
        val t = SystemClock.uptimeMillis() / 1000f
        val e = energy.coerceIn(0f, 1f)
        val pulse = .5f + .5f * sin(t * 6.1f)
        for (i in 0 until bars) {
            val shape = .55f + .45f * sin(PI.toFloat() * (i + .5f) / bars)
            val sway = .5f + .28f * sin(t * (3.1f + i * .37f) + i * 1.3f) + .22f * sin(t * (1.7f + i * .23f) - i * .8f)
            val level = (shape * (.35f + .5f * sway + .15f * pulse)).coerceIn(0f, 1f)
            val h = bw + (maxH * level - bw) * e
            val x = left + i * bw * 2
            canvas.drawRoundRect(x, cy - h / 2, x + bw, cy + h / 2, bw / 2, bw / 2, fillPaint)
        }
    }

    private fun drawPlayPause(canvas: Canvas, cx: Float, cy: Float, playing: Boolean, alpha: Int, color: Int = Color.WHITE) {
        fillPaint.color = withAlpha(color, alpha)
        val s = dp(15f)
        if (playing) {
            val bw = dp(6f)
            canvas.drawRoundRect(cx - dp(9f), cy - s, cx - dp(9f) + bw, cy + s, dp(2f), dp(2f), fillPaint)
            canvas.drawRoundRect(cx + dp(3f), cy - s, cx + dp(3f) + bw, cy + s, dp(2f), dp(2f), fillPaint)
        } else {
            iconPath.reset()
            iconPath.moveTo(cx - dp(9f), cy - s)
            iconPath.lineTo(cx + dp(13f), cy)
            iconPath.lineTo(cx - dp(9f), cy + s)
            iconPath.close()
            canvas.drawPath(iconPath, fillPaint)
        }
    }

    /** iOS-style double triangle. */
    private fun drawSkip(canvas: Canvas, cx: Float, cy: Float, forward: Boolean, alpha: Int) {
        fillPaint.color = withAlpha(Color.WHITE, alpha)
        val d = if (forward) 1f else -1f
        val s = dp(10f)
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

    private fun text(
        canvas: Canvas, s: String, x: Float, y: Float, maxW: Float, p: TextPaint, color: Int, alpha: Int,
        alignRight: Boolean = false, center: Boolean = false,
    ) {
        if (maxW <= 0f || s.isBlank()) return
        var x0 = x; var room = maxW
        if (guardCamera && !center) {
            // A line at the camera's height stops before the hole on its side, or starts after it.
            val half = cameraHalfWidth(y + p.ascent(), y + p.descent())
            if (half > 0f) {
                val cx = cameraCenter()
                if (!alignRight) {
                    if (x0 < cx - half) room = min(room, cx - half - x0)
                    else if (x0 < cx + half) { room -= cx + half - x0; x0 = cx + half }
                } else {
                    if (x0 > cx + half) room = min(room, x0 - (cx + half))
                    else if (x0 > cx - half) { room -= x0 - (cx - half); x0 = cx - half }
                }
                if (room <= dp(6f)) return
            }
        }
        val out = fitted(s, p, room)
        p.color = withAlpha(color, alpha * Color.alpha(color) / 255)
        val dx = if (alignRight && !center) x0 - p.measureText(out) else x0
        canvas.drawText(out, dx, y, p)
    }

    /**
     * Titles and subtitles that change while their activity stays (a new song, "Arriving" →
     * "Here") cross-fade through a slight blur, like Apple's content transitions, so a change in
     * width never reads as a jump.
     */
    private class Fade { var text = ""; var prev = ""; var at = 0L }
    private val fades = HashMap<String, Array<Fade>>()

    private fun fadeText(
        canvas: Canvas, a: LiveActivity, site: Int, s: String, x: Float, y: Float, maxW: Float, p: TextPaint, color: Int, alpha: Int,
        alignRight: Boolean = false, center: Boolean = false,
    ) {
        if (fades.size > 24 && a.key !in fades) fades.clear()
        val f = fades.getOrPut(a.key) { arrayOf(Fade(), Fade()) }[site]
        val now = SystemClock.uptimeMillis()
        if (s != f.text) {
            if (f.text.isNotBlank() && s.isNotBlank() && !reduceMotion) {
                f.prev = f.text; f.at = now
                rollingUntil = max(rollingUntil, now + TEXT_FADE_MS)
                kick()
            }
            f.text = s
        }
        val t = if (f.at == 0L) 1f else ((now - f.at).toFloat() / TEXT_FADE_MS).coerceIn(0f, 1f)
        if (t >= 1f) { text(canvas, s, x, y, maxW, p, color, alpha, alignRight, center); return }
        val e = easeOut(t)
        val blur = dp(TEXT_FADE_BLUR_DP)
        val old = p.maskFilter
        p.maskFilter = blurFilter(blur * e)
        text(canvas, f.prev, x, y, maxW, p, color, (alpha * (1f - e)).toInt(), alignRight, center)
        p.maskFilter = blurFilter(blur * (1f - e))
        text(canvas, s, x, y, maxW, p, color, (alpha * e).toInt(), alignRight, center)
        p.maskFilter = old
    }

    private val blurFilters = arrayOfNulls<BlurMaskFilter>(8)

    /** A few cached blur strengths (blurring text needs Android 9's hardware support). */
    private fun blurFilter(radius: Float): BlurMaskFilter? {
        if (Build.VERSION.SDK_INT < 28) return null
        val step = (radius / dp(TEXT_FADE_BLUR_DP) * (blurFilters.size - 1)).roundToInt().coerceIn(0, blurFilters.size - 1)
        if (step == 0) return null
        return blurFilters[step] ?: BlurMaskFilter(dp(TEXT_FADE_BLUR_DP) * step / (blurFilters.size - 1), BlurMaskFilter.Blur.NORMAL)
            .also { blurFilters[step] = it }
    }

    private var leadKey: String? = null
    private var leadId = 0
    private var leadAt = 0L

    /** 0 → 1 while the compact glyph or icon of the same activity is being replaced. */
    private fun leadingSwap(a: LiveActivity): Float {
        val id = (a.glyph?.ordinal ?: -1) * 31 + System.identityHashCode(a.appIcon) + a.mode.ordinal * 7919
        val now = SystemClock.uptimeMillis()
        if (a.key != leadKey) { leadKey = a.key; leadId = id; leadAt = 0L }
        else if (id != leadId) {
            leadId = id
            if (!reduceMotion) { leadAt = now; rollingUntil = max(rollingUntil, now + TEXT_FADE_MS); kick() }
        }
        if (leadAt == 0L) return 1f
        val t = ((now - leadAt).toFloat() / TEXT_FADE_MS).coerceIn(0f, 1f)
        return easeOut(t)
    }

    // Ellipsizing allocates; the same labels are drawn every frame, so remember the last results.
    private val fitSource = arrayOfNulls<String>(FIT_SLOTS)
    private val fitResult = arrayOfNulls<String>(FIT_SLOTS)
    private val fitWidth = FloatArray(FIT_SLOTS)
    private val fitSize = FloatArray(FIT_SLOTS)
    private val fitFace = arrayOfNulls<Typeface>(FIT_SLOTS)

    private fun fitted(s: String, p: TextPaint, maxW: Float): String {
        val width = kotlin.math.floor(maxW)
        val slot = ((s.hashCode() * 31 + width.toInt()) and Int.MAX_VALUE) % FIT_SLOTS
        if (fitSource[slot] === s || fitSource[slot] == s) {
            if (fitWidth[slot] == width && fitSize[slot] == p.textSize && fitFace[slot] === p.typeface) return fitResult[slot]!!
        }
        val out = TextUtils.ellipsize(s.replace('\n', ' '), p, width, TextUtils.TruncateAt.END).toString()
        fitSource[slot] = s; fitResult[slot] = out; fitWidth[slot] = width; fitSize[slot] = p.textSize; fitFace[slot] = p.typeface
        return out
    }

    // ---------------------------------------------------------------- rolling numbers

    /**
     * Any number on the island rolls when it changes: only the digits that changed move, upward
     * when the value grows and downward when it shrinks, with a short fade. Tabular figures keep
     * every digit in place.
     */
    private class Roll {
        var text = ""
        var prev = ""
        var at = 0L
        var up = true
    }
    private val rolls = HashMap<String, Roll>()
    private var rollingUntil = 0L

    private fun numberOf(s: String): Long? {
        var n = 0L; var any = false
        for (c in s) if (c in '0'..'9') { n = n * 10 + (c - '0'); any = true }
        return if (any) n else null
    }

    private fun rolling(
        canvas: Canvas, slot: String, value: String, x: Float, baseline: Float, p: TextPaint, color: Int, alpha: Int,
        alignRight: Boolean = false, travel: Float = .62f,
    ): Float {
        val r = rolls.getOrPut(slot) { Roll() }
        val now = SystemClock.uptimeMillis()
        if (value != r.text) {
            if (r.text.isNotEmpty() && !reduceMotion) {
                r.prev = r.text; r.at = now
                val a = numberOf(value); val b = numberOf(r.text)
                r.up = if (a != null && b != null) a >= b else true
                rollingUntil = max(rollingUntil, now + NUMBER_ROLL_MS)
                kick()
            }
            r.text = value
        }
        val width = p.measureText(value)
        var left = if (alignRight) x - width else x
        if (guardCamera) {
            // A number that would sit under the camera hops past it in reading direction.
            val half = cameraHalfWidth(baseline + p.ascent(), baseline + p.descent())
            val cx = cameraCenter()
            if (half > 0f && left < cx + half && left + width > cx - half)
                left = if (alignRight) cx - half - width else cx + half
        }
        val t = if (r.at == 0L) 1f else ((now - r.at).toFloat() / NUMBER_ROLL_MS).coerceIn(0f, 1f)
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        if (t >= 1f || r.prev.isEmpty()) {
            p.color = withAlpha(color, alpha)
            canvas.drawText(value, left, baseline, p)
            return left
        }
        val shift = p.textSize * travel
        val dir = if (r.up) 1f else -1f
        canvas.save()
        canvas.clipRect(min(left, x - (if (alignRight) p.measureText(r.prev) else 0f)) - dp(2f), baseline + p.ascent() - dp(1f),
            max(left + width, if (alignRight) x else x + p.measureText(r.prev)) + dp(2f), baseline + p.descent() + dp(1f))
        if (r.prev.length == value.length) {
            // Same shape: unchanged characters stay put, changed ones roll.
            for (i in value.indices) {
                val cx = left + p.measureText(value, 0, i)
                if (r.prev[i] == value[i]) {
                    p.color = withAlpha(color, alpha)
                    canvas.drawText(value, i, i + 1, cx, baseline, p)
                } else {
                    p.color = withAlpha(color, (alpha * (1f - e)).toInt())
                    canvas.drawText(r.prev, i, i + 1, cx, baseline - dir * e * shift, p)
                    p.color = withAlpha(color, (alpha * e).toInt())
                    canvas.drawText(value, i, i + 1, cx, baseline + dir * (1f - e) * shift, p)
                }
            }
        } else {
            // A digit was added or dropped (9 → 10): the whole number rolls.
            val oldLeft = if (alignRight) x - p.measureText(r.prev) else x
            p.color = withAlpha(color, (alpha * (1f - e)).toInt())
            canvas.drawText(r.prev, oldLeft, baseline - dir * e * shift, p)
            p.color = withAlpha(color, (alpha * e).toInt())
            canvas.drawText(value, left, baseline + dir * (1f - e) * shift, p)
        }
        canvas.restore()
        return left
    }

    /** One quiet bar style for every level and progress on the island. */
    private fun drawBar(canvas: Canvas, left: Float, right: Float, cy: Float, fraction: Float, color: Int, alpha: Int, thick: Float = dp(4f)) {
        if (right <= left) return
        fillPaint.color = withAlpha(cFg, alpha * 38 / 255)
        canvas.drawRoundRect(left, cy - thick / 2, right, cy + thick / 2, thick / 2, thick / 2, fillPaint)
        val f = fraction.coerceIn(0f, 1f)
        if (f <= 0f) return
        // Never shorter than its own height, so a low level still reads as a rounded dot.
        val end = max(left + thick, left + (right - left) * f)
        fillPaint.color = withAlpha(color, alpha)
        canvas.drawRoundRect(left, cy - thick / 2, end, cy + thick / 2, thick / 2, thick / 2, fillPaint)
    }

    private fun withAlpha(color: Int, alpha: Int) = ColorUtils.setAlphaComponent(color, alpha.coerceIn(0, 255))
    private fun lighten(color: Int) = ColorUtils.blendARGB(color, Color.WHITE, 0.25f)

    private fun findAction(a: LiveActivity, vararg words: String) =
        visibleActions(a).firstOrNull { act -> words.any { act.label.contains(it, ignoreCase = true) } }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val local = MotionEvent.obtain(e)
        local.setLocation(e.x / fit.scale, e.y / fit.scale)
        return try { handleTouch(local) } catch (t: Throwable) {
            CrashLog.caught(context, "touch ${activity?.mode} ${presentation}", t)
            true
        } finally { local.recycle() }
    }

    private fun handleTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_OUTSIDE -> {
                if (presentation == Presentation.EXPANDED) callbacks?.onCollapseRequest()
                return false
            }
            MotionEvent.ACTION_DOWN -> {
                hit.set(rect)
                hit.inset(-dp(10f), -dp(10f))
                secondaryHit.set(secondaryRect)
                secondaryHit.inset(-dp(4f), -dp(4f))
                touchingSecondary = secondary != null && presentation == Presentation.COMPACT && secondaryA.value > 0.5f && dropS.value > .92f && secondaryHit.contains(e.x, e.y)
                if (isConcealed || (!touchingSecondary && !hit.contains(e.x, e.y))) return false
                tracking = true
                if (!reduceMotion) {
                    rippleX = e.x; rippleY = e.y; rippleS.snap(0f); rippleS.target = 1f
                    if (!touchingSecondary && squash() > 0f) {
                        wobbleS.target = 0f
                        wobbleS.fling(-0.18f * squash())
                    }
                }
                dragging = false
                longFired = false
                downX = e.x
                downY = e.y
                downAt = e.eventTime
                val a = activity
                seeking = presentation == Presentation.EXPANDED && a?.mode == IslandMode.MUSIC &&
                    showsMediaAction(IslandBus.MEDIA_SEEK) &&
                    a.durationMs > 0L && abs(e.y - barY) < dp(16f) &&
                    e.x >= barLeft - dp(12f) && e.x <= barRight + dp(12f)
                if (seeking) seekFraction = fractionAt(e.x)
                // Touching the dots ripples them out from your finger, as in the full player.
                if (a != null && usesDots(a) && !reduceMotion && !touchingSecondary) { cardDots.ripple(0.9f, e.x, e.y); kick() }
                // Only the slider row drags; the ringer buttons below it are taps.
                volumeDragging = presentation == Presentation.EXPANDED && a?.mode == IslandMode.VOLUME &&
                    e.y < (if (showsWizard(a)) volumeDragBottom else rect.top + volumeHeight() + dp(2f))
                if (volumeDragging) setVolumeFromTouch(e.x)
                torchDragging = presentation == Presentation.EXPANDED && a?.mode == IslandMode.TORCH && !torchTouch.isEmpty &&
                    !torchOffHit.contains(e.x, e.y)
                if (torchDragging) { torchStart = torchLive ?: a?.progress ?: 1f; torchStep = -1 }
                if (touchingSecondary) bubblePress.target = if (reduceMotion) 1f else 0.94f
                else pressS.target = if (reduceMotion) 1f else if (presentation == Presentation.EXPANDED) 0.985f else 0.96f
                if (presentation == Presentation.COMPACT) postDelayed(longPress, LONG_PRESS_MS)
                callbacks?.onInteraction()
                settled = false
                kick()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return false
                val dx = e.x - downX
                val dy = e.y - downY
                if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (volumeDragging) {
                    setVolumeFromTouch(e.x)
                } else if (torchDragging) {
                    if (dragging) dragTorch(e.y)
                } else if (seeking) {
                    seekFraction = fractionAt(e.x)
                    invalidate()
                } else if (dragging) {
                    stretchS.snap(if (reduceMotion) 0f else rubber(dy))
                    kick()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!tracking) return false
                finishTouch()
                val dy = e.y - downY
                val dx = e.x - downX
                val velocityY = dy * 1000f / max(1L, e.eventTime - downAt)
                val swipe = abs(dy) > abs(dx) && (abs(dy) > dp(26f) || abs(dy) > slop && abs(velocityY) > dp(500f))
                val a = activity
                // A tap on the slider jumps there; a tap anywhere else on the card turns the light off.
                val torchSet = torchDragging && (dragging || torchTouch.contains(e.x, e.y))
                torchDragging = false
                when {
                    longFired -> Unit
                    volumeDragging -> { volumeDragging = false; sliderStretchS.target = 0f; haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK) }
                    torchSet -> {
                        if (!dragging) { torchLive = torchFraction(e.y); torchS.target = torchLive!! }
                        torchLive?.let { callbacks?.onTorchLevel(it) }
                        sliderStretchS.target = 0f
                        haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
                    }
                    seeking && a != null -> {
                        val pos = (a.durationMs * seekFraction).toLong()
                        activity = a.copy(positionMs = pos, positionUpdatedAt = SystemClock.elapsedRealtime())
                        callbacks?.onMedia(a, IslandBus.MEDIA_SEEK, pos)
                        haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
                    }
                    dragging && abs(dx) > dp(28f) && abs(dx) > abs(dy) && secondary != null -> {
                        haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
                        callbacks?.onSwitchActivity()
                    }
                    // Push the small music island sideways to skip: left for next, right for previous.
                    dragging && features.swipeTracks && a?.mode == IslandMode.MUSIC && presentation == Presentation.COMPACT &&
                        abs(dx) > dp(36f) && abs(dx) > abs(dy) * 1.4f -> {
                        haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
                        callbacks?.onMedia(a, if (dx < 0f) IslandBus.MEDIA_NEXT else IslandBus.MEDIA_PREVIOUS)
                    }
                    dragging && swipe && dy < 0f -> swipeUp()
                    // Apple's inward swipe: sideways across the island puts it away (the
                    // activity keeps running and comes back with a swipe down), or folds an open card.
                    dragging && a != null && !a.isTransient && secondary == null &&
                        (presentation == Presentation.COMPACT || presentation == Presentation.EXPANDED) &&
                        abs(dx) > dp(44f) && abs(dx) > abs(dy) * 1.6f -> swipeUp()
                    dragging && swipe && dy > 0f && a == null && hasTucked -> {
                        haptic(HapticGesture.SWIPE, HapticFeedbackConstants.CLOCK_TICK)
                        callbacks?.onUntuck()
                    }
                    dragging && swipe && dy > 0f && presentation == Presentation.COMPACT -> {
                        if (touchingSecondary) secondary?.let { callbacks?.onSecondaryExpand(it) }
                        else callbacks?.onExpandRequest()
                    }
                    !dragging -> {
                        performClick()
                        onTapUp(e.x, e.y)
                    }
                }
                seeking = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                abortTouch()
                settled = false
                kick()
                return true
            }
        }
        return tracking
    }

    private fun finishTouch() {
        tracking = false
        removeCallbacks(longPress)
        pressS.target = 1f
        bubblePress.target = 1f
        stretchS.target = 0f
        settled = false
        kick()
    }

    /** Lifecycle cancellation restores all feedback without scheduling a hidden/detached view. */
    private fun abortTouch() {
        tracking = false; dragging = false; seeking = false
        volumeDragging = false; torchDragging = false
        removeCallbacks(longPress)
        pressS.target = 1f; bubblePress.target = 1f
        stretchS.target = 0f; sliderStretchS.target = 0f
    }

    private fun rubber(dy: Float): Float {
        val limit = dp(34f)
        return sign(dy) * limit * (1f - exp(-abs(dy) / dp(140f)))
    }

    private fun fractionAt(x: Float) = ((x - barLeft) / max(1f, barRight - barLeft)).coerceIn(0f, 1f)

    private fun swipeUp() {
        val a = activity ?: return
        haptic(HapticGesture.UP, HapticFeedbackConstants.KEYBOARD_TAP)
        if (presentation == Presentation.EXPANDED && !a.isTransient) callbacks?.onCollapseRequest()
        else callbacks?.onDismiss(a)
    }

    private fun onTapUp(x: Float, y: Float) {
        if (touchingSecondary) secondary?.let { callbacks?.onOpen(it) }
        else handleTap(x, y)
    }

    private fun handleTap(x: Float, y: Float) {
        val a = activity
        if (a == null || presentation == Presentation.IDLE) {
            // The resting pill opens the home card.
            if (features.idlePill && features.homeCard) {
                haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                callbacks?.onIdleTap()
            }
            return
        }
        when (presentation) {
            Presentation.IDLE -> return
            Presentation.COMPACT -> callbacks?.onOpen(a)
            Presentation.EXPANDED -> {
                // System islands have no app to open; a tap just tucks them away.
                modeHits.firstOrNull { it.first.contains(x, y) }?.let {
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks?.onRingerMode(it.second)
                    return
                }
                // The ringer island steps to the next mode: ring → vibrate → silent → ring.
                if (a.mode == IslandMode.RINGER && features.ringerControls) a.ringer?.let { state ->
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks?.onRingerMode(when (state) {
                        RingerState.RING -> RingerState.VIBRATE
                        RingerState.VIBRATE -> RingerState.SILENT
                        RingerState.SILENT -> RingerState.RING
                        RingerState.DND_ON -> RingerState.DND_OFF
                        RingerState.DND_OFF -> RingerState.DND_ON
                    })
                    return
                }
                if (a.mode == IslandMode.TORCH) {
                    // The glyph (or anywhere but the bar) turns the flashlight off.
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks?.onTorchOff()
                    return
                }
                if (a.mode == IslandMode.VOLUME || a.mode == IslandMode.DEVICE || a.mode == IslandMode.RINGER ||
                    a.mode == IslandMode.EVENT) { callbacks?.onDismiss(a); return }
                if (!replyHit.isEmpty && replyHit.contains(x, y)) {
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks?.onReply(a)
                    return
                }
                actionHits.firstOrNull { it.first.contains(x, y) }?.let {
                    callbacks?.onAction(a, it.second)
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    return
                }
                if (a.mode == IslandMode.HOME) { callbacks?.onDismiss(a); return }
                if (a.mode == IslandMode.MUSIC && musicOutputHit.contains(x, y)) {
                    haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
                    callbacks?.onMediaOutput(a)
                    return
                }
                if (a.mode == IslandMode.MUSIC && musicArtHit.contains(x, y)) {
                    callbacks?.onDotPlayer()
                } else if (a.mode == IslandMode.MUSIC && y > barY + dp(16f)) {
                    val cx = rect.centerX()
                    val drv = showsDrive(a)
                    val pick = if (drv) drivePick(x, y) else null
                    when {
                        drv && pick == null -> callbacks?.onOpen(a)
                        drv && pick != IslandBus.MEDIA_TOGGLE -> callbacks?.onMedia(a, pick!!)
                        !drv && x < cx - dp(36f) && showsMediaAction(IslandBus.MEDIA_PREVIOUS) -> callbacks?.onMedia(a, IslandBus.MEDIA_PREVIOUS)
                        !drv && x > cx + dp(36f) && x < musicOutputHit.left && showsMediaAction(IslandBus.MEDIA_NEXT) -> callbacks?.onMedia(a, IslandBus.MEDIA_NEXT)
                        (drv || x in (cx - dp(36f))..(cx + dp(36f))) && showsMediaAction(IslandBus.MEDIA_TOGGLE) -> {
                            // Flip instantly so the button feels responsive; the real state follows.
                            activity = a.copy(
                                isPlaying = !a.isPlaying,
                                positionMs = a.livePositionMs(),
                                positionUpdatedAt = SystemClock.elapsedRealtime(),
                            )
                            callbacks?.onMedia(a, IslandBus.MEDIA_TOGGLE)
                            if (usesDots(a)) { cardDots.ripple(1f); compactDots.ripple(1f) }
                            kick()
                        }
                        else -> callbacks?.onOpen(a)
                    }
                } else {
                    callbacks?.onOpen(a)
                }
            }
        }
        haptic(HapticGesture.TAP, HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun setVolumeFromTouch(x: Float) {
        val w = max(1f, volumeRight - volumeLeft)
        val raw = (x - volumeLeft) / w
        val fraction = raw.coerceIn(0f, 1f)
        sliderStretchS.snap(rubberBand((raw - fraction) * w))
        levelS.target = fraction
        callbacks?.onVolumeChange(fraction)
        settled = false
        kick()
    }

    /** The island's current shape in view pixels (after phone-fit scaling), for guided demos. */
    /**
     * Where the island takes touches, in view pixels: where it is now plus where it is heading,
     * with its bubble and a small margin. Empty when there is nothing to touch.
     */
    fun touchBounds(out: RectF) {
        val a = activity
        if (isConcealed || a == null && !(features.idlePill && (features.homeCard || hasTucked))) { out.setEmpty(); return }
        val spec = specFor(if (a == null) Presentation.IDLE else presentation, a)
        val cx = IslandFit.center(layoutWidth() / fit.scale, spec.w, spec.cx, dp(4f))
        val top = targetTop(presentation)
        out.set(cx - spec.w / 2f, top, cx + spec.w / 2f, top + spec.h)
        if (rect.width() > 1f) out.union(rect)
        if (secondary != null && presentation == Presentation.COMPACT) {
            val c = compactCluster()
            val d = bubbleDiameter()
            out.union(c.bubbleCenter - d / 2f, top, c.bubbleCenter + d / 2f, top + d)
            if (!secondaryRect.isEmpty) out.union(secondaryRect)
        }
        val m = dp(TOUCH_MARGIN_DP)
        out.set((out.left - m) * fit.scale, max(0f, out.top - m) * fit.scale, (out.right + m) * fit.scale, (out.bottom + m) * fit.scale)
    }

    fun islandBounds(out: RectF) {
        out.set(rect.left * fit.scale, rect.top * fit.scale, rect.right * fit.scale, rect.bottom * fit.scale)
    }

    /** The detached bubble in view pixels; empty when there is none. */
    fun bubbleBounds(out: RectF) {
        out.set(secondaryRect.left * fit.scale, secondaryRect.top * fit.scale,
            secondaryRect.right * fit.scale, secondaryRect.bottom * fit.scale)
    }

    /** Where the expanded card ends, in window pixels: the reply field sits just below it. */
    fun expandedBottomPx(a: LiveActivity): Int = ((baseTop + specFor(Presentation.EXPANDED, a).h) * fit.scale).toInt()

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun refreshContentDescription() {
        val a = activity
        contentDescription = when {
            a == null -> context.getString(R.string.cd_island)
            a.mode == IslandMode.MUSIC -> context.getString(R.string.cd_now_playing, a.title, a.subtitle)
            a.mode == IslandMode.VOLUME -> "${a.title} ${IslandSignals.percent(a.progress ?: 0f)}%"
            else -> "${a.appLabel}: ${a.title}"
        } + (secondary?.let { context.getString(R.string.cd_also, it.appLabel, it.title) } ?: "")
    }

    companion object {
        private val NOTHING_GREY = NothingStyle.muted
        /** iOS secondary label on black. */
        private val APPLE_GREY = Color.rgb(142, 142, 147)
        private val APPLE_RED = Color.rgb(255, 69, 58)
        private const val LONG_PRESS_MS = 350L
        /** Wallpaper stage height below the island's top; taller than any expanded card. */
        private const val WALLPAPER_STAGE_DP = 240f
        private const val SHEEN_MS = 800L
        private const val INTRO_HOLD_MS = 190L
        private const val RETURN_HOLD_MS = 110L
        /** The fly-in from an app: long enough to read, short enough to feel snappy. */
        private const val APP_MORPH_MS = 560L
        private const val LANDSCAPE_BODY = 0.55f
        private const val FIELD_FADE_MS = 900L
        private const val ROLL_MS = 240L
        private const val OUTLINE_EVENT_MS = 4_000L
        private const val RINGER_HEIGHT_DP = 46f
        private const val RINGER_ROW_DP = 52f
        private const val IDLE_PILL_WIDTH_DP = 96f
        private const val APPLE_PILL_WIDTH_DP = 124f
        private const val APPLE_SPLIT_WIDTH_DP = 166f
        private const val TOUCH_MARGIN_DP = 10f
        private val RINGER_ORDER = arrayOf(RingerState.RING, RingerState.VIBRATE, RingerState.SILENT)
        private const val ART_BLUR_TINY = 6
        private const val ART_BLUR_SIZE = 24
        private const val ART_DIM = 0.42f
        private const val RINGER_ANIM_MS = 900L
        private const val GLOW_STEPS = 16
        private const val GLOW_REACH_DP = 10f
        private val SILENT_RED = Color.rgb(255, 92, 72)
        private val DND_PURPLE = Color.rgb(150, 132, 255)
        private const val NUMBER_ROLL_MS = 260L
        private const val TEXT_FADE_MS = 300L
        /** Frame spacing for slow, small motion, chosen for battery (see continuousDelay). */
        private const val COMPACT_WAVE_FRAME_MS = 50L
        private const val SCENE_FADE_MS = 360L
        private const val COMPACT_CLOCK_FRAME_MS = 100L
        private const val BUBBLE_FRAME_MS = 66L
        private const val TEXT_FADE_BLUR_DP = 4f
        private const val FIT_SLOTS = 48
        private const val SHORT_COMPACT_WIDTH_DP = 168f
        private const val SHORT_SPLIT_WIDTH_DP = 140f
        private const val MEDIUM_WIDTH_DP = 360f
        private const val MEDIUM_HEIGHT_DP = 60f
        /** A live update card without progress, buttons or a detail line. */
        private const val LIVE_BASE_DP = 104f
        private const val TORCH_SEND_MS = 70L
        private const val SCORE_BASE_DP = 118f
        private const val SCORE_CHASE_DP = 14f
        private const val SCORE_SUMMARY_DP = 24f
        private val BALL_RED = Color.rgb(255, 69, 58)
        private val NOTHING_BADGE = Color.rgb(44, 44, 46)
        private val REC_RED = Color.rgb(255, 59, 48)
        /** A medium pill's two text lines, measured from the bottom of the camera hole. */
        private const val MEDIUM_TEXT_BLOCK_DP = 44f
        private const val VOLUME_WIDTH_DP = 300f
        private const val VOLUME_HEIGHT_DP = 54f
        private const val VOLUME_SCENE_EXTRA_DP = 60f
        private val ALARM = Color.rgb(255, 184, 28)
    }
}
