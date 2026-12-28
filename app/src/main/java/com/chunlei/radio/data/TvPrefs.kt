package com.chunlei.radio.data

import android.content.Context
import android.content.SharedPreferences

/** 电视直播的本地偏好：收藏频道 + 清晰度（fhd 高清 / shd 标清）；持久化在 `chunlei_tv` */
object TvPrefs {
    private const val PREFS = "chunlei_tv"
    private const val KEY_FAVS = "favs"
    private const val KEY_QUALITY = "quality"

    @Volatile
    private var sp: SharedPreferences? = null

    fun init(ctx: Context) {
        if (sp == null) {
            runCatching { sp = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
        }
    }

    fun favs(): Set<String> {
        val raw = sp?.getString(KEY_FAVS, "") ?: return emptySet()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun setFavs(ids: Set<String>) {
        runCatching { sp?.edit()?.putString(KEY_FAVS, ids.joinToString(","))?.apply() }
    }

    fun quality(): String {
        val q = sp?.getString(KEY_QUALITY, "fhd") ?: "fhd"
        return if (q == "shd") "shd" else "fhd"
    }

    fun setQuality(q: String) {
        runCatching { sp?.edit()?.putString(KEY_QUALITY, if (q == "shd") "shd" else "fhd")?.apply() }
    }
}
