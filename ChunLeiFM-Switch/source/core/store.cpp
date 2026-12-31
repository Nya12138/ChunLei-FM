#include "store.h"
#include <algorithm>
#include "util.h"
#include "json.h"
#include "common.h"

namespace core {

namespace {

const char* kStatePath = "sdmc:/switch/ChunLeiFM/state.json";

json::Value stationToJson(const Station& s) {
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
    o.set("countryCode", json::Value::makeString(s.countryCode));
    o.set("codec", json::Value::makeString(s.codec));
    o.set("bitrate", json::Value::makeNumber((double)s.bitrate));
    o.set("tags", json::Value::makeString(s.tags));
    return o;
}

Station stationFromJson(const json::Value& o) {
    Station s;
    s.id = o.str("id");
    s.name = o.str("name");
    s.province = o.str("province");
    s.city = o.str("city");
    s.category = o.str("category");
    s.subtitle = o.str("subtitle");
    s.freq = o.str("freq");
    s.kind = (StationKind)(int)o.integer("kind", 2);
    s.playId = o.str("playId");
    s.url = o.str("url");
    s.countryCode = o.str("countryCode");
    s.codec = o.str("codec");
    s.bitrate = (int)o.integer("bitrate", 0);
    s.tags = o.str("tags");
    return s;
}

json::Value stationsToArray(const std::vector<Station>& v) {
    json::Value a = json::Value::makeArray();
    for (const auto& s : v) a.push(stationToJson(s));
    return a;
}

void arrayToStations(const json::Value* a, std::vector<Station>& out, size_t limit) {
    out.clear();
    if (!a || !a->isArray()) return;
    for (const auto& o : a->arr) {
        if (!o.isObject()) continue;
        Station s = stationFromJson(o);
        if (s.id.empty() || s.name.empty()) continue;
        out.push_back(s);
        if (out.size() >= limit) break;
    }
}

} // namespace

bool AppState::load() {
    std::string text;
    if (!util::readFile(kStatePath, text)) return false;
    json::Value root;
    if (!json::parse(text, root) || !root.isObject()) return false;
    std::string th = root.str("theme");
    if (!th.empty()) theme = th;
    volume = (int)root.integer("volume", 75);
    if (volume < 0) volume = 0;
    if (volume > 100) volume = 100;
    arrayToStations(root.find("favorites"), favorites, 2000);
    arrayToStations(root.find("recents"), recents, 20);
    arrayToStations(root.find("custom"), custom, 200);
    return true;
}

bool AppState::save() const {
    json::Value root = json::Value::makeObject();
    root.set("theme", json::Value::makeString(theme));
    root.set("volume", json::Value::makeNumber((double)volume));
    root.set("favorites", stationsToArray(favorites));
    root.set("recents", stationsToArray(recents));
    root.set("custom", stationsToArray(custom));
    return util::writeFileAtomic(kStatePath, root.dump());
}

bool AppState::isFavorite(const std::string& id) const {
    for (const auto& s : favorites) {
        if (s.id == id) return true;
    }
    return false;
}

void AppState::addFavorite(const Station& st) {
    if (isFavorite(st.id)) return;
    favorites.insert(favorites.begin(), st);
}

void AppState::removeFavorite(const std::string& id) {
    favorites.erase(std::remove_if(favorites.begin(), favorites.end(),
                                   [&](const Station& s) { return s.id == id; }),
                    favorites.end());
}

void AppState::toggleFavorite(const Station& st) {
    if (isFavorite(st.id)) {
        removeFavorite(st.id);
    } else {
        addFavorite(st);
    }
    save();
}

void AppState::pushRecent(const Station& st) {
    recents.erase(std::remove_if(recents.begin(), recents.end(),
                                 [&](const Station& s) { return s.id == st.id; }),
                  recents.end());
    recents.insert(recents.begin(), st);
    if (recents.size() > 20) recents.resize(20);
    save();
}

bool AppState::addCustom(const Station& st) {
    for (const auto& s : custom) {
        if (s.id == st.id) return false;
    }
    custom.push_back(st);
    return true;
}

void AppState::removeCustom(const std::string& id) {
    custom.erase(std::remove_if(custom.begin(), custom.end(),
                                [&](const Station& s) { return s.id == id; }),
                 custom.end());
    removeFavorite(id);
    save();
}

} // namespace core
