package com.chunlei.radio.ui

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.chunlei.radio.data.StationIcon

/** Compose 里按台名异步取台标（取不到返回 null，调用方回退到原样式）；实际逻辑在 [StationIcon] */
@Composable
fun rememberStationLogo(name: String): Bitmap? {
    val bmp by produceState<Bitmap?>(initialValue = StationIcon.cachedBitmap(name), name) {
        value = StationIcon.load(name)
    }
    return bmp
}
