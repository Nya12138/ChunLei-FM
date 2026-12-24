package com.chunlei.radio.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * 响度均衡（各电台/节目之间感知响度自动拉平）：
 *  - 按 **ITU-R BS.1770-4（EBU R128）感知响度**实现：**测量点钉在处理链最前端**（读入的原始解码样本、EQ/Bass/环绕/混响之前），
 *    对测量信号做 **K 加权预滤波**（高频搁架 + RLB 高通），
 *    在 400ms 滑窗内求各声道均方和（单声道按双声道复制 ×2、5.1/7.1 按 BS.1770 权重；低于 -70 LUFS 的静音块不计入）并换算 **LUFS**（L = -0.691 + 10·log10(Σ z_i)），
 *    按目标 LUFS 求期望增益 `10^((target - measured)/20)` 并限幅在 [minGain, maxGain]，
 *    再做增益平滑（声音变大压得快、声音变小抬得慢）与 tanh 软削波防爆音；不是简单整体加增益（LoudnessEnhancer 只抬音量）。
 *  - 三档目标 LUFS：柔和 -16 / 标准 -15 / 强力 -14 LUFS（与旧 RMS 目标约对应的 -16.2/-15.1/-14.1 LUFS 基本持平）；可压低/抬升范围与速度沿用原三档。
 *  - 与软件 EQ（[AudioEq] / [AudioFxProcessor]）相互独立，可同时开启；设置在独立 SharedPreferences `chunlei_loudness`。
 *  - 预设：柔和 / 标准（默认）/ 强力；处理器实时读取这里的 volatile 配置。
 */
object AudioLoudness {
    private const val FILE = "chunlei_loudness"
    private const val K_ENABLED = "enabled"
    private const val K_LEVEL = "level"

    const val LEVEL_SOFT = 0
    const val LEVEL_STD = 1
    const val LEVEL_STRONG = 2
    val LEVEL_LABELS = listOf("柔和", "标准", "强力")

    /** 绝对静音门（LUFS）：低于/等于它时冻结当前增益，避免把停顿处底噪抬起；约对应旧 -44 dBFS RMS 门限 */
    const val GATE_LUFS = -41f

    data class Config(
        /** 目标感知响度（K 加权 LUFS，感知响度按 BS.1770 的 400ms 积分窗计） */
        val targetLufs: Float,
        /** 安静台最多提升的倍数 */
        val maxGain: Float,
        /** 很响的台最多压制的倍数 */
        val minGain: Float,
        /** 增益下降（声音变响/需要压低）平滑时间 ms */
        val attackMs: Float,
        /** 增益回升（声音变轻/需要抬高）平滑时间 ms */
        val releaseMs: Float,
        /** 限幅天花板（线性幅度） */
        val ceiling: Float,
    )

    private val CONFIGS = listOf(
        Config(targetLufs = -16f, maxGain = 2.0f, minGain = 0.50f, attackMs = 40f, releaseMs = 600f, ceiling = 0.95f),
        Config(targetLufs = -15f, maxGain = 3.2f, minGain = 0.35f, attackMs = 25f, releaseMs = 400f, ceiling = 0.95f),
        Config(targetLufs = -14f, maxGain = 4.0f, minGain = 0.25f, attackMs = 15f, releaseMs = 250f, ceiling = 0.95f),
    )

    fun config(level: Int): Config = CONFIGS[level.coerceIn(0, CONFIGS.lastIndex)]
    fun levelLabel(level: Int): String = LEVEL_LABELS.getOrElse(level.coerceIn(0, CONFIGS.lastIndex)) { LEVEL_LABELS[LEVEL_STD] }

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    var level: Int = LEVEL_STD
        private set

    @Volatile
    var cfg: Config = CONFIGS[LEVEL_STD]
        private set

    @Volatile
    private var inited = false

    fun init(ctx: Context) {
        if (inited) return
        synchronized(this) {
            if (inited) return
            val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            enabled = sp.getBoolean(K_ENABLED, false)
            val lv = sp.getInt(K_LEVEL, LEVEL_STD).coerceIn(0, CONFIGS.lastIndex)
            level = lv
            cfg = config(lv)
            inited = true
        }
    }

    fun isEnabled(ctx: Context): Boolean {
        init(ctx)
        return enabled
    }

    fun levelOf(ctx: Context): Int {
        init(ctx)
        return level
    }

