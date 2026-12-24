package com.chunlei.radio.player

import android.content.Context

/**
 * 均衡器配置：10 段参考频点（31 / 62 / 125 / 250 / 500 / 1k / 2k / 4k / 8k / 16k Hz，±12dB），存在独立 SharedPreferences。
 * 现由软件 PCM 处理链（[AudioFxProcessor] 的 10 段 RBJ peaking biquad）实时读取 volatile 快照生效，
 * 位于低音增强 / 环绕 / 混响 / 响度均衡 AGC 与限幅器之前（限幅器最后，避免「EQ 限幅后再被抬高」削波），不再依赖系统 Equalizer。
 * 旧版 5 段配置（chunlei_eq 里的 5 个整数）会在初始化时按对数频率插值迁移到 10 段。
 */
object AudioEq {
    private const val FILE = "chunlei_eq"
    private const val K_ENABLED = "enabled"
    private const val K_PRESET = "preset"
    private const val K_BANDS = "bands"

    val REF_FREQS = intArrayOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    val REF_LABELS = listOf("31Hz", "62Hz", "125Hz", "250Hz", "500Hz", "1kHz", "2kHz", "4kHz", "8kHz", "16kHz")
    private val LEGACY_5_FREQS = intArrayOf(62, 230, 910, 3600, 14000)

    val PRESET_NAMES = listOf("默认", "流行", "摇滚", "爵士", "古典", "人声", "低音增强")
    val PRESETS: List<IntArray> = listOf(
        intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
        intArrayOf(-1, 1, 2, 3, 3, 1, 0, 1, 2, 2),
        intArrayOf(4, 3, 2, 0, -1, 0, 2, 3, 4, 4),
        intArrayOf(3, 2, 1, 1, 1, 0, 1, 2, 3, 3),
        intArrayOf(4, 3, 2, 1, 0, 1, 2, 3, 4, 4),
        intArrayOf(-2, -1, 0, 1, 3, 4, 3, 2, 1, 0),
        intArrayOf(6, 5, 4, 3, 1, 0, 0, 0, 0, 0),
    )
    const val CUSTOM = -1
    private const val N = 10

    @Volatile
    private var inited = false

    /** 处理器线程读取的运行时快照（volatile，改设置即生效） */
    @Volatile
    private var rtEnabled: Boolean = false
    @Volatile
    private var rtBands: IntArray = IntArray(N)

    fun init(ctx: Context) {
        if (inited) return
        synchronized(this) {
            if (inited) return
            val sp = p(ctx)
            rtEnabled = sp.getBoolean(K_ENABLED, false)
            val raw = sp.getString(K_BANDS, null)
            val parsed = raw?.split(',')?.mapNotNull { it.trim().toIntOrNull() }
            rtBands = when {
                parsed != null && parsed.size == N -> IntArray(N) { parsed[it].coerceIn(-12, 12) }
                parsed != null && parsed.size == 5 -> migrate5To10(IntArray(5) { parsed[it].coerceIn(-12, 12) })
                else -> {
                    val pr = sp.getInt(K_PRESET, 0).coerceIn(0, PRESETS.lastIndex)
                    PRESETS[pr].copyOf()
                }
            }
            if (parsed != null && parsed.size == 5) {
                // 迁移结果写回 10 段，并标记自定义（迁移曲线与旧预设不完全一致，避免界面高亮旧预设却声音不同）
                sp.edit().putInt(K_PRESET, CUSTOM).putString(K_BANDS, rtBands.joinToString(",")).apply()
            }
            inited = true
        }
    }

    /** 旧 5 段（62/230/910/3600/14000Hz）按对数频率线性插值迁移到新 10 段（纯函数在 AudioFxMath，可单测） */
    private fun migrate5To10(old: IntArray): IntArray =
        AudioFxMath.migrate5To10(old, LEGACY_5_FREQS, REF_FREQS)

    fun runtimeEnabled(): Boolean = rtEnabled
    /** 音频线程内部读取用（避免每缓冲拷贝）；外部如需快照请自行 copyOf */
    fun runtimeBandsRef(): IntArray = rtBands

    fun presetLabel(preset: Int): String =
        if (preset in PRESET_NAMES.indices) PRESET_NAMES[preset] else "自定义"

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean {
        init(ctx)
        return rtEnabled
    }

    fun preset(ctx: Context): Int = p(ctx).getInt(K_PRESET, 0).coerceIn(CUSTOM, PRESETS.lastIndex)

    fun bands(ctx: Context): IntArray {
        init(ctx)
        return rtBands.copyOf()
    }

    fun setEnabled(ctx: Context, v: Boolean) {
        init(ctx)
        p(ctx).edit().putBoolean(K_ENABLED, v).apply()
        rtEnabled = v
    }

    fun setPreset(ctx: Context, idx: Int) {
        init(ctx)
        val i = idx.coerceIn(0, PRESETS.lastIndex)
        p(ctx).edit().putInt(K_PRESET, i).putString(K_BANDS, PRESETS[i].joinToString(",")).putBoolean(K_ENABLED, true).apply()
        rtBands = PRESETS[i].copyOf()
        rtEnabled = true
    }

    fun setBands(ctx: Context, bands: IntArray) {
        init(ctx)
        val arr = IntArray(N) { bands.getOrElse(it) { 0 }.coerceIn(-12, 12) }
        p(ctx).edit().putInt(K_PRESET, CUSTOM)
            .putString(K_BANDS, arr.joinToString(",")).apply()
        rtBands = arr
    }

    /** 备份恢复：一次写回开关/预设/频段（保持预设标签与频段一致） */
    fun restore(ctx: Context, enabled: Boolean, preset: Int, bands: IntArray) {
        init(ctx)
        val arr = IntArray(N) { bands.getOrElse(it) { 0 }.coerceIn(-12, 12) }
        val pv = if (preset in PRESET_NAMES.indices) preset else CUSTOM
        p(ctx).edit().putBoolean(K_ENABLED, enabled).putInt(K_PRESET, pv)
            .putString(K_BANDS, arr.joinToString(",")).apply()
        rtBands = arr
        rtEnabled = enabled
    }
}
