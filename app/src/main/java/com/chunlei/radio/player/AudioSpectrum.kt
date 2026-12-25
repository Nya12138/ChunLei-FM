package com.chunlei.radio.player

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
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
 * 实时音频频谱（真实 PCM 驱动，非模拟），带“可听时间”延迟对齐：
 *  - 主播放器 PCM 由 [AudioTapProcessor]（secondary=false）在写入 AudioTrack 前采入；由于声音还要经过
 *    Media3 PCM 缓冲（≥250ms）+ 系统/蓝牙输出延迟，频谱不能立刻显示该帧——每帧按 `now + 预估输出延迟`
 *    记作「可听时间」存入历史环（256 帧，~3s），UI 读取时只取可听时间 ≤ 当前时刻的帧并做线性插值。
 *  - 过渡声（静态沙沙/自定义 ExoPlayer）也喂进同一频谱：沙沙声按自身 AudioTrack 缓冲延迟记时间；
 *    自定义过渡声走 secondary 旁路（只追加到环形缓冲、不切换主格式）。主播放器旧台被过渡静音时
 *    [setMainTapSuppressed] 让主采点暂停贡献。
 *  - 没有可听帧（延迟起始期/数据断流超过 80ms）时返回全 0，不再用假动画冒充真实频谱。
 */
object AudioSpectrum {
    const val BINS = 16

    private const val FFT_N = 1024
    private const val HOP = 512
    private const val MIN_HZ = 50.0
    private const val MAX_HZ = 12000.0
    /** 频谱历史环容量（每 hop 一帧；44.1k 下 hop≈11.6ms，256 帧≈3s，可覆盖最多 800ms 延迟） */
    private const val HIST_CAP = 256
    /** 可听时间超过最新帧这么久仍无新数据 → 视为断流静音（AudioTrack 尾音已放完） */
    private const val STALE_TOLERANCE_MS = 80L
    /** 历史帧来源：主播放器 / 自定义过渡声 secondary / 静态沙沙 */
    private const val SRC_MAIN = 1
    private const val SRC_SECONDARY = 2
    private const val SRC_NOISE = 3

    private val lock = Any()

    /** 只有界面可见且在播放/过渡加载时才做 FFT（后台/暂停时省掉音频线程开销） */
    @Volatile
    private var active = false

    /** 切台过渡期间旧台已被静音（将换流/取流）：主播放器 PCM 不参与频谱，避免“旧台已无声却仍满格” */
    @Volatile
    private var mainTapSuppressed = false

    /** 主播放器 PCM 采点延迟估算（Media3 PCM 缓冲 250ms + 系统/蓝牙） */
    @Volatile
    private var tapLatencyMs = 270

    /** 系统输出额外延迟（不含 Media3 PCM 缓冲；供沙沙声 AudioTrack 使用） */
    @Volatile
    private var systemExtraMs = 20

    fun setActive(on: Boolean) {
        if (active == on) return
        active = on
        if (!on) clear()
    }

    fun setMainTapSuppressed(on: Boolean) {
        mainTapSuppressed = on
        if (on) {
            // 抑制主采点时，旧台已写入但“可听时间在未来”的主帧不会真正出声，剔除避免静音后残影
            synchronized(lock) { dropFutureMainFramesLocked() }
        }
    }

    private fun dropFutureMainFramesLocked() {
        val now = SystemClock.elapsedRealtime()
        for (n in 0 until histCount) {
            val idx = (histPos - histCount + n + HIST_CAP) % HIST_CAP
            if (histSource[idx].toInt() == SRC_MAIN && histAudible[idx] > now) {
                histAudible[idx] = Long.MIN_VALUE
            }
        }
    }

    /** 按当前音频路由估算输出延迟（每次界面激活时刷新；系统硬件 + 蓝牙） */
    fun configureOutputLatency(ctx: Context) {
        runCatching {
            val am = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            // 系统输出延迟：优先未公开的 OUTPUT_LATENCY 属性，否则用 buffer 周期 + 基础混音延迟估算（默认 20ms）
            val sysMs = runCatching { am.getProperty("android.media.property.OUTPUT_LATENCY")?.toIntOrNull() }
                .getOrNull() ?: run {
                val frames = runCatching { am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() }.getOrNull() ?: 256
                val sr = runCatching { am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() }.getOrNull() ?: 48000
                maxOf(20, frames * 1000 / sr.coerceAtLeast(8000))
            }
            var bt = false
            val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            for (d in devices) {
                if (!d.isSink) continue
                val type = d.type
                if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    bt = true
                    break
                }
                if (Build.VERSION.SDK_INT >= 31 &&
                    (type == AudioDeviceInfo.TYPE_BLE_SPEAKER || type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                ) {
                    bt = true
                    break
                }
            }
            systemExtraMs = AudioFxMath.estimateOutputExtraMs(sysMs, bt)
            tapLatencyMs = AudioFxMath.estimateTapLatencyMs(sysMs, bt)
        }
    }

