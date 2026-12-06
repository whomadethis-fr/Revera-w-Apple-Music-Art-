// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.Context
import android.os.StatFs
import android.util.Log
import app.myspoti.host.android.AppLog
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
import org.json.JSONObject

/**
 * Full Spotify Lossless engine via Soloist (adapted from Square, GPL-3.0).
 *
 * Runs Spotify's downloaded ARM64 `soloist` binary under the bundled glibc runtime, advertises the
 * device as `<DeviceName> (Revera)` (e.g. `Pixel 10 Pro (Revera)`) via ZeroConf, streams decoded
 * FLAC/PCM audio directly inside Revera via [SoloistAudio] (`AudioTrack`), and bridges live state
 * and low-latency playback commands over Soloist's local WebSocket (`ws://127.0.0.1:<port>`).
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

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var app: Context? = null
    @Volatile private var process: Process? = null
    @Volatile private var socket: WebSocket? = null
    @Volatile private var stopping = false
    @Volatile private var crashes = 0
    @Volatile private var retryPending = false
    @Volatile private var offlineRestartAt = 0L

    private val colour = Regex("\u001B\\[[0-9;]*m")
    private val zeroconfLine = Regex("""ZeroConf service on port (\d+) path (\S+)""")
    private val expiresLine = Regex("""client expires in (-?\d+) days""")
    private val accountLine = Regex("""logged in as (\S+)""")
    private val deviceLine = Regex("""device_id=([0-9a-f-]{8,})""")
    private val socketLine = Regex("""websocket server listening on 127\.0\.0\.1:(\d+)""")
    private val codecLine = Regex("""\bcodec:\s*(\w+)""", RegexOption.IGNORE_CASE)
    private val bitrateLine = Regex("""FileStreamer file average bitrate:\s*(\d+)""")

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Master switch. Soloist is parked for now: with this false the engine never starts, never
     * routes playback, and its settings are hidden. Flip to true to bring it back.
     */
    const val FEATURE_ENABLED = false

    /** Soloist is built for 64-bit ARM devices with libsqlaunch.so packaged. */
    fun supported(context: Context? = app): Boolean =
        if (!FEATURE_ENABLED) false
        else if (context != null) SoloistRuntime.isSupported(context)
        else android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")

    fun isEnabled(context: Context): Boolean = FEATURE_ENABLED && prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        val ctx = context.applicationContext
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

    /** Current Soloist Spotify Connect device ID once started. */
    val deviceId: String? get() = _state.value.deviceId

    /** True when Soloist is running, signed in, and has a Connect device ID. */
    val isReady: Boolean
        get() {
            val s = _state.value
            return s.running && s.loggedIn && !s.deviceId.isNullOrBlank()
        }

    /** True when Soloist is enabled, ready, and should receive Spotify playback on this phone. */
    val shouldRouteSpotify: Boolean
        get() {
            val ctx = app ?: return false
            return isEnabled(ctx) && isReady
        }

    /** True when Soloist is currently the active Spotify playback device inside this app. */
    val isHandlingPlayback: Boolean
        get() {
            val s = _state.value
            return isReady && (s.active || s.playing || SoloistAudio.isOutputPlaying)
        }

    /** Matches a Spotify Connect device id or display name belonging to this phone's Soloist. */
    fun isOwnDevice(id: String?, name: String?): Boolean {
        val ownId = _state.value.deviceId
        if (!id.isNullOrBlank() && !ownId.isNullOrBlank() && id == ownId) return true
        val ctx = app ?: return false
        val ownName = SoloistNames.connectName(ctx)
        return !name.isNullOrBlank() && name.equals(ownName, ignoreCase = true)
    }

    /** Human-readable stream quality label for the player badge & Stats for Nerds. */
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
            if (s.isLossless) add("Lossless") else add("Soloist (Exp.)")
            if (codecText != null) add(codecText)
            if (kbps != null) add("$kbps kbit/s")
            else if (rate != null) add(rate)
        }.distinct().joinToString(" · ")
    }

    /**
     * Called from [com.music.spotui.di.Graph.init] when Revera opens.
     * Automatically starts Soloist in the background whenever the user has completed setup and
     * enabled Spotify Lossless (and auto-start is on).
     */
    fun autoStartIfConfigured(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        if (!supported(ctx)) return
        if (!isEnabled(ctx) || !isAutoStart(ctx) || !canStart(ctx)) return
        if (com.music.spotui.data.DataSaver.active) return
        AppLog.d("soloist: auto-starting on app launch (${SoloistNames.connectName(ctx)})")
        start(ctx)
    }

    /** Called when key or binary changes in setup UI. */
    fun onConfigChanged(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        crashes = 0
        if (isEnabled(ctx) && canStart(ctx) && process?.isAlive != true) {
            start(ctx)
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        if (!supported(ctx)) {
            _state.update { it.copy(error = "Soloist requires a 64-bit ARM device") }
            return
        }
        if (process?.isAlive == true) return
        stopping = false
        Thread({ launch(ctx) }, "soloist-proc").apply {
            isDaemon = true
            start()
        }
    }

    fun restart(context: Context) {
        stop()
        start(context)
    }

    fun stop() {
        stopping = true
        runCatching { socket?.close(1000, "stopped") }
        socket = null
        val p = process
        process = null
        runCatching { p?.destroy() }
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
        _state.update { it.copy(active = true) }
    }

    // ------------------------------------------------------------- WebSocket commands

    private fun sendCommand(name: String, vararg fields: Pair<String, Any>): Boolean {
        val msg = JSONObject().put("type", "command").put("command", name)
        fields.forEach { (k, v) -> msg.put(k, v) }
        val sent = socket?.send(msg.toString()) ?: false
        if (!sent) Log.w(TAG, "command not sent (no socket): $name")
        return sent
    }

    fun resume(): Boolean = sendCommand("play")
    fun pause(): Boolean = sendCommand("pause")
    fun next(): Boolean = sendCommand("skip_next")
    fun previous(): Boolean = sendCommand("skip_prev")
    fun seek(positionMs: Long): Boolean = sendCommand("seek", "position_ms" to positionMs.coerceAtLeast(0L))
    fun setShuffle(enabled: Boolean): Boolean = sendCommand("set_shuffle", "enabled" to enabled)
    fun setRepeat(mode: String): Boolean = when (mode) {
        "track" -> sendCommand("set_repeat_context", "enabled" to false) && sendCommand("set_repeat_track", "enabled" to true)
        "context" -> sendCommand("set_repeat_track", "enabled" to false) && sendCommand("set_repeat_context", "enabled" to true)
        else -> sendCommand("set_repeat_track", "enabled" to false) && sendCommand("set_repeat_context", "enabled" to false)
    }

    // ------------------------------------------------------------- Process lifecycle

    private fun say(line: String) {
        Log.i(TAG, line)
        _state.update { it.copy(log = (it.log + line).takeLast(250)) }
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
        killStrays()
        val dir = SoloistRuntime.install(ctx)
        if (!SoloistRuntime.binary(ctx).exists()) {
            _state.update { it.copy(running = false, error = "Soloist binary is not downloaded yet") }
            return
        }
        val key = SoloistRuntime.key(ctx)
        if (key.isEmpty()) {
            _state.update { it.copy(running = false, error = "No Soloist key saved") }
            return
        }

        // Check in background for newer Spotify builds (builds expire ~90 days after release).
        scope.launch { runCatching { SoloistDownload.fetch(ctx, force = false) } }

        SoloistRuntime.writeResolver(ctx, dir)
        SoloistRuntime.writeQuality(dir, quality(ctx), isNormalise(ctx))

        val fifo = File(ctx.cacheDir, "soloist-pcm")
        SoloistAudio.open(ctx, fifo)

        val connectName = SoloistNames.connectName(ctx)
        val xfadeConf = File(dir, "xfade")
        runCatching { xfadeConf.writeText("1000 0\n") }

        val builder = ProcessBuilder(
            SoloistRuntime.command(ctx, dir) + listOf(
                "-n", connectName,
                "-D", File(dir, "data").path,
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
            _state.update { it.copy(running = false, error = "Could not start Soloist: ${e.message}") }
            Log.w(TAG, "start failed", e)
            return
        }

        process = started
        _state.update {
            it.copy(
                running = true,
                loggedIn = false,
                active = false,
                account = signedInAccount(ctx),
                error = null,
                log = emptyList(),
            )
        }
        say("started as \"$connectName\" (quality=${quality(ctx)})")
        AppLog.d("soloist: started as $connectName")

        runCatching {
            started.inputStream.bufferedReader().forEachLine { raw ->
                readLogLine(ctx, raw)
            }
        }

        val code = runCatching { started.waitFor() }.getOrNull()
        say("exited with code $code")
        runCatching { socket?.close(1000, "exited") }
        socket = null
        ZeroConf.withdraw(ctx)
        SoloistAudio.close()

        if (process === started) {
            process = null
            val uptimeMs = System.currentTimeMillis() - startedAt
            _state.update {
                it.copy(
                    running = false,
                    loggedIn = false,
                    active = false,
                    socketPort = null,
                    error = if (!stopping && code != 0) "Soloist exited with code $code" else null,
                )
            }
            if (!stopping && isEnabled(ctx) && canStart(ctx)) {
                crashes = if (uptimeMs > 30_000L) 1 else crashes + 1
                if (crashes <= 3) {
                    val waitMs = (crashes * 3_000L).coerceAtMost(10_000L)
                    say("restarting in ${waitMs / 1000}s (attempt $crashes)")
                    Thread({
                        runCatching { Thread.sleep(waitMs) }
                        if (!stopping && isEnabled(ctx) && process == null) start(ctx)
                    }, "soloist-restart").apply { isDaemon = true }.start()
                } else {
                    say("stopped retrying after $crashes rapid exits; checking for newer Soloist build")
                    scope.launch { runCatching { SoloistDownload.fetch(ctx, force = true) } }
                }
            }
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
            _state.update { it.copy(socketPort = port) }
            connectSocket(ctx, port)
        }
        zeroconfLine.find(line)?.let { m ->
            ZeroConf.announce(ctx, m.groupValues[1].toInt(), m.groupValues[2])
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
            recordSignedIn(ctx, user)
            // Ensure quality prefs exist right after first sign-in.
            SoloistRuntime.writeQuality(SoloistRuntime.home(ctx), quality(ctx), isNormalise(ctx))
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
                say("websocket connected on port $port")
                webSocket.send(JSONObject().put("type", "command").put("command", "get_state").toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { handleSocketEvent(ctx, JSONObject(text)) }
                    .onFailure { Log.w(TAG, "socket event parse failed: ${it.message}") }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "websocket failed: ${t.message}")
                if (socket === webSocket) socket = null
            }
        })
    }

    private fun handleSocketEvent(ctx: Context, event: JSONObject) {
        when (event.optString("type")) {
            "auth_state" -> {
                val loggedIn = event.optBoolean("logged_in")
                val active = event.optBoolean("is_active")
                val name = listOf("username", "user", "canonical_username", "display_name")
                    .firstNotNullOfOrNull { k -> event.optString(k).takeIf(String::isNotEmpty) }
                if (loggedIn) {
                    recordSignedIn(ctx, name ?: signedInAccount(ctx) ?: "Spotify")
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
                if (!_state.value.loggedIn) {
                    recordSignedIn(ctx, signedInAccount(ctx) ?: "Spotify")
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
                if (active) com.music.spotui.di.NativeAudio.leaveForRemoteDevice(SoloistNames.connectName(ctx))
            }
            "track_changed" -> {
                val uri = event.optJSONObject("item")?.optString("uri")?.takeIf(String::isNotEmpty)
                _state.update { it.copy(trackUri = uri ?: it.trackUri) }
            }
            "playback_changed" -> {
                val status = event.optString("status", _state.value.status)
                _state.update { it.copy(status = status) }
            }
            "device_changed" -> {
                val active = event.optBoolean("is_active", _state.value.active)
                _state.update { it.copy(active = active) }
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
                if (msg != null) say("Soloist error: $msg")
            }
        }
    }
}
