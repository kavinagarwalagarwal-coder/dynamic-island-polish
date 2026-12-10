package com.dynamicdroid.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Debug-build only. Posts demo activities to the real overlay so every card can be checked
 * from adb, for example:
 *
 *   adb shell am start -n io.github.kavinagarwalagarwal.dynamicdroid/com.dynamicdroid.app.DebugCardActivity \
 *       --es mode torch
 *   ... --es mode device|download|alarm|ringer|event|torch|sleep|home|live|cricket
 *
 * Never part of a release build.
 */
class DebugActivityReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.dynamicdroid.app.DEBUG_ACTIVITY") return
        val key = intent.getStringExtra("id") ?: "debug"
        if (intent.getBooleanExtra("remove", false)) {
            IslandBus.remove(key)
            return
        }
        runCatching {
            context.startForegroundService(Intent(context, IslandOverlayService::class.java))
        }
        val activity = DebugDemo.build(intent, key)
        Handler(Looper.getMainLooper()).postDelayed({ IslandBus.post(activity) }, 700L)
    }
}
