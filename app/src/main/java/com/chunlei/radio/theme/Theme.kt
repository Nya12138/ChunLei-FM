package com.chunlei.radio.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 四套主题（同时对应桌面图标与通知栏控制台） */
enum class ThemeId(val key: String, val label: String, val tagline: String) {
    INK("ink", "墨夜调频", "深色编辑风 · 珊瑚橙"),
    GLASS("glass", "柔光玻璃", "浅色渐变 · 毛玻璃"),
    SIGNAL("signal", "潮纸签名", "米色纸面 · 新粗野"),
    HALO("halo", "光环调频", "OLED 纯黑 · 霓虹光环");

    companion object {
        fun of(key: String?): ThemeId = entries.firstOrNull { it.key == key } ?: INK
    }
}

@Immutable
data class AppTheme(
    val id: ThemeId,
    val dark: Boolean,
    // 背景
    val bgBase: Color,
    val bgGrad: List<Color>,
    val glowA: Color,
    val glowB: Color,
    // 文字
    val ink: Color,
    val inkSoft: Color,
    val muted: Color,
    // 强调
    val accent: Color,
    val accent2: Color,
    val accentOn: Color,
    val highlight: Color,
    // 主按钮
    val primaryGrad: List<Color>?,
    val primaryBg: Color,
    val primaryInk: Color,
    // 卡片
    val cardBg: Color,
    val cardBorder: Color,
    val hairline: Color,
    val cardRadius: Dp,
    val cardShadow: Dp,
    val hardShadow: Color?,
    val hardOffset: Dp,
    val outline: Color?,
    val outlineW: Dp,
    // 筛选胶囊
    val chipBg: Color,
    val chipBorder: Color,
    val chipInk: Color,
    val chipOnBg: Color?,
    val chipOnInk: Color,
    // 底部导航
    val navBg: Color,
    val navBorder: Color,
    val navInk: Color,
    val navOnBg: Color?,
    val navOnInk: Color,
    // 输入框
    val fieldBg: Color,
    val fieldBorder: Color,
    val fieldInk: Color,
    // 弹层
    val sheetBg: Color,
    val sheetInk: Color,
    val sheetMuted: Color,
    val sheetCard: Color,
    val sheetBorder: Color,
    val sheetScrim: Color,
    // 状态色
    val good: Color,
    val warn: Color,
    val danger: Color,
    // 装饰
    val tileGrads: List<List<Color>>,
    val spectrum: List<Color>,
    val rowPlayingBg: Color?,
    val rowPlayingInk: Color?,
) {
    val isInk: Boolean get() = id == ThemeId.INK
    val isGlass: Boolean get() = id == ThemeId.GLASS
    val isSignal: Boolean get() = id == ThemeId.SIGNAL
    val isHalo: Boolean get() = id == ThemeId.HALO
}

object AppThemes {

    val INK = AppTheme(
        id = ThemeId.INK, dark = true,
        bgBase = Color(0xFF0B0E13),
        bgGrad = listOf(Color(0xFF0E1219), Color(0xFF0B0E13), Color(0xFF090B10)),
        glowA = Color(0x3DFF5A3C), glowB = Color(0x245074FF),
        ink = Color(0xFFF2F4F8), inkSoft = Color(0xFFC9D1DD), muted = Color(0xFF8D97A8),
        accent = Color(0xFFFF5A3C), accent2 = Color(0xFFFF8A6E), accentOn = Color(0xFF1A0D07), highlight = Color(0xFFFFC46B),
        primaryGrad = listOf(Color(0xFFFF7A55), Color(0xFFFF4E31)), primaryBg = Color(0xFFFF5A3C), primaryInk = Color(0xFF1A0D07),
        cardBg = Color(0xFF121722), cardBorder = Color(0x12FFFFFF), hairline = Color(0x0DFFFFFF),
        cardRadius = 20.dp, cardShadow = 0.dp, hardShadow = null, hardOffset = 0.dp, outline = null, outlineW = 0.dp,
        chipBg = Color(0x0AFFFFFF), chipBorder = Color(0x1AFFFFFF), chipInk = Color(0xFFAEB7C6),
        chipOnBg = Color(0xFFF2F4F8), chipOnInk = Color(0xFF0B0E13),
        navBg = Color(0xF20B0E13), navBorder = Color(0x12FFFFFF), navInk = Color(0xFF6F7B8D),
        navOnBg = null, navOnInk = Color(0xFFFF6A4D),
        fieldBg = Color(0xFF121722), fieldBorder = Color(0x1AFFFFFF), fieldInk = Color(0xFFF2F4F8),
        sheetBg = Color(0xFF0F141C), sheetInk = Color(0xFFF2F4F8), sheetMuted = Color(0xFF8D97A8),
        sheetCard = Color(0xFF151B26), sheetBorder = Color(0x14FFFFFF), sheetScrim = Color(0xB3000000),
        good = Color(0xFF4ADE80), warn = Color(0xFFFFB347), danger = Color(0xFFFF5A3C),
        tileGrads = listOf(
            listOf(Color(0xFFFF7A5C), Color(0xFFFF3D6E)),
            listOf(Color(0xFF4C6FFF), Color(0xFF8E5BFF)),
        ),
        spectrum = listOf(Color(0xFFFF7A5C), Color(0xFFFF5A3C)),
        rowPlayingBg = Color(0x1FFF5A3C), rowPlayingInk = Color(0xFFFF8A6E),
    )

