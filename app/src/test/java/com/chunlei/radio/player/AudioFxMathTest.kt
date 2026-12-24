package com.chunlei.radio.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/** 音效 / 响度 DSP 纯数学单测（不依赖设备/Android 运行时）：RBJ 系数、软限幅、BS.1770 K 加权与 LUFS AGC、旧 5→10 段迁移 */
class AudioFxMathTest {
    @Test
    fun peakingBoostHasExpectedCenterGain() {
        val coeff = AudioFxMath.peakingCoeffs(1000f, 48000, 1.4f, 6)
        val mag = AudioFxMath.magnitudeAt(coeff, 1000f, 48000)
        val expected = 10.0.pow(6.0 / 20.0).toFloat() // +6 dB 线性
        assertEquals(expected, mag, 0.08f)
    }

    @Test
    fun peakingCutHasExpectedCenterGain() {
        val coeff = AudioFxMath.peakingCoeffs(250f, 44100, 1.4f, -9)
        val mag = AudioFxMath.magnitudeAt(coeff, 250f, 44100)
        val expected = 10.0.pow(-9.0 / 20.0).toFloat()
        assertEquals(expected, mag, 0.05f)
    }

    @Test
    fun peakingZeroAndAboveNyquistAreIdentity() {
        val zero = AudioFxMath.peakingCoeffs(1000f, 44100, 1.4f, 0)
        assertEquals(1f, zero[0], 0f)
        assertEquals(0f, zero[1], 0f)
        val tooHigh = AudioFxMath.peakingCoeffs(16000f, 16000, 1.4f, 12)
        assertEquals(1f, tooHigh[0], 0f)
        assertEquals(0f, tooHigh[4], 0f)
    }

    @Test
    fun lowShelfBoostsLowFreqAndLeavesHighFreq() {
        val coeff = AudioFxMath.lowShelfCoeffs(90f, 48000, 6f)
        val low = AudioFxMath.magnitudeAt(coeff, 20f, 48000)
        val high = AudioFxMath.magnitudeAt(coeff, 8000f, 48000)
        assertEquals(10.0.pow(6.0 / 20.0).toFloat(), low, 0.15f)
        assertEquals(1.0f, high, 0.12f)
    }

    @Test
    fun softLimitRespectsCeilingMonotonicAndPassesLowLevel() {
        val ceil = 0.95f
        var prev = -10f
        for (i in -100..100) {
            val x = i / 10f
            val y = AudioFxMath.softLimit(x, ceil)
            assertTrue("|y|<=ceil at x=$x got $y", abs(y) <= ceil + 1e-5f)
            assertTrue("monotonic at x=$x prev=$prev y=$y", y >= prev - 1e-6f)
            if (abs(x) <= ceil * 0.9f) assertEquals(x, y, 0f)
            prev = y
        }
        // 极大输入仍严格不超过 ceiling
        assertTrue(AudioFxMath.softLimit(100f, ceil) <= ceil + 1e-5f)
        assertTrue(AudioFxMath.softLimit(-100f, ceil) >= -ceil - 1e-5f)
    }

    @Test
    fun kWeightingCoeffsAt48kMatchBs1770() {
        val sh = AudioFxMath.kShelfCoeffs(48000)
        // ITU-R BS.1770-4 表 1/2（48kHz）：搁架级
        assertEquals(1.5351248596f, sh[0], 2e-4f)
        assertEquals(-2.6916961894f, sh[1], 2e-4f)
        assertEquals(1.1983928109f, sh[2], 2e-4f)
        assertEquals(-1.6906592932f, sh[3], 2e-4f)
        assertEquals(0.7324807742f, sh[4], 2e-4f)
        val hp = AudioFxMath.kHighpassCoeffs(48000)
        // RLB 高通级（按 a0 归一化；标准表 b0/b1/b2 近似 1/-2/1）
        assertEquals(0.9950299263f, hp[0], 2e-4f)
        assertEquals(-1.9900598526f, hp[1], 2e-4f)
        assertEquals(0.9950299263f, hp[2], 2e-4f)
        assertEquals(-1.9900474548f, hp[3], 2e-4f)
        assertEquals(0.9900722504f, hp[4], 2e-4f)
    }

    @Test
    fun kWeightingMagnitudeMatchesReferenceCurve() {
        val sr = 48000
        val sh = AudioFxMath.kShelfCoeffs(sr)
        val hp = AudioFxMath.kHighpassCoeffs(sr)
        fun gainDb(f: Float): Float =
            20f * kotlin.math.log10(AudioFxMath.magnitudeAt(sh, f, sr) * AudioFxMath.magnitudeAt(hp, f, sr))
        // 参考：1kHz ≈ +0.65dB；10kHz ≈ +4.0dB；20Hz（高频搁架 0dB + RLB 高通）≈ -13.3dB
        assertEquals(0.654f, gainDb(1000f), 0.12f)
        assertEquals(4.0f, gainDb(10000f), 0.25f)
        assertEquals(-13.3f, gainDb(20f), 0.5f)
        // 44.1kHz 下 10kHz 仍是 +4dB 左右（系数按采样率自适应）
        val sh44 = AudioFxMath.kShelfCoeffs(44100)
        val hp44 = AudioFxMath.kHighpassCoeffs(44100)
        val g44 = 20f * kotlin.math.log10(AudioFxMath.magnitudeAt(sh44, 10000f, 44100) * AudioFxMath.magnitudeAt(hp44, 10000f, 44100))
        assertEquals(4.0f, g44, 0.25f)
    }

