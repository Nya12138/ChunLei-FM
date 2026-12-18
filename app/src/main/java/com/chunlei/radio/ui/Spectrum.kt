package com.chunlei.radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.chunlei.radio.player.AudioSpectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val SPECTRUM_BINS = AudioSpectrum.BINS

private val DefaultSpectrumState = mutableStateOf(List(SPECTRUM_BINS) { 0f })

/** 全局实时频谱（Compose 侧读取；在 draw 阶段读 value 只触发重绘不触发重组） */
val LocalSpectrum = staticCompositionLocalOf<State<List<Float>>> { DefaultSpectrumState }

/**
 * 每 ~33ms 从 [AudioSpectrum] 取一次真实频谱。
 * active=false 时做快速淡出归零，避免残留满格条。
 */
@Composable
fun rememberLiveSpectrum(active: Boolean): State<List<Float>> {
    val state = remember { mutableStateOf(List(SPECTRUM_BINS) { 0f }) }
    LaunchedEffect(active) {
        val arr = FloatArray(SPECTRUM_BINS)
        AudioSpectrum.setActive(active)
        if (!active) {
            var cur = state.value
            var guard = 0
            while (cur.any { it > 0.012f } && guard < 26) {
                cur = cur.map { it * 0.55f }
                state.value = cur
                delay(33)
                guard++
            }
            state.value = List(SPECTRUM_BINS) { 0f }
            return@LaunchedEffect
        }
        while (isActive) {
            AudioSpectrum.read(arr)
            state.value = List(SPECTRUM_BINS) { i -> arr[i] }
            delay(66) // 15fps：频谱观感够顺滑，重绘与主线程唤醒次数约为原来的 1/2
        }
    }
    return state
}
