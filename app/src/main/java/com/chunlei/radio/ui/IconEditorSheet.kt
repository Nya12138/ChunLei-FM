package com.chunlei.radio.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.chunlei.radio.data.Station
import com.chunlei.radio.data.StationIcon
import com.chunlei.radio.theme.AppTheme
import com.chunlei.radio.vm.RadioViewModel
import com.chunlei.radio.vm.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/** 用户自定义电台图标：选取本地图片 / 图片直链 / 恢复自动台标 */
@Composable
fun IconEditorSheet(
    theme: AppTheme,
    vm: RadioViewModel,
    state: UiState,
    stIn: Station,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val st = state.all.firstOrNull { it.id == stIn.id } ?: stIn
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val hasCustom = remember(st.id, StationIcon.version) { StationIcon.hasCustom(st.id) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }
                if (bmp != null) {
                    vm.setStationIcon(st, bmp)
                    onToast("已设置电台图标")
                } else onToast("图片读取失败，请换一张图片")
            }
        }
    }

    SheetFrame(theme, "设置电台图标", onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = 430.dp).verticalScroll(rememberScrollState())) {
            Text(
                st.name, color = theme.sheetInk, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                if (hasCustom) "当前使用：自定义图标（显示在列表、通知与原子岛封面）"
                else "当前使用：自动台标（官方台标 → fanmingming/live 图标库 → Radio Browser favicon → 原样式兜底）",
                color = theme.sheetMuted, fontSize = 11.5.sp, lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            ThemedButton(
                theme, "选取本地图片", Modifier.fillMaxWidth(), BtnTone.PRIMARY,
                height = 42.dp,
                onClick = {
                    runCatching { picker.launch(arrayOf("image/*")) }
                        .onFailure { onToast("没有可用的图片选择器") }
                },
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                ThemedField(
                    theme, url, { url = it.trim() }, Modifier.weight(1f),
                    placeholder = "或填图片直链 https://…", minHeight = 40.dp, keyboardType = KeyboardType.Uri,
                )
                ThemedButton(
                    theme, if (busy) "下载中…" else "用链接设置", Modifier.width(104.dp), BtnTone.SECONDARY,
                    height = 40.dp, textSize = 11.sp,
                    onClick = {
                        if (busy) return@ThemedButton
                        val u = url.trim()
                        if (!u.startsWith("http://") && !u.startsWith("https://")) {
                            onToast("请输入 http(s) 开头的图片地址")
                            return@ThemedButton
                        }
                        busy = true
                        scope.launch {
                            val bmp = withContext(Dispatchers.IO) {
                                runCatching {
                                    val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                                        connectTimeout = 6000
                                        readTimeout = 9000
                                        instanceFollowRedirects = true
                                        setRequestProperty("User-Agent", "ChunleiRadio/1.0 (Android)")
                                    }
                                    conn.inputStream.use { BitmapFactory.decodeStream(it) }
                                }.getOrNull()
                            }
                            busy = false
                            if (bmp != null) {
                                vm.setStationIcon(st, bmp)
                                onToast("已设置电台图标")
                            } else onToast("图片下载/解码失败")
                        }
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "图片会自动裁剪/缩放到 320px；本地图片只保存在本机，不会上传。",
                color = theme.sheetMuted, fontSize = 10.5.sp, lineHeight = 15.sp,
            )
            if (hasCustom) {
                Spacer(Modifier.height(10.dp))
                ThemedButton(
                    theme, "恢复自动台标", Modifier.fillMaxWidth(), BtnTone.SECONDARY,
                    height = 40.dp,
                    onClick = {
                        vm.clearStationIcon(st)
                        onToast("已恢复自动台标")
                    },
                )
            }
        }
    }
}
