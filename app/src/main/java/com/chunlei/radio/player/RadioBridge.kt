package com.chunlei.radio.player

import android.content.Context
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

/**
 * 通知控制台 ↔ 应用逻辑的桥：
 *  - ViewModel 存活时，收藏/切换/切台走 ViewModel 回调（完整能力：候选线路、最近播放等）；
 *  - ViewModel 已销毁（退出界面但服务仍在后台播放）时，用保存的本地电台队列做兜底切台与播放/暂停。
 */
object RadioBridge {

    const val ACTION_TOGGLE = "com.chunlei.radio.action.NOTIF_TOGGLE"
    const val ACTION_PREV = "com.chunlei.radio.action.NOTIF_PREV"
    const val ACTION_NEXT = "com.chunlei.radio.action.NOTIF_NEXT"
    const val ACTION_FAV = "com.chunlei.radio.action.NOTIF_FAV"

    private const val PREFS = "radio_queue"
    private const val KEY_QUEUE = "queue"

    @Volatile var onToggle: (() -> Unit)? = null
    @Volatile var onStep: ((Int) -> Unit)? = null
    @Volatile var onFav: (() -> Unit)? = null
    @Volatile var isFav: (() -> Boolean)? = null
    @Volatile var player: Player? = null

    private data class QItem(val id: String, val name: String, val url: String, val sub: String, val band: String, val freq: String)

    fun saveQueue(context: Context, json: String) {
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_QUEUE, json).apply()
        }
    }

    private fun loadQueue(context: Context): List<QItem> {
        val raw = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_QUEUE, null)
        }.getOrNull() ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<QItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    QItem(
                        id = o.optString("id"), name = o.optString("name"), url = o.optString("url"),
                        sub = o.optString("sub"), band = o.optString("band", "FM"), freq = o.optString("freq", "--.-"),
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun handleAction(context: Context, action: String?) {
        when (action) {
            ACTION_TOGGLE -> {
                val cb = onToggle
                if (cb != null) {
                    cb()
                } else {
                    val p = player ?: return
                    if (p.currentMediaItem == null) return
                    when {
                        p.playbackState == Player.STATE_IDLE || p.playbackState == Player.STATE_ENDED -> {
                            p.prepare()
                            p.play()
                        }
                        p.isPlaying -> p.pause()
                        else -> p.play()
                    }
                }
            }
            ACTION_PREV -> step(context, -1)
            ACTION_NEXT -> step(context, 1)
            ACTION_FAV -> {
                val cb = onFav
                if (cb != null) {
                    cb()
                } else {
                    // ViewModel 不在（App 退出但服务仍在播）：直接改本地收藏
                    toggleFavDirect(context)
                }
            }
        }
    }

    private fun step(context: Context, dir: Int) {
        val cb = onStep
        if (cb != null) {
            cb(dir)
            return
        }
        val p = player ?: return
        val cur = p.currentMediaItem ?: return
        val queue = loadQueue(context)
        if (queue.isEmpty()) return
        val idx = queue.indexOfFirst { it.id == cur.mediaId }
        // idx<0（当前台不在兜底队列，如全球台/队列映射为空）：下一个取队首、上一个取队尾，避免负数取模错位
        val next = when {
            idx >= 0 -> queue[((idx + dir) % queue.size + queue.size) % queue.size]
            dir > 0 -> queue.first()
            else -> queue.last()
        }
        if (next.id == cur.mediaId || next.url.isBlank()) return
        val theme = cur.mediaMetadata.extras?.getString("theme") ?: "ink"
        val meta = MediaMetadata.Builder()
            .setTitle(next.name)
            .setArtist(next.sub)
            .setExtras(Bundle().apply {
                putString("band", next.band)
                putString("freq", next.freq)
                putString("theme", theme)
            })
            .build()
        val item = MediaItem.Builder().setUri(next.url).setMediaId(next.id).setMediaMetadata(meta).build()
        runCatching {
            p.setMediaItem(item)
            p.prepare()
            p.play()
        }
        // 同步“上次播放”，下次打开 App 时可直接接管正在播放的台
        runCatching {
            val sp = context.applicationContext.getSharedPreferences("radio_state", Context.MODE_PRIVATE)
            val raw = sp.getString("state", null) ?: return@runCatching
            val o = JSONObject(raw)
            o.put("last", next.id)
            sp.edit().putString("state", o.toString()).apply()
        }
    }

    /** 无 ViewModel 时的收藏兜底：改 prefs 里的 favs（下次打开 App 即同步） */
    private fun toggleFavDirect(context: Context) {
        val id = player?.currentMediaItem?.mediaId ?: return
        if (id.isBlank()) return
        runCatching {
            val sp = context.applicationContext.getSharedPreferences("radio_state", Context.MODE_PRIVATE)
            val raw = sp.getString("state", null) ?: return
            val o = JSONObject(raw)
            val favs = o.optJSONArray("favs") ?: JSONArray()
            val arr = ArrayList<String>()
            for (i in 0 until favs.length()) favs.optString(i).takeIf { it.isNotBlank() }?.let { arr.add(it) }
            if (arr.contains(id)) arr.remove(id) else arr.add(id)
            val na = JSONArray()
            arr.forEach { na.put(it) }
            o.put("favs", na)
            sp.edit().putString("state", o.toString()).apply()
        }
    }
}
