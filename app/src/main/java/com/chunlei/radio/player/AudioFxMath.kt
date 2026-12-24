package com.chunlei.radio.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * 纯数学部分（不依赖 Android，可单元测试）：RBJ biquad 系数、软限幅、
 * ITU-R BS.1770 K 加权预滤波 / LUFS 感知响度与 AGC 目标增益、旧 5 段 EQ 迁移。
 * 返回值统一为 FloatArray(b0, b1, b2, a1, a2)（已按 a0 归一化，DF2T 直接使用）。
 */
object AudioFxMath {
    /** 10 段/5 段可选：RBJ peaking EQ；增益 0 或频点超出 0.45×sr 时返回直通系数 */
    fun peakingCoeffs(freqHz: Float, sr: Int, q: Float, db: Int): FloatArray {
        val dbc = db.coerceIn(-12, 12)
        if (dbc == 0 || freqHz >= sr * 0.45f) return floatArrayOf(1f, 0f, 0f, 0f, 0f)
        val a = 10.0.pow(dbc / 40.0).toFloat()
        val w0 = 2.0 * PI * freqHz / sr
        val c = cos(w0).toFloat()
        val s = sin(w0).toFloat()
        val alpha = s / (2f * q)
        val a0 = 1f + alpha / a
        return floatArrayOf(
            (1f + alpha * a) / a0,
            (-2f * c) / a0,
            (1f - alpha * a) / a0,
            (-2f * c) / a0,
            (1f - alpha / a) / a0,
        )
    }

