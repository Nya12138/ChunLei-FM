package com.chunlei.radio.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 纯数学部分（不依赖 Android，可单元测试）：RBJ biquad 系数、软限幅、AGC 目标增益、旧 5 段 EQ 迁移。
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

    /** AGC 目标增益：低于静音门返回 null（冻结当前增益），否则 target/rms 限幅 [minGain, maxGain] */
    fun gainTarget(targetRms: Float, rms: Float, minGain: Float, maxGain: Float, gateRms: Float): Float? {
        if (!rms.isFinite() || rms <= gateRms) return null
        return (targetRms / rms).coerceIn(minGain, maxGain)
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
