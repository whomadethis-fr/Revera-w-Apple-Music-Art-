// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * Plays Soloist's decoded PCM audio directly inside Revera via Android's [AudioTrack].
 *
 * `libsqpulse.so` intercepts Soloist's PulseAudio stream and writes framed `SQPC` packets to the
 * POSIX FIFO pointed to by `SQUARE_PCM_FIFO`:
 *   - 12-byte header: `"SQPC"` (4 bytes) + 1-byte tag + 3 padding bytes + LE uint32 payload length
 *   - `'H'`: format header — LE int sampleRate, LE int channels, optional LE int format (2 = float32, 1 = int16)
 *   - `'A'`: interleaved PCM payload (float32 or int16)
 *   - `'R'`: resume / uncork
 *   - `'P'`: pause / cork
 *   - `'F'`: flush (seek or track change)
 *   - `'N'`: new song audio started after dissolve
 *   - `'L'`: buffered ahead length in ms (LE int)
 */
object SoloistAudio {
    private const val TAG = "SoloistAudio"
    private const val CHANGE_CORK_MS = 1_600L
    private const val FLUSH_AFTER_PAUSE_MS = 750L

    private val gate = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var appContext: Context? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var configuredRate = 0
    @Volatile private var configuredChannels = 0
    @Volatile private var configuredEncoding = AudioFormat.ENCODING_PCM_16BIT
    @Volatile private var reader: Thread? = null
    @Volatile private var activeFifo: File? = null
    @Volatile private var closing = false

    @Volatile private var stopped = true
    @Volatile private var duckFactor = 1f
    @Volatile private var currentGain = 1f
    @Volatile private var flushedAt = 0L
    @Volatile private var relaxCallFocus = false
    @Volatile private var focusHeld = false
    @Volatile private var focusRequest: AudioFocusRequest? = null
    @Volatile private var noisyRegistered = false

    @Volatile var sampleRateHz: Int = 0
        private set
    @Volatile var channelCount: Int = 0
        private set
    @Volatile var isFloatPcm: Boolean = false
        private set
    @Volatile var aheadMs: Int = 0
        private set
    @Volatile var audioSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE
        private set
    @Volatile var isOutputPlaying: Boolean = false
        private set

