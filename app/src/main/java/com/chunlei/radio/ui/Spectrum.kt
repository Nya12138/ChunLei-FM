package com.chunlei.radio.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.chunlei.radio.player.AudioSpectrum
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val SPECTRUM_BINS = AudioSpectrum.BINS

private val DefaultSpectrumState = mutableStateOf(List(SPECTRUM_BINS) { 0f })

/** 全局实时频谱（Compose 侧读取；在 draw 阶段读 value 只触发重绘不触发重组） */
val LocalSpectrum = staticCompositionLocalOf<State<List<Float>>> { DefaultSpectrumState }

/**
 * 每 ~33ms（30fps）从 [AudioSpectrum] 取一次真实频谱（内部已按输出延迟做可听时间对齐 + 帧间插值）。
 * 每次激活时按当前音频路由重估输出延迟；active=false 时快速淡出归零。
 */
@Composable
fun rememberLiveSpectrum(active: Boolean): State<List<Float>> {
    val state = remember { mutableStateOf(List(SPECTRUM_BINS) { 0f }) }
    val ctx = LocalContext.current
    LaunchedEffect(active) {
        val arr = FloatArray(SPECTRUM_BINS)
        AudioSpectrum.configureOutputLatency(ctx)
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
        var tick = 0
        while (isActive) {
            AudioSpectrum.read(arr)
            state.value = List(SPECTRUM_BINS) { i -> arr[i] }
            if (tick++ % 60 == 0) AudioSpectrum.configureOutputLatency(ctx) // 约每 2s 复核蓝牙/路由延迟
            delay(33) // 30fps：降低阶梯感
        }
    }
    return state
}
