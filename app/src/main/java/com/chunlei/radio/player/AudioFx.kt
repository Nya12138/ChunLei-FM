package com.chunlei.radio.player

import android.content.Context

/**
 * 扩展音效设置（各效果相互独立、可同时开启；与 EQ / 响度均衡一起在 ExoPlayer PCM 链的 [AudioFxProcessor] 内处理）：
 *  - BassBoost（低音增强）：低架滤波器（~90Hz），三档 轻柔 +3dB / 适中 +6dB / 强劲 +9dB
 *  - 虚拟环绕声：M/S 声场展宽 + 短延时反相串音（Haas），两档 宽声场 / 环绕增强
 *  - 混响：Schroeder 梳状+全通混响（房间 / 大厅 / 现场），湿声比例与反馈、阻尼随预设变化
 *  - 切台调谐声：tune_noise 开关（默认开；切台/缓冲留白的调频沙沙声，见 TuneNoise.kt，不属于 PCM 音效链）
 * 持久化在独立 SharedPreferences `chunlei_fx`，volatile 运行时快照供处理器线程即时读取
 */
object AudioFx {
    private const val FILE = "chunlei_fx"
    private const val K_BASS_ENABLED = "bass_enabled"
    private const val K_BASS_LEVEL = "bass_level"
    private const val K_SURR_ENABLED = "surround_enabled"
    private const val K_SURR_LEVEL = "surround_level"
    private const val K_REV_ENABLED = "reverb_enabled"
    private const val K_REV_PRESET = "reverb_preset"
    /** 切台/缓冲留白时播放收音机调频沙沙声（跨台过渡），默认开启 */
    private const val K_TUNE_NOISE = "tune_noise"
    /** 沙沙声大小（0..1，默认 0.35；用户可调） */
    private const val K_TUNE_NOISE_VOL = "tune_noise_volume"

    val BASS_LABELS = listOf("轻柔", "适中", "强劲")
    val BASS_TAGS = listOf("+3 dB", "+6 dB", "+9 dB")
    val BASS_GAIN_DB = floatArrayOf(3f, 6f, 9f)

    val SURROUND_LABELS = listOf("宽声场", "环绕增强")
    val SURROUND_TAGS = listOf("声场更宽", "更环绕")

    val REVERB_LABELS = listOf("房间", "大厅", "现场")
    val REVERB_TAGS = listOf("小空间", "更空灵", "更大混响")

    data class ReverbConfig(
        /** 湿声混合比例（干声保持 1.0，另加 wet×混响信号） */
        val wet: Float,
        /** 梳状滤波器反馈（房间大小） */
        val feedback: Float,
        /** 阻尼（高频衰减，0~1） */
        val damp: Float,
        /** 延迟长度缩放（空间尺寸） */
        val scale: Float,
    )

    val REVERB_CONFIGS = listOf(
        ReverbConfig(wet = 0.14f, feedback = 0.66f, damp = 0.28f, scale = 0.82f),
        ReverbConfig(wet = 0.22f, feedback = 0.76f, damp = 0.42f, scale = 1.0f),
        ReverbConfig(wet = 0.28f, feedback = 0.82f, damp = 0.52f, scale = 1.12f),
    )

    @Volatile
    var bassEnabled: Boolean = false
        private set
    @Volatile
    var bassLevel: Int = 1
        private set
    @Volatile
    var surroundEnabled: Boolean = false
        private set
    @Volatile
    var surroundLevel: Int = 0
        private set
    @Volatile
    var reverbEnabled: Boolean = false
        private set
    @Volatile
    var reverbPreset: Int = 0
        private set
    @Volatile
    var tuneNoiseEnabled: Boolean = true
        private set
    @Volatile
    var tuneNoiseVolume: Float = 0.35f
        private set

    @Volatile
    private var inited = false

    fun init(ctx: Context) {
        if (inited) return
        synchronized(this) {
            if (inited) return
            val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            bassEnabled = sp.getBoolean(K_BASS_ENABLED, false)
            bassLevel = sp.getInt(K_BASS_LEVEL, 1).coerceIn(0, BASS_LABELS.lastIndex)
            surroundEnabled = sp.getBoolean(K_SURR_ENABLED, false)
            surroundLevel = sp.getInt(K_SURR_LEVEL, 0).coerceIn(0, SURROUND_LABELS.lastIndex)
            reverbEnabled = sp.getBoolean(K_REV_ENABLED, false)
            reverbPreset = sp.getInt(K_REV_PRESET, 0).coerceIn(0, REVERB_LABELS.lastIndex)
            tuneNoiseEnabled = sp.getBoolean(K_TUNE_NOISE, true)
            tuneNoiseVolume = sp.getFloat(K_TUNE_NOISE_VOL, 0.35f).coerceIn(0f, 1f)
            inited = true
        }
    }

