package com.chunlei.radio.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.pow

/** 音效 DSP 纯数学单测（不依赖设备/Android 运行时）：RBJ 系数、软限幅、AGC 目标、旧 5→10 段迁移 */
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
    fun gainTargetClampsAndHonorsGate() {
        assertNull(AudioFxMath.gainTarget(0.125f, 0.003f, 0.35f, 3.2f, 0.006f))
        assertNull(AudioFxMath.gainTarget(0.125f, Float.NaN, 0.35f, 3.2f, 0.006f))
        val quiet = AudioFxMath.gainTarget(0.125f, 0.05f, 0.35f, 3.2f, 0.006f)
        assertNotNull(quiet)
        assertEquals(2.5f, quiet!!, 1e-4f)
        assertEquals(3.2f, AudioFxMath.gainTarget(0.125f, 0.02f, 0.35f, 3.2f, 0.006f)!!, 1e-4f)
        assertEquals(0.35f, AudioFxMath.gainTarget(0.125f, 1.0f, 0.35f, 3.2f, 0.006f)!!, 1e-4f)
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