    @Test
    fun lufsReferenceSineAndSilence() {
        // BS.1770 参考：997Hz、峰值 0.1（-20dBFS）立体声双声道正弦 ≈ -20.0 LUFS
        val sr = 48000
        val kMag = AudioFxMath.magnitudeAt(AudioFxMath.kShelfCoeffs(sr), 997f, sr) *
            AudioFxMath.magnitudeAt(AudioFxMath.kHighpassCoeffs(sr), 997f, sr)
        val ms = 0.1f * 0.1f / 2f // 每声道均方
        val lufs = AudioFxMath.lufsOf(2f * ms * kMag * kMag)
        assertEquals(-20.04f, lufs, 0.2f)
        // 静音/零能量 → -Infinity
        assertEquals(Float.NEGATIVE_INFINITY, AudioFxMath.lufsOf(0f))
        assertEquals(Float.NEGATIVE_INFINITY, AudioFxMath.lufsOf(-1f))
        assertEquals(Float.NEGATIVE_INFINITY, AudioFxMath.lufsOf(Float.NaN))
        // powerForLufs 与 lufsOf 互逆（用于 -70 LUFS 静音块绝对门判定）
        assertEquals(-70f, AudioFxMath.lufsOf(AudioFxMath.powerForLufs(-70f)), 1e-3f)
        assertEquals(-20f, AudioFxMath.lufsOf(AudioFxMath.powerForLufs(-20f)), 1e-3f)
    }

    @Test
    fun gainTargetLufsUsesDbDifferenceGateAndClamps() {
        val gate = AudioLoudness.GATE_LUFS
        val target = -15f
        // 门限以下/等于门限/非有限 → null（冻结当前增益）
        assertNull(AudioFxMath.gainTargetLufs(target, -60f, 0.35f, 3.2f, gate))
        assertNull(AudioFxMath.gainTargetLufs(target, gate, 0.35f, 3.2f, gate))
        assertNull(AudioFxMath.gainTargetLufs(target, Float.NEGATIVE_INFINITY, 0.35f, 3.2f, gate))
        assertNull(AudioFxMath.gainTargetLufs(target, Float.POSITIVE_INFINITY, 0.35f, 3.2f, gate))
        assertNull(AudioFxMath.gainTargetLufs(target, Float.NaN, 0.35f, 3.2f, gate))
        // 目标 -15、实测 -25 → +10dB 增益
        val quiet = AudioFxMath.gainTargetLufs(target, -25f, 0.35f, 3.2f, gate)
        assertNotNull(quiet)
        assertEquals(3.16228f, quiet!!, 1e-3f)
        // 太安静 → 被 maxGain 限制；太响 → 被 minGain 限制
        assertEquals(3.2f, AudioFxMath.gainTargetLufs(target, -40f, 0.35f, 3.2f, gate)!!, 1e-4f)
        assertEquals(0.35f, AudioFxMath.gainTargetLufs(target, -5f, 0.35f, 3.2f, gate)!!, 1e-4f)
        // 恰好命中目标 → 1.0
        assertEquals(1f, AudioFxMath.gainTargetLufs(target, target, 0.35f, 3.2f, gate)!!, 1e-4f)
    }

    @Test
    fun productionLoudnessConfigsAndGateMatchDesign() {
        // 三档目标 LUFS（与旧 RMS 目标约 -16.2/-15.1/-14.1 LUFS 基本持平）
        assertEquals(-16f, AudioLoudness.config(AudioLoudness.LEVEL_SOFT).targetLufs, 0f)
        assertEquals(-15f, AudioLoudness.config(AudioLoudness.LEVEL_STD).targetLufs, 0f)
        assertEquals(-14f, AudioLoudness.config(AudioLoudness.LEVEL_STRONG).targetLufs, 0f)
        // 三档增益范围/速度沿用旧设计
        assertEquals(2.0f, AudioLoudness.config(0).maxGain, 0f)
        assertEquals(3.2f, AudioLoudness.config(1).maxGain, 0f)
        assertEquals(4.0f, AudioLoudness.config(2).maxGain, 0f)
        // 绝对静音门 -41 LUFS：恰好等于门限时冻结增益
        assertEquals(-41f, AudioLoudness.GATE_LUFS, 0f)
        assertNull(
            AudioFxMath.gainTargetLufs(-15f, AudioLoudness.GATE_LUFS, 0.35f, 3.2f, AudioLoudness.GATE_LUFS)
        )
    }

