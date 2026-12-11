// Myspoti (https://github.com/kota-zo/myspoti), GPL-3.0.
// Reuse requires credit to Myspoti, these notices kept, and your full source published under GPL-3.0.
package com.music.spotui.di

import android.os.SystemClock
import android.util.Log
import app.myspoti.host.android.AppLog

/**
 * Lightweight monotonic `[PERF]` timing instrumentation for cold start, first frame,
 * tap-to-dispatch, tap-to-sound, and main-thread skip latency.
 */
object PerfTrace {
    private const val TAG = "ReveraPerf"

    @Volatile private var appCreateStartMs: Long = SystemClock.elapsedRealtime()
    @Volatile private var firstFrameLogged: Boolean = false

    @Volatile private var pendingTapUri: String = ""
    @Volatile private var pendingTapAtMs: Long = 0L
    @Volatile private var pendingDispatchedLogged: Boolean = false

    fun onAppCreateStart() {
        appCreateStartMs = SystemClock.elapsedRealtime()
    }

    fun onAppCreateEnd() {
        val elapsed = (SystemClock.elapsedRealtime() - appCreateStartMs).coerceAtLeast(0L)
        Log.i(TAG, "[PERF] cold_start_app_ms=$elapsed")
        AppLog.d("[PERF] cold_start_app_ms=$elapsed")
    }

    fun markFirstFrame() {
        if (firstFrameLogged) return
        firstFrameLogged = true
        val elapsed = (SystemClock.elapsedRealtime() - appCreateStartMs).coerceAtLeast(0L)
        Log.i(TAG, "[PERF] cold_start_first_frame_ms=$elapsed")
        AppLog.d("[PERF] cold_start_first_frame_ms=$elapsed")
    }

    fun markTap(trackUri: String) {
        if (trackUri.isBlank()) return
        val now = SystemClock.elapsedRealtime()
        if (pendingTapUri == trackUri && now - pendingTapAtMs in 0L..500L) return
        pendingTapUri = trackUri
        pendingTapAtMs = now
        pendingDispatchedLogged = false
    }

    fun markDispatched(trackUri: String, path: String) {
        val at = pendingTapAtMs
        if (at <= 0L || pendingDispatchedLogged || (pendingTapUri.isNotBlank() && pendingTapUri != trackUri)) return
        pendingDispatchedLogged = true
        val ms = (SystemClock.elapsedRealtime() - at).coerceAtLeast(0L)
        Log.i(TAG, "[PERF] tap_to_dispatch_ms=$ms path=$path track=$trackUri")
        AppLog.d("[PERF] tap_to_dispatch_ms=$ms path=$path")
    }

    fun markAudioConfirmed(trackUri: String, source: String) {
        val at = pendingTapAtMs
        if (at <= 0L || pendingTapUri != trackUri) return
        pendingTapAtMs = 0L
        pendingTapUri = ""
        val ms = (SystemClock.elapsedRealtime() - at).coerceAtLeast(0L)
        Log.i(TAG, "[PERF] tap_to_sound_ms=$ms source=$source track=$trackUri")
        AppLog.d("[PERF] tap_to_sound_ms=$ms source=$source")
    }

    fun logMainSpike(name: String, ms: Long) {
        if (ms >= 8L) {
            Log.i(TAG, "[PERF] ${name}_main_ms=$ms")
        }
    }

    inline fun <T> measureMain(name: String, block: () -> T): T {
        val startNs = SystemClock.elapsedRealtimeNanos()
        try {
            return block()
        } finally {
            val ms = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
            logMainSpike(name, ms)
        }
    }
}
