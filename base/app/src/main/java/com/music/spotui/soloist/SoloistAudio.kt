// Adapted from Square (https://github.com/Lelonio/Square), GPL-3.0.
// Myspoti / Revera (https://github.com/kota-zo/myspoti), GPL-3.0.
package com.music.spotui.soloist

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Handler
import android.os.HandlerThread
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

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
    private const val PREFILL_MS = 16L
    private const val PREFILL_MAX_WAIT_MS = 40L

    private val gate = Any()
    private val tsLock = Any()
    private val pauseLock = ReentrantLock()
    private val pauseCondition = pauseLock.newCondition()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val controlThread = HandlerThread("soloist-audio-ctrl", Process.THREAD_PRIORITY_URGENT_AUDIO).apply {
        isDaemon = true
        start()
    }
    private val controlHandler = Handler(controlThread.looper)
    private val openGen = AtomicLong(0L)

    @Volatile private var appContext: Context? = null
    @Volatile private var track: AudioTrack? = null
    @Volatile private var preferredOutputDevice: AudioDeviceInfo? = null

    fun setPreferredOutputDevice(device: AudioDeviceInfo?): Boolean = synchronized(gate) {
        preferredOutputDevice = device
        val t = track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) }
            ?: return@synchronized false
        val ok = runCatching { t.setPreferredDevice(device) }.getOrDefault(false)
        if (ok) applyBitPerfectMixerIfUsb(device, configuredRate, configuredChannels, configuredEncoding)
        ok
    }

    private fun applyBitPerfectMixerIfUsb(device: AudioDeviceInfo?, rate: Int, channels: Int, encoding: Int) {
        if (android.os.Build.VERSION.SDK_INT < 34 || rate <= 0 || channels <= 0) return
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        val isUsb = device != null && (
            device.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_USB_ACCESSORY
            )
        if (!isUsb || device == null) {
            runCatching { am.clearPreferredMixerAttributes(attrs, device ?: return) }
            return
        }
        runCatching {
            val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
            val fmt = AudioFormat.Builder()
                .setSampleRate(rate)
                .setChannelMask(channelMask)
                .setEncoding(encoding)
                .build()
            val supported = am.getSupportedMixerAttributes(device)
            val best = supported.firstOrNull {
                it.mixerBehavior == android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                    it.format.sampleRate == rate
            } ?: supported.firstOrNull {
                it.mixerBehavior == android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
            }
            if (best != null) {
                am.setPreferredMixerAttributes(attrs, device, best)
            } else {
                val req = android.media.AudioMixerAttributes.Builder(fmt)
                    .setMixerBehavior(android.media.AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT)
                    .build()
                am.setPreferredMixerAttributes(attrs, device, req)
            }
        }
    }

    fun currentRoutedDeviceId(): Int? = synchronized(gate) {
        val t = track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) }
            ?: return@synchronized preferredOutputDevice?.id
        runCatching { t.routedDevice?.id ?: preferredOutputDevice?.id }.getOrNull()
    }
    @Volatile private var configuredRate = 0
    @Volatile private var configuredChannels = 0
    @Volatile private var configuredEncoding = AudioFormat.ENCODING_PCM_16BIT
    @Volatile private var downmixFloatTo16 = false
    @Volatile private var reader: Thread? = null
    @Volatile private var activeFifo: File? = null
    @Volatile private var closing = false

    @Volatile private var stopped = true
    /** Set by a pause the user asked for: the sound stops at once, whatever the engine has still queued. */
    @Volatile private var userPaused = false
    @Volatile private var userPausedAt = 0L
    @Volatile private var discardUntil = 0L
    @Volatile private var awaitingPrefill = false
    @Volatile private var prefillDeadlineAt = 0L
    @Volatile private var prefillFramesTarget = 0L
    @Volatile private var appliedSpeed = 1f
    @Volatile private var appliedPitch = 1f
    @Volatile private var fadeGen = 0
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
    private var prefillTimeoutRunnable: Runnable? = null
    @Volatile private var playbackWakeLock: android.os.PowerManager.WakeLock? = null
    @Volatile private var playbackWifiLock: android.net.wifi.WifiManager.WifiLock? = null

    private fun acquirePlaybackLocks() {
        val ctx = appContext ?: return
        runCatching {
            if (playbackWakeLock == null) {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                playbackWakeLock = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "revera:soloist_audio")?.apply {
                    setReferenceCounted(false)
                }
            }
            playbackWakeLock?.takeIf { !it.isHeld }?.acquire(4 * 60 * 60 * 1000L)
        }
        runCatching {
            if (playbackWifiLock == null) {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                @Suppress("DEPRECATION")
                playbackWifiLock = wm?.createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "revera:soloist_wifi")?.apply {
                    setReferenceCounted(false)
                }
            }
            playbackWifiLock?.takeIf { !it.isHeld }?.acquire()
        }
    }

    private fun releasePlaybackLocks() {
        runCatching { playbackWakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { playbackWifiLock?.takeIf { it.isHeld }?.release() }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isOutputPlaying) {
                Log.i(TAG, "audio becoming noisy: pausing Soloist")
                SoloistEngine.pause()
            }
        }
    }

    @Volatile private var deviceCallbackRegistered = false
    private val deviceCallback = object : AudioDeviceCallback() {
        private fun isOutputSink(devices: Array<out AudioDeviceInfo>): Boolean =
            devices.any { it.isSink }

        private fun isExternalRoute(d: AudioDeviceInfo): Boolean = d.isSink && (
            d.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                d.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                d.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                d.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_USB_ACCESSORY ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                d.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                d.type == AudioDeviceInfo.TYPE_BUS ||
                d.type == AudioDeviceInfo.TYPE_AUX_LINE
            )

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (!isOutputSink(addedDevices)) return
            if (addedDevices.any(::isExternalRoute)) {
                synchronized(gate) {
                    preferredOutputDevice = null
                    track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) }
                        ?.let { t -> runCatching { t.setPreferredDevice(null) } }
                }
            }
            if (track != null) SoloistEngine.onAudioRouteChanged()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (!isOutputSink(removedDevices)) return
            val prefId = preferredOutputDevice?.id
            if (prefId != null && removedDevices.any { it.id == prefId }) {
                synchronized(gate) {
                    preferredOutputDevice = null
                    track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) }
                        ?.let { t -> runCatching { t.setPreferredDevice(null) } }
                }
            }
            if (track != null) SoloistEngine.onAudioRouteChanged()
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

    /** Total PCM frames written to the current AudioTrack since creation/last flush. */
    fun totalWrittenFrames(): Long = writtenFrames.get()

    private fun signalPauseLock() {
        pauseLock.withLock {
            pauseCondition.signalAll()
        }
    }

    /**
     * Total PCM frames actually consumed by the Android AudioTrack hardware DAC since the last
     * flush/track creation. Lock-free relative to [gate] so 120 Hz UI/lyrics polling never stalls
     * on PCM writes or track re-creation.
     */
    fun playbackHeadFrames(): Long {
        val t = track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) } ?: return 0L
        val raw = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
        val prev = lastRawHead.get()
        if (raw < prev && (prev - raw) > 0x7FFFFFFFL) {
            headWrapHigh.addAndGet(1L shl 32)
        }
        lastRawHead.set(raw)
        return headWrapHigh.get() + raw
    }

    private fun queuedFramesLocked(): Long =
        (writtenFrames.get() - playbackHeadFrames()).coerceAtLeast(0L)

    /** True when AudioTrack holds intact paused PCM frames ready for instant 0ms-gap resume. */
    fun hasWarmPauseBuffer(): Boolean = synchronized(gate) {
        val t = track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) }
        t != null && queuedFramesLocked() > 0L
    }

    /**
     * Live end-to-end AudioTrack hardware latency in milliseconds, measured via [AudioTimestamp]
     * with a deterministic queued-frame fallback before the first hardware timestamp locks.
     */
    fun hardwareLatencyMs(): Long {
        val written = writtenFrames.get()
        if (written <= 0L) return 0L
        val rate = configuredRate
        if (rate <= 0) return 0L
        val t = track?.takeIf { runCatching { it.state == AudioTrack.STATE_INITIALIZED }.getOrDefault(false) } ?: return 0L
        val gotTs: Boolean
        val framePos: Long
        val nanoTime: Long
        synchronized(tsLock) {
            gotTs = runCatching { t.getTimestamp(hwTimestamp) }.getOrDefault(false)
            framePos = hwTimestamp.framePosition
            nanoTime = hwTimestamp.nanoTime
        }
        if (gotTs && framePos >= 0L) {
            val queuedFrames = (written - framePos).coerceAtLeast(0L)
            val ageMs = ((System.nanoTime() - nanoTime) / 1_000_000L).coerceIn(0L, 400L)
            val queuedMs = (queuedFrames * 1000L) / rate
            return (queuedMs - ageMs).coerceIn(0L, 1_500L)
        }
        val head = playbackHeadFrames()
        val queuedFrames = (written - head).coerceAtLeast(0L)
        if (queuedFrames <= 0L && stopped) return 0L
        val queuedMs = (queuedFrames * 1000L) / rate
        return (queuedMs + if (stopped) 0L else 40L).coerceIn(0L, 1_500L)
    }

    /**
     * Immediately silences, pauses, flushes, and abandons focus on Soloist's AudioTrack so
     * switching playback to another audio source never produces duplicate or overlapping sound.
     */
    fun stopAndSilence() {
        userPaused = false
        discardUntil = 0L
        signalPauseLock()
        cancelPendingPause()
        cancelPrefillTimeout()
        controlHandler.removeCallbacksAndMessages(null)
        synchronized(gate) {
            stopped = true
            awaitingPrefill = false
            isOutputPlaying = false
            fadeGen++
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
        releasePlaybackLocks()
    }

    /**
     * Smoothly attenuates AudioTrack over ~12 ms on the audio-control thread and immediately
     * silences + flushes buffers so handing playback off never stalls the UI thread.
     */
    fun fadeOutAndSilence() {
        val activeTrack: AudioTrack?
        val baseVol: Float
        val gen: Int
        val needsFade: Boolean
        synchronized(gate) {
            activeTrack = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }
            baseVol = (currentGain * duckFactor).coerceIn(0f, 1f)
            needsFade = !stopped && activeTrack != null && activeTrack.playState == AudioTrack.PLAYSTATE_PLAYING && baseVol > 0.02f
            gen = ++fadeGen
            if (needsFade && activeTrack != null) {
                runCatching { activeTrack.setVolume((baseVol * 0.40f).coerceIn(0f, 1f)) }
            }
        }
        if (needsFade && activeTrack != null) {
            controlHandler.postDelayed({
                synchronized(gate) {
                    if (fadeGen == gen && track === activeTrack && activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching { activeTrack.setVolume((baseVol * 0.10f).coerceIn(0f, 1f)) }
                    }
                }
            }, 6L)
            controlHandler.postDelayed({
                synchronized(gate) {
                    if (fadeGen == gen) {
                        stopAndSilence()
                    }
                }
            }, 12L)
        } else {
            stopAndSilence()
        }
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
            applyPlaybackParamsIfChangedLocked(t, spd, pit)
        }
        SoloistEngine.onAudioSpeedChanged()
    }

    private fun applyPlaybackParamsIfChangedLocked(t: AudioTrack, spd: Float, pit: Float) {
        val targetSpd = spd.coerceIn(0.5f, 2f)
        val targetPit = pit.coerceIn(0.5f, 2f)
        if (targetSpd == appliedSpeed && targetPit == appliedPitch) return
        runCatching {
            val params = PlaybackParams()
                .setSpeed(targetSpd)
                .setPitch(targetPit)
            t.playbackParams = params
            appliedSpeed = targetSpd
            appliedPitch = targetPit
        }.onFailure { Log.w(TAG, "AudioTrack playbackParams ($targetSpd/$targetPit) failed: $it") }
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
        registerDeviceCallback(context.applicationContext)
        runCatching { fifo.delete() }
        runCatching { Os.mkfifo(fifo.path, "600".toInt(8)) }
            .onFailure { Log.w(TAG, "mkfifo failed for ${fifo.name}: $it") }
        val t = Thread({
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            try {
                DataInputStream(BufferedInputStream(FileInputStream(fifo), 1 shl 16)).use { input ->
                    if (openGen.get() == gen && !closing) {
                        pump(input, gen)
                    }
                }
            } catch (_: EOFException) {
                Log.i(TAG, "Soloist closed PCM stream")
            } catch (e: Throwable) {
                if (openGen.get() == gen && !closing) Log.e(TAG, "PCM reader failed", e)
            } finally {
                if (openGen.get() == gen) {
                    releaseTrack()
                    abandonAudioFocus()
                    unregisterNoisy()
                    unregisterDeviceCallback()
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
        userPaused = false
        discardUntil = 0L
        signalPauseLock()
        cancelPendingPause()
        cancelPrefillTimeout()
        controlHandler.removeCallbacksAndMessages(null)
        val old = reader
        reader = null
        val fifo = activeFifo
        activeFifo = null
        releaseTrack()
        abandonAudioFocus()
        unregisterNoisy()
        unregisterDeviceCallback()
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
        awaitingPrefill = false
        sampleRateHz = 0
        channelCount = 0
        isFloatPcm = false
        downmixFloatTo16 = false
        aheadMs = 0
    }

    private fun pump(input: DataInputStream, gen: Long) {
        val head = ByteArray(12)
        var bytes = ByteArray(1 shl 16)
        var pcm16 = ByteArray(1 shl 15)
        var direct = ByteBuffer.allocateDirect(1 shl 16).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 44100
        var channels = 2
        var isFloat = false

        synchronized(gate) {
            stopped = true
            awaitingPrefill = false
        }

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
                }
                'A' -> {
                    if (length == 0) continue
                    if (length > bytes.size) {
                        bytes = ByteArray(length)
                        direct = ByteBuffer.allocateDirect(length).order(ByteOrder.LITTLE_ENDIAN)
                    }
                    input.readFully(bytes, 0, length)
                    val out = ensureTrack(rate, channels, isFloat) ?: continue
                    // Sound arriving long after the user's pause, with the engine playing, is a new play (a skip).
                    if (discardUntil > SystemClock.elapsedRealtime()) continue
                    if (userPaused) {
                        pauseLock.withLock {
                            while (userPaused && !closing && openGen.get() == gen) {
                                if (SoloistEngine.shouldAutoClearUserPause(userPausedAt, SystemClock.elapsedRealtime())) {
                                    userPaused = false
                                    break
                                }
                                try {
                                    pauseCondition.await(150L, TimeUnit.MILLISECONDS)
                                } catch (_: InterruptedException) {
                                    break
                                }
                            }
                        }
                    }
                    if (discardUntil > SystemClock.elapsedRealtime()) continue
                    if (stopped && !userPaused) {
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
                    if (writtenBytes < 0) {
                        Log.w(TAG, "AudioTrack write error ($writtenBytes); recreating track")
                        releaseTrack()
                    } else if (writtenBytes > 0) {
                        val bytesPerFrame = channels * writtenSampleBytes
                        if (bytesPerFrame > 0) {
                            writtenFrames.addAndGet((writtenBytes / bytesPerFrame).toLong())
                        }
                        val bytesPerSec = rate.toLong() * channels * writtenSampleBytes.toLong()
                        if (bytesPerSec > 0L) {
                            playedUs.addAndGet(writtenBytes * 1_000_000L / bytesPerSec)
                        }
                        if (awaitingPrefill && !stopped) {
                            synchronized(gate) {
                                if (awaitingPrefill && !stopped) {
                                    val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }
                                    if (t != null && (queuedFramesLocked() >= prefillFramesTarget || SystemClock.elapsedRealtime() >= prefillDeadlineAt)) {
                                        startTrackWithFadeLocked(t)
                                    }
                                }
                            }
                        }
                    }
                }
                'R' -> {
                    if (discardUntil > SystemClock.elapsedRealtime()) {
                        Log.d(TAG, "resume deferred while waiting for seek flush")
                    } else {
                        Log.d(TAG, "resume")
                        resumeNow()
                    }
                }
                'P' -> {
                    val enginePlaying = SoloistEngine.state.value.playing
                    if ((enginePlaying && !userPaused) || SoloistEngine.isResumingTransientCork(flushedAt)) {
                        Log.d(TAG, "cork during playback/transition/resume, keeping AudioTrack warm")
                    } else {
                        Log.d(TAG, "pause")
                        pauseNow()
                    }
                }
                'F' -> {
                    val nowMs = SystemClock.elapsedRealtime()
                    val alreadyFlushed = (nowMs - flushedAt) in 0L..150L && writtenFrames.get() == 0L
                    Log.d(TAG, if (alreadyFlushed) "flush (dedup)" else "flush")
                    discardUntil = 0L
                    aheadMs = 0
                    flushedAt = nowMs
                    if (!alreadyFlushed) {
                        cancelPrefillTimeout()
                        synchronized(gate) {
                            fadeGen++
                            writtenFrames.set(0L)
                            headWrapHigh.set(0L)
                            lastRawHead.set(0L)
                            track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }?.let { t ->
                                runCatching {
                                    val wasPlaying = !stopped || t.playState == AudioTrack.PLAYSTATE_PLAYING
                                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                                        t.setVolume(0f)
                                        t.pause()
                                    }
                                    t.flush()
                                    if (wasPlaying && !stopped) {
                                        armPrefillLocked(t, configuredRate)
                                    } else {
                                        awaitingPrefill = false
                                    }
                                }
                            }
                        }
                    }
                    SoloistEngine.onAudioFlushed()
                }
                'N' -> {
                    discardUntil = 0L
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
        // ~200 ms hardware buffer: smooth lossless playback without dropouts on screen off.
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
        appliedSpeed = 1f
        appliedPitch = 1f
        currentGain = 1f
        runCatching { ready.setVolume(0f) }
        val spd = com.music.spotui.data.preferences.EqualizerPref.speed
        val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
        if (spd != 1f || pit != 1f) applyPlaybackParamsIfChangedLocked(ready, spd, pit)
        preferredOutputDevice?.let { pref -> runCatching { ready.setPreferredDevice(pref) } }
        track = ready
        if (!stopped) {
            armPrefillLocked(ready, rate)
        }
        ready
    }

    private fun armPrefillLocked(t: AudioTrack, rate: Int) {
        fadeGen++
        val effRate = rate.coerceAtLeast(8000)
        prefillFramesTarget = ((effRate * PREFILL_MS) / 1000L).coerceAtLeast(1L)
        if (queuedFramesLocked() >= prefillFramesTarget) {
            startTrackWithFadeLocked(t)
            return
        }
        awaitingPrefill = true
        prefillDeadlineAt = SystemClock.elapsedRealtime() + PREFILL_MAX_WAIT_MS
        cancelPrefillTimeout()
        val task = Runnable {
            synchronized(gate) {
                if (!stopped && awaitingPrefill && track === t && t.state == AudioTrack.STATE_INITIALIZED) {
                    if (queuedFramesLocked() > 0L) {
                        startTrackWithFadeLocked(t)
                    } else {
                        // Still no PCM yet: let subsequent 'A' write unblock immediately once any frame arrives.
                        prefillDeadlineAt = SystemClock.elapsedRealtime()
                        prefillFramesTarget = 1L
                    }
                }
            }
        }
        prefillTimeoutRunnable = task
        controlHandler.postDelayed(task, PREFILL_MAX_WAIT_MS)
    }

    private fun startTrackWithFadeLocked(t: AudioTrack) {
        awaitingPrefill = false
        cancelPrefillTimeout()
        acquirePlaybackLocks()
        val spd = com.music.spotui.data.preferences.EqualizerPref.speed
        val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
        applyPlaybackParamsIfChangedLocked(t, spd, pit)
        currentGain = 1f
        val targetVol = (currentGain * duckFactor).coerceIn(0f, 1f)
        val gen = ++fadeGen
        runCatching {
            t.setVolume((targetVol * 0.15f).coerceIn(0f, 1f))
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
        }
        val fractions = floatArrayOf(0.45f, 0.80f, 1.0f)
        fractions.forEachIndexed { idx, frac ->
            controlHandler.postDelayed({
                synchronized(gate) {
                    if (!stopped && fadeGen == gen && track === t && t.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching { t.setVolume((currentGain * duckFactor * frac).coerceIn(0f, 1f)) }
                    }
                }
            }, (idx + 1) * 8L)
        }
    }

    private fun cancelPrefillTimeout() {
        prefillTimeoutRunnable?.let { controlHandler.removeCallbacks(it) }
        prefillTimeoutRunnable = null
    }

    private fun resumeNow() {
        userPaused = false
        signalPauseLock()
        cancelPendingPause()
        ensureForegroundService()
        requestAudioFocus()
        registerNoisy()
        synchronized(gate) {
            // Invalidate any in-flight pause/fadeOut callbacks before resuming output.
            fadeGen++
            stopped = false
            isOutputPlaying = true
            val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return@synchronized
            if (queuedFramesLocked() > 0L) {
                // Warm pause buffer already sits at the exact pause point: unpause immediately with smooth fade-in.
                startTrackWithFadeLocked(t)
            } else {
                // Track is empty (after paused seek flush or new track): prefill before calling play() to avoid underrun stutter.
                armPrefillLocked(t, configuredRate)
            }
        }
    }

    /**
     * Releases any prior user-pause gate before starting a newly picked or skipped track so new
     * PCM packets start immediately instead of blocking for 1.5 s behind [userPaused].
     */
    fun prepareForTrackStart(flushStaleBuffer: Boolean = false) {
        userPaused = false
        discardUntil = 0L
        cancelPendingPause()
        signalPauseLock()
        if (flushStaleBuffer) {
            synchronized(gate) {
                if (stopped) return
                val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return
                fadeGen++
                writtenFrames.set(0L)
                headWrapHigh.set(0L)
                lastRawHead.set(0L)
                runCatching {
                    if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        t.setVolume(0f)
                        t.pause()
                    }
                    t.flush()
                    armPrefillLocked(t, configuredRate)
                }
            }
        }
    }

    /**
     * The user's pause: the AudioTrack stops now. The engine's own pause byte comes behind the sound
     * it had already sent (seconds of it) and would be heard late. The queued sound is kept, not dropped,
     * so a resume continues exactly where the pause was.
     */
    fun pauseOutputNow() {
        userPaused = true
        userPausedAt = SystemClock.elapsedRealtime()
        pauseNow()
    }

    /**
     * Called when Soloist's WebSocket confirms a remote/external pause so AudioTrack halts cleanly
     * even if the PulseAudio `'P'` packet arrived just before the WS state update.
     */
    fun pauseFromEngine() {
        if (stopped || userPaused) return
        pauseNow()
    }

    /**
     * Before a resume that seeks the engine back to the spot the user paused at: the sound still queued
     * is from before the engine's own jump ahead, so it is dropped up to the flush the seek brings.
     */
    fun discardUntilFlush() {
        discardUntil = SystemClock.elapsedRealtime() + 3_000L
        userPaused = false
        signalPauseLock()
    }

    /**
     * Drops already-buffered PCM immediately when seeking during active playback so stale audio
     * does not bleed through before Soloist's `'F'` flush packet arrives.
     */
    fun discardUntilSeekFlush() {
        discardUntil = SystemClock.elapsedRealtime() + 2_000L
        synchronized(gate) {
            if (stopped || userPaused) return
            val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return
            fadeGen++
            writtenFrames.set(0L)
            headWrapHigh.set(0L)
            lastRawHead.set(0L)
            runCatching {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.setVolume(0f)
                    t.pause()
                }
                t.flush()
                armPrefillLocked(t, configuredRate)
            }
        }
    }

    /** Re-applies output gain, preferred device, and playback params after an audio route change without recreating AudioTrack. */
    fun onRouteChanged() {
        synchronized(gate) {
            val t = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED } ?: return
            preferredOutputDevice?.let { pref -> runCatching { t.setPreferredDevice(pref) } }
            val routed = runCatching { t.routedDevice }.getOrNull() ?: preferredOutputDevice
            applyBitPerfectMixerIfUsb(routed, configuredRate, configuredChannels, configuredEncoding)
            if (!stopped && !userPaused) {
                runCatching { t.setVolume((currentGain * duckFactor).coerceIn(0f, 1f)) }
                val spd = com.music.spotui.data.preferences.EqualizerPref.speed
                val pit = com.music.spotui.data.preferences.EqualizerPref.pitch
                applyPlaybackParamsIfChangedLocked(t, spd, pit)
            }
        }
    }

    /** The user's resume: the sound restarts at once, without waiting for the engine's resume byte. */
    fun resumeOutputNow() {
        if (!userPaused && !stopped) return
        resumeNow()
    }

    private fun pauseNow() {
        cancelPrefillTimeout()
        val gen: Int
        val activeTrack: AudioTrack?
        val baseVol: Float
        val needsFade: Boolean
        synchronized(gate) {
            stopped = true
            awaitingPrefill = false
            isOutputPlaying = false
            gen = ++fadeGen
            activeTrack = track?.takeIf { it.state == AudioTrack.STATE_INITIALIZED }
            baseVol = (currentGain * duckFactor).coerceIn(0f, 1f)
            needsFade = activeTrack != null && activeTrack.playState == AudioTrack.PLAYSTATE_PLAYING && baseVol > 0.02f
            if (needsFade && activeTrack != null) {
                runCatching { activeTrack.setVolume((baseVol * 0.45f).coerceIn(0f, 1f)) }
            }
        }
        if (needsFade && activeTrack != null) {
            controlHandler.postDelayed({
                synchronized(gate) {
                    if (stopped && fadeGen == gen && track === activeTrack && activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching { activeTrack.setVolume((baseVol * 0.12f).coerceIn(0f, 1f)) }
                    }
                }
            }, 6L)
            controlHandler.postDelayed({
                synchronized(gate) {
                    if (stopped && fadeGen == gen && track === activeTrack && activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching {
                            activeTrack.setVolume(0f)
                            if (activeTrack.playState == AudioTrack.PLAYSTATE_PLAYING) activeTrack.pause()
                        }
                    }
                }
            }, 12L)
        } else if (activeTrack != null) {
            controlHandler.post {
                synchronized(gate) {
                    if (stopped && fadeGen == gen && track === activeTrack && activeTrack.state == AudioTrack.STATE_INITIALIZED) {
                        runCatching {
                            activeTrack.setVolume(0f)
                            if (activeTrack.playState == AudioTrack.PLAYSTATE_PLAYING) activeTrack.pause()
                        }
                    }
                }
            }
        }
        cancelPendingPause()
        val task = Runnable {
            synchronized(gate) {
                if (stopped) {
                    // Keep the paused PCM buffer intact inside AudioTrack so resuming continues
                    // cleanly from the exact pause sample without losing frames or corrupting head tracking.
                    abandonAudioFocus()
                }
            }
        }
        delayedPauseFlush = task
        controlHandler.postDelayed(task, FLUSH_AFTER_PAUSE_MS)
    }

    private fun cancelPendingPause() {
        delayedPauseFlush?.let { controlHandler.removeCallbacks(it) }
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
        cancelPrefillTimeout()
        awaitingPrefill = false
        fadeGen++
        appliedSpeed = 1f
        appliedPitch = 1f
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

    private fun registerDeviceCallback(ctx: Context) {
        if (deviceCallbackRegistered) return
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        runCatching {
            am.registerAudioDeviceCallback(deviceCallback, mainHandler)
            deviceCallbackRegistered = true
        }
    }

    private fun unregisterDeviceCallback() {
        if (!deviceCallbackRegistered) return
        val ctx = appContext ?: return
        deviceCallbackRegistered = false
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        runCatching { am.unregisterAudioDeviceCallback(deviceCallback) }
    }
}
