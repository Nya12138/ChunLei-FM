package com.chunlei.radio.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.chunlei.radio.MainActivity
import com.chunlei.radio.R
import com.google.common.collect.ImmutableList

/**
 * 四套主题化的「通知中心常驻播放控制台」：
 *  ink   —— 黑底 + 珊瑚橙波形数字，极简两栏
 *  glass —— 浅色毛玻璃卡片 + 渐变字块 + 渐变播放键
 *  signal—— 白卡粗黑描边 + 硬阴影 + 蓝/荧光黄块
 *  halo  —— 纯黑 + 霓虹渐变条与渐变播放键
 *
 * 主题取自当前播放项 MediaMetadata.extras["theme"]（由 ViewModel 写入，切主题时热更新）。
 * 三个按钮（上一个电台 / 播放暂停 / 下一个电台）通过应用内广播交给 [RadioBridge] 处理。
 */
@OptIn(UnstableApi::class)
class ThemedNotificationProvider(private val context: Context) : MediaNotification.Provider {

    private data class Look(
        val layout: Int,
        val bg: Int,
        val color: Int,
        val bandBg: Int?,
        val bandText: Int,
        val freqText: Int,
        val nameText: Int,
        val metaText: Int,
        val stateText: Int,
        val tileBg: Int?,
        val playBg: Int,
        val playIcon: Int,
        val ctrl: Int,
        val ctrlBg: Int?,
        val bar: Int?,
        val showFreq: Boolean = true,
    )

