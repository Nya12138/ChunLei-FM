# -*- coding: utf-8 -*-
"""生成四套主题通知控制台所需资源（drawable / 紧凑布局 / 矢量图标）到 app/src/main/res。
   compact 双行结构（折叠态完整可见）：
     行1：波段 + 状态 + 地区/分类
     行2：大频率 + 台名
     右侧：上一个 / 播放暂停 / 下一个
   RemoteViews 只允许 LinearLayout / TextView / ImageView / FrameLayout 等白名单控件（不能用 View）。
"""
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
DRAWABLE = os.path.join(RES, "drawable")
LAYOUT = os.path.join(RES, "layout")
os.makedirs(DRAWABLE, exist_ok=True)
os.makedirs(LAYOUT, exist_ok=True)

NS = 'xmlns:android="http://schemas.android.com/apk/res/android"'


def grad_shape(name, shape_type, start, center, end, radius_dp=None, stroke=None, angle=315, solid=None):
    lines = []
    if solid:
        lines.append('    <solid android:color="%s" />' % solid)
    if start:
        if center:
            lines.append('    <gradient android:angle="%d" android:startColor="%s" android:centerColor="%s" android:endColor="%s" android:type="linear" />' % (angle, start, center, end))
        else:
            lines.append('    <gradient android:angle="%d" android:startColor="%s" android:endColor="%s" android:type="linear" />' % (angle, start, end))
    if radius_dp is not None:
        lines.append('    <corners android:radius="%sdp" />' % radius_dp)
    if stroke:
        lines.append('    <stroke android:width="%sdp" android:color="%s" />' % stroke)
    open(os.path.join(DRAWABLE, name + ".xml"), "w", encoding="utf-8").write(
        '<?xml version="1.0" encoding="utf-8"?>\n<shape %s android:shape="%s">\n%s\n</shape>\n' % (NS, shape_type, "\n".join(lines))
    )


# ---------------- 通知背景 ----------------
grad_shape("notif_bg_ink", "rectangle", None, None, None, radius_dp=20, stroke=(1, "#26FFFFFF"), solid="#121722")
grad_shape("notif_bg_glass", "rectangle", "#FBF6FF", "#FFFFFF", "#FFEAF1", radius_dp=22, stroke=(1, "#FFFFFF"))
grad_shape("notif_bg_halo", "rectangle", None, None, None, radius_dp=20, stroke=(1, "#26FFFFFF"), solid="#0A0D15")

open(os.path.join(DRAWABLE, "notif_bg_signal.xml"), "w", encoding="utf-8").write('''<?xml version="1.0" encoding="utf-8"?>
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item android:left="4dp" android:top="4dp">
        <shape android:shape="rectangle">
            <solid android:color="#121212" />
            <corners android:radius="13dp" />
        </shape>
    </item>
    <item android:right="4dp" android:bottom="4dp">
        <shape android:shape="rectangle">
            <solid android:color="#FFFFFF" />
            <corners android:radius="13dp" />
            <stroke android:width="2dp" android:color="#121212" />
        </shape>
    </item>
</layer-list>
''')

# ---------------- 播放 / 控制按钮背景 ----------------
grad_shape("notif_play_ink", "oval", None, None, None, solid="#FF5A3C")
grad_shape("notif_play_glass", "oval", "#8E7BFF", "#C86BFF", "#FF6B9A")
grad_shape("notif_play_signal", "rectangle", None, None, None, radius_dp=9, stroke=(2, "#121212"), solid="#2F4BFF")
grad_shape("notif_play_halo", "oval", "#27E1C1", "#4C8DFF", "#FF5FA2")
grad_shape("notif_ctrl_glass", "oval", None, None, None, stroke=(1, "#FFFFFF"), solid="#F2FFFFFF")
grad_shape("notif_ctrl_signal", "rectangle", None, None, None, radius_dp=8, stroke=(2, "#121212"), solid="#FFFFFF")
grad_shape("notif_ctrl_halo", "oval", None, None, None, stroke=(1, "#2EFFFFFF"), solid="#17FFFFFF")
grad_shape("notif_tile_glass", "rectangle", "#FF9A62", "#FF5D8E", "#B36BFF", radius_dp=12)
grad_shape("notif_band_signal", "rectangle", None, None, None, radius_dp=4, solid="#121212")
grad_shape("notif_band_halo", "rectangle", None, None, None, radius_dp=99, stroke=(1, "#4C8DFF"), solid="#12203D")
grad_shape("notif_bar_halo", "rectangle", "#27E1C1", "#4C8DFF", "#FF5FA2", radius_dp=2, angle=0)