    /** 沙沙声（独立 AudioTrack）的可见时刻延迟：自身缓冲 + 系统额外延迟 */
    fun noiseLatencyMs(bufferMs: Int): Int = bufferMs.coerceIn(0, 300) + systemExtraMs

    private val bins = FloatArray(BINS)
    private val peak = FloatArray(BINS) { 0.22f }
    private val ring = FloatArray(FFT_N)
    private var writePos = 0
    private var pending = 0
    private var sampleRate = 44100
    private var channels = 2
    private var encoding = C.ENCODING_PCM_16BIT

    /** 可听时间历史环（按到达顺序覆盖；时间戳可能因多源延迟不同而略乱序，读取时全量扫描取最近两帧插值） */
    private val histAudible = LongArray(HIST_CAP) { Long.MIN_VALUE }
    private val histBins = FloatArray(HIST_CAP * BINS)
    private val histSource = ByteArray(HIST_CAP)
    private var histPos = 0
    private var histCount = 0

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

    /**
     * 主播放器 / 自定义过渡声（secondary=true）喂入 PCM。
     * secondary：不切换主格式、不清环形缓冲/历史，采样率不同时线性重采样到当前主采样率（只追加频谱样本）。
     */
    fun feed(
        data: ByteArray,
        size: Int,
        channels: Int,
        sampleRate: Int,
        encoding: Int,
        secondary: Boolean = false,
    ) {
        if (size <= 0 || !active) return
        synchronized(lock) {
            if (!secondary && mainTapSuppressed) return
            val monoRaw = toMono(data, size, channels, encoding)
            if (monoRaw.isEmpty()) return
            if (!secondary) {
                if (this.sampleRate != sampleRate || this.channels != channels || this.encoding != encoding) {
                    // 主格式变化：重置主 ring 与频谱值（旧峰值不压新格式），但保留共享历史环（过渡声帧不能被清空）
                    this.sampleRate = sampleRate
                    this.channels = channels
                    this.encoding = encoding
                    ring.fill(0f)
                    writePos = 0
                    pending = 0
                    bins.fill(0f)
                    peak.fill(0.22f)
                    rebuildEdges()
                    dropFutureMainFramesLocked()
                }
                pushLocked(monoRaw, tapLatencyMs, SRC_MAIN)
            } else {
                val mono = if (sampleRate != this.sampleRate && sampleRate > 0 && this.sampleRate > 0)
                    resampleLinear(monoRaw, sampleRate, this.sampleRate) else monoRaw
                pushLocked(mono, tapLatencyMs, SRC_SECONDARY)
            }
        }
    }

    /** 静态沙沙声（独立 AudioTrack）：喂入实际输出的 16-bit 单声道样本，按自身缓冲+系统延迟记可听时间 */
    fun feedNoise(data: ShortArray, count: Int, sampleRate: Int, bufferMs: Int) {
        if (count <= 0 || !active) return
        synchronized(lock) {
            val mono = FloatArray(count)
            for (i in 0 until count) mono[i] = data[i] / 32768f
            val sr = this.sampleRate.coerceAtLeast(8000)
            val frames = if (sampleRate != sr && sampleRate > 0) resampleLinear(mono, sampleRate, sr) else mono
            pushLocked(frames, noiseLatencyMs(bufferMs), SRC_NOISE)
        }
    }

    private fun resampleLinear(src: FloatArray, srIn: Int, srOut: Int): FloatArray {
        if (src.size <= 1 || srIn <= 0 || srOut <= 0 || srIn == srOut) return src
        val n = (src.size.toDouble() * srOut / srIn).toInt().coerceAtLeast(1)
        val out = FloatArray(n)
        val ratio = (src.size - 1).toDouble() / (n - 1).coerceAtLeast(1)
        for (i in 0 until n) {
            val p = i * ratio
            val lo = p.toInt().coerceIn(0, src.size - 1)
            val hi = (lo + 1).coerceAtMost(src.size - 1)
            val fr = (p - lo).toFloat()
            out[i] = src[lo] + (src[hi] - src[lo]) * fr
        }
        return out
    }

