package com.chunlei.radio.player

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.roundToInt

/**
 * WAV（RIFF/WAVE，16-bit PCM）文件头构造与解析 + 解码后 PCM 采样格式转换。
 * 纯 Kotlin（无 Android / Media3 依赖），可 JVM 单测；由 [AudioRecorder] 在录制写线程里使用：
 *  - [WavHeader.build]：写 44 字节标准头（RIFF + fmt + data）；录制过程中每 ~1 秒用最新 dataBytes 回填一次，
 *    这样即使进程被强杀，文件也能按实际长度恢复出可播放的 WAV；
 *  - [WavHeader.durationMs]：扫描已有录音时从文件头推算时长（声明长度为 0 或大于实际文件时按实际文件长度兜底）；
 *  - [PcmConvert.toPcm16]：把旁路采到的 PCM（16-bit / 8-bit / float 小端）统一转成 16-bit 小端；
 *  - [PcmChannels] / [PcmResampler]：录音设置里的声道转换与采样率转换（44.1k ↔ 48k 等）。
 */
object WavHeader {
    const val SIZE = 44
    private const val AUDIO_FORMAT_PCM = 1
    private const val BITS_PER_SAMPLE = 16
    /** RIFF 的 32 位长度字段上限内允许的最大 data 长度（预留 rest-of-header 36 字节） */
    private const val MAX_DATA_BYTES = 0xFFFFFFFFL - 36L

    /** 组装 44 字节标准 WAV 头（RIFF + fmt + data），dataBytes 为 PCM 数据长度（不含头） */
    fun build(sampleRate: Int, channels: Int, dataBytes: Long): ByteArray {
        val sr = sampleRate.coerceAtLeast(8000)
        val ch = channels.coerceAtLeast(1)
        val data = dataBytes.coerceIn(0L, MAX_DATA_BYTES)
        val blockAlign = ch * BITS_PER_SAMPLE / 8
        val byteRate = sr * blockAlign
        val out = ByteArray(SIZE)
        putAscii(out, 0, "RIFF")
        putU32(out, 4, 36L + data)
        putAscii(out, 8, "WAVE")
        putAscii(out, 12, "fmt ")
        putU32(out, 16, 16L)
        putU16(out, 20, AUDIO_FORMAT_PCM)
        putU16(out, 22, ch)
        putU32(out, 24, sr.toLong())
        putU32(out, 28, byteRate.toLong())
        putU16(out, 32, blockAlign)
        putU16(out, 34, BITS_PER_SAMPLE)
        putAscii(out, 36, "data")
        putU32(out, 40, data)
        return out
    }

    /** 从 44 字节头解析出的格式信息 */
    data class WavInfo(val sampleRate: Int, val channels: Int, val durationMs: Long)

    /**
     * 从文件头（至少 44 字节）与文件实际长度推算时长（ms）；不是本应用写出的 WAV 返回 0。
     * 头部声明的 data 长度为 0（异常退出未回填）或大于实际文件（写了一半）时，改用实际文件长度兜底。
     */
    fun durationMs(header: ByteArray, fileSize: Long): Long {
        if (!isValid(header)) return 0L
        val byteRate = getU32(header, 28)
        if (byteRate <= 0L) return 0L
        val declared = getU32(header, 40)
        val actual = (fileSize - SIZE).coerceAtLeast(0L)
        val data = when {
            declared <= 0L -> actual
            declared > actual -> actual // 截断文件（写到一半退出）：按实际字节数
            else -> declared
        }
        return data * 1000L / byteRate
    }

    /**
     * 解析采样率/声道/时长；不是本应用写出的 16-bit PCM WAV 返回 null。
     * 额外校验 fmt 段：长度 16、audioFormat=1（PCM）、16-bit、blockAlign/byteRate 与采样率/声道一致
     * （避免把 24-bit/float 等同布局 WAV 当成 16-bit 推算时长）。
     */
    fun info(header: ByteArray, fileSize: Long): WavInfo? {
        if (!isValid(header)) return null
        if (getU32(header, 16) != 16L) return null
        if (getU16(header, 20) != AUDIO_FORMAT_PCM) return null
        if (getU16(header, 34) != BITS_PER_SAMPLE) return null
        val sr = getU32(header, 24)
        val ch = getU16(header, 22)
        if (sr <= 0L || sr > 384_000L || ch <= 0 || ch > 16) return null
        val blockAlign = ch * BITS_PER_SAMPLE / 8
        if (getU16(header, 32) != blockAlign) return null
        if (getU32(header, 28) != sr * blockAlign) return null
        return WavInfo(sampleRate = sr.toInt(), channels = ch, durationMs = durationMs(header, fileSize))
    }

