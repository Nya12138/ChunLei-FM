#pragma once

#include <string>
#include <vector>
#include <functional>
#include "stations.h"

namespace core {

// 国内电台目录（云听签名网关 + radio.m3u + 喜马拉雅直播，24h 磁盘缓存）
struct DomCatalog {
    bool loaded = false;
    bool loading = false;
    int progress = 0;
    int total = 0;
    std::string status;                 // 进度文案
    std::vector<Station> stations;      // 合并去重后的电台
    std::vector<std::string> chips;     // 芯片：全部 / 各省 / 央广 / 喜马拉雅
};

using ProgressFn = std::function<void(const std::string& status, int done, int total)>;

// 阻塞加载（建议在工作线程里调用）。forceRefresh=true 时忽略磁盘缓存强制重新抓取。
bool loadDomesticCatalog(DomCatalog& out, bool forceRefresh, const ProgressFn& progress, std::string& err);

// 播放地址解析（阻塞，需在工作线程调用）
std::vector<std::string> resolveYunTingUrls(const std::string& contentId);
std::vector<std::string> resolveXimalayaUrls(const std::string& radioId);

// 国内台 → 候选线路（已去重、最多 16 条）
std::vector<std::string> buildDomesticCandidates(const Station& st);

// 工具：解析「名称,链接」/「名称 链接」/纯链接
bool parseLinkLine(const std::string& line, std::string& nameOut, std::string& urlOut);

} // namespace core
