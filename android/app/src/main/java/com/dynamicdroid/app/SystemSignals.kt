package com.dynamicdroid.app

import android.Manifest
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.MediaRecorder
import android.os.BatteryManager
import android.os.Handler
import android.os.PowerManager
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.concurrent.Executor

/**
 * Real OS sources for the system-catalogue pings, so they fire without the debug receiver.
 *
 * - volume / brightness: a ContentObserver on the settings provider (hardware keys write there)
 * - Bluetooth / AirPods connect and disconnect: ACL broadcasts
 * - microphone in use: AudioManager's recording callback (orange privacy dot)
 * - camera in use: CameraManager availability (green privacy dot)
 * - hotspot: tether-state broadcasts
 * - silent switch: ringer-mode broadcasts
 * - low battery: 20 % / 10 % thresholds, re-armed when charging starts
 *
 * - a connected wearable: the ACL broadcast's BluetoothClass device class
 * - car mode / Android Auto: ACTION_ENTER_CAR_MODE and ACTION_EXIT_CAR_MODE
 * - StandBy analogue: charging starting while docked or with the screen off
 *
 * Screen capture has no public "someone is recording" callback for other apps, so RECORDING is
 * still driven by the debug receiver (or the app's own capture session). Likewise there is no
 * public "a cast/screen share started" broadcast (MediaRouter's route callbacks are system
 * API) and no Face ID failure to observe, so CAST and FACE_FAIL stay debug paths.
 */
