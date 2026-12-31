// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0,
// and Spotifast (https://github.com/crmne/spotifast).
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.StatFs
import android.util.Log
import app.myspoti.host.android.AppLog
import app.myspoti.host.android.MyspotiRuntime
import app.myspoti.host.android.PlaybackService
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
        val requestedLossless: Boolean = true,
        val bypassed: Boolean = false,
    ) {
        val playing: Boolean get() = status == "playing"
        val bitrateKbps: Int? get() = bitrateBps?.takeIf { it > 0 }?.let { it / 1000 }
        val isLossless: Boolean
            get() {
                val c = codec?.lowercase().orEmpty()
                if ("flac" in c) return true
                if ((bitrateBps ?: 0) > 450_000) return true
                val explicitlyLossyCodec = "vorbis" in c || "ogg" in c || "mp3" in c || "aac" in c || "mp4a" in c || "opus" in c
                val explicitlyLossyBitrate = (bitrateBps ?: 0) in 1..400_000
                return requestedLossless && !explicitlyLossyCodec && !explicitlyLossyBitrate
            }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client by lazy { com.music.spotui.data.AppHttp.newBuilder().pingInterval(20, TimeUnit.SECONDS).build() }
    private val lifecycleLock = Any()
    private val fifoSeq = AtomicInteger(0)
    private val playGeneration = AtomicInteger(0)

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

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
    @Volatile private var pendingQualityRestart = false
    /** When true, user explicitly switched away from Soloist to Native/Web playback for this session. */
    @Volatile var bypassedForAlternateSource: Boolean = false
        private set
    /** Tracks the last manually selected URI so WebSocket `track_changed` never triggers shuffle auto-advance. */
    @Volatile private var lastManualPlayUri: String? = null
    @Volatile private var lastManualPlayAtMs: Long = 0L

    /** Tracks stdout vs verified Connect device IDs and retired IDs across restarts. */
    @Volatile private var stdoutDeviceId: String? = null
    @Volatile private var verifiedConnectDeviceId: String? = null
    @Volatile private var launchedConnectName: String? = null
    private val staleDeviceIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val wsEventSeq = AtomicInteger(0)
    private val wsWaiters = ArrayList<CompletableDeferred<Unit>>()
    private val queuePushSeq = AtomicInteger(0)
    private val queuePushMutex = Mutex()
    @Volatile private var lastSetQueueSignature: String = ""
    @Volatile private var lastSetQueueAtMs: Long = 0L

    @Volatile private var networkCallbackRegistered = false
    @Volatile private var lastNetworkCheckAtMs: Long = 0L
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onNetworkChanged()
        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                onNetworkChanged()
            }
        }
    }

    private fun onNetworkChanged() {
        val ctx = app ?: return
        if (stopping || !isEnabled(ctx) || process?.isAlive != true) return
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastNetworkCheckAtMs < 2_000L) return
        lastNetworkCheckAtMs = now
        val port = _state.value.socketPort
        if (socket == null && port != null) {
            wsReconnects = 0
            connectSocket(ctx, port)
        } else if (socket != null) {
            requestStateSync()
            if (!_state.value.loggedIn) {
                scheduleOfflineRetry(ctx)
            }
        }
    }

    private fun registerNetworkCallback(ctx: Context) {
        if (networkCallbackRegistered) return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun unregisterNetworkCallback(ctx: Context) {
        if (!networkCallbackRegistered) return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        networkCallbackRegistered = false
        runCatching { cm.unregisterNetworkCallback(networkCallback) }
    }

    private fun maybeRunDeferredQualityRestart(ctx: Context) {
        if (!pendingQualityRestart || qualityAppliedRestart || stopping || !isEnabled(ctx)) return
        scope.launch {
            delay(1_200L)
            if (pendingQualityRestart && !qualityAppliedRestart && !stopping &&
                isEnabled(ctx) && process?.isAlive == true &&
                !_state.value.playing && !SoloistAudio.isOutputPlaying
            ) {
                pendingQualityRestart = false
                qualityAppliedRestart = true
                say("running deferred quality restart now that playback is idle")
                restart(ctx)
            }
        }
    }

    /** Pause -> seek -> resume state so a stalled paused seek recovers cleanly on resume. */
    @Volatile private var pendingPausedSeekMs: Long? = null
    @Volatile private var pendingPausedSeekUri: String? = null
    @Volatile private var lastPauseCommandAtMs: Long = 0L
    @Volatile private var lastResumeCommandAtMs: Long = 0L
    private val resumeGeneration = AtomicInteger(0)
    @Volatile private var resumeWatchdogJob: kotlinx.coroutines.Job? = null
    @Volatile private var seekSyncJob: kotlinx.coroutines.Job? = null

    internal fun shouldAutoClearUserPause(userPausedAtMs: Long, nowMs: Long): Boolean {
        if (!_state.value.playing) return false
        if (lastResumeCommandAtMs > lastPauseCommandAtMs) return true
        return (nowMs - userPausedAtMs) > 3_500L && (nowMs - lastPauseCommandAtMs) > 3_500L
    }

    data class FallbackSnapshot(
        val trackUri: String?,
        val contextUri: String?,
        val positionMs: Long,
        val shuffle: Boolean,
        val reason: String,
    )

    @Volatile private var healthBypassUntilMs: Long = 0L
    @Volatile private var consecutiveFailures: Int = 0
    @Volatile var onHealthFallback: ((FallbackSnapshot) -> Unit)? = null
    @Volatile var onLoggedInCallback: (() -> Unit)? = null

    val isHealthBypassed: Boolean
        get() = healthBypassUntilMs > 0L && android.os.SystemClock.elapsedRealtime() < healthBypassUntilMs

    fun clearHealthFallback() {
        healthBypassUntilMs = 0L
        consecutiveFailures = 0
        if (bypassedForAlternateSource) return
        _state.update { it.copy(bypassed = false) }
    }

    fun recordConfirmedAudio() {
        consecutiveFailures = 0
    }

    fun onPlayAttemptFailed(
        trackUri: String?,
        contextUri: String?,
        positionMs: Long,
        shuffle: Boolean,
        reason: String,
    ): Boolean {
        val count = ++consecutiveFailures
        diag("play_attempt_failed count=$count reason=$reason track=$trackUri")
        if (SoloistHealthPolicy.shouldTripOnFailures(count)) {
            tripHealthFallback(reason, trackUri, contextUri, positionMs, shuffle)
            return true
        }
        return false
    }

    fun tripHealthFallback(
        reason: String,
        explicitTrackUri: String? = null,
        explicitContextUri: String? = null,
        explicitPositionMs: Long? = null,
        explicitShuffle: Boolean? = null,
    ) {
        val st = _state.value
        val track = explicitTrackUri ?: st.confirmedTrackUri ?: st.trackUri
        val ctxUri = explicitContextUri ?: st.contextUri
        val pos = (explicitPositionMs ?: audiblePositionMs(st.positionMs)).coerceAtLeast(0L)
        val shuf = explicitShuffle ?: st.shuffle
        healthBypassUntilMs = android.os.SystemClock.elapsedRealtime() + SoloistHealthPolicy.COOLDOWN_MS
        diag("health_circuit_open reason=$reason cooldownMs=${SoloistHealthPolicy.COOLDOWN_MS} track=$track posMs=$pos")
        say("Soloist bypassed for ${SoloistHealthPolicy.COOLDOWN_MS / 1000}s ($reason); continuing on standard player")
        resumeWatchdogJob?.cancel()
        clearPausedSeekState()
        pausedAtMs = -1L
        pausedTrack = null
        sendCommand("pause")
        SoloistAudio.stopAndSilence()
        resetClockAnchor()
        _state.update { it.copy(active = false, status = "paused", bypassed = true) }
        onHealthFallback?.invoke(FallbackSnapshot(track, ctxUri, pos, shuf, reason))
    }

    fun onAudioRouteChanged() {
        SoloistAudio.onRouteChanged()
        clockModel.rebase(
            nowWallMs = android.os.SystemClock.elapsedRealtime(),
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = _state.value.playing && SoloistAudio.isOutputPlaying,
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
            repeatActive = isRepeatActiveForClock(),
        )
    }

    private fun clearPausedSeekState() {
        pendingPausedSeekMs = null
        pendingPausedSeekUri = null
    }

    internal fun isResumingTransientCork(lastFlushMs: Long): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastResumeCommandAtMs > lastPauseCommandAtMs && now - lastResumeCommandAtMs < 650L) {
            return true
        }
        return (now - lastFlushMs < 1_600L) && _state.value.playing
    }

    private fun diag(msg: String) {
        val line = "[SOLOIST] $msg"
        Log.i(TAG, redact(line))
        AppLog.d(redact(line))
    }

    @Volatile private var pendingSkipTargetUri: String? = null
    @Volatile private var pendingSkipUntilMs: Long = 0L

    fun hasLoadedTrack(): Boolean =
        !(_state.value.confirmedTrackUri ?: _state.value.trackUri).isNullOrBlank()

    internal fun wasManuallyPlayedRecently(uri: String): Boolean {
        val last = lastManualPlayUri ?: return false
        return last == uri && (android.os.SystemClock.elapsedRealtime() - lastManualPlayAtMs) < 6_000L
    }

    // ── Hardware-locked audible position clock (locks lyrics & scrubber to AudioTrack DAC frames) ──
    private val clockModel = SoloistClockModel()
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
        consecutiveFailures = 0
        healthBypassUntilMs = 0L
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
            if (bypassedForAlternateSource || isHealthBypassed) return false
            val ctx = app ?: return false
            return isEnabled(ctx) && isReady
        }

    /**
     * True whenever Soloist is enabled and configured as the user's primary player and has not
     * been explicitly bypassed via Playback Source switching or an active health circuit breaker.
     */
    val isPrimaryPreferred: Boolean
        get() {
            if (bypassedForAlternateSource || isHealthBypassed) return false
            val ctx = app ?: return false
            return isEnabled(ctx) && (isConnected || isSetupComplete(ctx))
        }

    /** True when Soloist is currently running and signed in (even if temporarily bypassed). */
    val isConnected: Boolean
        get() = _state.value.let { it.running && it.loggedIn }

    /**
     * Soloist preload depth: warm 2 upcoming tracks while connected to Soloist so skips and
     * revisited tracks stay instant, and 0 otherwise.
     */
    fun effectivePreloadCount(): Int = if (isConnected) 2 else 0

    fun preloadSettingValue(): String = effectivePreloadCount().toString()

    /** True when Soloist is currently the active Spotify playback device inside this app. */
    val isHandlingPlayback: Boolean
        get() {
            if (bypassedForAlternateSource || isHealthBypassed) return false
            val s = _state.value
            return isReady && (s.active || s.playing || SoloistAudio.isOutputPlaying || pendingPausedSeekMs != null)
        }

    /**
     * Pauses Soloist, silences AudioTrack immediately, and optionally stops & disables Soloist so
     * another playback source (Web Player / Native player) cleanly holds Spotify Connect without
     * stopping tracks or fighting over the session.
     */
    fun pauseAndReleaseForSourceSwitch(disableAndStop: Boolean = true) {
        bypassedForAlternateSource = true
        clearPausedSeekState()
        resumeWatchdogJob?.cancel()
        val ctx = app
        if (disableAndStop && ctx != null) {
            prefs(ctx).edit().putBoolean(KEY_ENABLED, false).apply()
        }
        pause()
        SoloistAudio.stopAndSilence()
        pausedAtMs = -1L
        pausedTrack = null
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

    /**
     * Smoothly silences Soloist audio and clears paused/active flags immediately before sending a
     * Spotify Connect transfer to a remote speaker/PC so both devices never play together.
     */
    fun prepareForRemoteTransfer() {
        clearPausedSeekState()
        pausedAtMs = -1L
        pausedTrack = null
        resumeWatchdogJob?.cancel()
        resumeGeneration.incrementAndGet()
        pendingSkipTargetUri = null
        pendingSkipUntilMs = 0L
        lastSetQueueSignature = ""
        app?.let(::clearSkipFlag)
        sendCommand("pause")
        SoloistAudio.fadeOutAndSilence()
        resetClockAnchor()
        _state.update { it.copy(active = false, status = "paused") }
        diag("prepareForRemoteTransfer silenced phone output before remote handoff")
    }

    private val skipFlagSeq = java.util.concurrent.atomic.AtomicInteger(0)

    internal fun crossfadeConfigLine(seconds: Int, autoMixOn: Boolean): Pair<Int, String> {
        val effectiveSec = if (autoMixOn) {
            com.music.spotui.data.preferences.TransitionPref.SPOTIFY_FADE_SECONDS
        } else {
            seconds.coerceIn(0, 12)
        }
        val dissolveMs = (effectiveSec * 1000).coerceIn(0, 12_000)
        val aheadMs = if (dissolveMs > 0) dissolveMs.coerceAtLeast(1_500) else 1_500
        return dissolveMs to "$aheadMs $dissolveMs\n"
    }

    fun syncCrossfadeConfig(
        seconds: Int = com.music.spotui.data.preferences.CrossfadePref.seconds,
        autoMixOn: Boolean = com.music.spotui.automix.AutoMix.on,
        context: Context? = app,
    ) {
        val ctx = context ?: return
        val (_, line) = crossfadeConfigLine(seconds, autoMixOn)
        val writeBlock = {
            runCatching {
                val home = SoloistRuntime.home(ctx).apply { mkdirs() }
                File(home, "xfade").writeText(line)
            }
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) { writeBlock() }
        } else {
            writeBlock()
        }
    }

    private fun armSkipFlag(ctx: Context, forceInstant: Boolean = false) {
        val seq = skipFlagSeq.incrementAndGet()
        val albumInOrder = com.music.spotui.di.SongPlayer.isInOrderAlbumPlaying()
        val flagValue = if (forceInstant || albumInOrder) {
            1
        } else {
            val (dissolveMs, _) = crossfadeConfigLine(
                com.music.spotui.di.SongPlayer.effectiveCrossfadeSeconds(),
                com.music.spotui.automix.AutoMix.on,
            )
            // Snappy manual-skip dissolve (320 ms when crossfade is active, instant 1 ms when off).
            if (dissolveMs > 0) minOf(320, dissolveMs) else 1
        }
        val skipFile = File(ctx.cacheDir, "soloist-skip")
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { skipFile.writeText(flagValue.toString()) }
            }
        } else {
            runCatching { skipFile.writeText(flagValue.toString()) }
        }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(750L)
            if (skipFlagSeq.get() == seq) {
                runCatching { skipFile.delete() }
            }
        }
    }

    private fun clearSkipFlag(ctx: Context) {
        skipFlagSeq.incrementAndGet()
        val file = File(ctx.cacheDir, "soloist-skip")
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            scope.launch(Dispatchers.IO) { runCatching { file.delete() } }
        } else {
            runCatching { file.delete() }
        }
    }

    /** Re-enables Soloist routing when the user switches playback source back to Soloist. */
    fun resumeRoutingFromSourceSwitch() {
        bypassedForAlternateSource = false
        crashes = 0
        consecutiveFailures = 0
        healthBypassUntilMs = 0L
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
        if (!id.isNullOrBlank() && ((ownId != null && id == ownId) || id in staleDeviceIds)) return true
        val norm = name?.trim()?.replace(Regex("\\s+"), " ") ?: return false
        if (norm.isEmpty()) return false
        val launched = launchedConnectName?.trim()?.replace(Regex("\\s+"), " ")
        if (!launched.isNullOrBlank() && norm.equals(launched, ignoreCase = true)) return true
        val ctx = app ?: return false
        val ownName = SoloistNames.connectName(ctx).trim().replace(Regex("\\s+"), " ")
        return norm.equals(ownName, ignoreCase = true)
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

    private fun resetClockAnchor() = clockModel.reset()

    private fun isRepeatActiveForClock(): Boolean =
        _state.value.repeat == "track" || com.music.spotui.di.SongPlayer.isSingleTrackRepeating()

    private fun anchorFromDecoder(
        decoderPosMs: Long,
        durationMs: Long? = null,
        trackUri: String? = null,
        forceSnap: Boolean = false,
        subtractBufferLag: Boolean = true,
    ) {
        val nowWall = android.os.SystemClock.elapsedRealtime()
        val playingNow = _state.value.playing && SoloistAudio.isOutputPlaying
        clockModel.anchorFromDecoder(
            decoderPosMs = decoderPosMs,
            durationMs = durationMs,
            trackUri = trackUri ?: _state.value.confirmedTrackUri ?: _state.value.trackUri,
            forceSnap = forceSnap,
            subtractBufferLag = subtractBufferLag,
            nowWallMs = nowWall,
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = playingNow,
            autoBufferLagMs = autoBufferLagMs(),
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
            repeatActive = isRepeatActiveForClock(),
        )
    }

    /** Called by [SoloistAudio] when AudioTrack is flushed on seek or track change. */
    internal fun onAudioFlushed() {
        clockModel.onAudioFlushed(
            nowWallMs = android.os.SystemClock.elapsedRealtime(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = _state.value.playing && SoloistAudio.isOutputPlaying,
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
            repeatActive = isRepeatActiveForClock(),
        )
        requestStateSync()
    }

    /** Called by [SoloistAudio] when playback speed/pitch changes live on AudioTrack. */
    internal fun onAudioSpeedChanged() {
        clockModel.rebase(
            nowWallMs = android.os.SystemClock.elapsedRealtime(),
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = _state.value.playing && SoloistAudio.isOutputPlaying,
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
            repeatActive = isRepeatActiveForClock(),
        )
        requestStateSync()
    }

    /** Requests an immediate localhost WebSocket state snapshot from Soloist. */
    fun requestStateSync() {
        socket?.send(JSONObject().put("type", "command").put("command", "get_state").toString())
    }

    /** Requests Soloist's live internal upcoming queue snapshot over the localhost WebSocket. */
    fun requestQueueSync() {
        socket?.send(JSONObject().put("type", "command").put("command", "get_queue").put("limit", 0).toString())
    }

    private fun startStateHeartbeat() {
        stateHeartbeatJob?.cancel()
        stateHeartbeatJob = scope.launch {
            while (socket != null && process?.isAlive == true) {
                val cur = _state.value
                val repeatNow = isRepeatActiveForClock()
                val nearEndThreshold = if (repeatNow) 2_500L else 500L
                val nearEnd = cur.playing && cur.durationMs > 0L &&
                    audiblePositionMs(cur.positionMs) >= cur.durationMs - nearEndThreshold
                val intervalMs = when {
                    nearEnd && repeatNow -> 1_000L
                    else -> 30_000L
                }
                delay(intervalMs)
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
        return clockModel.audiblePositionMs(
            fallbackRawMs = fallbackRawMs,
            currentUri = _state.value.confirmedTrackUri ?: _state.value.trackUri,
            stateDurationMs = _state.value.durationMs,
            nowWallMs = android.os.SystemClock.elapsedRealtime(),
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = _state.value.playing && SoloistAudio.isOutputPlaying,
            autoBufferLagMs = autoBufferLagMs(),
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
            repeatActive = isRepeatActiveForClock(),
        )
    }

    /**
     * Syncs authoritative Spotify track duration into the Soloist clock anchor and state so a
     * stale or missing duration reported by the binary can never clamp or stick the seekbar.
     */
    fun syncKnownDuration(trackUri: String, durationMs: Long) {
        if (trackUri.isBlank() || durationMs <= 0L) return
        clockModel.syncKnownDuration(trackUri, durationMs)
        _state.update { cur ->
            val curUri = cur.confirmedTrackUri ?: cur.trackUri
            if (curUri == trackUri && (cur.durationMs <= 0L || kotlin.math.abs(cur.durationMs - durationMs) > 3_000L)) {
                cur.copy(durationMs = durationMs)
            } else {
                cur
            }
        }
    }

    /**
     * Adjusts a raw playback position into the exact audible lyrics timestamp.
     * When Soloist is active, returns the hardware-locked AudioTrack audible clock directly.
     */
    fun adjustLyricsPosition(rawMs: Long): Long = SoloistClockModel.adjustLyricsPositionMs(
        soloistActive = isHandlingPlayback,
        audibleMs = if (isHandlingPlayback) audiblePositionMs(rawMs) else 0L,
        rawMs = rawMs,
        outputLagMs = com.music.spotui.di.OutputLag.ms(),
        userOffsetMs = _lyricsOffsetMs.value,
    )

    /** Compact label for diagnostics (e.g. "0.00s"). */
    fun formatLyricsOffset(ms: Long = _lyricsOffsetMs.value): String = when (ms) {
        0L -> "0.00s"
        else -> "%+.2fs".format(java.util.Locale.US, ms / 1000.0)
    }

    private fun warmKnownDurationsFromCache(ctx: Context) {
        SoloistSongCache.init(ctx)
        for (entry in SoloistSongCache.warmEntries(64)) {
            if (entry.durationMs > 0L) {
                clockModel.syncKnownDuration(entry.trackUri, entry.durationMs)
            }
        }
    }

    /**
     * Called from [com.music.spotui.di.Graph.init] when Revera opens.
     * Automatically starts Soloist in the background whenever the user has completed setup and
     * enabled Spotify Lossless (and auto-start is on).
     */
    fun autoStartIfConfigured(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        scope.launch {
            loadLyricsOffset(ctx)
            warmKnownDurationsFromCache(ctx)
            val en = isEnabled(ctx)
            _state.update { it.copy(enabled = en, account = signedInAccount(ctx) ?: it.account) }
            if (!supported(ctx)) return@launch
            if (!en || !isAutoStart(ctx) || !canStart(ctx)) return@launch
            if (com.music.spotui.data.DataSaver.active) return@launch
            AppLog.d("soloist: auto-starting on app launch (${SoloistNames.connectName(ctx)})")
            start(ctx, warmCache = false)
        }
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

    fun start(context: Context, warmCache: Boolean = true) {
        val ctx = context.applicationContext
        app = ctx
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
        registerNetworkCallback(ctx)
        scope.launch(Dispatchers.IO) {
            loadLyricsOffset(ctx)
            if (warmCache) warmKnownDurationsFromCache(ctx)
        }
        Thread({
            launch(ctx)
        }, "soloist-proc").apply {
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
        app?.let(::unregisterNetworkCallback)
        stateHeartbeatJob?.cancel()
        stateHeartbeatJob = null
        resumeWatchdogJob?.cancel()
        resumeWatchdogJob = null
        clearPausedSeekState()
        pausedAtMs = -1L
        pausedTrack = null
        app?.let(::clearSkipFlag)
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
        launchedConnectName = null
        lastSetQueueSignature = ""
        _state.update {
            State(
                enabled = app?.let { isEnabled(it) } ?: false,
                account = app?.let { signedInAccount(it) } ?: it.account,
                bypassed = bypassedForAlternateSource,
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
        if (isRepeatActiveForClock()) {
            scope.launch {
                delay(220L)
                requestStateSync()
            }
        }
    }

    // ------------------------------------------------------------- Direct Connect playback routing

    private suspend fun ensureConnectDeviceId(forceRefresh: Boolean = false): String? {
        if (!MyspotiRuntime.isStarted) return null
        val cur = _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
        if (!forceRefresh && cur != null && (_state.value.active || verifiedConnectDeviceId == cur || cur == stdoutDeviceId)) {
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
        // When Soloist itself is already active on Connect, self-addressing avoids routing commands
        // through a potentially sleeping/disconnected WebView local device ID (Spotifast/Square pattern).
        if (_state.value.active && targetId.isNotBlank() && targetId !in staleDeviceIds) {
            return targetId
        }
        val current = MyspotiRuntime.spotify.devices.devices.value
        val candidate = current.firstOrNull { it.active && it.id != targetId }?.id
            ?: current.firstOrNull { it.local && it.id != targetId }?.id
            ?: current.firstOrNull { it.id != targetId && it.id !in staleDeviceIds }?.id
        if (!candidate.isNullOrBlank()) return candidate
        if (current.isNotEmpty() && targetId.isNotBlank()) return targetId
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
        var id = ensureConnectDeviceId(forceRefresh = false) ?: return false
        val resumeSeekTarget = if (play) pendingPausedSeekMs else null
        var ok = runCatching {
            MyspotiRuntime.spotify.devices.transfer(id, play)
            true
        }.onFailure { Log.w(TAG, "transfer to Soloist failed: ${it.message}") }.getOrDefault(false)
        if (!ok) {
            staleDeviceIds.add(id)
            val refreshedId = ensureConnectDeviceId(forceRefresh = true)
            if (refreshedId != null && refreshedId != id) {
                id = refreshedId
                ok = runCatching {
                    MyspotiRuntime.spotify.devices.transfer(id, play)
                    true
                }.onFailure { Log.w(TAG, "transfer retry to Soloist failed: ${it.message}") }.getOrDefault(false)
            }
        }
        diag("transferHere id=${id.take(10)} play=$play ok=$ok seekTarget=$resumeSeekTarget")
        if (ok) {
            app?.let { com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(it)) }
            _state.update { it.copy(active = true) }
            if (play && resumeSeekTarget != null) {
                clearPausedSeekState()
                delay(120L)
                sendCommand("seek", "position_ms" to resumeSeekTarget)
                sendCommand("play")
                requestStateSync()
            }
        }
        return ok
    }

    private fun loggingParams(): JSONObject = JSONObject()
        .put("page_instance_ids", JSONArray())
        .put("interaction_ids", JSONArray())
        .put("command_id", java.util.UUID.randomUUID().toString().replace("-", ""))

    private fun notifyWsStateChanged() {
        val pending = synchronized(wsWaiters) {
            if (wsWaiters.isEmpty()) return
            wsWaiters.toList().also { wsWaiters.clear() }
        }
        pending.forEach { it.complete(Unit) }
    }

    private suspend fun awaitWsChange(timeoutMs: Long) {
        if (timeoutMs <= 0L) return
        val waiter = CompletableDeferred<Unit>()
        synchronized(wsWaiters) { wsWaiters.add(waiter) }
        try {
            withTimeoutOrNull(timeoutMs) { waiter.await() }
        } finally {
            synchronized(wsWaiters) { wsWaiters.remove(waiter) }
        }
    }

    private suspend fun awaitWsTrackConfirmation(
        expectedTrackUri: String?,
        generation: Int,
        seqBaseline: Int,
        timeoutMs: Long = 2_200L,
    ): Boolean {
        val expectedActionSeq = actionSeq.get()
        val startWall = android.os.SystemClock.elapsedRealtime()
        val deadline = startWall + timeoutMs
        var nextSyncAt = startWall + 90L
        while (true) {
            if (playGeneration.get() != generation || actionSeq.get() != expectedActionSeq) return false
            val st = _state.value
            val confirmedUri = st.confirmedTrackUri
            val seqMoved = wsEventSeq.get() > seqBaseline
            val uriMatches = expectedTrackUri == null || confirmedUri == expectedTrackUri
            val freshConfirm = st.confirmedAtMs >= startWall - 150L
            val activePlaying = st.playing || SoloistAudio.isOutputPlaying || (seqMoved && st.status == "playing")
            // Also accept a fresh track_changed for the exact expected URI while FLAC buffers so
            // we never double-dispatch a second play command mid-load.
            val freshTrackAccepted = expectedTrackUri != null &&
                confirmedUri == expectedTrackUri &&
                seqMoved &&
                st.confirmedAtMs >= startWall &&
                st.status != "paused"
            if (uriMatches && confirmedUri != null && freshConfirm && (activePlaying || freshTrackAccepted)) {
                diag("confirm_ok track=${confirmedUri.takeLast(14)} status=${st.status} elapsedMs=${android.os.SystemClock.elapsedRealtime() - startWall}")
                return true
            }
            val now = android.os.SystemClock.elapsedRealtime()
            val remaining = deadline - now
            if (remaining <= 0L) break
            if (now >= nextSyncAt) {
                requestStateSync()
                nextSyncAt = now + 320L
            }
            val waitSlice = minOf(remaining, (nextSyncAt - now).coerceAtLeast(25L))
            awaitWsChange(waitSlice)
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
     * 3. Real WebSocket transition confirmation: if Connect `200` is ignored by Soloist,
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
        isAutomaticTransition: Boolean = false,
    ): Boolean {
        val playStartWallMs = android.os.SystemClock.elapsedRealtime()
        val ctx = app ?: return false
        val generation = playGeneration.incrementAndGet()
        actionSeq.incrementAndGet()
        resumeGeneration.incrementAndGet()
        resumeWatchdogJob?.cancel()
        clearPausedSeekState()
        pausedAtMs = -1L
        pausedTrack = null
        lastSetQueueSignature = ""
        val targetAlbumInOrder = contextUri?.startsWith("spotify:album:") == true &&
            shuffle != true &&
            !com.music.spotui.di.SongPlayer.isShuffleOn()
        val keepCrossfade = isAutomaticTransition &&
            !targetAlbumInOrder &&
            com.music.spotui.di.SongPlayer.effectiveCrossfadeSeconds() > 0
        SoloistAudio.prepareForTrackStart(flushStaleBuffer = !keepCrossfade)
        val seekMs = (positionMs ?: 0L).coerceAtLeast(0L)
        val cleanedTrack = trackUri?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }

        diag("play_req ctx=$contextUri track=$cleanedTrack idx=$index posMs=$seekMs orderSize=${order?.size ?: 0} shuffle=$shuffle auto=$isAutomaticTransition active=${_state.value.active} ws=${socket != null}")

        if (cleanedTrack != null) {
            lastManualPlayUri = cleanedTrack
            lastManualPlayAtMs = playStartWallMs
            pendingSkipTargetUri = cleanedTrack
            pendingSkipUntilMs = lastManualPlayAtMs + 2_200L
        }
        syncCrossfadeConfig(
            seconds = if (targetAlbumInOrder) 0 else com.music.spotui.data.preferences.CrossfadePref.seconds,
            autoMixOn = com.music.spotui.automix.AutoMix.on && !targetAlbumInOrder,
            context = ctx,
        )
        armSkipFlag(ctx, forceInstant = !keepCrossfade)
        resetClockAnchor()
        lastPlayUsedSingleTrackFallback = false

        val devStartMs = android.os.SystemClock.elapsedRealtime()
        var soloistId = ensureConnectDeviceId(forceRefresh = false)
        val ensureDeviceMs = android.os.SystemClock.elapsedRealtime() - devStartMs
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

        // Fast same-context jump: if Soloist already has this exact context loaded and the tapped
        // track is already in its upcoming queue, Connect skip_next jumps directly without reloading
        // the entire context from Spotify's servers.
        if (_state.value.active &&
            cleanedTrack != null &&
            !resolvedCtxUri.isNullOrBlank() &&
            _state.value.contextUri == resolvedCtxUri &&
            seekMs == 0L &&
            _state.value.nextUris.any { it.substringBefore('|').trim() == cleanedTrack }
        ) {
            if (skipToTrack(cleanedTrack)) {
                diag("play_timing path=fast_skip ensureMs=$ensureDeviceMs totalMs=${android.os.SystemClock.elapsedRealtime() - playStartWallMs}")
                return true
            }
        }

        // Fast direct localhost WebSocket execution when Soloist is already active and Revera owns
        // explicit queue order (or standalone track), bypassing cloud Connect round-trip latency/drops.
        // Native albums with order == null continue using Connect context play so album gapless preload stays intact.
        val preferDirectWs = socket != null &&
            cleanedTrack != null &&
            _state.value.active &&
            !isNativeContext
        if (preferDirectWs && cleanedTrack != null) {
            val wsSeqBefore = wsEventSeq.get()
            if (_state.value.shuffle) {
                sendCommand("set_shuffle", "enabled" to false)
                _state.update { it.copy(shuffle = false) }
            }
            diag("cmd_built mode=ws_direct trackUri=$cleanedTrack ctxUri=$resolvedCtxUri windowSize=${windowOrder?.size ?: 1} active=$_activeOrTrue")
            val wsStartMs = android.os.SystemClock.elapsedRealtime()
            val wsSent = sendCommand("play", "uri" to cleanedTrack)
            diag("cmd_result attempt=ws_primary wsSent=$wsSent")
            if (wsSent && awaitWsTrackConfirmation(cleanedTrack, generation, wsSeqBefore, timeoutMs = 1_400L)) {
                val nowWall = android.os.SystemClock.elapsedRealtime()
                diag("play_timing path=ws_direct ensureMs=$ensureDeviceMs wsMs=${nowWall - wsStartMs} totalMs=${nowWall - playStartWallMs}")
                lastPlayUsedSingleTrackFallback = true
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                _state.update { it.copy(contextUri = resolvedCtxUri ?: cleanedTrack, nextUris = emptyList()) }
                if (seekMs > 0L) seek(seekMs)
                // Always synchronize upcoming queue (even empty) so leftover next_tracks from a prior context are cleared.
                scope.launch { queueAfter(cleanedTrack, remainingQueueUris, generation) }
                return true
            }
            diag("retry_ws primary unconfirmed; falling back to Connect")
        }

        fun buildTrackContextJson(track: String): JSONObject = JSONObject()
            .put("uri", track)
            .put("url", if (remainingQueueUris.isEmpty()) "context://$track?spotify-apply-lenses=autoplay" else "context://$track")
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
            val useNativeUrl = isNativeContext &&
                !resolvedCtxUri.isNullOrBlank() &&
                !resolvedCtxUri.endsWith(":collection") &&
                !com.music.spotui.di.AppShuffle.isActiveFor(resolvedCtxUri) &&
                com.music.spotui.di.SongPlayer.engineQueue.value.queued.isEmpty()
            if (windowOrder != null && !useNativeUrl) {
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
                    // Never send a potentially mismatched track_index (e.g. 0 from a sliced window)
                    // alongside track_uri on a native context; Connect resolves track_uri directly.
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
        val delays = longArrayOf(0L, 100L, 250L)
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
            val postStartMs = android.os.SystemClock.elapsedRealtime()
            val result = runCatching {
                MyspotiRuntime.spotify.http.send("POST", url, body)
            }
            val postMs = android.os.SystemClock.elapsedRealtime() - postStartMs
            val (code, text) = result.getOrNull() ?: (-1 to (result.exceptionOrNull()?.message ?: "error"))
            diag("cmd_result attempt=${attempt + 1} http=$code postMs=$postMs body=${text.take(140)}")

            if (code in 200..299) {
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                val wasWsShuffle = _state.value.shuffle
                _state.update { it.copy(active = true, shuffle = commandShuffle) }
                if (!commandShuffle && (wasWsShuffle || shuffle == false)) {
                    sendCommand("set_shuffle", "enabled" to false)
                } else if (shuffle != null && shuffle != commandShuffle) {
                    setShuffle(shuffle)
                }
                Log.i(TAG, "Connect play accepted ($code): ${cleanedTrack ?: resolvedCtxUri} (fallback=$usingTrackFallback)")

                val confirmStartMs = android.os.SystemClock.elapsedRealtime()
                if (awaitWsTrackConfirmation(cleanedTrack, generation, seqBefore, timeoutMs = 1_200L)) {
                    val nowWall = android.os.SystemClock.elapsedRealtime()
                    diag("play_timing path=$modeLabel ensureMs=$ensureDeviceMs postMs=$postMs confirmMs=${nowWall - confirmStartMs} totalMs=${nowWall - playStartWallMs}")
                    lastPlayUsedSingleTrackFallback = usingTrackFallback
                    if (usingTrackFallback && cleanedTrack != null) {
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
                        lastPlayUsedSingleTrackFallback = true
                        _state.update { it.copy(contextUri = resolvedCtxUri ?: cleanedTrack, nextUris = emptyList()) }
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
                lastPlayUsedSingleTrackFallback = true
                com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
                _state.update { it.copy(active = true, contextUri = resolvedCtxUri ?: cleanedTrack, nextUris = emptyList()) }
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

    /** True when the last [play] succeeded via single-track fallback instead of loading a native Connect context. */
    @Volatile var lastPlayUsedSingleTrackFallback: Boolean = false
        private set

    private val _activeOrTrue: Boolean get() = _state.value.active

    /**
     * Queues [uris] after [trackUri] via Connect `set_queue` once Soloist confirms playback of
     * [trackUri] (Square's `queueAfter`), preserving user hand-queued tracks ahead of the list,
     * then verifies via WebSocket `get_queue` that Spotify's single-track autoplay did not overwrite
     * the queue head.
     */
    private suspend fun queueAfter(trackUri: String, uris: List<String>, generation: Int): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + 5_000L
        while ((_state.value.confirmedTrackUri ?: _state.value.trackUri) != trackUri) {
            if (playGeneration.get() != generation) return false
            val rem = deadline - android.os.SystemClock.elapsedRealtime()
            if (rem <= 0L) break
            awaitWsChange(rem)
        }
        if (playGeneration.get() != generation) return false
        delay(180L)
        if (playGeneration.get() != generation) return false
        return setUpcomingQueueVerified(uris, expectedGeneration = generation)
    }

    /**
     * Pushes [upcomingUris] via Connect `set_queue` and verifies via Soloist's localhost WebSocket
     * `get_queue` that Spotify's autoplay engine did not drop or overwrite the upcoming track head.
     * If `provider="context"` was rejected/overwritten on a single-track session, retries once with
     * the immediate next 3 tracks marked `is_queued=true` so Soloist transitions gaplessly to the
     * exact intended queue instead of drifting into artist radio.
     */
    suspend fun setUpcomingQueueVerified(
        upcomingUris: List<String>,
        expectedGeneration: Int? = null,
    ): Boolean {
        if (expectedGeneration != null && playGeneration.get() != expectedGeneration) return false
        val initialPromote = if (lastPlayUsedSingleTrackFallback) 3 else 0
        val ok = setUpcomingQueue(upcomingUris, force = true, promoteHeadToQueueCount = initialPromote)
        if (expectedGeneration != null && playGeneration.get() != expectedGeneration) return ok
        val expectedFirst = com.music.spotui.di.SongPlayer.engineQueue.value.queued
            .firstOrNull { it.uri.startsWith("spotify:") }?.uri
            ?: upcomingUris.firstOrNull { it.substringBefore('|').trim().startsWith("spotify:") }?.substringBefore('|')?.trim()
            ?: return ok

        // Wait for any delayed single-track autoplay response from Spotify to settle, then verify.
        delay(if (ok) 650L else 400L)
        if (expectedGeneration != null && playGeneration.get() != expectedGeneration) return ok
        val seqBefore = wsEventSeq.get()
        requestQueueSync()
        val verifyDeadline = android.os.SystemClock.elapsedRealtime() + 450L
        while (wsEventSeq.get() == seqBefore) {
            val rem = verifyDeadline - android.os.SystemClock.elapsedRealtime()
            if (rem <= 0L) break
            awaitWsChange(rem)
        }
        if (expectedGeneration != null && playGeneration.get() != expectedGeneration) return ok

        val actualFirst = _state.value.nextUris.firstOrNull()?.substringBefore('|')?.trim()
        if (!ok || actualFirst != expectedFirst) {
            diag("queue_verify_mismatch expected=$expectedFirst actual=$actualFirst ok=$ok; re-pushing with promoted head")
            return setUpcomingQueue(upcomingUris, force = true, promoteHeadToQueueCount = 3)
        }
        return true
    }

    /**
     * Replaces upcoming context tracks on Soloist via Spotify Connect `set_queue` WITHOUT stopping
     * or restarting the currently playing track (preserves user-queued items ahead of [upcomingUris]).
     */
    suspend fun setUpcomingQueue(
        upcomingUris: List<String>,
        force: Boolean = false,
        promoteHeadToQueueCount: Int = 0,
    ): Boolean = queuePushMutex.withLock {
        var soloistId = ensureConnectDeviceId(forceRefresh = false) ?: return@withLock false
        if (!MyspotiRuntime.isStarted) return@withLock false
        val handQueued = com.music.spotui.di.SongPlayer.engineQueue.value.queued
            .mapNotNull { item -> item.uri.takeIf { it.startsWith("spotify:") }?.let { it to item.uid } }
        val contextSlice = upcomingUris.asSequence()
            .map { it.substringBefore('|').trim() }
            .filter { it.startsWith("spotify:") }
            .take(80)
            .toList()
        val sig = "$promoteHeadToQueueCount|${handQueued.joinToString(",") { it.first }}|${contextSlice.joinToString(",")}"
        val nowMs = android.os.SystemClock.elapsedRealtime()
        if (!force && sig == lastSetQueueSignature && nowMs - lastSetQueueAtMs < 2_500L) {
            return@withLock true
        }
        lastSetQueueSignature = sig
        lastSetQueueAtMs = nowMs

        val pushSeq = queuePushSeq.incrementAndGet()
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
                val promote = idx < promoteHeadToQueueCount
                put(
                    JSONObject()
                        .put("uri", uri)
                        .put("uid", "revera-q$pushSeq-$idx")
                        .put("provider", if (promote) "queue" else "context")
                        .put("metadata", if (promote) JSONObject().put("is_queued", "true") else JSONObject()),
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

        repeat(2) { attempt ->
            val fromId = resolveFromDeviceId(soloistId)
            val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$soloistId"
            val res = runCatching { MyspotiRuntime.spotify.http.send("POST", url, body) }.getOrNull() ?: return@withLock false
            diag("setUpcomingQueue queued=${handQueued.size} ctxWindow=${contextSlice.size} promote=$promoteHeadToQueueCount http=${res.first}")
            if (res.first in 200..299) {
                scope.launch {
                    delay(200L)
                    requestQueueSync()
                }
                return@withLock true
            }
            if ((res.first == 404 || res.first == 410) && attempt == 0) {
                val refreshed = ensureConnectDeviceId(forceRefresh = true)
                if (!refreshed.isNullOrBlank() && refreshed != soloistId) {
                    staleDeviceIds.add(soloistId)
                    soloistId = refreshed
                    return@repeat
                }
            }
            Log.w(TAG, "Connect set_queue failed (${res.first}): ${res.second.take(120)}")
            return@withLock false
        }
        false
    }

    /** Jumps directly to a queued or upcoming item via Spotify Connect `skip_next` on Soloist. */
    suspend fun skipToTrack(uri: String, uid: String? = null): Boolean {
        val cleaned = uri.substringBefore('|').trim().takeIf { it.isNotEmpty() } ?: return false
        actionSeq.incrementAndGet()
        val now = android.os.SystemClock.elapsedRealtime()
        lastManualPlayUri = cleaned
        lastManualPlayAtMs = now
        pendingSkipTargetUri = cleaned
        pendingSkipUntilMs = now + 2_200L
        SoloistAudio.prepareForTrackStart(flushStaleBuffer = true)
        app?.let { armSkipFlag(it, forceInstant = true) }
        resetClockAnchor()
        val soloistId = ensureConnectDeviceId(forceRefresh = false) ?: return false
        if (!MyspotiRuntime.isStarted) return false
        val fromId = resolveFromDeviceId(soloistId)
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

    private val wsCommandLock = Any()
    private val actionSeq = java.util.concurrent.atomic.AtomicLong(0L)

    private fun sendCommand(name: String, vararg fields: Pair<String, Any>): Boolean {
        val msg = JSONObject().put("type", "command").put("command", name)
        fields.forEach { (k, v) -> msg.put(k, v) }
        val sent = synchronized(wsCommandLock) { socket?.send(msg.toString()) ?: false }
        if (!sent) Log.w(TAG, "command not sent (no socket): $name")
        return sent
    }

    /** Where (and on which song) the user paused: the engine runs ahead of what is heard, and resumes from there. */
    @Volatile private var pausedAtMs = -1L
    @Volatile private var pausedTrack: String? = null

    fun resume(): Boolean {
        val gen = resumeGeneration.incrementAndGet()
        lastResumeCommandAtMs = android.os.SystemClock.elapsedRealtime()
        resumeWatchdogJob?.cancel()

        val curUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
        val at = pausedAtMs
        val targetPausedTrack = pausedTrack
        pausedAtMs = -1L
        pausedTrack = null

        val pausedSeekTarget = pendingPausedSeekMs?.takeIf {
            pendingPausedSeekUri == null || pendingPausedSeekUri == curUri
        }
        val hasWarmBuffer = SoloistAudio.hasWarmPauseBuffer()
        if (pausedSeekTarget != null) {
            // User explicitly scrubbed while paused: drop stale buffer and seek to the new spot.
            Log.d(TAG, "resume: applying paused seek to $pausedSeekTarget ms")
            SoloistAudio.discardUntilFlush()
            app?.let { armSkipFlag(it, forceInstant = true) }
            sendCommand("seek", "position_ms" to pausedSeekTarget)
        } else if (hasWarmBuffer) {
            // Both AudioTrack and pulse.c retained the exact pause sample: resume instantly with 0 ms gap!
            SoloistAudio.resumeOutputNow()
        } else if (at >= 0L && targetPausedTrack != null && targetPausedTrack == curUri) {
            // Buffer was emptied while paused: seek back cleanly to the heard timestamp.
            Log.d(TAG, "resume: cold buffer, seeking back to $at ms")
            SoloistAudio.discardUntilFlush()
            app?.let { armSkipFlag(it, forceInstant = true) }
            sendCommand("seek", "position_ms" to at)
        } else {
            SoloistAudio.resumeOutputNow()
        }

        val baselineFrames = SoloistAudio.totalWrittenFrames()
        val baselineHead = SoloistAudio.playbackHeadFrames()
        val baselinePlayedMs = SoloistAudio.playedMs()

        val sent = sendCommand("play")
        if (sent) {
            requestStateSync()
            resumeWatchdogJob = scope.launch {
                delay(260L)
                if (resumeGeneration.get() != gen || lastPauseCommandAtMs > lastResumeCommandAtMs) return@launch
                val nowUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
                if (curUri != null && nowUri != null && nowUri != curUri) {
                    clearPausedSeekState()
                    return@launch
                }
                fun audioMoved(): Boolean {
                    val curFrames = SoloistAudio.totalWrittenFrames()
                    val curHead = SoloistAudio.playbackHeadFrames()
                    return curFrames > baselineFrames ||
                        curHead > baselineHead ||
                        SoloistAudio.playedMs() > baselinePlayedMs ||
                        (SoloistAudio.isOutputPlaying && curFrames > 0L)
                }
                if (_state.value.playing && audioMoved()) {
                    clearPausedSeekState()
                    return@launch
                }
                // Soloist froze after a pause -> seek -> resume: kick playback with play + seek + play.
                if (pausedSeekTarget != null) {
                    diag("resume_watchdog_kick_seek target=$pausedSeekTarget status=${_state.value.status}")
                    app?.let { armSkipFlag(it, forceInstant = true) }
                    sendCommand("play")
                    delay(35L)
                    if (resumeGeneration.get() != gen || lastPauseCommandAtMs > lastResumeCommandAtMs) return@launch
                    sendCommand("seek", "position_ms" to pausedSeekTarget)
                    sendCommand("play")
                    requestStateSync()
                } else {
                    diag("resume_watchdog_kick_play status=${_state.value.status}")
                    SoloistAudio.resumeOutputNow()
                    sendCommand("play")
                    requestStateSync()
                }

                delay(450L)
                if (resumeGeneration.get() != gen || lastPauseCommandAtMs > lastResumeCommandAtMs) return@launch
                if (_state.value.playing && audioMoved()) {
                    recordConfirmedAudio()
                    clearPausedSeekState()
                    return@launch
                }
                val devId = _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
                if (devId != null && MyspotiRuntime.isStarted) {
                    diag("resume_watchdog_connect_fallback id=${devId.take(10)} seekTarget=$pausedSeekTarget")
                    runCatching { MyspotiRuntime.spotify.devices.transfer(devId, true) }
                    if (pausedSeekTarget != null) {
                        delay(120L)
                        if (resumeGeneration.get() == gen && lastPauseCommandAtMs <= lastResumeCommandAtMs) {
                            app?.let { armSkipFlag(it, forceInstant = true) }
                            sendCommand("seek", "position_ms" to pausedSeekTarget)
                            sendCommand("play")
                        }
                    }
                    requestStateSync()
                    delay(900L)
                    if (resumeGeneration.get() != gen || lastPauseCommandAtMs > lastResumeCommandAtMs) return@launch
                    if (_state.value.playing && audioMoved()) {
                        recordConfirmedAudio()
                        clearPausedSeekState()
                        return@launch
                    }
                }
                clearPausedSeekState()
                tripHealthFallback(
                    reason = "resume_stalled",
                    explicitTrackUri = curUri,
                    explicitPositionMs = pausedSeekTarget ?: audiblePositionMs(_state.value.positionMs),
                )
            }
        }
        return sent
    }
    fun pause(): Boolean {
        lastPauseCommandAtMs = android.os.SystemClock.elapsedRealtime()
        resumeGeneration.incrementAndGet()
        resumeWatchdogJob?.cancel()
        pendingSkipTargetUri = null
        pendingSkipUntilMs = 0L
        app?.let(::clearSkipFlag)
        pausedAtMs = clockModel.onPauseCaptured(
            fallbackDecoderPosMs = _state.value.positionMs,
            aheadMs = SoloistAudio.aheadMs,
            nowWallMs = android.os.SystemClock.elapsedRealtime(),
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
            playingNow = _state.value.playing && SoloistAudio.isOutputPlaying,
            speed = com.music.spotui.data.preferences.EqualizerPref.speed,
        )
        pausedTrack = _state.value.confirmedTrackUri ?: _state.value.trackUri
        Log.d(TAG, "pause at heard position $pausedAtMs ms")
        SoloistAudio.pauseOutputNow()
        val sent = sendCommand("pause")
        app?.let(::maybeRunDeferredQualityRestart)
        return sent
    }
    fun next(expectedTargetUri: String? = null): Boolean {
        actionSeq.incrementAndGet()
        pausedAtMs = -1L
        pausedTrack = null
        resumeGeneration.incrementAndGet()
        resumeWatchdogJob?.cancel()
        val cleanedTarget = expectedTargetUri?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }
        pendingSkipTargetUri = cleanedTarget
        pendingSkipUntilMs = if (cleanedTarget != null) android.os.SystemClock.elapsedRealtime() + 2_200L else 0L
        clearPausedSeekState()
        SoloistAudio.prepareForTrackStart(flushStaleBuffer = true)
        app?.let { armSkipFlag(it, forceInstant = true) }
        resetClockAnchor()
        val sent = sendCommand("skip_next")
        return sent
    }
    fun previous(forcePreviousTrack: Boolean = false, expectedTargetUri: String? = null): Boolean {
        actionSeq.incrementAndGet()
        pausedAtMs = -1L
        pausedTrack = null
        resumeGeneration.incrementAndGet()
        resumeWatchdogJob?.cancel()
        val cleanedTarget = expectedTargetUri?.substringBefore('|')?.trim()?.takeIf { it.isNotEmpty() }
        pendingSkipTargetUri = cleanedTarget
        pendingSkipUntilMs = if (cleanedTarget != null) android.os.SystemClock.elapsedRealtime() + 2_200L else 0L
        clearPausedSeekState()
        val trackBefore = _state.value.confirmedTrackUri ?: _state.value.trackUri
        val decoderPosBefore = _state.value.positionMs
        val genBefore = playGeneration.get()
        SoloistAudio.prepareForTrackStart(flushStaleBuffer = true)
        app?.let { armSkipFlag(it, forceInstant = true) }
        resetClockAnchor()
        val sent = sendCommand("skip_prev")
        if (sent) {
            scope.launch {
                delay(180L)
                requestStateSync()
                // Because pulse.c buffers ~1.5 s ahead of audible sound, a Previous tap at <=3 s
                // audible can find Soloist's decoder >3 s and only restart the current track.
                // If forcePreviousTrack was requested and Soloist stayed on the same track near 0 s,
                // send a second skip_prev so Previous reliably steps back.
                if (forcePreviousTrack && trackBefore != null && decoderPosBefore >= 2_500L && playGeneration.get() == genBefore) {
                    delay(140L)
                    val nowState = _state.value
                    val curUri = nowState.confirmedTrackUri ?: nowState.trackUri
                    if (SoloistEventParser.shouldDoubleStepPrevious(
                            forcePreviousTrack = forcePreviousTrack,
                            trackBefore = trackBefore,
                            decoderPosBeforeMs = decoderPosBefore,
                            currentTrackUri = curUri,
                            currentDecoderPosMs = nowState.positionMs,
                            playGenBefore = genBefore,
                            currentPlayGen = playGeneration.get(),
                        )
                    ) {
                        app?.let { armSkipFlag(it, forceInstant = true) }
                        resetClockAnchor()
                        sendCommand("skip_prev")
                        delay(140L)
                        requestStateSync()
                    }
                }
            }
        }
        return sent
    }
    fun seek(positionMs: Long): Boolean {
        pausedAtMs = -1L
        pausedTrack = null
        val target = positionMs.coerceAtLeast(0L)
        val nowWall = android.os.SystemClock.elapsedRealtime()
        val curUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
        // Prevent pulse.c from crossfading/dissolving the old seek position into the new one.
        app?.let { armSkipFlag(it, forceInstant = true) }
        if (!_state.value.playing || !SoloistAudio.isOutputPlaying) {
            pendingPausedSeekMs = target
            pendingPausedSeekUri = curUri
        } else {
            clearPausedSeekState()
            SoloistAudio.discardUntilSeekFlush()
        }
        clockModel.onSeek(
            targetMs = target,
            trackUri = curUri,
            stateDurationMs = _state.value.durationMs,
            nowWallMs = nowWall,
            headFrames = SoloistAudio.playbackHeadFrames(),
            sampleRateHz = SoloistAudio.sampleRateHz,
        )
        val sent = sendCommand("seek", "position_ms" to target)
        if (sent) {
            seekSyncJob?.cancel()
            seekSyncJob = scope.launch { delay(180L); requestStateSync() }
        }
        return sent
    }
    fun setShuffle(enabled: Boolean): Boolean {
        val sent = sendCommand("set_shuffle", "enabled" to enabled)
        _state.update { it.copy(shuffle = enabled) }
        val soloistId = _state.value.deviceId?.takeIf { it.isNotBlank() }
        if (soloistId != null && MyspotiRuntime.isStarted) {
            scope.launch {
                sendConnectShuffle(soloistId, enabled)
            }
        }
        return sent || soloistId != null
    }

    /**
     * Sets shuffle on Soloist and awaits the Connect `set_shuffling_context` HTTP request so a
     * subsequent `setUpcomingQueueVerified` never races Spotify resetting the queue.
     */
    suspend fun setShuffleSuspending(enabled: Boolean): Boolean {
        val sent = sendCommand("set_shuffle", "enabled" to enabled)
        _state.update { it.copy(shuffle = enabled) }
        val soloistId = _state.value.deviceId?.takeIf { it.isNotBlank() }
            ?: ensureConnectDeviceId(forceRefresh = false)
        if (soloistId != null && MyspotiRuntime.isStarted) {
            sendConnectShuffle(soloistId, enabled)
        }
        return sent || soloistId != null
    }

    private suspend fun sendConnectShuffle(soloistId: String, enabled: Boolean) {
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
    fun setRepeat(mode: String): Boolean {
        val (firstOk, secondOk) = when (mode) {
            "track" -> sendCommand("set_repeat_context", "enabled" to false) to sendCommand("set_repeat_track", "enabled" to true)
            "context" -> sendCommand("set_repeat_track", "enabled" to false) to sendCommand("set_repeat_context", "enabled" to true)
            else -> sendCommand("set_repeat_track", "enabled" to false) to sendCommand("set_repeat_context", "enabled" to false)
        }
        val sent = firstOk && secondOk
        val soloistId = _state.value.deviceId?.takeIf { it.isNotBlank() && it !in staleDeviceIds }
        if (sent) {
            _state.update { it.copy(repeat = mode) }
            scope.launch { delay(180L); requestStateSync() }
            if (soloistId != null && MyspotiRuntime.isStarted) {
                scope.launch {
                    val fromId = resolveFromDeviceId(soloistId)
                    val url = "https://spclient.wg.spotify.com/connect-state/v1/player/command/from/$fromId/to/$soloistId"
                    val body = JSONObject().put(
                        "command",
                        JSONObject()
                            .put("endpoint", "set_options")
                            .put("repeating_context", mode == "context")
                            .put("repeating_track", mode == "track")
                            .put("logging_params", loggingParams()),
                    ).toString()
                    runCatching { MyspotiRuntime.spotify.http.send("POST", url, body) }
                }
            }
        }
        return sent
    }

    // ------------------------------------------------------------- Process lifecycle

    private fun redact(line: String): String {
        val key = activeKeyForRedact
        return if (key.length >= 6) line.replace(key, "<redacted>") else line
    }

    private fun say(line: String) {
        val safe = redact(line)
        Log.i(TAG, safe)
        _log.update { (it + safe).takeLast(250) }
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

    internal fun computeCacheSizeMb(
        freeMb: Long,
        cacheTracksEnabled: Boolean,
        preferredMb: Int,
    ): Long {
        if (!cacheTracksEnabled) return 64L
        val targetMin = maxOf(1024L, preferredMb.toLong().coerceAtLeast(256L) * 2L).coerceAtMost(4096L)
        val desired = maxOf(freeMb / 4L, targetMin).coerceIn(1024L, 4096L)
        val safeCap = if (freeMb > 0L) (freeMb / 3L).coerceAtLeast(128L) else desired
        return minOf(desired, safeCap).coerceIn(128L, 4096L)
    }

    private fun cacheSizeMb(dir: File): Long {
        val freeMb = runCatching { StatFs(dir.path).availableBytes / (1024L * 1024L) }.getOrDefault(0L)
        val cacheTracksEnabled = runCatching { com.music.spotui.data.AppStorage.cacheTracks }.getOrDefault(true)
        val preferredMb = runCatching { com.music.spotui.data.AppStorage.mediaCacheMb }.getOrDefault(512)
        return computeCacheSizeMb(freeMb, cacheTracksEnabled, preferredMb)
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
            launchedConnectName = connectName
            clearSkipFlag(ctx)
            val albumInOrder = com.music.spotui.di.SongPlayer.isInOrderAlbumPlaying()
            val (dissolveMs, xfadeLine) = crossfadeConfigLine(
                com.music.spotui.di.SongPlayer.effectiveCrossfadeSeconds(),
                com.music.spotui.automix.AutoMix.on && !albumInOrder,
            )
            val xfadeConf = File(dir, "xfade")
            runCatching { xfadeConf.writeText(xfadeLine) }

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
            builder.environment()["SQUARE_XFADE_MS"] = dissolveMs.toString()
            builder.environment()["SQUARE_XFADE_MAX_MS"] = "12000"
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
                val wasActiveOrPlaying = _state.value.active || _state.value.playing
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
                        if (SoloistHealthPolicy.shouldTripOnCrashExhaustion(crashes, wasActiveOrPlaying)) {
                            tripHealthFallback("crashes_$crashes")
                        }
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
        warmKnownDurationsFromCache(ctx)
        onLoggedInCallback?.invoke()
        val prefsUpdated = SoloistRuntime.writeQuality(SoloistRuntime.home(ctx), quality(ctx), isNormalise(ctx))
        if (!bypassedForAlternateSource && isEnabled(ctx)) {
            com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
        }
        if (prefsUpdated && !qualityAppliedRestart && isEnabled(ctx)) {
            if (!_state.value.playing && playGeneration.get() == 0) {
                pendingQualityRestart = false
                say("applied quality=${quality(ctx)} to account prefs; restarting once to enable FLAC")
                scope.launch {
                    delay(1_500L)
                    if (!stopping && isEnabled(ctx) && process?.isAlive == true && !_state.value.playing && playGeneration.get() == 0) {
                        qualityAppliedRestart = true
                        restart(ctx)
                    } else if (!stopping && isEnabled(ctx) && !qualityAppliedRestart) {
                        pendingQualityRestart = true
                    }
                }
                return
            } else {
                pendingQualityRestart = true
                say("applied quality=${quality(ctx)} to account prefs; deferring restart until playback is idle")
            }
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
                    stateHeartbeatJob?.cancel()
                    scheduleSocketReconnect(ctx, port)
                }
            }
        })
    }

    private fun scheduleSocketReconnect(ctx: Context, port: Int) {
        if (stopping || process?.isAlive != true || _state.value.socketPort != port) return
        val attempt = ++wsReconnects
        if (attempt > 12) {
            if (_state.value.playing || _state.value.active) {
                tripHealthFallback("socket_disconnected")
            }
            return
        }
        val waitMs = when (attempt) {
            1 -> 350L
            2 -> 800L
            3 -> 1_500L
            4 -> 2_500L
            5 -> 4_000L
            6 -> 6_000L
            else -> 8_000L
        }
        scope.launch {
            delay(waitMs)
            if (stopping || process?.isAlive != true || socket != null) return@launch
            val diskPort = runCatching {
                File(SoloistRuntime.home(ctx), "data/ws.port")
                    .takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
            }.getOrNull()?.takeIf { it in 1..65535 }
            val targetPort = diskPort ?: port
            if (targetPort != port) {
                _state.update { it.copy(socketPort = targetPort) }
            }
            if (_state.value.socketPort == targetPort) {
                connectSocket(ctx, targetPort)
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
                val parsed = SoloistEventParser.parseStatePayload(event)
                val uri = parsed.item.uri
                val title = parsed.item.title
                val albumName = parsed.item.albumName
                val coverUrl = parsed.item.coverUrl
                val artistsStr = parsed.item.artists
                val rawStatus = parsed.rawStatus ?: _state.value.status
                val status = if (bypassedForAlternateSource) "paused" else rawStatus
                val active = !bypassedForAlternateSource && (if (parsed.hasIsActive) parsed.isActive else _state.value.active)
                val ctxUri = parsed.contextUri
                val parsedNext = parsed.nextUris
                val posMs = parsed.positionMs
                val durMs = parsed.item.durationMs ?: clockModel.knownDuration(uri)
                val nowWall = android.os.SystemClock.elapsedRealtime()
                val recentPlayOrResume = (nowWall - lastManualPlayAtMs) < 1_200L ||
                    (nowWall - lastResumeCommandAtMs) < 1_200L
                if (bypassedForAlternateSource && rawStatus == "playing") {
                    pause()
                    SoloistAudio.stopAndSilence()
                } else if (!bypassedForAlternateSource && rawStatus == "paused" && !recentPlayOrResume) {
                    SoloistAudio.pauseFromEngine()
                }
                if (!_state.value.loggedIn) {
                    onSignedIn(ctx, signedInAccount(ctx) ?: "Spotify")
                }
                val expectedTarget = pendingSkipTargetUri
                val staleTrackInState = uri != null &&
                    !SoloistEventParser.shouldAcceptTrackChanged(uri, expectedTarget, pendingSkipUntilMs, nowWall)
                if (staleTrackInState) {
                    diag("ws_state_ignored_stale actual=$uri expected=$expectedTarget")
                    _state.update {
                        it.copy(
                            loggedIn = true,
                            active = active,
                            bypassed = bypassedForAlternateSource,
                            shuffle = parsed.shuffle ?: it.shuffle,
                            repeat = parsed.repeat ?: it.repeat,
                        )
                    }
                    notifyWsStateChanged()
                    return
                }
                if (uri != null && uri == expectedTarget) {
                    pendingSkipTargetUri = null
                    pendingSkipUntilMs = 0L
                }
                val prevTrackUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
                val trackSwitched = uri != null && uri != prevTrackUri
                if (!uri.isNullOrBlank() && durMs != null && durMs > 0L) {
                    clockModel.syncKnownDuration(uri, durMs)
                }
                _state.update {
                    val changedTrack = uri != null && uri != it.trackUri
                    it.copy(
                        loggedIn = true,
                        status = status,
                        active = active,
                        bypassed = bypassedForAlternateSource,
                        trackUri = uri ?: it.trackUri,
                        confirmedTrackUri = uri ?: it.confirmedTrackUri,
                        confirmedAtMs = if (uri != null) nowWall else it.confirmedAtMs,
                        title = title ?: if (changedTrack) null else it.title,
                        artists = artistsStr ?: if (changedTrack) null else it.artists,
                        album = albumName ?: if (changedTrack) null else it.album,
                        coverUrl = coverUrl ?: if (changedTrack) null else it.coverUrl,
                        durationMs = durMs ?: if (changedTrack) 0L else it.durationMs,
                        positionMs = posMs ?: if (changedTrack) 0L else it.positionMs,
                        contextUri = ctxUri ?: it.contextUri,
                        nextUris = parsedNext ?: it.nextUris,
                        shuffle = parsed.shuffle ?: it.shuffle,
                        repeat = parsed.repeat ?: it.repeat,
                        codec = if (changedTrack) null else it.codec,
                        bitrateBps = if (changedTrack) null else it.bitrateBps,
                    )
                }
                if (posMs != null && !bypassedForAlternateSource) {
                    anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = trackSwitched)
                }
                if (!bypassedForAlternateSource && trackSwitched && !prevTrackUri.isNullOrBlank() && !uri.isNullOrBlank()) {
                    val isManual = wasManuallyPlayedRecently(uri)
                    if (!isManual) {
                        com.music.spotui.di.SongPlayer.onSoloistTrackChanged(prevTrackUri, uri)
                    }
                }
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "track_changed" -> {
                val prevUri = _state.value.confirmedTrackUri ?: _state.value.trackUri
                val item = SoloistEventParser.parseTrackItem(event)
                val uri = item.uri
                val title = item.title
                val albumName = item.albumName
                val coverUrl = item.coverUrl
                val artistsStr = item.artists
                val posMs = SoloistEventParser.parsePositionMs(event) ?: 0L
                val durMs = item.durationMs ?: clockModel.knownDuration(uri)
                val nowWall = android.os.SystemClock.elapsedRealtime()
                val expectedTarget = pendingSkipTargetUri
                if (!SoloistEventParser.shouldAcceptTrackChanged(uri, expectedTarget, pendingSkipUntilMs, nowWall)) {
                    diag("ws_track_changed_ignored_stale actual=$uri expected=$expectedTarget")
                    notifyWsStateChanged()
                    return
                }
                if (uri != null && uri == expectedTarget) {
                    pendingSkipTargetUri = null
                    pendingSkipUntilMs = 0L
                }
                diag("ws_track_changed prev=$prevUri next=$uri manual=${uri != null && wasManuallyPlayedRecently(uri)}")
                if (uri != null && ((prevUri != null && uri != prevUri) || posMs <= 2_500L)) {
                    clearPausedSeekState()
                    pausedAtMs = -1L
                    pausedTrack = null
                }
                if (!uri.isNullOrBlank() && durMs != null && durMs > 0L) {
                    clockModel.syncKnownDuration(uri, durMs)
                }
                _state.update {
                    val changedTrack = uri != null && uri != it.trackUri
                    it.copy(
                        trackUri = uri ?: it.trackUri,
                        confirmedTrackUri = uri ?: it.confirmedTrackUri,
                        confirmedAtMs = if (uri != null) nowWall else it.confirmedAtMs,
                        title = title ?: if (changedTrack) null else it.title,
                        artists = artistsStr ?: if (changedTrack) null else it.artists,
                        album = albumName ?: if (changedTrack) null else it.album,
                        coverUrl = coverUrl ?: if (changedTrack) null else it.coverUrl,
                        durationMs = durMs ?: if (changedTrack) 0L else it.durationMs,
                        positionMs = posMs,
                        codec = if (changedTrack) null else it.codec,
                        bitrateBps = if (changedTrack) null else it.bitrateBps,
                    )
                }
                if (!bypassedForAlternateSource) {
                    anchorFromDecoder(posMs, durationMs = durMs, trackUri = uri, forceSnap = true, subtractBufferLag = false)
                    val isManual = uri != null && wasManuallyPlayedRecently(uri)
                    if (!isManual && !prevUri.isNullOrBlank() && !uri.isNullOrBlank() && prevUri != uri) {
                        com.music.spotui.di.SongPlayer.onSoloistTrackChanged(prevUri, uri)
                    }
                }
            }
            "playback_changed" -> {
                val rawStatus = event.optString("status", _state.value.status)
                val status = if (bypassedForAlternateSource) "paused" else rawStatus
                val posMs = SoloistEventParser.parsePositionMs(event)
                val nowWall = android.os.SystemClock.elapsedRealtime()
                val recentPlayOrResume = (nowWall - lastManualPlayAtMs) < 1_200L ||
                    (nowWall - lastResumeCommandAtMs) < 1_200L
                if (bypassedForAlternateSource && rawStatus == "playing") {
                    pause()
                    SoloistAudio.stopAndSilence()
                } else if (!bypassedForAlternateSource && (rawStatus == "paused" || rawStatus == "stopped") && !recentPlayOrResume) {
                    SoloistAudio.pauseFromEngine()
                    maybeRunDeferredQualityRestart(ctx)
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
                    } else if (rawStatus == "playing") {
                        requestStateSync()
                    }
                }
            }
            "position_sync" -> {
                val posMs = SoloistEventParser.parsePositionMs(event)
                if (posMs != null && !bypassedForAlternateSource) {
                    _state.update { it.copy(positionMs = posMs) }
                    anchorFromDecoder(posMs, forceSnap = false)
                }
            }
            "position_changed", "seeked" -> {
                val posMs = SoloistEventParser.parsePositionMs(event)
                if (posMs != null && !bypassedForAlternateSource) {
                    _state.update { it.copy(positionMs = posMs) }
                    anchorFromDecoder(posMs, forceSnap = true, subtractBufferLag = false)
                }
            }
            "context_changed" -> {
                val ctxUri = SoloistEventParser.parseContextUri(event)
                if (ctxUri != null) {
                    _state.update { it.copy(contextUri = ctxUri) }
                }
            }
            "queue_changed" -> {
                val parsedNext = SoloistEventParser.parseNextUris(event)
                if (parsedNext != null) {
                    _state.update { it.copy(nextUris = parsedNext) }
                } else {
                    socket?.send(JSONObject().put("type", "command").put("command", "get_queue").put("limit", 0).toString())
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
        notifyWsStateChanged()
    }
}
