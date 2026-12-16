package com.chunlei.radio.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 通知控制台按钮的广播接收器（仅应用内显式 Intent 可达） */
class NotifyActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        RadioBridge.handleAction(ctx, intent?.action)
    }
}
