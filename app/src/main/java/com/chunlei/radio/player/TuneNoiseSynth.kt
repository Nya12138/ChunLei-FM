package com.chunlei.radio.player

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 「收音机调频沙沙声」纯 DSP（无 Android 依赖，可 JVM 单测）：
 *  - 带通白噪（4kHz 低通 − 180Hz 低通）+ 约 1.7Hz 慢速幅度起伏 + 稀疏随机静电爆点；
 *  - 输出 16-bit 单声道样本：幅度 = 基准 × 包络 gain（逐样本线性变化，用于淡入/淡出）× 应用音量 volScale。
 */
class TuneNoiseSynth(seed: Int = 0x5A17) {
    private val rnd = Random(seed)
    private var lpHi = 0f
    private var lpLo = 0f
    private var phase = 0.0
    private var popEnv = 0f
    private var popSign = 1f

    /**
     * 生成 count 个 16-bit 样本写入 out（out.size ≥ count）。
     * @param gainStart 起始包络（0..1）
     * @param gainStep 每样本包络增量（>0 淡入、<0 淡出、0 恒定；自动 clamp 0..1）
     * @param volScale 应用音量（0..1）
     */
    fun render(out: ShortArray, count: Int, gainStart: Float, gainStep: Float, volScale: Float) {
        val v = NOISE_GAIN * volScale.coerceIn(0f, 1f)
        var g = gainStart.coerceIn(0f, 1f)
        for (i in 0 until count) {
            val white = rnd.nextFloat() * 2f - 1f
            lpHi += (white - lpHi) * HI_ALPHA
            lpLo += (white - lpLo) * LO_ALPHA
            var s = lpHi - lpLo
            phase += TWO_PI * FLUTTER_HZ / SR
            if (phase > TWO_PI) phase -= TWO_PI
            s *= (0.78f + 0.22f * sin(phase).toFloat())
            if (rnd.nextFloat() < POP_RATE) {
                popEnv = 0.35f
                popSign = if (rnd.nextBoolean()) 1f else -1f
            }
            popEnv *= POP_DECAY
            val sample = (s + popEnv * popSign * 0.25f) * v * g
            out[i] = (sample.coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            g = (g + gainStep).coerceIn(0f, 1f)
        }
    }

    companion object {
        const val SR = 44100
        /** 基准幅度：约比电台节目轻 6~8 dB，明显可闻但不盖过节目；再乘应用音量 */
        const val NOISE_GAIN = 0.32f
        private const val TWO_PI = 2.0 * PI
        private const val FLUTTER_HZ = 1.7
        private const val HI_ALPHA = 0.40f
        private const val LO_ALPHA = 0.025f
        private const val POP_RATE = 0.0007f
        private const val POP_DECAY = 0.985f
    }
}