    fun setEnabled(ctx: Context, v: Boolean) {
        init(ctx)
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(K_ENABLED, v).apply()
        enabled = v
    }

    fun setLevel(ctx: Context, lv: Int) {
        init(ctx)
        val v = lv.coerceIn(0, CONFIGS.lastIndex)
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt(K_LEVEL, v).putBoolean(K_ENABLED, true).apply()
        level = v
        cfg = config(v)
        enabled = true
    }

    fun restore(ctx: Context, enabled: Boolean, lv: Int) {
        init(ctx)
        val v = lv.coerceIn(0, CONFIGS.lastIndex)
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt(K_LEVEL, v).putBoolean(K_ENABLED, enabled).apply()
        level = v
        cfg = config(v)
        this.enabled = enabled
    }
}

/**
 * 统一软件音效处理器（参考标准信号链顺序：**音色塑形（EQ / BassBoost）→ 空间（环绕 / 混响）→ 动态（响度 AGC）→ 限幅器最后**；
 * 参考 RocoPlayer 信号链、mastering chain 资料与 Android DynamicsProcessing PreEQ→MBC→PostEQ→Limiter 阶段划分）：
 *  1) 10 段图形 EQ：RBJ peaking biquad（31/62/125/250/500/1k/2k/4k/8k/16k，±12dB，Q=1.4）
 *  2) BassBoost：RBJ low-shelf（~90Hz，+3/+6/+9dB 三档）
 *  3) 虚拟环绕声：M/S 声场展宽（1.32/1.40），环绕增强档叠加 ~9ms 反相串音（Haas 效应；仅双声道生效）
 *  4) 混响：Schroeder 4 梳状 + 2 全通（Freeverb 精简版，带高频阻尼；房间 / 大厅 / 现场三档湿声与反馈）
 *  5) 响度均衡：**测量点固定在最前端**（读入的原始解码样本、音效之前）：[LoudnessMeter]（BS.1770 K 加权高频搁架 + RLB 高通 → 400ms 滑窗 LUFS 感知响度，≥50ms 起测）；AGC 增益施加在效果之后、限幅之前；静音门 [AudioLoudness.GATE_LUFS]
 *     （测量点在音效之前 → 音效（EQ/Bass/环绕/混响）不再影响测得的台间响度，其电平变化直接进入输出、可能高于目标 LUFS；AGC 增益施加在混响之后、淡变/限幅之前，末端软限幅会更频繁介入）
 *  6) tanh 软膝限幅（始终最后；响度开启 ceiling=0.95，仅其它效果时安全天花板 0.98）
 * 全链在单个处理器内逐帧 float 计算（中间不经过 16-bit 量化）；全部效果关闭或编码不支持时原样透传。
 * 系统 Equalizer 已移除（避免「限幅后再被系统 EQ 抬高」削波，也不依赖机型/蓝牙系统音效）。
 */
@OptIn(UnstableApi::class)
class AudioFxProcessor : BaseAudioProcessor() {
    private var scratch = ByteArray(0)
    private var channels = 2
    private var sampleRate = 44100
    private var encoding = C.ENCODING_PCM_16BIT

    // ---- 响度均衡（LUFS AGC）状态 ----
    private var gain = 1f
    /** BS.1770 K 加权 + 400ms 滑窗感知响度计（纯 Kotlin，可单测）；只测量，不改变输出声音 */
    private var loudMeter = LoudnessMeter(44100, 2)
    private var lastLoudEnabled = false
    private var lastEqEnabled = false
    private var lastBassEnabled = false
    private var lastSurroundEnabled = false
    private var lastReverbEnabled = false
    /** 从“全部关闭/关闭”到“有音效”以及任一效果开关变化时做 20ms 干湿交叉淡变，避免首帧突变/咔哒 */
    private var lastMask = 0
    private var fadePos = 1f
    private var fadeStep = 0.001f
    /** 换台/换流淡入（onFlush/onConfigure）：新流开头从 0 线性升到 1（SWITCH_FADE_SECONDS），乘在最终输出（音效全关也生效） */
    private var switchFadePos = 1f
    private var switchFadeStep = 0.001f
    private var dryBuf: FloatArray = FloatArray(2)