    @Test
    fun channelWeightTreatsMonoAsDualMonoAndUsesSurroundWeights() {
        // 单声道按左右双声道复制播放计权 ×2：同电平单声道与立体声测得的功率一致（避免单声道台被多抬 3dB）
        assertEquals(2f, AudioFxMath.channelWeight(1, 0), 0f)
        assertEquals(1f, AudioFxMath.channelWeight(2, 0), 0f)
        assertEquals(1f, AudioFxMath.channelWeight(2, 1), 0f)
        val ms = 0.005f
        // 功率 = Σ(权重 × 该声道均方)：单声道 1 个声道 × 权重 2 与立体声 2 声道 × 权重 1 相等
        val monoPower = ms * AudioFxMath.channelWeight(1, 0)
        val stereoPower = 2f * ms * AudioFxMath.channelWeight(2, 0)
        assertEquals(stereoPower, monoPower, 1e-6f)
        // 5.1（Android 顺序 FL/FR/FC/LFE/BL/BR）：LFE 不计、环绕 1.41、其余 1.0
        assertEquals(1f, AudioFxMath.channelWeight(6, 0), 0f)
        assertEquals(1f, AudioFxMath.channelWeight(6, 2), 0f)
        assertEquals(0f, AudioFxMath.channelWeight(6, 3), 0f)
        assertEquals(1.41f, AudioFxMath.channelWeight(6, 4), 1e-4f)
        assertEquals(1.41f, AudioFxMath.channelWeight(6, 5), 1e-4f)
        // 7.1（8 声道，FL/FR/FC/LFE/BL/BR/SL/SR）：侧环绕 6,7 也取 1.41
        assertEquals(1f, AudioFxMath.channelWeight(8, 0), 0f)
        assertEquals(0f, AudioFxMath.channelWeight(8, 3), 0f)
        assertEquals(1.41f, AudioFxMath.channelWeight(8, 4), 1e-4f)
        assertEquals(1.41f, AudioFxMath.channelWeight(8, 6), 1e-4f)
        assertEquals(1.41f, AudioFxMath.channelWeight(8, 7), 1e-4f)
    }

    @Test
    fun fadeOutAndSleepFadeCurvesAreLinearAndClamped() {
        // 换台淡出：step 1..total → 1→0 线性；越界/非法值 clamp
        assertEquals(1f, AudioFxMath.fadeOutGain(0, 12), 1e-6f)
        assertEquals(0.5f, AudioFxMath.fadeOutGain(6, 12), 1e-6f)
        assertEquals(0f, AudioFxMath.fadeOutGain(12, 12), 1e-6f)
        assertEquals(0f, AudioFxMath.fadeOutGain(99, 12), 0f)
        assertEquals(1f, AudioFxMath.fadeOutGain(0, 0), 0f)
        // 睡眠定时最后 15 秒因子：15000ms→1、7500ms→0.5、0/负→0、超 15s→1
        assertEquals(1f, AudioFxMath.sleepFadeFactor(15_000L), 1e-6f)
        assertEquals(0.5f, AudioFxMath.sleepFadeFactor(7_500L), 1e-6f)
        assertEquals(0f, AudioFxMath.sleepFadeFactor(0L), 0f)
        assertEquals(0f, AudioFxMath.sleepFadeFactor(-100L), 0f)
        assertEquals(1f, AudioFxMath.sleepFadeFactor(60_000L), 0f)
    }

    @Test
    fun spectrumLatencyEstimatesCoverSystemAndBluetooth() {
        assertEquals(20, AudioFxMath.estimateOutputExtraMs(20, false))
        assertEquals(30, AudioFxMath.estimateOutputExtraMs(30, false))
        assertEquals(200, AudioFxMath.estimateOutputExtraMs(400, false)) // 系统延迟 clamp 到 200
        assertEquals(0, AudioFxMath.estimateOutputExtraMs(-10, false))
        assertEquals(200, AudioFxMath.estimateOutputExtraMs(20, true)) // 20 + 蓝牙 180
        assertEquals(250 + 20, AudioFxMath.estimateTapLatencyMs(20, false))
        assertEquals(250 + 200, AudioFxMath.estimateTapLatencyMs(20, true))
    }

    @Test
    fun migrate5To10KeepsFlatAndBoundsAndInterpolates() {
        val old = intArrayOf(62, 230, 910, 3600, 14000)
        val new = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        val flat = AudioFxMath.migrate5To10(IntArray(5), old, new)
        assertEquals(10, flat.size)
        assertTrue(flat.all { it == 0 })

        val legacy = intArrayOf(6, 4, 1, 0, -3)
        val m = AudioFxMath.migrate5To10(legacy, old, new)
        assertEquals(10, m.size)
        assertEquals(6, m[0])
        assertEquals(-3, m[9])
        assertTrue(m.all { it in -12..12 })
        // 对数频率插值精确结果（端点为原 5 段端点，中间按相邻旧频点线性插值四舍五入）
        assertEquals(listOf(6, 6, 5, 4, 2, 1, 0, 0, -2, -3), m.toList())
    }
}
