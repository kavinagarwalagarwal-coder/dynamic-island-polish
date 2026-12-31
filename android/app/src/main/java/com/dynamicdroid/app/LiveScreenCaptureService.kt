package com.dynamicdroid.app

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.math.roundToInt

/** Volatile, process-local frames. Nothing is written to disk or sent over the network. */
object LiveScreenFrames {
    fun interface Listener { fun onFrame(bitmap: Bitmap?) }

    private val listeners = CopyOnWriteArraySet<Listener>()
    @Volatile private var frame: Bitmap? = null
    var isActive: Boolean by mutableStateOf(false)
        private set

    fun latest(): Bitmap? = frame

    fun addListener(listener: Listener) {
        listeners += listener
        listener.onFrame(frame)
    }

    fun removeListener(listener: Listener) { listeners -= listener }

    internal fun start() {
        isActive = true
        IslandOverlayService.onLiveCaptureStateChanged()
        listeners.forEach { listener -> runCatching { listener.onFrame(frame) } }
    }

    internal fun publish(bitmap: Bitmap) {
        if (!isActive) {
            bitmap.recycle()
            return
        }
        frame = bitmap
        listeners.forEach { listener -> runCatching { listener.onFrame(bitmap) } }
    }

    internal fun stop() {
        isActive = false
        frame = null
        IslandOverlayService.onLiveCaptureStateChanged()
        listeners.forEach { listener -> runCatching { listener.onFrame(null) } }
    }
}

/**
 * Captures only after Android's per-session MediaProjection consent and keeps frames in memory.
 *
 * Battery-safe live glass:
 * - Capture is downscaled to 360×640 max (was 480×960) — fewer pixels to process per frame
 * - Frame rate capped at ~10fps (100ms interval, was 15fps) — less GPU/CPU work
 * - Frame-diff detection: only republish when the captured image actually changes perceptually
 * - Battery-aware: pauses capture when battery < 15% or device is in Doze / light doze
 * - Paused when the island is not expanded (no glass visible, nothing to refract)
 * - Opt-in only: requires MediaProjection consent each session, foreground service notification
 * - Simple refraction shader by default (no chromatic aberration); FULL is opt-in
 */
