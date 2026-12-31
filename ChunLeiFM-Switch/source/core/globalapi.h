#pragma once

#include <string>
#include <vector>

namespace core {

struct GlobalStation {
    std::string id;
    std::string source;       // "rd"（RoamDial）或 "rb"（Radio Browser）
    std::string name;
    std::string country;
    std::string countryCode;
    std::string city;
    std::string tags;
    std::string genre;
    std::string language;
    std::string codec;
    std::string frequency;
    std::string favicon;
    std::string urlResolved;  // Radio Browser 直接给出
    int bitrate = 0;
    bool hls = false;
    bool healthOk = false;
};

struct GlobalSearchResult {
    std::vector<GlobalStation> list;
    std::string note;
    bool usedFallback = false;
};

// 主源 RoamDial；主源失败或无结果时切备用源 Radio Browser
GlobalSearchResult globalSearch(const std::string& query, const std::string& genre, const std::string& country);

// 随机调台（优先 RoamDial，失败切 Radio Browser）
bool globalRandom(const std::string& genre, GlobalStation& out, std::string& err);

// 解析出可播放线路（RoamDial 走 /api/stations/{id} 的 streams[]；RB 用 url_resolved）
std::vector<std::string> resolveGlobalUrls(const GlobalStation& gs);

// 全球分类（对应 RoamDial genre / RB tag）
struct GenreChip {
    const char* key;
    const char* label;
};
const std::vector<GenreChip>& genreChips();

} // namespace core
