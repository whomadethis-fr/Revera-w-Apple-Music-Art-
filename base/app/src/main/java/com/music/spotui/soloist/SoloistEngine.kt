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
        val enabled: Boolean = false,
        val running: Boolean = false,
        val loggedIn: Boolean = false,
        val active: Boolean = false,
        val deviceId: String? = null,
        val account: String? = null,
        val socketPort: Int? = null,
        val expiresInDays: Int? = null,
        val codec: String? = null,
        val bitrateBps: Int? = null,
        val sampleRateHz: Int = 0,
        val isFloatPcm: Boolean = false,
        val status: String = "stopped",
        val trackUri: String? = null,
        val title: String? = null,
        val artists: String? = null,
        val album: String? = null,
        val coverUrl: String? = null,
        val durationMs: Long = 0L,
        val positionMs: Long = 0L,
        val contextUri: String? = null,
        val nextUris: List<String> = emptyList(),
        val confirmedTrackUri: String? = null,
        val confirmedAtMs: Long = 0L,
        val shuffle: Boolean = false,
        val repeat: String = "off",
        val error: String? = null,
        val log: List<String> = emptyList(),
        val requestedLossless: Boolean = true,
        val bypassed: Boolean = false,
    ) {
        val playing: Boolean get() = status == "playing"
        val bitrateKbps: Int? get() = bitrateBps?.takeIf { it > 0 }?.let { it / 1000 }
        val isLossless: Boolean
            get() = codec?.contains("flac", ignoreCase = true) == true ||
                (bitrateBps ?: 0) > 450_000 ||
                (codec == null && (bitrateBps ?: 0) == 0 && requestedLossless)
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
    /** Tracks the last manually selected URI so WebSocket `track_changed` never triggers shuffle auto-advance. */
    @Volatile private var lastManualPlayUri: String? = null
    @Volatile private var lastManualPlayAtMs: Long = 0L

    /** Tracks stdout vs verified Connect device IDs and retired IDs across restarts. */
    @Volatile private var stdoutDeviceId: String? = null
    @Volatile private var verifiedConnectDeviceId: String? = null
    private val staleDeviceIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val wsEventSeq = AtomicInteger(0)
    @Volatile private var lastSetQueueSignature: String = ""
    @Volatile private var lastSetQueueAtMs: Long = 0L

    private fun diag(msg: String) {
        val line = "[SOLOIST] $msg"
        Log.i(TAG, redact(line))
        AppLog.d(redact(line))
    }

    internal fun wasManuallyPlayedRecently(uri: String): Boolean {
        val last = lastManualPlayUri ?: return false
        return last == uri && (android.os.SystemClock.elapsedRealtime() - lastManualPlayAtMs) < 6_000L
    }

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
    private val codecLine = Regex("""\b(?:codec|audio_format|format)\s*[:=]\s*([\w/.-]+)""", RegexOption.IGNORE_CASE)
    private val flacFormatLine = Regex("""\b(FLAC_FLAC(?:_24BIT)?)\b""", RegexOption.IGNORE_CASE)
    private val bitrateLine = Regex("""(?:FileStreamer file average bitrate|average bitrate|bitrate)\s*[:=]\s*(\d+)""", RegexOption.IGNORE_CASE)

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
            bypassedForAlternateSource = false
            _state.update { it.copy(enabled = true, bypassed = false, error = null) }
            if (canStart(ctx)) start(ctx)
        } else {
            _state.update { it.copy(enabled = false) }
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
        _state.update { it.copy(requestedLossless = level == QUALITY_LOSSLESS, codec = null, bitrateBps = null) }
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
     * Pauses Soloist, silences AudioTrack immediately, and optionally stops & disables Soloist so
     * another playback source (Web Player / Native player) cleanly holds Spotify Connect without
     * stopping tracks or fighting over the session.
     */
    fun pauseAndReleaseForSourceSwitch(disableAndStop: Boolean = true) {
        bypassedForAlternateSource = true
        val ctx = app
        if (disableAndStop && ctx != null) {
            prefs(ctx).edit().putBoolean(KEY_ENABLED, false).apply()
        }
        pause()
        SoloistAudio.stopAndSilence()
        resetClockAnchor()
        if (disableAndStop) {
            stopAsync()
            _state.update {
                it.copy(
                    enabled = false,
                    running = false,
                    loggedIn = false,
                    active = false,
                    deviceId = null,
                    status = "stopped",
                    bypassed = true,
                    sampleRateHz = 0,
                    isFloatPcm = false,
                )
            }
        } else {
            _state.update { it.copy(active = false, status = "paused", bypassed = true) }
        }
    }

    /** Re-enables Soloist routing when the user switches playback source back to Soloist. */
    fun resumeRoutingFromSourceSwitch() {
        bypassedForAlternateSource = false
        crashes = 0
        val ctx = app
        if (ctx != null) {
            prefs(ctx).edit().putBoolean(KEY_ENABLED, true).apply()
            _state.update { it.copy(enabled = true, bypassed = false, error = null) }
            if (canStart(ctx) && process?.isAlive != true) {
                start(ctx)
            }
        } else {
            _state.update { it.copy(enabled = true, bypassed = false) }
        }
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
     * not report `device_id=...` (or reported a stale ID). Prefers an actively playing match and
     * ignores retired [staleDeviceIds] unless marked active by Connect.
     */
    fun bindDeviceFromConnect(id: String, name: String, isActive: Boolean = false) {
        if (id.isBlank() || name.isBlank()) return
        val ctx = app ?: return
        if (!name.equals(SoloistNames.connectName(ctx), ignoreCase = true)) return
        if (isActive) {
            staleDeviceIds.remove(id)
            verifiedConnectDeviceId = id
        } else {
            if (id in staleDeviceIds) return
            if (verifiedConnectDeviceId == null || _state.value.deviceId == null) {
                verifiedConnectDeviceId = id
            }
        }
        val currentId = _state.value.deviceId
        val shouldReplace = currentId.isNullOrBlank() ||
            currentId in staleDeviceIds ||
            (isActive && currentId != id)
        if (shouldReplace && currentId != id) {
            _state.update { it.copy(deviceId = id, active = if (isActive && !bypassedForAlternateSource) true else it.active) }
            say("bound Connect device_id=${id.take(8)}… (active=$isActive)")
            diag("bindDeviceFromConnect id=${id.take(10)} active=$isActive prev=${currentId?.take(10)} stdout=${stdoutDeviceId?.take(10)}")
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
                delay(if (com.music.spotui.di.AppForeground.inForeground) 5_000L else 12_000L)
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
        val en = isEnabled(ctx)
        _state.update { it.copy(enabled = en, account = signedInAccount(ctx) ?: it.account) }
        if (!supported(ctx)) return
        if (!en || !isAutoStart(ctx) || !canStart(ctx)) return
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
        bypassedForAlternateSource = false
        _state.update {
            it.copy(
                enabled = isEnabled(ctx),
                bypassed = false,
                account = signedInAccount(ctx) ?: it.account,
            )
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

    /** Stops Soloist off the caller thread (safe for main-thread playback source switches). */
    fun stopAsync() {
        Thread({ stop() }, "soloist-stop-req").apply {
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
        stateHeartbeatJob?.cancel()
        stateHeartbeatJob = null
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
        val prevId = _state.value.deviceId
        if (!prevId.isNullOrBlank()) staleDeviceIds.add(prevId)
        verifiedConnectDeviceId = null
        stdoutDeviceId = null
        lastSetQueueSignature = ""
        _state.update {
            State(
                enabled = app?.let { isEnabled(it) } ?: false,
                account = app?.let { signedInAccount(it) } ?: it.account,
                bypassed = bypassedForAlternateSource,
                log = it.log,
            )
        }
    }

    internal fun onAudioBegan() {
        if (bypassedForAlternateSource) {
            SoloistAudio.stopAndSilence()
            return
        }
        _state.update {
            it.copy(
                active = true,
                sampleRateHz = SoloistAudio.sampleRateHz,
                isFloatPcm = SoloistAudio.isFloatPcm,
            )
        }
        requestStateSync()
    }

    // ------------------------------------------------------------- Direct Connect playback routing

    private suspend fun ensureConnectDeviceId(forceRefresh: Boolean = false): String? {
        if (!MyspotiRuntime.isStarted) return null
        val cur = _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
        if (!forceRefresh && cur != null && (verifiedConnectDeviceId == cur || cur == stdoutDeviceId)) {
            return cur
        }
        repeat(6) { attempt ->
            runCatching { MyspotiRuntime.spotify.devices.refresh() }
            val list = MyspotiRuntime.spotify.devices.devices.value
            val ctx = app
            if (ctx != null) {
                val ownName = SoloistNames.connectName(ctx)
                val matches = list.filter { it.name.equals(ownName, ignoreCase = true) }
                matches.sortedByDescending { it.active }.forEach { d ->
                    bindDeviceFromConnect(d.id, d.name, d.active)
                }
                val best = matches.firstOrNull { it.active }?.id
                    ?: matches.firstOrNull { it.id !in staleDeviceIds }?.id
                if (!best.isNullOrBlank()) return best
            }
            val currentOk = _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
            if (currentOk != null && (!forceRefresh || attempt >= 1)) return currentOk
            if (process?.isAlive != true && !launching) return null
            if (attempt < 5) delay(250L)
        }
        return _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
    }

    private suspend fun resolveFromDeviceId(targetId: String): String {
        val current = MyspotiRuntime.spotify.devices.devices.value
        val candidate = current.firstOrNull { it.active && it.id != targetId }?.id
            ?: current.firstOrNull { it.local && it.id != targetId }?.id
            ?: current.firstOrNull { it.id != targetId && it.id !in staleDeviceIds }?.id
        if (!candidate.isNullOrBlank()) return candidate
        runCatching { MyspotiRuntime.spotify.devices.refresh() }
        val refreshed = MyspotiRuntime.spotify.devices.devices.value
        refreshed.forEach { bindDeviceFromConnect(it.id, it.name, it.active) }
        return refreshed.firstOrNull { it.active && it.id != targetId }?.id
            ?: refreshed.firstOrNull { it.local && it.id != targetId }?.id
            ?: refreshed.firstOrNull { it.id != targetId && it.id !in staleDeviceIds }?.id
            ?: targetId
    }

    /** Transfers active Spotify Connect playback onto this phone's Soloist device. */
    suspend fun transferHere(play: Boolean = false): Boolean {
        if (!MyspotiRuntime.isStarted) return false
        val id = ensureConnectDeviceId(forceRefresh = false) ?: return false
        val ok = runCatching {
            MyspotiRuntime.spotify.devices.transfer(id, play)
            true
        }.onFailure { Log.w(TAG, "transfer to Soloist failed: ${it.message}") }.getOrDefault(false)
        diag("transferHere id=${id.take(10)} play=$play ok=$ok")
        if (ok) {
            app?.let { com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(it)) }
            _state.update { it.copy(active = true) }
        }
        return ok
    }

    private fun loggingParams(): JSONObject = JSONObject()
        .put("page_instance_ids", JSONArray())
        .put("interaction_ids", JSONArray())
        .put("command_id", java.util.UUID.randomUUID().toString().replace("-", ""))

    private suspend fun awaitWsTrackConfirmation(
        expectedTrackUri: String?,
        generation: Int,
        seqBaseline: Int,
        timeoutMs: Long = 1_800L,
    ): Boolean {
        val startWall = android.os.SystemClock.elapsedRealtime()
        val deadline = startWall + timeoutMs
        var nextSyncAt = startWall + 200L
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (playGeneration.get() != generation) return false
            val st = _state.value
            val confirmedUri = st.confirmedTrackUri
            val seqMoved = wsEventSeq.get() > seqBaseline
            val uriMatches = expectedTrackUri == null || confirmedUri == expectedTrackUri
            val activePlaying = st.playing || SoloistAudio.isOutputPlaying || (seqMoved && st.status == "playing")
            if (uriMatches && confirmedUri != null && activePlaying && st.confirmedAtMs >= startWall - 150L) {
                diag("confirm_ok track=${confirmedUri.takeLast(14)} status=${st.status} elapsedMs=${android.os.SystemClock.elapsedRealtime() - startWall}")
                return true
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= nextSyncAt) {
                requestStateSync()
                nextSyncAt = now + 450L
            }
            delay(80L)
        }
        val st = _state.value
        diag("confirm_timeout expected=$expectedTrackUri actualConfirmed=${st.confirmedTrackUri} stateUri=${st.trackUri} status=${st.status} active=${st.active} elapsedMs=${android.os.SystemClock.elapsedRealtime() - startWall}")
        return false
    }

    /**
     * Plays a track on Soloist via:
     * 1. Direct localhost WebSocket `play` + `setUpcomingQueue` when an explicit order window owns playback
     *    and Soloist is active (avoiding flaky Connect context/pages drops while starting track immediately).
     * 2. Clean Spotify Connect `player/command/from/$from/to/$soloistId` (without conflicting `"url"` +
     *    `"pages"` together), preserving album playback & album gapless preload.
     * 3. Real WebSocket transition confirmation within ~1.8s: if Connect `200` is ignored by Soloist,
     *    refreshes Connect device ID once and retries ONCE directly via localhost WebSocket `play`.
     * Never silently fakes success or leaves spinners stuck if the engine does not confirm playback.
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
        val cleanedTrack = trackUri?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }

        diag("play_req ctx=$contextUri track=$cleanedTrack idx=$index posMs=$seekMs orderSize=${order?.size ?: 0} shuffle=$shuffle active=${_state.value.active} ws=${socket != null}")

        if (cleanedTrack != null) {
            lastManualPlayUri = cleanedTrack
            lastManualPlayAtMs = android.os.SystemClock.elapsedRealtime()
        }
        runCatching { File(ctx.cacheDir, "soloist-skip").writeText("1") }
        resetClockAnchor()

        var soloistId = ensureConnectDeviceId(forceRefresh = false)
        if (soloistId == null && socket == null) return false
        if (!MyspotiRuntime.isStarted) return false

        var cleanedOrder = order
            ?.mapNotNull { it.substringBefore('|').trim().takeIf { u -> u.startsWith("spotify:") } }
            ?.takeIf { it.isNotEmpty() }
        if (cleanedOrder == null && contextUri == "spotify:collection:tracks" && cleanedTrack != null) {
            val preserved = com.music.spotui.di.SongPlayer.preservedSongsFor(contextUri)
                .mapNotNull { s -> s.spotifyTrackId.takeIf { it.isNotBlank() }?.let { "spotify:track:$it" } }
            if (preserved.isNotEmpty()) {
                cleanedOrder = if (cleanedTrack in preserved) preserved else listOf(cleanedTrack) + preserved
            }
        }

        // Window of up to 80 items starting at the tapped track so large contexts start instantly.
        val windowSize = 80
        val windowOrder = if (cleanedOrder != null) {
            val pos = cleanedTrack?.let { cleanedOrder.indexOf(it) }?.takeIf { it >= 0 }
                ?: index?.takeIf { it in cleanedOrder.indices }
            if (pos != null) {
                val tail = cleanedOrder.subList(pos, minOf(cleanedOrder.size, pos + windowSize))
                if (tail.size < windowSize && pos > 0) tail + cleanedOrder.subList(0, minOf(pos, windowSize - tail.size)) else tail
            } else if (cleanedTrack != null) {
                (listOf(cleanedTrack) + cleanedOrder.filter { it != cleanedTrack }).take(windowSize)
            } else {
                cleanedOrder.take(windowSize)
            }
        } else null

        val resolvedCtxUri = resolveCollectionContextUri(ctx, contextUri)
        val isNativeContext = !resolvedCtxUri.isNullOrBlank() &&
            resolvedCtxUri != cleanedTrack &&
            !resolvedCtxUri.startsWith("spotify:internal:") &&
            (resolvedCtxUri.startsWith("spotify:playlist:") ||
                resolvedCtxUri.startsWith("spotify:album:") ||
                resolvedCtxUri.startsWith("spotify:artist:") ||
                resolvedCtxUri.endsWith(":collection") ||
                resolvedCtxUri.startsWith("spotify:show:"))

        val commandShuffle = when {
            windowOrder != null -> false
            cleanedTrack != null && shuffle == true -> false
            else -> shuffle ?: false
        }

        val remainingQueueUris: List<String> = when {
            windowOrder != null && windowOrder.size > 1 -> windowOrder.drop(1)
            cleanedTrack != null && !contextUri.isNullOrBlank() -> {
                val preserved = com.music.spotui.di.SongPlayer.preservedSongsFor(contextUri)
                    .mapNotNull { s -> s.spotifyTrackId.takeIf { it.isNotBlank() }?.let { "spotify:track:$it" } }
                val idx = preserved.indexOf(cleanedTrack)
                if (idx >= 0 && idx + 1 < preserved.size) preserved.subList(idx + 1, minOf(preserved.size, idx + windowSize))
                else emptyList()
            }
            else -> emptyList()
        }

        // Fast direct localhost WebSocket execution when Soloist is already active and Revera owns
        // explicit queue order (or standalone track), bypassing cloud Connect round-trip latency/drops.
        // Native albums with order == null continue using Connect context play so album gapless preload stays intact.
        val preferDirectWs = socket != null &&
            cleanedTrack != null &&
            _state.value.active &&
            (windowOrder != null || !isNativeContext)
        if (preferDirectWs && cleanedTrack != null) {
            val wsSeqBefore = wsEventSeq.get()
            setShuffle(false)
            diag("cmd_built mode=ws_direct trackUri=$cleanedTrack ctxUri=$resolvedCtxUri windowSize=${windowOrder?.size ?: 1} active=$_activeOrTrue")
            val wsSent = sendCommand("play", "uri" to cleanedTrack)
            diag("cmd_result attempt=ws_primary wsSent=$wsSent")
            if (wsSent && awaitWsTrackConfirmation(cleanedTrack, generation, wsSeqBefore, timeoutMs = 1_400L)) {
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                if (seekMs > 0L) seek(seekMs)
                if (remainingQueueUris.isNotEmpty()) {
                    scope.launch { queueAfter(cleanedTrack, remainingQueueUris, generation) }
                }
                return true
            }
            diag("retry_ws primary unconfirmed; falling back to Connect")
        }

        fun buildTrackContextJson(track: String): JSONObject = JSONObject()
            .put("uri", track)
            .put("url", "context://$track?spotify-apply-lenses=autoplay")
            .put("metadata", JSONObject())

        fun buildTarget(useTrackFallback: Boolean): Triple<JSONObject, JSONObject, Pair<String, String?>>? {
            if (useTrackFallback || (!isNativeContext && cleanedTrack != null)) {
                val track = cleanedTrack ?: return null
                return Triple(
                    buildTrackContextJson(track),
                    JSONObject().put("track_index", 0).put("track_uri", track),
                    "revera" to null,
                )
            }
            if (windowOrder != null) {
                val built = buildContextJson(resolvedCtxUri, cleanedTrack, windowOrder) ?: return null
                val posInWindow = cleanedTrack?.let { windowOrder.indexOf(it).takeIf { i -> i >= 0 } } ?: 0
                val skip = JSONObject().apply {
                    if (cleanedTrack != null) {
                        put("track_index", posInWindow)
                        put("track_uri", cleanedTrack)
                    } else if (index != null && index >= 0) {
                        put("track_index", index)
                    }
                }
                return Triple(built, skip, featureOf(resolvedCtxUri) to resolvedCtxUri)
            }
            val built = buildContextJson(resolvedCtxUri, cleanedTrack, null) ?: return null
            val skip = JSONObject().apply {
                if (cleanedTrack != null && resolvedCtxUri != null && resolvedCtxUri != cleanedTrack) {
                    put("track_uri", cleanedTrack)
                } else if (cleanedTrack != null) {
                    put("track_index", 0)
                    put("track_uri", cleanedTrack)
                } else if (index != null && index >= 0) {
                    put("track_index", index)
                }
            }
            return Triple(built, skip, featureOf(resolvedCtxUri) to resolvedCtxUri)
        }

        fun buildPlayBody(
            ctxJson: JSONObject,
            skipToJson: JSONObject,
            feature: String,
            viewUri: String?,
        ): String {
            val options = JSONObject()
                .put("skip_to", skipToJson)
                .put("seek_to", seekMs)
                .put("initially_paused", false)
                .put("license", "tft")
                .put(
                    "player_options_override",
                    JSONObject()
                        .put("shuffling_context", commandShuffle)
                        .put("repeating_context", false)
                        .put("repeating_track", false),
                )
            val playOrigin = JSONObject()
                .put("feature_identifier", feature)
                .put("feature_version", "1")
                .apply { if (!viewUri.isNullOrBlank()) put("view_uri", viewUri) }
            return JSONObject().put(
                "command",
                JSONObject()
                    .put("endpoint", "play")
                    .put("context", ctxJson)
                    .put("play_origin", playOrigin)
                    .put("options", options)
                    .put("logging_params", loggingParams()),
            ).toString()
        }

        var usingTrackFallback = !isNativeContext && cleanedTrack != null
        var target = buildTarget(usingTrackFallback) ?: return false
        var activeTargetId = soloistId ?: ensureConnectDeviceId(forceRefresh = true) ?: return false
        var fromId = resolveFromDeviceId(activeTargetId)
        val delays = longArrayOf(0L, 450L, 900L, 1_500L)
        var didDeviceRefreshRetry = false

        for (attempt in delays.indices) {
            if (playGeneration.get() != generation) return false
            if (delays[attempt] > 0L) delay(delays[attempt])
            if (playGeneration.get() != generation) return false

            val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$activeTargetId"
            val (ctxJson, skipJson, origin) = target
            val body = buildPlayBody(ctxJson, skipJson, origin.first, origin.second)
            val modeLabel = when {
                usingTrackFallback -> "connect_track_fallback"
                windowOrder != null -> "connect_pages"
                else -> "connect_native_context"
            }
            val devicesDesc = MyspotiRuntime.spotify.devices.devices.value.joinToString { "${it.name}:${it.id.take(8)}(active=${it.active})" }
            diag("cmd_built mode=$modeLabel from=${fromId.take(10)} to=${activeTargetId.take(10)} stdout=${stdoutDeviceId?.take(10)} ctxUri=$resolvedCtxUri track=$cleanedTrack window=${windowOrder?.size ?: 0} shuf=$commandShuffle devices=[$devicesDesc]")

            val seqBefore = wsEventSeq.get()
            val result = runCatching {
                MyspotiRuntime.spotify.http.send("POST", url, body)
            }
            val (code, text) = result.getOrNull() ?: (-1 to (result.exceptionOrNull()?.message ?: "error"))
            diag("cmd_result attempt=${attempt + 1} http=$code body=${text.take(140)}")

            if (code in 200..299) {
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                _state.update { it.copy(active = true) }
                if (windowOrder != null) setShuffle(false) else if (shuffle != null) setShuffle(shuffle)
                Log.i(TAG, "Connect play accepted ($code): ${cleanedTrack ?: resolvedCtxUri} (fallback=$usingTrackFallback)")

                if (awaitWsTrackConfirmation(cleanedTrack, generation, seqBefore, timeoutMs = 1_800L)) {
                    if (usingTrackFallback && cleanedTrack != null && remainingQueueUris.isNotEmpty()) {
                        scope.launch { queueAfter(cleanedTrack, remainingQueueUris, generation) }
                    }
                    return true
                }

                // Connect accepted 200 but Soloist ignored it! Check if device ID went stale first.
                if (!didDeviceRefreshRetry) {
                    didDeviceRefreshRetry = true
                    val refreshedId = ensureConnectDeviceId(forceRefresh = true)
                    if (refreshedId != null && refreshedId != activeTargetId) {
                        diag("retry_connect_refresh old=${activeTargetId.take(10)} new=${refreshedId.take(10)}")
                        staleDeviceIds.add(activeTargetId)
                        activeTargetId = refreshedId
                        fromId = resolveFromDeviceId(refreshedId)
                        continue
                    }
                }

                // Direct localhost WebSocket retry ONCE when Connect 200 is a no-op.
                if (socket != null && cleanedTrack != null) {
                    diag("retry_ws after Connect 200 no-op track=$cleanedTrack")
                    val wsSeq = wsEventSeq.get()
                    if (!_state.value.active) {
                        runCatching { MyspotiRuntime.spotify.devices.transfer(activeTargetId, false) }
                        delay(150L)
                    }
                    if (sendCommand("play", "uri" to cleanedTrack) &&
                        awaitWsTrackConfirmation(cleanedTrack, generation, wsSeq, timeoutMs = 1_800L)
                    ) {
                        if (seekMs > 0L) seek(seekMs)
                        if (remainingQueueUris.isNotEmpty()) {
                            scope.launch { queueAfter(cleanedTrack, remainingQueueUris, generation) }
                        }
                        return true
                    }
                }

                diag("fallback_failed Connect 200 ignored and WS retry did not confirm $cleanedTrack")
                return false
            }

            if ((code == 400 || code == 403 || code == 404 || code == 410) && !usingTrackFallback && cleanedTrack != null) {
                usingTrackFallback = true
                target = buildTarget(useTrackFallback = true) ?: break
                continue
            }
            if ((code == 404 || code == 410) && !didDeviceRefreshRetry) {
                didDeviceRefreshRetry = true
                val refreshed = ensureConnectDeviceId(forceRefresh = true)
                if (refreshed != null && refreshed != activeTargetId) {
                    staleDeviceIds.add(activeTargetId)
                    activeTargetId = refreshed
                    fromId = resolveFromDeviceId(refreshed)
                    continue
                }
            }
            val retryable = code == 400 || code == 403 || code == 404 || code == 410 || code == 502 || code == 503 || code == -1
            if (!retryable) break
            if ((code == 404 || code == 410) && System.currentTimeMillis() - runStartedAt > REGISTER_GRACE_MS && attempt >= 2) {
                break
            }
        }

        // Last direct localhost WS attempt if Connect retries all failed
        if (socket != null && cleanedTrack != null) {
            diag("retry_ws final fallback track=$cleanedTrack")
            val wsSeq = wsEventSeq.get()
            if (sendCommand("play", "uri" to cleanedTrack) &&
                awaitWsTrackConfirmation(cleanedTrack, generation, wsSeq, timeoutMs = 1_800L)
            ) {
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                _state.update { it.copy(active = true) }
                if (seekMs > 0L) seek(seekMs)
                if (remainingQueueUris.isNotEmpty()) {
                    scope.launch { queueAfter(cleanedTrack, remainingQueueUris, generation) }
                }
                return true
            }
        }
        diag("fallback_failed exhausted for ${cleanedTrack ?: resolvedCtxUri}")
        return false
    }

    private val _activeOrTrue: Boolean get() = _state.value.active

    /**
     * Queues [uris] after [trackUri] via Connect `set_queue` once Soloist confirms playback of
     * [trackUri] (Square's `queueAfter`), preserving user hand-queued tracks ahead of the list.
     */
    private suspend fun queueAfter(trackUri: String, uris: List<String>, generation: Int): Boolean {
        if (uris.isEmpty()) return true
        val until = System.currentTimeMillis() + 5_000L
        while ((_state.value.confirmedTrackUri ?: _state.value.trackUri) != trackUri && System.currentTimeMillis() < until) {
            if (playGeneration.get() != generation) return false
            delay(120L)
        }
        if (playGeneration.get() != generation) return false
        delay(250L)
        if (playGeneration.get() != generation) return false
        return setUpcomingQueue(uris)
    }

    /**
     * Replaces upcoming context tracks on Soloist via Spotify Connect `set_queue` WITHOUT stopping
     * or restarting the currently playing track (preserves user-queued items ahead of [upcomingUris]).
     */
    suspend fun setUpcomingQueue(upcomingUris: List<String>): Boolean {
        val soloistId = ensureConnectDeviceId(forceRefresh = false) ?: return false
        if (!MyspotiRuntime.isStarted) return false
        val fromId = resolveFromDeviceId(soloistId)
        val handQueued = com.music.spotui.di.SongPlayer.engineQueue.value.queued
            .mapNotNull { item -> item.uri.takeIf { it.startsWith("spotify:") }?.let { it to item.uid } }
        val contextSlice = upcomingUris.asSequence()
            .map { it.substringBefore('|').trim() }
            .filter { it.startsWith("spotify:") }
            .take(80)
            .toList()
        val sig = "${handQueued.joinToString(",") { it.first }}|${contextSlice.joinToString(",")}"
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (sig == lastSetQueueSignature && nowMs - lastSetQueueAtMs < 2_500L) {
            return true
        }
        lastSetQueueSignature = sig
        lastSetQueueAtMs = nowMs

        val nextTracks = JSONArray().apply {
            handQueued.forEach { (uri, uid) ->
                put(
                    JSONObject()
                        .put("uri", uri)
                        .apply { if (uid.isNotBlank()) put("uid", uid) }
                        .put("provider", "queue")
                        .put("metadata", JSONObject().put("is_queued", "true")),
                )
            }
            contextSlice.forEachIndexed { idx, uri ->
                put(
                    JSONObject()
                        .put("uri", uri)
                        .put("uid", "revera-ctx-$idx")
                        .put("provider", "context")
                        .put("metadata", JSONObject()),
                )
            }
        }
        val body = JSONObject().put(
            "command",
            JSONObject()
                .put("endpoint", "set_queue")
                .put("next_tracks", nextTracks)
                .put("prev_tracks", JSONArray())
                .put("queue_revision", "")
                .put("logging_params", loggingParams()),
        ).toString()
        val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$soloistId"
        val res = runCatching { MyspotiRuntime.spotify.http.send("POST", url, body) }.getOrNull() ?: return false
        diag("setUpcomingQueue queued=${handQueued.size} ctxWindow=${contextSlice.size} http=${res.first}")
        if (res.first in 200..299) {
            scope.launch { delay(200L); requestStateSync() }
            return true
        }
        Log.w(TAG, "Connect set_queue failed (${res.first}): ${res.second.take(120)}")
        return false
    }

    /** Jumps directly to a queued or upcoming item via Spotify Connect `skip_next` on Soloist. */
    suspend fun skipToTrack(uri: String, uid: String? = null): Boolean {
        val cleaned = uri.substringBefore('|').trim().takeIf { it.isNotEmpty() } ?: return false
        val soloistId = ensureConnectDeviceId(forceRefresh = false) ?: return false
        if (!MyspotiRuntime.isStarted) return false
        val fromId = resolveFromDeviceId(soloistId)
        lastManualPlayUri = cleaned
        lastManualPlayAtMs = android.os.SystemClock.elapsedRealtime()
        app?.let { runCatching { File(it.cacheDir, "soloist-skip").writeText("1") } }
        resetClockAnchor()
        val trackObj = JSONObject().put("uri", cleaned).apply {
            if (!uid.isNullOrBlank()) put("uid", uid)
        }
        val body = JSONObject().put(
            "command",
            JSONObject()
                .put("endpoint", "skip_next")
                .put("track", trackObj)
                .put("logging_params", loggingParams()),
        ).toString()
        val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$soloistId"
        val seqBefore = wsEventSeq.get()
        val res = runCatching { MyspotiRuntime.spotify.http.send("POST", url, body) }.getOrNull() ?: return false
        diag("skipToTrack track=$cleaned http=${res.first}")
        if (res.first in 200..299) {
            app?.let { com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(it)) }
            _state.update { it.copy(active = true) }
            if (awaitWsTrackConfirmation(cleaned, playGeneration.get(), seqBefore, timeoutMs = 1_500L)) {
                return true
            }
            if (socket != null) {
                val wsSeq = wsEventSeq.get()
                if (sendCommand("play", "uri" to cleaned) &&
                    awaitWsTrackConfirmation(cleaned, playGeneration.get(), wsSeq, timeoutMs = 1_500L)
                ) {
                    return true
                }
            }
            return false
        }
        Log.w(TAG, "Connect skipToTrack failed (${res.first}): ${res.second.take(120)}")
        return false
    }

    private fun featureOf(contextUri: String?): String = when {
        contextUri.isNullOrBlank() -> "revera"
        contextUri.startsWith("spotify:playlist:") -> "playlist"
        contextUri.startsWith("spotify:album:") -> "album"
        contextUri.startsWith("spotify:artist:") -> "artist"
        contextUri.endsWith(":collection") -> "your_library"
        else -> "revera"
    }

    private fun resolveCollectionContextUri(ctx: Context, contextUri: String?): String? {
        if (contextUri != "spotify:collection:tracks") return contextUri
        val account = _state.value.account?.takeIf { it.isNotBlank() } ?: signedInAccount(ctx)?.takeIf { it.isNotBlank() }
        return if (account != null) "spotify:user:$account:collection" else contextUri
    }

    private fun buildContextJson(contextUri: String?, trackUri: String?, order: List<String>?): JSONObject? {
        if (!order.isNullOrEmpty()) {
            val cleaned = order.mapNotNull { it.substringBefore('|').trim().takeIf { u -> u.startsWith("spotify:") } }
            if (cleaned.isNotEmpty()) {
                val tracks = JSONArray().apply { cleaned.forEach { put(JSONObject().put("uri", it)) } }
                val name = contextUri?.takeIf { it.isNotBlank() } ?: LIST_CONTEXT
                // NEVER send "url": "context://..." together with inline "pages": the backend
                // resolves native "url" and ignores/conflicts with the explicit track page.
                return JSONObject()
                    .put("uri", name)
                    .put("metadata", JSONObject().put("is_loading", "false"))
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
        Log.d(TAG, "pause asked, ${SoloistAudio.aheadMs} ms buffered ahead")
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
                val fromId = resolveFromDeviceId(soloistId)
                val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$soloistId"
                val body = JSONObject().put(
                    "command",
                    JSONObject()
                        .put("endpoint", "set_shuffling_context")
                        .put("value", enabled)
                        .put("logging_params", loggingParams()),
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
                    requestedLossless = quality(ctx) == QUALITY_LOSSLESS,
                    bypassed = bypassedForAlternateSource,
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
            stdoutDeviceId = id
            staleDeviceIds.remove(id)
            _state.update { it.copy(deviceId = verifiedConnectDeviceId ?: id) }
            AppLog.d("soloist: stdout device_id=${id.take(8)}…")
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
        flacFormatLine.find(line)?.let { m ->
            _state.update { it.copy(codec = m.groupValues[1]) }
        }
    }

    private fun onSignedIn(ctx: Context, username: String) {
        recordSignedIn(ctx, username)
        val prefsUpdated = SoloistRuntime.writeQuality(SoloistRuntime.home(ctx), quality(ctx), isNormalise(ctx))
        if (!bypassedForAlternateSource && isEnabled(ctx)) {
            com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
        }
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
                    if (verifiedConnectDeviceId != null) return@launch
                    delay(if (attempt == 0) 800L else 2_500L)
                    if (MyspotiRuntime.isStarted) {
                        runCatching { MyspotiRuntime.spotify.devices.refresh() }
                        MyspotiRuntime.spotify.devices.devices.value.forEach { d ->
                            bindDeviceFromConnect(d.id, d.name, d.active)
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
        val p = prefs(ctx)
        val shouldEnableInitial = !bypassedForAlternateSource && (!p.contains(KEY_ENABLED) || p.getString(KEY_ACCOUNT, null).isNullOrBlank())
        val edit = p.edit().putString(KEY_ACCOUNT, username)
        if (shouldEnableInitial) {
            edit.putBoolean(KEY_ENABLED, true)
        }
        edit.apply()
        val enabledNow = p.getBoolean(KEY_ENABLED, false)
        _state.update { it.copy(loggedIn = true, account = username, error = null, enabled = enabledNow) }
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
        val type = event.optString("type")
        wsEventSeq.incrementAndGet()
        when (type) {
            "auth_state" -> {
                val loggedIn = event.optBoolean("logged_in")
                val active = !bypassedForAlternateSource && event.optBoolean("is_active")
                val name = listOf("username", "user", "canonical_username", "display_name")
                    .firstNotNullOfOrNull { k -> event.optString(k).takeIf(String::isNotEmpty) }
                if (loggedIn) {
                    onSignedIn(ctx, name ?: signedInAccount(ctx) ?: "Spotify")
                }
                _state.update { it.copy(loggedIn = loggedIn, active = active, bypassed = bypassedForAlternateSource) }
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "playback_state", "state", "get_state", "get_queue" -> {
                val item = event.optJSONObject("item")
                val uri = item?.optString("uri")?.takeIf(String::isNotEmpty)
                val title = item?.let { it.optString("name").ifBlank { it.optString("title") } }?.takeIf(String::isNotEmpty)
                val albumObj = item?.optJSONObject("album")
                val albumName = albumObj?.optString("name")?.takeIf(String::isNotEmpty)
                val coverUrl = listOfNotNull(
                    item?.optString("cover_url")?.takeIf(String::isNotEmpty),
                    item?.optString("image_url")?.takeIf(String::isNotEmpty),
                    albumObj?.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf(String::isNotEmpty),
                ).firstOrNull()
                val artistsStr = item?.optJSONArray("artists")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.optString("name")?.takeIf(String::isNotEmpty)
                            ?: arr.optString(i).takeIf(String::isNotEmpty)
                    }.joinToString(", ").takeIf(String::isNotEmpty)
                }
                val rawStatus = event.optString("status", _state.value.status)
                val status = if (bypassedForAlternateSource) "paused" else rawStatus
                val active = !bypassedForAlternateSource && event.optBoolean("is_active", _state.value.active)
                val options = event.optJSONObject("options")
                val ctxUri = event.optString("context_uri").ifBlank {
                    event.optJSONObject("context")?.optString("uri").orEmpty()
                }.takeIf(String::isNotEmpty)
                val nextTracksArr = event.optJSONArray("next_tracks") ?: event.optJSONArray("queue")
                val parsedNext = if (nextTracksArr != null) {
                    (0 until nextTracksArr.length()).mapNotNull { idx ->
                        val obj = nextTracksArr.optJSONObject(idx)
                        obj?.optString("uri")?.takeIf(String::isNotEmpty)
                            ?: nextTracksArr.optString(idx).takeIf { it.startsWith("spotify:") }
                    }
                } else null
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                val durMs = listOf("duration_ms", "duration")
                    .firstNotNullOfOrNull { k ->
                        (if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it > 0L } else null)
                            ?: item?.let { itObj -> if (itObj.has(k) && !itObj.isNull(k)) itObj.optLong(k, -1L).takeIf { it > 0L } else null }
                    }
                if (bypassedForAlternateSource && rawStatus == "playing") {
                    pause()
                    SoloistAudio.stopAndSilence()
                }
                if (!_state.value.loggedIn) {
                    onSignedIn(ctx, signedInAccount(ctx) ?: "Spotify")
                }
                val nowWall = android.os.SystemClock.elapsedRealtime()
                _state.update {
                    it.copy(
                        loggedIn = true,
                        status = status,
                        active = active,
                        bypassed = bypassedForAlternateSource,
                        trackUri = uri ?: it.trackUri,
                        confirmedTrackUri = uri ?: it.confirmedTrackUri,
                        confirmedAtMs = if (uri != null) nowWall else it.confirmedAtMs,
                        title = title ?: if (uri != null && uri != it.trackUri) null else it.title,
                        artists = artistsStr ?: if (uri != null && uri != it.trackUri) null else it.artists,
                        album = albumName ?: if (uri != null && uri != it.trackUri) null else it.album,
                        coverUrl = coverUrl ?: if (uri != null && uri != it.trackUri) null else it.coverUrl,
                        durationMs = durMs ?: it.durationMs,
                        positionMs = posMs ?: it.positionMs,
                        contextUri = ctxUri ?: it.contextUri,
                        nextUris = parsedNext ?: it.nextUris,
                        shuffle = options?.optBoolean("shuffle", it.shuffle) ?: it.shuffle,
                        repeat = options?.optString("repeat", it.repeat) ?: it.repeat,
                    )
                }
                if (posMs != null && !bypassedForAlternateSource) {
                    anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = false)
                }
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "track_changed" -> {
                val prevUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
                val item = event.optJSONObject("item")
                val uri = item?.optString("uri")?.takeIf(String::isNotEmpty)
                val title = item?.let { it.optString("name").ifBlank { it.optString("title") } }?.takeIf(String::isNotEmpty)
                val albumObj = item?.optJSONObject("album")
                val albumName = albumObj?.optString("name")?.takeIf(String::isNotEmpty)
                val coverUrl = listOfNotNull(
                    item?.optString("cover_url")?.takeIf(String::isNotEmpty),
                    item?.optString("image_url")?.takeIf(String::isNotEmpty),
                    albumObj?.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.takeIf(String::isNotEmpty),
                ).firstOrNull()
                val artistsStr = item?.optJSONArray("artists")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        arr.optJSONObject(i)?.optString("name")?.takeIf(String::isNotEmpty)
                            ?: arr.optString(i).takeIf(String::isNotEmpty)
                    }.joinToString(", ").takeIf(String::isNotEmpty)
                }
                val posMs = if (event.has("position_ms") && !event.isNull("position_ms")) event.optLong("position_ms", 0L).coerceAtLeast(0L) else 0L
                val durMs = item?.optLong("duration_ms", 0L)?.takeIf { it > 0L }
                val nowWall = android.os.SystemClock.elapsedRealtime()
                diag("ws_track_changed prev=$prevUri next=$uri manual=${uri != null && wasManuallyPlayedRecently(uri)}")
                _state.update {
                    it.copy(
                        trackUri = uri ?: it.trackUri,
                        confirmedTrackUri = uri ?: it.confirmedTrackUri,
                        confirmedAtMs = if (uri != null) nowWall else it.confirmedAtMs,
                        title = title ?: if (uri != null && uri != it.trackUri) null else it.title,
                        artists = artistsStr ?: if (uri != null && uri != it.trackUri) null else it.artists,
                        album = albumName ?: if (uri != null && uri != it.trackUri) null else it.album,
                        coverUrl = coverUrl ?: if (uri != null && uri != it.trackUri) null else it.coverUrl,
                        durationMs = durMs ?: it.durationMs,
                        positionMs = posMs,
                    )
                }
                if (!bypassedForAlternateSource) {
                    anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = true)
                    val isManual = uri != null && wasManuallyPlayedRecently(uri)
                    if (!isManual && !prevUri.isNullOrBlank() && !uri.isNullOrBlank() && prevUri != uri) {
                        com.music.spotui.di.SongPlayer.onSoloistTrackChanged(prevUri, uri)
                    }
                    scope.launch { delay(220L); requestStateSync() }
                }
            }
            "playback_changed" -> {
                val rawStatus = event.optString("status", _state.value.status)
                val status = if (bypassedForAlternateSource) "paused" else rawStatus
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                if (bypassedForAlternateSource && rawStatus == "playing") {
                    pause()
                    SoloistAudio.stopAndSilence()
                }
                _state.update {
                    it.copy(
                        status = status,
                        positionMs = posMs ?: it.positionMs,
                        confirmedAtMs = android.os.SystemClock.elapsedRealtime(),
                        bypassed = bypassedForAlternateSource,
                    )
                }
                if (!bypassedForAlternateSource) {
                    if (posMs != null) {
                        anchorFromDecoder(posMs, forceSnap = false)
                    } else {
                        requestStateSync()
                    }
                }
            }
            "position_changed", "seeked" -> {
                val posMs = listOf("position_ms", "position", "progress_ms")
                    .firstNotNullOfOrNull { k -> if (event.has(k) && !event.isNull(k)) event.optLong(k, -1L).takeIf { it >= 0L } else null }
                if (posMs != null && !bypassedForAlternateSource) {
                    _state.update { it.copy(positionMs = posMs) }
                    anchorFromDecoder(posMs, forceSnap = true)
                }
            }
            "device_changed" -> {
                val active = !bypassedForAlternateSource && event.optBoolean("is_active", _state.value.active)
                _state.update { it.copy(active = active, bypassed = bypassedForAlternateSource) }
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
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
                if (msg != null) {
                    diag("ws_error msg=$msg")
                    say("Soloist error: $msg")
                }
            }
        }
    }
}