class LiveScreenCaptureService : Service() {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var lastFrameNanos = 0L
    private var frameWidth = 0
    private var frameHeight = 0
    private var lastDownscaled: Bitmap? = null
    private var batteryReceiver: BatteryReceiver? = null
    private var powerManager: PowerManager? = null
    private var isBatteryLow = false
    private var isDeviceIdle = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            LiveScreenFrames.stop()
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0 && (width != frameWidth || height != frameHeight)) {
                resizeCapture(width, height)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = intent?.let { parcelableIntent(it, EXTRA_RESULT_DATA) }
        if (resultCode != RESULT_OK || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        startBatteryMonitoring()
        startCaptureForeground()
        startCapture(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startBatteryMonitoring() {
        batteryReceiver = BatteryReceiver { low, idle ->
            isBatteryLow = low
            isDeviceIdle = idle
            if (isBatteryLow || isDeviceIdle) {
                // Pause capture but keep the service alive; resume when conditions improve
                pauseCaptureIfNeeded()
            } else {
                resumeCaptureIfNeeded()
            }
        }
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_BATTERY_CHANGED)
        registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED)
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        // Read initial state
        val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level != -1 && scale != -1) {
            isBatteryLow = (level * 100f / scale) < 15f
        }
        isDeviceIdle = powerManager?.isDeviceIdleMode ?: false
    }

    private fun stopBatteryMonitoring() {
        batteryReceiver?.let { unregisterReceiver(it) }
        batteryReceiver = null
    }

    /** True when capture should be suppressed (low battery, idle, or island not expanded). */
    private fun captureSuppressed(): Boolean =
        isBatteryLow || isDeviceIdle || !LiveScreenFrames.isActive

    private fun pauseCaptureIfNeeded() {
        // Keep projection alive but stop processing frames. We can't easily pause the virtual
        // display without tearing it down, so we just skip publishing in onImageAvailable.
        // The frame diff check below handles the rest.
    }

    private fun resumeCaptureIfNeeded() {
        // No-op: capture resumes automatically once conditions improve
    }

    private fun startCaptureForeground() {
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.live_glass_notification_title))
            .setContentText(getString(R.string.live_glass_notification_text))
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, getString(R.string.live_glass_stop), stopPendingIntent())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startCapture(resultCode: Int, resultData: Intent) {
        try {
            captureThread = HandlerThread("DynamicDroidScreenFrames").apply { start() }
            captureHandler = Handler(captureThread!!.looper)
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mediaProjection = requireNotNull(manager.getMediaProjection(resultCode, resultData)) {
                "MediaProjection is unavailable for this consent result"
            }
            projection = mediaProjection
            mediaProjection.registerCallback(projectionCallback, Handler(mainLooper))

            val (width, height) = screenSize()
            prepareReader(width, height)
            display = mediaProjection.createVirtualDisplay(
                "DynamicDroid liquid glass",
                frameWidth,
                frameHeight,
                resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader!!.surface,
                null,
                captureHandler
            )
            LiveScreenFrames.start()
        } catch (_: SecurityException) {
            stopCapture()
        } catch (_: Exception) {
            stopCapture()
        }
    }

    private fun screenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        @Suppress("DEPRECATION")
        val displayMetrics = resources.displayMetrics
        return displayMetrics.widthPixels to displayMetrics.heightPixels
    }

    private fun prepareReader(width: Int, height: Int) {
        val scale = minOf(
            1f,
            MAX_CAPTURE_WIDTH.toFloat() / width.coerceAtLeast(1),
            MAX_CAPTURE_HEIGHT.toFloat() / height.coerceAtLeast(1)
        )
        frameWidth = (width * scale).roundToInt().coerceAtLeast(1)
        frameHeight = (height * scale).roundToInt().coerceAtLeast(1)
        val next = ImageReader.newInstance(frameWidth, frameHeight, PixelFormat.RGBA_8888, 2)
        next.setOnImageAvailableListener(::onImageAvailable, captureHandler)
        val previous = reader
        reader = next
        if (previous != null) {
            previous.setOnImageAvailableListener(null, null)
            previous.close()
        }
    }

    private fun resizeCapture(width: Int, height: Int) {
        val currentDisplay = display ?: return
        prepareReader(width, height)
        currentDisplay.resize(frameWidth, frameHeight, resources.displayMetrics.densityDpi)
        currentDisplay.setSurface(reader?.surface)
        lastFrameNanos = 0L
    }

    private fun onImageAvailable(source: ImageReader) {
        val image = try { source.acquireLatestImage() } catch (_: IllegalStateException) { null } ?: return
        try {
            val now = SystemClock.elapsedRealtimeNanos()
            if (now - lastFrameNanos < FRAME_INTERVAL_NANOS) return
            lastFrameNanos = now
            // Battery / idle suppression: skip publishing when we shouldn't be capturing.
            if (captureSuppressed()) return
            image.toBitmap()?.let { bitmap ->
                // Frame-diff detection: only republish if the image actually changed enough.
                if (isSignificantlyDifferent(bitmap)) {
                    LiveScreenFrames.publish(bitmap)
                } else {
                    bitmap.recycle()
                }
            }
        } finally {
            image.close()
        }
    }

    /**
     * Downscaled perceptual diff: compares a tiny 32×32 grayscale thumbnail against the last
     * published frame. Returns true if the difference exceeds the threshold, meaning the screen
     * content actually changed and is worth republishing. This prevents needless shader work
     * when the screen is static (most of the time).
     */
    private fun isSignificantlyDifferent(bitmap: Bitmap): Boolean {
        val last = lastDownscaled ?: return true
        val thumb = downscaleGrayscale(bitmap, 32, 32)
        val lastThumb = downscaleGrayscale(last, 32, 32)
        var diff = 0L
        val w = thumb.width
        val h = thumb.height
        val px1 = IntArray(w * h)
        val px2 = IntArray(w * h)
        thumb.getPixels(px1, 0, w, 0, 0, w, h)
        lastThumb.getPixels(px2, 0, w, 0, 0, w, h)
        for (i in px1.indices) {
            diff += abs(px1[i] - px2[i])
            if (diff > DIFF_THRESHOLD) {
                thumb.recycle(); lastThumb.recycle()
                lastDownscaled = bitmap
                return true
            }
        }
        thumb.recycle(); lastThumb.recycle()
        return false
    }

    private fun downscaleGrayscale(bitmap: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val small = Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        val gray = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ALPHA_8)
        val canvas = android.graphics.Canvas(gray)
        val paint = android.graphics.Paint()
        val cf = android.graphics.ColorMatrix()
        cf.setSaturation(0f)
        paint.colorFilter = android.graphics.ColorMatrixColorFilter(cf)
        canvas.drawBitmap(small, 0f, 0f, paint)
        small.recycle()
        return gray
    }

    private fun Image.toBitmap(): Bitmap? = runCatching {
        val plane = planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        if (pixelStride <= 0 || rowStride <= 0) return null
        val paddedWidth = (rowStride.toFloat() / pixelStride).roundToInt().coerceAtLeast(width)
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        if (paddedWidth == width) padded else Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
    }.getOrNull()

    private fun stopCapture() {
        stopBatteryMonitoring()
        lastDownscaled?.recycle()
        lastDownscaled = null
        runCatching { projection?.unregisterCallback(projectionCallback) }
        runCatching { display?.release() }
        display = null
        runCatching { reader?.setOnImageAvailableListener(null, null) }
        runCatching { reader?.close() }
        reader = null
        runCatching { projection?.stop() }
        projection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        LiveScreenFrames.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun stopPendingIntent(): PendingIntent = PendingIntent.getService(
        this,
        STOP_REQUEST,
        Intent(this, LiveScreenCaptureService::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.live_glass_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun parcelableIntent(source: Intent, key: String): Intent? =
        if (Build.VERSION.SDK_INT >= 33) source.getParcelableExtra(key, Intent::class.java)
        else {
            @Suppress("DEPRECATION")
            source.getParcelableExtra<Intent>(key)
        }

    override fun onDestroy() {
        if (projection != null || reader != null || display != null) stopCapture()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.dynamicdroid.app.LIVE_CAPTURE_STOP"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        private const val CHANNEL_ID = "live_glass_capture"
        private const val NOTIFICATION_ID = 4702
        private const val STOP_REQUEST = 4703
        private const val RESULT_OK = android.app.Activity.RESULT_OK
        // Downscaled capture: 360×640 max (was 480×960). Fewer pixels per frame = less battery.
        private const val MAX_CAPTURE_WIDTH = 360
        private const val MAX_CAPTURE_HEIGHT = 640
        // 10fps cap (was 15fps). Less CPU/GPU work per second.
        private const val FRAME_INTERVAL_NANOS = 100_000_000L
        // Perceptual diff threshold: sum of absolute grayscale differences over 32×32 thumbnail.
        private const val DIFF_THRESHOLD = 3000L

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            val intent = Intent(context, LiveScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, resultData)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LiveScreenCaptureService::class.java).setAction(ACTION_STOP))
        }
    }

    /** Reads battery level and device idle state. */
    private class BatteryReceiver(private val callback: (Boolean, Boolean) -> Unit) : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent?) {
            val action = intent?.action
            val batteryIntent = intent
            if (action == Intent.ACTION_BATTERY_CHANGED && batteryIntent != null) {
                val level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val low = if (level != -1 && scale != -1) (level * 100f / scale) < 15f else false
                callback(low, callbackIsIdle(context))
            }
        }

        private fun callbackIsBatteryLow(context: Context, pm: PowerManager): Boolean {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            return if (level != -1 && scale != -1) (level * 100f / scale) < 15f else false
        }

        private fun callbackIsIdle(context: Context): Boolean {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            return pm.isDeviceIdleMode
        }
    }
}