# ---------------- 矢量图标 ----------------
VEC = '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="#FFFFFFFF" android:pathData="%s" />
</vector>
'''
open(os.path.join(DRAWABLE, "ic_stat_radio.xml"), "w", encoding="utf-8").write(VEC % (
    "M17.4,3.3c-0.3,-0.1,-0.6,0,-0.8,0.2L8.9,7.5H4.5C3.4,7.5,2.5,8.4,2.5,9.5v5c0,1.1,0.9,2,2,2h15c1.1,0,2,-0.9,2,-2v-5c0,-1.1,-0.9,-2,-2,-2h-2.3l1.9,-3c0.2,-0.4,0.1,-0.8,-0.3,-0.9L17.4,3.3z"
    "M17.8,10.6c0.9,0,1.6,0.7,1.6,1.6s-0.7,1.6,-1.6,1.6s-1.6,-0.7,-1.6,-1.6S16.9,10.6,17.8,10.6z"
    "M5.5,10.8h7v3.6h-7V10.8z"
))
open(os.path.join(DRAWABLE, "ic_notif_play.xml"), "w", encoding="utf-8").write(
    VEC % "M8,5.2v13.6c0,0.5,0.5,0.8,0.9,0.5l10.4,-6.8c0.4,-0.3,0.4,-0.8,0,-1.1L8.9,4.7C8.5,4.4,8,4.7,8,5.2z")
open(os.path.join(DRAWABLE, "ic_notif_pause.xml"), "w", encoding="utf-8").write(
    VEC % "M6.5,5h3.6v14H6.5zM13.9,5h3.6v14h-3.6z")
open(os.path.join(DRAWABLE, "ic_notif_prev.xml"), "w", encoding="utf-8").write(
    VEC % "M6.5,6h2.3v12H6.5zM19.5,6.6v10.8c0,0.5,-0.6,0.8,-1,0.5l-7.3,-5.4c-0.3,-0.3,-0.3,-0.8,0,-1l7.3,-5.4C18.9,5.8,19.5,6.1,19.5,6.6z")
open(os.path.join(DRAWABLE, "ic_notif_next.xml"), "w", encoding="utf-8").write(
    VEC % "M15.2,6h2.3v12h-2.3zM4.5,6.6v10.8c0,0.5,0.6,0.8,1,0.5l7.3,-5.4c0.3,-0.3,0.3,-0.8,0,-1L5.5,6.1C5.1,5.8,4.5,6.1,4.5,6.6z")


# ---------------- 布局片段 ----------------
def info_column(band_size, freq_size, name_size, state_size=9.5, meta_size=9.5):
    """左侧信息列：行1 波段+状态+地区；行2 大频率+台名"""
    return '''    <LinearLayout
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_weight="1"
        android:orientation="vertical">

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="horizontal"
            android:gravity="center_vertical">

            <TextView
                android:id="@+id/notif_band"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:fontFamily="sans-serif-condensed"
                android:includeFontPadding="false"
                android:letterSpacing="0.1"
                android:text="FM"
                android:textSize="%(band).1fsp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/notif_state"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginStart="6dp"
                android:includeFontPadding="false"
                android:text="正在播放"
                android:textSize="%(state).1fsp" />

            <TextView
                android:id="@+id/notif_meta"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:layout_marginStart="8dp"
                android:ellipsize="end"
                android:gravity="end"
                android:includeFontPadding="false"
                android:maxLines="1"
                android:text="广州 · 广东 · 交通广播"
                android:textSize="%(meta).1fsp" />
        </LinearLayout>

        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:layout_marginTop="1dp"
            android:orientation="horizontal"
            android:gravity="center_vertical">

            <TextView
                android:id="@+id/notif_freq"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:fontFamily="sans-serif-condensed"
                android:includeFontPadding="false"
                android:letterSpacing="-0.02"
                android:text="105.2"
                android:textSize="%(freq).1fsp"
                android:textStyle="bold" />

            <TextView
                android:id="@+id/notif_name"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:layout_marginStart="6dp"
                android:ellipsize="end"
                android:includeFontPadding="false"
                android:maxLines="1"
                android:text="广东交通广播"
                android:textSize="%(name).1fsp"
                android:textStyle="bold" />
        </LinearLayout>
    </LinearLayout>

''' % dict(band=band_size, state=state_size, meta=meta_size, freq=freq_size, name=name_size)


HIDDEN_TILE = '''    <TextView
        android:id="@+id/notif_tile"
        android:layout_width="1dp"
        android:layout_height="1dp"
        android:visibility="gone" />
