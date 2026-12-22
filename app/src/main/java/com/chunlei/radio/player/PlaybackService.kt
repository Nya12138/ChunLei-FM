package com.chunlei.radio.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.ParserException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.google.common.collect.ImmutableList
import androidx.media3.session.MediaNotification
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.chunlei.radio.MainActivity
import com.chunlei.radio.R

/**
 * 后台播放服务：
 *  - MediaSessionService + ExoPlayer，自动提供通知栏 / 锁屏媒体控制
 *  - 方向盘 / 蓝牙耳机 / 系统媒体控件的 上一台 / 下一台 走 MediaSession 的 seekToNext/seekToPrevious
 *    （单电台播放器默认没有 next/prev 队列，这里用 ForwardingPlayer 接管这两个命令并转给 RadioBridge 切台）
 *  - 直播音频调优：LoadControl 缓冲参数、HTTP 超时、允许跨协议重定向（http→https）
 *  - 音频焦点自动避让、耳机拔出自动暂停、熄屏继续播放（WakeMode）
 *  - 灵动岛 / 胶囊兼容：可切换系统 MediaStyle 通知（管理页开关，默认四套主题通知）
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var themedPlayer: CarControlPlayer? = null
    private var nudgePlayer: NudgePlayer? = null
    private var eqSessionId: Int = 0
    private var eqRetryCount: Int = 0

    override fun onCreate() {
        super.onCreate()
        inst = this

        val httpFactory = DefaultHttpDataSource.Factory()
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(16_000)
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("ChunleiRadio/1.0 (Android)")

        // 直播电台缓冲策略（参考 ExoPlayer DefaultLoadControl 语义 + VLC 网络缓存/mpv 预读/ffplay 预缓冲思路）：
        //  起播/重缓冲阈值低（2s / 5s）→ 快速出声、恢复后等 5s 缓冲再继续，弱网下多攒一点余量避免刚恢复又断
        //  常态预存 15s、最大 120s（HLS 直播短窗口也能持续提前拉分片，带宽抖动时靠这段余量顶住）
        //  prioritizeTimeOverSizeThresholds：以时长为先，不会因字节上限提前停止预存
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 120_000,
                /* bufferForPlaybackMs = */ 2_000,
                /* bufferForPlaybackAfterRebufferMs = */ 5_000,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(0, false)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        // 音频旁路：解码后的 PCM 用于实时频谱（只读不改声音），供 UI 波形/均衡条/电台卡片读取
        val renderersFactory = TapRenderersFactory(this, AudioTapProcessor())
        // 快速失败切换：直播流出错时 ExoPlayer 默认要重试 6 次（退避 0/1/2/3/4/5s）才报错，
        // 弱网/限速源卡住会拖十几秒；这里最多立即重试 1 次，再失败立刻交给 VM 切下一候选源
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)
            .setLoadErrorHandlingPolicy(FastFailoverPolicy())
        val p = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player = p
        RadioBridge.player = p

        // 均衡器：给播放器固定一个音频会话 ID，EQ 直接挂在该会话上（无音频轨道时创建也不会崩）
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            val sid = am.generateAudioSessionId()
            if (sid > 0) {
                eqSessionId = sid
                p.setAudioSessionId(sid)
                AudioEqController.attach(this, sid)
            }
        }
        // 均衡器初始化若失败（无音频轨/系统异常）：每次 READY 时重试一次，避免 UI 显示已开启但无效果
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && eqSessionId > 0 && !AudioEqController.isAttached() && eqRetryCount < 3) {
                    eqRetryCount++
                    AudioEqController.attach(this@PlaybackService, eqSessionId)
                }
            }
        })

        // 方向盘 / 蓝牙按键：把 next/prev 命令接管成「切台」
        val carPlayer = CarControlPlayer(this, p)
        themedPlayer = carPlayer
        // 原子岛触发用：只对会话层伪装 PAUSED→PLAYING，不真正暂停底层音频
        val np = NudgePlayer(carPlayer)
        nudgePlayer = np

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaSession.Builder(this, np)
            .setSessionActivity(openApp)
            .setCallback(sessionCallback)
            .build()

        applyNotificationStyle()
    }


    /** 通知 / 灵动岛 / 锁屏控制台里的「收藏」按钮：自定义会话命令 */
    private val favCommand = SessionCommand("com.chunlei.radio.action.FAV", Bundle.EMPTY)

    /** vivo 原子岛 / 原子随身听 的收藏动作（vivo 媒体组件固定 action 名） */
    private val vivoFavCommand = SessionCommand("cn.wenyu.bodian.media.favorite", Bundle.EMPTY)

    /** 通知 / 灵动岛 / 锁屏上的三个按钮：上一台、收藏（实心/空心随收藏状态）、下一台 */
    private fun buildButtons(fav: Boolean): List<CommandButton> = listOf(
        CommandButton.Builder()
            .setPlayerCommand(Player.COMMAND_SEEK_TO_PREVIOUS)
            .setIconResId(R.drawable.ic_notif_prev)
            .setDisplayName("上一台")
            .build(),
        CommandButton.Builder()
            .setSessionCommand(favCommand)
            .setIconResId(if (fav) R.drawable.ic_notif_fav else R.drawable.ic_notif_fav_off)
            .setDisplayName(if (fav) "已收藏" else "收藏")
            .build(),
        CommandButton.Builder()
            .setPlayerCommand(Player.COMMAND_SEEK_TO_NEXT)
            .setIconResId(R.drawable.ic_notif_next)
            .setDisplayName("下一台")
            .build(),
    )

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val cmds = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(favCommand)
                .add(vivoFavCommand)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(cmds)
                .setMediaButtonPreferences(buildButtons(RadioBridge.isFav?.invoke() ?: false))
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == favCommand.customAction ||
                customCommand.customAction == vivoFavCommand.customAction
            ) {
                RadioBridge.handleAction(this@PlaybackService, RadioBridge.ACTION_FAV)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    /** 收藏状态变化 / 切台时刷新会话按钮图标（通知栏、灵动岛、锁屏同步） */
    private fun refreshFavButton() {
        runCatching { mediaSession?.setMediaButtonPreferences(buildButtons(RadioBridge.isFav?.invoke() ?: false)) }
    }

    /** 根据设置切换通知样式：灵动岛兼容（系统 MediaStyle）或 四套主题通知 */
    private fun applyNotificationStyle() {
        val island = islandCompat(this)
        if (island) {
            val sys = DefaultMediaNotificationProvider(this)
            sys.setSmallIcon(R.drawable.ic_stat_radio)
            // 包一层补 FLAG_ONGOING_EVENT：vivo 原子岛等系统胶囊只认 IsOngoing 的媒体通知
            setMediaNotificationProvider(OngoingNotificationProvider(sys))
        } else {
            ThemedNotificationProvider.ensureChannel(this)
            setMediaNotificationProvider(ThemedNotificationProvider(this))
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        inst = null
        RadioBridge.player = null
        runCatching { AudioEqController.release() }
        runCatching { nudgePlayer?.dispose() }
        nudgePlayer = null
        mediaSession?.let { s ->
            s.player.release()
            s.release()
        }
        mediaSession = null
        player = null
        themedPlayer = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var inst: PlaybackService? = null

        private const val PREFS = "radio_state"
        private const val KEY_ISLAND = "island"

        /** 是否启用「灵动岛 / 胶囊兼容」（系统 MediaStyle 通知） */
        fun islandCompat(context: Context): Boolean =
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_ISLAND, false)
            }.getOrDefault(false)

        /** 设置切换后立即应用（服务在跑时） */
        fun reapplyNotificationStyle(context: Context) {
            runCatching { inst?.applyNotificationStyle() }
        }

        /** 收藏状态变化时刷新按钮图标 */
        fun refreshFavButton() {
            runCatching { inst?.refreshFavButton() }
        }

        /** 均衡器设置变化后立即应用 */
        fun applyEq() {
            runCatching { inst?.let { AudioEqController.apply(it) } }
        }

        /** 退后台时触发原子岛：仅会话层短暂 PAUSED→PLAYING（底层音频不中断） */
        fun nudgeIsland() {
            runCatching { inst?.nudgePlayer?.startNudge(1200L) }
        }

        /** 回到前台：立即恢复会话层为 PLAYING */
        fun cancelIslandNudge() {
            runCatching { inst?.nudgePlayer?.cancelNudge() }
        }

        /** 当前节目文本（含时间）：仅在会话层伪饰 MediaMetadata.artist，不改底层播放器/不中断音频 */
        fun updateProgramText(text: String?) {
            runCatching { inst?.nudgePlayer?.setProgramText(text) }
        }
    }
}

