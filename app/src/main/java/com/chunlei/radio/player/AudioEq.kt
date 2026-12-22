package com.chunlei.radio.player

import android.content.Context
import android.media.audiofx.Equalizer
import kotlin.math.ln

/**
 * 均衡器配置：5 段参考频点（62 / 230 / 910 / 3600 / 14000 Hz，±12dB），存在独立 SharedPreferences。
 * 播放服务按设备实际频段做对数插值映射后写入系统 Equalizer。
 */
object AudioEq {
    private const val FILE = "chunlei_eq"
    private const val K_ENABLED = "enabled"
    private const val K_PRESET = "preset"
    private const val K_BANDS = "bands"

    val REF_FREQS = intArrayOf(62, 230, 910, 3600, 14000)
    val REF_LABELS = listOf("62Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")

    val PRESET_NAMES = listOf("默认", "流行", "摇滚", "爵士", "古典", "人声", "低音增强")
    val PRESETS: List<IntArray> = listOf(
        intArrayOf(0, 0, 0, 0, 0),
        intArrayOf(-1, 2, 4, 3, 1),
        intArrayOf(5, 3, -1, 2, 4),
        intArrayOf(3, 1, 0, 2, 3),
        intArrayOf(4, 2, 0, 2, 4),
        intArrayOf(-2, 0, 3, 4, 1),
        intArrayOf(6, 4, 1, 0, 0),
    )
    const val CUSTOM = -1

    fun presetLabel(preset: Int): String =
        if (preset in PRESET_NAMES.indices) PRESET_NAMES[preset] else "自定义"

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = p(ctx).getBoolean(K_ENABLED, false)
    fun preset(ctx: Context): Int = p(ctx).getInt(K_PRESET, 0).coerceIn(CUSTOM, PRESETS.lastIndex)

    fun bands(ctx: Context): IntArray {
        val raw = p(ctx).getString(K_BANDS, null)
        if (raw != null) {
            val arr = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
            if (arr.size == 5) return IntArray(5) { arr[it].coerceIn(-12, 12) }
        }
        val pr = preset(ctx)
        return if (pr in PRESETS.indices) PRESETS[pr].copyOf() else IntArray(5)
    }

    fun setEnabled(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean(K_ENABLED, v).apply() }

    fun setPreset(ctx: Context, idx: Int) {
        val i = idx.coerceIn(0, PRESETS.lastIndex)
        p(ctx).edit().putInt(K_PRESET, i).putString(K_BANDS, PRESETS[i].joinToString(",")).apply()
    }

    fun setBands(ctx: Context, bands: IntArray) {
        p(ctx).edit().putInt(K_PRESET, CUSTOM)
            .putString(K_BANDS, bands.joinToString(",") { it.coerceIn(-12, 12).toString() }).apply()
    }

    /** 5 段参考增益 → 设备实际频段（按对数频率线性插值） */
    fun mapToFreqs(ref: IntArray, deviceFreqsHz: IntArray): IntArray {
        val n = deviceFreqsHz.size
        if (n == 0) return IntArray(0)
        val refLog = DoubleArray(ref.size) { ln(REF_FREQS[it.coerceAtMost(REF_FREQS.lastIndex)].toDouble()) }
        return IntArray(n) { i ->
            val f = ln(deviceFreqsHz[i].coerceAtLeast(20).toDouble())
            when {
                f <= refLog[0] -> ref[0]
                f >= refLog[refLog.lastIndex] -> ref[ref.lastIndex]
                else -> {
                    var k = 0
                    while (k < refLog.size - 2 && f > refLog[k + 1]) k++
                    val t = ((f - refLog[k]) / (refLog[k + 1] - refLog[k])).toFloat().coerceIn(0f, 1f)
                    Math.round(ref[k] + (ref[k + 1] - ref[k]) * t)
                }
            }
        }
    }
}

/** 正在运行的均衡器（跟随 ExoPlayer 音频会话；与 ViewModel 同进程，可随时热更新） */
object AudioEqController {
    private var eq: Equalizer? = null

    @Synchronized
    fun attach(ctx: Context, audioSessionId: Int) {
        runCatching {
            releaseLocked()
            if (audioSessionId <= 0) return
            val e = Equalizer(0, audioSessionId)
            eq = e
            applyTo(ctx, e)
        }
    }

    @Synchronized
    fun apply(ctx: Context) {
        runCatching { eq?.let { applyTo(ctx, it) } }
    }

    @Synchronized
    fun isAttached(): Boolean = runCatching { eq?.hasControl() == true }.getOrDefault(false)

    @Synchronized
    fun release() { releaseLocked() }

    private fun releaseLocked() {
        runCatching { eq?.release() }
        eq = null
    }

    private fun applyTo(ctx: Context, e: Equalizer) {
        val enabled = AudioEq.isEnabled(ctx)
        runCatching { e.enabled = enabled }
        if (!enabled) return
        val ref = AudioEq.bands(ctx)
        val nb = runCatching { e.numberOfBands.toInt() }.getOrDefault(0)
        if (nb <= 0) return
        val freqs = IntArray(nb) { b -> runCatching { e.getCenterFreq(b.toShort()) / 1000 }.getOrDefault(0) }
        val mapped = AudioEq.mapToFreqs(ref, freqs)
        val range = runCatching { e.bandLevelRange }.getOrNull()
        val lo = range?.getOrNull(0)?.toInt() ?: -1500
        val hi = range?.getOrNull(1)?.toInt() ?: 1500
        for (b in 0 until nb) {
            val mb = (mapped.getOrElse(b) { 0 } * 100).coerceIn(lo, hi)
            runCatching { e.setBandLevel(b.toShort(), mb.toShort()) }
        }
    }
}
