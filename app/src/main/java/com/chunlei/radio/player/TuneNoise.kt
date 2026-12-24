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
 *  - 音量 = 合成基准 × 沙沙大小标定（50% = 原 15% 正常音量，见 [TuneNoiseSynth.LEVEL_SPAN]）× 应用内总音量滑块
 *    × 系统媒体音量（AudioTrack USAGE_MEDIA），三者共同控制。
 */
object TuneNoise {
    private const val FRAMES = 1024
    private const val FADE_MS = 120

    @Volatile
    private var want = false

    @Volatile
    private var volScale = 1f
    /** 用户可调的沙沙声大小（0..1 滑块；新标定 50% = 原 15% 正常音量，默认 0.50） */
    @Volatile
    private var level = AudioFx.TUNE_NOISE_VOLUME_DEFAULT
    /** 用户可调的沙沙起伏感（0..1 滑块，默认 0.50 → 深度 0.225 ≈ 0.55~1.0 起伏） */
    @Volatile
    private var flutter = AudioFx.TUNE_NOISE_FLUTTER_DEFAULT

    private var thread: Thread? = null

    @Synchronized
    fun start(
        ctx: Context,
        volume: Float,
        noiseLevel: Float = level,
        flutterPct: Float = flutter,
    ) {
        volScale = volume.coerceIn(0f, 1f)
        level = noiseLevel.coerceIn(0f, 1f)
        flutter = flutterPct.coerceIn(0f, 1f)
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
    fun setFlutter(flutterPct: Float) {
        flutter = flutterPct.coerceIn(0f, 1f)
    }

    @Synchronized
    fun stop() {
        want = false
    }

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
            // AudioTrack 缓冲时长（帧数=bytes/2，16-bit 单声道）：用于把沙沙声样本按“实际可听时间”喂给频谱
            val noiseBufferMs = ((bufBytes / 2L) * 1000L / TuneNoiseSynth.SR).toInt()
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
                // 线性 120ms 淡入/淡出（与电台约 110~200ms 淡出/淡入交叉），逐样本包络在 synth 内更新；
                // 应用总音量 volScale × 沙沙大小标定（50% = 原 15%）；系统媒体音量由 AudioTrack 自动叠加
                val step = if (want) gainStep else -gainStep
                synth.render(
                    buf, FRAMES, gain, step,
                    volScale * TuneNoiseSynth.calibratedLevel(level),
                    TuneNoiseSynth.calibratedFlutter(flutter),
                )
                gain = (gain + step * FRAMES).coerceIn(0f, 1f)
                val written = t.write(buf, 0, FRAMES)
                if (written <= 0) {
                    want = false
                    break
                }
                // 真实输出样本喂给频谱（按 AudioTrack 缓冲+系统延迟记可听时间），过渡期间频谱与沙沙声同步
                AudioSpectrum.feedNoise(buf, FRAMES, TuneNoiseSynth.SR, noiseBufferMs)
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
