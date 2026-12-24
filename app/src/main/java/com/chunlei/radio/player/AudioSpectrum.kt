package com.chunlei.radio.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 实时音频频谱（真实解码 PCM 驱动，非模拟）。
 * ExoPlayer 解码后的 PCM 经 [AudioTapProcessor] 旁路喂进来 → 1024 点 FFT → 16 个对数频段（50Hz–12kHz）。
 * 线程模型：feed 在音频线程，read 在主线程（UI 每 ~33ms 轮询）。
 */
object AudioSpectrum {
    const val BINS = 16

    private const val FFT_N = 1024
    private const val HOP = 512
    private const val MIN_HZ = 50.0
    private const val MAX_HZ = 12000.0

    private val lock = Any()

    /** 只有界面可见且在播放时才做 FFT（后台/暂停时省掉音频线程开销） */
    @Volatile
    private var active = false

    fun setActive(on: Boolean) {
        if (active == on) return
        active = on
        if (!on) clear()
    }

    private val bins = FloatArray(BINS)
    private val peak = FloatArray(BINS) { 0.22f }
    private val ring = FloatArray(FFT_N)
    private var writePos = 0
    private var pending = 0
    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT

    private val hann = FloatArray(FFT_N) { (0.5 - 0.5 * Math.cos(2.0 * Math.PI * it / (FFT_N - 1))).toFloat() }
    private val re = FloatArray(FFT_N)
    private val im = FloatArray(FFT_N)
    private val bandEdge = IntArray(BINS + 1) { 1 }

    init {
        rebuildEdges()
    }

    private fun rebuildEdges() {
        val nyq = sampleRate / 2.0
        val maxHz = min(MAX_HZ, nyq * 0.94)
        for (i in 0..BINS) {
            val f = MIN_HZ * (maxHz / MIN_HZ).pow(i.toDouble() / BINS)
            bandEdge[i] = (f * FFT_N / sampleRate).toInt().coerceIn(1, FFT_N / 2 - 1)
        }
    }

    /** 喂入一段解码后的 PCM */
    fun feed(data: ByteArray, size: Int, channels: Int, sampleRate: Int, encoding: Int) {
        if (size <= 0 || !active) return
        synchronized(lock) {
            if (this.sampleRate != sampleRate || this.channels != channels || this.encoding != encoding) {
                this.sampleRate = sampleRate
                this.channels = channels
                this.encoding = encoding
                ring.fill(0f)
                writePos = 0
                pending = 0
                rebuildEdges()
            }
            val frames = toMono(data, size, channels, encoding)
            if (frames.isEmpty()) return
            for (v in frames) {
                ring[writePos] = v
                writePos++
                if (writePos >= FFT_N) writePos = 0
            }
            pending += frames.size
            while (pending >= HOP) {
                pending -= HOP
                processLocked()
            }
        }
    }

    /** 读取当前 16 段频谱（0..1，已做下落平滑） */
    fun read(out: FloatArray) {
        synchronized(lock) {
            for (i in out.indices) out[i] = if (i < BINS) bins[i] else 0f
        }
    }

    fun clear() {
        synchronized(lock) {
            bins.fill(0f)
            peak.fill(0.22f)
            ring.fill(0f)
            writePos = 0
            pending = 0
        }
    }

