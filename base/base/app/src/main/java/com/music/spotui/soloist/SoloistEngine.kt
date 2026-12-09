// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0,
// and Spotifast (https://github.com/crmne/spotifast).
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.os.StatFs
import android.util.Log
import app.myspoti.host.android.AppLog
import app.myspoti.host.android.MyspotiRuntime
import app.myspoti.host.android.PlaybackService
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject

/**
 * Full Spotify Lossless engine via Soloist (adapted from Square & Spotifast, GPL-3.0).
 *
 * Runs Spotify's downloaded ARM64 `soloist` binary under the bundled glibc runtime, advertises the
 * device as `<DeviceName> (Revera)` (e.g. `Pixel 10 Pro (Revera)`) via ZeroConf, streams decoded
 * FLAC/PCM audio directly inside Revera via [SoloistAudio] (`AudioTrack`), and bridges live state,
 * Connect `play` routing, and low-latency playback commands over Soloist's local WebSocket
 * (`ws://127.0.0.1:<port>`).
 *
 * Once configured, [autoStartIfConfigured] launches Soloist automatically whenever Revera opens.
 */
object SoloistEngine {
    private const val TAG = "ReveraSoloist"
    private const val PREFS = "soloist"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_AUTO_START = "auto_start"
    private const val KEY_QUALITY = "quality"
    private const val KEY_NORMALISE = "normalise"
    private const val KEY_ACCOUNT = "account"
    private const val KEY_LYRICS_OFFSET_MS = "lyrics_offset_ms"
    private const val KEY_LYRICS_OFFSET_CUSTOM = "lyrics_offset_custom_v2"
    private const val LIST_CONTEXT = "spotify:internal:revera"
    private const val REGISTER_GRACE_MS = 30_000L
    private const val AUDIO_TRACK_BUFFER_MS = 180L
    /** Feature flag checked by Settings screens (enabled so Soloist is visible and active). */
    const val FEATURE_ENABLED = true

    const val LYRICS_OFFSET_MIN_MS = -5_000L
    const val LYRICS_OFFSET_MAX_MS = 5_000L
    /** Hardware-locked lyrics sync needs zero manual offset by default. */
    const val DEFAULT_LYRICS_OFFSET_MS = 0L
    /** Soloist preload compatibility baseline version. */
    const val SOLOIST_PRELOAD_VERSION = "1.9"

    /** Soloist stream quality enum values (5 = Lossless FLAC). */
    const val QUALITY_LOSSLESS = 5
    const val QUALITY_VERY_HIGH = 4
    const val QUALITY_HIGH = 3
    const val QUALITY_NORMAL = 2

    data class State(
        val running: Boolean = false,
        val loggedIn: Boolean = false,
        val active: Boolean = false,
        val deviceId: String? = null,
        val account: String? = null,
        val socketPort: Int? = null,
        val expiresInDays: Int? = null,
        val codec: String? = null,
        val bitrateBps: Int? = null,
        val status: String = "stopped",
        val trackUri: String? = null,
        val shuffle: Boolean = false,
        val repeat: String = "off",
        val error: String? = null,
        val log: List<String> = emptyList(),
    ) {
        val playing: Boolean get() = status == "playing"
        val bitrateKbps: Int? get() = bitrateBps?.takeIf { it > 0 }?.let { it / 1000 }
        val isLossless: Boolean get() = codec?.contains("flac", ignoreCase = true) == true
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private val lifecycleLock = Any()
    private val fifoSeq = AtomicInteger(0)
    private val playGeneration = AtomicInteger(0)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _lyricsOffsetMs = MutableStateFlow(DEFAULT_LYRICS_OFFSET_MS)
    /** User-tuned lyrics sync offset in ms while Soloist is connected (negative = later/delayed, positive = earlier). */
    val lyricsOffsetMs: StateFlow<Long> = _lyricsOffsetMs.asStateFlow()

    @Volatile private var app: Context? = null
    @Volatile private var process: Process? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var launching = false
    @Volatile private var stopping = false
    @Volatile private var crashes = 0
    @Volatile private var retryPending = false
    @Volatile private var offlineRestartAt = 0L
    @Volatile private var runStartedAt = 0L
    @Volatile private var wsReconnects = 0
    @Volatile private var activeKeyForRedact = ""
    @Volatile private var qualityAppliedRestart = false
    /** When true, user explicitly switched away from Soloist to Native/Web playback for this session. */
    @Volatile var bypassedForAlternateSource: Boolean = false
        private set

    // ── Hardware-locked audible position clock (locks lyrics & scrubber to AudioTrack DAC frames) ──
    private val clockLock = Any()
    private var anchorAudibleMs = 0L
    private var anchorHeadFrames = 0L
    private var anchorWallMs = 0L
    private var anchorRateHz = 0
    private var anchorTrackUri: String? = null
    private var anchorDurationMs = 0L
    private var hasClockAnchor = false
    @Volatile private var stateHeartbeatJob: kotlinx.coroutines.Job? = null

    private val colour = Regex("\u001B\\[[0-9;]*m")
    private val zeroconfLine = Regex("""ZeroConf service on port (\d+) path (\S+)""")
    private val expiresLine = Regex("""client expires in (-?\d+) days""")
    private val accountLine = Regex("""logged in as (\S+)""")
    private val deviceLine = Regex("""device_id=([0-9a-fA-F-]{8,})""")
    private val socketLine = Regex("""websocket server listening on 127\.0\.0\.1:(\d+)""", RegexOption.IGNORE_CASE)
    private val codecLine = Regex("""\bcodec:\s*(\w+)""", RegexOption.IGNORE_CASE)
    private val bitrateLine = Regex("""FileStreamer file average bitrate:\s*(\d+)""")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Soloist is built for 64-bit ARM devices with libsqlaunch.so packaged. */
    fun supported(context: Context? = app): Boolean =
        if (context != null) SoloistRuntime.isSupported(context)
        else android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
        app = ctx
        prefs(ctx).edit().putBoolean(KEY_ENABLED, enabled).apply()
        crashes = 0
        if (enabled) {
            if (canStart(ctx)) start(ctx)
        } else {
            stop()
        }
    }

    /** Auto-run Soloist when Revera opens after setup is complete (defaults ON). */
    fun isAutoStart(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_START, true)