    private fun edit(ctx: Context, block: (android.content.SharedPreferences.Editor) -> Unit) {
        init(ctx)
        val e = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
        block(e)
        e.apply()
    }

    fun setBassEnabled(ctx: Context, v: Boolean) {
        edit(ctx) { it.putBoolean(K_BASS_ENABLED, v) }
        bassEnabled = v
    }

    fun setBassLevel(ctx: Context, lv: Int) {
        val v = lv.coerceIn(0, BASS_LABELS.lastIndex)
        edit(ctx) { it.putInt(K_BASS_LEVEL, v).putBoolean(K_BASS_ENABLED, true) }
        bassLevel = v
        bassEnabled = true
    }

    fun setSurroundEnabled(ctx: Context, v: Boolean) {
        edit(ctx) { it.putBoolean(K_SURR_ENABLED, v) }
        surroundEnabled = v
    }

    fun setSurroundLevel(ctx: Context, lv: Int) {
        val v = lv.coerceIn(0, SURROUND_LABELS.lastIndex)
        edit(ctx) { it.putInt(K_SURR_LEVEL, v).putBoolean(K_SURR_ENABLED, true) }
        surroundLevel = v
        surroundEnabled = true
    }

    fun setReverbEnabled(ctx: Context, v: Boolean) {
        edit(ctx) { it.putBoolean(K_REV_ENABLED, v) }
        reverbEnabled = v
    }

    fun setReverbPreset(ctx: Context, p: Int) {
        val v = p.coerceIn(0, REVERB_LABELS.lastIndex)
        edit(ctx) { it.putInt(K_REV_PRESET, v).putBoolean(K_REV_ENABLED, true) }
        reverbPreset = v
        reverbEnabled = true
    }

    /** 切台/缓冲留白沙沙声开关（独立于其它音效，默认开） */
    fun setTuneNoiseEnabled(ctx: Context, v: Boolean) {
        edit(ctx) { it.putBoolean(K_TUNE_NOISE, v) }
        tuneNoiseEnabled = v
    }

    /** 沙沙声大小（0..1，用户滑块） */
    fun setTuneNoiseVolume(ctx: Context, v: Float) {
        val nv = v.coerceIn(0f, 1f)
        edit(ctx) { it.putFloat(K_TUNE_NOISE_VOL, nv) }
        tuneNoiseVolume = nv
    }

    fun labelOfState(): String = buildList {
        if (bassEnabled) add("低音 ${BASS_LABELS[bassLevel]}")
        if (surroundEnabled) add("环绕 ${SURROUND_LABELS[surroundLevel]}")
        if (reverbEnabled) add("混响 ${REVERB_LABELS[reverbPreset]}")
    }.joinToString(" + ")

    /** 备份恢复：一次写回全部扩展音效状态 */
    fun restore(
        ctx: Context,
        bassEnabled: Boolean, bassLevel: Int,
        surroundEnabled: Boolean, surroundLevel: Int,
        reverbEnabled: Boolean, reverbPreset: Int,
        tuneNoiseEnabled: Boolean = this.tuneNoiseEnabled,
        tuneNoiseVolume: Float = this.tuneNoiseVolume,
    ) {
        init(ctx)
        val bl = bassLevel.coerceIn(0, BASS_LABELS.lastIndex)
        val sl = surroundLevel.coerceIn(0, SURROUND_LABELS.lastIndex)
        val rp = reverbPreset.coerceIn(0, REVERB_LABELS.lastIndex)
        edit(ctx) {
            it.putBoolean(K_BASS_ENABLED, bassEnabled).putInt(K_BASS_LEVEL, bl)
                .putBoolean(K_SURR_ENABLED, surroundEnabled).putInt(K_SURR_LEVEL, sl)
                .putBoolean(K_REV_ENABLED, reverbEnabled).putInt(K_REV_PRESET, rp)
                .putBoolean(K_TUNE_NOISE, tuneNoiseEnabled)
                .putFloat(K_TUNE_NOISE_VOL, tuneNoiseVolume.coerceIn(0f, 1f))
        }
        this.bassEnabled = bassEnabled
        this.bassLevel = bl
        this.surroundEnabled = surroundEnabled
        this.surroundLevel = sl
        this.reverbEnabled = reverbEnabled
        this.reverbPreset = rp
        this.tuneNoiseEnabled = tuneNoiseEnabled
        this.tuneNoiseVolume = tuneNoiseVolume.coerceIn(0f, 1f)
    }
}
