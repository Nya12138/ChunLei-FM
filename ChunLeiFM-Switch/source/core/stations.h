#pragma once

#include <string>
#include <vector>

namespace core {

enum class StationKind {
    YunTing = 0,          // 云听签名网关目录（yt-<contentId>）
    Ximalaya = 1,         // 喜马拉雅直播（xm-<radioId>）
    M3u = 2,              // radio.m3u 里的直连电台
    GlobalRoamDial = 3,   // 全球 · RoamDial
    GlobalRadioBrowser = 4, // 全球 · Radio Browser
    Custom = 5,           // 用户自定义链接
};

struct Station {
    std::string id;         // 持久化唯一键
    std::string name;
    std::string province;   // 国内省名 / 国内芯片名 / 国外国家名
    std::string city;
    std::string category;   // 分类 / 标签
    std::string subtitle;   // 副标题（地市名/国家码等）
    std::string freq;
    StationKind kind = StationKind::M3u;
    std::string playId;     // yuntai contentId / ximalaya radioId / roamdial id / rb uuid
    std::string url;        // 直链（m3u / 自定义 / RB / 兜底）
    std::string countryCode;
    std::string codec;
    int bitrate = 0;
    std::string tags;
};

inline const char* kindEmblem(StationKind kind) {
    switch (kind) {
        case StationKind::YunTing: return "云听";
        case StationKind::Ximalaya: return "喜马拉雅";
        case StationKind::M3u: return "直连";
        case StationKind::GlobalRoamDial: return "全球";
        case StationKind::GlobalRadioBrowser: return "全球";
        case StationKind::Custom: return "自定义";
    }
    return "";
}

inline bool isDomesticKind(StationKind kind) {
    return kind == StationKind::YunTing || kind == StationKind::Ximalaya || kind == StationKind::M3u;
}

} // namespace core
