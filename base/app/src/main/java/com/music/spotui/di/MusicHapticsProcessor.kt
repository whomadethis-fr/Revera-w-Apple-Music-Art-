package com.music.spotui.di

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * The listening half of [MusicHaptics]: a stage in a player's audio chain that passes the audio on
 * exactly as it came and, while Music Haptics is on, watches its bass. The signal is mixed to mono,
 * low-passed near 140 Hz and measured over 10 ms windows; a window well above the song's own
 * recent level, and rising, is a hit (a kick, a bass note) and becomes one tap, the stronger the
 * further it stands out. Taps are kept at least 90 ms apart. 16-bit and float PCM only; any other
 * format makes the stage inactive (the audio then bypasses it).
 */
@UnstableApi
class MusicHapticsProcessor : BaseAudioProcessor() {
    private var float = false
    private var channels = 2
    private var lpCoef = 0f
    private var lp = 0f
    private var window = 441
    private var inWindow = 0
    private var sum = 0.0
    private var prevLevel = 0f
    private var average = 0f
    private var avgCoef = 0f
    private var sinceTap = Int.MAX_VALUE / 2
    private var gap = 4410

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val enc = inputAudioFormat.encoding
        if ((enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) || inputAudioFormat.channelCount < 1 || inputAudioFormat.sampleRate <= 0)
            return AudioProcessor.AudioFormat.NOT_SET
        float = enc == C.ENCODING_PCM_FLOAT
        channels = inputAudioFormat.channelCount
        val rate = inputAudioFormat.sampleRate
        lpCoef = 1f - exp(-2.0 * PI * 140.0 / rate).toFloat()
        window = (rate / 100).coerceAtLeast(1)
        // The song's recent level: a 0.8 s memory, updated once per window.
        avgCoef = 1f - exp(-0.01 / 0.8).toFloat()
        gap = (rate * 0.09f).toInt()
        return inputAudioFormat
    }

    override fun onFlush() { restart() }

    override fun onReset() { restart() }

    private fun restart() {
        lp = 0f; inWindow = 0; sum = 0.0; prevLevel = 0f; average = 0f; sinceTap = gap
        MusicHaptics.cancel()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(size)
        if (MusicHaptics.enabled) listen(inputBuffer.duplicate().order(ByteOrder.nativeOrder()))
        out.put(inputBuffer)
        out.flip()
    }

    private fun listen(b: ByteBuffer) {
        val frameBytes = channels * if (float) 4 else 2
        var frames = b.remaining() / frameBytes
        var pos = b.position()
        while (frames-- > 0) {
            var mono = 0f
            for (c in 0 until channels) {
                mono += if (float) b.getFloat(pos) else b.getShort(pos) / 32768f
                pos += if (float) 4 else 2
            }
            mono /= channels
            lp += lpCoef * (mono - lp)
            sum += (lp * lp).toDouble()
            sinceTap++
            if (++inWindow >= window) {
                val level = sqrt(sum / inWindow).toFloat()
                inWindow = 0; sum = 0.0
                val rising = level > prevLevel * 1.1f
                if (level > FLOOR && average > 0f && rising && level > average * RATIO && sinceTap >= gap) {
                    val strength = 0.35f + (level / average - RATIO) / 2.5f
                    MusicHaptics.pulse(strength)
                    sinceTap = 0
                }
                average += (level - average) * avgCoef
                if (average < FLOOR / 2) average = FLOOR / 2
                prevLevel = level
            }
        }
    }

    private companion object {
        /** Below this level of bass (0..1 of full scale) nothing is felt. */
        const val FLOOR = 0.03f
        /** A hit is this many times the recent level. */
        const val RATIO = 1.5f
    }
}
