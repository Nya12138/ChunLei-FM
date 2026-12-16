package com.chunlei.radio.theme

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 主题图标切换：清单里为每个主题声明了一个 activity-alias（.icon.ink / glass / signal / halo），
 * 各自带不同的 launcher 图标。切换主题时启用目标别名、停用其余别名，
 * 由系统桌面刷新应用图标（部分桌面可能需要几秒，个别机型会重建桌面快捷方式）。
 */
object LauncherIcons {

    val keys: List<String> = listOf("ink", "glass", "signal", "halo")

    private fun component(context: Context, key: String): ComponentName =
        ComponentName(context.packageName, context.packageName + ".icon." + key)

    private fun isEnabled(pm: PackageManager, comp: ComponentName): Boolean {
        val state = pm.getComponentEnabledSetting(comp)
        if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) return true
        if (state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
        ) return false
        // DEFAULT：以清单中的 android:enabled 为准
        val info = pm.getActivityInfo(comp, PackageManager.MATCH_DISABLED_COMPONENTS)
        return info.enabled
    }

    /** 应用指定主题的图标（幂等，只对状态不同的别名调用 setComponentEnabledSetting） */
    fun apply(context: Context, themeKey: String) {
        val pm = context.packageManager
        val target = if (themeKey in keys) themeKey else "ink"
        // 先启用目标别名，再停用其它别名，避免出现“没有任何启动入口”的瞬间
        val tc = component(context, target)
        if (!isEnabled(pm, tc)) {
            pm.setComponentEnabledSetting(tc, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
        }
        keys.filter { it != target }.forEach { k ->
            val c = component(context, k)
            if (isEnabled(pm, c)) {
                pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }
    }

    /** 启动时同步（吞掉 ROM 限制导致的异常） */
    fun sync(context: Context, themeKey: String) {
        runCatching { apply(context, themeKey) }
    }
}
