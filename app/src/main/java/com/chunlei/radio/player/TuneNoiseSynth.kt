package com.chunlei.radio.player

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 「收音机调频沙沙声」纯 DSP（无 Android 依赖，可 JVM 单测）：
 *  - 带通白噪（4kHz 低通 − 180Hz 低通）+ 约 1.7Hz 慢速幅度起伏（深度可调）+ 稀疏随机静电爆点；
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
     * @param flutterDepth 起伏深度 d（0..0.45）：幅度乘子 = (1 - d) + d·sin，范围 1-2d ~ 1.0
     */
    fun render(
        out: ShortArray,
        count: Int,
        gainStart: Float,
        gainStep: Float,
        volScale: Float,
        flutterDepth: Float = DEFAULT_FLUTTER_DEPTH,
    ) {
        val v = NOISE_GAIN * volScale.coerceIn(0f, 1f)
        val fd = flutterDepth.coerceIn(0f, MAX_FLUTTER_DEPTH)
        var g = gainStart.coerceIn(0f, 1f)
        for (i in 0 until count) {
            val white = rnd.nextFloat() * 2f - 1f
            lpHi += (white - lpHi) * HI_ALPHA
            lpLo += (white - lpLo) * LO_ALPHA
            var s = lpHi - lpLo
            phase += TWO_PI * FLUTTER_HZ / SR
            if (phase > TWO_PI) phase -= TWO_PI
            // 起伏感深度可调：0=平稳；d 越大起伏越明显（幅度范围 1-2d ~ 1.0，d≤0.45 不出现完全断音）
            s *= ((1f - fd) + fd * sin(phase).toFloat())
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
        /** 基准幅度：约比电台节目轻 6~8 dB，明显可闻但不盖过节目；再乘沙沙大小标定与应用总音量 */
        const val NOISE_GAIN = 0.32f
        /**
         * 沙沙大小标定跨度：滑块 100% 对应原设计基准的 30%（50% = 原 15%，即用户认可的正常沙沙音量）；
         * 实际输出 = NOISE_GAIN × LEVEL_SPAN × 滑块百分比 × 应用总音量（再乘系统媒体音量）
         */
        const val LEVEL_SPAN = 0.30f

        /** 滑块百分比（0..1）→ 实际噪声电平系数（50% → 0.15） */
        fun calibratedLevel(pct: Float): Float = pct.coerceIn(0f, 1f) * LEVEL_SPAN

        /**
         * 起伏感滑块百分比（0..1）→ 起伏深度 d：幅度 = (1 - d) + d·sin，范围 1-2d ~ 1.0；
         * 100% = d 0.45（约 0.1~1.0 明显起伏，不出现完全断音）；默认滑块 50% → d 0.225（约 0.55~1.0，接近初版手感）
         */
        const val FLUTTER_SPAN = 0.45f
        const val DEFAULT_FLUTTER_DEPTH = 0.225f
        const val MAX_FLUTTER_DEPTH = 0.45f

        fun calibratedFlutter(pct: Float): Float = pct.coerceIn(0f, 1f) * FLUTTER_SPAN
        private const val TWO_PI = 2.0 * PI
        private const val FLUTTER_HZ = 1.7
        private const val HI_ALPHA = 0.40f
        private const val LO_ALPHA = 0.025f
        private const val POP_RATE = 0.0007f
        private const val POP_DECAY = 0.985f
    }
}
