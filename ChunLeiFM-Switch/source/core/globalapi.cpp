#include "globalapi.h"
#include "util.h"
#include "http.h"
#include "json.h"

#include <algorithm>

namespace core {

namespace {

const char* kRdBase = "https://roamdial.com";

const char* kRbBases[] = {
    "https://de1.api.radio-browser.info",
    "https://de2.api.radio-browser.info",
    "https://fi1.api.radio-browser.info",
    "https://all.api.radio-browser.info",
};

std::vector<std::string> jsonHeaders() {
    return {"User-Agent: ChunleiRadio/1.0 (Switch)", "Accept: application/json"};
}

GlobalStation parseRdStation(const json::Value& o) {
    GlobalStation gs;
    gs.source = "rd";
    gs.id = o.str("id");
    gs.name = o.str("name");
    if (gs.name.empty()) gs.name = "未命名电台";
    gs.country = o.str("country");
    gs.countryCode = util::upper(o.str("countryCode"));
    gs.city = o.str("city");
    gs.genre = o.str("genre");
    gs.language = o.str("language");
    gs.codec = o.str("codec");
    gs.bitrate = (int)o.integer("bitrate", 0);
    gs.hls = o.flag("hls", false);
    gs.frequency = o.str("frequency");
    gs.favicon = o.str("favicon");
    const json::Value* tags = o.find("tags");
    if (tags) {
        if (tags->isArray()) {
            std::vector<std::string> tv;
            for (const auto& t : tags->arr) {
                std::string v = util::trim(t.asString());
                if (!v.empty()) tv.push_back(v);
            }
            gs.tags = util::join(tv, ",");
        } else if (tags->isString()) {
            gs.tags = tags->strVal;
        }
    }
    const json::Value* health = o.find("health");
    if (health && health->isObject()) {
        std::string hs = health->str("status");
        if (!hs.empty()) gs.healthOk = (hs == "last_probe_passed");
    }
    const json::Value* np = o.find("nowPlaying");
    if (np && np->isObject() && np->str("status") == "available") {
        // 不进入模型；由播放页另行刷新（v1 简化）
    }
    if (gs.genre.empty() && !gs.tags.empty()) {
        size_t c = gs.tags.find(',');
        gs.genre = c == std::string::npos ? gs.tags : gs.tags.substr(0, c);
    }
    return gs;
}

bool rdSearch(const std::string& query, const std::string& genre, const std::string& country,
              std::vector<GlobalStation>& out, std::string& err) {
    std::string url = std::string(kRdBase) + "/api/public/stations?limit=25";
    if (!util::trim(query).empty()) url += "&q=" + util::urlEncode(util::trim(query));
    if (!util::trim(genre).empty()) url += "&genre=" + util::urlEncode(util::trim(genre));
    if (!util::trim(country).empty()) url += "&country=" + util::urlEncode(util::upper(util::trim(country)));
    auto r = http::get(url, jsonHeaders(), 8000);
    if (!r.ok) {
        err = r.error.empty() ? "RoamDial 请求失败" : r.error;
        return false;
    }
    json::Value root;
    if (!json::parse(r.body, root)) {
        err = "RoamDial 返回无法解析";
        return false;
    }
    const json::Value* arr = root.find("stations");
    if (!arr || !arr->isArray()) {
        err = "RoamDial 无 stations 字段";
        return false;
    }
    out.clear();
    std::vector<std::string> keys;
    for (const auto& v : arr->arr) {
        if (!v.isObject()) continue;
        GlobalStation gs = parseRdStation(v);
        if (gs.id.empty() && gs.name.empty()) continue;
        std::string key = util::lower(gs.name) + "|" + gs.countryCode;
        if (std::find(keys.begin(), keys.end(), key) != keys.end()) continue;
        keys.push_back(key);
        out.push_back(gs);
    }
    return true;
}

GlobalStation parseRbStation(const json::Value& o) {
    GlobalStation gs;
    gs.source = "rb";
    gs.id = o.str("stationuuid");
    gs.name = o.str("name");
    if (gs.name.empty()) gs.name = "未命名电台";
    gs.country = o.str("country");
    gs.countryCode = util::upper(o.str("countrycode"));
    gs.city = o.str("city");
    gs.tags = o.str("tags");
    gs.tags = util::replaceAll(gs.tags, ", ", ",");
    gs.genre = gs.tags;
    size_t c = gs.genre.find(',');
    if (c != std::string::npos) gs.genre = gs.genre.substr(0, c);
    gs.language = o.str("language");
    gs.codec = o.str("codec");
    gs.bitrate = (int)o.integer("bitrate", 0);
    gs.hls = o.integer("hls", 0) == 1;
    gs.favicon = o.str("favicon");
    gs.urlResolved = o.str("url_resolved");
    if (gs.urlResolved.empty()) gs.urlResolved = o.str("url");
    if (!util::isHttpUrl(gs.urlResolved)) gs.urlResolved.clear();
    return gs;
}

bool rbSearch(const std::string& query, const std::string& genre, const std::string& country,
              std::vector<GlobalStation>& out, std::string& err) {
    std::string params = "limit=30&hidebroken=true&order=clickcount&reverse=true";
    if (!util::trim(query).empty()) params += "&name=" + util::urlEncode(util::trim(query));
    if (!util::trim(genre).empty()) params += "&tag=" + util::urlEncode(util::lower(util::trim(genre)));
    if (!util::trim(country).empty()) params += "&countrycode=" + util::urlEncode(util::upper(util::trim(country)));
    std::string lastErr = "Radio Browser 镜像均不可达";
    for (const char* base : kRbBases) {
        auto r = http::get(std::string(base) + "/json/stations/search?" + params, jsonHeaders(), 8000);
        if (!r.ok) {
            lastErr = r.error.empty() ? "Radio Browser 请求失败" : r.error;
            continue;
        }
        json::Value root;
        if (!json::parse(r.body, root) || !root.isArray()) {
            lastErr = "Radio Browser 返回无法解析";
            continue;
        }
        out.clear();
        for (const auto& v : root.arr) {
            if (!v.isObject()) continue;
            GlobalStation gs = parseRbStation(v);
            if (gs.urlResolved.empty()) continue;
            out.push_back(gs);
        }
        return true;
    }
    err = lastErr;
    return false;
}

} // namespace

GlobalSearchResult globalSearch(const std::string& query, const std::string& genre, const std::string& country) {
    GlobalSearchResult res;
    std::vector<GlobalStation> rdList;
    std::string rdErr;
    bool rdOk = rdSearch(query, genre, country, rdList, rdErr);
    if (rdOk && !rdList.empty()) {
        res.list = rdList;
        res.note = "主源 RoamDial · " + std::to_string(rdList.size()) + " 台";
        return res;
    }
    std::vector<GlobalStation> rbList;
    std::string rbErr;
    bool rbOk = rbSearch(query, genre, country, rbList, rbErr);
    if (!rdOk && !rbOk) {
        res.note = "网络不可用：RoamDial 与备用源 Radio Browser 均连不上";
        return res;
    }
    res.list = rbList;
    res.usedFallback = true;
    std::string reason = rdOk ? "主源 RoamDial 没有匹配结果" : ("主源 RoamDial 不可用（" + rdErr + "）");
    res.note = reason + "，已切备用源 Radio Browser · " + std::to_string(rbList.size()) + " 台";
    return res;
}

bool globalRandom(const std::string& genre, GlobalStation& out, std::string& err) {
    std::string url = std::string(kRdBase) + "/api/public/random";
    if (!util::trim(genre).empty()) url += "?genre=" + util::urlEncode(util::trim(genre));
    auto r = http::get(url, jsonHeaders(), 8000);
    if (r.ok) {
        json::Value root;
        if (json::parse(r.body, root)) {
            const json::Value* st = root.find("station");
            if (st && st->isObject()) {
                GlobalStation gs = parseRdStation(*st);
                if (!gs.id.empty()) {
                    out = gs;
                    return true;
                }
            }
        }
    }
    // 备用：Radio Browser 随机
    std::string params = "limit=20&hidebroken=true&order=random";
    if (!util::trim(genre).empty()) params += "&tag=" + util::urlEncode(util::lower(util::trim(genre)));
    for (const char* base : kRbBases) {
        auto rr = http::get(std::string(base) + "/json/stations/search?" + params, jsonHeaders(), 8000);
        if (!rr.ok) continue;
        json::Value root;
        if (!json::parse(rr.body, root) || !root.isArray()) continue;
        std::vector<GlobalStation> list;
        for (const auto& v : root.arr) {
            if (!v.isObject()) continue;
            GlobalStation gs = parseRbStation(v);
            if (!gs.urlResolved.empty()) list.push_back(gs);
        }
        if (!list.empty()) {
            out = list[0];
            return true;
        }
    }
    err = "随机调台失败，请检查网络";
    return false;
}

std::vector<std::string> resolveGlobalUrls(const GlobalStation& gs) {
    struct StreamItem {
        std::string url, codec;
        int br = 0;
        bool hls = false, https = false, ok = true;
    };
    std::vector<StreamItem> items;
    if (!gs.urlResolved.empty()) {
        StreamItem it;
        it.url = gs.urlResolved;
        it.codec = gs.codec;
        it.br = gs.bitrate;
        it.hls = gs.hls;
        it.https = util::startsWith(util::lower(it.url), "https://");
        items.push_back(it);
    }
    if (gs.source == "rd" && !gs.id.empty()) {
        auto r = http::get(std::string(kRdBase) + "/api/stations/" + util::urlEncode(gs.id), jsonHeaders(), 8000);
        if (r.ok) {
            json::Value root;
            if (json::parse(r.body, root)) {
                const json::Value* arr = root.find("streams");
                if (arr && arr->isArray()) {
                    for (const auto& v : arr->arr) {
                        if (!v.isObject()) continue;
                        StreamItem it;
                        it.url = v.str("url");
                        if (!util::isHttpUrl(it.url)) continue;
                        it.codec = v.str("codec");
                        it.br = (int)v.integer("br", 0);
                        it.hls = v.flag("hls", false);
                        it.https = v.flag("https", util::startsWith(util::lower(it.url), "https://"));
                        it.ok = v.flag("ok", true);
                        items.push_back(it);
                    }
                }
            }
        }
    }
    auto codecRank = [](const std::string& codec) {
        std::string c = util::upper(util::trim(codec));
        if (c == "MP3") return 0;
        if (c == "AAC" || c == "AAC+") return 1;
        if (c == "OGG") return 2;
        if (c == "HLS") return 3;
        return 4;
    };
    std::stable_sort(items.begin(), items.end(), [&](const StreamItem& a, const StreamItem& b) {
        if (a.ok != b.ok) return a.ok;
        if (a.https != b.https) return a.https;
        if (a.hls != b.hls) return !a.hls;
        if (a.br != b.br) return a.br > b.br;
        return codecRank(a.codec) < codecRank(b.codec);
    });
    std::vector<std::string> out;
    for (auto& it : items) {
        if (std::find(out.begin(), out.end(), it.url) == out.end()) out.push_back(it.url);
        if (out.size() >= 16) break;
    }
    return out;
}

const std::vector<GenreChip>& genreChips() {
    static const std::vector<GenreChip> chips = {
        {"", "全部"},
        {"news", "新闻"},
        {"music", "音乐"},
        {"pop", "流行"},
        {"rock", "摇滚"},
        {"jazz", "爵士"},
        {"classical", "古典"},
        {"oldies", "怀旧"},
        {"sports", "体育"},
        {"talk", "谈话"},
        {"culture", "文化"},
    };
    return chips;
}

} // namespace core
