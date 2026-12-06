package com.music.spotui.soloist

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Stage 1 of the Soloist port from Square (GPL-3.0, github.com/Lelonio/Square): start Spotify's
 * Soloist under the shipped glibc, read what it says, and drain its audio FIFO. Nothing is
 * played yet; the WebSocket and the audio output come next. The user's own Soloist key and
 * Soloist's own download are used: nothing of Spotify's is shipped.
 */
object SoloistEngine {
    private const val TAG = "ReveraSoloist"

    data class State(
        val running: Boolean = false,
        val account: String? = null,
        val socketPort: Int? = null,
        val expiresInDays: Int? = null,
        val error: String? = null,
        val log: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var process: Process? = null
    @Volatile private var app: Context? = null

    private val colour = Regex("\u001B\\[[0-9;]*m")
    private val zeroconfLine = Regex("""ZeroConf service on port (\d+) path (\S+)""")
    private val expiresLine = Regex("""client expires in (-?\d+) days""")
    private val accountLine = Regex("""logged in as (\S+)""")
    private val socketLine = Regex("""websocket server listening on 127\.0\.0\.1:(\d+)""")

    /** Soloist is built for arm64 only. */
    fun supported(): Boolean = android.os.Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")

    /** Called after the key is saved or a download finished: nothing to restart yet. */
    fun retry(context: Context) = Unit
    fun refresh(context: Context) = Unit

    fun start(context: Context) {
        val ctx = context.applicationContext
        if (!supported() || process != null) return
        app = ctx
        Thread({ launch(ctx) }, "soloist").start()
    }

    fun stop() {
        process?.destroy()
        process = null
        app?.let { ZeroConf.withdraw(it) }
        _state.value = State()
    }

    private fun say(line: String) {
        Log.i(TAG, line)
        _state.update { it.copy(log = (it.log + line).takeLast(200)) }
    }

    private fun launch(app: Context) {
        val dir = SoloistRuntime.install(app)
        if (!SoloistRuntime.binary(app).exists()) {
            _state.update { it.copy(error = "Soloist is not downloaded yet") }
            return
        }
        val key = SoloistRuntime.key(app)
        if (key.isEmpty()) {
            _state.update { it.copy(error = "No Soloist key") }
            return
        }
        SoloistRuntime.writeResolver(app, dir)
        val fifo = File(app.cacheDir, "soloist-pcm")
        drain(fifo)
        val builder = ProcessBuilder(
            SoloistRuntime.command(app, dir) + listOf(
                "-n", SoloistNames.connectName(app),
                "-D", File(dir, "data").path,
                "-C", File(dir, "cache").path,
                "-z", "512",
                "-i", "100",
                "-w", "127.0.0.1:0",
                "-v",
                "-k", key,
            ),
        ).directory(dir).redirectErrorStream(true)
        SoloistRuntime.environment(app, dir, builder.environment())
        builder.environment()["SQUARE_PCM_FIFO"] = fifo.path
        val started = try {
            builder.start()
        } catch (e: Exception) {
            _state.update { it.copy(error = "Could not start: ${e.message}") }
            Log.w(TAG, "start failed", e)
            return
        }
        process = started
        _state.update { it.copy(running = true, error = null, log = emptyList()) }
        say("started")
        runCatching {
            started.inputStream.bufferedReader().forEachLine { raw ->
                val line = raw.replace(colour, "")
                say(line)
                socketLine.find(line)?.let { m -> _state.update { it.copy(socketPort = m.groupValues[1].toInt()) } }
                zeroconfLine.find(line)?.let { ZeroConf.announce(app, it.groupValues[1].toInt(), it.groupValues[2]) }
                expiresLine.find(line)?.let { m -> _state.update { it.copy(expiresInDays = m.groupValues[1].toInt()) } }
                accountLine.find(line)?.let { m -> _state.update { it.copy(account = m.groupValues[1]) } }
            }
        }
        val code = runCatching { started.waitFor() }.getOrNull()
        say("exited $code")
        ZeroConf.withdraw(app)
        if (process === started) {
            process = null
            _state.update { it.copy(running = false, error = if (code != 0) "Soloist exited with $code" else null) }
        }
    }

    /** Stage 1 plays nothing: the PCM Soloist writes is read and dropped so it never blocks. */
    private fun drain(fifo: File) {
        runCatching { fifo.delete() }
        runCatching { android.system.Os.mkfifo(fifo.path, "600".toInt(8)) }
            .onFailure { Log.w(TAG, "mkfifo: $it") }
        Thread({
            val buf = ByteArray(1 shl 16)
            runCatching { FileInputStream(fifo).use { while (it.read(buf) >= 0) Unit } }
        }, "soloist-drain").apply { isDaemon = true }.start()
    }
}
