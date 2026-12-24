package com.chunlei.radio.player

import kotlin.math.roundToInt

/**
 * ITU-R BS.1770-4 感知响度计（纯 Kotlin、无 Android 依赖，可 JVM 单测）：
 *  - **K 加权预滤波**：高频搁架 + RLB 高通（[AudioFxMath.kShelfCoeffs] / [AudioFxMath.kHighpassCoeffs]），每声道两级 DF2T；
 *    只用于测量，不改变输出信号。
 *  - 每 10ms 成块求各声道 K 加权均方，写入 40 块（**400ms**，BS.1770 momentary 积分窗）环形滑窗；
 *    至少累计 [minFillBlocks] 个有效块（默认 5 块 = **50ms**）后才输出测量值，避免起播/切台按残缺窗口把增益拉飞。
 *    窗未满 400ms 时按已有有效块数求均值（窗长随填充 50→400ms 渐长）。
 *  - **绝对门（BS.1770 -70 LUFS）**：单块能量低于 -70 LUFS（静音/极弱块）不计入均值，避免数字静音块稀释测量。
 *  - 响度：`L = -0.691 + 10·log10(Σ channelWeight(ch) · meanSquare)`；单声道按双声道复制计权 ×2、5.1/7.1 按 BS.1770 权重。
 *  - 输入异常（NaN/∞）或块均值/窗口和非有限（含有限大值平方溢出）→ 该块标记为坏块，**清空滑窗重新测量**，
 *    测量值回到 -Infinity（调用方据此冻结增益）。
 */