    // ---- 10 段软件 EQ 状态 ----
    private var eqStates: Array<FloatArray> = Array(2) { FloatArray(BANDS * 2) }
    private var frameBuf: FloatArray = FloatArray(2)
    private val eqB0 = FloatArray(BANDS)
    private val eqB1 = FloatArray(BANDS)
    private val eqB2 = FloatArray(BANDS)
    private val eqA1 = FloatArray(BANDS)
    private val eqA2 = FloatArray(BANDS)
    private val eqBandActive = BooleanArray(BANDS)
    private val lastEqGains = IntArray(BANDS) { Int.MIN_VALUE }
    private var lastEqSr = 0

    // ---- BassBoost（low-shelf）状态 ----
    private var bassStates: Array<FloatArray> = Array(2) { FloatArray(2) }
    private var bassB0 = 1f
    private var bassB1 = 0f
    private var bassB2 = 0f
    private var bassA1 = 0f
    private var bassA2 = 0f
    private var lastBassDb = Float.NaN
    private var lastBassSr = 0

    // ---- 虚拟环绕声（M/S + 短延时反相串音）状态 ----
    private var surL = FloatArray(0)
    private var surR = FloatArray(0)
    private var surPos = 0
    private var surDelay = 0
    private var lastSurroundLevel = -1

