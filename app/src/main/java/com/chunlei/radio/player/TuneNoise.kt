package com.chunlei.radio.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

/**
 * 切台/缓冲留白时的「收音机调频沙沙声」（独立 AudioTrack，不经过 ExoPlayer / 音效链）：
 *  - 声音信号由 [TuneNoiseSynth] 生成（带通白噪 + 慢起伏 + 静电爆点）；本类负责 AudioTrack 流式输出与包络；
 *  - 独立音频线程 16-bit 单声道 44.1kHz；自带约 120ms 淡入/淡出，与电台淡出/淡入做交叉衔接；
 *  - 音量 = 基准幅度 × 应用内音量滑块（start 传入），最终仍受系统媒体音量影响（AudioTrack USAGE_MEDIA）。
 */
object TuneNoise {
    private const val FRAMES = 1024
    private const val FADE_MS = 120

    @Volatile
    private var want = false

    @Volatile
    private var volScale = 1f
    /** 用户可调的沙沙声大小（0..1，默认 0.35；AudioFx.tuneNoiseVolume） */
    @Volatile
    private var level = 0.35f

    private var thread: Thread? = null

    @Synchronized
    fun start(ctx: Context, volume: Float, noiseLevel: Float = level) {
        volScale = volume.coerceIn(0f, 1f)
        level = noiseLevel.coerceIn(0f, 1f)
        want = true
        if (thread?.isAlive != true) launchThread(ctx.applicationContext)
    }

    @Synchronized
    fun setVolume(volume: Float) {
        volScale = volume.coerceIn(0f, 1f)
    }

    @Synchronized
    fun setLevel(noiseLevel: Float) {
        level = noiseLevel.coerceIn(0f, 1f)
    }

    @Synchronized
    fun stop() {
        want = false
    }

    /** 当前是否有播放请求（含淡出收尾） */
    @Synchronized
    fun isRunning(): Boolean = want

    private fun launchThread(ctx: Context) {
        val t = Thread({ runLoop(ctx) }, "tune-noise")
        t.isDaemon = true
        thread = t
        runCatching { t.start() }
    }

    private fun runLoop(ctx: Context) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                TuneNoiseSynth.SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
            )
            val bufBytes = maxOf(minBuf, FRAMES * 2 * 2)
            val attr = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(TuneNoiseSynth.SR)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val t = AudioTrack.Builder()
                .setAudioAttributes(attr)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            track = t
            t.play()
            val buf = ShortArray(FRAMES)
            val synth = TuneNoiseSynth()
            var gain = 0f
            val gainStep = 1f / (FADE_MS / 1000f * TuneNoiseSynth.SR)
            while (true) {
                if (!want && gain <= 1e-4f) break
                // 线性 120ms 淡入/淡出（与电台约 110~200ms 淡出/淡入交叉），逐样本包络在 synth 内更新
                val step = if (want) gainStep else -gainStep
                synth.render(buf, FRAMES, gain, step, volScale * level)
                gain = (gain + step * FRAMES).coerceIn(0f, 1f)
                val written = t.write(buf, 0, FRAMES)
                if (written <= 0) {
                    want = false
                    break
                }
            }
        } catch (_: Throwable) {
            // 音频输出不可用（被占用/服务异常等）时静默失败并停止请求，不影响播放、不无限重启
            want = false
        } finally {
            runCatching { track?.pause() }
            runCatching { track?.flush() }
            runCatching { track?.release() }
            synchronized(this) {
                if (thread === Thread.currentThread()) thread = null
            }
        }
        // 若退出瞬间又被 start() 请求（want=true），补起一个线程，避免丢请求
        synchronized(this) {
            if (want && thread?.isAlive != true) launchThread(ctx)
        }
    }
}
