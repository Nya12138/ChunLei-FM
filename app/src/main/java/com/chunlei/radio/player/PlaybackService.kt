package com.chunlei.radio.player

import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 后台播放服务：
 *  - MediaSessionService + ExoPlayer，自动提供通知栏 / 锁屏媒体控制
 *  - 直播音频调优：LoadControl 缓冲参数、HTTP 超时、允许跨协议重定向（http→https）
 *  - 音频焦点自动避让、耳机拔出自动暂停、熄屏继续播放（WakeMode）
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        // 四套主题化的常驻通知控制台
        ThemedNotificationProvider.ensureChannel(this)
        setMediaNotificationProvider(ThemedNotificationProvider(this))

        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(10_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("ChunleiRadio/1.0 (Android)")

        // 直播电台：小缓冲快起播，同时留出抗抖动余量
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 40_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500,
            )
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // 音频旁路：解码后的 PCM 用于实时频谱（只读不改声音），供 UI 波形/均衡条/电台卡片读取
        val renderersFactory = TapRenderersFactory(this, AudioTapProcessor())
        val p = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player = p
        RadioBridge.player = p
        mediaSession = MediaSession.Builder(this, p).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        RadioBridge.player = null
        mediaSession?.let { s ->
            s.player.release()
            s.release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }
}