    private fun isValid(header: ByteArray): Boolean =
        header.size >= SIZE &&
            matchAscii(header, 0, "RIFF") && matchAscii(header, 8, "WAVE") &&
            matchAscii(header, 12, "fmt ") && matchAscii(header, 36, "data")

    private fun putAscii(out: ByteArray, off: Int, s: String) {
        for (i in s.indices) out[off + i] = s[i].code.toByte()
    }

    private fun putU16(out: ByteArray, off: Int, v: Int) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun putU32(out: ByteArray, off: Int, v: Long) {
        out[off] = (v and 0xFF).toByte()
        out[off + 1] = ((v ushr 8) and 0xFF).toByte()
        out[off + 2] = ((v ushr 16) and 0xFF).toByte()
        out[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun getU32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun getU16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun matchAscii(b: ByteArray, off: Int, s: String): Boolean {
        for (i in s.indices) if (b[off + i] != s[i].code.toByte()) return false
        return true
    }
}

/**
 * 边录边写的 WAV 文件（纯 java.io，可 JVM 单测）：打开时先占位 44 字节头；首次拿到 PCM 后按采样率/声道回填头，
 * 之后逐块追加 16-bit 小端 PCM；[flushHeader] 可在录制中反复调用把最新数据长度写回头部（异常退出后仍可按实际长度恢复）。
 */
class WavFile(private val file: File) {
    private var raf: RandomAccessFile? = null

    /** 已写入的 PCM 数据字节数（不含 44 字节头） */
    var dataBytes: Long = 0L
        private set

    /** 创建/清空文件并占位 44 字节头；失败返回 false（异常时显式关闭已打开的句柄，避免 fd 泄漏） */
    fun open(): Boolean {
        close()
        var f: RandomAccessFile? = null
        return try {
            f = RandomAccessFile(file, "rw")
            f.setLength(0)
            f.write(ByteArray(WavHeader.SIZE))
            raf = f
            true
        } catch (t: Throwable) {
            runCatching { f?.close() }
            raf = null
            false
        }
    }

    /** 追加一块 16-bit 小端 PCM（写在 data 区末尾）；未打开或写失败返回 false */
    fun writePcm16(pcm: ByteArray): Boolean = runCatching {
        val f = raf ?: return false
        if (pcm.isEmpty()) return true
        f.seek(WavHeader.SIZE.toLong() + dataBytes)
        f.write(pcm)
        dataBytes += pcm.size
        true
    }.getOrElse { false }

    /** 按当前采样率/声道/数据长度回填 44 字节头，并把读写位置回到 data 区末尾 */
    fun flushHeader(sampleRate: Int, channels: Int): Boolean = runCatching {
        val f = raf ?: return false
        f.seek(0)
        f.write(WavHeader.build(sampleRate, channels, dataBytes))
        f.seek(WavHeader.SIZE.toLong() + dataBytes)
        true
    }.getOrElse { false }

    /** 文件当前长度（含 44 字节头） */
    fun fileSize(): Long = runCatching { file.length() }.getOrDefault(0L)

    fun close() {
        runCatching { raf?.close() }
        raf = null
    }
}

/**
 * 解码后 PCM → 16-bit 小端 PCM（录制文件统一 16-bit）。
 * 编码号与 Media3 `C.ENCODING_PCM_*` 一致：16BIT=2 / 8BIT=3 / FLOAT=4（见 [AudioTapProcessor] 传入的 inputAudioFormat.encoding）。
 * 不支持的编码（24/32-bit 大端等，正常不会出现在主旁路）返回 null，由录制写线程判定为格式问题并自动收尾。
 */
object PcmConvert {
    const val ENC_PCM_16BIT = 2
    const val ENC_PCM_8BIT = 3
    const val ENC_PCM_FLOAT = 4

    fun isSupported(encoding: Int): Boolean =
        encoding == ENC_PCM_16BIT || encoding == ENC_PCM_8BIT || encoding == ENC_PCM_FLOAT

    /** 转换为 16-bit 小端样本；不支持的编码返回 null；size 不是整帧时的尾部字节会被截掉 */
    fun toPcm16(src: ByteArray, size: Int, encoding: Int): ByteArray? {
        val n = size.coerceAtMost(src.size).coerceAtLeast(0)
        return when (encoding) {
            ENC_PCM_16BIT -> {
                val bytes = n - (n % 2) // 16-bit 样本 2 字节对齐
                if (bytes <= 0) ByteArray(0) else src.copyOfRange(0, bytes)
            }
            ENC_PCM_8BIT -> {
                val out = ByteArray(n * 2)
                var p = 0
                for (i in 0 until n) {
                    val s = ((src[i].toInt() and 0xFF) - 128) * 256 // 无符号 8-bit → 有符号 16-bit 高字节
                    out[p++] = (s and 0xFF).toByte()
                    out[p++] = ((s shr 8) and 0xFF).toByte()
                }
                out
            }
            ENC_PCM_FLOAT -> {
                val frames = n / 4
                val out = ByteArray(frames * 2) // 每个 4 字节浮点样本 → 1 个 16-bit 样本（2 字节）
                var p = 0
                for (i in 0 until frames) {
                    val o = i * 4
                    val bits = (src[o].toLong() and 0xFF) or
                        ((src[o + 1].toLong() and 0xFF) shl 8) or
                        ((src[o + 2].toLong() and 0xFF) shl 16) or
                        ((src[o + 3].toLong() and 0xFF) shl 24)
                    val f = java.lang.Float.intBitsToFloat(bits.toInt())
                    val cl = if (f.isNaN()) 0f else f.coerceIn(-1f, 1f)
                    val s = (cl * 32767f).roundToInt().coerceIn(-32768, 32767)
                    out[p++] = (s and 0xFF).toByte()
                    out[p++] = ((s shr 8) and 0xFF).toByte()
                }
                out
            }
            else -> null
        }
    }
}

/**
 * 16-bit 小端交错 PCM 声道转换（录制设置里的 立体声 / 单声道）：
 *  - 目标 1：所有声道求均值（四舍五入）；目标 2：源 1 → 左右复制，源 2 原样，源 >2 取前两路（前 L/R）；
 *  - srcCh == dstCh 时直接返回同一数组（零拷贝）。
 */
object PcmChannels {
    fun convert(pcm: ByteArray, srcCh: Int, dstCh: Int): ByteArray {
        val sc = srcCh.coerceAtLeast(1)
        val dc = dstCh.coerceIn(1, 2)
        if (sc == dc) return pcm
        val frameBytes = sc * 2
        val frames = pcm.size / frameBytes
        if (frames <= 0) return ByteArray(0)
        val out = ByteArray(frames * dc * 2)
        var ip = 0
        var op = 0
        if (dc == 1) {
            for (f in 0 until frames) {
                var sum = 0
                for (c in 0 until sc) {
                    sum += readI16(pcm, ip)
                    ip += 2
                }
                writeI16(out, op, Math.round(sum.toDouble() / sc).toInt().coerceIn(-32768, 32767))
                op += 2
            }
        } else {
            for (f in 0 until frames) {
                if (sc == 1) {
                    val v = readI16(pcm, ip)
                    writeI16(out, op, v)
                    writeI16(out, op + 2, v)
                } else {
                    writeI16(out, op, readI16(pcm, ip))
                    writeI16(out, op + 2, readI16(pcm, ip + 2))
                }
                ip += frameBytes
                op += 4
            }
        }
        return out
    }

    private fun readI16(b: ByteArray, off: Int): Int {
        val lo = b[off].toInt() and 0xFF
        val hi = b[off + 1].toInt()
        return ((hi shl 8) or lo).toShort().toInt()
    }

    private fun writeI16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v shr 8) and 0xFF).toByte()
    }
}

