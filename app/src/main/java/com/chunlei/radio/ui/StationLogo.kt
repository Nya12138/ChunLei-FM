package com.chunlei.radio.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.chunlei.radio.data.StationIcon

/** Compose 里按台名异步取台标（取不到返回 null，调用方回退到原样式）；实际逻辑在 [StationIcon] */
@Composable
fun rememberStationLogo(name: String, stationId: String? = null): Bitmap? {
    val ver = StationIcon.version
    val bmp by produceState<Bitmap?>(initialValue = StationIcon.cachedBitmap(name, stationId), name, stationId, ver) {
        value = StationIcon.load(name, "cn", stationId)
    }
    // 行进入屏幕即登记保活（按引用计数；位图后到也会直接进 active），离开屏幕释放回内存 LRU
    DisposableEffect(name, stationId, ver) {
        StationIcon.pin(name, stationId)
        onDispose { StationIcon.unpin(name, stationId) }
    }
    return bmp
}
