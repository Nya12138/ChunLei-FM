package com.chunlei.radio.player

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Process

/**
 * 用户自定义的「中间过渡声音」播放器（用本地音频文件替换默认调频沙沙声）：
 *  - 独立 MediaPlayer（AudioTrack 媒体流，走系统媒体音量），循环播放用户文件；
 *  - 自管淡入/淡出（约 120ms，10ms 步进 setVolume），与电台淡出/淡入交叉衔接；
 *  - 音量 = 应用内总音量 × 过渡声大小（0..1，直接比例，不再套用静态沙沙的 0.30 标定）。
 */
object TuneCustomSound {
    private const val FADE_MS = 120
    private const val STEP_MS = 10L

    @Volatile
    private var want = false
    @Volatile
    private var volScale = 1f
    @Volatile
    private var level = 0.50f

    private var thread: Thread? = null
    private var path: String? = null
    /** 最近 prepare 失败的文件（同文件不再重复尝试，避免每个 UI 同步都重试失败） */
    @Volatile
    private var failedPath: String? = null

    @Synchronized
    fun start(ctx: Context, filePath: String, volume: Float, noiseLevel: Float = level) {
        volScale = volume.coerceIn(0f, 1f)
        level = noiseLevel.coerceIn(0f, 1f)
        if (path == filePath && thread?.isAlive == true) {
            want = true // 同文件已在播/淡出：直接恢复
            return
        }
        // 源文件变化或线程已退出：旧线程打断退出，起新线程（want 由 launchThread 置 true）
        want = false
        thread?.interrupt()
        thread = null
        path = filePath
        launchThread(ctx.applicationContext, filePath)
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

    /** 该文件是否已确认无法播放（格式不支持/文件损坏）：调用方应回退默认沙沙声 */
    fun failedFor(filePath: String): Boolean = failedPath == filePath

    private fun launchThread(ctx: Context, filePath: String) {
        val t = Thread({ runLoop(ctx, filePath) }, "tune-custom")
        t.isDaemon = true
        thread = t
        want = true
        runCatching { t.start() }
    }

    /** 当前线程是否仍是本对象的活跃播放线程（源切换时旧线程据此尽快退出） */
    private fun isCurrentThread(): Boolean = synchronized(this) { thread === Thread.currentThread() }

    private fun runLoop(ctx: Context, filePath: String) {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
        var mp: MediaPlayer? = null
        try {
            val p = MediaPlayer()
            mp = p
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            p.setDataSource(filePath)
            p.isLooping = true
            p.prepare()
            // 准备期间若源已被替换/线程已被顶替：立刻退出（旧实例交给 finally 释放），避免新旧两声同播
            if (!isCurrentThread()) return
            p.setVolume(0f, 0f)
            p.start()
            val steps = (FADE_MS / STEP_MS).toInt().coerceAtLeast(1)
            var g = 0f
            while (true) {
                if (!isCurrentThread()) break
                if (!want && g <= 0.001f) break
                g = if (want) (g + 1f / steps).coerceAtMost(1f) else (g - 1f / steps).coerceAtLeast(0f)
                val v = g * volScale.coerceIn(0f, 1f) * level.coerceIn(0f, 1f)
                runCatching { p.setVolume(v, v) }
                try {
                    Thread.sleep(STEP_MS)
                } catch (_: InterruptedException) {
                    // 被源切换中断：立即退出（不吞异常）
                    break
                }
            }
        } catch (_: Throwable) {
            // 仅当前线程可改状态，避免覆盖并发 start() 的新请求；记录失败源供上层回退默认沙沙
            synchronized(this) {
                if (thread === Thread.currentThread()) {
                    failedPath = filePath
                    want = false
                }
            }
        } finally {
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            synchronized(this) {
                if (thread === Thread.currentThread()) thread = null
            }
        }
        // 退出瞬间若又有 start 请求（want=true 且线程已空），按当前 path 补起线程；异常后 want=false 不重启
        synchronized(this) {
            val cur = path
            if (want && thread == null && cur != null && failedPath != cur) launchThread(ctx, cur)
        }
    }
}