    private fun toMono(data: ByteArray, size: Int, ch: Int, enc: Int): FloatArray {
        val chCount = ch.coerceAtLeast(1)
        return when (enc) {
            C.ENCODING_PCM_16BIT -> {
                val frameBytes = chCount * 2
                val frames = size / frameBytes
                val out = FloatArray(frames)
                var p = 0
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until chCount) {
                        val lo = data[p].toInt() and 0xFF
                        val hi = data[p + 1].toInt()
                        sum += ((hi shl 8) or lo).toShort() / 32768f
                        p += 2
                    }
                    out[f] = sum / chCount
                }
                out
            }
            C.ENCODING_PCM_FLOAT -> {
                val frameBytes = chCount * 4
                val frames = size / frameBytes
                val out = FloatArray(frames)
                var p = 0
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until chCount) {
                        val bits = (data[p].toInt() and 0xFF) or ((data[p + 1].toInt() and 0xFF) shl 8) or
                            ((data[p + 2].toInt() and 0xFF) shl 16) or ((data[p + 3].toInt() and 0xFF) shl 24)
                        sum += java.lang.Float.intBitsToFloat(bits)
                        p += 4
                    }
                    out[f] = sum / chCount
                }
                out
            }
            C.ENCODING_PCM_8BIT -> {
                val frames = size / chCount
                val out = FloatArray(frames)
                var p = 0
                for (f in 0 until frames) {
                    var sum = 0f
                    for (c in 0 until chCount) {
                        sum += ((data[p].toInt() and 0xFF) - 128) / 128f
                        p += 1
                    }
                    out[f] = sum / chCount
                }
                out
            }
            else -> FloatArray(0)
        }
    }

    private fun processLocked() {
        for (i in 0 until FFT_N) {
            var idx = writePos + i
            if (idx >= FFT_N) idx -= FFT_N
            re[i] = ring[idx] * hann[i]
            im[i] = 0f
        }
        fft(re, im)
        val invN = 1f / (FFT_N * 0.25f)
        val decay = 0.82f
        for (b in 0 until BINS) {
            val k0 = bandEdge[b]
            var k1 = bandEdge[b + 1]
            if (k1 <= k0) k1 = k0 + 1
            var sum = 0f
            for (k in k0 until k1) {
                val m2 = re[k] * re[k] + im[k] * im[k]
                sum += sqrt(m2)
            }
            val mag = sum / (k1 - k0) * invN
            // -70..-15 dB 映射到 0..1
            val raw = ((20f * log10(mag + 1e-7f) + 70f) / 55f).coerceIn(0f, 1f)
            // 自动增益：跟踪每个频段的慢衰减峰值，响/轻的台都能撑满动态范围
            peak[b] = maxOf(raw, peak[b] * 0.996f, 0.22f)
            val boosted = (raw / peak[b]).coerceIn(0f, 1f)
            bins[b] = maxOf(boosted, bins[b] * decay)
        }
    }

    /** 迭代式基 2 FFT（原地） */
    private fun fft(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * Math.PI / len
            val wr = Math.cos(ang).toFloat()
            val wi = Math.sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var cr = 1f
                var ci = 0f
                val half = len / 2
                var k = 0
                while (k < half) {
                    val a = i + k
                    val b = a + half
                    val xr = real[b] * cr - imag[b] * ci
                    val xi = real[b] * ci + imag[b] * cr
                    val ur = real[a]
                    val ui = imag[a]
                    real[a] = ur + xr
                    imag[a] = ui + xi
                    real[b] = ur - xr
                    imag[b] = ui - xi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                    k++
                }
                i += len
            }
            len = len shl 1
        }
    }
}

/** 旁路采样处理器：读取解码后的 PCM 计算频谱，原样透传给音频输出（不改变声音） */
@OptIn(UnstableApi::class)
class AudioTapProcessor : BaseAudioProcessor() {
    private var scratch = ByteArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        if (scratch.size < remaining) scratch = ByteArray(remaining)
        inputBuffer.get(scratch, 0, remaining)
        AudioSpectrum.feed(scratch, remaining, inputAudioFormat.channelCount, inputAudioFormat.sampleRate, inputAudioFormat.encoding)
        val out = replaceOutputBuffer(remaining)
        out.put(scratch, 0, remaining)
        out.flip()
    }

    override fun onReset() {
        AudioSpectrum.clear()
    }
}

/** 在默认 RenderersFactory 基础上把 PCM 处理器按顺序插进音频链（完整音效链 AudioFxProcessor 在前，频谱旁路在后） */
@OptIn(UnstableApi::class)
class TapRenderersFactory(context: Context, private val processors: Array<AudioProcessor>) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setAudioCapabilities(AudioCapabilities.getCapabilities(context))
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(processors)
            .build()
    }
}
