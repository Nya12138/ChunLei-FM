#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成四套主题的应用图标（纯标准库，SDF 抗锯齿 + 手写 PNG）。
  主题：ink 墨夜 / glass 柔光玻璃 / signal 潮纸签名 / halo 光环调频
  输出：mipmap-{mdpi..xxxhdpi}/ic_<theme>.png、ic_<theme>_round.png、ic_<theme>_foreground.png
        mipmap-anydpi-v26/ic_<theme>.xml、ic_<theme>_round.xml（自适应）
        drawable/ic_bg_<theme>.xml（自适应背景）
"""
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
THEMES = ["ink", "glass", "signal", "halo"]


def clamp(x, a=0.0, b=1.0):
    return a if x < a else b if x > b else x


def C(r, g, b, a=1.0):
    return (float(r), float(g), float(b), float(a))


def mix(c1, c2, t):
    a1 = c1[3] if len(c1) > 3 else 1.0
    a2 = c2[3] if len(c2) > 3 else 1.0
    return (c1[0] + (c2[0] - c1[0]) * t, c1[1] + (c2[1] - c1[1]) * t, c1[2] + (c2[2] - c1[2]) * t, a1 + (a2 - a1) * t)


def over(dst, src, coverage):
    if coverage <= 0:
        return dst
    sa = src[3] * coverage
    if sa <= 0:
        return dst
    da = dst[3]
    oa = sa + da * (1 - sa)
    if oa <= 0:
        return (0.0, 0.0, 0.0, 0.0)
    return (
        (src[0] * sa + dst[0] * da * (1 - sa)) / oa,
        (src[1] * sa + dst[1] * da * (1 - sa)) / oa,
        (src[2] * sa + dst[2] * da * (1 - sa)) / oa,
        oa,
    )


def cov(sd, eps):
    return clamp(0.5 - sd / eps)


def sd_rrect(u, v, cx, cy, hw, hh, r):
    dx = abs(u - cx) - hw + r
    dy = abs(v - cy) - hh + r
    ax = max(dx, 0.0)
    ay = max(dy, 0.0)
    return math.hypot(ax, ay) + min(max(dx, dy), 0.0) - r


def sd_poly(u, v, pts):
    n = len(pts)
    inside = True
    sign = None
    dmin = 1e9
    for i in range(n):
        x1, y1 = pts[i]
        x2, y2 = pts[(i + 1) % n]
        ex, ey = x2 - x1, y2 - y1
        wx, wy = u - x1, v - y1
        cr = ex * wy - ey * wx
        t = clamp((wx * ex + wy * ey) / (ex * ex + ey * ey))
        px, py = x1 + ex * t, y1 + ey * t
        dmin = min(dmin, math.hypot(u - px, v - py))
        if sign is None:
            sign = 1 if cr >= 0 else -1
        elif (cr >= 0) != (sign > 0):
            inside = False
    return -dmin if inside else dmin


# ============================================================ 各主题绘制

INK_BARS = [(0.30, -0.232), (0.52, -0.174), (0.74, -0.116), (0.44, -0.058), (0.86, 0.0),
            (0.58, 0.058), (0.34, 0.116), (0.66, 0.174), (0.26, 0.232)]


def px_ink(u, v, eps, fg_only):
    if fg_only:
        col = (0.0, 0.0, 0.0, 0.0)
    else:
        gx, gy = 0.84, -0.06
        d = math.hypot(u - gx, v - gy)
        t = clamp(1 - d / 1.0)
        t = t * t * 0.26
        col = C(11 + (255 - 11) * t, 14 + (92 - 14) * t, 19 + (60 - 19) * t, 1.0)
    bw = 0.036
    for hf, dx in INK_BARS:
        h = hf * 0.44
        sd = sd_rrect(u, v, 0.5 + dx, 0.5, bw / 2, h / 2, bw / 2)
        cv = cov(sd, eps)
        if cv > 0:
            tt = clamp((v - (0.5 - h / 2)) / h)
            bc = mix(C(255, 150, 110), C(255, 78, 49), tt)
            col = over(col, bc, cv)
    return col


def px_glass(u, v, eps, fg_only):
    if fg_only:
        col = (0.0, 0.0, 0.0, 0.0)
    else:
        t = clamp((u + v) / 2.0)
        s = [C(244, 233, 255), C(255, 233, 221), C(228, 241, 255), C(232, 251, 241)]
        if t < 1 / 3.0:
            col = mix(s[0], s[1], t * 3)
        elif t < 2 / 3.0:
            col = mix(s[1], s[2], (t - 1 / 3.0) * 3)
        else:
            col = mix(s[2], s[3], (t - 2 / 3.0) * 3)
        col = (col[0], col[1], col[2], 1.0)
        d = math.hypot(u - 0.12, v - 0.86)
        col = over(col, C(255, 180, 208, 0.55), clamp(1 - d / 0.55) ** 2 * 0.6)

    hw = 0.27 if not fg_only else 0.235
    sd = sd_rrect(u, v, 0.5, 0.5, hw, hw, hw * 0.38)
    sd_sh = sd_rrect(u, v, 0.5, 0.5 + 0.035, hw, hw, hw * 0.38)
    col = over(col, C(120, 100, 190, 0.28), clamp(1 - max(sd_sh, 0) / 0.10) * 0.55)
    col = over(col, C(255, 255, 255, 0.93), cov(sd, eps))
    ring = clamp(cov(sd, eps) - cov(sd + 0.012, eps), 0, 1)
    col = over(col, C(255, 255, 255, 1.0), ring * 0.9)

    cr = 0.175 if not fg_only else 0.155
    dc = math.hypot(u - 0.5, v - 0.5) - cr
    if dc < 0.04:
        g = clamp(((u - 0.5) + (v - 0.5) + cr * 1.4) / (cr * 2.8))
        if g < 0.5:
            gc = mix(C(142, 123, 255), C(200, 107, 255), g / 0.5)
        else:
            gc = mix(C(200, 107, 255), C(255, 107, 154), (g - 0.5) / 0.5)
        col = over(col, (gc[0], gc[1], gc[2], 1.0), cov(dc, eps))
    s = 0.072 if not fg_only else 0.064
    tri = [(0.5 - 0.42 * s, 0.5 - s), (0.5 - 0.42 * s, 0.5 + s), (0.5 + 0.88 * s, 0.5)]
    col = over(col, C(255, 255, 255, 1.0), cov(sd_poly(u, v, tri), eps))
    return col


def px_signal(u, v, eps, fg_only):
    col = C(243, 239, 228, 1.0) if not fg_only else (0.0, 0.0, 0.0, 0.0)
    hw = 0.262
    sd_sh = sd_rrect(u, v, 0.5 + 0.036, 0.5 + 0.036, hw, hw, 0.068)
    col = over(col, C(18, 18, 18, 1.0), cov(sd_sh, eps))
    sd_t = sd_rrect(u, v, 0.5, 0.5, hw, hw, 0.068)
    col = over(col, C(255, 255, 255, 1.0), cov(sd_t, eps))
    ring = clamp(cov(sd_t, eps) - cov(sd_t + 0.026, eps), 0, 1)
    col = over(col, C(18, 18, 18, 1.0), ring)
    inner = clamp(0.5 - (sd_t + 0.026) / eps)

    sd_c = math.hypot(u - 0.412, v - 0.525) - 0.098
    col = over(col, C(18, 18, 18, 1.0), cov(sd_c, eps) * inner)
    col = over(col, C(255, 91, 55, 1.0), cov(sd_c + 0.024, eps) * inner)
    tri = [(0.398, 0.478), (0.398, 0.572), (0.462, 0.525)]
    col = over(col, C(255, 255, 255, 1.0), cov(sd_poly(u, v, tri), eps) * inner)

    sd_b = sd_rrect(u, v, 0.618, 0.372, 0.058, 0.058, 0.012)
    col = over(col, C(18, 18, 18, 1.0), cov(sd_b, eps) * inner)
    col = over(col, C(47, 75, 255, 1.0), cov(sd_b + 0.02, eps) * inner)

    sd_l = sd_rrect(u, v, 0.598, 0.498, 0.062, 0.022, 0.02)
    col = over(col, C(18, 18, 18, 1.0), cov(sd_l, eps) * inner)
    col = over(col, C(216, 242, 75, 1.0), cov(sd_l + 0.018, eps) * inner)

    for bx, by, bw, bh in [(0.548, 0.648, 0.026, 0.085), (0.602, 0.666, 0.026, 0.050), (0.656, 0.635, 0.026, 0.112)]:
        sd_bar = sd_rrect(u, v, bx, by, bw / 2, bh / 2, 0.012)
        col = over(col, C(18, 18, 18, 1.0), cov(sd_bar, eps) * inner)
    return col


def px_halo(u, v, eps, fg_only):
    if fg_only:
        col = (0.0, 0.0, 0.0, 0.0)
    else:
        d = math.hypot(u - 0.5, v - 0.42)
        t = clamp(1 - d / 0.82)
        t = t * t * 0.36
        col = C(5 + (60 - 5) * t, 6 + (110 - 6) * t, 10 + (255 - 10) * t, 1.0)

    cx, cy = 0.5, 0.5
    rx, ry = u - cx, v - cy
    r = math.hypot(rx, ry)
    ang = math.degrees(math.atan2(rx, -ry)) % 360.0
    pos = (ang - 200.0) % 360.0
    frac = pos / 270.0
    if frac <= 1.0:
        if frac < 1 / 3.0:
            rc = mix(C(39, 225, 193), C(76, 141, 255), frac * 3)
        elif frac < 2 / 3.0:
            rc = mix(C(76, 141, 255), C(179, 107, 255), (frac - 1 / 3.0) * 3)
        else:
            rc = mix(C(179, 107, 255), C(255, 95, 162), (frac - 2 / 3.0) * 3)
        lit = True
    else:
        rc = C(36, 44, 62)
        lit = False

    r_mid = 0.236
    thick = 0.052
    sd_ring = abs(r - r_mid) - thick / 2.0
    if lit and sd_ring < 0.10:
        glow = clamp(1 - max(sd_ring, 0) / 0.10)
        col = over(col, (rc[0], rc[1], rc[2], 0.30), glow * 0.75)
    col = over(col, rc, cov(sd_ring, eps))

    bars5 = [(-0.074, 0.056), (-0.037, 0.096), (0.0, 0.072), (0.037, 0.116), (0.074, 0.060)]
    for i, (dx, hh) in enumerate(bars5):
        sd_b = sd_rrect(u, v, cx + dx, cy, 0.0125, hh / 2.0, 0.0125)
        bc = mix(C(39, 225, 193), C(179, 107, 255), i / 4.0)
        col = over(col, bc, cov(sd_b, eps))

    ma = math.radians(58.0)
    mx, my = cx + math.sin(ma) * r_mid, cy - math.cos(ma) * r_mid
    d_m = math.hypot(u - mx, v - my) - 0.027
    if d_m < 0.09:
        col = over(col, C(255, 255, 255, 0.22), clamp(1 - (d_m + 0.027) / 0.10) * 0.55)
    col = over(col, C(255, 255, 255, 1.0), cov(d_m, eps))
    return col


PAINTERS = {"ink": px_ink, "glass": px_glass, "signal": px_signal, "halo": px_halo}


# ============================================================ 渲染与 PNG

def write_png(path, w, h, rows):
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        raw += rows[y]

    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) \
        + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b"")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    open(path, "wb").write(png)


def render(theme, size, kind):
    fn = PAINTERS[theme]
    eps = 1.0 / size
    fg_only = kind == "foreground"
    round_mask = kind == "round"
    rows = []
    for y in range(size):
        v = (y + 0.5) / size
        row = bytearray()
        for x in range(size):
            u = (x + 0.5) / size
            col = fn(u, v, eps, fg_only)
            if round_mask:
                m = cov(math.hypot(u - 0.5, v - 0.5) - 0.5, eps)
                col = (col[0], col[1], col[2], col[3] * m)
            a = clamp(col[3])
            row += bytes((
                int(clamp(col[0], 0, 255) + 0.5), int(clamp(col[1], 0, 255) + 0.5),
                int(clamp(col[2], 0, 255) + 0.5), int(a * 255 + 0.5),
            ))
        rows.append(row)
    return rows


DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
FG_DENSITIES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}

ADAPTIVE = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_bg_%s" />
    <foreground android:drawable="@mipmap/ic_%s_foreground" />
</adaptive-icon>
'''

BG_SHAPES = {
    "ink": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#0B0E13" />
</shape>
''',
    "glass": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="315" android:startColor="#F4E9FF" android:centerColor="#FFE9DD" android:endColor="#E4F1FF" android:type="linear" />
</shape>
''',
    "signal": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#F3EFE4" />
</shape>
''',
    "halo": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#05060A" />
</shape>
''',
}


def main():
    for theme in THEMES:
        open(os.path.join(RES, "drawable", "ic_bg_%s.xml" % theme), "w", encoding="utf-8").write(BG_SHAPES[theme])
        for d, sz in FG_DENSITIES.items():
            write_png(os.path.join(RES, "mipmap-" + d, "ic_%s_foreground.png" % theme), sz, sz, render(theme, sz, "foreground"))
        for d, sz in DENSITIES.items():
            write_png(os.path.join(RES, "mipmap-" + d, "ic_%s.png" % theme), sz, sz, render(theme, sz, "normal"))
            write_png(os.path.join(RES, "mipmap-" + d, "ic_%s_round.png" % theme), sz, sz, render(theme, sz, "round"))
        xml = ADAPTIVE % (theme, theme)
        base = os.path.join(RES, "mipmap-anydpi-v26")
        os.makedirs(base, exist_ok=True)
        open(os.path.join(base, "ic_%s.xml" % theme), "w", encoding="utf-8").write(xml)
        open(os.path.join(base, "ic_%s_round.xml" % theme), "w", encoding="utf-8").write(xml)
        print("theme icons done:", theme, flush=True)


if __name__ == "__main__":
    main()