    val GLASS = AppTheme(
        id = ThemeId.GLASS, dark = false,
        bgBase = Color(0xFFF4E9FF),
        bgGrad = listOf(Color(0xFFF4E9FF), Color(0xFFFFE9DD), Color(0xFFE4F1FF), Color(0xFFE8FBF1)),
        glowA = Color(0x8CFFB4D0), glowB = Color(0x8CAFCBFF),
        ink = Color(0xFF1E1B2E), inkSoft = Color(0xFF4A4463), muted = Color(0xFF7A7190),
        accent = Color(0xFF7C6BFF), accent2 = Color(0xFFFF5D93), accentOn = Color.White, highlight = Color(0xFFFF8A5C),
        primaryGrad = listOf(Color(0xFF8E7BFF), Color(0xFFC86BFF), Color(0xFFFF6B9A)), primaryBg = Color(0xFF8E7BFF), primaryInk = Color.White,
        cardBg = Color(0x99FFFFFF), cardBorder = Color(0xE6FFFFFF), hairline = Color(0x1F8C78B4),
        cardRadius = 26.dp, cardShadow = 10.dp, hardShadow = null, hardOffset = 0.dp, outline = null, outlineW = 0.dp,
        chipBg = Color(0x8CFFFFFF), chipBorder = Color(0xE6FFFFFF), chipInk = Color(0xFF5B5375),
        chipOnBg = Color(0xFF241E3A), chipOnInk = Color.White,
        navBg = Color(0xB8FFFFFF), navBorder = Color(0xF2FFFFFF), navInk = Color(0xFF817799),
        navOnBg = null, navOnInk = Color.White,
        fieldBg = Color(0xA6FFFFFF), fieldBorder = Color(0xF2FFFFFF), fieldInk = Color(0xFF1E1B2E),
        sheetBg = Color(0xFFFBF7FF), sheetInk = Color(0xFF1E1B2E), sheetMuted = Color(0xFF7A7190),
        sheetCard = Color(0xCCFFFFFF), sheetBorder = Color(0xE6FFFFFF), sheetScrim = Color(0x66120C2A),
        good = Color(0xFF16A874), warn = Color(0xFFF59E0B), danger = Color(0xFFF43F5E),
        tileGrads = listOf(
            listOf(Color(0xFFFF9A62), Color(0xFFFF4D7E)),
            listOf(Color(0xFF6E8BFF), Color(0xFF8E5BFF)),
            listOf(Color(0xFF3ED6A8), Color(0xFF2FA8E0)),
            listOf(Color(0xFFFFB65C), Color(0xFFFF7A5C)),
        ),
        spectrum = listOf(Color(0xFF8E7BFF), Color(0xFFFF6B9A), Color(0xFFFFA35C)),
        rowPlayingBg = null, rowPlayingInk = null,
    )

