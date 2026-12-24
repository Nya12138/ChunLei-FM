package com.chunlei.radio.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** BS.1770 感知响度计（K 加权 + 400ms 滑窗 + 声道权重）的纯 JVM 单测 */
class LoudnessMeterTest {
    /** 向响度计喂 frames 帧立体声（或按 meter.channels）997Hz 正弦；返回下一帧编号（保持相位连续） */
    private fun feedSine(
        meter: LoudnessMeter,
        start: Long,
        frames: Int,
        amp: Float,
        freq: Float = 997f,
    ): Long {
        val buf = FloatArray(meter.channels)
        var n = start
        val end = start + frames
        while (n < end) {
            val s = (amp * sin(2.0 * PI * freq * n / meter.sampleRate)).toFloat()
            for (c in 0 until meter.channels) buf[c] = s
            meter.addFrame(buf)
            n++
        }
        return end
    }

    @Test
    fun stereoReferenceSineMatchesBs1770Lufs() {
        // 997Hz、峰值 0.1（-20dBFS）双声道正弦 ≈ -20.04 LUFS
        val m = LoudnessMeter(48000, 2)
        feedSine(m, 0L, 24000, 0.1f) // 500ms
        assertEquals(-20.04f, m.measuredLufs, 0.25f)
    }

    @Test
    fun monoCountsAsDualMonoSoLufsMatchesStereo() {
        val mono = LoudnessMeter(48000, 1)
        val stereo = LoudnessMeter(48000, 2)
        feedSine(mono, 0L, 24000, 0.1f)
        feedSine(stereo, 0L, 24000, 0.1f)
        // 单声道按左右双声道复制计权 ×2 → 与同电平立体声测得一致
        assertEquals(stereo.measuredLufs, mono.measuredLufs, 0.05f)
        assertEquals(-20.04f, mono.measuredLufs, 0.25f)
    }

    @Test
    fun minFillRequires50msAndResetClears() {
        val m = LoudnessMeter(48000, 2) // 块 480 帧，最小 5 块 = 2400 帧（50ms）
        assertEquals(5, LoudnessMeter.DEFAULT_MIN_FILL_BLOCKS)
        feedSine(m, 0L, 2399, 0.1f)
        assertEquals(Float.NEGATIVE_INFINITY, m.measuredLufs)
        m.addFrame(floatArrayOf(0f, 0f)) // 第 2400 帧完成第 5 块
        assertTrue(m.measuredLufs.isFinite())
        m.reset()
        assertEquals(Float.NEGATIVE_INFINITY, m.measuredLufs)
    }

    @Test
    fun slidingWindowForgetsOldLoudAudioAfter400ms() {
        val m = LoudnessMeter(48000, 2)
        // 响亮段：峰值 0.5（比 -20dBFS 参考高 +14dB）≈ -6.05 LUFS
        var n = feedSine(m, 0L, 28800, 0.5f) // 600ms
        assertEquals(-6.05f, m.measuredLufs, 0.35f)
        // 450ms 安静段（>400ms 滑窗）后旧响亮内容应完全滑出窗口：峰值 0.05 ≈ -26.06 LUFS
        n = feedSine(m, n, 21600, 0.05f)
        assertEquals(-26.06f, m.measuredLufs, 0.35f)
    }

    @Test
    fun silentBlocksDoNotDiluteMeasurement() {
        // 绝对门（-70 LUFS）：数字静音块不计入均值。120ms 静音 + 250ms 参考正弦 → 仍按有效块测得约 -20.04 LUFS
        val m = LoudnessMeter(48000, 2)
        val zero = floatArrayOf(0f, 0f)
        for (i in 0 until 5760) m.addFrame(zero) // 120ms 静音 = 12 块（无效块）
        feedSine(m, 5760L, 12000, 0.1f) // 250ms 正弦 = 25 块（有效块）
        assertEquals(-20.04f, m.measuredLufs, 0.25f)
    }

    @Test
    fun minFillBlocksIsClampedBetweenOneAndWindowSize() {
        // 0/负值 → 钳制为至少 1 块（480 帧 = 10ms）即起测
        val low = LoudnessMeter(48000, 2, minFillBlocks = -5)
        feedSine(low, 0L, 480, 0.1f)
        assertTrue(low.measuredLufs.isFinite())
        // 超过窗口块数 → 钳制为 40 块（400ms = 19200 帧）才起测
        val high = LoudnessMeter(48000, 2, minFillBlocks = 999)
        feedSine(high, 0L, 19199, 0.1f)
        assertEquals(Float.NEGATIVE_INFINITY, high.measuredLufs)
        high.addFrame(floatArrayOf(0f, 0f)) // 第 19200 帧完成第 40 块
        assertTrue(high.measuredLufs.isFinite())
    }

    @Test
    fun nonFiniteInputDoesNotPoisonMeasurement() {
        val m = LoudnessMeter(48000, 2)
        for (i in 0 until 2880) { // 60ms 含 NaN/∞ 的异常帧
            m.addFrame(
                floatArrayOf(
                    if (i % 3 == 0) Float.NaN else 0.2f,
                    if (i % 5 == 0) Float.POSITIVE_INFINITY else -0.2f,
                )
            )
        }
        // 再喂 500ms 干净正弦：最后 400ms 窗口应全部干净，测量恢复且不残留 NaN
        feedSine(m, 2880L, 24000, 0.1f)
        assertTrue(m.measuredLufs.isFinite())
        assertEquals(-20.04f, m.measuredLufs, 0.3f)
    }
}
