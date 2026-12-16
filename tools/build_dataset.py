#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
构建内置电台数据集 (assets/js/data.js)

数据来源（均为开源社区公开整理的国内电台清单，详见 tools/raw/ 与 README）：
  - LX04-Radio  res/raw/stations.json   （真机实测，含省/市分组与台站描述）
  - reysc/M3U8  museradio.m3u           （大陆电台 589 条，含大量城市台）
  - 各地开源 radio.m3u / radio.m3u8 集合  （总台、省级台）
  - jiexiang-radio presets/china-radio.m3u

流程：
  1. 解析各来源条目 → 统一名称（清理 CNR 前缀、提取 FM/AM 频率）
  2. 依据「城市名 → 省」「省名别名」推断所属省、市；推断分类
  3. 同名合并：保留主线路 + 备用线路（多源互备）
  4. (可选) --probe 逐条探测可用性，把可用线路排到前面
  5. 输出 assets/js/data.js （window.RADIO_DB = {...}）

用法：
  python tools/build_dataset.py            # 仅合并，不探测
  python tools/build_dataset.py --probe     # 合并 + 探测（需要联网）
"""
import hashlib
import json
import os
import re
import sys
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RAW = os.path.join(HERE, "raw")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "stations.json")
CACHE = os.path.join(HERE, ".probe_cache.json")

# ---------------------------------------------------------------------------
# 省级行政区（id, 简称, bbox=[minLon,minLat,maxLon,maxLat]）
# bbox 为经纬度粗略外包矩形，用于离线定位匹配（面积小的优先匹配）
# ---------------------------------------------------------------------------
PROVINCES = [
    ("cn", "央广", None),
    ("beijing", "北京", [115.42, 39.44, 117.50, 41.06]),
    ("tianjin", "天津", [116.72, 38.55, 118.07, 40.25]),
    ("hebei", "河北", [113.45, 36.05, 119.85, 42.62]),
    ("shanxi", "山西", [110.23, 34.58, 114.57, 40.74]),
    ("neimenggu", "内蒙古", [97.17, 37.40, 126.07, 53.33]),
    ("liaoning", "辽宁", [118.85, 38.72, 125.77, 43.49]),
    ("jilin", "吉林", [121.63, 40.87, 131.32, 46.30]),
    ("heilongjiang", "黑龙江", [121.18, 43.42, 135.09, 53.56]),
    ("shanghai", "上海", [120.85, 30.67, 122.12, 31.88]),
    ("jiangsu", "江苏", [116.36, 30.77, 121.96, 35.13]),
    ("zhejiang", "浙江", [118.02, 27.06, 123.15, 31.18]),
    ("anhui", "安徽", [114.87, 29.40, 119.65, 34.66]),
    ("fujian", "福建", [115.84, 23.53, 120.72, 28.32]),
    ("jiangxi", "江西", [113.57, 24.49, 118.48, 30.08]),
    ("shandong", "山东", [114.80, 34.38, 122.72, 38.40]),
    ("henan", "河南", [110.36, 31.38, 116.65, 36.37]),
    ("hubei", "湖北", [108.36, 29.03, 116.13, 33.28]),
    ("hunan", "湖南", [108.79, 24.63, 114.26, 30.13]),
    ("guangdong", "广东", [109.65, 20.22, 117.32, 25.52]),
    ("guangxi", "广西", [104.45, 20.90, 112.05, 26.39]),
    ("hainan", "海南", [108.60, 18.15, 111.05, 20.17]),
    ("chongqing", "重庆", [105.29, 28.16, 110.19, 32.20]),
    ("sichuan", "四川", [97.35, 26.05, 108.55, 34.32]),
    ("guizhou", "贵州", [103.60, 24.62, 109.58, 29.22]),
    ("yunnan", "云南", [97.53, 21.14, 106.20, 29.25]),
    ("xizang", "西藏", [78.39, 26.85, 99.12, 36.48]),
    ("shaanxi", "陕西", [105.49, 31.71, 111.25, 39.59]),
    ("gansu", "甘肃", [92.34, 32.60, 108.71, 42.79]),
    ("qinghai", "青海", [89.40, 31.60, 103.07, 39.20]),
    ("ningxia", "宁夏", [104.28, 35.20, 107.66, 39.38]),
    ("xinjiang", "新疆", [73.50, 34.33, 96.38, 49.17]),
]
PROV_NAME = {pid: name for pid, name, _ in PROVINCES}
PROV_IDS = {name: pid for pid, name, _ in PROVINCES}

# 省名/简称别名（按名称前缀匹配）
PROV_ALIASES = {
    "北京": "beijing", "天津": "tianjin", "河北": "hebei", "山西": "shanxi",
    "内蒙古": "neimenggu", "内蒙": "neimenggu", "辽宁": "liaoning", "吉林": "jilin",
    "黑龙江": "heilongjiang", "龙广": "heilongjiang", "龙江": "heilongjiang",
    "上海": "shanghai", "东广": "shanghai", "长三角": "shanghai",
    "江苏": "jiangsu", "浙江": "zhejiang", "安徽": "anhui", "福建": "fujian",
    "江西": "jiangxi", "山东": "shandong", "河南": "henan", "湖北": "hubei",
    "楚天": "hubei", "湖南": "hunan", "广东": "guangdong", "南方": "guangdong",
    "广西": "guangxi", "海南": "hainan", "重庆": "chongqing", "四川": "sichuan",
    "贵州": "guizhou", "云南": "yunnan", "西藏": "xizang", "陕西": "shaanxi",
    "甘肃": "gansu", "青海": "qinghai", "宁夏": "ningxia", "新疆": "xinjiang",
    "兵团": "xinjiang",
}

# 城市 → 省（地级市 + 数据中出现过的县级市/区）
CITY_PROV_RAW = {
    "beijing": "北京 延庆 怀柔 顺义 房山 通州 昌平 大兴 门头沟",
    "tianjin": "天津 滨海 塘沽 武清 宝坻 蓟州 静海 宁河",
    "hebei": "石家庄 唐山 秦皇岛 邯郸 邢台 保定 张家口 承德 沧州 廊坊 衡水 三河 丰宁 任丘 兴隆 平泉 昌黎 滦平 肃宁 涿州 定州 辛集 迁安 武安 遵化",
    "shanxi": "太原 大同 阳泉 长治 晋城 朔州 晋中 运城 忻州 临汾 吕梁 太谷 孝义 介休 永济 原平 侯马 霍州",
    "neimenggu": "呼和浩特 包头 乌海 赤峰 通辽 鄂尔多斯 呼伦贝尔 巴彦淖尔 乌兰察布 兴安 锡林郭勒 阿拉善 满洲里 二连浩特 牙克石 扎兰屯 乌兰浩特",
    "liaoning": "沈阳 大连 鞍山 抚顺 本溪 丹东 锦州 营口 阜新 辽阳 盘锦 铁岭 朝阳 葫芦岛 凌源 瓦房店 海城 庄河",
    "jilin": "长春 吉林 四平 辽源 通化 白山 松原 白城 延边 延吉 东丰 乾安 双辽 敦化 柳河 梨树 永吉 珲春 集安 靖宇 洮南 大安 临江 龙井 图们 和龙 梅河口 公主岭",
    "heilongjiang": "哈尔滨 齐齐哈尔 鸡西 鹤岗 双鸭山 大庆 伊春 佳木斯 七台河 牡丹江 黑河 绥化 大兴安岭 冰城 阿城 尚志 五常 肇东 安达 海林 绥芬河",
    "shanghai": "上海 浦东 闵行 嘉定 松江 青浦 奉贤 崇明 金山 宝山 南汇",
    "jiangsu": "南京 无锡 徐州 常州 苏州 南通 连云港 淮安 盐城 扬州 镇江 泰州 宿迁 金陵 灌南 昆山 江阴 张家港 常熟 太仓 宜兴 溧阳 启东 海门 如皋 靖江 兴化 东台 新沂 邳州 丹阳 扬中 句容 高邮 宝应 仪征",
    "zhejiang": "杭州 宁波 温州 嘉兴 湖州 绍兴 金华 衢州 舟山 台州 丽水 萧山 诸暨 嵊泗 普陀 苍南 文成 洞头 开化 龙泉 武义 遂昌 义乌 东阳 永康 余姚 慈溪 瑞安 乐清 海宁 桐乡 平湖 嘉善 德清 长兴 安吉 嵊州 新昌 兰溪 江山 玉环 临海 温岭 青田 缙云",
    "anhui": "合肥 芜湖 蚌埠 淮南 马鞍山 淮北 铜陵 安庆 黄山 滁州 阜阳 宿州 六安 亳州 池州 宣城 广德 巢湖 桐城 天长 明光 界首 宁国 无为",
    "fujian": "福州 厦门 莆田 三明 泉州 漳州 南平 龙岩 宁德 晋江 石狮 南安 惠安 福清 长乐 永安 武夷山 邵武 建瓯 漳平 福安 福鼎 霞浦 龙海",
    "jiangxi": "南昌 景德镇 萍乡 九江 新余 鹰潭 赣州 吉安 宜春 抚州 上饶 德兴 瑞金 井冈山 丰城 樟树 高安 婺源 庐山",
    "shandong": "济南 青岛 淄博 枣庄 东营 烟台 潍坊 济宁 泰安 威海 日照 临沂 德州 聊城 滨州 菏泽 定陶 西海岸 胶州 即墨 平度 龙口 蓬莱 招远 荣成 乳山 曲阜 邹城 新泰 肥城 寿光 青州 诸城 章丘 莱芜 滕州 乐陵 禹城 临清",
    "henan": "郑州 开封 洛阳 平顶山 安阳 鹤壁 新乡 焦作 濮阳 许昌 漯河 三门峡 南阳 商丘 信阳 周口 驻马店 济源 巩义 荥阳 新密 新郑 登封 偃师 孟州 沁阳 辉县 卫辉 长葛 禹州 汝州 舞钢 林州 邓州 永城 项城",
    "hubei": "武汉 黄石 十堰 宜昌 襄阳 鄂州 荆门 孝感 荆州 黄冈 咸宁 随州 恩施 仙桃 天门 潜江 大冶 丹江口 宜都 当阳 枣阳 老河口 钟祥 应城 安陆 汉川 石首 洪湖 松滋 麻城 武穴 赤壁 广水 利川",
    "hunan": "长沙 株洲 湘潭 衡阳 邵阳 岳阳 常德 张家界 益阳 郴州 永州 怀化 娄底 湘西 衡阳县 龙山 浏阳 醴陵 湘乡 韶山 耒阳 常宁 武冈 汨罗 临湘 津市 沅江 资兴 祁阳 洪江 冷水江 涟源 吉首 宁乡",
    "guangdong": "广州 韶关 深圳 珠海 汕头 佛山 江门 湛江 茂名 肇庆 惠州 梅州 汕尾 河源 阳江 清远 东莞 中山 潮州 揭阳 云浮 廉江 新会 鹤山 羊城 珠江 顺德 南海 三水 高明 增城 从化 花都 番禺 台山 开平 恩平 高要 四会 惠阳 博罗 惠东 陆丰 海丰 阳春 英德 连州 普宁 饶平 潮阳 澄海 吴川 雷州 信宜 高州 化州 兴宁 陆河 龙川 紫金 和平 连平 东源",
    "guangxi": "南宁 柳州 桂林 梧州 北海 防城港 钦州 贵港 玉林 百色 贺州 河池 来宾 崇左 南宁 横州 凭祥 岑溪 东兴 桂平 北流 靖西 平果 宜州 合山 荔浦",
    "hainan": "海口 三亚 三沙 儋州 五指山 琼海 文昌 万宁 东方 定安 屯昌 澄迈 临高 白沙 昌江 乐东 陵水 保亭 琼中",
    "chongqing": "重庆 万州 奉节 开州 合川 南川 万盛 涪陵 黔江 永川 江津 璧山 铜梁 潼南 荣昌 大足 綦江 长寿 垫江 忠县 云阳 巫山 巫溪 城口 丰都 武隆 石柱 秀山 酉阳 彭水 梁平",
    "sichuan": "成都 自贡 攀枝花 泸州 德阳 绵阳 广元 遂宁 内江 乐山 南充 眉山 宜宾 广安 达州 雅安 巴中 资阳 阿坝 甘孜 凉山 大竹 渠县 黑水 都江堰 彭州 邛崃 崇州 简阳 广汉 什邡 绵竹 江油 峨眉山 阆中 华蓥 万源 西昌 康定 马尔康 隆昌 射洪",
    "guizhou": "贵阳 六盘水 遵义 安顺 毕节 铜仁 黔西南 黔东南 黔南 兴义 凯里 都匀 清镇 赤水 仁怀 福泉 盘州 兴仁",
    "yunnan": "昆明 曲靖 玉溪 保山 昭通 丽江 普洱 临沧 楚雄 红河 文山 西双版纳 大理 德宏 怒江 迪庆 香格里拉 安宁 宣威 腾冲 蒙自 个税 景洪 瑞丽 泸水 开远 弥勒 水富",
    "xizang": "拉萨 日喀则 昌都 林芝 山南 那曲 阿里 日喀则",
    "shaanxi": "西安 铜川 宝鸡 咸阳 渭南 延安 汉中 榆林 安康 商洛 彬州 兴平 韩城 华阴 神木 子长 旬阳",
    "gansu": "兰州 嘉峪关 金昌 白银 天水 武威 张掖 平凉 酒泉 庆阳 定西 陇南 临夏 甘南 玉门 敦煌 临夏市 合作",
    "qinghai": "西宁 海东 海北 黄南 海南 果洛 玉树 海西 格尔木 德令哈",
    "ningxia": "银川 石嘴山 吴忠 固原 中卫 灵武 青铜峡",
    "xinjiang": "乌鲁木齐 克拉玛依 吐鲁番 哈密 昌吉 博尔塔拉 巴音郭楞 阿克苏 克孜勒苏 喀什 和田 伊犁 塔城 阿勒泰 石河子 阿拉尔 图木舒克 五家渠 北屯 铁门关 双河 可克达拉 库尔勒 伊宁 奎屯 乌苏 阜康 博乐 库车 疏勒 莎车 墨玉",
}

CITY_PROV = {}
for _pid, _names in CITY_PROV_RAW.items():
    for _c in _names.split():
        # 同名城市只登记一次（如 海南 州 与 海南 省：以省名优先，跳过冲突）
        if _c in CITY_PROV and _c != _pid:
            continue
        CITY_PROV[_c] = _pid
# 显式修正歧义项
CITY_PROV["海南"] = "qinghai"  # 青海海南藏族自治州；海南省本身由省级前缀处理

# 城市中心坐标（用于离线定位时在省内找最近城市）——只列有电台数据的城市
CITY_COORDS = {
    "北京": (116.41, 39.90), "天津": (117.20, 39.13), "上海": (121.47, 31.23), "重庆": (106.55, 29.56),
    "石家庄": (114.51, 38.04), "唐山": (118.18, 39.63), "秦皇岛": (119.60, 39.94), "邯郸": (114.54, 36.63),
    "邢台": (114.50, 37.07), "保定": (115.46, 38.87), "张家口": (114.88, 40.82), "承德": (117.96, 40.95),
    "沧州": (116.84, 38.30), "廊坊": (116.68, 39.54), "衡水": (115.67, 37.74),
    "太原": (112.55, 37.87), "大同": (113.30, 40.08), "阳泉": (113.58, 37.86), "长治": (113.12, 36.20),
    "晋城": (112.85, 35.49), "朔州": (112.43, 39.33), "晋中": (112.75, 37.69), "运城": (111.00, 35.03),
    "忻州": (112.73, 38.42), "临汾": (111.52, 36.09), "吕梁": (111.14, 37.52),
    "呼和浩特": (111.75, 40.84), "包头": (109.84, 40.66), "乌海": (106.79, 39.65), "赤峰": (118.89, 42.26),
    "通辽": (122.24, 43.65), "鄂尔多斯": (109.78, 39.61), "呼伦贝尔": (119.77, 49.21), "巴彦淖尔": (107.39, 40.74),
    "乌兰察布": (113.13, 40.99), "锡林郭勒": (116.09, 43.93), "阿拉善": (105.73, 38.85), "兴安": (122.07, 46.08),
    "沈阳": (123.43, 41.80), "大连": (121.61, 38.91), "鞍山": (122.99, 41.11), "抚顺": (123.96, 41.88),
    "本溪": (123.77, 41.29), "丹东": (124.35, 40.00), "锦州": (121.13, 41.10), "营口": (122.24, 40.67),
    "阜新": (121.67, 42.02), "辽阳": (123.24, 41.27), "盘锦": (122.07, 41.12), "铁岭": (123.84, 42.29),
    "朝阳": (120.45, 41.57), "葫芦岛": (120.84, 40.71),
    "长春": (125.32, 43.82), "吉林": (126.55, 43.84), "四平": (124.35, 43.17), "辽源": (125.14, 42.89),
    "通化": (125.94, 41.73), "白山": (126.42, 41.94), "松原": (124.83, 45.14), "白城": (122.84, 45.62),
    "延边": (129.51, 42.89), "延吉": (129.51, 42.91),
    "哈尔滨": (126.53, 45.80), "齐齐哈尔": (123.96, 47.35), "鸡西": (130.97, 45.30), "鹤岗": (130.30, 47.35),
    "双鸭山": (131.16, 46.65), "大庆": (125.10, 46.59), "伊春": (128.90, 47.73), "佳木斯": (130.36, 46.81),
    "牡丹江": (129.63, 44.55), "黑河": (127.53, 50.25), "绥化": (126.99, 46.64), "大兴安岭": (124.12, 52.33),
    "南京": (118.80, 32.06), "无锡": (120.30, 31.57), "徐州": (117.28, 34.26), "常州": (119.97, 31.81),
    "苏州": (120.62, 31.30), "南通": (120.86, 32.01), "连云港": (119.18, 34.60), "淮安": (119.02, 33.61),
    "盐城": (120.16, 33.35), "扬州": (119.42, 32.39), "镇江": (119.45, 32.20), "泰州": (119.92, 32.46),
    "宿迁": (118.28, 33.96), "灌南": (119.32, 34.09),
    "杭州": (120.16, 30.27), "宁波": (121.55, 29.87), "温州": (120.70, 28.00), "嘉兴": (120.76, 30.75),
    "湖州": (120.09, 30.89), "绍兴": (120.58, 30.00), "金华": (119.65, 29.08), "衢州": (118.87, 28.94),
    "舟山": (122.21, 30.00), "台州": (121.42, 28.66), "丽水": (119.92, 28.47), "萧山": (120.26, 30.18),
    "诸暨": (120.24, 29.71), "嵊泗": (122.45, 30.72), "普陀": (122.30, 29.97), "苍南": (120.43, 27.52),
    "文成": (120.09, 27.79), "洞头": (121.16, 27.84), "开化": (118.42, 29.14), "龙泉": (119.13, 28.07),
    "武义": (119.82, 28.89), "遂昌": (119.27, 28.59),
    "合肥": (117.28, 31.86), "芜湖": (118.38, 31.33), "蚌埠": (117.36, 32.92), "淮南": (117.00, 32.63),
    "马鞍山": (118.51, 31.67), "淮北": (116.79, 33.95), "铜陵": (117.82, 30.95), "安庆": (117.05, 30.54),
    "黄山": (118.34, 29.72), "滁州": (118.30, 32.30), "阜阳": (115.81, 32.90), "宿州": (116.98, 33.65),
    "六安": (116.51, 31.75), "亳州": (115.78, 33.87), "池州": (117.49, 30.66), "宣城": (118.76, 30.95),
    "广德": (119.42, 30.89),
    "福州": (119.30, 26.08), "厦门": (118.09, 24.48), "莆田": (119.01, 25.45), "三明": (117.64, 26.27),
    "泉州": (118.59, 24.91), "漳州": (117.65, 24.51), "南平": (118.18, 26.64), "龙岩": (117.02, 25.08),
    "宁德": (119.53, 26.66), "晋江": (118.55, 24.78), "石狮": (118.65, 24.73),
    "南昌": (115.86, 28.68), "景德镇": (117.18, 29.27), "萍乡": (113.85, 27.62), "九江": (115.99, 29.71),
    "新余": (114.92, 27.82), "鹰潭": (117.07, 28.26), "赣州": (114.93, 25.83), "吉安": (114.99, 27.11),
    "宜春": (114.42, 27.82), "抚州": (116.36, 27.95), "上饶": (117.94, 28.45), "德兴": (117.58, 28.95),
    "济南": (117.00, 36.65), "青岛": (120.38, 36.07), "淄博": (118.05, 36.81), "枣庄": (117.32, 34.81),
    "东营": (118.67, 37.43), "烟台": (121.45, 37.46), "潍坊": (119.16, 36.71), "济宁": (116.59, 35.41),
    "泰安": (117.09, 36.20), "威海": (122.12, 37.51), "日照": (119.53, 35.42), "临沂": (118.36, 35.10),
    "德州": (116.36, 37.44), "聊城": (115.99, 36.46), "滨州": (118.02, 37.38), "菏泽": (115.48, 35.23),
    "定陶": (115.57, 35.07), "西海岸": (120.10, 35.96),
    "郑州": (113.63, 34.75), "开封": (114.31, 34.80), "洛阳": (112.45, 34.62), "平顶山": (113.19, 33.77),
    "安阳": (114.39, 36.10), "鹤壁": (114.30, 35.75), "新乡": (113.93, 35.30), "焦作": (113.24, 35.22),
    "濮阳": (115.03, 35.76), "许昌": (113.85, 34.04), "漯河": (114.02, 33.58), "三门峡": (111.20, 34.77),
    "南阳": (112.53, 32.99), "商丘": (115.66, 34.41), "信阳": (114.09, 32.15), "周口": (114.70, 33.63),
    "驻马店": (114.02, 33.01),
    "武汉": (114.31, 30.59), "黄石": (115.04, 30.20), "十堰": (110.80, 32.63), "宜昌": (111.29, 30.69),
    "襄阳": (112.12, 32.01), "鄂州": (114.89, 30.39), "荆门": (112.20, 31.04), "孝感": (113.92, 30.92),
    "荆州": (112.24, 30.33), "黄冈": (114.87, 30.45), "咸宁": (114.32, 29.84), "随州": (113.38, 31.69),
    "恩施": (109.49, 30.27),
    "长沙": (112.94, 28.23), "株洲": (113.13, 27.83), "湘潭": (112.94, 27.83), "衡阳": (112.57, 26.89),
    "邵阳": (111.47, 27.24), "岳阳": (113.13, 29.36), "常德": (111.70, 29.03), "张家界": (110.48, 29.13),
    "益阳": (112.36, 28.55), "郴州": (113.01, 25.77), "永州": (111.61, 26.42), "怀化": (110.00, 27.57),
    "娄底": (112.00, 27.70), "湘西": (109.74, 28.31), "龙山": (109.44, 29.46), "衡阳县": (112.37, 26.97),
    "广州": (113.26, 23.13), "韶关": (113.60, 24.81), "深圳": (114.06, 22.55), "珠海": (113.58, 22.27),
    "汕头": (116.68, 23.35), "佛山": (113.12, 23.02), "江门": (113.08, 22.58), "湛江": (110.36, 21.27),
    "茂名": (110.93, 21.66), "肇庆": (112.47, 23.05), "惠州": (114.42, 23.11), "梅州": (116.12, 24.29),
    "汕尾": (115.38, 22.79), "河源": (114.70, 23.74), "阳江": (111.98, 21.86), "清远": (113.06, 23.68),
    "东莞": (113.75, 23.02), "中山": (113.39, 22.52), "潮州": (116.62, 23.66), "揭阳": (116.37, 23.55),
    "云浮": (112.04, 22.92), "廉江": (110.27, 21.61), "新会": (113.03, 22.52), "鹤山": (112.96, 22.77),
    "顺德": (113.25, 22.80), "花都": (113.22, 23.40), "番禺": (113.38, 22.94),
    "南宁": (108.37, 22.82), "柳州": (109.41, 24.33), "桂林": (110.29, 25.27), "梧州": (111.28, 23.48),
    "北海": (109.12, 21.48), "防城港": (108.35, 21.69), "钦州": (108.65, 21.98), "贵港": (109.60, 23.11),
    "玉林": (110.18, 22.65), "百色": (106.62, 23.90), "贺州": (111.57, 24.40), "河池": (108.06, 24.69),
    "来宾": (109.22, 23.75), "崇左": (107.36, 22.38),
    "海口": (110.20, 20.04), "三亚": (109.51, 18.25), "儋州": (109.58, 19.52),
    "万州": (108.41, 30.81), "奉节": (109.46, 31.02), "开州": (108.39, 31.16), "合川": (106.28, 29.97),
    "南川": (107.10, 29.16), "万盛": (106.93, 28.96),
    "成都": (104.07, 30.57), "自贡": (104.78, 29.34), "攀枝花": (101.72, 26.58), "泸州": (105.44, 28.87),
    "德阳": (104.40, 31.13), "绵阳": (104.68, 31.47), "广元": (105.84, 32.44), "遂宁": (105.59, 30.53),
    "内江": (105.06, 29.58), "乐山": (103.77, 29.55), "南充": (106.08, 30.80), "眉山": (103.85, 30.08),
    "宜宾": (104.64, 28.75), "广安": (106.63, 30.46), "达州": (107.47, 31.21), "雅安": (103.04, 29.98),
    "巴中": (106.75, 31.87), "资阳": (104.63, 30.13), "阿坝": (102.22, 31.90), "甘孜": (101.96, 30.05),
    "凉山": (102.27, 27.88), "大竹": (107.20, 30.74), "渠县": (106.97, 30.84), "黑水": (102.99, 32.06),
    "贵阳": (106.63, 26.65), "六盘水": (104.83, 26.59), "遵义": (106.93, 27.73), "安顺": (105.95, 26.25),
    "毕节": (105.29, 27.30), "铜仁": (109.19, 27.73), "黔西南": (104.90, 25.09), "黔东南": (107.98, 26.58),
    "黔南": (107.52, 26.25),
    "昆明": (102.83, 24.88), "曲靖": (103.80, 25.49), "玉溪": (102.55, 24.35), "保山": (99.16, 25.12),
    "昭通": (103.72, 27.34), "丽江": (100.23, 26.86), "普洱": (100.97, 22.83), "临沧": (100.09, 23.88),
    "楚雄": (101.53, 25.04), "红河": (103.38, 23.36), "文山": (104.24, 23.37), "西双版纳": (100.80, 22.01),
    "大理": (100.23, 25.59), "德宏": (98.58, 24.43), "怒江": (98.85, 25.82), "迪庆": (99.71, 27.83),
    "香格里拉": (99.71, 27.83),
    "拉萨": (91.11, 29.65), "日喀则": (88.88, 29.27), "昌都": (97.17, 31.14), "林芝": (94.36, 29.65),
    "山南": (91.77, 29.24), "那曲": (92.05, 31.48), "阿里": (80.11, 32.50),
    "西安": (108.94, 34.34), "铜川": (108.95, 34.90), "宝鸡": (107.24, 34.36), "咸阳": (108.71, 34.33),
    "渭南": (109.51, 34.50), "延安": (109.49, 36.59), "汉中": (107.03, 33.07), "榆林": (109.73, 38.29),
    "安康": (109.03, 32.68), "商洛": (109.94, 33.87), "彬州": (108.08, 35.04),
    "兰州": (103.83, 36.06), "嘉峪关": (98.29, 39.77), "金昌": (102.19, 38.52), "白银": (104.14, 36.54),
    "天水": (105.72, 34.58), "武威": (102.64, 37.93), "张掖": (100.45, 38.93), "平凉": (106.67, 35.54),
    "酒泉": (98.49, 39.73), "庆阳": (107.64, 35.71), "定西": (104.63, 35.58), "陇南": (104.92, 33.40),
    "临夏": (103.21, 35.60), "甘南": (102.91, 34.98),
    "西宁": (101.78, 36.62), "海东": (102.40, 36.48), "海北": (100.39, 36.96), "黄南": (102.02, 35.52),
    "果洛": (100.24, 34.47), "玉树": (97.01, 33.00), "海西": (97.37, 37.37),
    "银川": (106.23, 38.49), "石嘴山": (106.38, 39.02), "吴忠": (106.20, 37.99), "固原": (106.24, 36.02),
    "中卫": (105.19, 37.51),
    "乌鲁木齐": (87.62, 43.83), "克拉玛依": (84.89, 45.58), "吐鲁番": (89.19, 42.95), "哈密": (93.51, 42.83),
    "昌吉": (87.31, 44.01), "博尔塔拉": (82.07, 44.90), "巴音郭楞": (86.15, 41.76), "阿克苏": (80.26, 41.17),
    "克孜勒苏": (76.17, 39.71), "喀什": (75.99, 39.47), "和田": (79.92, 37.11), "伊犁": (81.32, 43.92),
    "塔城": (82.99, 46.75), "阿勒泰": (88.14, 47.85), "石河子": (86.04, 44.31), "库尔勒": (86.15, 41.76),
}

# ---------------------------------------------------------------------------
# 名称清洗 / 频率提取 / 分类
# ---------------------------------------------------------------------------

# 精确名称映射（名称无法通过前缀判断的少数台站）
NAME_HINTS = {
    "建平综合广播": ("liaoning", "朝阳"), "东上海之声": ("shanghai", ""), "五星体育": ("shanghai", ""),
    "第一财经": ("shanghai", ""), "第一财经(一财官网线路)": ("shanghai", ""),
    "海峡之声广播电台": ("fujian", ""), "中国华艺广播公司": ("fujian", ""),
    "安丘924": ("shandong", "潍坊"), "阳信人民广播电台": ("shandong", "滨州"),
    "五邑旅游频道": ("guangdong", "江门"), "巴渝之声": ("chongqing", ""),
    "MY FM 西安": ("shaanxi", "西安"), "China Plus": ("cn", ""), "Love Radio": ("shanghai", ""),
    "Auto FM汽车联播网": ("cn", ""), "Canton News Radio China": ("guangdong", "广州"),
    "Urumtsi Uyghur Radio": ("xinjiang", "乌鲁木齐"), "Alxa Chinese Radio": ("neimenggu", "阿拉善"),
    "中国校园之声": ("cn", ""), "沉阳新闻广播": ("liaoning", "沈阳"), "沉阳都市广播": ("liaoning", "沈阳"),
    "沉阳音乐广播 路上好朋友": ("liaoning", "沈阳"),
}

# 按直播域名归属推断（少量名称无地域信息的条目）
RENAME = {
    "华夏之声": "大湾区之声", "中华之声": "台海之声", "娱乐广播": "阅读之声", "经典音乐": "经典音乐广播",
    "哈语广播": "哈萨克语广播", "维语广播": "维吾尔语广播",
    "环球信息广播": "环球资讯广播", "环球资讯": "环球资讯广播",
    "华语环球": "华语环球广播", "中文环球广播": "华语环球广播", "中文环球广播·CRI chinese service": "华语环球广播",
    "粤语国际": "世界华声",
    "China Plus": "CGTN Radio", "China Plus Radio": "CGTN Radio", "英语环球广播 China Plus Radio": "CGTN Radio",
    "Easy FM –": "轻松调频 Easy FM", "轻松调频": "轻松调频 Easy FM",
    "Hit FM": "HIT FM 劲曲调频", "HITFM国际流行音乐": "HIT FM 劲曲调频", "HIT FM (广州)": "HIT FM 劲曲调频",
    "NEWS Plus": "CRI NEWS Plus",
    "广西人民广播": "广西综合广播", "上海东方广播": "上海长三角之声",
    "内蒙古汉语广播": "内蒙古新闻广播",
    "新疆哈语广播": "新疆哈萨克语广播", "新疆维语交通文艺广播": "新疆维吾尔语交通文艺广播",
    "新疆维语文艺广播": "新疆维吾尔语文艺广播", "新疆维语综合广播": "新疆维吾尔语综合广播",
    "新疆蒙语广播": "新疆蒙古语广播",
    "广西北部湾之声(广西对外广播)": "广西北部湾之声", "天津 My": "天津 MyFM",
    "第一财经": "上海第一财经广播", "金色音乐-湖北经典音乐广播": "湖北经典音乐广播",
}

HOST_HINTS = [
    ("hndt.com", "henan", ""), ("brtv-radiolive.rbc.cn", "beijing", ""), ("hebyun.com.cn", "hebei", ""),
    ("hebtv.com", "hebei", ""), ("hrbtv.net", "heilongjiang", "哈尔滨"), ("jlntv.cn", "jilin", ""),
    ("cztv.com", "zhejiang", ""), ("cztvcloud.com", "zhejiang", ""), ("cdbs.com.cn", "sichuan", "成都"),
    ("njgb.com", "jiangsu", "南京"), ("xiancity.cn", "shaanxi", "西安"), ("jmtv.com.cn", "hubei", "荆门"),
    ("hztvmg.com", "guangdong", "惠州"), ("0593tv.cn", "fujian", "宁德"), ("ijjnews.com", "fujian", "晋江"),
    ("yanqingrmzx.com", "beijing", "延庆"), ("radiofoshan.com.cn", "guangdong", "佛山"),
    ("yicai.com", "shanghai", ""), ("smg.cn", "shanghai", ""), ("shanghai", "shanghai", ""),
]
# 线上电台/境外源：不属国内广播频率，直接丢弃
DROP_HOSTS = ("zeno.fm", "webradio-hosting.com", "xdevel.com", "infomaniak.ch", "ifeng.com",
              "chinesemusicworld.com", "gensokyoradio.net", "kolorboxlab.com", "radiko.jp")

TRAD = {"寧": "宁", "瀋": "沈", "廣": "广", "臺": "台", "東": "东", "龍": "龙", "濱": "滨", "遼": "辽",
        "陝": "陕", "濟": "济", "蘇": "苏", "際": "际", "國": "国", "華": "华", "電": "电", "視": "视",
        "聲": "声", "樂": "乐", "財": "财", "經": "经", "團": "团", "漢": "汉", "語": "语", "陽": "阳",
        "陰": "阴", "鹽": "盐", "撫": "抚", "順": "顺", "營": "营", "錦": "锦", "鐵": "铁", "嶺": "岭",
        "雲": "云", "貴": "贵", "蘭": "兰", "門": "门", "銀": "银", "慶": "庆", "鄭": "郑", "長": "长",
        "島": "岛", "無": "无", "錫": "锡", "溫": "温", "紹": "绍", "興": "兴", "麗": "丽", "臺": "台",
        "灣": "湾", "瓊": "琼", "寶": "宝", "雞": "鸡", "鶴": "鹤", "岡": "冈", "遷": "迁", "開": "开",
        "關": "关", "滿": "满", "連": "连", "遠": "远", "撫順": "抚顺", "實": "实", "時": "时",
        "聽": "听", "點": "点", "線": "线", "頻": "频", "車": "车", "訊": "讯", "劇": "剧", "藝": "艺"}

FREQ_RE = re.compile(r"(FM|AM|SW)\s*[-_]?\s*(\d{2,4}(?:\.\d)?)", re.I)

CATS = [
    ("music", ["音乐", "金曲", "爱乐", "动听", "古典", "交响", "爵士", "摇滚", "流行", "歌曲", "myfm", "my fm", "汽车音乐", "经典969", "经典105"]),
    ("traffic", ["交通", "驾车", "私家车", "汽车", "路况", "高速", "车"]),
    ("econ", ["经济", "财经", "股市", "财富", "证券", "金融", "商业"]),
    ("sports", ["体育", "运动", "休闲"]),
    ("rural", ["乡村", "农村", "农民", "农牧", "绿野", "田"]),
    ("ethnic", ["民族", "蒙语", "藏语", "维语", "哈语", "哈萨克", "朝鲜语", "柯语", "康巴", "壮语", "彝语", "蒙古语", "维吾尔"]),
    ("edu", ["教育", "少儿", "青少", "青春", "校园", "老年", "爱家", "乐龄", "儿童", "妇女", "女性", "女主播"]),
    ("culture", ["文艺", "文化", "戏曲", "评书", "曲艺", "故事", "小说", "娱乐", "影视", "综艺", "相声", "阅读", "读书", "评话", "戏剧", "秦腔", "音乐广播?"]),
    ("foreign", ["外语", "英文", "英语", "国际", "对外", "cgtn", "china plus", "轻松调频", "hit fm", "hitfm", "世界华声", "华语环球", "环球"]),
    ("life", ["生活", "都市", "民生", "城市", "资讯", "旅游", "女性", "健康", "房产", "时尚", "消费", "服务", "气象", "交通旅游"]),
    ("news", ["新闻", "综合", "之声", "资讯台", "时政"]),
]


def norm_text(s: str) -> str:
    s = s.strip()
    s = s.replace("沉阳", "沈阳")
    for k, v in TRAD.items():
        s = s.replace(k, v)
    s = s.replace("（", "(").replace("）", ")").replace("，", ",").replace("\u3000", " ")
    s = re.sub(r"\s+", " ", s)
    return s.strip()


def clean_name(raw: str):
    """返回 (展示名, 频率字符串, 原始键)"""
    s = norm_text(raw)
    # 去掉来源附加的后缀/前缀标记
    s = re.sub(r"\((?:Opt|opt)[-_]?\d+\)", "", s)
    s = re.sub(r"[（(]\s*备选\s*[)）]", "", s)
    s = re.sub(r"[（(]\s*(?:调频版|中波版)\s*[)）]", "", s)
    s = re.sub(r"[（(][^()（）]*(?:线路|官网|备用源?)[)）]", "", s)
    s = re.sub(r"[（(]\s*\d+\s*[)）]\s*$", "", s)
    s = re.sub(r"\s*[-—–]\s*柳州小韦整理.*$", "", s)
    # 来源前缀：CNR-1 / CNR 1 / CNR / CRI / BRTV / China Plus Radio 等保留语义
    s = re.sub(r"^(CNR|CRI|BRTV|BTV)\s*[-_ ]?\s*\d*\s*", lambda m: m.group(1) + " ", s)
    s = re.sub(r"\s+", " ", s).strip(" -_·|")
    # 提取频率
    freqs = []
    def _take(m):
        band = m.group(1).upper()
        val = m.group(2)
        freqs.append(band + val)
        return " "
    s2 = FREQ_RE.sub(_take, s)
    # 名称里的纯数字频率（如 "深圳飞扬971"、"金鹰955"、"浙江民生996"）不作为频率提取，保留原名
    s2 = re.sub(r"\s+", " ", s2).strip(" -_·|,，")
    # 去掉括号空壳
    s2 = re.sub(r"[（(]\s*[)）]", "", s2).strip()
    freq = freqs[0] if freqs else ""
    return s2, freq, norm_text(raw)


def guess_cat(name: str) -> str:
    low = name.lower()
    for code, kws in CATS:
        for k in kws:
            if k in low:
                return code
    return "other"


# ---------------------------------------------------------------------------
# 解析各来源
# ---------------------------------------------------------------------------
def parse_m3u(path):
    lines = open(path, encoding="utf-8", errors="ignore").read().splitlines()
    out, cur = [], None
    for ln in lines:
        ln = ln.strip()
        if ln.startswith("#EXTINF"):
            g = re.search(r'group-title="([^"]*)"', ln)
            name = ln.split(",", 1)[1].strip() if "," in ln else ""
            cur = (g.group(1) if g else "", name)
        elif ln and not ln.startswith("#") and cur:
            out.append((cur[0], cur[1], ln))
            cur = None
    return out


def load_sources():
    items = []  # (raw_name, url, src, group, verified, desc)

    # 1) LX04-Radio
    p = os.path.join(RAW, "lx04_stations.json")
    if os.path.exists(p):
        d = json.load(open(p, encoding="utf-8"))
        for x in d.get("stations", []):
            items.append(dict(raw=x["name"], url=x["url"], src="lx04", group=x.get("group", ""),
                              verified=bool(x.get("verified")), desc=x.get("desc", "")))

    # 2) museradio 大陆组
    for g, n, u in parse_m3u(os.path.join(RAW, "museradio.m3u")):
        if "大陆" not in g:
            continue
        items.append(dict(raw=n, url=u, src="museradio", group="", verified=False, desc=""))

    # 3) 开源省份分组 m3u
    for g, n, u in parse_m3u(os.path.join(RAW, "province_m3u_github.m3u")):
        items.append(dict(raw=n, url=u, src="m3u-pro", group=g, verified=False, desc=""))

    # 4) 开源城市 m3u（蜻蜓/喜马拉雅源为主）
    for g, n, u in parse_m3u(os.path.join(RAW, "city_m3u_gitee.m3u")):
        items.append(dict(raw=n, url=u, src="m3u-city", group="", verified=False, desc=""))

    # 5) 总台 m3u
    for g, n, u in parse_m3u(os.path.join(RAW, "national_m3u_gitee.m3u")):
        if "电视" in g:
            continue
        items.append(dict(raw=n, url=u, src="m3u-nat", group=g, verified=False, desc=""))

    # 6) jiexiang-radio presets
    for g, n, u in parse_m3u(os.path.join(RAW, "jiexiang.m3u")):
        items.append(dict(raw=n, url=u, src="jiexiang", group="", verified=False, desc=""))

    return items


# 过滤：电视伴音、境外/非大陆、测试条目
SKIP_NAME = re.compile(r"(伴音|CCTV|央视|卫视|明珠台|翡翠台|本港台|TVB|测试|test|备用|hello|demo|歌曲$|网络广播$)", re.I)
SKIP_HOST = re.compile(r"(^\d+\.\d+\.\d+\.\d+$)")


def classify_region(clean: str, raw: str, group: str, url: str = ""):
    """返回 (prov, city)；无法判断时 prov=None"""
    key = clean.replace(" ", "")
    key = re.sub(r"^(BRTV|BTV)", "", key)
    # 国家级
    if group in ("CN", "央广", "总台"):
        return "cn", ""
    if re.match(r"^(CNR|CRI)(?![A-Za-z])", raw) or key.startswith(("中国之声", "中国乡村", "中国交通广播", "中国校园", "中国国际", "中央", "央广", "环球资讯", "环球资讯广播", "华语环球", "南海之声", "世界华声", "轻松调频", "HITFM", "HIT FM", "大湾区之声", "神州之声", "民族之声", "文艺之声", "老年之声", "经典音乐广播", "音乐之声", "经济之声", "阅读之声", "台海之声", "中华之声", "香港之声", "China Plus", "CGTN")):
        return "cn", ""
    # 精确名称映射
    for k, v in NAME_HINTS.items():
        if key == k.replace(" ", ""):
            return v
    # 城市前缀（长名优先；与省同名的城市不参与前缀匹配，避免 "海南交通广播" 误判为青海海南州）
    for city in sorted(CITY_PROV, key=len, reverse=True):
        if city in ("海南", "吉林"):
            continue
        if key.startswith(city):
            return CITY_PROV[city], city
    # 省前缀
    for alias in sorted(PROV_ALIASES, key=len, reverse=True):
        if key.startswith(alias):
            return PROV_ALIASES[alias], ""
    # 名称包含城市名（如 "MY FM 西安"）
    for city in sorted(CITY_PROV, key=len, reverse=True):
        if len(city) >= 2 and city in key and CITY_PROV[city] != "hainan":
            return CITY_PROV[city], city
    # 来源分组
    if group in PROV_IDS:
        return PROV_IDS[group], ""
    if group in PROV_ALIASES:
        return PROV_ALIASES[group], ""
    if group in CITY_PROV:
        return CITY_PROV[group], group
    # 直播域名归属
    host = (urllib.parse.urlsplit(url).hostname or "").lower()
    for sub, prov, city in HOST_HINTS:
        if sub in host:
            return prov, city
    return None, ""


def fmt_freq_num(v: float) -> str:
    s = "%.1f" % v
    return s[:-2] if s.endswith(".0") else s


def normalize_freq(freq: str) -> str:
    """规范化频点：合法 FM(87.5-108.5)/AM(500-1700) 保留并格式化；修复缺小数点写法(FM981→FM98.1)；
    无法确认的一律丢弃（宁可显示为空，不给错频率）。"""
    if not freq:
        return ""
    m = re.match(r"(FM|AM)\s*([0-9.]+)", freq.strip(), re.I)
    if not m:
        return ""
    band, num = m.group(1).upper(), m.group(2)
    if num in ("", "."):
        return ""
    try:
        v = float(num)
    except ValueError:
        return ""
    if band == "FM":
        if 87.5 <= v <= 108.5:
            return "FM" + fmt_freq_num(v)
        if "." not in num and len(num) == 3 and 875 <= v <= 1085:
            return "FM" + fmt_freq_num(v / 10.0)
        if "." not in num and len(num) == 4 and 8750 <= v <= 10850:
            return "FM" + fmt_freq_num(v / 100.0)
        return ""
    if 500 <= v <= 1700:
        return "AM" + str(int(round(v)))
    return ""


def norm_url(u: str) -> str:
    u = u.strip().rstrip("?,&")
    pr = urllib.parse.urlsplit(u)
    if pr.hostname == "satellitepull.cnr.cn":
        return urllib.parse.urlunsplit((pr.scheme, pr.netloc, pr.path, "", ""))
    # 去掉空 query，保留有意义的 query（如 ?aac）
    return urllib.parse.urlunsplit((pr.scheme, pr.netloc, pr.path, pr.query, ""))


def build():
    items = load_sources()
    groups = {}
    unresolved = []
    for it in items:
        raw = it["raw"]
        clean, freq, _ = clean_name(raw)
        if not clean or len(clean) < 2:
            continue
        if SKIP_NAME.search(clean) or SKIP_NAME.search(raw):
            continue
        host = urllib.parse.urlsplit(it["url"]).hostname or ""
        if SKIP_HOST.match(host):
            continue
        if any(d in host for d in DROP_HOSTS):
            continue
        url = norm_url(it["url"])
        if not url.startswith("http"):
            continue
        prov, city = classify_region(clean, raw, it["group"], url)
        if prov is None:
            unresolved.append((raw, url, it["src"], it["group"]))
            continue
        # 名称去前缀：CNR X → X（国家级去掉量词前缀）
        disp = clean
        if prov == "cn":
            disp = re.sub(r"^(CNR|CRI)\s*", "", disp).strip() or clean
            if disp.lower() in ("china plus radio", "cgtn radio"):
                disp = "CGTN Radio" if "cgtn" in disp.lower() else "China Plus Radio"
        disp = re.sub(r"^(BRTV|BTV)\s+", "", disp).strip()
        disp = RENAME.get(disp, disp)
        # 分组键：名称 + 省 + 市
        key_base = re.sub(r"[广播电台频率调频之声频道网]", "", disp)
        key_base = re.sub(r"[\s\-_·•()（）0-9.]+", "", key_base).lower()
        if not key_base:
            key_base = disp.lower()
        gkey = f"{prov}|{city}|{key_base}"
        g = groups.setdefault(gkey, dict(prov=prov, city=city, names=[], freqs=[], urls={}, srcs=set(),
                                         verified=False, desc="", key=key_base))
        g["names"].append((disp, it["src"]))
        if freq and freq not in g["freqs"]:
            g["freqs"].append(freq)
        if url not in g["urls"]:
            g["urls"][url] = dict(src=it["src"], verified=it["verified"])
        elif it["verified"]:
            g["urls"][url]["verified"] = True
        g["srcs"].add(it["src"])
        if it["verified"]:
            g["verified"] = True
        if not g["desc"] and it["desc"]:
            g["desc"] = it["desc"]

    print(f"[build] items={len(items)} merged={len(groups)} unresolved={len(unresolved)}")
    for x in unresolved[:40]:
        print("   unresolved:", x)

    # 二次合并：同省内共享同一线路且名称存在包含关系的条目（同一频率的不同写法）
    parent = {k: k for k in groups}

    def find(a):
        while parent[a] != a:
            parent[a] = parent[parent[a]]
            a = parent[a]
        return a

    def union(a, b):
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[rb] = ra

    url_owner = {}

    def core(key):
        for al in sorted(list(PROV_ALIASES) + list(CITY_PROV), key=len, reverse=True):
            if key.startswith(al) and len(key) > len(al):
                return key[len(al):]
        return key

    def related(g1, g2):
        a, b = g1["key"], g2["key"]
        if not a or not b:
            return False
        if a in b or b in a:
            return True
        ca, cb = core(a), core(b)
        return bool(ca and cb and (ca in cb or cb in ca))

    for gkey, g in groups.items():
        for u in g["urls"]:
            for other in url_owner.get((g["prov"], u), []):
                if related(groups[other], g):
                    union(gkey, other)
            url_owner.setdefault((g["prov"], u), []).append(gkey)
    merged = {}
    for gkey, g in groups.items():
        r = find(gkey)
        m = merged.setdefault(r, dict(prov=g["prov"], city=g["city"], names=[], freqs=[], urls={}, srcs=set(),
                                      verified=False, desc=""))
        m["names"] += g["names"]
        m["freqs"] += [f for f in g["freqs"] if f not in m["freqs"]]
        for u, meta in g["urls"].items():
            if u not in m["urls"] or meta["verified"]:
                m["urls"][u] = meta
        m["srcs"] |= g["srcs"]
        m["verified"] = m["verified"] or g["verified"]
        m["desc"] = m["desc"] or g["desc"]
    print(f"[build] after url-subset merge: {len(merged)}")
    groups = merged

    stations = []
    for gkey, g in groups.items():
        # 选展示名：优先 LX04 实测源名称，其次最短名称
        lx = [n for n, s in g["names"] if s == "lx04"]
        if lx:
            name = sorted(lx, key=len)[0]
        else:
            names = sorted({n for n, _ in g["names"]}, key=lambda s: (len(s), s))
            name = names[0] if names else gkey
        # 选频率：规范化后优先 FM，再 AM；无效/短波等一律不采用
        normed = [normalize_freq(f) for f in g["freqs"]]
        fm = next((f for f in normed if f.startswith("FM")), "")
        am = next((f for f in normed if f.startswith("AM")), "")
        freq = fm or am
        # URL 排序：lx04 verified > https > 其他
        def ukey(u):
            meta = g["urls"][u]
            return (0 if meta["verified"] else 1, 0 if u.startswith("https://") else 1, 0 if meta["src"] in ("lx04", "jiexiang", "m3u-nat", "m3u-pro") else 1, u)
        urls = sorted(g["urls"].keys(), key=ukey)
        prov, city = g["prov"], g["city"]
        sid = f"{prov}-{hashlib.md5((city + '|' + name).encode('utf-8')).hexdigest()[:8]}"
        stations.append(dict(
            id=sid, name=name, freq=freq, prov=prov, city=city,
            cat=guess_cat(name), url=urls[0], alts=urls[1:5],
            verified=bool(g["verified"]), src=",".join(sorted(g["srcs"])),
            desc=g["desc"],
        ))

    # 排序：央广 → 省（拼音按 PROVINCES 顺序）→ 城市 → 名称
    porder = {pid: i for i, (pid, _, _) in enumerate(PROVINCES)}
    stations.sort(key=lambda s: (porder.get(s["prov"], 99), s["city"] or "0", s["name"]))
    return stations


def probe_all(stations):
    """并发探测每条线路可用性，返回 {url: dict(ok, code, type, ms)}"""
    cache = {}
    if os.path.exists(CACHE):
        try:
            cache = json.load(open(CACHE, encoding="utf-8"))
        except Exception:
            cache = {}
    all_urls = []
    for s in stations:
        for u in [s["url"]] + s["alts"]:
            if u not in cache:
                all_urls.append(u)
    all_urls = list(dict.fromkeys(all_urls))
    print(f"[probe] urls to check: {len(all_urls)} (cached {len(cache)})")

    import ssl
    import urllib.request
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE

    def one(u):
        t0 = time.time()
        try:
            req = urllib.request.Request(u, headers={
                "User-Agent": "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"})
            r = urllib.request.urlopen(req, timeout=9, context=ctx)
            head = r.read(400)
            body = head.decode("utf-8", "ignore").lstrip().lower()
            ct = (r.headers.get("Content-Type") or "").lower()
            ok = False
            if "#extm3u" in body:
                ok = True
            elif ct.startswith("audio/") or r.headers.get("Icy-MetaData") or "mpegurl" in ct:
                ok = True
            elif "mpegurl" in body[:80]:
                ok = True
            r.close()
            return u, dict(ok=ok, code=r.status, ct=ct[:40], ms=int((time.time() - t0) * 1000))
        except Exception as e:
            code = getattr(e, "code", 0)
            return u, dict(ok=False, code=code, ct=str(e)[:60], ms=int((time.time() - t0) * 1000))

    done = 0
    with ThreadPoolExecutor(24) as ex:
        for u, res in ex.map(one, all_urls):
            cache[u] = res
            done += 1
            if done % 100 == 0:
                print(f"[probe] {done}/{len(all_urls)}")
                json.dump(cache, open(CACHE, "w", encoding="utf-8"))
    json.dump(cache, open(CACHE, "w", encoding="utf-8"), ensure_ascii=False)
    return cache


def apply_probe(stations, cache):
    for s in stations:
        urls = [s["url"]] + s["alts"]
        ranked = sorted(urls, key=lambda u: (0 if cache.get(u, {}).get("ok") else 1, urls.index(u)))
        s["url"] = ranked[0]
        s["alts"] = ranked[1:]
        s["ok"] = bool(cache.get(s["url"], {}).get("ok"))
        s["altok"] = [bool(cache.get(u, {}).get("ok")) for u in s["alts"]]
    return stations


def write_data(stations, probed):
    provs = []
    for pid, name, bbox in PROVINCES:
        cities = sorted({s["city"] for s in stations if s["prov"] == pid and s["city"]})
        city_list = [[c, round(CITY_COORDS[c][0], 3), round(CITY_COORDS[c][1], 3)] for c in cities if c in CITY_COORDS]
        provs.append(dict(id=pid, name=name, bbox=bbox, cities=city_list))

    slim = []
    for s in stations:
        rec = dict(id=s["id"], name=s["name"], prov=s["prov"], city=s["city"], cat=s["cat"],
                   url=s["url"], alts=s["alts"], src=s["src"])
        if s.get("freq"):
            rec["freq"] = s["freq"]
        if s.get("ok"):
            rec["ok"] = 1
        if s.get("verified"):
            rec["vf"] = 1
        slim.append(rec)

    data = dict(
        meta=dict(
            version=time.strftime("%Y.%m.%d"),
            count=len(slim),
            note="电台流地址来自开源社区公开整理的清单，仅供学习交流；版权归各广播机构所有。",
        ),
        provinces=provs,
        stations=slim,
    )
    # OUT 即 Android 原生工程 assets/stations.json（纯 JSON，由 App 启动时解析）
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    open(OUT, "w", encoding="utf-8").write(json.dumps(data, ensure_ascii=False, separators=(",", ":")))
    print(f"[out] {OUT}  stations={len(slim)}  provinces={len(provs)}  size={os.path.getsize(OUT)/1024:.0f}KB")


def fix_freq_only():
    """--fix-freq：只修复已有 stations.json 的 freq 字段（保留实测排序与 URL，不重新抓取）"""
    data = json.load(open(OUT, encoding="utf-8"))
    changed = dropped = 0
    for s in data["stations"]:
        old = s.get("freq", "")
        if not old:
            continue
        new = normalize_freq(old)
        if new != old:
            changed += 1
            print("  freq fix:", s["name"], repr(old), "->", repr(new) if new else "(丢弃)")
        if new:
            s["freq"] = new
        else:
            s.pop("freq", None)
            dropped += 1
    open(OUT, "w", encoding="utf-8").write(json.dumps(data, ensure_ascii=False, separators=(",", ":")))
    print(f"[fix-freq] changed={changed} dropped={dropped} total={len(data['stations'])} withFreq={sum(1 for x in data['stations'] if x.get('freq'))}")


def main():
    if "--fix-freq" in sys.argv:
        fix_freq_only()
        return
    stations = build()
    cache = None
    if "--probe" in sys.argv:
        cache = probe_all(stations)
        stations = apply_probe(stations, cache)
    write_data(stations, cache is not None)


if __name__ == "__main__":
    main()
