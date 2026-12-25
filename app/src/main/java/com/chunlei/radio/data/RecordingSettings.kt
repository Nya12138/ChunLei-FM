package com.chunlei.radio.data

import android.content.Context

/**
 * 录音功能设置持久化（SharedPreferences `chunlei_rec`）：
 *  - enabled：录音功能总开关（默认开；关闭后底部「录音」页与播放页录制按钮隐藏，已录制文件保留）；
 *  - format：WAV（无损）/ M4A（AAC 压缩）；
 *  - sampleRate：0 = 跟随音频流原始采样率，或 44100 / 48000；
 *  - channels：2 = 立体声 / 1 = 单声道；
 *  - aacBitrate：AAC 码率 kbps（96 / 128 / 192，仅 M4A 生效）。
 * 修改在「下一次录制」生效（录制中的会话保持开始时的配置）。
 */
object RecordingSettings {
    private const val PREFS = "chunlei_rec"
    private const val K_ENABLED = "enabled"
    private const val K_FORMAT = "format"
    private const val K_RATE = "sample_rate"
    private const val K_CHANNELS = "channels"
    private const val K_AAC_BITRATE = "aac_bitrate"

    const val SAMPLE_FOLLOW = 0
    val SAMPLE_RATE_OPTIONS = listOf(SAMPLE_FOLLOW, 44100, 48000)
    val BITRATE_OPTIONS = listOf(96, 128, 192)
    const val BITRATE_DEFAULT = 128

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx).getBoolean(K_ENABLED, true)

    fun setEnabled(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(K_ENABLED, v).apply()
    }

    fun format(ctx: Context): String = RecFormat.of(prefs(ctx).getString(K_FORMAT, RecFormat.WAV))

    fun setFormat(ctx: Context, f: String) {
        prefs(ctx).edit().putString(K_FORMAT, RecFormat.of(f)).apply()
    }

    fun sampleRate(ctx: Context): Int =
        prefs(ctx).getInt(K_RATE, SAMPLE_FOLLOW).let { if (it in SAMPLE_RATE_OPTIONS) it else SAMPLE_FOLLOW }

    fun setSampleRate(ctx: Context, rate: Int) {
        val v = if (rate in SAMPLE_RATE_OPTIONS) rate else SAMPLE_FOLLOW
        prefs(ctx).edit().putInt(K_RATE, v).apply()
    }

    fun channels(ctx: Context): Int = if (prefs(ctx).getInt(K_CHANNELS, 2) == 1) 1 else 2

    fun setChannels(ctx: Context, ch: Int) {
        prefs(ctx).edit().putInt(K_CHANNELS, if (ch == 1) 1 else 2).apply()
    }

    fun aacBitrateKbps(ctx: Context): Int =
        prefs(ctx).getInt(K_AAC_BITRATE, BITRATE_DEFAULT).let { if (it in BITRATE_OPTIONS) it else BITRATE_DEFAULT }

    fun setAacBitrateKbps(ctx: Context, kbps: Int) {
        val v = if (kbps in BITRATE_OPTIONS) kbps else BITRATE_DEFAULT
        prefs(ctx).edit().putInt(K_AAC_BITRATE, v).apply()
    }

    fun config(ctx: Context): RecConfig = RecConfig(
        format = format(ctx),
        sampleRate = sampleRate(ctx),
        channels = channels(ctx),
        aacBitrateKbps = aacBitrateKbps(ctx),
    )
}