/**
 * 播放器包装：
 *  - 对外声明支持 上一台 / 下一台 命令（系统媒体控件、车机方向盘、蓝牙 AVRCP 才会显示/派发）
 *  - 把 seekToNext/seekToPrevious 还原成「切台」交给 [RadioBridge]（ViewModel 在场走完整逻辑，否则用本地队列兜底）
 */
@OptIn(UnstableApi::class)
private class CarControlPlayer(private val context: Context, player: Player) : ForwardingPlayer(player) {

    override fun getAvailableCommands(): Player.Commands =
        super.getAvailableCommands().buildUpon()
            .add(Player.COMMAND_SEEK_TO_NEXT)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS)
            .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            .build()

    // ForwardingPlayer 的 isCommandAvailable 默认直接问被包装的 player，这里一并接管，
    // 否则系统（方向盘 / 蓝牙 / 锁屏控件）看不到「下一台 / 上一台」按钮
    override fun isCommandAvailable(command: Int): Boolean =
        when (command) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
            else -> super.isCommandAvailable(command)
        }

    override fun seekToNext() = step(1)

    override fun seekToPrevious() = step(-1)

    override fun seekToNextMediaItem() = step(1)

    override fun seekToPreviousMediaItem() = step(-1)

    private fun step(dir: Int) {
        RadioBridge.handleAction(
            context,
            if (dir > 0) RadioBridge.ACTION_NEXT else RadioBridge.ACTION_PREV,
        )
    }
}