class SystemSignals(
    private val context: Context,
    private val post: (LiveActivity) -> Unit,
    private val remove: (String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val executor: Executor = ContextCompat.getMainExecutor(context)
    private val resolver = context.contentResolver
    private val audio = context.getSystemService(AudioManager::class.java)

    private val lastVolumes = intArrayOf(-1, -1, -1)
    private var lastBrightness = -1
    private var volumeReceiverRegistered = false
    private var lastRinger = -1
    private var micOn = false
    private var cameraOn = false
    private var hotspotOn = false
    private var bluetoothOn = false
    private var low20 = false
    private var low10 = false
    private var wasCharging = false
    private var memoPackage: String? = null
    private var deviceCallbackRegistered = false

    private fun ping(
        key: String,
        mode: IslandMode,
        title: String,
        subtitle: String,
        level: Float = 0f,
    ): LiveActivity = LiveActivity(
        key = key,
        packageName = "android",
        mode = mode,
        title = title,
        subtitle = subtitle,
        appLabel = "System",
        appIcon = null,
        artwork = null,
        accent = NothingStyle.foreground,
        level = level,
    )

    // ------------------------------------------------------------ settings observer

    private val settingsObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            readVolume()
            readBrightness()
        }
    }

    // Fallback for devices where the settings ContentObserver is not notified on volume changes.
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != "android.media.VOLUME_CHANGED_ACTION") return
            val stream = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
            val value = intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
            if (stream < 0 || value < 0) return
            notifyVolume(stream, value)
        }
    }

    private fun readVolume() {
        val am = audio ?: return
        // Volume keys may target the music, ring or system stream depending on what is active, so
        // watch all three: a change in any of them shows the volume bar instead of missing it.
        val streams = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_SYSTEM)
        for (i in streams.indices) {
            val stream = streams[i]
            val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
            val settingKey = when (stream) {
                AudioManager.STREAM_MUSIC -> "volume_music"
                AudioManager.STREAM_RING -> "volume_ring"
                else -> "volume_system"
            }
            val setting = runCatching { Settings.System.getInt(resolver, settingKey, -1) }.getOrDefault(-1)
            val v = if (setting >= 0) setting else am.getStreamVolume(stream)
            if (lastVolumes[i] < 0) { lastVolumes[i] = v; continue }
            if (v == lastVolumes[i]) continue
            lastVolumes[i] = v
            val pct = Math.round(v * 100f / max)
            post(ping("volume", IslandMode.VOLUME, "Volume", "$pct%", v / max.toFloat()))
            return
        }
    }

    private fun readBrightness() {
        // Under adaptive brightness the OS changes the level constantly; showing the bar for
        // every step is noisy, so only show it for manual brightness changes.
        val mode = runCatching {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        }.getOrDefault(Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) return
        val v = runCatching {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(-1)
        if (v < 0) return
        if (lastBrightness < 0) { lastBrightness = v; return }
        if (v == lastBrightness) return
        lastBrightness = v
        val level = (v / 255f).coerceIn(0f, 1f)
        post(ping("brightness", IslandMode.BRIGHTNESS, "Brightness", "${Math.round(level * 100)}%", level))
    }

    /**
     * Pushes a volume bar for an arbitrary stream. Used by the accessibility key handler and the
     * VOLUME_CHANGED broadcast fallback so the island follows a key press even when the settings
     * observer is not notified.
     */
    fun notifyVolume(stream: Int, value: Int? = null) {
        val am = audio ?: return
        if (!IslandFeatures.read(context).volume) return
        val max = runCatching { am.getStreamMaxVolume(stream) }.getOrDefault(0).coerceAtLeast(1)
        val v = value ?: runCatching { am.getStreamVolume(stream) }.getOrDefault(0)
        val idx = when (stream) {
            AudioManager.STREAM_MUSIC -> 0
            AudioManager.STREAM_RING -> 1
            AudioManager.STREAM_SYSTEM -> 2
            else -> -1
        }
        if (idx >= 0) lastVolumes[idx] = v
        val pct = Math.round(v * 100f / max)
        post(ping("volume", IslandMode.VOLUME, "Volume", "$pct%", v / max.toFloat()))
    }

    // ------------------------------------------------------------ receivers

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level < 0) return
            val pct = level * 100 / scale
            val charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
                setOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
            if (charging) {
                low20 = false; low10 = false
                // iOS shows a rich charging card once, as the cable goes in, then step aside.
                if (!wasCharging) {
                    wasCharging = true
                    // StandBy analogue: plugged in on a dock / with the screen off, the charging
                    // moment is a nightstand state rather than a card over the app.
                    val idle = !(context.getSystemService(PowerManager::class.java)?.isInteractive ?: true) ||
                        intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) == BatteryManager.BATTERY_PLUGGED_DOCK
                    if (idle) {
                        post(ping("standby", IslandMode.STANDBY, "Charging", "Docked"))
                        return
                    }
                    val bm = context.getSystemService(BatteryManager::class.java)
                    val ms = runCatching { bm?.computeChargeTimeRemaining() ?: -1L }.getOrDefault(-1L)
                    val minutes = if (ms > 0L) (ms / 60_000L).toInt().coerceAtLeast(1) else null
                    val eta = minutes?.let {
                        if (it >= 60) "${it / 60}h ${it % 60}m until full" else "${it}m until full"
                    } ?: "Charging"
                    post(
                        LiveActivity(
                            key = "charging",
                            packageName = "android",
                            mode = IslandMode.CHARGING,
                            title = "$pct%",
                            subtitle = eta,
                            appLabel = "Battery",
                            appIcon = null,
                            artwork = null,
                            accent = NothingStyle.foreground,
                            level = pct / 100f,
                            batteryPercent = pct,
                            chargeMinutes = minutes,
                        )
                    )
                }
                return
            }
            if (wasCharging) { wasCharging = false; remove("charging") }
            when {
                pct <= 10 && !low10 -> {
                    low10 = true
                    post(ping("low-battery", IslandMode.LOW_BATTERY, "10%", "Low battery"))
                }
                pct <= 20 && !low20 -> {
                    low20 = true
                    post(ping("low-battery", IslandMode.LOW_BATTERY, "20%", "Low battery"))
                }
                pct > 20 -> { low20 = false; low10 = false }
            }
        }
    }

    /** Car mode / Android Auto: the two public broadcasts the platform sends when projecting. */
    private var carMode = false
    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                "android.app.action.ENTER_CAR_MODE" -> {
                    if (carMode) return
                    carMode = true
                    post(ping("carplay", IslandMode.CAR, "Car mode", "Connected"))
                }
                "android.app.action.EXIT_CAR_MODE" -> {
                    if (!carMode) return
                    carMode = false
                    remove("carplay")
                }
            }
        }
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val mode = intent.getIntExtra(AudioManager.EXTRA_RINGER_MODE, -1)
            if (mode < 0) return
            if (lastRinger < 0) { lastRinger = mode; return }
            if (mode == lastRinger) return
            lastRinger = mode
            if (mode == AudioManager.RINGER_MODE_NORMAL) remove("silent")
            else post(ping("silent", IslandMode.SILENT, "Silent", "Ringer off"))
        }
    }

    private val bluetoothReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    if (bluetoothOn) return
                    bluetoothOn = true
                    val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    val name = runCatching {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                            PackageManager.PERMISSION_GRANTED
                        ) device?.name
                        else null
                    }.getOrNull()
                    // A wearable gets the watch ping (Apple Watch analogue); everything else is
                    // the AirPods-style "connected" ping.
                    val wearable = runCatching {
                        device?.bluetoothClass?.deviceClass == BluetoothClass.Device.WEARABLE_WRIST_WATCH ||
                            device?.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.WEARABLE
                    }.getOrDefault(false)
                    if (wearable) post(ping("watch", IslandMode.WATCH, name ?: "Watch", "Connected"))
                    else post(ping("bluetooth", IslandMode.AIRPODS, name ?: "Bluetooth", "Connected"))
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    if (!bluetoothOn) return
                    bluetoothOn = false
                    remove("bluetooth")
                }
            }
        }
    }

    private fun setHotspot(active: Boolean) {
        if (active == hotspotOn) return
        hotspotOn = active
        if (active) post(LiveActivity(
            key = "hotspot", packageName = "android", mode = IslandMode.HOTSPOT,
            title = "Hotspot", subtitle = "Sharing connection", appLabel = "Hotspot",
            appIcon = null, artwork = null, accent = NothingStyle.foreground,
        ))
        else remove("hotspot")
    }

    private var tetherRegistration: Any? = null

    /**
     * Tethering state has no public listener a normal app can register (TetheringManager is
     * system API), so the callback is reached reflectively and simply stays unwired if the
     * platform hides it.
     */
    private fun registerTethering() {
        runCatching {
            val cls = Class.forName("android.net.TetheringManager")
            val mgr = context.getSystemService(cls) ?: return@runCatching
            val cbCls = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            val proxy = java.lang.reflect.Proxy.newProxyInstance(cls.classLoader!!, arrayOf(cbCls)) { _, method, args ->
                when (method.name) {
                    "onTetheringStarted" -> setHotspot(true)
                    "onTetheringStopped" -> setHotspot(false)
                    "onTetheredInterfacesChanged" ->
                        setHotspot((args?.firstOrNull() as? List<*>)?.isNotEmpty() == true)
                }
                null
            }
            cls.getMethod(
                "registerTetheringEventCallback",
                java.util.concurrent.Executor::class.java,
                cbCls,
            ).invoke(mgr, executor, proxy)
            tetherRegistration = Triple(cls, mgr, proxy)
        }
    }

    private fun unregisterTethering() {
        val reg = tetherRegistration as? Triple<*, *, *> ?: return
        runCatching {
            val cls = reg.first as Class<*>
            val cbCls = Class.forName("android.net.TetheringManager\$TetheringEventCallback")
            cls.getMethod("unregisterTetheringEventCallback", cbCls).invoke(reg.second, reg.third)
        }
        tetherRegistration = null
    }

    // ------------------------------------------------------------ privacy

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
            val active = configs.isNotEmpty()
            // An app capturing voice gets a live activity (Voice Memos analogue) instead of the
            // one-glyph privacy ping; the state itself comes from AudioService, not the debug app.
            val voice = configs.firstOrNull { isVoiceSource(it.audioSource) }
            if (voice != null) {
                if (memoPackage == null) {
                    // getClientPackageName is not in the public SDK surface this build compiles
                    // against, so read it reflectively; null just means "an app is recording".
                    val pkg = runCatching {
                        voice.javaClass.getMethod("getClientPackageName").invoke(voice) as? String
                    }.getOrNull()
                    memoPackage = pkg ?: "recording"
                    post(
                        LiveActivity(
                            key = "voice-memo",
                            packageName = pkg ?: "android",
                            mode = IslandMode.VOICE_MEMO,
                            title = if (pkg != null) AppStyle.label(context, pkg) else "Voice recording",
                            subtitle = "Recording",
                            appLabel = "Microphone",
                            appIcon = if (pkg != null) AppStyle.icon(context, pkg) else null,
                            artwork = null,
                            accent = NothingStyle.foreground,
                            chronometerBase = System.currentTimeMillis(),
                            chronometerCountDown = false,
                        )
                    )
                }
            } else if (memoPackage != null) {
                memoPackage = null
                remove("voice-memo")
            }
            if (active == micOn) return
            micOn = active
            if (active) {
                if (voice == null) post(ping("mic", IslandMode.MICROPHONE, "Microphone", "In use"))
            } else remove("mic")
        }
    }

    /** Mic, voice-recognition, voice-communication, camcorder and unprocessed capture. */
    private fun isVoiceSource(source: Int): Boolean = source == MediaRecorder.AudioSource.MIC ||
        source == MediaRecorder.AudioSource.VOICE_RECOGNITION ||
        source == MediaRecorder.AudioSource.VOICE_COMMUNICATION ||
        source == MediaRecorder.AudioSource.CAMCORDER ||
        source == MediaRecorder.AudioSource.UNPROCESSED

    // ------------------------------------------------------------ routes

    /**
     * AirPlay analogue. android.media.MediaRouter's remote-route types are system API on this
     * build, so this uses the public AudioManager output list instead: a Bluetooth/HDMI/USB sink
     * is what a remote route looks like here. Local speaker-only playback leaves both null (every
     * state the emulator can reach), and the card then draws no route row at all.
     */
    private fun readRoutes() {
        val am = audio ?: return
        val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }
            .getOrDefault(emptyArray())
        fun AudioDeviceInfo.external() = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_HEARING_AID ||
            type == AudioDeviceInfo.TYPE_HDMI || type == AudioDeviceInfo.TYPE_HDMI_ARC

        MediaRoutes.remoteAudio = outputs.firstOrNull { it.external() }?.productName?.toString()
        MediaRoutes.remoteDisplay = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC
        }?.productName?.toString()
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = readRoutes()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = readRoutes()
    }

    private fun startRoutes() {
        if (deviceCallbackRegistered) return
        runCatching { audio?.registerAudioDeviceCallback(deviceCallback, handler) }
        deviceCallbackRegistered = true
        readRoutes()
    }

    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            if (cameraOn) return
            cameraOn = true
            post(ping("camera", IslandMode.CAMERA, "Camera", "In use"))
        }

        override fun onCameraAvailable(cameraId: String) {
            if (!cameraOn) return
            cameraOn = false
            remove("camera")
        }
    }

    // ------------------------------------------------------------ lifecycle

    fun start() {
        // Seed the values so registering the observers does not fire a fake ping.
        readVolume()
        readBrightness()
        lastRinger = audio?.ringerMode ?: -1
        // A sticky battery broadcast arrives right after registering. Seed from it so starting
        // the service while already charging does not show a fresh charging card.
        runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { sticky ->
                wasCharging = sticky.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in
                    setOf(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL)
                val l = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val s = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (l >= 0) {
                    val p = l * 100 / s
                    low20 = p <= 20
                    low10 = p <= 10
                }
            }
        }
        resolver.registerContentObserver(Settings.System.CONTENT_URI, true, settingsObserver)
        if (!volumeReceiverRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    context, volumeReceiver,
                    IntentFilter("android.media.VOLUME_CHANGED_ACTION"),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                volumeReceiverRegistered = true
            }
        }
        ContextCompat.registerReceiver(
            context, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )
        ContextCompat.registerReceiver(
            context, ringerReceiver, IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
        val btFilter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context, bluetoothReceiver, btFilter, ContextCompat.RECEIVER_EXPORTED)
        val carFilter = IntentFilter().apply {
            addAction("android.app.action.ENTER_CAR_MODE")
            addAction("android.app.action.EXIT_CAR_MODE")
        }
        ContextCompat.registerReceiver(context, carReceiver, carFilter, ContextCompat.RECEIVER_EXPORTED)
        registerTethering()
        runCatching { audio?.registerAudioRecordingCallback(recordingCallback, handler) }
        startRoutes()
        val cm = context.getSystemService(CameraManager::class.java)
        runCatching { cm?.registerAvailabilityCallback(executor, cameraCallback) }
        this.cameraManager = cm
    }

    private var cameraManager: CameraManager? = null

    fun stop() {
        resolver.unregisterContentObserver(settingsObserver)
        if (volumeReceiverRegistered) {
            runCatching { context.unregisterReceiver(volumeReceiver) }
            volumeReceiverRegistered = false
        }
        runCatching { context.unregisterReceiver(batteryReceiver) }
        runCatching { context.unregisterReceiver(ringerReceiver) }
        runCatching { context.unregisterReceiver(bluetoothReceiver) }
        runCatching { context.unregisterReceiver(carReceiver) }
        unregisterTethering()
        runCatching { audio?.unregisterAudioRecordingCallback(recordingCallback) }
        if (deviceCallbackRegistered) {
            runCatching { audio?.unregisterAudioDeviceCallback(deviceCallback) }
            deviceCallbackRegistered = false
        }
        MediaRoutes.remoteAudio = null
        MediaRoutes.remoteDisplay = null
        runCatching { cameraManager?.unregisterAvailabilityCallback(cameraCallback) }
        handler.removeCallbacksAndMessages(null)
    }
}
