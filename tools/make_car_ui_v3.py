#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""车机模式 UI 设计稿 v3（Pillow）。
  对齐手机端款式：频谱条（CardSpectrum 同构）、方形电台卡（StationCards 同构）。
  播放页 = 左「台名 + 大频谱 + 控制」 / 右「横向拖动电台卡片行」。
  输出 docs/carui/*.png、四主题总览 overview.png、频谱动效 gif。
"""
import math
import os
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "docs", "carui")
FONT = "C:/Windows/Fonts/msyh.ttc"
FONT_B = "C:/Windows/Fonts/msyhbd.ttc"
W, H = 1920, 1080

THEMES = {
    "ink": {
        "name": "墨夜调频", "sub": "深色编辑风 · 珊瑚橙",
        "bg": (11, 14, 19), "bg2": (13, 17, 25), "card": (18, 23, 34), "card2": (13, 17, 25),
        "card_hi": (36, 26, 25), "card_hi2": (18, 21, 29),
        "ink": (242, 244, 248), "ink2": (201, 209, 221), "mut": (141, 151, 168), "dim": (111, 123, 141),
        "acc": (255, 90, 60), "acc2": (255, 138, 110), "acc_ink": (26, 13, 7), "hl": (255, 196, 107),
        "good": (74, 222, 128),
        "line": (255, 255, 255, 18), "hair": (255, 255, 255, 13),
        "radius": 20, "outline": 0, "hard": 0,
        "btn_color": (255, 90, 60), "btn_ink": (26, 13, 7), "pn": "solid",
        "chip": (255, 255, 255, 15), "chip_line": (255, 255, 255, 26), "chip_ink": (174, 183, 198),
        "chip_on": (242, 244, 248), "chip_on_ink": (11, 14, 19), "nav_ink": (111, 123, 141),
        "field": (18, 23, 34), "field_line": (255, 255, 255, 26),
        "spec": [(255, 122, 92), (255, 90, 60)],
        "spec_off": [(255, 255, 255, 56), (255, 255, 255, 38)],
        "tile": [(255, 122, 92), (255, 61, 110)], "row_on": (255, 90, 60, 33), "row_on_ink": (255, 138, 110),
    },
    "glass": {
        "name": "柔光玻璃", "sub": "浅色渐变 · 毛玻璃",
        "bg": (244, 233, 255), "bg2": (255, 255, 255), "card": (255, 255, 255), "card2": (255, 250, 252),
        "card_hi": (255, 255, 255), "card_hi2": (255, 255, 255),
        "ink": (30, 27, 46), "ink2": (74, 68, 99), "mut": (122, 113, 144), "dim": (129, 119, 153),
        "acc": (124, 107, 255), "acc2": (255, 93, 147), "acc_ink": (255, 255, 255), "hl": (255, 138, 92),
        "good": (22, 168, 116),
        "line": (255, 255, 255, 230), "hair": (140, 120, 180, 40),
        "radius": 26, "outline": 1, "hard": 0,
        "btn_color": (124, 107, 255), "btn_ink": (255, 255, 255), "pn": "grad3",
        "chip": (255, 255, 255, 210), "chip_line": (255, 255, 255, 235), "chip_ink": (91, 83, 117),
        "chip_on": (36, 30, 58), "chip_on_ink": (255, 255, 255), "nav_ink": (129, 119, 153),
        "field": (255, 255, 255), "field_line": (255, 255, 255, 240),
        "spec": [(142, 123, 255), (255, 107, 154), (255, 163, 92)],
        "spec_off": [(140, 120, 180, 70), (140, 120, 180, 40)],
        "tile": [(255, 154, 98), (255, 77, 126)], "row_on": (255, 255, 255, 235), "row_on_ink": (30, 27, 46),
        "glow": (255, 180, 208),
    },
    "signal": {
        "name": "潮纸签名", "sub": "米色纸面 · 新粗野",
        "bg": (243, 239, 228), "bg2": (237, 232, 218), "card": (255, 255, 255), "card2": (243, 239, 228),
        "card_hi": (255, 255, 255), "card_hi2": (255, 255, 255),
        "ink": (18, 18, 18), "ink2": (58, 54, 45), "mut": (108, 102, 86), "dim": (138, 131, 113),
        "acc": (47, 75, 255), "acc2": (255, 91, 55), "acc_ink": (255, 255, 255), "hl": (216, 242, 75),
        "good": (21, 128, 61),
        "line": (18, 18, 18, 255), "hair": (18, 18, 18, 60),
        "radius": 14, "outline": 2, "hard": 4,
        "btn_color": (47, 75, 255), "btn_ink": (255, 255, 255), "pn": "flat",
        "chip": (255, 255, 255, 255), "chip_line": (18, 18, 18, 255), "chip_ink": (18, 18, 18),
        "chip_on": (18, 18, 18), "chip_on_ink": (216, 242, 75), "nav_ink": (18, 18, 18),
        "field": (255, 255, 255), "field_line": (18, 18, 18, 255),
        "spec": [(18, 18, 18), (255, 91, 55)],
        "spec_off": [(18, 18, 18, 44), (18, 18, 18, 26)],
        "tile": [(255, 91, 55), (255, 91, 55)], "row_on": (18, 18, 18, 255), "row_on_ink": (255, 255, 255),
    },
    "halo": {
        "name": "光环调频", "sub": "OLED 纯黑 · 霓虹光环",
        "bg": (5, 6, 10), "bg2": (8, 10, 16), "card": (11, 14, 22), "card2": (10, 13, 21),
        "card_hi": (14, 20, 34), "card_hi2": (10, 13, 21),
        "ink": (244, 246, 251), "ink2": (199, 206, 221), "mut": (122, 130, 150), "dim": (91, 99, 121),
        "acc": (76, 141, 255), "acc2": (179, 107, 255), "acc_ink": (6, 7, 12), "hl": (39, 225, 193),
        "good": (39, 225, 193),
        "line": (255, 255, 255, 14), "hair": (255, 255, 255, 10),
        "radius": 20, "outline": 0, "hard": 0,
        "btn_color": (76, 141, 255), "btn_ink": (6, 7, 12), "pn": "grad4",
        "chip": (255, 255, 255, 10), "chip_line": (255, 255, 255, 24), "chip_ink": (155, 163, 184),
        "chip_on": (244, 246, 251), "chip_on_ink": (6, 7, 12), "nav_ink": (91, 99, 121),
        "field": (11, 14, 22), "field_line": (255, 255, 255, 26),
        "spec": [(39, 225, 193), (76, 141, 255), (179, 107, 255), (255, 95, 162)],
        "spec_off": [(255, 255, 255, 26), (255, 255, 255, 14)],
        "tile": [(39, 225, 193), (76, 141, 255)], "row_on": (76, 141, 255, 41), "row_on_ink": (244, 246, 251),
        "glow": (76, 141, 255),
    },
}

SCREENS = ["now", "browse", "china", "fav", "custom", "manage"]
CN = {"now": "播放页", "browse": "首页", "china": "中国", "fav": "收藏", "custom": "自定义", "manage": "管理"}


def font(sz, bold=False):
    try:
        return ImageFont.truetype(FONT_B if bold else FONT, sz)
    except Exception:
        return ImageFont.load_default()


def rgba(c, a=None):
    if len(c) == 4:
        return c if a is None else (c[0], c[1], c[2], int(c[3] * a))
    return (c[0], c[1], c[2], 255) if a is None else (c[0], c[1], c[2], int(255 * a))


def mixc(c1, c2, t):
    return tuple(int(c1[i] + (c2[i] - c1[i]) * t) for i in range(3))


def grad_fill(img, box, colors, horizontal=False, radius=0):
    x0, y0, x1, y1 = [int(v) for v in box]
    w, h = max(1, x1 - x0), max(1, y1 - y0)
    g = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(g)
    n = len(colors)
    rng = range(w) if horizontal else range(h)
    for i in rng:
        t = i / max(1, len(rng) - 1)
        seg = t * (n - 1)
        j = min(int(seg), n - 2)
        col = mixc(colors[j], colors[j + 1], seg - j)
        if horizontal:
            d.line([(i, 0), (i, h)], fill=col)
        else:
            d.line([(0, i), (w, i)], fill=col)
    if radius > 0:
        mask = Image.new("L", (w, h), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
        img.paste(g, (x0, y0), mask)
    else:
        img.paste(g, (x0, y0))


def spectrum(img, x, y, w, h, colors, seed=0, n=26, live=True):
    """竖条频谱：底→顶渐变、圆角竖条（与 CardSpectrum 同构）"""
    gap = w / n
    bw = max(2.0, gap * 0.6)
    for i in range(n):
        if live:
            v = 0.18 + 0.72 * abs(math.sin(i * 0.62 + seed * 1.7)) * (0.55 + 0.45 * abs(math.sin(i * 0.31 + seed)))
        else:
            v = 0.22 + 0.40 * abs(math.sin(i * 1.31 + seed * 1.7)) * (0.5 + 0.5 * abs(math.sin(i * 0.33 + seed)))
        bh = max(bw * 0.85, h * v)
        bx = x + i * gap + (gap - bw) / 2
        by = y + h - bh
        g = Image.new("RGB", (max(1, int(bw)), max(1, int(bh))))
        gd = ImageDraw.Draw(g)
        for yy in range(g.size[1]):
            t = yy / max(1, g.size[1] - 1)
            seg = t * (len(colors) - 1)
            j = min(int(seg), len(colors) - 2)
            gd.line([(0, yy), (g.size[0], yy)], fill=mixc(colors[j], colors[j + 1], seg - j))
        mask = Image.new("L", g.size, 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, g.size[0] - 1, g.size[1] - 1],
                                               radius=min(bw / 2.6, max(1, min(g.size)) / 2), fill=255)
        img.paste(g, (int(bx), int(by)), mask)


def draw_rrect(img, box, fill=None, radius=0, outline=None, ow=0, shadow=None, hard=0, grad=None, horizontal=False):
    x0, y0, x1, y1 = [int(v) for v in box]
    d = ImageDraw.Draw(img, "RGBA")
    if hard:
        d.rounded_rectangle([x0 + hard, y0 + hard, x1 + hard, y1 + hard], radius=radius, fill=(18, 18, 18, 255))
    if shadow:
        sc, sa, sr = shadow
        sh = Image.new("RGBA", img.size, (0, 0, 0, 0))
        ImageDraw.Draw(sh).rounded_rectangle([x0, y0 + sr // 2, x1, y1 + sr // 2], radius=radius, fill=(sc[0], sc[1], sc[2], sa))
        img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(sr // 2)))
    if grad:
        grad_fill(img, box, grad, horizontal=horizontal, radius=radius)
    elif fill is not None:
        d.rounded_rectangle([x0, y0, x1, y1], radius=radius, fill=rgba(fill))
    if outline and ow:
        d.rounded_rectangle([x0, y0, x1, y1], radius=radius, outline=rgba(outline), width=ow)


def tx(img, xy, s, sz, fill, bold=False, anchor="la"):
    ImageDraw.Draw(img).text(xy, s, font=font(sz, bold), fill=rgba(fill), anchor=anchor)


def chev(d, cx, cy, s, color, right=True, lw=4):
    if right:
        d.line([(cx - s * 0.3, cy - s * 0.5), (cx + s * 0.28, cy), (cx - s * 0.3, cy + s * 0.5)], fill=rgba(color), width=lw, joint="curve")
    else:
        d.line([(cx + s * 0.3, cy - s * 0.5), (cx - s * 0.28, cy), (cx + s * 0.3, cy + s * 0.5)], fill=rgba(color), width=lw, joint="curve")


def play_icon(d, cx, cy, s, color, paused=True):
    if paused:
        bw = s * 0.28
        d.rounded_rectangle([cx - s * 0.42, cy - s * 0.5, cx - s * 0.42 + bw, cy + s * 0.5], radius=bw / 3, fill=rgba(color))
        d.rounded_rectangle([cx + s * 0.42 - bw, cy - s * 0.5, cx + s * 0.42, cy + s * 0.5], radius=bw / 3, fill=rgba(color))
    else:
        d.polygon([(cx - s * 0.34, cy - s * 0.5), (cx - s * 0.34, cy + s * 0.5), (cx + s * 0.5, cy)], fill=rgba(color))


def heart(d, cx, cy, s, color):
    r = s * 0.26
    d.ellipse([cx - r * 2.05, cy - r * 1.15, cx - r * 0.05, cy + r * 0.85], fill=rgba(color))
    d.ellipse([cx + r * 0.05, cy - r * 1.15, cx + r * 2.05, cy + r * 0.85], fill=rgba(color))
    d.polygon([(cx - r * 1.95, cy + r * 0.25), (cx + r * 1.95, cy + r * 0.25), (cx, cy + r * 2.1)], fill=rgba(color))


def clock(d, cx, cy, s, color, lw=3):
    r = s * 0.46
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=rgba(color), width=lw)
    d.line([(cx, cy - r * 0.5), (cx, cy), (cx + r * 0.42, cy + r * 0.22)], fill=rgba(color), width=lw, joint="curve")


def vol_icon(d, cx, cy, s, color):
    d.polygon([(cx - s * 0.5, cy - s * 0.18), (cx - s * 0.2, cy - s * 0.18), (cx + s * 0.14, cy - s * 0.5),
               (cx + s * 0.14, cy + s * 0.5), (cx - s * 0.2, cy + s * 0.18), (cx - s * 0.5, cy + s * 0.18)], fill=rgba(color))


def mic(d, cx, cy, s, color):
    d.rounded_rectangle([cx - s * 0.17, cy - s * 0.55, cx + s * 0.17, cy + s * 0.06], radius=s * 0.17, fill=rgba(color))
    d.arc([cx - s * 0.33, cy - s * 0.26, cx + s * 0.33, cy + s * 0.3], 0, 180, fill=rgba(color), width=3)
    d.line([(cx, cy + s * 0.3), (cx, cy + s * 0.52)], fill=rgba(color), width=3)


def search_icon(d, cx, cy, s, color, lw=3):
    d.ellipse([cx - s * 0.42, cy - s * 0.42, cx + s * 0.22, cy + s * 0.22], outline=rgba(color), width=lw)
    d.line([(cx + s * 0.14, cy + s * 0.14), (cx + s * 0.5, cy + s * 0.5)], fill=rgba(color), width=lw)


def chip(img, T, x, y, label, on=False, h=44, sz=20, pad=22):
    d = ImageDraw.Draw(img)
    f = font(sz)
    tw = d.textlength(label, font=f)
    w = int(tw + pad * 2)
    r = h // 2
    if on:
        d.rounded_rectangle([x, y, x + w, y + h], radius=r, fill=rgba(T["chip_on"]),
                            outline=rgba(T["chip_line"]) if T["id"] == "signal" else None, width=T["outline"] or 0)
        col = T["chip_on_ink"]
    else:
        d.rounded_rectangle([x, y, x + w, y + h], radius=r, fill=rgba(T["chip"]),
                            outline=rgba(T["chip_line"]) if T["id"] == "signal" else None, width=T["outline"] or 0)
        col = T["chip_ink"]
    d.text((x + w / 2, y + h / 2), label, font=f, fill=rgba(col), anchor="mm")
    return w


def chip_row(img, T, x, y, items, h=44, sz=20, gap=10):
    cx = x
    for it in items:
        label, on = (it[0], it[1]) if isinstance(it, tuple) else (it, False)
        cx += chip(img, T, cx, y, label, on, h, sz) + gap
    return cx


def playbtn(img, T, cx, cy, size, paused=True):
    x0, y0, x1, y1 = cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2
    d = ImageDraw.Draw(img, "RGBA")
    r = size // 2
    if T["pn"] == "grad3":
        grad_fill(img, (x0, y0, x1, y1), [(142, 123, 255), (200, 107, 255), (255, 107, 154)], radius=r)
        play_icon(d, cx, cy, size * 0.30, (255, 255, 255), paused)
    elif T["pn"] == "grad4":
        grad_fill(img, (x0, y0, x1, y1), [(39, 225, 193), (76, 141, 255), (179, 107, 255), (255, 95, 162)], horizontal=True, radius=r)
        play_icon(d, cx, cy, size * 0.30, (6, 7, 12), paused)
    elif T["pn"] == "flat":
        if T["hard"]:
            d.rounded_rectangle([x0 + T["hard"], y0 + T["hard"], x1 + T["hard"], y1 + T["hard"]], radius=r, fill=(18, 18, 18, 255))
        d.rounded_rectangle([x0, y0, x1, y1], radius=r, fill=rgba(T["btn_color"]), outline=rgba(T["chip_line"]), width=max(2, T["outline"]))
        play_icon(d, cx, cy, size * 0.30, T["acc_ink"], paused)
    else:
        d.rounded_rectangle([x0, y0, x1, y1], radius=r, fill=rgba(T["btn_color"]))
        play_icon(d, cx, cy, size * 0.30, T["btn_ink"], paused)


def station_card(img, T, x, y, cw, ch, name, freq, band, meta, on=False, live=False, seed=0):
    """方格电台卡：大频率 + 台名 + 分类城市 + 频谱条 + 状态脚注（StationCards 同构）"""
    d = ImageDraw.Draw(img, "RGBA")
    r = T["radius"]
    if T["id"] == "ink":
        grad_fill(img, (x, y, x + cw, y + ch), [T["card_hi"], T["card_hi2"]] if on else [(23, 30, 42), (16, 21, 30)], radius=r)
        d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, outline=rgba(T["acc"]) if on else rgba(T["line"]), width=3 if on else 1)
    elif T["id"] == "signal":
        if on:
            d.rounded_rectangle([x + T["hard"], y + T["hard"], x + cw + T["hard"], y + ch + T["hard"]], radius=r, fill=(18, 18, 18, 255))
        d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, fill=(255, 255, 255, 255), outline=(18, 18, 18, 255), width=2)
        if on:
            d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, fill=None, outline=rgba(T["acc"]), width=3)
    elif T["id"] == "glass":
        if on:
            sh = Image.new("RGBA", img.size, (0, 0, 0, 0))
            ImageDraw.Draw(sh).rounded_rectangle([x - 4, y - 2, x + cw + 4, y + ch + 6], radius=r, fill=(150, 130, 210, 90))
            img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(14)))
        d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, fill=(255, 255, 255, 236), outline=(255, 255, 255, 255), width=1)
        if on:
            d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, outline=rgba(T["acc"]), width=3)
    else:  # halo
        d.rounded_rectangle([x, y, x + cw, y + ch], radius=r, fill=rgba(T["card"]),
                            outline=rgba(T["acc"], 0.5) if on else rgba(T["line"]), width=1)
        if on:
            sh = Image.new("RGBA", img.size, (0, 0, 0, 0))
            ImageDraw.Draw(sh).rounded_rectangle([x - 2, y - 2, x + cw + 2, y + ch + 2], radius=r + 2, outline=(76, 141, 255, 110), width=3)
            img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(7)))

    pad = 22
    if freq:
        tx(img, (x + pad, y + pad - 4), freq, 46, T["acc2"] if on else T["ink"], bold=True)
        tw = d.textlength(freq, font=font(46, True))
        tx(img, (x + pad + tw + 8, y + pad + 18), band, 18, T["mut"], bold=True)
    else:
        tx(img, (x + pad, y + pad + 6), "ONLINE", 20, T["acc2"] if on else T["mut"], bold=True)
    tx(img, (x + pad, y + pad + 56), name, 27, T["ink"], bold=True)
    tx(img, (x + pad, y + pad + 94), meta, 19, T["mut"])
    sy = y + ch - 92
    if on and live:
        spectrum(img, x + pad, sy, cw - pad * 2, 46, T["spec"], seed=seed, n=18, live=True)
    else:
        spectrum(img, x + pad, sy, cw - pad * 2, 46, [c[:3] for c in T["spec_off"]], seed=seed, n=18, live=False)
    d.ellipse([x + pad, y + ch - 34, x + pad + 9, y + ch - 25], fill=rgba(T["acc2"] if on else T["mut"]))
    txt = "正在播放 · 信号良好" if (on and live) else "点击播放"
    tx(img, (x + pad + 16, y + ch - 40), txt, 18, T["acc2"] if (on and live) else T["mut"])


def cards_row(img, T, x, y, items, cw=300, ch=250, gap=20):
    cx = x
    for i, (name, freq, band, meta, on) in enumerate(items):
        station_card(img, T, cx, y, cw, ch, name, freq, band, meta, on=on, live=on, seed=i + 2)
        cx += cw + gap
    return cx


def status_bar(img, T, back="返回"):
    d = ImageDraw.Draw(img, "RGBA")
    chev(d, 56, 44, 18, T["ink2"], right=False, lw=4)
    tx(img, (78, 30), back, 21, T["mut"])
    bx = W - 60
    tx(img, (bx, 30), "13:06", 21, T["mut"], anchor="ra")
    bx -= 96
    for i, hh in enumerate([8, 13, 17, 11]):
        d.rounded_rectangle([bx - 62 + i * 8, 44 - hh, bx - 56 + i * 8, 44], radius=2, fill=rgba(T["good"]))
    tx(img, (bx - 78, 30), "良好", 19, T["good"], anchor="ra")


def side_nav(img, T, active, nav_w=236):
    d = ImageDraw.Draw(img, "RGBA")
    d.rectangle([0, 0, nav_w, H], fill=rgba(T["bg2"]))
    d.line([(nav_w, 0), (nav_w, H)], fill=rgba(T["line"]), width=2 if T["id"] == "signal" else 1)
    for i, it in enumerate(["首页", "中国", "全球", "收藏", "自定义", "管理"]):
        yy = 132 + i * 96
        on = it == active
        if on:
            if T["id"] == "signal":
                d.rounded_rectangle([14, yy, nav_w - 14, yy + 72], radius=12, fill=(18, 18, 18, 255))
            elif T["id"] == "glass":
                d.rounded_rectangle([14, yy, nav_w - 14, yy + 72], radius=20, fill=(36, 30, 58, 255))
            else:
                d.rounded_rectangle([14, yy, nav_w - 14, yy + 72], radius=14, fill=rgba(T["chip"]))
        tx(img, (nav_w // 2, yy + 36), it, 26, T["chip_on_ink"] if on else T["nav_ink"], bold=on, anchor="mm")
    tx(img, (nav_w // 2, H - 44), T["name"], 18, T["dim"], anchor="mm")


def mini_bar(img, T, y=H - 92):
    d = ImageDraw.Draw(img, "RGBA")
    d.rectangle([0, y, W, H], fill=rgba(T["card2"]))
    d.line([(0, y), (W, y)], fill=rgba(T["line"]), width=2 if T["id"] == "signal" else 1)
    draw_rrect(img, (40, y + 16, 100, y + 76), radius=14, grad=T["tile"])
    spectrum(img, 52, y + 26, 36, 40, [(255, 255, 255), (255, 255, 255)], seed=1, n=4, live=False)
    tx(img, (116, y + 20), "合肥交通信息广播", 25, T["ink"], bold=True)
    tx(img, (116, y + 54), "合肥 · FM90.8", 19, T["mut"])
    rx = W - 60
    chev(d, rx - 132, y + 46, 20, T["ink2"], right=False, lw=4)
    playbtn(img, T, rx - 76, y + 46, 56)
    chev(d, rx - 20, y + 46, 20, T["ink2"], right=True, lw=4)


# ---------------------------------------------------------------- 六屏

def screen_now(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    status_bar(img, T, "返回")
    LX, LW = 64, 760
    tx(img, (LX, 112), "正在播放", 27, T["acc"], bold=True)
    tx(img, (LX, 156), "安徽交通广播", 68, T["ink"], bold=True)
    tx(img, (LX, 246), "合肥 · 交通 · FM90.8 · MP3 128k", 26, T["mut"])
    SY, SH = 330, 236
    spectrum(img, LX, SY, LW, SH, T["spec"], seed=3, n=30, live=True)
    d.line([(LX, SY + SH + 16), (LX + LW, SY + SH + 16)], fill=rgba(T["line"]), width=2)
    cy = 760
    d.rounded_rectangle([LX, cy - 46, LX + 92, cy + 46], radius=46, fill=rgba(T["chip"]),
                        outline=rgba(T["chip_line"]) if T["id"] == "signal" else None, width=T["outline"] or 0)
    chev(d, LX + 46, cy, 26, T["ink2"], right=False, lw=5)
    playbtn(img, T, LX + 200, cy, 164)
    d.rounded_rectangle([LX + 308, cy - 46, LX + 400, cy + 46], radius=46, fill=rgba(T["chip"]),
                        outline=rgba(T["chip_line"]) if T["id"] == "signal" else None, width=T["outline"] or 0)
    chev(d, LX + 354, cy, 26, T["ink2"], right=True, lw=5)
    vol_icon(d, LX + 454, cy, 28, T["ink2"])
    d.rounded_rectangle([LX + 484, cy - 6, LX + 660, cy + 6], radius=6, fill=rgba(T["chip"]))
    d.rounded_rectangle([LX + 484, cy - 6, LX + 484 + 110, cy + 6], radius=6, fill=rgba(T["ink2"]))
    heart(d, LX + 706, cy - 10, 30, T["acc"])
    clock(d, LX + 706, cy + 56, 36, T["ink2"])

    RX = LX + LW + 56
    tx(img, (RX, 112), "本地电台", 34, T["ink"], bold=True)
    tx(img, (RX, 158), "合肥 · 32 台", 21, T["mut"])
    chip_row(img, T, RX, 198, [("本地", True), ("央广", False), ("收藏", False), ("其他", False)], h=44, sz=19, gap=8)
    items = [
        ("合肥交通信息广播", "90.8", "FM", "交通 · 合肥", True),
        ("合肥文艺广播", "91.5", "FM", "文艺 · 合肥", False),
        ("合肥故事广播", "88.6", "FM", "文艺曲艺 · 合肥", False),
        ("合肥文旅广播", "92.3", "FM", "旅游 · 合肥", False),
        ("安徽交通广播", "90.8", "FM", "交通 · 安徽", False),
    ]
    cards_row(img, T, RX, 266, items, cw=286, ch=252, gap=18)
    tx(img, (RX + 14, 544), "左右拖动查看更多", 18, T["dim"])
    d.ellipse([RX + 2, 548, RX + 10, 556], fill=rgba(T["acc"]))
    tx(img, (RX + 4, 598), "最近收听", 24, T["ink2"], bold=True)
    recent = [("中国之声", "106.1", "FM"), ("音乐之声", "90.0", "FM"), ("经济之声", "96.6", "FM"),
              ("文艺之声", "106.6", "FM"), ("怀远人民广播电台", "95.1", "FM")]
    for i, (nm, fr, bd) in enumerate(recent):
        yy = 646 + i * 78
        draw_rrect(img, (RX, yy, W - 60, yy + 64), radius=T["radius"] - 6, fill=T["card"],
                   outline=T["line"] if T["id"] in ("ink", "halo") else (T["hair"] if T["id"] == "signal" else None),
                   ow=1 if T["id"] in ("ink", "halo", "signal") else 0,
                   shadow=(T["glow"], 30, 8) if T["id"] == "glass" else None)
        spectrum(img, RX + 18, yy + 14, 70, 34, T["spec"], seed=i, n=7, live=False)
        tx(img, (RX + 104, yy + 8), nm, 24, T["ink"])
        tx(img, (RX + 104, yy + 34), f"{bd} {fr}", 18, T["mut"])
        chev(d, W - 84, yy + 31, 18, T["dim"], right=True, lw=3)


def screen_browse(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    side_nav(img, T, "首页")
    status_bar(img, T, "春雷收音机")
    X0 = 280
    tx(img, (X0, 110), "本地电台", 44, T["ink"], bold=True)
    tx(img, (X0, 168), "定位 合肥 · 32 台 · 和风 24°", 23, T["mut"])
    chip_row(img, T, X0, 210, [("本地 32", True), ("央广 42", False), ("收藏 6", False), ("其他 244", False)], h=48, sz=21, gap=10)
    items = [
        ("合肥交通信息广播", "90.8", "FM", "交通 · 合肥", True),
        ("合肥文艺广播", "91.5", "FM", "文艺 · 合肥", False),
        ("合肥故事广播", "88.6", "FM", "文艺曲艺 · 合肥", False),
        ("合肥文旅广播", "92.3", "FM", "旅游 · 合肥", False),
        ("安徽交通广播", "90.8", "FM", "交通 · 安徽", False),
        ("安徽生活广播", "97.1", "FM", "生活都市 · 安徽", False),
    ]
    cards_row(img, T, X0, 276, items, cw=300, ch=252, gap=18)
    tx(img, (X0, 566), "全部本地电台", 26, T["ink"], bold=True)
    rows = [("合肥交通信息广播", "交通 · 合肥 · FM90.8", True), ("合肥文艺广播", "文艺 · 合肥 · FM91.5", False),
            ("合肥故事广播", "文艺曲艺 · 合肥 · FM88.6", False), ("安徽交通广播", "交通 · 安徽 · FM90.8", False),
            ("怀远人民广播电台", "新闻综合 · 蚌埠 · FM95.1", False)]
    for i, (nm, sub, cur) in enumerate(rows):
        yy = 612 + i * 76
        if cur:
            draw_rrect(img, (X0, yy, W - 60, yy + 64), radius=T["radius"] - 4, fill=T["row_on"])
        spectrum(img, X0 + 20, yy + 16, 64, 32, T["spec"] if cur else [c[:3] for c in T["spec_off"]], seed=i, n=7, live=cur)
        tx(img, (X0 + 106, yy + 8), nm, 27, T["row_on_ink"] if cur else T["ink"], bold=cur)
        tx(img, (X0 + 106, yy + 36), sub, 19, T["mut"])
        if cur:
            tx(img, (W - 96, yy + 32), "播放中", 20, T["acc2"], anchor="ra")
    mini_bar(img, T)


def screen_china(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    side_nav(img, T, "中国")
    status_bar(img, T, "春雷收音机")
    X0 = 280
    tx(img, (X0, 110), "中国电台", 44, T["ink"], bold=True)
    tx(img, (X0, 168), "1,927 台 · 央广 42 · 其他 244", 23, T["mut"])
    draw_rrect(img, (X0, 212, W - 200, 266), radius=T["radius"] - 6, fill=T["field"], outline=T["field_line"], ow=T["outline"] or 1)
    search_icon(d, X0 + 34, 238, 24, T["mut"])
    tx(img, (X0 + 64, 224), "搜索电台名称 / 频率 / 城市", 22, T["mut"])
    draw_rrect(img, (W - 184, 212, W - 60, 266), radius=T["radius"] - 6, fill=T["acc"])
    mic(d, W - 122, 238, 26, T["acc_ink"] if T["id"] in ("ink", "signal") else (255, 255, 255))
    chip_row(img, T, X0, 288, [("全部", True), ("央广 42", False), ("其他 244", False), ("北京 33", False), ("上海 41", False), ("安徽 103", False), ("广东 70", False)], h=46, sz=20)
    chip_row(img, T, X0, 348, [("交通", True), ("新闻", False), ("音乐", False), ("经济", False), ("文艺", False), ("生活", False)], h=46, sz=20)
    items = [("安徽交通广播", "90.8", "FM", "交通 · 安徽", True), ("安徽生活广播", "97.1", "FM", "生活都市 · 安徽", False),
             ("安徽音乐广播", "89.5", "FM", "音乐 · 安徽", False), ("安徽故事广播", "97.1", "FM", "文艺曲艺 · 安徽", False),
             ("怀远人民广播电台", "95.1", "FM", "新闻综合 · 蚌埠", False)]
    cards_row(img, T, X0, 416, items, cw=286, ch=230, gap=18)
    rows = [("安徽老年广播", "生活都市 · 安徽"), ("安徽农村广播", "乡村 · 安徽"), ("安徽戏曲广播", "文艺曲艺 · 安徽"),
            ("安徽小说评书广播", "文艺曲艺 · 安徽"), ("安徽旅游广播", "生活都市 · 安徽")]
    for i, (nm, sub) in enumerate(rows):
        yy = 676 + i * 66
        spectrum(img, X0 + 18, yy + 14, 56, 28, [c[:3] for c in T["spec_off"]], seed=i + 3, n=6, live=False)
        tx(img, (X0 + 96, yy + 6), nm, 25, T["ink"])
        tx(img, (X0 + 96, yy + 32), sub, 18, T["mut"])
        chev(d, W - 84, yy + 28, 16, T["dim"], right=True, lw=3)
    mini_bar(img, T)


def screen_fav(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    side_nav(img, T, "收藏")
    status_bar(img, T, "春雷收音机")
    X0 = 280
    tx(img, (X0, 110), "我的收藏", 44, T["ink"], bold=True)
    tx(img, (X0, 168), "6 台 · 长按可拖动排序", 23, T["mut"])
    chip_row(img, T, X0, 210, [("按最近", True), ("按名称", False), ("手动管理", False)], h=46, sz=20)
    names = [("安徽交通广播", "90.8", "FM", "交通 · 安徽", True), ("中国之声", "106.1", "FM", "新闻 · 央广", False),
             ("合肥文艺广播", "91.5", "FM", "文艺 · 合肥", False), ("音乐之声", "90.0", "FM", "音乐 · 央广", False),
             ("经济之声", "96.6", "FM", "经济 · 央广", False), ("怀远人民广播电台", "95.1", "FM", "新闻综合 · 蚌埠", False)]
    cw, ch = 400, 230
    for i, (nm, fr, bd, meta, on) in enumerate(names):
        gx = X0 + (i % 4) * (cw + 18)
        gy = 282 + (i // 4) * (ch + 18)
        station_card(img, T, gx, gy, cw, ch, nm, fr, bd, meta, on=on, live=on, seed=i + 5)
    gx = X0 + 2 * (cw + 18)
    gy = 282 + 1 * (ch + 18)
    draw_rrect(img, (gx, gy, gx + cw, gy + ch), radius=T["radius"], fill=None, outline=T["line"], ow=2)
    cx, cy = gx + cw // 2, gy + ch // 2
    d.ellipse([cx - 24, cy - 46, cx + 24, cy + 2], outline=rgba(T["mut"]), width=4)
    d.line([(cx - 8, cy - 22), (cx + 8, cy - 22)], fill=rgba(T["mut"]), width=4)
    d.line([(cx, cy - 30), (cx, cy - 14)], fill=rgba(T["mut"]), width=4)
    tx(img, (cx, cy + 26), "添加电台", 22, T["mut"], anchor="mm")
    mini_bar(img, T)


def screen_custom(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    side_nav(img, T, "自定义")
    status_bar(img, T, "春雷收音机")
    X0 = 280
    tx(img, (X0, 110), "自定义电台", 44, T["ink"], bold=True)
    tx(img, (X0, 168), "手填流地址添加 · 已添加 3 台", 23, T["mut"])
    fields = [("电台名称", "我的家乡台", False), ("流地址", "https://example.com/stream.mp3", False), ("分类", "新闻综合", True)]
    for i, (lab, val, sel) in enumerate(fields):
        yy = 232 + i * 132
        tx(img, (X0, yy), lab, 21, T["mut"])
        draw_rrect(img, (X0, yy + 34, X0 + 780, yy + 100), radius=T["radius"] - 6, fill=T["field"],
                   outline=T["acc"] if sel else T["field_line"], ow=3 if sel else (T["outline"] or 1))
        tx(img, (X0 + 26, yy + 52), val, 27, T["ink"] if i < 2 else T["acc"], bold=(i == 2))
        if sel:
            draw_rrect(img, (X0, yy + 110, X0 + 780, yy + 110 + 3 * 54), radius=T["radius"] - 6, fill=T["card"],
                       outline=T["field_line"], ow=1, shadow=(T["glow"], 70, 14) if T["id"] == "glass" else None,
                       hard=T["hard"] if T["id"] == "signal" else 0)
            for k, op in enumerate(["新闻综合", "交通", "音乐"]):
                oy = yy + 118 + k * 54
                if k == 0:
                    draw_rrect(img, (X0 + 10, oy - 4, X0 + 770, oy + 48), radius=T["radius"] - 10, fill=rgba(T["acc"], 0.14))
                tx(img, (X0 + 28, oy + 2), op, 25, T["acc"] if k == 0 else T["ink"], bold=(k == 0))
    draw_rrect(img, (X0, 636, X0 + 320, 706), radius=T["radius"] - 6, fill=T["acc"])
    tx(img, (X0 + 160, 671), "保存并播放", 26, T["acc_ink"] if T["id"] in ("ink", "signal") else (255, 255, 255), bold=True, anchor="mm")
    lx = X0 + 840
    tx(img, (lx, 232), "已添加", 26, T["ink"], bold=True)
    for i, nm in enumerate(["我的家乡台", "测试频道", "老人爱听戏"]):
        yy = 278 + i * 96
        draw_rrect(img, (lx, yy, W - 60, yy + 80), radius=T["radius"] - 4, fill=T["card"],
                   outline=T["line"] if T["id"] in ("ink", "halo") else (T["hair"] if T["id"] == "signal" else None),
                   ow=1 if T["id"] in ("ink", "halo", "signal") else 0,
                   shadow=(T["glow"], 30, 8) if T["id"] == "glass" else None)
        spectrum(img, lx + 18, yy + 18, 52, 40, T["spec"], seed=i, n=5, live=False)
        tx(img, (lx + 92, yy + 18), nm, 26, T["ink"])
        tx(img, (lx + 92, yy + 48), "自定义", 18, T["mut"])
        chev(d, W - 88, yy + 40, 18, T["dim"], right=True, lw=3)
    mini_bar(img, T)


def screen_manage(img, T):
    d = ImageDraw.Draw(img, "RGBA")
    side_nav(img, T, "管理")
    status_bar(img, T, "春雷收音机")
    X0 = 280
    tx(img, (X0, 110), "管理", 44, T["ink"], bold=True)
    tx(img, (X0, 168), "体检 · 同步 · 主题 · 定位", 23, T["mut"])
    tiles = [("体检", "扫描失效电台", "检查"), ("同步线路", "批量更新流地址", "同步"), ("主题", "四套主题联动", "切换"),
             ("自动定位", "合肥 · 手动切换", "设置"), ("语音播报", "开关", "开启"), ("关于", "v1.8.1", "查看")]
    for i, (t1, t2, btn) in enumerate(tiles):
        gx = X0 + (i % 3) * (500 + 20)
        gy = 232 + (i // 3) * (230 + 20)
        draw_rrect(img, (gx, gy, gx + 500, gy + 220), radius=T["radius"], fill=T["card"],
                   outline=T["line"] if T["id"] in ("ink", "halo") else (T["hair"] if T["id"] == "signal" else None),
                   ow=1 if T["id"] in ("ink", "halo", "signal") else 0,
                   shadow=(T["glow"], 50, 12) if T["id"] == "glass" else None)
        spectrum(img, gx + 30, gy + 26, 160, 44, T["spec"] if i == 0 else [c[:3] for c in T["spec_off"]], seed=i, n=10, live=(i == 0))
        tx(img, (gx + 30, gy + 78), t1, 36, T["ink"], bold=True)
        tx(img, (gx + 30, gy + 128), t2, 21, T["mut"])
        chip(img, T, gx + 30, gy + 166, btn, on=True, h=44, sz=20)
    mini_bar(img, T)


PAINTERS = {"now": screen_now, "browse": screen_browse, "china": screen_china,
            "fav": screen_fav, "custom": screen_custom, "manage": screen_manage}


def render_theme(theme_id):
    T = dict(THEMES[theme_id]); T["id"] = theme_id
    os.makedirs(OUT, exist_ok=True)
    for scr in SCREENS:
        img = Image.new("RGBA", (W, H), rgba(T["bg"]))
        if theme_id == "glass":
            grad_fill(img, (0, 0, W, H), [(244, 233, 255), (255, 233, 221), (228, 241, 255), (232, 251, 241)])
        elif theme_id == "halo":
            for (cx, cy, r, col) in [(280, 40, 760, (76, 141, 255, 40)), (1760, 1060, 560, (179, 107, 255, 32))]:
                sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
                ImageDraw.Draw(sh).ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
                img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(170)))
        elif theme_id == "ink":
            sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
            ImageDraw.Draw(sh).ellipse([W - 420, -340, W + 420, 400], fill=(255, 90, 60, 28))
            img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(190)))
        PAINTERS[scr](img, T)
        d = ImageDraw.Draw(img, "RGBA")
        d.rounded_rectangle([W - 400, H - 58, W - 44, H - 16], radius=21, fill=rgba(T["chip"]),
                            outline=rgba(T["chip_line"]) if T["id"] == "signal" else None, width=T["outline"] or 0)
        tx(img, (W - 222, H - 36), f"{T['name']} · {CN[scr]}", 17, T["mut"], anchor="mm")
        img.convert("RGB").save(os.path.join(OUT, f"{theme_id}_{scr}.png"))
    print("done:", theme_id, flush=True)


def montage():
    cols, rows, gap = 6, 4, 18
    tw, th = 640, 360
    Wm = cols * tw + (cols + 1) * gap
    Hm = rows * (th + 40) + (rows + 1) * gap + 50
    canvas = Image.new("RGB", (Wm, Hm), (14, 16, 22))
    tx(canvas, (gap, 18), "春雷收音机 · 车机模式 四主题 × 六屏（左 台名+频谱+控制 / 右 横向拖动电台卡）", 24, (238, 241, 248), bold=True)
    for r, tid in enumerate(["ink", "glass", "signal", "halo"]):
        for c, scr in enumerate(SCREENS):
            im = Image.open(os.path.join(OUT, f"{tid}_{scr}.png")).resize((tw, th), Image.LANCZOS)
            canvas.paste(im, (gap + c * (tw + gap), 50 + gap + r * (th + 40 + gap)))
        tx(canvas, (gap + 4, 50 + gap + r * (th + 40 + gap) + th + 8),
           THEMES[tid]["name"] + " · " + THEMES[tid]["sub"], 19, (200, 205, 215))
    canvas.save(os.path.join(OUT, "overview.png"))
    print("overview ok", flush=True)


def gif_now():
    """播放页频谱动效（GIF）"""
    for tid in ["ink", "halo"]:
        T = dict(THEMES[tid]); T["id"] = tid
        frames = []
        for f in range(14):
            img = Image.new("RGBA", (W, H), rgba(T["bg"]))
            if tid == "halo":
                for (cx, cy, r, col) in [(280, 40, 760, (76, 141, 255, 40)), (1760, 1060, 560, (179, 107, 255, 32))]:
                    sh = Image.new("RGBA", (W, H), (0, 0, 0, 0))
                    ImageDraw.Draw(sh).ellipse([cx - r, cy - r, cx + r, cy + r], fill=col)
                    img.alpha_composite(sh.filter(ImageFilter.GaussianBlur(170)))
            screen_now(img, T)
            spectrum(img, 64, 330, 760, 236, T["spec"], seed=3 + f * 0.45, n=30, live=True)
            frames.append(img.convert("RGB").resize((960, 540), Image.LANCZOS))
        frames[0].save(os.path.join(OUT, f"anim_{tid}.gif"), save_all=True, append_images=frames[1:],
                       duration=100, loop=0, optimize=True)
        print("gif:", tid, flush=True)


if __name__ == "__main__":
    for t in ["ink", "glass", "signal", "halo"]:
        render_theme(t)
    montage()
    gif_now()