/**
 * 原子岛触发包装：@Volatile fakePaused=true 时仅对 MediaSession/控制器/通知 报告 PAUSED，
 * 底层 ExoPlayer 的音频继续播放（不静音），恢复后报告 PLAYING。
 * 自己维护监听器列表，状态翻转时手动派发 onPlaybackStateChanged / onIsPlayingChanged / onPlayWhenReadyChanged。
 */
@OptIn(UnstableApi::class)
private class NudgePlayer(player: Player) : ForwardingPlayer(player) {
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val singleListeners = java.util.concurrent.CopyOnWriteArrayList<Player.Listener>()

    @Volatile
    private var fakePaused = false
    @Volatile
    private var cancelled = false

    /** 当前节目文本（如“节目：一起涛客吧 · 22:00–23:00”），非空时替换会话层 artist（通知/原子岛第二行） */
    @Volatile
    private var programText: String? = null

    private val restoreRunnable = Runnable {
        if (!cancelled && fakePaused) {
            fakePaused = false
            emitState()
        }
    }

    override fun addListener(listener: Player.Listener) {
        if (!singleListeners.contains(listener)) singleListeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        singleListeners.remove(listener)
        super.removeListener(listener)
    }

    private fun decorate(md: MediaMetadata): MediaMetadata {
        val t = programText
        if (t.isNullOrBlank()) return md
        return md.buildUpon().setArtist(t).build()
    }

    override fun getMediaMetadata(): MediaMetadata = decorate(super.getMediaMetadata())

    override fun getCurrentMediaItem(): MediaItem? {
        val item = super.getCurrentMediaItem() ?: return null
        val dec = decorate(item.mediaMetadata)
        return if (dec === item.mediaMetadata) item else item.buildUpon().setMediaMetadata(dec).build()
    }