    fun setAutoStart(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_START, enabled).apply()
    }

    /** Stream quality enum (defaults to 5 = Lossless FLAC). */
    fun quality(context: Context): Int = prefs(context).getInt(KEY_QUALITY, QUALITY_LOSSLESS)

    fun setQuality(context: Context, level: Int) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putInt(KEY_QUALITY, level).apply()
        if (process?.isAlive == true) {
            restart(ctx)
        }
    }

    fun isNormalise(context: Context): Boolean = prefs(context).getBoolean(KEY_NORMALISE, true)

    fun setNormalise(context: Context, on: Boolean) {
        val ctx = context.applicationContext
        prefs(ctx).edit().putBoolean(KEY_NORMALISE, on).apply()
        if (process?.isAlive == true) {
            restart(ctx)
        }
    }

    fun signedInAccount(context: Context): String? =
        prefs(context).getString(KEY_ACCOUNT, null)?.takeIf { it.isNotBlank() }

    /** Key and downloaded binary are both present: Soloist can launch. */
    fun canStart(context: Context): Boolean =
        supported(context) && SoloistRuntime.isInstalled(context) && SoloistRuntime.key(context).isNotEmpty()

    /** Key, binary, and paired Spotify account are all complete. */
    fun isSetupComplete(context: Context): Boolean =
        canStart(context) && signedInAccount(context) != null

    /** Current Soloist Spotify Connect device ID once started or bound from Connect. */
    val deviceId: String? get() = _state.value.deviceId

    /** True when Soloist is running and signed in (deviceId may come from stdout or Spotify Connect). */
    val isReady: Boolean
        get() {
            val s = _state.value
            return s.running && s.loggedIn && (!s.deviceId.isNullOrBlank() || socket != null)
        }

    /** True when Soloist is enabled, ready, and should receive Spotify playback on this phone. */
    val shouldRouteSpotify: Boolean
        get() {
            if (bypassedForAlternateSource) return false
            val ctx = app ?: return false
            return isEnabled(ctx) && isReady
        }

    /**
     * True whenever Soloist is enabled and configured as the user's primary player and has not
     * been explicitly bypassed via Playback Source switching. Prevents audio extensions or
     * transient reconnects from automatically switching playback away from Soloist.
     */
    val isPrimaryPreferred: Boolean
        get() {
            if (bypassedForAlternateSource) return false
            val ctx = app ?: return false
            return isEnabled(ctx) && (isConnected || isSetupComplete(ctx))
        }

    /** True when Soloist is currently running and signed in (even if temporarily bypassed). */
    val isConnected: Boolean
        get() = _state.value.let { it.running && it.loggedIn }

    /**
     * Soloist 1.9 preload compatibility: default preload count is "1" while connected to Soloist,
     * and "0" otherwise. Updates dynamically across engine changes.
     */
    fun effectivePreloadCount(): Int = if (isConnected) 1 else 0

    fun preloadSettingValue(): String = effectivePreloadCount().toString()

    /** True when Soloist is currently the active Spotify playback device inside this app. */
    val isHandlingPlayback: Boolean
        get() {
            if (bypassedForAlternateSource) return false
            val s = _state.value
            return isReady && (s.active || s.playing || SoloistAudio.isOutputPlaying)
        }

    /**
     * Pauses Soloist, silences AudioTrack immediately, and marks Soloist bypassed so another
     * playback source (Native player / Web fallback) can play without duplicate audio.
     */
    fun pauseAndReleaseForSourceSwitch() {
        bypassedForAlternateSource = true
        pause()
        SoloistAudio.stopAndSilence()
        resetClockAnchor()
        _state.update { it.copy(active = false, status = "paused") }
    }

    /** Re-enables Soloist routing when the user switches playback source back to Soloist. */
    fun resumeRoutingFromSourceSwitch() {
        bypassedForAlternateSource = false
    }

    /** Matches a Spotify Connect device id or display name belonging to this phone's Soloist. */
    fun isOwnDevice(id: String?, name: String?): Boolean {
        val ownId = _state.value.deviceId
        if (!id.isNullOrBlank() && !ownId.isNullOrBlank() && id == ownId) return true
        val ctx = app ?: return false
        val ownName = SoloistNames.connectName(ctx)
        return !name.isNullOrBlank() && name.equals(ownName, ignoreCase = true)
    }

    /**
     * Binds Soloist's Spotify Connect device ID from Spotify's Connect device list if stdout did
     * not report `device_id=...` (or reported a stale ID). Matches Spotifast's discovery pattern.
     */
    fun bindDeviceFromConnect(id: String, name: String) {
        if (id.isBlank() || name.isBlank()) return
        val ctx = app ?: return
        if (!name.equals(SoloistNames.connectName(ctx), ignoreCase = true)) return
        if (_state.value.deviceId != id) {
            _state.update { it.copy(deviceId = id) }
            say("bound Connect device_id=${id.take(8)}…")
            AppLog.d("soloist: bound Connect device_id=${id.take(8)}…")
        }
    }

    /** Human-readable stream quality label for Stats for Nerds and setup status. */
    fun qualityLabel(context: Context? = app): String {
        val s = _state.value
        val codecText = when {
            s.codec.equals("flac", ignoreCase = true) -> "FLAC"
            !s.codec.isNullOrBlank() -> s.codec.uppercase()
            else -> null
        }
        val kbps = s.bitrateKbps
        val rate = SoloistAudio.sampleRateHz.takeIf { it > 0 }?.let {
            if (it % 1000 == 0) "${it / 1000} kHz" else "%.1f kHz".format(java.util.Locale.US, it / 1000.0)
        }
        return buildList {
            if (s.isLossless) add("Lossless") else add("Soloist")
            if (codecText != null) add(codecText)
            if (kbps != null) add("$kbps kbit/s")
            else if (rate != null) add(rate)
        }.distinct().joinToString(" · ")
    }

    /** Ultra-compact quality readout for the three-dot menu row value (e.g. "FLAC · 942k"). */
    fun compactQualityLabel(context: Context? = app): String {
        val s = _state.value
        val codecText = when {
            s.codec.equals("flac", ignoreCase = true) -> "FLAC"
            s.codec.equals("vorbis", ignoreCase = true) -> "Vorbis"
            !s.codec.isNullOrBlank() -> s.codec.uppercase()
            else -> null
        }
        val kbps = s.bitrateKbps
        if (codecText != null && kbps != null) return "$codecText · ${kbps}k"
        if (codecText != null) return codecText
        if (kbps != null) return "${kbps}k"
        val tier = context?.let(::quality) ?: QUALITY_LOSSLESS
        return when (tier) {
            QUALITY_LOSSLESS -> "FLAC"
            QUALITY_VERY_HIGH -> "320k"
            QUALITY_HIGH -> "160k"
            else -> "96k"
        }
    }

    /** Detailed quality line for the Quality sheet when Soloist is active. */
    fun detailedQualityLabel(context: Context? = app): String {
        val s = _state.value
        val codecText = when {
            s.codec.equals("flac", ignoreCase = true) -> "FLAC"
            s.codec.equals("vorbis", ignoreCase = true) -> "Ogg Vorbis"
            !s.codec.isNullOrBlank() -> s.codec.uppercase()
            else -> null
        }
        val kbps = s.bitrateKbps?.let { "$it kbit/s" }
        val rate = SoloistAudio.sampleRateHz.takeIf { it > 0 }?.let {
            if (it % 1000 == 0) "${it / 1000} kHz" else "%.1f kHz".format(java.util.Locale.US, it / 1000.0)
        }
        val parts = listOfNotNull(codecText, kbps, rate)
        return if (parts.isNotEmpty()) parts.joinToString(" · ") else compactQualityLabel(context)
    }

    /** Loads the persisted Soloist lyrics sync offset (defaults to 0ms with automatic hardware sync). */
    fun loadLyricsOffset(context: Context): Long {
        val p = prefs(context)
        val saved = p.getLong(KEY_LYRICS_OFFSET_MS, DEFAULT_LYRICS_OFFSET_MS)
        // Migrate users off the legacy -1900ms hardcoded offset now that hardware-locked sync handles lag automatically.
        val resolved = if (saved == -1_900L) {
            p.edit().putLong(KEY_LYRICS_OFFSET_MS, 0L).apply()
            0L
        } else {
            saved.coerceIn(LYRICS_OFFSET_MIN_MS, LYRICS_OFFSET_MAX_MS)
        }
        if (_lyricsOffsetMs.value != resolved) _lyricsOffsetMs.value = resolved
        return resolved
    }

    /** Saves a fine-tune offset if changed programmatically. */
    fun setLyricsOffsetMs(context: Context, offsetMs: Long) {
        val snapped = ((offsetMs / 50L) * 50L).coerceIn(LYRICS_OFFSET_MIN_MS, LYRICS_OFFSET_MAX_MS)
        _lyricsOffsetMs.value = snapped
        prefs(context).edit()
            .putLong(KEY_LYRICS_OFFSET_MS, snapped)
            .putBoolean(KEY_LYRICS_OFFSET_CUSTOM, true)
            .apply()
    }

    /** Live audio pipeline latency in ms (Soloist PulseAudio buffer + AudioTrack hardware latency + Bluetooth). */
    fun autoBufferLagMs(): Long {
        val outLag = com.music.spotui.di.OutputLag.ms()
        if (!isHandlingPlayback) return outLag
        val pulseAhead = SoloistAudio.aheadMs.toLong().coerceIn(0L, 1_500L)
        val hwLag = SoloistAudio.hardwareLatencyMs()
        return pulseAhead + hwLag + outLag
    }

    private fun resetClockAnchor() = synchronized(clockLock) {
        hasClockAnchor = false
        anchorAudibleMs = 0L
        anchorHeadFrames = 0L
        anchorWallMs = 0L
        anchorRateHz = 0
        anchorTrackUri = null
        anchorDurationMs = 0L
    }

    private fun predictAudibleMsLocked(nowWallMs: Long = android.os.SystemClock.elapsedRealtime()): Long {
        if (!hasClockAnchor) return 0L
        val playingNow = _state.value.playing && SoloistAudio.isOutputPlaying
        val raw = if (!playingNow) {
            anchorAudibleMs
        } else {
            val rate = anchorRateHz
            val currentRate = SoloistAudio.sampleRateHz
            val deltaMs = if (rate > 0 && currentRate == rate) {
                val headNow = SoloistAudio.playbackHeadFrames()
                val deltaFrames = headNow - anchorHeadFrames
                if (deltaFrames >= 0L) {
                    (deltaFrames * 1000L) / rate
                } else {
                    val spd = com.music.spotui.data.preferences.EqualizerPref.speed.coerceIn(0.5f, 2f)
                    ((nowWallMs - anchorWallMs).coerceAtLeast(0L) * spd).toLong()
                }
            } else {
                val spd = com.music.spotui.data.preferences.EqualizerPref.speed.coerceIn(0.5f, 2f)
                ((nowWallMs - anchorWallMs).coerceAtLeast(0L) * spd).toLong()
            }
            (anchorAudibleMs + deltaMs).coerceAtLeast(0L)
        }
        return if (anchorDurationMs > 0L) raw.coerceAtMost(anchorDurationMs) else raw
    }

    private fun anchorFromDecoder(
        decoderPosMs: Long,
        durationMs: Long? = null,
        trackUri: String? = null,
        forceSnap: Boolean = false,
    ) {
        val nowWall = android.os.SystemClock.elapsedRealtime()
        val lag = autoBufferLagMs()
        val targetAudible = (decoderPosMs - lag).coerceAtLeast(0L)
        synchronized(clockLock) {
            if (durationMs != null && durationMs > 0L) anchorDurationMs = durationMs
            val uri = trackUri ?: _state.value.trackUri
            val sameTrack = uri != null && uri == anchorTrackUri
            val nextAudible = if (!forceSnap && hasClockAnchor && sameTrack && _state.value.playing && SoloistAudio.isOutputPlaying) {
                val predicted = predictAudibleMsLocked(nowWall)
                val drift = targetAudible - predicted
                val absDrift = kotlin.math.abs(drift)
                when {
                    absDrift < 55L -> predicted
                    absDrift <= 420L -> (predicted + (drift * 0.35).toLong()).coerceAtLeast(0L)
                    else -> targetAudible
                }
            } else {
                targetAudible
            }
            anchorAudibleMs = if (anchorDurationMs > 0L) nextAudible.coerceAtMost(anchorDurationMs) else nextAudible
            anchorHeadFrames = SoloistAudio.playbackHeadFrames()
            anchorWallMs = nowWall
            anchorRateHz = SoloistAudio.sampleRateHz
            anchorTrackUri = uri
            hasClockAnchor = true
        }
    }

    /** Called by [SoloistAudio] when AudioTrack is flushed on seek or track change. */
    internal fun onAudioFlushed() {
        synchronized(clockLock) {
            if (hasClockAnchor) {
                anchorAudibleMs = predictAudibleMsLocked()
                anchorHeadFrames = 0L
                anchorWallMs = android.os.SystemClock.elapsedRealtime()
                anchorRateHz = SoloistAudio.sampleRateHz
            }
        }
        requestStateSync()
    }

    /** Called by [SoloistAudio] when playback speed/pitch changes live on AudioTrack. */
    internal fun onAudioSpeedChanged() {
        synchronized(clockLock) {
            if (hasClockAnchor) {
                anchorAudibleMs = predictAudibleMsLocked()
                anchorHeadFrames = SoloistAudio.playbackHeadFrames()
                anchorWallMs = android.os.SystemClock.elapsedRealtime()
                anchorRateHz = SoloistAudio.sampleRateHz
            }
        }
        requestStateSync()
    }

    /** Requests an immediate localhost WebSocket state snapshot from Soloist. */
    fun requestStateSync() {
        socket?.send(JSONObject().put("type", "command").put("command", "get_state").toString())
    }

    private fun startStateHeartbeat() {
        stateHeartbeatJob?.cancel()
        stateHeartbeatJob = scope.launch {
            while (socket != null && process?.isAlive == true) {
                delay(2_500L)
                if (_state.value.playing || SoloistAudio.isOutputPlaying) {
                    requestStateSync()
                }
            }
        }
    }

    /**
     * Returns the hardware-locked audible playback position in milliseconds while Soloist is
     * handling playback, advancing smoothly with AudioTrack's real consumed PCM frames (which
     * naturally tracks speed changes and output buffering).
     */
    fun audiblePositionMs(fallbackRawMs: Long): Long {
        if (!isHandlingPlayback) return fallbackRawMs
        synchronized(clockLock) {
            val currentUri = _state.value.trackUri
            if (!hasClockAnchor || (currentUri != null && anchorTrackUri != null && currentUri != anchorTrackUri)) {
                val lag = autoBufferLagMs()
                anchorAudibleMs = (fallbackRawMs - lag).coerceAtLeast(0L)
                anchorHeadFrames = SoloistAudio.playbackHeadFrames()
                anchorWallMs = android.os.SystemClock.elapsedRealtime()
                anchorRateHz = SoloistAudio.sampleRateHz
                anchorTrackUri = currentUri
                hasClockAnchor = true
            }
            return predictAudibleMsLocked()
        }
    }

    /**
     * Adjusts a raw playback position into the exact audible lyrics timestamp.
     * When Soloist is active, returns the hardware-locked AudioTrack audible clock directly.
     */
    fun adjustLyricsPosition(rawMs: Long): Long {
        if (isHandlingPlayback) {
            return (audiblePositionMs(rawMs) + _lyricsOffsetMs.value).coerceAtLeast(0L)
        }
        return (rawMs - com.music.spotui.di.OutputLag.ms() + _lyricsOffsetMs.value).coerceAtLeast(0L)
    }

    /** Compact label for diagnostics (e.g. "0.00s"). */
    fun formatLyricsOffset(ms: Long = _lyricsOffsetMs.value): String = when (ms) {
        0L -> "0.00s"
        else -> "%+.2fs".format(java.util.Locale.US, ms / 1000.0)
    }

    /**
     * Called from [com.music.spotui.di.Graph.init] when Revera opens.
     * Automatically starts Soloist in the background whenever the user has completed setup and
     * enabled Spotify Lossless (and auto-start is on).
     */
    fun autoStartIfConfigured(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        loadLyricsOffset(ctx)
        if (!supported(ctx)) return
        if (!isEnabled(ctx) || !isAutoStart(ctx) || !canStart(ctx)) return
        if (com.music.spotui.data.DataSaver.active) return
        AppLog.d("soloist: auto-starting on app launch (${SoloistNames.connectName(ctx)})")
        start(ctx)
    }

    /** Called when key or binary changes in setup UI. */
    fun onConfigChanged(context: Context, keyChanged: Boolean = false) {
        val ctx = context.applicationContext
        app = ctx
        crashes = 0
        if (!isEnabled(ctx) || !canStart(ctx)) {
            if (keyChanged && SoloistRuntime.key(ctx).isEmpty() && process?.isAlive == true) {
                stop()
            }
            return
        }
        if (process?.isAlive == true) {
            if (keyChanged) restart(ctx)
        } else {
            start(ctx)
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        loadLyricsOffset(ctx)
        if (!supported(ctx)) {
            _state.update { it.copy(error = "Soloist requires a 64-bit ARM device (${SoloistRuntime.diagnostics(ctx)})") }
            return
        }
        synchronized(lifecycleLock) {
            if (launching || process?.isAlive == true) return
            launching = true
            stopping = false
        }
        Thread({ launch(ctx) }, "soloist-proc").apply {
            isDaemon = true
            start()
        }
    }

    fun restart(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        Thread({
            stop()
            start(ctx)
        }, "soloist-restart-req").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        val oldProc: Process?
        synchronized(lifecycleLock) {
            stopping = true
            launching = false
            oldProc = process
            process = null
        }
        runCatching { socket?.close(1000, "stopped") }
        socket = null
        if (oldProc != null) {
            runCatching { oldProc.destroy() }
            val exited = runCatching { oldProc.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)
            if (!exited) {
                runCatching { oldProc.destroyForcibly() }
                runCatching { oldProc.waitFor(1, TimeUnit.SECONDS) }
            }
        }
        killStrays()
        SoloistAudio.close()
        app?.let { ZeroConf.withdraw(it) }
        _state.update {
            State(
                account = app?.let { signedInAccount(it) } ?: it.account,
                log = it.log,
            )
        }
    }

    internal fun onAudioBegan() {
        if (bypassedForAlternateSource) {
            SoloistAudio.stopAndSilence()
            return
        }
        _state.update { it.copy(active = true) }
        requestStateSync()
    }

    // ------------------------------------------------------------- Direct Connect playback routing

    private suspend fun ensureConnectDeviceId(): String? {
        _state.value.deviceId?.takeIf { it.isNotBlank() }?.let { return it }
        if (!MyspotiRuntime.isStarted) return null
        runCatching { MyspotiRuntime.spotify.devices.refresh() }
        MyspotiRuntime.spotify.devices.devices.value.forEach { d ->
            bindDeviceFromConnect(d.id, d.name)
        }
        return _state.value.deviceId?.takeIf { it.isNotBlank() }
    }

    private suspend fun resolveFromDeviceId(targetId: String): String {
        val current = MyspotiRuntime.spotify.devices.devices.value
        val candidate = current.firstOrNull { it.local && it.id != targetId }?.id
            ?: current.firstOrNull { it.id != targetId }?.id
        if (!candidate.isNullOrBlank()) return candidate
        runCatching { MyspotiRuntime.spotify.devices.refresh() }
        val refreshed = MyspotiRuntime.spotify.devices.devices.value
        refreshed.forEach { bindDeviceFromConnect(it.id, it.name) }
        return refreshed.firstOrNull { it.local && it.id != targetId }?.id
            ?: refreshed.firstOrNull { it.id != targetId }?.id
            ?: targetId
    }

    /** Transfers active Spotify Connect playback onto this phone's Soloist device. */
    suspend fun transferHere(play: Boolean = false): Boolean {
        if (!MyspotiRuntime.isStarted) return false
        val id = ensureConnectDeviceId() ?: return false
        val ok = runCatching {
            MyspotiRuntime.spotify.devices.transfer(id, play)
            true
        }.onFailure { Log.w(TAG, "transfer to Soloist failed: ${it.message}") }.getOrDefault(false)
        if (ok) {
            app?.let { com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(it)) }
            _state.update { it.copy(active = true) }
        }
        return ok
    }

    /**
     * Starts playback directly on Soloist via Spotify's Connect `player/command` endpoint (Square's
     * proven path), avoiding Revera's hidden WebView player stealing audio. For single tracks with
     * no context, also supports Spotifast's direct WebSocket `play` command.
     */
    suspend fun play(
        contextUri: String?,
        trackUri: String?,
        index: Int? = null,
        positionMs: Long? = null,
        order: List<String>? = null,
        shuffle: Boolean? = null,
    ): Boolean {
        val ctx = app ?: return false
        val generation = playGeneration.incrementAndGet()
        val seekMs = (positionMs ?: 0L).coerceAtLeast(0L)

        // Single track with no context: if Soloist is already active on WebSocket, send directly
        // so Spotify autoplay follows cleanly (Spotifast pattern).
        if (contextUri == null && order == null && !trackUri.isNullOrBlank() && _state.value.active && socket != null) {
            if (shuffle != null) setShuffle(shuffle)
            if (sendCommand("play", "uri" to trackUri)) {
                if (seekMs > 0L) {
                    delay(150)
                    if (playGeneration.get() == generation) seek(seekMs)
                }
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                return true
            }
        }

        val soloistId = ensureConnectDeviceId()
        if (!soloistId.isNullOrBlank() && MyspotiRuntime.isStarted) {
            val cleanedTrack = trackUri?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }
            val cleanedOrder = order
                ?.mapNotNull { it.substringBefore('|').trim().takeIf { u -> u.startsWith("spotify:") } }
                ?.takeIf { it.isNotEmpty() }
            val windowOrder = if (cleanedOrder != null && cleanedOrder.size > 150) {
                val pos = cleanedTrack?.let { cleanedOrder.indexOf(it) }?.takeIf { it >= 0 } ?: 0
                val tail = cleanedOrder.subList(pos, minOf(cleanedOrder.size, pos + 150))
                if (tail.size < 150) tail + cleanedOrder.subList(0, minOf(pos, 150 - tail.size)) else tail
            } else cleanedOrder
            val contextObj = buildContextJson(contextUri, cleanedTrack, windowOrder)
            if (contextObj != null) {
                val skipTo = JSONObject().apply {
                    if (windowOrder != null && cleanedTrack != null) {
                        val at = windowOrder.indexOf(cleanedTrack).takeIf { it >= 0 } ?: index
                        if (at != null && at >= 0) put("track_index", at)
                        put("track_uri", cleanedTrack)
                    } else if (cleanedTrack != null && contextUri != null && contextUri != cleanedTrack) {
                        // Send only track_uri for out-of-order track taps inside a context so a
                        // sorted/filtered UI index never conflicts with Spotify Connect's server index.
                        put("track_uri", cleanedTrack)
                    } else if (index != null && index >= 0) {
                        put("track_index", index)
                    }
                }
                // Never let Spotify Connect override our explicit track order with its own shuffle
                // or jump to a different random track when the user clicked a specific song.
                val commandShuffle = when {
                    windowOrder != null -> false
                    cleanedTrack != null && shuffle == true -> false
                    else -> shuffle
                }
                val options = JSONObject()
                    .put("skip_to", skipTo)
                    .put("seek_to", seekMs)
                    .put("initially_paused", false)
                if (commandShuffle != null) {
                    options.put(
                        "player_options_override",
                        JSONObject()
                            .put("shuffling_context", commandShuffle)
                            .put("repeating_context", false)
                            .put("repeating_track", false),
                    )
                }
                val body = JSONObject().put(
                    "command",
                    JSONObject()
                        .put("endpoint", "play")
                        .put("context", contextObj)
                        .put(
                            "play_origin",
                            JSONObject()
                                .put("feature_identifier", "revera")
                                .put("feature_version", "1"),
                        )
                        .put("options", options),
                ).toString()

                val from = resolveFromDeviceId(soloistId)
                val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$from/to/$soloistId"
                val delays = longArrayOf(0L, 450L, 800L, 1200L, 1500L)
                for (attempt in delays.indices) {
                    if (playGeneration.get() != generation) return false
                    if (delays[attempt] > 0L) delay(delays[attempt])
                    if (playGeneration.get() != generation) return false
                    val result = runCatching {
                        MyspotiRuntime.spotify.http.send("POST", url, body)
                    }
                    val (code, text) = result.getOrNull() ?: (-1 to (result.exceptionOrNull()?.message ?: "error"))
                    if (code in 200..299) {
                        com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                        _state.update { it.copy(active = true) }
                        if (windowOrder != null) setShuffle(false)
                        else if (shuffle != null) setShuffle(shuffle)
                        Log.i(TAG, "Connect play accepted ($code): ${trackUri ?: contextUri}")
                        return true
                    }
                    Log.w(TAG, "Connect play try ${attempt + 1} failed ($code): ${text.take(120)}")
                    val retryable = code == 404 || code == 410 || code == 502 || code == 503 || code == -1
                    if (!retryable) break
                    if ((code == 404 || code == 410) && System.currentTimeMillis() - runStartedAt > REGISTER_GRACE_MS && attempt >= 1) {
                        break
                    }
                }
            }
        }

        // Fallback for standalone track via Soloist's local WebSocket.
        if (contextUri == null && order == null && !trackUri.isNullOrBlank() && socket != null) {
            if (shuffle != null) setShuffle(shuffle)
            if (sendCommand("play", "uri" to trackUri)) {
                if (seekMs > 0L) {
                    delay(150)
                    if (playGeneration.get() == generation) seek(seekMs)
                }
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                return true
            }
        }
        return false
    }

    private fun buildContextJson(contextUri: String?, trackUri: String?, order: List<String>?): JSONObject? {
        if (!order.isNullOrEmpty()) {
            val cleaned = order.mapNotNull { it.substringBefore('|').trim().takeIf { u -> u.startsWith("spotify:") } }
            if (cleaned.isNotEmpty()) {
                val tracks = JSONArray().apply { cleaned.forEach { put(JSONObject().put("uri", it)) } }
                val name = contextUri?.takeIf { it.isNotBlank() } ?: LIST_CONTEXT
                // Omit "url" when explicit "pages" are provided (matches NativeEngine Requests.playFields)
                // so Spotify Connect / Soloist plays the exact shuffled track order instead of re-fetching
                // the server's original playlist order.
                return JSONObject()
                    .put("uri", name)
                    .put("metadata", JSONObject())
                    .put("pages", JSONArray().put(JSONObject().put("tracks", tracks)))
            }
        }
        val uri = contextUri?.takeIf { it.isNotBlank() } ?: trackUri?.substringBefore('|')?.takeIf { it.isNotBlank() } ?: return null
        return JSONObject()
            .put("uri", uri)
            .put("url", "context://$uri")
            .put("metadata", JSONObject())
    }

    // ------------------------------------------------------------- WebSocket commands

    private fun sendCommand(name: String, vararg fields: Pair<String, Any>): Boolean {
        val msg = JSONObject().put("type", "command").put("command", name)
        fields.forEach { (k, v) -> msg.put(k, v) }
        val sent = socket?.send(msg.toString()) ?: false
        if (!sent) Log.w(TAG, "command not sent (no socket): $name")
        return sent
    }

    fun resume(): Boolean {
        val sent = sendCommand("play")
        if (sent) requestStateSync()
        return sent
    }
    fun pause(): Boolean {
        synchronized(clockLock) {
            if (hasClockAnchor) {
                anchorAudibleMs = predictAudibleMsLocked()
                anchorHeadFrames = SoloistAudio.playbackHeadFrames()
                anchorWallMs = android.os.SystemClock.elapsedRealtime()
            }
        }
        return sendCommand("pause")
    }
    fun next(): Boolean {
        resetClockAnchor()
        return sendCommand("skip_next")
    }
    fun previous(): Boolean {
        resetClockAnchor()
        return sendCommand("skip_prev")
    }
    fun seek(positionMs: Long): Boolean {
        val target = positionMs.coerceAtLeast(0L)
        synchronized(clockLock) {
            anchorAudibleMs = target
            anchorHeadFrames = SoloistAudio.playbackHeadFrames()
            anchorWallMs = android.os.SystemClock.elapsedRealtime()
            anchorRateHz = SoloistAudio.sampleRateHz
            hasClockAnchor = true
        }
        val sent = sendCommand("seek", "position_ms" to target)
        if (sent) scope.launch { delay(180L); requestStateSync() }
        return sent
    }
    fun setShuffle(enabled: Boolean): Boolean {
        val sent = sendCommand("set_shuffle", "enabled" to enabled)
        _state.update { it.copy(shuffle = enabled) }
        val soloistId = _state.value.deviceId?.takeIf { it.isNotBlank() }
        if (soloistId != null && MyspotiRuntime.isStarted) {
            scope.launch {
                val from = resolveFromDeviceId(soloistId)
                val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$from/to/$soloistId"
                val body = JSONObject().put(
                    "command",
                    JSONObject()
                        .put("endpoint", "set_shuffling_context")
                        .put("value", enabled),
                ).toString()
                runCatching { MyspotiRuntime.spotify.http.send("POST", url, body) }
            }
        }
        return sent || soloistId != null
    }
    fun setRepeat(mode: String): Boolean = when (mode) {
        "track" -> sendCommand("set_repeat_context", "enabled" to false) && sendCommand("set_repeat_track", "enabled" to true)
        "context" -> sendCommand("set_repeat_track", "enabled" to false) && sendCommand("set_repeat_context", "enabled" to true)
        else -> sendCommand("set_repeat_track", "enabled" to false) && sendCommand("set_repeat_context", "enabled" to false)
    }

    // ------------------------------------------------------------- Process lifecycle

    private fun redact(line: String): String {
        val key = activeKeyForRedact
        return if (key.length >= 6) line.replace(key, "<redacted>") else line
    }

    private fun say(line: String) {
        val safe = redact(line)
        Log.i(TAG, safe)
        _state.update { it.copy(log = (it.log + safe).takeLast(250)) }
    }

    private fun killStrays() {
        val marker = "/soloist/data"
        val myPid = android.os.Process.myPid()
        val found = File("/proc").listFiles { f -> f.name.all(Char::isDigit) }.orEmpty().mapNotNull { dir ->
            val pid = dir.name.toIntOrNull() ?: return@mapNotNull null
            if (pid == myPid) return@mapNotNull null
            val cmdline = runCatching { File(dir, "cmdline").readBytes() }.getOrNull() ?: return@mapNotNull null
            val args = String(cmdline).split('\u0000')
            pid.takeIf { args.firstOrNull()?.endsWith("libsqld.so") == true && args.any { marker in it } }
        }
        if (found.isEmpty()) return
        found.forEach { pid ->
            Log.w(TAG, "killing stray Soloist process (pid $pid)")
            runCatching { android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL) }
        }
        val until = System.currentTimeMillis() + 2_000L
        while (System.currentTimeMillis() < until && found.any { File("/proc/$it").exists() }) {
            runCatching { Thread.sleep(50) }
        }
    }

    private fun cacheSizeMb(dir: File): Long {
        val freeMb = runCatching { StatFs(dir.path).availableBytes / (1024L * 1024L) }.getOrDefault(0L)
        return (freeMb / 10L).coerceIn(300L, 2048L)
    }

    private fun launch(ctx: Context) {
        try {
            killStrays()
            val dir = SoloistRuntime.install(ctx)
            if (!SoloistRuntime.binary(ctx).exists()) {
                synchronized(lifecycleLock) { launching = false }
                _state.update { it.copy(running = false, error = "Soloist binary is not downloaded yet") }
                return
            }
            val key = SoloistRuntime.key(ctx)
            if (key.isEmpty()) {
                synchronized(lifecycleLock) { launching = false }
                _state.update { it.copy(running = false, error = "No Soloist key saved") }
                return
            }
            activeKeyForRedact = key

            // Keep Revera alive in the background while the user switches to Spotify to pair Soloist.
            if (!PlaybackService.isRunning) {
                runCatching { PlaybackService.ensureStarted(ctx) }
            }

            // Check in background for newer Spotify builds (builds expire ~90 days after release).
            scope.launch { runCatching { SoloistDownload.fetch(ctx, force = false) } }

            SoloistRuntime.writeResolver(ctx, dir)
            SoloistRuntime.writeQuality(dir, quality(ctx), isNormalise(ctx))

            // Remove stale ws.port / ws.addr left by a previous Soloist run (Spotifast pattern).
            val dataDir = File(dir, "data").apply { mkdirs() }
            runCatching { File(dataDir, "ws.port").delete() }
            runCatching { File(dataDir, "ws.addr").delete() }

            // Clean up stale FIFOs from previous runs and allocate a fresh FIFO path for this launch.
            ctx.cacheDir.listFiles { f -> f.name.startsWith("soloist-pcm") }.orEmpty().forEach {
                runCatching { it.delete() }
            }
            val fifo = File(ctx.cacheDir, "soloist-pcm-${fifoSeq.incrementAndGet()}")
            SoloistAudio.open(ctx, fifo)

            val connectName = SoloistNames.connectName(ctx)
            val xfadeConf = File(dir, "xfade")
            runCatching { xfadeConf.writeText("1000 0\n") }

            val builder = ProcessBuilder(
                SoloistRuntime.command(ctx, dir) + listOf(
                    "-n", connectName,
                    "-D", dataDir.path,
                    "-C", File(dir, "cache").path,
                    "-z", cacheSizeMb(dir).toString(),
                    "-i", "100",
                    "-w", "127.0.0.1:0",
                    "-v",
                    "-k", key,
                ),
            ).directory(dir).redirectErrorStream(true)

            SoloistRuntime.environment(ctx, dir, builder.environment())
            builder.environment()["SQUARE_PCM_FIFO"] = fifo.path
            builder.environment()["SQUARE_XFADE_MS"] = "0"
            builder.environment()["SQUARE_XFADE_MAX_MS"] = "1500"
            builder.environment()["SQUARE_XFADE_FLAG"] = File(ctx.cacheDir, "soloist-skip").path
            builder.environment()["SQUARE_XFADE_CONF"] = xfadeConf.path

            val startedAt = System.currentTimeMillis()
            val started = try {
                builder.start()
            } catch (e: Exception) {
                SoloistAudio.close()
                synchronized(lifecycleLock) { launching = false }
                _state.update { it.copy(running = false, error = "Could not start Soloist: ${e.message}") }
                Log.w(TAG, "start failed", e)
                return
            }

            synchronized(lifecycleLock) {
                if (stopping) {
                    launching = false
                    runCatching { started.destroyForcibly() }
                    SoloistAudio.close()
                    return
                }
                process = started
                launching = false
            }
            runStartedAt = startedAt
            wsReconnects = 0

            _state.update {
                it.copy(
                    running = true,
                    loggedIn = false,
                    active = false,
                    deviceId = null,
                    socketPort = null,
                    account = signedInAccount(ctx),
                    error = null,
                    log = emptyList(),
                )
            }
            say("started as \"$connectName\" (quality=${quality(ctx)}, ${SoloistRuntime.diagnostics(ctx)})")
            AppLog.d("soloist: started as $connectName")

            // Fallback WebSocket port discovery via data/ws.port in case stdout format shifts.
            startPortFileWatcher(ctx, started, File(dataDir, "ws.port"))

            val recent = ArrayDeque<String>()
            runCatching {
                started.inputStream.bufferedReader().forEachLine { raw ->
                    recent.addLast(raw)
                    if (recent.size > 30) recent.removeFirst()
                    readLogLine(ctx, raw)
                }
            }

            val code = runCatching { started.waitFor() }.getOrNull()
            say("exited with code $code")

            val isCurrent = synchronized(lifecycleLock) {
                if (process === started) {
                    process = null
                    true
                } else {
                    false
                }
            }

            // Only tear down shared resources if a newer launch has not already replaced this run.
            if (isCurrent) {
                runCatching { socket?.close(1000, "exited") }
                socket = null
                ZeroConf.withdraw(ctx)
                SoloistAudio.close()

                val uptimeMs = System.currentTimeMillis() - startedAt
                val failureHint = if (!stopping && code != 0) {
                    (recent.lastOrNull { " E [" in it || "rror" in it || "denied" in it } ?: recent.lastOrNull())
                        ?.replace(colour, "")
                        ?.let(::redact)
                        ?.substringAfter("] ")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                        ?: "Soloist exited with code $code"
                } else {
                    null
                }
                _state.update {
                    it.copy(
                        running = false,
                        loggedIn = false,
                        active = false,
                        socketPort = null,
                        error = failureHint,
                    )
                }
                if (!stopping && isEnabled(ctx) && canStart(ctx)) {
                    crashes = if (uptimeMs > 30_000L) 1 else crashes + 1
                    val expired = (_state.value.expiresInDays ?: 1) <= 0
                    if (!expired && crashes <= 3) {
                        val waitMs = (crashes * 3_000L).coerceAtMost(10_000L)
                        say("restarting in ${waitMs / 1000}s (attempt $crashes)")
                        Thread({
                            runCatching { Thread.sleep(waitMs) }
                            if (!stopping && isEnabled(ctx) && process == null && !launching) start(ctx)
                        }, "soloist-restart").apply { isDaemon = true }.start()
                    } else {
                        say("stopped retrying after $crashes exits; checking for newer Soloist build")
                        scope.launch { runCatching { SoloistDownload.fetch(ctx, force = true) } }
                    }
                }
            }
        } catch (t: Throwable) {
            synchronized(lifecycleLock) { launching = false }
            Log.e(TAG, "launch loop failed", t)
            _state.update { it.copy(running = false, error = "Soloist launch error: ${t.message}") }
        }
    }

    private fun startPortFileWatcher(ctx: Context, owner: Process, portFile: File) {
        Thread({
            val deadline = System.currentTimeMillis() + 20_000L
            while (System.currentTimeMillis() < deadline && process === owner && owner.isAlive && !stopping) {
                if (_state.value.socketPort != null) return@Thread
                val port = runCatching { portFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() }.getOrNull()
                if (port != null && port in 1..65535) {
                    if (_state.value.socketPort == null && process === owner) {
                        _state.update { it.copy(socketPort = port) }
                        say("discovered websocket port $port from ws.port")
                        connectSocket(ctx, port)
                    }
                    return@Thread
                }
                runCatching { Thread.sleep(250) }
            }
        }, "soloist-ws-port").apply {
            isDaemon = true
            start()
        }
    }

    private fun readLogLine(ctx: Context, raw: String) {
        val line = raw.replace(colour, "")
        say(line)

        if ("CURL error: 6" in line || "CURL error: 7" in line) {
            scheduleOfflineRetry(ctx)
        }

        deviceLine.find(line)?.let { m ->
            val id = m.groupValues[1]
            _state.update { it.copy(deviceId = id) }
            AppLog.d("soloist: device_id=${id.take(8)}…")
        }
        socketLine.find(line)?.let { m ->
            val port = m.groupValues[1].toInt()
            if (_state.value.socketPort != port || socket == null) {
                _state.update { it.copy(socketPort = port) }
                connectSocket(ctx, port)
            }
        }
        zeroconfLine.find(line)?.let { m ->
            ZeroConf.announce(ctx, m.groupValues[1].toInt(), m.groupValues[2], ::say)
        }
        expiresLine.find(line)?.let { m ->
            val days = m.groupValues[1].toInt()
            _state.update { it.copy(expiresInDays = days) }
            if (days <= 0) {
                scope.launch { runCatching { SoloistDownload.fetch(ctx, force = true) } }
            }
        }
        accountLine.find(line)?.let { m ->
            val user = m.groupValues[1]
            onSignedIn(ctx, user)
        }
        bitrateLine.find(line)?.let { m ->
            val bps = m.groupValues[1].toIntOrNull()
            if (bps != null && bps > 0) {
                _state.update { it.copy(bitrateBps = bps) }
            }
        }
        codecLine.find(line)?.let { m ->
            val codec = m.groupValues[1]
            _state.update { it.copy(codec = codec) }
        }
    }

    private fun onSignedIn(ctx: Context, username: String) {
        recordSignedIn(ctx, username)
        val prefsUpdated = SoloistRuntime.writeQuality(SoloistRuntime.home(ctx), quality(ctx), isNormalise(ctx))
        com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
        if (prefsUpdated && !qualityAppliedRestart && isEnabled(ctx)) {
            qualityAppliedRestart = true
            say("applied quality=${quality(ctx)} to account prefs; restarting once to enable FLAC")
            scope.launch {
                delay(1_500L)
                if (!stopping && isEnabled(ctx) && process?.isAlive == true) {
                    restart(ctx)
                }
            }
            return
        }
        if (_state.value.deviceId.isNullOrBlank()) {
            scope.launch {
                repeat(3) { attempt ->
                    if (!_state.value.deviceId.isNullOrBlank()) return@launch
                    delay(if (attempt == 0) 800L else 2_500L)
                    if (MyspotiRuntime.isStarted) {
                        runCatching { MyspotiRuntime.spotify.devices.refresh() }
                        MyspotiRuntime.spotify.devices.devices.value.forEach { d ->
                            bindDeviceFromConnect(d.id, d.name)
                        }
                    }
                }
            }
        }
    }

    private fun scheduleOfflineRetry(ctx: Context) {
        if (_state.value.loggedIn || retryPending || stopping) return
        val now = System.currentTimeMillis()
        val wait = maxOf(10_000L, offlineRestartAt + 60_000L - now)
        retryPending = true
        Thread({
            runCatching { Thread.sleep(wait) }
            retryPending = false
            offlineRestartAt = System.currentTimeMillis()
            if (!stopping && !_state.value.loggedIn && process?.isAlive == true && isEnabled(ctx)) {
                restart(ctx)
            }
        }, "soloist-net-retry").apply { isDaemon = true }.start()
    }

    private fun recordSignedIn(ctx: Context, username: String) {
        prefs(ctx).edit()
            .putString(KEY_ACCOUNT, username)
            .putBoolean(KEY_ENABLED, true)
            .apply()
        _state.update { it.copy(loggedIn = true, account = username, error = null) }
    }

    private fun connectSocket(ctx: Context, port: Int) {
        val req = Request.Builder().url("ws://127.0.0.1:$port").build()
        runCatching { socket?.close(1000, "reconnect") }
        socket = client.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                wsReconnects = 0
                say("websocket connected on port $port")
                webSocket.send(JSONObject().put("type", "command").put("command", "get_auth_state").toString())
                webSocket.send(JSONObject().put("type", "command").put("command", "get_state").toString())
                webSocket.send(JSONObject().put("type", "command").put("command", "get_queue").put("limit", 0).toString())
                startStateHeartbeat()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { handleSocketEvent(ctx, JSONObject(text)) }
                    .onFailure { Log.w(TAG, "socket event parse failed: ${it.message}") }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (socket === webSocket) {
                    socket = null
                    stateHeartbeatJob?.cancel()
                    scheduleSocketReconnect(ctx, port)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "websocket failed: ${t.message}")
                if (socket === webSocket) {
                    socket = null
                    scheduleSocketReconnect(ctx, port)
                }
            }
        })
    }

    private fun scheduleSocketReconnect(ctx: Context, port: Int) {
        if (stopping || process?.isAlive != true || _state.value.socketPort != port) return
        val attempt = ++wsReconnects
        if (attempt > 5) return
        scope.launch {
            delay(1_500L * attempt)
            if (!stopping && process?.isAlive == true && _state.value.socketPort == port && socket == null) {
                connectSocket(ctx, port)
            }
        }
    }

    private fun handleSocketEvent(ctx: Context, event: JSONObject) {
        when (event.optString("type")) {
            "auth_state" -> {
                val loggedIn = event.optBoolean("logged_in")
                val active = event.optBoolean("is_active")
                val name = listOf("username", "user", "canonical_username", "display_name")
                    .firstNotNullOfOrNull { k -> event.optString(k).takeIf(String::isNotEmpty) }
                if (loggedIn) {
                    onSignedIn(ctx, name ?: signedInAccount(ctx) ?: "Spotify")
                }
                _state.update { it.copy(loggedIn = loggedIn, active = active) }
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "playback_state", "state", "get_state" -> {
                val item = event.optJSONObject("item")
                val uri = item?.optString("uri")?.takeIf(String::isNotEmpty)
                val status = event.optString("status", _state.value.status)
                val active = event.optBoolean("is_active", _state.value.active)
                val options = event.optJSONObject("options")
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                val durMs = listOf("duration_ms", "duration")
                    .firstNotNullOfOrNull { k ->
                        (if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it > 0L } else null)
                            ?: item?.let { itObj -> if (itObj.has(k) && !itObj.isNull(k)) itObj.optLong(k, -1L).takeIf { it > 0L } else null }
                    }
                if (!_state.value.loggedIn) {
                    onSignedIn(ctx, signedInAccount(ctx) ?: "Spotify")
                }
                _state.update {
                    it.copy(
                        loggedIn = true,
                        status = status,
                        active = active,
                        trackUri = uri ?: it.trackUri,
                        shuffle = options?.optBoolean("shuffle", it.shuffle) ?: it.shuffle,
                        repeat = options?.optString("repeat", it.repeat) ?: it.repeat,
                    )
                }
                if (posMs != null) {
                    anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = false)
                }
                if (active && !bypassedForAlternateSource) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "track_changed" -> {
                val prevUri = _state.value.trackUri
                val item = event.optJSONObject("item")
                val uri = item?.optString("uri")?.takeIf(String::isNotEmpty)
                val posMs = if (event.has("position_ms") && !event.isNull("position_ms")) event.optLong("position_ms", 0L).coerceAtLeast(0L) else 0L
                val durMs = item?.optLong("duration_ms", 0L)?.takeIf { it > 0L }
                _state.update { it.copy(trackUri = uri ?: it.trackUri) }
                anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = true)
                if (!prevUri.isNullOrBlank() && !uri.isNullOrBlank() && prevUri != uri && !bypassedForAlternateSource) {
                    com.music.spotui.di.SongPlayer.onSoloistTrackChanged(prevUri, uri)
                }
                scope.launch { delay(220L); requestStateSync() }
            }
            "playback_changed" -> {
                val status = event.optString("status", _state.value.status)
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                _state.update { it.copy(status = status) }
                if (posMs != null) {
                    anchorFromDecoder(posMs, forceSnap = false)
                } else {
                    requestStateSync()
                }
            }
            "position_changed", "seeked" -> {
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                if (posMs != null) anchorFromDecoder(posMs, forceSnap = true)
            }
            "device_changed" -> {
                val active = event.optBoolean("is_active", _state.value.active)
                _state.update { it.copy(active = active) }
                if (active && !bypassedForAlternateSource) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "options_changed" -> event.optJSONObject("options")?.let { options ->
                _state.update {
                    it.copy(
                        shuffle = options.optBoolean("shuffle", it.shuffle),
                        repeat = options.optString("repeat", it.repeat),
                    )
                }
            }
            "error" -> {
                val msg = event.optString("message").takeIf(String::isNotEmpty)
                if (msg != null) say("Soloist error: $msg")
            }
        }
    }
}
