#!/usr/bin/env python3
"""
构建春雷收音机「全球电台」离线地理库：
  GeoNames countryInfo.txt  → 国家（ISO / 英文名 / 首都 / 大洲）
  GeoNames cities15000.zip  → 主要城市（首都 + 人口大城，用于附近匹配）
  RoamDial 本地化国家表      → 国家中文名

输出：app/src/main/assets/world_geo.json
用法：python tools/build_world_geo.py [--refresh]
缓存：tools/.world_cache/（首次运行自动下载，已 .gitignore）
"""
import io
import json
import os
import sys
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
CACHE = ROOT / "tools" / ".world_cache"
OUT = ROOT / "app" / "src" / "main" / "assets" / "world_geo.json"

URL_COUNTRY = "https://download.geonames.org/export/dump/countryInfo.txt"
URL_CITIES = "https://download.geonames.org/export/dump/cities15000.zip"
URL_RD_GLOBE = "https://roamdial.com/api/globe?part=core&r=cn"

TOP_CITIES = 3200
PER_COUNTRY_TOP = 2


def ensure(name: str, url: str, refresh: bool):
    CACHE.mkdir(parents=True, exist_ok=True)
    p = CACHE / name
    if refresh or not p.exists() or p.stat().st_size == 0:
        print(f"下载 {url} → {p.relative_to(ROOT)}")
        req = urllib.request.Request(url, headers={"User-Agent": "ChunleiRadio-worldgeo/1.0"})
        data = urllib.request.urlopen(req, timeout=180).read()
        p.write_bytes(data)
    return p


def load_country_info(path: Path):
    rows = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        f = line.split("\t")
        if len(f) < 17:
            continue
        code = f[0].strip()
        if not code or len(code) != 2:
            continue
        rows[code] = {
            "c": code,
            "name": f[4].strip(),
            "capital": f[5].strip(),
            "continent": f[8].strip(),
        }
    return rows


def load_cities(path: Path):
    cities = []
    with zipfile.ZipFile(path) as z:
        name = next(n for n in z.namelist() if n.endswith("cities15000.txt"))
        with z.open(name) as fh:
            for raw in io.TextIOWrapper(fh, encoding="utf-8"):
                f = raw.rstrip("\n").split("\t")
                if len(f) < 19:
                    continue
                try:
                    lat = float(f[4]); lon = float(f[5]); pop = int(f[14] or 0)
                except ValueError:
                    continue
                cities.append({
                    "name": f[1].strip(),
                    "cc": f[8].strip(),
                    "lat": lat, "lon": lon, "pop": pop,
                    "fcode": f[7].strip(),
                    "tz": f[17].strip(),
                })
    return cities


def load_zh_names(path: Path):
    try:
        d = json.loads(path.read_text(encoding="utf-8"))
        return {c[0]: c[1] for c in d.get("countries", []) if len(c) >= 2}
    except Exception as e:
        print("RoamDial 国家中文名读取失败，将退回英文名:", e)
        return {}


def main():
    refresh = "--refresh" in sys.argv
    p_country = ensure("countryInfo.txt", URL_COUNTRY, refresh)
    p_cities = ensure("cities15000.zip", URL_CITIES, refresh)
    p_globe = ensure("roamdial_globe_cn.json", URL_RD_GLOBE, refresh)

    countries = load_country_info(p_country)
    cities = load_cities(p_cities)
    zh = load_zh_names(p_globe)
    print(f"GeoNames 国家 {len(countries)} 个，cities15000 {len(cities)} 条，中文名 {len(zh)} 个")

    # 首都（PPLC）坐标 + 每国人口前二城市
    capital_city = {}
    by_country = {}
    for c in cities:
        by_country.setdefault(c["cc"], []).append(c)
    for cc, arr in by_country.items():
        arr.sort(key=lambda x: -x["pop"])
        pplc = next((x for x in arr if x["fcode"] == "PPLC"), None)
        if pplc:
            capital_city[cc] = pplc
    top = sorted(cities, key=lambda x: -x["pop"])[:TOP_CITIES]
    picked = {id(c): c for c in top}
    for cc, arr in by_country.items():
        for c in arr[:PER_COUNTRY_TOP]:
            picked[id(c)] = c
        if cc in capital_city:
            picked[id(capital_city[cc])] = capital_city[cc]

    out_cities = []
    for c in sorted(picked.values(), key=lambda x: -x["pop"]):
        if c["cc"] not in countries:
            continue
        out_cities.append([c["name"], c["cc"], round(c["lat"], 4), round(c["lon"], 4), c["pop"]])

    out_countries = []
    for code, c in countries.items():
        cap = capital_city.get(code)
        out_countries.append({
            "c": code,
            "name": c["name"],
            "zh": zh.get(code) or c["name"],
            "capital": c["capital"] or (cap["name"] if cap else ""),
            "lat": round(cap["lat"], 4) if cap else None,
            "lon": round(cap["lon"], 4) if cap else None,
            "continent": c["continent"],
        })
    out_countries.sort(key=lambda x: (x["zh"], x["name"]))

    payload = {
        "source": "GeoNames countryInfo.txt + cities15000 (CC BY 4.0) · country names localized via RoamDial",
        "built": "2026-12-16",
        "countries": out_countries,
        "cities": out_cities,
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(payload, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    print(f"已写入 {OUT.relative_to(ROOT)}：国家 {len(out_countries)}，城市 {len(out_cities)}，{OUT.stat().st_size/1024:.0f} KB")


if __name__ == "__main__":
    main()