    fun setProgramText(text: String?) = onMain {
        if (programText == text) return@onMain
        programText = text
        val md = getMediaMetadata()
        val events = Player.Events(
            androidx.media3.common.FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build()
        )
        for (l in singleListeners.toList()) {
            runCatching {
                l.onMediaMetadataChanged(md)
                l.onEvents(this, events)
            }
        }
    }

    override fun isPlaying(): Boolean = if (fakePaused) false else super.isPlaying()

    override fun getPlayWhenReady(): Boolean = if (fakePaused) false else super.getPlayWhenReady()

    override fun getPlaybackState(): Int {
        if (!fakePaused) return super.getPlaybackState()
        val s = super.getPlaybackState()
        return if (s == Player.STATE_BUFFERING || s == Player.STATE_IDLE || s == Player.STATE_ENDED) s else Player.STATE_READY
    }

    private fun onMain(block: () -> Unit) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun startNudge(ms: Long) = onMain {
        if (cancelled || fakePaused) return@onMain
        if (!super.isPlaying()) return@onMain
        fakePaused = true
        emitState()
        mainHandler.removeCallbacks(restoreRunnable)
        mainHandler.postDelayed(restoreRunnable, ms)
    }

    fun cancelNudge() = onMain {
        mainHandler.removeCallbacks(restoreRunnable)
        if (fakePaused && !cancelled) {
            fakePaused = false
            emitState()
        }
    }

    fun dispose() = onMain {
        cancelNudge()
        cancelled = true
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun emitState() {
        val state = getPlaybackState()
        val playing = isPlaying()
        val pwr = getPlayWhenReady()
        // MediaSession 依赖 onEvents(Player, Events) 同步会话状态；只调单项回调在 Media3 会话链路里可能被忽略
        val events = Player.Events(
            androidx.media3.common.FlagSet.Builder()
                .add(Player.EVENT_PLAYBACK_STATE_CHANGED)
                .add(Player.EVENT_PLAY_WHEN_READY_CHANGED)
                .add(Player.EVENT_IS_PLAYING_CHANGED)
                .build()
        )
        for (l in singleListeners.toList()) {
            runCatching {
                l.onEvents(this, events)
                l.onPlaybackStateChanged(state)
                l.onIsPlayingChanged(playing)
                l.onPlayWhenReadyChanged(pwr, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            }
        }
    }
}

/**
 * 转发 [DefaultMediaNotificationProvider]（系统 MediaStyle 通知），仅补一个 FLAG_ONGOING_EVENT 标记。
 * 背景：R8/新版本后系统 MediaStyle 通知不带 ONGOING 标记，vivo 原子岛判定 IsOngoing=false 就不显示胶囊。
 */
@OptIn(UnstableApi::class)
private class OngoingNotificationProvider(
    private val base: DefaultMediaNotificationProvider,
) : MediaNotification.Provider {
    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        callback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val mn = base.createNotification(mediaSession, customLayout, actionFactory, callback)
        mn.notification.flags = mn.notification.flags or android.app.Notification.FLAG_ONGOING_EVENT
        return mn
    }

    override fun handleCustomCommand(mediaSession: MediaSession, action: String, extras: Bundle): Boolean =
        base.handleCustomCommand(mediaSession, action, extras)
}

/**
 * 弱网快速切源策略（配合 VM 的候选源机制）：
 *  - DefaultLoadErrorHandlingPolicy 默认对直播 progressive 流允许失败 6 次才抛错，退避 0/1/2/3/4/5s，
 *    弱网/限速源卡住要十几秒才把错误交到上层，期间界面一直显示缓冲；
 *  - 这里改成最多立即重试 1 次（延迟 0ms），再失败立刻抛出 onPlayerError → VM.tryNextCandidate 切下一候选源；
 *  - 解析类错误（ParserException/FileNotFoundException）重试无意义，直接放弃。
 */
@OptIn(UnstableApi::class)
private class FastFailoverPolicy : DefaultLoadErrorHandlingPolicy(1) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val e = loadErrorInfo.exception
        if (e is ParserException || e is java.io.FileNotFoundException) return C.TIME_UNSET
        return 0L
    }
}
