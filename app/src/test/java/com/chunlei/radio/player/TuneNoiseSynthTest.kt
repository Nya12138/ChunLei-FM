package com.chunlei.radio.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 调频沙沙声纯 DSP 单测（无 Android 依赖） */
class TuneNoiseSynthTest {
    @Test
    fun zeroEnvelopeOrZeroVolumeProducesSilence() {
        val synth = TuneNoiseSynth()
        val buf = ShortArray(4096)
        synth.render(buf, buf.size, 0f, 0f, 1f)
        assertTrue(buf.all { it == 0.toShort() })
        val synth2 = TuneNoiseSynth()
        synth2.render(buf, buf.size, 1f, 0f, 0f)
        assertTrue(buf.all { it == 0.toShort() })
    }

    @Test
    fun deterministicNoiseStaysWithinRangeAndHasAudibleHissLevel() {
        val a = TuneNoiseSynth(123)
        val b = TuneNoiseSynth(123)
        val n = 44100
        val sa = ShortArray(n)
        val sb = ShortArray(n)
        a.render(sa, n, 1f, 0f, 1f)
        b.render(sb, n, 1f, 0f, 1f)
        assertArrayEquals(sa, sb) // 同种子确定性
        var peak = 0
        var sumSq = 0.0
        for (s in sa) {
            val v = abs(s.toInt())
            if (v > peak) peak = v
            sumSq += s.toDouble() * s.toDouble()
        }
        val rms = kotlin.math.sqrt(sumSq / n)
        assertTrue("peak within 16-bit range: $peak", peak in 1..32767)
        // 明显可闻但不爆（留足余量）：峰值 < 14000，RMS 在 800~4000（约 0.024~0.12 FS）
        assertTrue("peak should not clip/too hot: $peak", peak in 1 until 14000)
        assertTrue("rms too quiet: $rms", rms > 800.0)
        assertTrue("rms too loud: $rms", rms < 4000.0)
    }

    @Test
    fun volumeScaleScalesAmplitudeLinearly() {
        // 沙沙声大小/应用音量都体现在 volScale：0.5 倍 → 能量 0.25 倍（RMS 0.5 倍）
        val a = TuneNoiseSynth(5)
        val b = TuneNoiseSynth(5)
        val n = 8192
        val sa = ShortArray(n)
        val sb = ShortArray(n)
        a.render(sa, n, 1f, 0f, 1f)
        b.render(sb, n, 1f, 0f, 0.5f)
        var ea = 0.0
        var eb = 0.0
        for (i in 0 until n) {
            ea += sa[i].toDouble() * sa[i].toDouble()
            eb += sb[i].toDouble() * sb[i].toDouble()
        }
        assertEquals(0.25, eb / ea, 0.03)
    }

    @Test
    fun calibrationMapsHalfPercentToOldFifteenPercent() {
        // 新标定：50% = 原 15%（用户认可的正常沙沙音量），100% = 原 30%
        assertEquals(0.15f, TuneNoiseSynth.calibratedLevel(0.50f), 1e-6f)
        assertEquals(0.30f, TuneNoiseSynth.calibratedLevel(1.00f), 1e-6f)
        assertEquals(0f, TuneNoiseSynth.calibratedLevel(0f), 0f)
        assertEquals(0.30f, TuneNoiseSynth.calibratedLevel(1.50f), 0f) // clamp
        assertEquals(0f, TuneNoiseSynth.calibratedLevel(-0.3f), 0f)
        assertEquals(0.50f, AudioFx.TUNE_NOISE_VOLUME_DEFAULT, 0f)
        // 起伏感：0=平稳，100%=深度 0.45（约 0.1~1.0 起伏）；默认滑块 50% → 深度 0.225（约 0.55~1.0）
        assertEquals(0.225f, TuneNoiseSynth.calibratedFlutter(0.50f), 1e-6f)
        assertEquals(0.45f, TuneNoiseSynth.calibratedFlutter(1f), 1e-6f)
        assertEquals(0f, TuneNoiseSynth.calibratedFlutter(0f), 0f)
        assertEquals(0.45f, TuneNoiseSynth.calibratedFlutter(2f), 0f)
        assertEquals(0.50f, AudioFx.TUNE_NOISE_FLUTTER_DEFAULT, 0f)
    }

    @Test
    fun fadeInStartsAtZeroAndRisesLinearly() {
        val synth = TuneNoiseSynth(7)
        val half = 1024
        val step = 1f / (0.120f * TuneNoiseSynth.SR) // 120ms 淡入每样本步进
        val buf = ShortArray(half)
        synth.render(buf, half, 0f, step, 1f)
        // 首个样本包络≈0 → 输出 0（或极小），后段包络显著大于首段
        assertTrue("first sample should be silent", abs(buf[0].toInt()) <= 1)
        var sumSqHead = 0.0
        var sumSqTail = 0.0
        for (i in 0 until half / 4) sumSqHead += buf[i].toDouble() * buf[i].toDouble()
        for (i in half * 3 / 4 until half) sumSqTail += buf[i].toDouble() * buf[i].toDouble()
        assertTrue("fade-in should rise: head=$sumSqHead tail=$sumSqTail", sumSqTail > sumSqHead * 4)
    }
}
