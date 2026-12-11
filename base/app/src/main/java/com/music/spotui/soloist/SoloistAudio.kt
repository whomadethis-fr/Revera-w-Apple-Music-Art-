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
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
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
    private const val F_SETPIPE_SZ = 1031
    private const val F_GETPIPE_SZ = 1032
    /**
     * The FIFO's size. Sound the engine got ahead waits in it, and the pause byte comes behind that
     * sound: it only lands once the sound has played (1 MiB of float stereo is about 3 s).
     */
    private const val PIPE_BYTES = 128 * 1024
    private const val FLUSH_AFTER_PAUSE_MS = 750L

    private val gate = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val openGen = AtomicLong(0L)

    @Volatile private var appContext: Context? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var configuredRate = 0
    @Volatile private var configuredChannels = 0
    @Volatile private var configuredEncoding = AudioFormat.ENCODING_PCM_16BIT
    @Volatile private var downmixFloatTo16 = false
    @Volatile private var reader: Thread? = null
    @Volatile private var activeFifo: File? = null
    @Volatile private var pipeFd: java.io.FileDescriptor? = null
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
    private val writtenFrames = AtomicLong(0L)
    private val headWrapHigh = AtomicLong(0L)
    private val lastRawHead = AtomicLong(0L)
    private val hwTimestamp = AudioTimestamp()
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

    /**
     * Total PCM frames actually consumed by the Android AudioTrack hardware DAC since the last
     * flush/track creation. Automatically reflects AudioTrack PlaybackParams speed changes and
     * pauses cleanly on underrun or cork.
     */
    fun playbackHeadFrames(): Long = synchronized(gate) {
        val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return@synchronized 0L
        val raw = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        val prev = lastRawHead.get()
        if (raw < prev && (prev - raw) > 0x7FFFFFFFL) {
            headWrapHigh.addAndGet(1L shl 32)
        }
        lastRawHead.set(raw)
        headWrapHigh.get() + raw
    }

    /**
     * Live end-to-end AudioTrack hardware latency in milliseconds, measured via [AudioTimestamp]
     * with a deterministic queued-frame fallback before the first hardware timestamp locks.
     */
    fun hardwareLatencyMs(): Long = synchronized(gate) {
        val rate = configuredRate
        if (rate <= 0) return@synchronized 120L
        val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return@synchronized 120L
        val written = writtenFrames.get()
        val gotTs = runCatching { t.getTimestamp(hwTimestamp) }.getOrDefault(false)
        if (gotTs && hwTimestamp.framePosition >= 0L) {
            val queuedFrames = (written - hwTimestamp.framePosition).coerceAtLeast(0L)
            val ageMs = ((System.nanoTime() - hwTimestamp.nanoTime) / 1_000_000L).coerceIn(0L, 400L)
            val queuedMs = (queuedFrames * 1000L) / rate
            val est = (queuedMs - ageMs).coerceIn(20L, 1_500L)
            return@synchronized est
        }
        val head = playbackHeadFrames()
        val queuedFrames = (written - head).coerceAtLeast(0L)
        val queuedMs = (queuedFrames * 1000L) / rate
        (queuedMs + 75L).coerceIn(40L, 1_500L)
    }

    /**
     * Immediately silences, pauses, flushes, and abandons focus on Soloist's AudioTrack so
     * switching playback to another audio source never produces duplicate or overlapping sound.
     */
    fun stopAndSilence() {
        cancelPendingPause()
        synchronized(gate) {
            stopped = true
            isOutputPlaying = false
            aheadMs = 0
            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                runCatching {
                    t.setVolume(0f)
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.pause()
                    t.flush()
                }
            }
            writtenFrames.set(0L)
            headWrapHigh.set(0L)
            lastRawHead.set(0L)
        }
        abandonAudioFocus()
        unregisterNoisy()
    }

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
        SoloistEngine.onAudioSpeedChanged()
    }

    private fun applyPlaybackParamsLocked(t: AudioTrack, spd: Float, pit: Float) {
        runCatching {
            val params = PlaybackParams()
                .setSpeed(spd.coerceIn(0.5f, 2f))
                .setPitch(pit.coerceIn(0.5f, 2f))
            t.playbackParams = params
        }.onFailure { Log.w(TAG, "AudioTrack playbackParams ($spd/$pit) failed: $it") }
    }

    @Synchronized
    fun open(context: Context, fifo: File) {
        close()
        val gen = openGen.incrementAndGet()
        appContext = context.applicationContext
        closing = false
        activeFifo = fifo
        downmixFloatTo16 = false
        playedUs.set(0L)
        aheadMs = 0
        runCatching { fifo.delete() }
        runCatching { Os.mkfifo(fifo.path, "600".toInt(8)) }
            .onFailure { Log.w(TAG, "mkfifo failed for ${fifo.name}: $it") }
        val t = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            try {
                FileInputStream(fifo).use { stream ->
                    pipeFd = stream.fd
                    DataInputStream(BufferedInputStream(stream, 1 shl 16)).use { input ->
                        if (openGen.get() == gen && !closing) {
                            pump(input, gen)
                        }
                    }
                }
            } catch (_: EOFException) {
                Log.i(TAG, "Soloist closed PCM stream")
            } catch (e: Throwable) {
                if (openGen.get() == gen && !closing) Log.e(TAG, "PCM reader failed", e)
            } finally {
                if (openGen.get() == gen) {
                    pipeFd = null
                    releaseTrack()
                    abandonAudioFocus()
                    unregisterNoisy()
                    isOutputPlaying = false
                    if (reader === Thread.currentThread()) reader = null
                }
            }
        }, "soloist-audio-$gen").apply {
            isDaemon = true
            start()
        }
        reader = t
    }

    @Synchronized
    fun close() {
        openGen.incrementAndGet()
        closing = true
        cancelPendingPause()
        val old = reader
        reader = null
        val fifo = activeFifo
        activeFifo = null
        releaseTrack()
        abandonAudioFocus()
        unregisterNoisy()
        if (fifo != null) {
            // Unblock a reader stuck inside open(fifo, O_RDONLY) if Soloist never opened the write end.
            runCatching {
                val fd = Os.open(fifo.path, OsConstants.O_WRONLY or OsConstants.O_NONBLOCK, 0)
                Os.close(fd)
            }
            runCatching { fifo.delete() }
        }
        if (old != null && old !== Thread.currentThread()) {
            old.interrupt()
            runCatching { old.join(500) }
        }
        isOutputPlaying = false
        sampleRateHz = 0
        channelCount = 0
        isFloatPcm = false
        downmixFloatTo16 = false
        aheadMs = 0
    }

    /** Shrinks the FIFO to [PIPE_BYTES] (at the stream's start, while it holds little): a pause then waits a fraction of a second, not seconds. */
    private fun shrinkPipe() {
        val fd = pipeFd ?: return
        runCatching {
            val before = Os.fcntlInt(fd, F_GETPIPE_SZ, 0)
            if (before > PIPE_BYTES) {
                val after = Os.fcntlInt(fd, F_SETPIPE_SZ, PIPE_BYTES)
                Log.i(TAG, "pipe $before -> $after bytes")
            } else {
                Log.i(TAG, "pipe already $before bytes")
            }
        }.onFailure { Log.w(TAG, "pipe resize failed: $it") }
    }

    private fun pump(input: DataInputStream, gen: Long) {
        val head = ByteArray(12)
        var bytes = ByteArray(1 shl 16)
        var pcm16 = ByteArray(1 shl 15)
        var direct = ByteBuffer.allocateDirect(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 44100
        var channels = 2
        var isFloat = false

        synchronized(gate) { stopped = true }

        while (!closing && openGen.get() == gen) {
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
                    shrinkPipe()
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
                    val writtenBytes: Int
                    val writtenSampleBytes: Int
                    if (isFloat && !downmixFloatTo16) {
                        direct.clear()
                        direct.put(bytes, 0, length)
                        direct.flip()
                        writtenBytes = out.write(direct, length, AudioTrack.WRITE_BLOCKING)
                        writtenSampleBytes = 4
                    } else if (isFloat && downmixFloatTo16) {
                        val samples = length / 4
                        val needed = samples * 2
                        if (needed > pcm16.size) pcm16 = ByteArray(needed)
                        float32LeToInt16Le(bytes, samples, pcm16)
                        writtenBytes = out.write(pcm16, 0, needed, AudioTrack.WRITE_BLOCKING)
                        writtenSampleBytes = 2
                    } else {
                        writtenBytes = out.write(bytes, 0, length, AudioTrack.WRITE_BLOCKING)
                        writtenSampleBytes = 2
                    }
                    if (writtenBytes > 0) {
                        val bytesPerFrame = channels * writtenSampleBytes
                        if (bytesPerFrame > 0) {
                            writtenFrames.addAndGet((writtenBytes / bytesPerFrame).toLong())
                        }
                        val bytesPerSec = rate.toLong() * channels * writtenSampleBytes.toLong()
                        if (bytesPerSec > 0L) {
                            playedUs.addAndGet(writtenBytes * 1_000_000L / bytesPerSec)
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
                        writtenFrames.set(0L)
                        headWrapHigh.set(0L)
                        lastRawHead.set(0L)
                        track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                            runCatching {
                                val wasPlaying = t.playState == AudioTrack.PLAYSTATE_PLAYING
                                if (wasPlaying) t.pause()
                                t.flush()
                                if (wasPlaying && !stopped) t.play()
                            }
                        }
                    }
                    SoloistEngine.onAudioFlushed()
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

    private fun float32LeToInt16Le(src: ByteArray, sampleCount: Int, dst: ByteArray) {
        var si = 0
        var di = 0
        for (i in 0 until sampleCount) {
            val bits = (src[si].toInt() and 0xFF) or
                ((src[si + 1].toInt() and 0xFF) shl 8) or
                ((src[si + 2].toInt() and 0xFF) shl 16) or
                ((src[si + 3].toInt() and 0xFF) shl 24)
            val f = java.lang.Float.intBitsToFloat(bits)
            val clamped = when {
                f.isNaN() -> 0f
                f > 1f -> 1f
                f < -1f -> -1f
                else -> f
            }
            val s16 = (clamped * 32767f).toInt().coerceIn(-32768, 32767)
            dst[di] = (s16 and 0xFF).toByte()
            dst[di + 1] = ((s16 ushr 8) and 0xFF).toByte()
            si += 4
            di += 2
        }
    }

    private fun buildTrack(rate: Int, channels: Int, encoding: Int): AudioTrack? {
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(rate, channelMask, encoding)
        if (minBuf <= 0) return null
        val bytesPerFrame = channels * (if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2)
        // ~180 ms hardware buffer: smooth lossless playback without dropouts on screen off.
        val targetBuf = ((rate * bytesPerFrame) / 5).coerceAtLeast(minBuf.coerceAtLeast(4096) * 2)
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
        }.onFailure { Log.w(TAG, "AudioTrack build failed (rate=$rate, ch=$channels, enc=$encoding)", it) }.getOrNull()
            ?: return null

        if (built.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { built.release() }
            return null
        }
        return built
    }

    private fun ensureTrack(rate: Int, channels: Int, isFloat: Boolean): AudioTrack? = synchronized(gate) {
        val desiredEncoding = if (isFloat && !downmixFloatTo16) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        val existing = track
        if (existing != null &&
            existing.state == AudioTrack.STATE_INITIALIZED &&
            configuredRate == rate &&
            configuredChannels == channels &&
            configuredEncoding == desiredEncoding
        ) {
            return@synchronized existing
        }
        releaseTrackLocked()

        var actualEncoding = if (isFloat) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT
        var built = buildTrack(rate, channels, actualEncoding)
        if (built == null && isFloat) {
            Log.i(TAG, "ENCODING_PCM_FLOAT unavailable at $rate Hz; falling back to 16-bit PCM")
            actualEncoding = AudioFormat.ENCODING_PCM_16BIT
            built = buildTrack(rate, channels, actualEncoding)
            downmixFloatTo16 = built != null
        } else {
            downmixFloatTo16 = false
        }
        val ready = built ?: return@synchronized null

        configuredRate = rate
        configuredChannels = channels
        configuredEncoding = actualEncoding
        audioSessionId = ready.audioSessionId
        currentGain = 1f
        runCatching { ready.setVolume(currentGain * duckFactor) }
        val spd = com.music.spotui.data.preferences.EqualizerPref.speed
        val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
        if (spd != 1f || pit != 1f) applyPlaybackParamsLocked(ready, spd, pit)
        track = ready
        if (!stopped) {
            runCatching { ready.play() }
        }
        ready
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
        writtenFrames.set(0L)
        headWrapHigh.set(0L)
        lastRawHead.set(0L)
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