    /** RBJ low-shelf（BassBoost）；slope S 典型 0.8 */
    fun lowShelfCoeffs(freqHz: Float, sr: Int, db: Float, slope: Float = 0.8f): FloatArray {
        val f0 = min(freqHz, sr * 0.45f)
        val a = 10.0.pow(db / 40.0).toFloat()
        val w0 = 2.0 * PI * f0 / sr
        val c = cos(w0).toFloat()
        val s = sin(w0).toFloat()
        val sqrtA = sqrt(a)
        val alpha = s / 2f * sqrt((a + 1f / a) * (1f / slope - 1f) + 2f)
        val b0 = a * ((a + 1f) - (a - 1f) * c + 2f * sqrtA * alpha)
        val b1 = 2f * a * ((a - 1f) - (a + 1f) * c)
        val b2 = a * ((a + 1f) - (a - 1f) * c - 2f * sqrtA * alpha)
        val a0 = (a + 1f) + (a - 1f) * c + 2f * sqrtA * alpha
        val a1 = -2f * ((a - 1f) + (a + 1f) * c)
        val a2 = (a + 1f) + (a - 1f) * c - 2f * sqrtA * alpha
        return floatArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** 软膝限幅：低于 0.9×ceil 直通，超过部分 tanh 压缩，严格以 ceil 为上界 */
    fun softLimit(x: Float, ceil: Float): Float {
        val ax = abs(x)
        val knee = ceil * 0.9f
        if (ax <= knee) return x
        val span = (ceil - knee).coerceAtLeast(0.01f)
        val compressed = knee + span * tanh((ax - knee) / span)
        return if (x < 0f) -compressed else compressed
    }

    /**
     * ITU-R BS.1770-4 K 加权预滤波第 1 级：高频搁架（模拟原型经双线性变换，f0=1681.974Hz、G=+4dB、Q=0.7071）；
     * 按采样率重算，48kHz 下即标准表值 (1.53512, -2.69170, 1.19839, -1.69066, 0.73248)。
     */
    fun kShelfCoeffs(sr: Int): FloatArray {
        val g = 3.999843853973347
        val q = 0.7071752369554196
        val fc = 1681.974450955533
        val k = tan(PI * fc / sr)
        val vh = 10.0.pow(g / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + k / q + k * k
        return floatArrayOf(
            ((vh + vb * k / q + k * k) / a0).toFloat(),
            (2.0 * (k * k - vh) / a0).toFloat(),
            ((vh - vb * k / q + k * k) / a0).toFloat(),
            (2.0 * (k * k - 1.0) / a0).toFloat(),
            ((1.0 - k / q + k * k) / a0).toFloat(),
        )
    }

    /**
     * ITU-R BS.1770-4 K 加权预滤波第 2 级：RLB 高通（f0=38.135Hz、Q=0.5003）；
     * 48kHz 下接近标准表值 (0.995/1.0, -1.990, 0.995/1.0, -1.99005, 0.99007)（统一按 a0 归一化）。
     */
    fun kHighpassCoeffs(sr: Int): FloatArray {
        val q = 0.5003270373238773
        val fc = 38.13547087602444
        val k = tan(PI * fc / sr)
        val a0 = 1.0 + k / q + k * k
        return floatArrayOf(
            (1.0 / a0).toFloat(),
            (-2.0 / a0).toFloat(),
            (1.0 / a0).toFloat(),
            (2.0 * (k * k - 1.0) / a0).toFloat(),
            ((1.0 - k / q + k * k) / a0).toFloat(),
        )
    }

    /**
     * 各声道在 BS.1770 功率求和中的权重（结合本 App 的输出场景）：
     *  - 单声道流在 Android 上会复制到左右声道播放 → 权重 2.0，使同样单声道电平与立体声测得一致（避免单声道台被多抬 3dB）
     *  - 立体声 → 每声道 1.0
     *  - 5.1（≥6 声道，Android 顺序 FL/FR/FC/LFE/BL/BR）→ LFE(3) 0、环绕(4,5) 1.41、其余 1.0
     *  - 7.1（≥8 声道，FL/FR/FC/LFE/BL/BR/SL/SR）→ LFE(3) 0、环绕(4,5,6,7) 1.41、其余 1.0
     *  - 其它声道数按 1.0 处理
     */
    fun channelWeight(channels: Int, ch: Int): Float = when {
        channels <= 1 -> 2f
        channels >= 8 && ch in 3..7 -> if (ch == 3) 0f else 1.41f
        channels >= 6 && ch in 3..5 -> if (ch == 3) 0f else 1.41f
        else -> 1f
    }

    /**
     * 由 K 加权后各声道均方和（Σ G_i·z_i，权重见 [channelWeight]）换算感知响度 LUFS：
     * L = -0.691 + 10·log10(Σ z_i)；无有效能量返回 -Infinity。
     */
    fun lufsOf(powerSum: Float): Float {
        if (!powerSum.isFinite() || powerSum <= 1e-12f) return Float.NEGATIVE_INFINITY
        return -0.691f + 10f * log10(powerSum)
    }

    /** LUFS → K 加权功率（[lufsOf] 的逆运算；用于 BS.1770 绝对门限判定静音块） */
    fun powerForLufs(lufs: Float): Float = 10f.pow((lufs + 0.691f) / 10f)

    /** 换台淡出线性包络：第 step（1..totalSteps）步的增益，1 → 0（末步为 0） */
    fun fadeOutGain(step: Int, totalSteps: Int): Float {
        val t = totalSteps.coerceAtLeast(1)
        return (1f - step.coerceIn(0, t) / t.toFloat()).coerceIn(0f, 1f)
    }

    /** 睡眠定时最后 15 秒的音量因子：剩余 15000ms→1，0ms→0，其余线性 clamp（用于渐隐与淡出恢复基准一致） */
    fun sleepFadeFactor(remainMs: Long): Float = (remainMs / 15_000f).coerceIn(0f, 1f)

    /**
     * 频谱时间对齐：估算系统输出额外延迟（系统硬件输出 latency + 蓝牙追加约 180ms）。
     * Media3 DefaultAudioSink PCM 缓冲最小 250ms（MIN_PCM_BUFFER_DURATION_US=250000），另加这部分。
     */
    fun estimateOutputExtraMs(systemLatencyMs: Int, bluetooth: Boolean): Int =
        systemLatencyMs.coerceIn(0, 200) + if (bluetooth) 180 else 0

    /** 主播放器 PCM 采点到实际出声的延迟估算：250ms 缓冲 + 系统额外延迟 */
    fun estimateTapLatencyMs(systemLatencyMs: Int, bluetooth: Boolean): Int =
        250 + estimateOutputExtraMs(systemLatencyMs, bluetooth)

    /**
     * LUFS 版 AGC 目标增益：measured 不有限或低于/等于静音门（绝对门限 gateLufs）返回 null（冻结当前增益）；
     * 否则按 dB 差换算 10^((target - measured) / 20) 并限制在 [minGain, maxGain]。
     */
    fun gainTargetLufs(
        targetLufs: Float,
        measuredLufs: Float,
        minGain: Float,
        maxGain: Float,
        gateLufs: Float,
    ): Float? {
        if (!measuredLufs.isFinite() || measuredLufs <= gateLufs) return null
        val db = targetLufs - measuredLufs
        return 10f.pow(db / 20f).coerceIn(minGain, maxGain)
    }

    /** 旧 5 段 EQ 值按对数频率线性插值迁移到 10 段 */
    fun migrate5To10(old: IntArray, oldFreqs: IntArray, newFreqs: IntArray): IntArray {
        if (old.size < 5) return IntArray(newFreqs.size)
        val oldLog = DoubleArray(5) { ln(oldFreqs[it].coerceAtLeast(1).toDouble()) }
        return IntArray(newFreqs.size) { i ->
            val f = ln(newFreqs[i].coerceAtLeast(1).toDouble())
            val v = when {
                f <= oldLog[0] -> old[0].toDouble()
                f >= oldLog[4] -> old[4].toDouble()
                else -> {
                    var k = 0
                    while (k < 4 && f > oldLog[k + 1]) k++
                    val t = (f - oldLog[k]) / (oldLog[k + 1] - oldLog[k])
                    old[k] + (old[k + 1] - old[k]) * t
                }
            }
            v.roundToInt().coerceIn(-12, 12)
        }
    }

    /** biquad 幅频响应（用于测试/验证）：|H(e^jw)|，系数为归一化 FloatArray(b0,b1,b2,a1,a2) */
    fun magnitudeAt(coeff: FloatArray, freqHz: Float, sr: Int): Float {
        val w = 2.0 * PI * freqHz / sr
        val c1 = cos(w)
        val s1 = sin(-w)
        val c2 = cos(2 * w)
        val s2 = sin(-2 * w)
        val b0 = coeff[0].toDouble()
        val b1 = coeff[1].toDouble()
        val b2 = coeff[2].toDouble()
        val a1 = coeff[3].toDouble()
        val a2 = coeff[4].toDouble()
        // H = (b0 + b1 z^-1 + b2 z^-2) / (1 + a1 z^-1 + a2 z^-2)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = b1 * s1 + b2 * s2
        val dr = 1.0 + a1 * c1 + a2 * c2
        val di = a1 * s1 + a2 * s2
        val num = sqrt(nr * nr + ni * ni)
        val den = sqrt(dr * dr + di * di).coerceAtLeast(1e-9)
        return (num / den).toFloat()
    }
}