    val SIGNAL = AppTheme(
        id = ThemeId.SIGNAL, dark = false,
        bgBase = Color(0xFFF3EFE4),
        bgGrad = listOf(Color(0xFFF3EFE4), Color(0xFFF3EFE4)),
        glowA = Color.Transparent, glowB = Color.Transparent,
        ink = Color(0xFF121212), inkSoft = Color(0xFF3A362D), muted = Color(0xFF6C6656),
        accent = Color(0xFF2F4BFF), accent2 = Color(0xFFFF5B37), accentOn = Color.White, highlight = Color(0xFFD8F24B),
        primaryGrad = null, primaryBg = Color(0xFF2F4BFF), primaryInk = Color.White,
        cardBg = Color.White, cardBorder = Color(0xFF121212), hairline = Color(0x26121212),
        cardRadius = 14.dp, cardShadow = 0.dp, hardShadow = Color(0xFF121212), hardOffset = 4.dp,
        outline = Color(0xFF121212), outlineW = 2.dp,
        chipBg = Color.White, chipBorder = Color(0xFF121212), chipInk = Color(0xFF121212),
        chipOnBg = Color(0xFF121212), chipOnInk = Color(0xFFD8F24B),
        navBg = Color(0xFFF3EFE4), navBorder = Color(0xFF121212), navInk = Color(0xFF121212),
        navOnBg = Color(0xFF2F4BFF), navOnInk = Color.White,
        fieldBg = Color.White, fieldBorder = Color(0xFF121212), fieldInk = Color(0xFF121212),
        sheetBg = Color(0xFFF3EFE4), sheetInk = Color(0xFF121212), sheetMuted = Color(0xFF6C6656),
        sheetCard = Color.White, sheetBorder = Color(0xFF121212), sheetScrim = Color(0xB3121212),
        good = Color(0xFF15803D), warn = Color(0xFFD97706), danger = Color(0xFFFF5B37),
        tileGrads = listOf(
            listOf(Color(0xFFFF5B37), Color(0xFFFF5B37)),
            listOf(Color(0xFF2F4BFF), Color(0xFF2F4BFF)),
        ),
        spectrum = listOf(Color(0xFF121212), Color(0xFFFF5B37)),
        rowPlayingBg = Color(0xFF121212), rowPlayingInk = Color.White,
    )

    val HALO = AppTheme(
        id = ThemeId.HALO, dark = true,
        bgBase = Color(0xFF05060A),
        bgGrad = listOf(Color(0xFF05060A), Color(0xFF05060A)),
        glowA = Color(0x404C8DFF), glowB = Color(0x1FB36BFF),
        ink = Color(0xFFF4F6FB), inkSoft = Color(0xFFC7CEDD), muted = Color(0xFF7A8296),
        accent = Color(0xFF4C8DFF), accent2 = Color(0xFFB36BFF), accentOn = Color(0xFF06070C), highlight = Color(0xFF27E1C1),
        primaryGrad = listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2)),
        primaryBg = Color(0xFF4C8DFF), primaryInk = Color(0xFF06070C),
        cardBg = Color(0xFF0B0E16), cardBorder = Color(0x12FFFFFF), hairline = Color(0x0DFFFFFF),
        cardRadius = 20.dp, cardShadow = 0.dp, hardShadow = null, hardOffset = 0.dp, outline = null, outlineW = 0.dp,
        chipBg = Color(0x08FFFFFF), chipBorder = Color(0x17FFFFFF), chipInk = Color(0xFF9BA3B8),
        chipOnBg = null, chipOnInk = Color(0xFF06070C),
        navBg = Color(0xF205060A), navBorder = Color(0x00000000), navInk = Color(0xFF5B6379),
        navOnBg = null, navOnInk = Color.White,
        fieldBg = Color(0xFF0B0E16), fieldBorder = Color(0x1AFFFFFF), fieldInk = Color(0xFFF4F6FB),
        sheetBg = Color(0xFF0A0D15), sheetInk = Color(0xFFF4F6FB), sheetMuted = Color(0xFF7A8296),
        sheetCard = Color(0xFF0F1420), sheetBorder = Color(0x14FFFFFF), sheetScrim = Color(0xB3000000),
        good = Color(0xFF27E1C1), warn = Color(0xFFFFB347), danger = Color(0xFFFF5FA2),
        tileGrads = listOf(
            listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF)),
            listOf(Color(0xFF4C8DFF), Color(0xFFB36BFF)),
            listOf(Color(0xFFB36BFF), Color(0xFFFF5FA2)),
        ),
        spectrum = listOf(Color(0xFF27E1C1), Color(0xFF4C8DFF), Color(0xFFB36BFF), Color(0xFFFF5FA2)),
        rowPlayingBg = Color(0x294C8DFF), rowPlayingInk = Color(0xFFF4F6FB),
    )

    fun of(id: ThemeId): AppTheme = when (id) {
        ThemeId.INK -> INK
        ThemeId.GLASS -> GLASS
        ThemeId.SIGNAL -> SIGNAL
        ThemeId.HALO -> HALO
    }

    fun of(key: String?): AppTheme = of(ThemeId.of(key))
}

val LocalAppTheme = staticCompositionLocalOf { AppThemes.INK }