class LoudnessMeter(
    val sampleRate: Int,
    val channels: Int,
    minFillBlocks: Int = DEFAULT_MIN_FILL_BLOCKS,
) {
    /** 最小起测块数（钳制 1..WIN_BLOCKS） */
    private val minFillBlocks: Int = minFillBlocks.coerceIn(1, WIN_BLOCKS)

    // K 加权系数（按采样率重算）
    private val sh = AudioFxMath.kShelfCoeffs(sampleRate)
    private val hp = AudioFxMath.kHighpassCoeffs(sampleRate)
    private val shB0 = sh[0]
    private val shB1 = sh[1]
    private val shB2 = sh[2]
    private val shA1 = sh[3]
    private val shA2 = sh[4]
    private val hpB0 = hp[0]
    private val hpB1 = hp[1]
    private val hpB2 = hp[2]
    private val hpA1 = hp[3]
    private val hpA2 = hp[4]

    /** 单块功率绝对门（BS.1770 -70 LUFS）：低于它的块视为静音，不参与均值 */
    private val minBlockPower = AudioFxMath.powerForLufs(ABS_GATE_LUFS)

    /** 每声道 4 个 DF2T 状态：搁架 s1/s2 + 高通 s1/s2 */
    private val states = Array(channels) { FloatArray(4) }
    private val blockSize = (sampleRate * BLOCK_SECONDS).roundToInt().coerceAtLeast(16)
    private var blkSamples = 0
    /** 当前块是否含异常样本（NaN/∞）；是则整块作废并清窗 */
    private var blockBad = false
    private val blockSq = FloatArray(channels)
    /** 环形窗：每声道最近 WIN_BLOCKS(40) 个 10ms 块的能量（不是增量累加，避免浮点舍入漂移） */
    private val win = Array(channels) { FloatArray(WIN_BLOCKS) }
    /** 各槽位块是否高于绝对门（静音块不参与均值） */
    private val winActive = BooleanArray(WIN_BLOCKS)
    private var winPos = 0
    private var winFilled = 0

    /** 最近一次测得 LUFS（未达最小有效块数、复位或清窗后为 -Infinity；门限由调用方判） */
    var measuredLufs: Float = Float.NEGATIVE_INFINITY
        private set

    /** 清空滤波器状态、滑窗与测量值 */
    fun reset() {
        for (st in states) st.fill(0f)
        clearWindow()
    }

    /** 输入一帧样本（各声道，长度 ≥ channels；应为 AGC 增益前的信号——本 App 取处理链最前端、任何音效之前的解码样本） */
    fun addFrame(frame: FloatArray) {
        for (c in 0 until channels) {
            val x = frame[c]
            val st = states[c]
            // 级 1 高频搁架（仅测量）
            val y = shB0 * x + st[0]
            val ns1 = shB1 * x - shA1 * y + st[1]
            val ns2 = shB2 * x - shA2 * y
            // 级 2 RLB 高通（仅测量）
            val z = hpB0 * y + st[2]
            val nz1 = hpB1 * y - hpA1 * z + st[3]
            val nz2 = hpB2 * y - hpA2 * z
            if (z.isFinite() && ns1.isFinite() && ns2.isFinite() && nz1.isFinite() && nz2.isFinite()) {
                st[0] = ns1; st[1] = ns2; st[2] = nz1; st[3] = nz2
                blockSq[c] += z * z
            } else {
                // 异常输入（NaN/∞）→ 清该声道滤波状态并作废本块（完成后清窗）
                st.fill(0f)
                blockBad = true
            }
        }
        blkSamples++
        if (blkSamples >= blockSize) onBlockCompleted()
    }

    private fun onBlockCompleted() {
        var bad = blockBad
        blockBad = false
        for (c in 0 until channels) {
            val mean = blockSq[c] / blkSamples
            blockSq[c] = 0f
            if (mean.isFinite()) {
                win[c][winPos] = mean
            } else {
                bad = true
            }
        }
        blkSamples = 0
        if (bad) {
            clearWindow()
            return
        }
        // 本块功率（含声道权重）：判定是否高于绝对门（静音块不计入均值）
        var p = 0f
        for (c in 0 until channels) p += AudioFxMath.channelWeight(channels, c) * win[c][winPos]
        if (!p.isFinite()) {
            clearWindow()
            return
        }
        winActive[winPos] = p >= minBlockPower
        winPos++
        if (winPos >= WIN_BLOCKS) winPos = 0
        if (winFilled < WIN_BLOCKS) winFilled++
        if (winFilled < minFillBlocks) {
            measuredLufs = Float.NEGATIVE_INFINITY
            return
        }
        // 统计有效块（高于绝对门）；有效块不足最小起测数 → 无测量值（调用方冻结增益）
        var active = 0
        for (i in 0 until winFilled) if (winActive[i]) active++
        if (active < minFillBlocks) {
            measuredLufs = Float.NEGATIVE_INFINITY
            return
        }
        var power = 0f
        for (c in 0 until channels) {
            var sum = 0f
            val buf = win[c]
            for (i in 0 until winFilled) if (winActive[i]) sum += buf[i]
            if (!sum.isFinite()) {
                clearWindow()
                return
            }
            power += AudioFxMath.channelWeight(channels, c) * (sum / active)
        }
        measuredLufs = AudioFxMath.lufsOf(power)
    }

    private fun clearWindow() {
        for (w in win) w.fill(0f)
        for (i in winActive.indices) winActive[i] = false
        winPos = 0
        winFilled = 0
        blockSq.fill(0f)
        blkSamples = 0
        blockBad = false
        measuredLufs = Float.NEGATIVE_INFINITY
    }

    companion object {
        /** 400ms / 10ms = 40 块 */
        const val WIN_BLOCKS = 40
        const val BLOCK_SECONDS = 0.010f
        /** 至少 5 块 = 50ms 有效块才输出测量值（在“反应速度”与“避免残窗拉飞增益”之间取中） */
        const val DEFAULT_MIN_FILL_BLOCKS = 5
        /** 单块能量绝对门（BS.1770 绝对门 -70 LUFS）：静音/极弱块不参与均值 */
        const val ABS_GATE_LUFS = -70f
    }
}