    private val playedUs = AtomicLong(0L)
    private var delayedPauseFlush: Runnable? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isOutputPlaying) {
                Log.i(TAG, "audio becoming noisy: pausing Soloist")
                SoloistEngine.pause()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                setDuck(1f)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                setDuck(0.25f)
            }
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (!relaxCallFocus && isOutputPlaying) {
                    Log.i(TAG, "audio focus lost ($change): pausing Soloist")
                    SoloistEngine.pause()
                }
            }
        }
    }

    fun playedMs(): Double = playedUs.get() / 1000.0

    fun setRelaxCallFocus(relax: Boolean) {
        relaxCallFocus = relax
        if (relax) abandonAudioFocus()
    }

    /** Applies the user's synced or independent speed & pitch live onto Soloist's AudioTrack. */
    fun applyPlaybackParams() {
        val spd = com.music.spotui.data.preferences.EqualizerPref.speed.coerceIn(0.5f, 2f)
        val pit = com.music.spotui.data.preferences.EqualizerPref.pitch.coerceIn(0.5f, 2f)
        synchronized(gate) {
            val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return
            applyPlaybackParamsLocked(t, spd, pit)
        }
    }

    private fun applyPlaybackParamsLocked(t: AudioTrack, spd: Float, pit: Float) {
        runCatching {
            val params = PlaybackParams()
                .setSpeed(spd.coerceIn(0.5f, 2f))
                .setPitch(pit.coerceIn(0.5f, 2f))
            t.playbackParams = params
        }.onFailure { Log.w(TAG, "AudioTrack playbackParams ($spd/$pit) failed: $it") }
    }

    fun open(context: Context, fifo: File) {
        close()
        appContext = context.applicationContext
        closing = false
        activeFifo = fifo
        playedUs.set(0L)
        aheadMs = 0
        runCatching { fifo.delete() }
        runCatching { Os.mkfifo(fifo.path, "600".toInt(8)) }
            .onFailure { Log.w(TAG, "mkfifo failed: $it") }
        val t = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            try {
                DataInputStream(BufferedInputStream(FileInputStream(fifo), 1 shl 16)).use { input ->
                    pump(input)
                }
            } catch (_: EOFException) {
                Log.i(TAG, "Soloist closed PCM stream")
            } catch (e: Throwable) {
                if (!closing) Log.e(TAG, "PCM reader failed", e)
            } finally {
                releaseTrack()
                abandonAudioFocus()
                unregisterNoisy()
                isOutputPlaying = false
                if (reader === Thread.currentThread()) reader = null
            }
        }, "soloist-audio").apply {
            isDaemon = true
            start()
        }
        reader = t
    }

    fun close() {
        closing = true
        cancelPendingPause()
        val old = reader
        reader = null
        releaseTrack()
        abandonAudioFocus()
        unregisterNoisy()
        activeFifo?.let { runCatching { it.delete() } }
        activeFifo = null
        old?.interrupt()
        isOutputPlaying = false
        sampleRateHz = 0
        channelCount = 0
        isFloatPcm = false
        aheadMs = 0
    }

    private fun pump(input: DataInputStream) {
        val head = ByteArray(12)
        var bytes = ByteArray(1 shl 16)
        var direct = ByteBuffer.allocateDirect(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 44100
        var channels = 2
        var isFloat = false
        var audioBytes = 0L

        synchronized(gate) { stopped = true }

        while (!closing) {
            input.readFully(head)
            if (head[0] != 'S'.code.toByte() ||
                head[1] != 'Q'.code.toByte() ||
                head[2] != 'P'.code.toByte() ||
                head[3] != 'C'.code.toByte()
            ) {
                error("lost SQPC framing")
            }
            val length = ByteBuffer.wrap(head, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (length < 0 || length > 16 * 1024 * 1024) error("invalid SQPC packet length $length")

            when (head[4].toInt().toChar()) {
                'H' -> {
                    val format = ByteArray(length).also { input.readFully(it) }
                    val b = ByteBuffer.wrap(format).order(ByteOrder.LITTLE_ENDIAN)
                    if (length >= 8) {
                        rate = b.int.coerceIn(8000, 384000)
                        channels = b.int.coerceIn(1, 2)
                    }
                    isFloat = length >= 12 && b.int == 2
                    sampleRateHz = rate
                    channelCount = channels
                    isFloatPcm = isFloat
                    Log.i(TAG, "stream format: $rate Hz, $channels ch, ${if (isFloat) "32-bit float" else "16-bit PCM"}")
                }
                'A' -> {
                    if (length == 0) continue
                    if (length > bytes.size) {
                        bytes = ByteArray(length)
                        direct = ByteBuffer.allocateDirect(length).order(ByteOrder.LITTLE_ENDIAN)
                    }
                    input.readFully(bytes, 0, length)
                    val out = ensureTrack(rate, channels, isFloat) ?: continue
                    if (stopped) {
                        resumeNow()
                    }
                    val written = if (isFloat) {
                        direct.clear()
                        direct.put(bytes, 0, length)
                        direct.flip()
                        out.write(direct, length, AudioTrack.WRITE_BLOCKING)
                    } else {
                        out.write(bytes, 0, length, AudioTrack.WRITE_BLOCKING)
                    }
                    if (written > 0) {
                        audioBytes += written
                        val bytesPerSec = rate.toLong() * channels * (if (isFloat) 4L else 2L)
                        if (bytesPerSec > 0L) {
                            playedUs.addAndGet(written * 1_000_000L / bytesPerSec)
                        }
                    }
                }
                'R' -> {
                    Log.d(TAG, "resume")
                    resumeNow()
                }
                'P' -> {
                    val enginePlaying = SoloistEngine.state.value.playing
                    val changing = SystemClock.elapsedRealtime() - flushedAt < CHANGE_CORK_MS
                    // Keep the AudioTrack warm and uninterrupted across momentary track-boundary corks
                    // while Spotify/Soloist reports playback is still active; only pause/flush on true pauses.
                    if (enginePlaying && (changing || aheadMs > 0)) {
                        Log.d(TAG, "cork during track transition, keeping AudioTrack warm for gapless handoff")
                    } else {
                        Log.d(TAG, "pause")
                        pauseNow()
                    }
                }
                'F' -> {
                    Log.d(TAG, "flush")
                    aheadMs = 0
                    flushedAt = SystemClock.elapsedRealtime()
                    synchronized(gate) {
                        track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                            runCatching {
                                val wasPlaying = t.playState == AudioTrack.PLAYSTATE_PLAYING
                                if (wasPlaying) t.pause()
                                t.flush()
                                if (wasPlaying && !stopped) t.play()
                            }
                        }
                    }
                }
                'N' -> {
                    SoloistEngine.onAudioBegan()
                }
                'L' -> {
                    val told = ByteArray(length).also { input.readFully(it) }
                    if (length >= 4) {
                        aheadMs = ByteBuffer.wrap(told).order(ByteOrder.LITTLE_ENDIAN).int.coerceAtLeast(0)
                    }
                }
                else -> {
                    var rem = length
                    while (rem > 0) {
                        val skipped = input.skipBytes(rem)
                        if (skipped <= 0) break
                        rem -= skipped
                    }
                }
            }
        }
    }

    private fun ensureTrack(rate: Int, channels: Int, isFloat: Boolean): AudioTrack? = synchronized(gate) {
        val encoding = if (isFloat) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val existing = track
        if (existing != null &&
            existing.state == AudioTrack.STATE_INITIALIZED &&
            configuredRate == rate &&
            configuredChannels == channels &&
            configuredEncoding == encoding
        ) {
            return@synchronized existing
        }
        releaseTrackLocked()
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(rate, channelMask, encoding).coerceAtLeast(4096)
        val bytesPerFrame = channels * (if (isFloat) 4 else 2)
        // ~180 ms hardware buffer: smooth lossless playback without dropouts on screen off.
        val targetBuf = ((rate * bytesPerFrame) / 5).coerceAtLeast(minBuf * 2)
        val alignedBuf = (targetBuf + bytesPerFrame - 1) / bytesPerFrame * bytesPerFrame

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val fmt = AudioFormat.Builder()
            .setSampleRate(rate)
            .setChannelMask(channelMask)
            .setEncoding(encoding)
            .build()

        val built = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(alignedBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.onFailure { Log.e(TAG, "AudioTrack build failed", it) }.getOrNull() ?: return@synchronized null

        if (built.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { built.release() }
            return@synchronized null
        }

        configuredRate = rate
        configuredChannels = channels
        configuredEncoding = encoding
        audioSessionId = built.audioSessionId
        currentGain = 1f
        runCatching { built.setVolume(currentGain * duckFactor) }
        val spd = com.music.spotui.data.preferences.EqualizerPref.speed
        val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
        if (spd != 1f || pit != 1f) applyPlaybackParamsLocked(built, spd, pit)
        track = built
        if (!stopped) {
            runCatching { built.play() }
        }
        built
    }

    private fun resumeNow() {
        cancelPendingPause()
        ensureForegroundService()
        requestAudioFocus()
        registerNoisy()
        synchronized(gate) {
            stopped = false
            isOutputPlaying = true
            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                currentGain = 1f
                runCatching {
                    t.setVolume(currentGain * duckFactor)
                    val spd = com.music.spotui.data.preferences.EqualizerPref.speed
                    val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
                    if (spd != 1f || pit != 1f) applyPlaybackParamsLocked(t, spd, pit)
                    if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
                }
            }
        }
    }

    private fun pauseNow() {
        synchronized(gate) {
            stopped = true
            isOutputPlaying = false
            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                runCatching {
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        t.setVolume(0f)
                        t.pause()
                    }
                }
            }
        }
        cancelPendingPause()
        val task = Runnable {
            synchronized(gate) {
                if (stopped) {
                    track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                        runCatching { t.flush() }
                    }
                    abandonAudioFocus()
                }
            }
        }
        delayedPauseFlush = task
        mainHandler.postDelayed(task, FLUSH_AFTER_PAUSE_MS)
    }

    private fun cancelPendingPause() {
        delayedPauseFlush?.let { mainHandler.removeCallbacks(it) }
        delayedPauseFlush = null
    }

    /** Adjusts the Soloist AudioTrack output gain (0..1), used by the sleep timer fade-out. */
    fun setGain(gain: Float) {
        val wanted = gain.coerceIn(0f, 1f)
        currentGain = wanted
        synchronized(gate) {
            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                runCatching { t.setVolume(wanted * duckFactor) }
            }
        }
    }

    private fun setDuck(factor: Float) {
        val wanted = factor.coerceIn(0f, 1f)
        duckFactor = wanted
        synchronized(gate) {
            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                runCatching { t.setVolume(currentGain * wanted) }
            }
        }
    }

    private fun releaseTrack() = synchronized(gate) { releaseTrackLocked() }

    private fun releaseTrackLocked() {
        val old = track ?: return
        track = null
        configuredRate = 0
        configuredChannels = 0
        runCatching {
            if (old.playState == AudioTrack.PLAYSTATE_PLAYING) old.pause()
            old.flush()
            old.stop()
        }
        runCatching { old.release() }
    }

    private fun ensureForegroundService() {
        val ctx = appContext ?: return
        if (!app.myspoti.host.android.PlaybackService.isRunning) {
            runCatching { app.myspoti.host.android.PlaybackService.ensureStarted(ctx) }
        }
    }

    private fun requestAudioFocus() {
        if (relaxCallFocus || focusHeld) return
        val ctx = appContext ?: return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        val res = runCatching { am.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        focusHeld = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        val req = focusRequest ?: return
        focusRequest = null
        focusHeld = false
        val ctx = appContext ?: return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    private fun registerNoisy() {
        if (noisyRegistered) return
        val ctx = appContext ?: return
        runCatching {
            ctx.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            noisyRegistered = true
        }
    }

    private fun unregisterNoisy() {
        if (!noisyRegistered) return
        val ctx = appContext ?: return
        noisyRegistered = false
        runCatching { ctx.unregisterReceiver(noisyReceiver) }
    }
}
