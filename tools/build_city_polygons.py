#!/usr/bin/env python3
"""生成 assets/cn_city_polygons.json（地级市边界多边形，离线点入判定用）。

数据源：ECharts 4.9 china-cities.json（GCJ-02；UTF8 压缩坐标串）。
处理：
  1) 下载 ECharts china-cities.json（若已存在本地 file 可用 --src 指定）
  2) 解码 ECharts 的 UTF8 压缩坐标（delta + zigzag，缩放 1024）
  3) 只保留外环；Douglas-Peucker 简化 eps=0.003°（约 300m）；丢弃 bbox < 0.02° 的小岛
  4) 按 GB 行政区划码映射省份 → 对照 assets/cn_areas.json 的 city 字段（与电台 city 口径一致）
     - 直辖市（京津沪渝）city 置空串（整市一个面）
     - 莱芜按 2019 年区划调整并入济南
     - 跳过台湾/香港/澳门（不属 31 省地方台范围）
  5) 写出 JSON；meta 记录来源/URL/eps/许可提示

用法：python tools/build_city_polygons.py
"""
import json
import os
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC_URL = "https://unpkg.com/echarts@4.9.0/map/json/china-cities.json"
EPS_DEG = 0.003
MIN_RING_BBOX = 0.02
SCALE = 1024.0

CODE = {
    '11': 'beijing', '12': 'tianjin', '13': 'hebei', '14': 'shanxi', '15': 'neimenggu',
    '21': 'liaoning', '22': 'jilin', '23': 'heilongjiang', '31': 'shanghai', '32': 'jiangsu',
    '33': 'zhejiang', '34': 'anhui', '35': 'fujian', '36': 'jiangxi', '37': 'shandong',
    '41': 'henan', '42': 'hubei', '43': 'hunan', '44': 'guangdong', '45': 'guangxi',
    '46': 'hainan', '50': 'chongqing', '51': 'sichuan', '52': 'guizhou', '53': 'yunnan',
    '54': 'xizang', '61': 'shaanxi', '62': 'gansu', '63': 'qinghai', '64': 'ningxia',
    '65': 'xinjiang', '71': 'taiwan', '81': 'xianggang', '82': 'aomen',
}
MUNI = {'beijing', 'tianjin', 'shanghai', 'chongqing'}
SKIP_PROV = {'taiwan', 'xianggang', 'aomen'}


def decode_ring(s, off):
    px, py = off[0], off[1]
    pts = []
    for i in range(0, len(s) - 1, 2):
        x = ord(s[i]) - 64
        y = ord(s[i + 1]) - 64
        x = (x >> 1) ^ (-(x & 1))
        y = (y >> 1) ^ (-(y & 1))
        px += x
        py += y
        pts.append((px / SCALE, py / SCALE))
    return pts


def dp(points, eps):
    if len(points) < 3:
        return points
    keep = [False] * len(points)
    keep[0] = keep[-1] = True
    stack = [(0, len(points) - 1)]
    while stack:
        a, b = stack.pop()
        if b <= a + 1:
            continue
        ax, ay = points[a]
        bx, by = points[b]
        dx, dy = bx - ax, by - ay
        den = (dx * dx + dy * dy) ** 0.5
        best = -1.0
        idx = a
        for i in range(a + 1, b):
            px, py = points[i]
            if den == 0:
                d = ((px - ax) ** 2 + (py - ay) ** 2) ** 0.5
            else:
                d = abs(dy * px - dx * py + bx * ay - by * ax) / den
            if d > best:
                best, idx = d, i
        if best > eps:
            keep[idx] = True
            stack.append((a, idx))
            stack.append((idx, b))
    return [p for p, k in zip(points, keep) if k]


def rings_of(f):
    g = f['geometry']
    coords = g['coordinates']
    offs = g.get('encodeOffsets')
    out = []
    if g['type'] == 'Polygon':
        for i, s in enumerate(coords):
            out.append(decode_ring(s, offs[i]))
    elif g['type'] == 'MultiPolygon':
        for pi, poly in enumerate(coords):
            poffs = offs[pi]
            for ri, s in enumerate(poly):
                out.append(decode_ring(s, poffs[ri]))
    return out


def main():
    areas = json.load(open(os.path.join(ROOT, 'app/src/main/assets/cn_areas.json'), encoding='utf-8'))['areas']
    area_city = {}
    for row in areas:
        if len(row) > 2 and row[1]:
            area_city.setdefault(row[2], set()).add(row[1])
    feat_path = os.path.join(ROOT, 'tools/.city_centers_src.json')
    if os.path.exists(feat_path):
        raw = open(feat_path, 'rb').read()
    else:
        raw = urllib.request.urlopen(urllib.request.Request(SRC_URL, headers={'User-Agent': 'ChunleiRadio-build/1.0'}), timeout=90).read()
        open(feat_path, 'wb').write(raw)
    feats = json.loads(raw.decode('utf-8'))['features']

    cities = []
    skipped = []
    for f in feats:
        fid = str(f.get('id', ''))
        prov = CODE.get(fid[:2], '')
        name = f['properties'].get('name', '').strip()
        if not prov or prov in SKIP_PROV:
            skipped.append(name)
            continue
        city = ''
        if prov not in MUNI:
            cs = area_city.get(prov, set())
            hit = name if name in cs else next((c for c in cs if c.startswith(name) or name.startswith(c)), None)
            if hit is None and name == '莱芜' and prov == 'shandong':
                hit = '济南'
            if hit is None:
                skipped.append((name, prov, fid))
                continue
            city = hit
        rings_flat = []
        for ring in rings_of(f):
            if len(ring) >= 3 and ring[0] != ring[-1]:
                ring.append(ring[0])
            simp = dp(ring, EPS_DEG)
            if len(simp) < 4:
                continue
            xs = [q[0] for q in simp]
            ys = [q[1] for q in simp]
            if (max(xs) - min(xs)) < MIN_RING_BBOX and (max(ys) - min(ys)) < MIN_RING_BBOX:
                continue
            flat = []
            for x, y in simp:
                flat.append(round(x, 4))
                flat.append(round(y, 4))
            rings_flat.append(flat)
        if rings_flat:
            cities.append([city, prov, rings_flat])

    out = {
        'meta': {
            'source': 'ECharts 4.9 china-cities.json (GCJ-02); outer rings Douglas-Peucker simplified',
            'url': SRC_URL,
            'simplify_eps_deg': EPS_DEG,
            'city_mapping': 'cn_areas.json city names; 莱芜→济南; municipalities city=""; TW/HK/MO skipped',
            'license': 'boundaries from public ECharts map data (confirm upstream license before commercial redistribution)',
        },
        'cities': cities,
    }
    dst = os.path.join(ROOT, 'app/src/main/assets/cn_city_polygons.json')
    text = json.dumps(out, ensure_ascii=False, separators=(',', ':'))
    open(dst, 'w', encoding='utf-8').write(text)
    verts = sum(len(r) // 2 for _, _, rings in cities for r in rings)
    print('kept', len(cities), 'skipped', skipped[:8], 'vertices', verts, 'bytes', len(text.encode('utf-8')))


if __name__ == '__main__':
    main()
