package com.chunlei.radio.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.io.File

/**
 * 用户自定义的「中间过渡声音」播放器（用本地音频文件替换默认调频沙沙声）：
 *  - 独立 ExoPlayer（USAGE_MEDIA、循环 REPEAT_MODE_ONE），渲染器使用 [AudioTapProcessor]（secondary 旁路）
 *    → 实际解码 PCM 喂给 [AudioSpectrum]，过渡期间频谱与自定义声音同步；
 *  - 主线程 Handler 每 10ms 步进约 120ms 淡入/淡出（player.volume），与电台淡出/淡入交叉衔接；
 *  - 音量 = 应用内总音量 × 过渡声大小（0..1，直接比例，不套静态沙沙 0.30 标定；系统媒体音量自动叠加）。
 */
object TuneCustomSound {
    private const val FADE_MS = 120
    private const val STEP_MS = 10L

    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var path: String? = null
    private var gain = 0f
    @Volatile
    private var want = false
    @Volatile
    private var volScale = 1f
    @Volatile
    private var level = 0.50f
    /** 最近 prepare/播放失败的文件（同文件不再重复尝试，供上层回退默认沙沙） */
    @Volatile
    private var failedPath: String? = null
    /** start/stop 请求序号：防止非主线程 post 的启动在之后 stop() 后仍被延迟执行 */
    private val startSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var notReadyTicks = 0

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            val steps = (FADE_MS / STEP_MS).toInt().coerceAtLeast(1)
            if (!want && gain <= 0.001f) {
                releaseInternal()
                return
            }
            // 未 READY：冻结当前 gain（初始淡入前=0 等待出声；中途缓冲则保持当前音量，不硬静音也不跳满）；
            // 初始阶段 2s 内一直未 READY（IDLE/ENDED/损坏）→ 记失败停请求（上层回退默认沙沙）
            if (want && p.playbackState != Player.STATE_READY) {
                if (gain <= 0.001f) {
                    notReadyTicks++
                    if (notReadyTicks > 200) {
                        failedPath = path
                        want = false
                    }
                } else {
                    notReadyTicks = 0
                }
                runCatching { p.volume = gain * volScale.coerceIn(0f, 1f) * level.coerceIn(0f, 1f) }
                main.postDelayed(this, STEP_MS)
                return
            }
            notReadyTicks = 0
            gain = if (want) (gain + 1f / steps).coerceAtMost(1f) else (gain - 1f / steps).coerceAtLeast(0f)
            runCatching { p.volume = gain * volScale.coerceIn(0f, 1f) * level.coerceIn(0f, 1f) }
            main.postDelayed(this, STEP_MS)
        }
    }

    @Synchronized
    fun start(ctx: Context, filePath: String, volume: Float, noiseLevel: Float = level) {
        val app = ctx.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            val seq = startSeq.incrementAndGet()
            main.post { if (startSeq.get() == seq) start(app, filePath, volume, noiseLevel) }
            return
        }
        startSeq.incrementAndGet()
        volScale = volume.coerceIn(0f, 1f)
        level = noiseLevel.coerceIn(0f, 1f)
        if (path == filePath && player != null && failedPath != filePath) {
            want = true
            notReadyTicks = 0
            main.removeCallbacks(tick)
            main.post(tick)
            return
        }
        releaseInternal()
        path = filePath
        want = true
        gain = 0f
        notReadyTicks = 0
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build()
            val p = ExoPlayer.Builder(
                app,
                TapRenderersFactory(app, arrayOf(AudioTapProcessor(secondary = true))),
            ).setAudioAttributes(attrs, false).build()
            player = p
            p.repeatMode = Player.REPEAT_MODE_ONE
            p.volume = 0f
            p.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (path == filePath) {
                        failedPath = filePath
                        want = false
                    }
                }
            })
            p.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(filePath))))
            p.prepare()
            p.playWhenReady = true
            main.removeCallbacks(tick)
            main.post(tick)
        } catch (_: Throwable) {
            failedPath = filePath
            want = false
            releaseInternal()
        }
    }

    fun setVolume(volume: Float) {
        volScale = volume.coerceIn(0f, 1f)
    }

    fun setLevel(noiseLevel: Float) {
        level = noiseLevel.coerceIn(0f, 1f)
    }

    @Synchronized
    fun stop() {
        startSeq.incrementAndGet() // 作废尚未执行的 post 启动请求
        want = false
        if (player != null && Looper.myLooper() == Looper.getMainLooper()) {
            main.removeCallbacks(tick)
            main.post(tick)
        }
    }

    /** 该文件是否已确认无法播放（格式不支持/文件损坏）：调用方应回退默认沙沙声 */
    fun failedFor(filePath: String): Boolean = failedPath == filePath

    private fun releaseInternal() {
        main.removeCallbacks(tick)
        val p = player
        player = null
        path = null
        gain = 0f
        runCatching { p?.release() }
    }
}