'''
HIDDEN_BAR = '''    <FrameLayout
        android:id="@+id/notif_bar"
        android:layout_width="1dp"
        android:layout_height="1dp"
        android:visibility="gone" />
'''


def tile(width=40, height=40):
    return '''    <TextView
        android:id="@+id/notif_tile"
        android:layout_width="%ddp"
        android:layout_height="%ddp"
        android:gravity="center"
        android:includeFontPadding="false"
        android:text="粤"
        android:textColor="#FFFFFFFF"
        android:textSize="16sp"
        android:textStyle="bold" />
''' % (width, height)


def controls(prev=28, play=38, prev_pad=7, play_pad=10):
    return '''    <LinearLayout
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_marginStart="4dp"
        android:orientation="horizontal"
        android:gravity="center_vertical">

        <ImageView
            android:id="@+id/notif_prev"
            android:layout_width="%(prev)ddp"
            android:layout_height="%(prev)ddp"
            android:padding="%(pp)ddp"
            android:contentDescription="上一个电台"
            android:src="@drawable/ic_notif_prev" />

        <ImageView
            android:id="@+id/notif_play"
            android:layout_width="%(play)ddp"
            android:layout_height="%(play)ddp"
            android:layout_marginStart="3dp"
            android:layout_marginEnd="3dp"
            android:padding="%(gp)ddp"
            android:contentDescription="播放或暂停"
            android:src="@drawable/ic_notif_pause" />

        <ImageView
            android:id="@+id/notif_next"
            android:layout_width="%(prev)ddp"
            android:layout_height="%(prev)ddp"
            android:padding="%(pp)ddp"
            android:contentDescription="下一个电台"
            android:src="@drawable/ic_notif_next" />
    </LinearLayout>
''' % dict(prev=prev, play=play, pp=prev_pad, gp=play_pad)


def head(pad_left, pad_right, pad_top, pad_bottom):
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<LinearLayout ' + NS + '\n'
            '    android:id="@+id/notif_root"\n'
            '    android:layout_width="match_parent"\n'
            '    android:layout_height="wrap_content"\n'
            '    android:orientation="horizontal"\n'
            '    android:gravity="center_vertical"\n'
            '    android:paddingLeft="%ddp"\n'
            '    android:paddingRight="%ddp"\n'
            '    android:paddingTop="%ddp"\n'
            '    android:paddingBottom="%ddp">\n\n' % (pad_left, pad_right, pad_top, pad_bottom))


def write_layout(name, xml):
    open(os.path.join(LAYOUT, name), "w", encoding="utf-8").write(xml)


# ---- INK：黑底 + 白大数字 + 珊瑚播放 ----
write_layout("notification_ink.xml",
             head(14, 10, 8, 8)
             + info_column(10, 24, 13.5)
             + HIDDEN_TILE + HIDDEN_BAR
             + controls()
             + '</LinearLayout>\n')

# ---- GLASS：毛玻璃 + 渐变字块 + 渐变播放 ----
write_layout("notification_glass.xml",
             head(10, 8, 8, 8)
             + tile(40, 40)
             + '    <LinearLayout\n'
               '        android:layout_width="0dp"\n'
               '        android:layout_height="wrap_content"\n'
               '        android:layout_weight="1"\n'
               '        android:layout_marginStart="9dp"\n'
               '        android:orientation="vertical">\n'
             + info_column(10, 20, 13)
               .replace('    <LinearLayout\n        android:layout_width="0dp"', '        <LinearLayout\n            android:layout_width="match_parent"', 1)
               .replace('        android:layout_weight="1"\n        android:orientation="vertical">', '        android:orientation="vertical">', 1)
             + '    </LinearLayout>\n\n'
             + HIDDEN_BAR
             + controls()
             + '</LinearLayout>\n')

# ---- SIGNAL：白卡黑描边硬阴影 + 黑块波段 + 方形蓝播放 ----
write_layout("notification_signal.xml",
             head(12, 12, 7, 11)
             + info_column(9.5, 23, 13)
             + HIDDEN_TILE + HIDDEN_BAR
             + controls()
             + '</LinearLayout>\n')

# ---- HALO：纯黑 + 霓虹竖条 + 渐变播放 ----
write_layout("notification_halo.xml",
             head(10, 8, 8, 8)
             + '''    <FrameLayout
        android:id="@+id/notif_bar"
        android:layout_width="3dp"
        android:layout_height="38dp"
        android:layout_marginEnd="9dp" />

'''
             + HIDDEN_TILE
             + info_column(9.5, 23, 13)
             + controls()
             + '</LinearLayout>\n')

print("notification resources written (compact)")