    /** 逐样本推进环形缓冲，每满 HOP 做一次 FFT 并把结果按可听时间写历史环 */
    private fun pushLocked(frames: FloatArray, leadMs: Int, source: Int) {
        val now = SystemClock.elapsedRealtime()
        val sr = sampleRate.coerceAtLeast(8000)
        var remaining = frames.size
        for (v in frames) {
            ring[writePos] = v
            writePos++
            if (writePos >= FFT_N) writePos = 0
            pending++
            remaining--
            if (pending >= HOP) {
                pending = 0
                processLocked()
                val audibleAt = now + leadMs - remaining.toLong() * 1000L / sr
                pushSnapshotLocked(audibleAt, source)
            }
        }
    }

    /** 读取当前应显示的频谱（按可听时间延迟对齐；无有效帧返回全 0） */
    fun read(out: FloatArray) {
        synchronized(lock) {
            val now = SystemClock.elapsedRealtime()
            if (histCount <= 0) {
                for (i in out.indices) out[i] = 0f
                return
            }
            // 扫描历史环：lo=<now 中最晚的一帧，hi=>now 中最早的一帧
            var loIdx = -1
            var loT = Long.MIN_VALUE
            var hiIdx = -1
            var hiT = Long.MAX_VALUE
            for (n in 0 until histCount) {
                val i = (histPos - histCount + n + HIST_CAP) % HIST_CAP
                val t = histAudible[i]
                if (t == Long.MIN_VALUE) continue // 已被剔除的旧主帧
                if (t <= now) {
                    if (t > loT) {
                        loT = t
                        loIdx = i
                    }
                } else if (t < hiT) {
                    hiT = t
                    hiIdx = i
                }
            }
            if (loIdx < 0) {
                // 延迟起始期（还没到可听时间）：静音，等待声音真正出现
                for (i in out.indices) out[i] = 0f
                return
            }
            if (now - loT > STALE_TOLERANCE_MS && hiIdx < 0) {
                for (i in out.indices) out[i] = 0f
                return
            }
            val loBase = loIdx * BINS
            if (hiIdx >= 0 && hiT > loT) {
                val frac = ((now - loT).toFloat() / (hiT - loT).toFloat()).coerceIn(0f, 1f)
                val hiBase = hiIdx * BINS
                for (i in out.indices) {
                    if (i < BINS) out[i] = histBins[loBase + i] * (1f - frac) + histBins[hiBase + i] * frac
                    else out[i] = 0f
                }
            } else {
                for (i in out.indices) out[i] = if (i < BINS) histBins[loBase + i] else 0f
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            bins.fill(0f)
            peak.fill(0.22f)
            ring.fill(0f)
            writePos = 0
            pending = 0
            resetHistoryLocked()
        }
    }

    private fun resetHistoryLocked() {
        for (i in histAudible.indices) histAudible[i] = Long.MIN_VALUE
        histSource.fill(0)
        histPos = 0
        histCount = 0
    }

    /** 主播放器 reset/seek：只重置主环形缓冲与主源未来帧（保留共享历史环中的过渡声/过去帧） */
    fun resetMainTapRing() {
        synchronized(lock) {
            ring.fill(0f)
            writePos = 0
            pending = 0
            bins.fill(0f)
            peak.fill(0.22f)
            dropFutureMainFramesLocked()
        }
    }

    private fun pushSnapshotLocked(audibleAtMs: Long, source: Int) {
        val idx = histPos
        histAudible[idx] = audibleAtMs
        histSource[idx] = source.toByte()
        val base = idx * BINS
        for (b in 0 until BINS) histBins[base + b] = bins[b]
        histPos = (idx + 1) % HIST_CAP
        if (histCount < HIST_CAP) histCount++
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

/**
 * 旁路采样处理器：把 PCM 喂给 [AudioSpectrum] 后原样透传（不改变声音）。
 * secondary=true 用于自定义过渡声播放器（只追加频谱样本，不切主格式/不清环）。
 */
@OptIn(UnstableApi::class)
class AudioTapProcessor(private val secondary: Boolean = false) : BaseAudioProcessor() {
    private var scratch = ByteArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        if (scratch.size < remaining) scratch = ByteArray(remaining)
        inputBuffer.get(scratch, 0, remaining)
        AudioSpectrum.feed(
            scratch, remaining, inputAudioFormat.channelCount, inputAudioFormat.sampleRate, inputAudioFormat.encoding,
            secondary,
        )
        // 录音旁路：只采主播放器的 PCM（音效链之后、写入 AudioTrack 之前），过渡声（secondary）不录
        if (!secondary) {
            AudioRecorder.feed(
                scratch, remaining, inputAudioFormat.channelCount, inputAudioFormat.sampleRate, inputAudioFormat.encoding,
            )
        }
        val out = replaceOutputBuffer(remaining)
        out.put(scratch, 0, remaining)
        out.flip()
    }

    override fun onReset() {
        if (!secondary) AudioSpectrum.resetMainTapRing()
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