    override fun createNotification(
        mediaSession: MediaSession,
        customLayout: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification {
        val player = mediaSession.player
        val md: MediaMetadata = player.currentMediaItem?.mediaMetadata ?: MediaMetadata.EMPTY
        val extras: Bundle? = md.extras

        val themeKey = extras?.getString(EXTRA_THEME) ?: "ink"
        val look = lookOf(themeKey)
        val rawBand = extras?.getString(EXTRA_BAND).orEmpty()
        val freq = extras?.getString(EXTRA_FREQ).orEmpty()
        val hasFreq = freq.isNotBlank()
        val band = if (hasFreq) rawBand.ifBlank { "FM" } else "RADIO"
        val name = md.title?.toString()?.takeIf { it.isNotBlank() } ?: "未选台"
        val meta = md.artist?.toString().orEmpty()
        val hasItem = player.currentMediaItem != null
        val playing = player.isPlaying
        val buffering = player.playbackState == Player.STATE_BUFFERING
        val stateText = when {
            !hasItem -> "待机"
            buffering -> "缓冲中…"
            playing -> "正在播放"
            player.playbackState == Player.STATE_ENDED -> "已结束"
            else -> "已暂停"
        }

        val togglePi = actionIntent(RadioBridge.ACTION_TOGGLE, 101)
        val prevPi = actionIntent(RadioBridge.ACTION_PREV, 102)
        val nextPi = actionIntent(RadioBridge.ACTION_NEXT, 103)
        val contentPi = PendingIntent.getActivity(
            context, 1,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val rv = RemoteViews(context.packageName, look.layout)
        rv.setInt(R.id.notif_root, "setBackgroundResource", look.bg)

        // 波段标签
        rv.setTextViewText(R.id.notif_band, band)
        rv.setTextColor(R.id.notif_band, look.bandText)
        if (look.bandBg != null) rv.setInt(R.id.notif_band, "setBackgroundResource", look.bandBg)

        // 状态
        rv.setTextViewText(R.id.notif_state, stateText)
        rv.setTextColor(R.id.notif_state, look.stateText)

        // 有真实频点才显示数字；没有频点则隐藏数字并放大台名（不编造频率）
        if (hasFreq) {
            rv.setViewVisibility(R.id.notif_freq, View.VISIBLE)
            rv.setTextViewText(R.id.notif_freq, freq)
            rv.setTextColor(R.id.notif_freq, look.freqText)
            rv.setTextViewTextSize(R.id.notif_name, TypedValue.COMPLEX_UNIT_SP, 13f)
        } else {
            rv.setViewVisibility(R.id.notif_freq, View.GONE)
            rv.setTextViewTextSize(R.id.notif_name, TypedValue.COMPLEX_UNIT_SP, 16f)
        }

        // 名称 / 副标题
        rv.setTextViewText(R.id.notif_name, name)
        rv.setTextColor(R.id.notif_name, look.nameText)
        rv.setTextViewText(R.id.notif_meta, meta)
        rv.setTextColor(R.id.notif_meta, look.metaText)

        // 字块（glass）
        if (look.tileBg != null) {
            rv.setViewVisibility(R.id.notif_tile, View.VISIBLE)
            rv.setTextViewText(R.id.notif_tile, if (name.isNotBlank() && name != "未选台") name.take(1) else "FM")
            rv.setInt(R.id.notif_tile, "setBackgroundResource", look.tileBg)
        } else {
            rv.setViewVisibility(R.id.notif_tile, View.GONE)
        }

        // 左侧霓虹饰条（halo）
        if (look.bar != null) {
            rv.setViewVisibility(R.id.notif_bar, View.VISIBLE)
            rv.setInt(R.id.notif_bar, "setBackgroundResource", look.bar)
        } else {
            rv.setViewVisibility(R.id.notif_bar, View.GONE)
        }

        // 控制按钮
        rv.setImageViewResource(R.id.notif_play, if (playing) R.drawable.ic_notif_pause else R.drawable.ic_notif_play)
        rv.setInt(R.id.notif_play, "setBackgroundResource", look.playBg)
        rv.setInt(R.id.notif_play, "setColorFilter", look.playIcon)
        rv.setInt(R.id.notif_prev, "setColorFilter", look.ctrl)
        rv.setInt(R.id.notif_next, "setColorFilter", look.ctrl)
        if (look.ctrlBg != null) {
            rv.setInt(R.id.notif_prev, "setBackgroundResource", look.ctrlBg)
            rv.setInt(R.id.notif_next, "setBackgroundResource", look.ctrlBg)
        }
        rv.setOnClickPendingIntent(R.id.notif_play, togglePi)
        rv.setOnClickPendingIntent(R.id.notif_prev, prevPi)
        rv.setOnClickPendingIntent(R.id.notif_next, nextPi)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_radio)
            .setColor(look.color)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPi)
            // 纯自定义视图：不套 DecoratedCustomViewStyle（它折叠态会把内容限高到 ~64dp，裁掉台名与副标题）
            .setCustomContentView(rv)
            .setCustomBigContentView(rv)

        return MediaNotification(NOTIFICATION_ID, builder.build())
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = false

    private fun actionIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, NotifyActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun lookOf(key: String): Look = when (key) {
        "glass" -> Look(
            layout = R.layout.notification_glass, bg = R.drawable.notif_bg_glass, color = 0xFF8E7BFF.toInt(),
            bandBg = null, bandText = 0xFF7C6BFF.toInt(), freqText = 0xFF1E1B2E.toInt(),
            nameText = 0xFF1E1B2E.toInt(), metaText = 0xFF7A7190.toInt(), stateText = 0xFF7A7190.toInt(),
            tileBg = R.drawable.notif_tile_glass, playBg = R.drawable.notif_play_glass, playIcon = Color.WHITE,
            ctrl = 0xFF5B5375.toInt(), ctrlBg = R.drawable.notif_ctrl_glass, bar = null,
        )
        "signal" -> Look(
            layout = R.layout.notification_signal, bg = R.drawable.notif_bg_signal, color = 0xFF2F4BFF.toInt(),
            bandBg = R.drawable.notif_band_signal, bandText = 0xFFD8F24B.toInt(), freqText = 0xFF121212.toInt(),
            nameText = 0xFF121212.toInt(), metaText = 0xFF6C6656.toInt(), stateText = 0xFF6C6656.toInt(),
            tileBg = null, playBg = R.drawable.notif_play_signal, playIcon = Color.WHITE,
            ctrl = 0xFF121212.toInt(), ctrlBg = R.drawable.notif_ctrl_signal, bar = null,
        )
        "halo" -> Look(
            layout = R.layout.notification_halo, bg = R.drawable.notif_bg_halo, color = 0xFF4C8DFF.toInt(),
            bandBg = R.drawable.notif_band_halo, bandText = 0xFF8FB4FF.toInt(), freqText = 0xFFF4F6FB.toInt(),
            nameText = 0xFFF4F6FB.toInt(), metaText = 0xFF7A8296.toInt(), stateText = 0xFF7A8296.toInt(),
            tileBg = null, playBg = R.drawable.notif_play_halo, playIcon = 0xFF06070C.toInt(),
            ctrl = 0xFFC7CEDD.toInt(), ctrlBg = R.drawable.notif_ctrl_halo, bar = R.drawable.notif_bar_halo,
        )
        else -> Look(
            layout = R.layout.notification_ink, bg = R.drawable.notif_bg_ink, color = 0xFFFF5A3C.toInt(),
            bandBg = null, bandText = 0xFFFF7A5E.toInt(), freqText = 0xFFF2F4F8.toInt(),
            nameText = 0xFFF2F4F8.toInt(), metaText = 0xFF8D97A8.toInt(), stateText = 0xFF8D97A8.toInt(),
            tileBg = null, playBg = R.drawable.notif_play_ink, playIcon = 0xFF1A0D07.toInt(),
            ctrl = 0xFFC9D1DD.toInt(), ctrlBg = null, bar = null,
        )
    }

    companion object {
        const val CHANNEL_ID = "radio_console"
        const val NOTIFICATION_ID = 7190
        const val EXTRA_THEME = "theme"
        const val EXTRA_BAND = "band"
        const val EXTRA_FREQ = "freq"

        /** 创建/更新通知渠道（低重要性：常驻、静默、锁屏可见） */
        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val ch = NotificationChannel(CHANNEL_ID, "播放控制台", NotificationManager.IMPORTANCE_LOW).apply {
                description = "常驻显示正在播放的电台，并控制播放、上一个/下一个电台"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }
}
