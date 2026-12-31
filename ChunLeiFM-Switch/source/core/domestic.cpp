#include "domestic.h"
#include "util.h"
#include "http.h"
#include "json.h"

#include <atomic>
#include <algorithm>
#include <mutex>
#include <thread>
#include <ctime>
#include <set>
#include <map>

namespace core {

namespace {

const char* kYtHost = "https://ytmsout.radio.cn";
const char* kYtKey = "f0fc4c668392f9f9a447e48584c214ee";
const char* kYtUa = "Mozilla/5.0 (Linux; Android 14)";
const char* kXmUa = "Mozilla/5.0 (iPhone; CPU iPhone OS 16_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.0 Mobile/15E148 Safari/604.1";
const char* kCacheFile = "sdmc:/switch/ChunLeiFM/cache/domestic.json";
const long long kCatalogTtlMs = 24LL * 3600 * 1000;

std::string normalizeName(const std::string& s) {
    std::string r = s;
    for (const char* sub : {"（HLS）", "(HLS)", "高清", "标清", "超清", " ", "\t", "\r", "\n"}) {
        r = util::replaceAll(r, sub, "");
    }
    return r;
}

// 云听签名 GET
http::HttpResponse ytGet(const std::string& path, std::vector<std::pair<std::string, std::string>> params) {
    std::sort(params.begin(), params.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
    std::string ts = std::to_string((long long)time(nullptr) * 1000LL);
    std::string ps;
    std::string url = std::string(kYtHost) + path;
    bool first = true;
    for (const auto& kv : params) {
        if (!first) ps += "&";
        first = false;
        ps += kv.first + "=" + kv.second;
    }
    std::string signStr;
    if (!ps.empty()) signStr = ps + "&";
    signStr += "timestamp=" + ts + "&key=" + kYtKey;
    std::string sign = util::md5HexUpper(signStr);

    bool firstQ = true;
    for (const auto& kv : params) {
        url += firstQ ? "?" : "&";
        firstQ = false;
        url += kv.first + "=" + util::urlEncode(kv.second);
    }
    std::vector<std::string> headers = {
        "Content-Type: application/json",
        "equipmentId: 0000",
        "platformCode: WEB",
        "User-Agent: " + std::string(kYtUa),
        "Referer: https://www.radio.cn/",
        "timestamp: " + ts,
        "sign: " + sign,
    };
    return http::get(url, headers, 9000);
}

struct M3uEntry {
    std::string name;
    std::string group;
    std::string url;
    std::string ytId;
};

std::string attrOf(const std::string& line, const std::string& key) {
    // 解析 #EXTINF 中的 key="value" 属性
    std::string pat = key + "=\"";
    size_t p = line.find(pat);
    if (p == std::string::npos) return "";
    p += pat.size();
    size_t e = line.find('"', p);
    if (e == std::string::npos) return util::trim(line.substr(p));
    return line.substr(p, e - p);
}

std::vector<M3uEntry> parseRadioM3u(const std::string& text) {
    std::vector<M3uEntry> out;
    std::string pendingName, pendingGroup;
    bool hasPending = false;
    auto lines = util::split(text, '\n');
    for (auto& raw : lines) {
        std::string l = util::trim(raw);
        if (l.empty()) continue;
        if (l.rfind("#EXTINF", 0) == 0) {
            pendingName = util::trim(attrOf(l, "tvg-name"));
            // 回退：最后一个逗号之后
            if (pendingName.empty()) {
                size_t c = l.rfind(',');
                if (c != std::string::npos) pendingName = util::trim(l.substr(c + 1));
            }
            pendingGroup = util::trim(attrOf(l, "group-title"));
            hasPending = true;
        } else if (l.rfind("#", 0) == 0) {
            continue;
        } else if (hasPending) {
            M3uEntry e;
            e.name = pendingName;
            e.group = pendingGroup;
            e.url = l;
            e.ytId = util::queryParam(l, "id");
            if (e.ytId.empty()) {
                // 有些是 ".../id=123" 形式
                size_t p = l.find("id=");
                if (p != std::string::npos) {
                    size_t a = p + 3;
                    size_t b = a;
                    while (b < l.size() && l[b] >= '0' && l[b] <= '9') b++;
                    if (b > a) e.ytId = l.substr(a, b - a);
                }
            }
            if (!e.name.empty()) out.push_back(e);
            hasPending = false;
            pendingName.clear();
            pendingGroup.clear();
        }
    }
    return out;
}

const char* kM3uUrls[] = {
    "https://gh-proxy.com/https://raw.githubusercontent.com/fanmingming/live/main/worker/radio.m3u",
    "https://ghproxy.net/https://raw.githubusercontent.com/fanmingming/live/main/worker/radio.m3u",
    "https://gh-proxy.com/https://raw.githubusercontent.com/saggadaddy/fanmingminglive/main/worker/radio.m3u",
};

bool fetchRadioM3u(std::vector<M3uEntry>& out, const ProgressFn& progress) {
    for (const char* url : kM3uUrls) {
        if (progress) progress("正在获取 radio.m3u 目录…", 0, 0);
        auto r = http::get(url, {"User-Agent: ChunleiRadio/1.0 (Switch)"}, 10000, 2 * 1024 * 1024);
        if (r.ok && r.body.find("#EXTM3U") != std::string::npos) {
            out = parseRadioM3u(r.body);
            if (!out.empty()) return true;
        }
    }
    return false;
}

struct YtRow {
    std::string id, name, province, subtitle, image;
};

bool fetchYunTingCatalog(std::vector<YtRow>& out, std::vector<std::string>& provinceOrder, const ProgressFn& progress) {
    auto provResp = ytGet("/web/appProvince/list/all", {});
    if (!provResp.ok) return false;
    json::Value root;
    if (!json::parse(provResp.body, root)) return false;
    if ((int)root.num("code", -1) != 0) return false;
    const json::Value* data = root.find("data");
    if (!data || !data->isArray()) return false;

    std::vector<std::pair<std::string, int>> provs;
    for (size_t i = 0; i < data->arr.size(); i++) {
        const json::Value* o = data->at(i);
        if (!o) continue;
        std::string pn = util::trim(o->str("provinceName"));
        int pc = (int)o->integer("provinceCode", 0);
        if (pn.empty()) continue;
        // 云听目录里的「国家」实际是央广系列，统一归到「央广」芯片
        if (pn == "\u56fd\u5bb6") pn = "\u592e\u5e7f";
        provs.emplace_back(pn, pc);
    }
    if (provs.empty()) return false;
    provinceOrder.clear();
    for (auto& p : provs) provinceOrder.push_back(p.first);

    std::vector<std::vector<YtRow>> per(provs.size());
    std::atomic<size_t> nextIdx{0};
    std::atomic<int> done{0};
    int total = (int)provs.size();
    if (progress) progress("正在获取云听目录 0/" + std::to_string(total), 0, total);

    int workers = 4;
    std::vector<std::thread> threads;
    for (int w = 0; w < workers; w++) {
        threads.emplace_back([&]() {
            while (true) {
                size_t idx = nextIdx.fetch_add(1);
                if (idx >= provs.size()) break;
                auto& rows = per[idx];
                const std::string& pn = provs[idx].first;
                int pc = provs[idx].second;
                auto resp = ytGet("/web/appBroadcast/list",
                                  {{"provinceCode", std::to_string(pc)}, {"categoryId", "0"}});
                if (resp.ok) {
                    json::Value r;
                    if (json::parse(resp.body, r) && (int)r.num("code", -1) == 0) {
                        const json::Value* arr = r.find("data");
                        if (arr && arr->isArray()) {
                            for (size_t i = 0; i < arr->arr.size(); i++) {
                                const json::Value* o = arr->at(i);
                                if (!o) continue;
                                YtRow row;
                                row.id = util::trim(o->str("contentId"));
                                row.name = util::trim(o->str("title"));
                                row.province = pn;
                                row.subtitle = util::trim(o->str("subtitle"));
                                row.image = util::trim(o->str("image"));
                                if (row.id.empty() || row.name.empty()) continue;
                                rows.push_back(row);
                            }
                        }
                    }
                }
                int d = done.fetch_add(1) + 1;
                if (progress) progress("正在获取云听目录 " + std::to_string(d) + "/" + std::to_string(total), d, total);
            }
        });
    }
    for (auto& t : threads) t.join();

    std::set<std::string> seen;
    out.clear();
    for (auto& rows : per) {
        for (auto& row : rows) {
            if (seen.insert(row.id).second) out.push_back(row);
        }
    }
    return !out.empty();
}

struct XmEntry {
    std::string id, name, category;
};

bool fetchXimalayaCatalog(std::vector<XmEntry>& out, const ProgressFn& progress) {
    std::vector<std::string> headers = {
        "User-Agent: " + std::string(kXmUa),
        "Referer: https://m.ximalaya.com/",
    };
    auto homeResp = http::get("https://m.ximalaya.com/radio-first-page-app/homePage", headers, 9000);
    if (!homeResp.ok) return false;
    json::Value home;
    if (!json::parse(homeResp.body, home)) return false;
    const json::Value* data = home.find("data");
    if (!data || !data->isObject()) return false;
    const json::Value* mods = data->find("modules");

    std::vector<std::pair<int, std::string>> cats;
    std::vector<XmEntry> recommended;
    if (mods && mods->isArray()) {
        for (size_t i = 0; i < mods->arr.size(); i++) {
            const json::Value* m = mods->at(i);
            if (!m) continue;
            if (m->str("type") == "SEARCH") {
                const json::Value* categories = m->find("categories");
                if (categories && categories->isArray()) {
                    for (size_t j = 0; j < categories->arr.size(); j++) {
                        const json::Value* c = categories->at(j);
                        if (!c) continue;
                        std::string cname = util::trim(c->str("name"));
                        if (cname.empty()) continue;
                        cats.emplace_back((int)c->integer("id", 0), cname);
                    }
                }
            }
            const json::Value* radios = m->find("radios");
            if (radios && radios->isArray()) {
                for (size_t j = 0; j < radios->arr.size(); j++) {
                    const json::Value* o = radios->at(j);
                    if (!o) continue;
                    std::string id = util::trim(o->str("id"));
                    std::string name = util::trim(o->str("name"));
                    if (id.empty() || name.empty()) continue;
                    std::string cat = util::trim(o->str("categoryName"));
                    if (cat.empty()) cat = "推荐";
                    recommended.push_back({id, name, cat});
                }
            }
        }
    }
    if (cats.empty()) cats.emplace_back(0, "全部");

    std::map<std::string, XmEntry> byId;
    for (auto& e : recommended) byId.emplace(e.id, e);

    std::atomic<size_t> nextCat{0};
    std::atomic<int> done{0};
    int totalCats = (int)cats.size();
    if (progress) progress("正在获取喜马拉雅目录 0/" + std::to_string(totalCats), 0, totalCats);
    std::mutex mu;
    int workers = 3;
    std::vector<std::thread> threads;
    for (int w = 0; w < workers; w++) {
        threads.emplace_back([&]() {
            while (true) {
                size_t idx = nextCat.fetch_add(1);
                if (idx >= cats.size()) break;
                int cid = cats[idx].first;
                const std::string& cname = cats[idx].second;
                std::set<std::string> seenIds;
                int total = -1;
                for (int page = 1; page <= 16; page++) {
                    std::string url = "https://m.ximalaya.com/radio-first-page-app/search?categoryId=" +
                                      std::to_string(cid) + "&locationId=0&locationTypeId=0&pageNum=" +
                                      std::to_string(page) + "&pageSize=50";
                    auto r = http::get(url, headers, 9000);
                    if (!r.ok) break;
                    json::Value root;
                    if (!json::parse(r.body, root)) break;
                    const json::Value* d = root.find("data");
                    if (!d || !d->isObject()) break;
                    const json::Value* radios = d->find("radios");
                    if (!radios || !radios->isArray() || radios->arr.empty()) break;
                    if (total < 0) total = (int)d->integer("total", 0);
                    int added = 0;
                    {
                        std::lock_guard<std::mutex> lock(mu);
                        for (size_t i = 0; i < radios->arr.size(); i++) {
                            const json::Value* o = radios->at(i);
                            if (!o) continue;
                            std::string id = util::trim(o->str("id"));
                            std::string name = util::trim(o->str("name"));
                            if (id.empty() || name.empty()) continue;
                            if (!seenIds.insert(id).second) continue;
                            std::string cat = util::trim(o->str("categoryName"));
                            if (cat.empty()) cat = cname;
                            if (byId.emplace(id, XmEntry{id, name, cat}).second) added++;
                        }
                    }
                    if (added == 0) break;
                    if (total > 0 && (int)seenIds.size() >= total) break;
                }
                int dn = done.fetch_add(1) + 1;
                if (progress) progress("正在获取喜马拉雅目录 " + std::to_string(dn) + "/" + std::to_string(totalCats), dn, totalCats);
            }
        });
    }
    for (auto& t : threads) t.join();

    out.clear();
    for (auto& kv : byId) out.push_back(kv.second);
    return !out.empty();
}

// 缓存序列化
std::string serializeCatalog(const DomCatalog& cat) {
    json::Value root = json::Value::makeObject();
    root.set("builtAt", json::Value::makeNumber((double)time(nullptr) * 1000.0));
    json::Value chips = json::Value::makeArray();
    for (const auto& c : cat.chips) chips.push(json::Value::makeString(c));
    root.set("chips", chips);
    json::Value arr = json::Value::makeArray();
    for (const auto& s : cat.stations) {
        json::Value o = json::Value::makeObject();
        o.set("id", json::Value::makeString(s.id));
        o.set("name", json::Value::makeString(s.name));
        o.set("province", json::Value::makeString(s.province));
        o.set("city", json::Value::makeString(s.city));
        o.set("category", json::Value::makeString(s.category));
        o.set("subtitle", json::Value::makeString(s.subtitle));
        o.set("freq", json::Value::makeString(s.freq));
        o.set("kind", json::Value::makeNumber((double)(int)s.kind));
        o.set("playId", json::Value::makeString(s.playId));
        o.set("url", json::Value::makeString(s.url));
        arr.push(o);
    }
    root.set("stations", arr);
    return root.dump();
}

bool parseCatalog(const std::string& text, DomCatalog& cat, bool& fresh) {
    json::Value root;
    if (!json::parse(text, root)) return false;
    cat.chips.clear();
    cat.stations.clear();
    const json::Value* chips = root.find("chips");
    if (chips && chips->isArray()) {
        for (const auto& c : chips->arr) cat.chips.push_back(c.asString());
    }
    const json::Value* arr = root.find("stations");
    if (arr && arr->isArray()) {
        for (size_t i = 0; i < arr->arr.size(); i++) {
            const json::Value* o = arr->at(i);
            if (!o) continue;
            Station s;
            s.id = o->str("id");
            s.name = o->str("name");
            s.province = o->str("province");
            s.city = o->str("city");
            s.category = o->str("category");
            s.subtitle = o->str("subtitle");
            s.freq = o->str("freq");
            s.kind = (StationKind)(int)o->integer("kind", 2);
            s.playId = o->str("playId");
            s.url = o->str("url");
            if (!s.id.empty() && !s.name.empty()) cat.stations.push_back(s);
        }
    }
    long long builtAt = (long long)root.num("builtAt", 0);
    long long nowWall = (long long)time(nullptr) * 1000LL;
    fresh = builtAt > 0 && nowWall >= builtAt && (nowWall - builtAt) < kCatalogTtlMs;
    return !cat.stations.empty();
}

bool buildMerged(DomCatalog& out, const std::vector<M3uEntry>& m3u, const std::vector<YtRow>& yt,
                 const std::vector<std::string>& ytProvinces, const std::vector<XmEntry>& xm) {
    std::set<std::string> seenIds;
    std::set<std::string> seenNames;
    out.stations.clear();
    out.chips.clear();

    // 1) 云听目录
    for (const auto& r : yt) {
        Station s;
        s.id = "yt-" + r.id;
        s.name = r.name;
        s.province = r.province;
        s.subtitle = r.subtitle;
        s.category = r.subtitle;
        s.kind = StationKind::YunTing;
        s.playId = r.id;
        if (seenIds.insert(s.id).second) {
            seenNames.insert(normalizeName(s.name));
            out.stations.push_back(s);
        }
    }
    // 2) m3u：补充云听目录里没有的台
    for (const auto& e : m3u) {
        if (!e.ytId.empty()) {
            std::string id = "yt-" + e.ytId;
            if (seenIds.count(id)) continue;
            Station s;
            s.id = id;
            s.name = e.name;
            s.province = e.group.empty() ? "其他" : e.group;
            s.category = e.group;
            s.subtitle = e.group;
            s.kind = StationKind::YunTing;
            s.playId = e.ytId;
            if (seenIds.insert(id).second) {
                seenNames.insert(normalizeName(s.name));
                out.stations.push_back(s);
            }
        } else if (util::isHttpUrl(e.url)) {
            std::string id = "m3u-" + util::md5HexUpper(e.url).substr(0, 10);
            if (seenIds.count(id)) continue;
            Station s;
            s.id = id;
            s.name = e.name;
            s.province = e.group.empty() ? "其他" : e.group;
            s.category = e.group;
            s.url = e.url;
            s.kind = StationKind::M3u;
            if (seenIds.insert(id).second) {
                seenNames.insert(normalizeName(s.name));
                out.stations.push_back(s);
            }
        }
    }
    // 3) 喜马拉雅：只补前两源没有的同名台
    for (const auto& e : xm) {
        std::string n = normalizeName(e.name);
        if (seenNames.count(n)) continue;
        Station s;
        s.id = "xm-" + e.id;
        s.name = e.name;
        s.province = "喜马拉雅";
        s.category = e.category;
        s.subtitle = e.category;
        s.kind = StationKind::Ximalaya;
        s.playId = e.id;
        if (seenIds.insert(s.id).second) {
            seenNames.insert(n);
            out.stations.push_back(s);
        }
    }

    // 芯片：全部 / 云听各省（按目录顺序）/ 央广 / 喜马拉雅
    out.chips.push_back("全部");
    for (const auto& p : ytProvinces) {
        if (p.empty()) continue;
        if (std::find(out.chips.begin(), out.chips.end(), p) == out.chips.end()) out.chips.push_back(p);
    }
    for (const char* extra : {"央广", "喜马拉雅", "其他"}) {
        if (std::find(out.chips.begin(), out.chips.end(), extra) == out.chips.end()) out.chips.push_back(extra);
    }
    return !out.stations.empty();
}

} // namespace

bool loadDomesticCatalog(DomCatalog& out, bool forceRefresh, const ProgressFn& progress, std::string& err) {
    std::string cacheText;
    bool hasCache = util::readFile(kCacheFile, cacheText);
    if (hasCache && !forceRefresh) {
        DomCatalog cached;
        bool fresh = false;
        if (parseCatalog(cacheText, cached, fresh)) {
            out = cached;
            if (fresh) return true;
            // 过期缓存：继续尝试刷新，失败则沿用 cached
        }
    }
    DomCatalog freshCat;
    if (progress) progress("正在更新国内电台目录…", 0, 0);

    std::vector<M3uEntry> m3u;
    fetchRadioM3u(m3u, progress);
    std::vector<YtRow> yt;
    std::vector<std::string> ytProvs;
    fetchYunTingCatalog(yt, ytProvs, progress);
    std::vector<XmEntry> xm;
    fetchXimalayaCatalog(xm, progress);

    bool ok = buildMerged(freshCat, m3u, yt, ytProvs, xm);
    if (ok) {
        out = freshCat;
        out.loaded = true;
        util::writeFileAtomic(kCacheFile, serializeCatalog(out));
        return true;
    }
    if (hasCache) {
        DomCatalog cached;
        bool fresh = false;
        if (parseCatalog(cacheText, cached, fresh)) {
            out = cached;
            out.loaded = true;
            return true;
        }
    }
    err = "国内目录获取失败（请检查网络连接）";
    return false;
}

std::vector<std::string> resolveYunTingUrls(const std::string& contentId) {
    std::vector<std::string> out;
    if (contentId.empty()) return out;
    auto r = http::postForm("https://ytapi.radio.cn/ytsrv/srv/interactive/program/list",
                            "startdate=&enddate=&broadCastId=" + util::urlEncode(contentId),
                            {"equipmentsource: WEB", "User-Agent: " + std::string(kYtUa)}, 8000);
    if (!r.ok) return out;
    json::Value root;
    if (!json::parse(r.body, root)) return out;
    for (const char* k : {"broadcastPlayUrlHighMp3", "playUrlHigh", "broadcastPlayUrlHigh", "broadcastPlayUrl",
                          "broadcastPlayUrlMp3"}) {
        std::string u = util::trim(root.str(k));
        if (util::isHttpUrl(u) && std::find(out.begin(), out.end(), u) == out.end()) out.push_back(u);
    }
    return out;
}

std::vector<std::string> resolveXimalayaUrls(const std::string& radioId) {
    std::vector<std::string> out;
    if (radioId.empty()) return out;
    std::vector<std::string> headers = {"User-Agent: " + std::string(kXmUa), "Referer: https://m.ximalaya.com/"};
    auto r = http::get("https://live.ximalaya.com/live-web/v1/radio?radioId=" + util::urlEncode(radioId), headers, 8000);
    if (!r.ok) return out;
    json::Value root;
    if (!json::parse(r.body, root)) return out;
    const json::Value* data = root.find("data");
    if (!data || !data->isObject()) return out;
    const json::Value* playUrl = data->find("playUrl");
    if (!playUrl || !playUrl->isObject()) return out;
    for (const char* k : {"aac64", "aac24", "ts64", "ts24"}) {
        std::string u = util::trim(playUrl->str(k));
        if (util::isHttpUrl(u) && std::find(out.begin(), out.end(), u) == out.end()) out.push_back(u);
    }
    return out;
}

std::vector<std::string> buildDomesticCandidates(const Station& st) {
    std::vector<std::string> out;
    auto add = [&](const std::string& u) {
        if (!util::isHttpUrl(u)) return;
        if (std::find(out.begin(), out.end(), u) == out.end()) out.push_back(u);
    };
    switch (st.kind) {
        case StationKind::YunTing:
            for (auto& u : resolveYunTingUrls(st.playId)) add(u);
            add(st.url);
            break;
        case StationKind::Ximalaya:
            for (auto& u : resolveXimalayaUrls(st.playId)) add(u);
            add(st.url);
            break;
        default:
            add(st.url);
            break;
    }
    if (out.size() > 16) out.resize(16);
    return out;
}

bool parseLinkLine(const std::string& line, std::string& nameOut, std::string& urlOut) {
    std::string s = util::trim(line);
    if (s.empty()) return false;
    std::string ls = util::lower(s);
    size_t p = ls.find("http://");
    size_t p2 = ls.find("https://");
    if (p == std::string::npos || (p2 != std::string::npos && p2 < p)) p = p2;
    if (p == std::string::npos) return false;
    std::string prefix = util::trim(s.substr(0, p));
    // 去掉前缀尾部分隔符
    while (!prefix.empty()) {
        char c = prefix.back();
        if (c == ',' || c == ' ' || c == '\t' || c == ':' || c == '-' || c == '|') {
            // 中文逗号/全角空格（UTF-8 尾字节）
            prefix.pop_back();
        } else {
            break;
        }
    }
    while (prefix.size() >= 3) {
        std::string tail = prefix.substr(prefix.size() - 3);
        if (tail == "，") { prefix.resize(prefix.size() - 3); continue; }
        break;
    }
    // 链接到空白或逗号为止
    std::string rest = s.substr(p);
    size_t end = 0;
    while (end < rest.size()) {
        unsigned char c = (unsigned char)rest[end];
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == ',') break;
        // 中文逗号 "，" 三字节 E3 80 82? 实际 EF BC 8C
        if (c == 0xEF && end + 2 < rest.size() && (unsigned char)rest[end + 1] == 0xBC && (unsigned char)rest[end + 2] == 0x8C) break;
        end++;
    }
    std::string url = rest.substr(0, end);
    // 去掉句末标点（. ) ; 以及全角句号/顿号）
    while (!url.empty()) {
        unsigned char c = (unsigned char)url.back();
        if (c == '.' || c == ')' || c == ';') { url.pop_back(); continue; }
        break;
    }
    while (url.size() >= 3) {
        std::string tail = url.substr(url.size() - 3);
        if (tail == "。" || tail == "、") {
            url.resize(url.size() - 3);
            continue;
        }
        break;
    }
    if (!util::isHttpUrl(url)) return false;
    urlOut = url;
    if (prefix.empty()) {
        std::string host = util::hostOf(url);
        nameOut = host.empty() ? "自定义电台" : host;
    } else {
        nameOut = prefix;
    }
    if (nameOut.size() > 120) nameOut = util::utf8Substr(nameOut, 120);
    return true;
}

} // namespace core