/**
 * 16-bit 交错 PCM 流式重采样（Blackman 窗 sinc 多相 FIR：16 抽头 × 64+1 相位表，相位间线性插值）：
 * 用于录制设置里用户指定采样率（44.1k / 48k）与音频流原始采样率不同时的转换（纯 Kotlin，可 JVM 单测）。
 *  - [process] 可多次喂入任意整帧长度的 PCM，返回本次可产出的重采样 PCM（内部有约半窗延迟）；
 *  - [flush] 结束时补零尾，并按「总输出帧数 = round(输入帧数 × 输出采样率 / 输入采样率)」产出剩余样本，保证时长不变；
 *  - 分块流式处理与一次性喂入结果逐字节一致。
 */
class PcmResampler(private val inRate: Int, private val outRate: Int, private val channels: Int) {
    private val taps = 16
    private val half = taps / 2
    private val phases = 64
    private val table: Array<FloatArray>
    private var buf: ShortArray
    private var bufStartFrame = 0L
    private var bufFrames = 0
    private var receivedFrames = 0L
    private var outIndex = 0L
    private var flushed = false

    init {
        require(inRate > 0 && outRate > 0 && channels in 1..2) { "invalid resampler params" }
        val cutoff = if (outRate < inRate) outRate.toDouble() / inRate else 1.0
        table = Array(phases + 1) { ph ->
            val frac = ph.toDouble() / phases
            val w = FloatArray(taps)
            var sum = 0.0
            for (t in 0 until taps) {
                val x = (t - half + 1) - frac
                val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0
                else kotlin.math.sin(Math.PI * cutoff * x) / (Math.PI * cutoff * x)
                val win = if (kotlin.math.abs(x) <= half)
                    0.42 + 0.5 * kotlin.math.cos(Math.PI * x / half) + 0.08 * kotlin.math.cos(2 * Math.PI * x / half)
                else 0.0
                val v = cutoff * sinc * win
                w[t] = v.toFloat()
                sum += v
            }
            if (sum != 0.0) for (t in 0 until taps) w[t] = (w[t] / sum).toFloat()
            w
        }
        buf = ShortArray(4096 * channels)
    }