    // ---- 混响状态（每声道一组 Schroeder） ----
    private var revUnits: Array<ReverbChannel> = emptyArray()
    private var lastReverbPreset = -1
    private var lastReverbSr = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        encoding = inputAudioFormat.encoding
        eqStates = Array(channels) { FloatArray(BANDS * 2) }
        bassStates = Array(channels) { FloatArray(2) }
        frameBuf = FloatArray(channels)
        dryBuf = FloatArray(channels)
        // BS.1770 感知响度计（K 加权 + 10ms 块 × 40 环形窗；≥50ms 起测）
        loudMeter = LoudnessMeter(sampleRate, channels)
        fadeStep = 1f / (0.020f * sampleRate).coerceAtLeast(1f)
        switchFadeStep = 1f / (SWITCH_FADE_SECONDS * sampleRate).coerceAtLeast(1f)
        lastMask = 0
        fadePos = 1f
        val surLen = (sampleRate * 0.025f).toInt().coerceAtLeast(64) + 2
        surL = FloatArray(surLen)
        surR = FloatArray(surLen)
        surDelay = (sampleRate * 0.009f).toInt().coerceAtLeast(1).coerceAtMost(surLen - 1)
        surPos = 0
        revUnits = Array(channels) { i -> ReverbChannel(sampleRate, if (i % 2 == 1) 23 else 0) }
        lastEqSr = 0
        lastBassSr = 0
        lastReverbSr = sampleRate
        lastReverbPreset = -1
        lastSurroundLevel = -1
        resetState()
        return inputAudioFormat
    }

    private fun resetLoudState() {
        gain = 1f
        loudMeter.reset()
    }

    private fun resetState() {
        resetLoudState()
        for (st in eqStates) st.fill(0f)
        for (st in bassStates) st.fill(0f)
        surL.fill(0f)
        surR.fill(0f)
        surPos = 0
        for (u in revUnits) u.reset()
        lastMask = 0
        fadePos = 1f
        // 新流 / flush：重新从 0 淡入（切台淡入；新缓冲的首帧不会突然全量出声）
        switchFadePos = 0f
    }

    override fun onFlush() {
        super.onFlush()
        resetState()
    }

    override fun onReset() {
        resetState()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        if (scratch.size < remaining) scratch = ByteArray(remaining)
        inputBuffer.get(scratch, 0, remaining)

        val loudOn = AudioLoudness.enabled
        val eqOn = AudioEq.runtimeEnabled()
        val bassOn = AudioFx.bassEnabled
        val surrOn = AudioFx.surroundEnabled && channels >= 2
        val revOn = AudioFx.reverbEnabled
        if (loudOn != lastLoudEnabled) {
            lastLoudEnabled = loudOn
            if (loudOn) resetLoudState()
        }
        if (eqOn != lastEqEnabled) {
            lastEqEnabled = eqOn
            if (eqOn) for (st in eqStates) st.fill(0f)
        }
        if (bassOn != lastBassEnabled) {
            lastBassEnabled = bassOn
            if (bassOn) for (st in bassStates) st.fill(0f)
        }
        if (surrOn != lastSurroundEnabled) {
            lastSurroundEnabled = surrOn
            if (surrOn) {
                surL.fill(0f)
                surR.fill(0f)
                surPos = 0
            }
        }
        if (revOn != lastReverbEnabled) {
            lastReverbEnabled = revOn
            if (revOn) for (u in revUnits) u.reset()
        }
        val supported = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        var mask = 0
        if (eqOn) mask = mask or 1
        if (bassOn) mask = mask or 2
        if (surrOn) mask = mask or 4
        if (revOn) mask = mask or 8
        if (loudOn) mask = mask or 16
        val anyOn = mask != 0
        if (!anyOn) {
            lastMask = 0
            fadePos = 1f
        } else if (mask != lastMask) {
            lastMask = mask
            fadePos = 0f // 任一效果开关变化：20ms 干湿交叉淡变（从当前生效组合平滑过渡）
        }
        if (anyOn && supported) {
            process(remaining, eqOn, bassOn, surrOn, revOn, loudOn)
        }
        // 换台/换流淡入：乘在最终输出（处理后或直通），新流首 SWITCH_FADE_SECONDS 从 0 线性升到 1
        if (supported && switchFadePos < 1f) applySwitchFade(remaining, encoding == C.ENCODING_PCM_FLOAT)
        val out = replaceOutputBuffer(remaining)
        out.put(scratch, 0, remaining)
        out.flip()
    }

    /**
     * 换台/换流淡入：对最终输出（scratch 缓冲中的 16-bit/float 样本）逐帧乘线性斜坡 gain 0→1，
     * 约 SWITCH_FADE_SECONDS 完成；与音效开关 20ms 干湿淡变、AGC 增益互相独立；只在淡入期间执行。
     */
    private fun applySwitchFade(bytes: Int, isFloat: Boolean) {
        val ch = channels.coerceAtLeast(1)
        val frameBytes = if (isFloat) 4 else 2
        val frames = bytes / (frameBytes * ch)
        if (frames <= 0) return
        if (isFloat) {
            val fb = ByteBuffer.wrap(scratch, 0, bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            var pos = 0
            for (f in 0 until frames) {
                val w = switchFadePos
                for (c in 0 until ch) {
                    val idx = pos + c
                    val v = fb.get(idx)
                    if (v.isFinite()) fb.put(idx, v * w)
                }
                pos += ch
                switchFadePos = (switchFadePos + switchFadeStep).coerceAtMost(1f)
            }
        } else {
            var pos = 0
            for (f in 0 until frames) {
                val w = switchFadePos
                for (c in 0 until ch) {
                    val idx = pos + c * 2
                    val s = (((scratch[idx].toInt() and 0xff) or (scratch[idx + 1].toInt() shl 8)).toShort() / 32768f)
                    val q = (s * w * 32768f).roundToInt().coerceIn(-32768, 32767)
                    scratch[idx] = (q and 0xff).toByte()
                    scratch[idx + 1] = ((q shr 8) and 0xff).toByte()
                }
                pos += frameBytes * ch
                switchFadePos = (switchFadePos + switchFadeStep).coerceAtMost(1f)
            }
        }
    }

    private fun process(bytes: Int, eqOn: Boolean, bassOn: Boolean, surrOn: Boolean, revOn: Boolean, loudOn: Boolean) {
        val cfg = AudioLoudness.cfg
        val ch = channels.coerceAtLeast(1)
        val isFloat = encoding == C.ENCODING_PCM_FLOAT
        val frameBytes = if (isFloat) 4 else 2
        val frames = bytes / (frameBytes * ch)
        if (frames <= 0) return

        // 各种滤波参数变化时重算系数（只清变化频段的状态，减少滑杆拖动时的拉链噪声）
        if (eqOn) {
            val gains = AudioEq.runtimeBandsRef()
            val srChanged = lastEqSr != sampleRate
            if (srChanged || !gains.contentEquals(lastEqGains)) {
                if (srChanged) {
                    for (st in eqStates) st.fill(0f)
                } else {
                    for (stc in eqStates) {
                        for (i in 0 until BANDS) {
                            val g = gains.getOrElse(i) { 0 }.coerceIn(-12, 12)
                            if (g != lastEqGains[i]) {
                                stc[i * 2] = 0f
                                stc[i * 2 + 1] = 0f
                            }
                        }
                    }
                }
                updateEqCoeffs(gains, sampleRate)
            }
        }
        if (bassOn) {
            val targetDb = AudioFx.BASS_GAIN_DB[AudioFx.bassLevel.coerceIn(0, AudioFx.BASS_GAIN_DB.lastIndex)]
            if (lastBassDb != targetDb || lastBassSr != sampleRate) {
                updateBassCoeffs(targetDb, sampleRate)
                for (st in bassStates) st.fill(0f)
            }
        }
        val surrLevel = AudioFx.surroundLevel.coerceIn(0, AudioFx.SURROUND_LABELS.lastIndex)
        if (surrOn && surrLevel != lastSurroundLevel) {
            lastSurroundLevel = surrLevel
            surL.fill(0f)
            surR.fill(0f)
            surPos = 0
        }
        val revPreset = AudioFx.reverbPreset.coerceIn(0, AudioFx.REVERB_CONFIGS.lastIndex)
        if (revOn && (revPreset != lastReverbPreset || lastReverbSr != sampleRate)) {
            lastReverbPreset = revPreset
            lastReverbSr = sampleRate
            val rc = AudioFx.REVERB_CONFIGS[revPreset]
            for (u in revUnits) u.configure(sampleRate, rc)
        }

        val sr = sampleRate.toFloat()
        val gAttack = 1f / ((cfg.attackMs / 1000f) * sr).coerceAtLeast(1f)
        val gRelease = 1f / ((cfg.releaseMs / 1000f) * sr).coerceAtLeast(1f)
        val target = cfg.targetLufs
        val maxG = cfg.maxGain
        val minG = cfg.minGain
        val ceil = if (loudOn) cfg.ceiling else SAFETY_CEILING
        val surWidth = if (surrLevel == 0) 1.32f else 1.40f
        val surCross = if (surrLevel == 1) 0.20f else 0f
        val buf = ByteBuffer.wrap(scratch, 0, bytes).order(ByteOrder.LITTLE_ENDIAN)
        val fb = if (isFloat) buf.asFloatBuffer() else null
        var pos = 0
        for (f in 0 until frames) {
            // 0) 读样本（float 非有限值清洗，避免污染滤波器状态与输出）
            if (isFloat) {
                val fi = pos / 4
                for (c in 0 until ch) {
                    val v = fb!!.get(fi + c)
                    val clean = if (v.isFinite()) v else 0f
                    frameBuf[c] = clean
                    dryBuf[c] = clean
                }
            } else {
                for (c in 0 until ch) {
                    val idx = pos + c * 2
                    val s = (((scratch[idx].toInt() and 0xff) or (scratch[idx + 1].toInt() shl 8)).toShort() / 32768f)
                    frameBuf[c] = s
                    dryBuf[c] = s
                }
            }
            // 0.5) 响度测量点钉在最前端：喂入读到的原始解码样本（任何音效之前；只测量不改变输出）
            if (loudOn) loudMeter.addFrame(frameBuf)
            // 1) 10 段图形 EQ
            if (eqOn) {
                for (c in 0 until ch) {
                    var x = frameBuf[c]
                    val st = eqStates[c]
                    for (b in 0 until BANDS) {
                        if (!eqBandActive[b]) continue
                        val i1 = b * 2
                        val y = eqB0[b] * x + st[i1]
                        val s1 = eqB1[b] * x - eqA1[b] * y + st[i1 + 1]
                        val s2 = eqB2[b] * x - eqA2[b] * y
                        st[i1] = s1
                        st[i1 + 1] = s2
                        x = y
                    }
                    if (!x.isFinite()) {
                        st.fill(0f)
                        x = 0f
                    }
                    frameBuf[c] = x
                }
            }
            // 2) BassBoost（low-shelf）
            if (bassOn) {
                for (c in 0 until ch) {
                    val x = frameBuf[c]
                    val st = bassStates[c]
                    val y = bassB0 * x + st[0]
                    val s1 = bassB1 * x - bassA1 * y + st[1]
                    val s2 = bassB2 * x - bassA2 * y
                    st[0] = s1
                    st[1] = s2
                    if (y.isFinite()) {
                        frameBuf[c] = y
                    } else {
                        st.fill(0f)
                        frameBuf[c] = 0f
                    }
                }
            }
            // 3) 虚拟环绕声（仅双声道：M/S 展宽 + 环绕档 9ms 反相串音）
            if (surrOn && ch >= 2) {
                val l = frameBuf[0]
                val r = frameBuf[1]
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f * surWidth
                var nl = mid + side
                var nr = mid - side
                if (surCross > 0f) {
                    var ridx = surPos - surDelay
                    if (ridx < 0) ridx += surL.size
                    val dl = surL[ridx]
                    val dr = surR[ridx]
                    nl -= surCross * dr
                    nr -= surCross * dl
                }
                surL[surPos] = nl
                surR[surPos] = nr
                surPos++
                if (surPos >= surL.size) surPos = 0
                if (!nl.isFinite() || !nr.isFinite()) {
                    surL.fill(0f)
                    surR.fill(0f)
                    surPos = 0
                    frameBuf[0] = 0f
                    frameBuf[1] = 0f
                } else {
                    frameBuf[0] = nl
                    frameBuf[1] = nr
                }
            }
            // 4) 混响（Schroeder：干声 + wet × 湿声）
            if (revOn) {
                val rc = AudioFx.REVERB_CONFIGS[revPreset]
                for (c in 0 until ch) {
                    val dry = frameBuf[c]
                    val wet = revUnits[c].process(dry, rc)
                    if (!wet.isFinite()) {
                        revUnits[c].reset()
                        frameBuf[c] = 0f
                    } else {
                        val y = dry + wet * rc.wet
                        frameBuf[c] = if (y.isFinite()) y else 0f
                    }
                }
            }
            // 5) 响度均衡：按前端测得 LUFS 求目标增益（静音门 + 平滑；增益施加在效果之后、限幅之前）
            if (loudOn) {
                val g = AudioFxMath.gainTargetLufs(target, loudMeter.measuredLufs, minG, maxG, AudioLoudness.GATE_LUFS)
                if (g != null) {
                    val ga = if (g < gain) gAttack else gRelease
                    gain += (g - gain) * ga
                }
                if (!gain.isFinite() || gain <= 0f) gain = 1f
                for (c in 0 until ch) frameBuf[c] *= gain
            }
            // 6) 干湿交叉淡入（任一有效效果组合变化后 20ms 内生效；全关→直通）
            if (fadePos < 1f) {
                fadePos = (fadePos + fadeStep).coerceAtMost(1f)
                val w = fadePos
                for (c in 0 until ch) {
                    frameBuf[c] = dryBuf[c] + (frameBuf[c] - dryBuf[c]) * w
                }
            }
            // 7) 限幅器（整条链最后，软膝 tanh 严格以 ceiling 为上界）
            for (c in 0 until ch) {
                val x = frameBuf[c]
                frameBuf[c] = if (x.isFinite()) softLimit(x, ceil) else 0f
            }

            if (isFloat) {
                val fi = pos / 4
                for (c in 0 until ch) fb!!.put(fi + c, frameBuf[c])
            } else {
                for (c in 0 until ch) {
                    val idx = pos + c * 2
                    val q = (frameBuf[c] * 32768f).roundToInt().coerceIn(-32768, 32767)
                    scratch[idx] = (q and 0xff).toByte()
                    scratch[idx + 1] = ((q shr 8) and 0xff).toByte()
                }
            }
            pos += frameBytes * ch
        }
    }

    /** 10 段峰值均衡系数（纯数学在 AudioFxMath，可单测）；增益 0dB 或频点≥0.45×sr 时跳过 */
    private fun updateEqCoeffs(gains: IntArray, sr: Int) {
        lastEqSr = sr
        for (i in 0 until BANDS) {
            val db = gains.getOrElse(i) { 0 }.coerceIn(-12, 12)
            lastEqGains[i] = db
            val freq = AudioEq.REF_FREQS[i].toFloat()
            if (db == 0 || freq >= sr * 0.45f) {
                eqBandActive[i] = false
                eqB0[i] = 1f
                eqB1[i] = 0f
                eqB2[i] = 0f
                eqA1[i] = 0f
                eqA2[i] = 0f
                continue
            }
            eqBandActive[i] = true
            val c = AudioFxMath.peakingCoeffs(freq, sr, EQ_Q, db)
            eqB0[i] = c[0]
            eqB1[i] = c[1]
            eqB2[i] = c[2]
            eqA1[i] = c[3]
            eqA2[i] = c[4]
        }
    }

    /** BassBoost：RBJ low-shelf（纯数学在 AudioFxMath，可单测） */
    private fun updateBassCoeffs(db: Float, sr: Int) {
        lastBassDb = db
        lastBassSr = sr
        val c = AudioFxMath.lowShelfCoeffs(90f, sr, db, SHELF_S)
        bassB0 = c[0]
        bassB1 = c[1]
        bassB2 = c[2]
        bassA1 = c[3]
        bassA2 = c[4]
    }

    /** 软膝限幅：低于 knee（0.9×ceil）直接通过，超过 knee 部分 tanh 压缩，严格以 ceil 为上界（连续） */
    private fun softLimit(x: Float, ceil: Float): Float = AudioFxMath.softLimit(x, ceil)

    /** Schroeder/Freeverb 精简混响（4 梳状 + 2 全通，带高频阻尼；每声道独立缓冲，右声道加 stereospread 23 样本去相关） */
    private class ReverbChannel(private val sr: Int, private val spread: Int) {
        private val combBuf: Array<FloatArray>
        private val allBuf: Array<FloatArray>
        private val combLen = IntArray(COMB_BASE.size)
        private val combIdx = IntArray(COMB_BASE.size)
        private val combLp = FloatArray(COMB_BASE.size)
        private val allLen = IntArray(ALL_BASE.size)
        private val allIdx = IntArray(ALL_BASE.size)

        init {
            val maxScale = 1.12f
            val k = sr / 44100f * maxScale
            combBuf = Array(COMB_BASE.size) { i -> FloatArray((COMB_BASE[i] * k).toInt().coerceAtLeast(8) + spread + 6) }
            allBuf = Array(ALL_BASE.size) { i -> FloatArray((ALL_BASE[i] * k).toInt().coerceAtLeast(4) + spread + 6) }
        }

        fun configure(sr: Int, cfg: AudioFx.ReverbConfig) {
            val k = sr / 44100f * cfg.scale
            for (i in COMB_BASE.indices) {
                combLen[i] = ((COMB_BASE[i] * k).toInt() + spread).coerceIn(8, combBuf[i].size - 1)
                combIdx[i] = 0
                combLp[i] = 0f
                combBuf[i].fill(0f)
            }
            for (i in ALL_BASE.indices) {
                allLen[i] = ((ALL_BASE[i] * k).toInt() + spread).coerceIn(4, allBuf[i].size - 1)
                allIdx[i] = 0
                allBuf[i].fill(0f)
            }
        }

        fun reset() {
            for (i in COMB_BASE.indices) {
                combIdx[i] = 0
                combLp[i] = 0f
                combBuf[i].fill(0f)
            }
            for (i in ALL_BASE.indices) {
                allIdx[i] = 0
                allBuf[i].fill(0f)
            }
        }

        fun process(x: Float, cfg: AudioFx.ReverbConfig): Float {
            var sum = 0f
            for (i in COMB_BASE.indices) {
                val buf = combBuf[i]
                val len = combLen[i]
                var idx = combIdx[i]
                val out = buf[idx]
                combLp[i] = out * (1f - cfg.damp) + combLp[i] * cfg.damp
                buf[idx] = x + combLp[i] * cfg.feedback
                idx++
                if (idx >= len) idx = 0
                combIdx[i] = idx
                sum += out
            }
            var y = sum * 0.25f
            for (i in ALL_BASE.indices) {
                val buf = allBuf[i]
                val len = allLen[i]
                var idx = allIdx[i]
                val bufout = buf[idx]
                val o = -y + bufout
                buf[idx] = y + bufout * 0.5f
                idx++
                if (idx >= len) idx = 0
                allIdx[i] = idx
                y = o
            }
            return y
        }

        private companion object {
            /** 44.1kHz 下约 25.3 / 26.9 / 28.9 / 30.7 ms 的 4 个并联梳状延迟 */
            val COMB_BASE = intArrayOf(1116, 1188, 1277, 1356)
            /** 约 12.6 / 10.0 ms 的 2 个串联全通延迟 */
            val ALL_BASE = intArrayOf(556, 441)
        }
    }

    private companion object {
        const val BANDS = 10
        /** 峰值均衡 Q 值（约 1 个倍频程带宽的图示均衡手感） */
        const val EQ_Q = 1.4f
        /** BassBoost 低架滤波斜率参数 */
        const val SHELF_S = 0.8f
        /** 仅非响度效果开启时的安全天花板 */
        const val SAFETY_CEILING = 0.98f
        /** 换台/换流淡入时长（秒）：新流首段线性淡入，消除切台瞬态/首帧咔哒 */
        const val SWITCH_FADE_SECONDS = 0.200f
    }
}