    fun process(pcm: ByteArray): ByteArray {
        if (flushed || pcm.size < channels * 2) return ByteArray(0)
        val frames = pcm.size / (channels * 2)
        append(pcm, frames)
        return produce(flush = false)
    }

    fun flush(): ByteArray {
        if (flushed) return ByteArray(0)
        flushed = true
        return produce(flush = true)
    }

    private fun append(pcm: ByteArray, frames: Int) {
        val capFrames = buf.size / channels
        if (bufFrames + frames > capFrames) {
            compact()
            if (bufFrames + frames > buf.size / channels) {
                val newCap = maxOf(bufFrames + frames, (buf.size / channels) * 2, 2048)
                buf = buf.copyOf(newCap * channels)
            }
        }
        var o = bufFrames * channels
        var p = 0
        val n = frames * channels
        while (p < n) {
            val lo = pcm[p * 2].toInt() and 0xFF
            val hi = pcm[p * 2 + 1].toInt() and 0xFF
            buf[o++] = ((hi shl 8) or lo).toShort()
            p++
        }
        bufFrames += frames
        receivedFrames += frames
    }

    /** 丢弃后续输出不再需要的旧输入帧（同时把剩余帧前移） */
    private fun compact() {
        val nextCenter = (outIndex * inRate) / outRate
        val keepFrom = (nextCenter - half + 1).coerceAtLeast(0L)
        val drop = (keepFrom - bufStartFrame).toInt().coerceIn(0, bufFrames)
        if (drop <= 0) return
        val remain = bufFrames - drop
        if (remain > 0) System.arraycopy(buf, drop * channels, buf, 0, remain * channels)
        bufStartFrame += drop
        bufFrames = remain
    }

    private fun produce(flush: Boolean): ByteArray {
        val totalOut = if (flush) (receivedFrames * outRate + inRate / 2) / inRate else Long.MAX_VALUE
        var out = ShortArray((bufFrames + 8).coerceAtLeast(16) * channels)
        var outFrames = 0
        while (true) {
            if (flush && outIndex >= totalOut) break
            val num = outIndex * inRate
            val center = num / outRate
            if (!flush && center + half > receivedFrames - 1) break
            val frac = (num % outRate).toDouble() / outRate
            val phaseF = frac * phases
            val ph0 = phaseF.toInt().coerceIn(0, phases)
            val ph1 = (ph0 + 1).coerceAtMost(phases)
            val fr = (phaseF - ph0).toFloat().coerceIn(0f, 1f)
            val w0 = table[ph0]
            val w1 = table[ph1]
            val relCenter = (center - bufStartFrame).toInt()
            if (outFrames * channels + channels > out.size) out = out.copyOf(out.size * 2)
            for (c in 0 until channels) {
                var acc = 0f
                for (t in 0 until taps) {
                    val rel = relCenter + (t - half + 1)
                    if (rel in 0 until bufFrames) {
                        val w = w0[t] + (w1[t] - w0[t]) * fr
                        acc += w * buf[rel * channels + c].toFloat()
                    }
                }
                out[outFrames * channels + c] = Math.round(acc).toInt().coerceIn(-32768, 32767).toShort()
            }
            outFrames++
            outIndex++
        }
        if (!flush) compact()
        val bytes = ByteArray(outFrames * channels * 2)
        var p = 0
        val n = outFrames * channels
        for (i in 0 until n) {
            val v = out[i].toInt()
            bytes[p++] = (v and 0xFF).toByte()
            bytes[p++] = ((v shr 8) and 0xFF).toByte()
        }
        return bytes
    }
}
