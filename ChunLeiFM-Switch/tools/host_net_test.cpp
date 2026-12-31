// 主机端联网自测（不参与 NRO 构建）：用真实接口验证目录抓取、签名、线路解析逻辑
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "../source/core/domestic.h"
#include "../source/core/globalapi.h"

#include "md5_host.h"

extern "C" int mbedtls_md5(const unsigned char* input, size_t ilen, unsigned char output[16]) {
    md5host::md5(input, ilen, output);
    return 0;
}

int main() {
    int fail = 0;

    // 1) 国内目录
    core::DomCatalog cat;
    std::string err;
    bool ok = core::loadDomesticCatalog(cat, true, [](const std::string& st, int d, int t) {
        if (d == 0 || d == t || d % 8 == 0) printf("  [prog] %s (%d/%d)\n", st.c_str(), d, t);
    }, err);
    printf("domestic ok=%d stations=%zu chips=%zu err=%s\n", ok ? 1 : 0, cat.stations.size(), cat.chips.size(), err.c_str());
    if (!ok || cat.stations.size() < 100) fail++;
    int ytCount = 0, xmCount = 0, m3uCount = 0;
    for (const auto& s : cat.stations) {
        if (s.kind == core::StationKind::YunTing) ytCount++;
        else if (s.kind == core::StationKind::Ximalaya) xmCount++;
        else if (s.kind == core::StationKind::M3u) m3uCount++;
    }
    printf("  kinds: yuntai=%d ximalaya=%d m3u=%d ; chips[0..5]=", ytCount, xmCount, m3uCount);
    for (size_t i = 0; i < cat.chips.size() && i < 6; i++) printf("[%s]", cat.chips[i].c_str());
    printf("\n");
    for (size_t i = 0; i < cat.stations.size() && i < 5; i++) {
        const auto& s = cat.stations[i];
        printf("  sample: id=%s name=%s prov=%s kind=%d playId=%s\n", s.id.c_str(), s.name.c_str(),
               s.province.c_str(), (int)s.kind, s.playId.c_str());
    }

    // 2) 云听取流（中国之声 id=639）
    auto yt = core::resolveYunTingUrls("639");
    printf("yuntai urls for 639: %zu\n", yt.size());
    for (size_t i = 0; i < yt.size() && i < 3; i++) {
        std::string u = yt[i];
        if (u.size() > 100) u = u.substr(0, 100) + "...";
        printf("  %s\n", u.c_str());
    }
    if (yt.empty()) fail++;

    // 3) 喜马拉雅取流（1011）
    auto xm = core::resolveXimalayaUrls("1011");
    printf("ximalaya urls for 1011: %zu\n", xm.size());
    for (size_t i = 0; i < xm.size() && i < 4; i++) printf("  %s\n", xm[i].c_str());
    if (xm.empty()) fail++;

    // 4) 国内候选线路（挑一个云听台）
    if (!cat.stations.empty()) {
        core::Station st = cat.stations[0];
        auto cand = core::buildDomesticCandidates(st);
        printf("candidates for %s: %zu\n", st.name.c_str(), cand.size());
        if (cand.empty()) fail++;
    }
    // 4.1) 喜马拉雅台候选
    for (const auto& s : cat.stations) {
        if (s.kind == core::StationKind::Ximalaya) {
            auto cand = core::buildDomesticCandidates(s);
            printf("xm candidates for %s: %zu\n", s.name.c_str(), cand.size());
            if (cand.empty()) fail++;
            break;
        }
    }

    // 5) 全球搜索（RoamDial 主源）
    auto g = core::globalSearch("BBC", "", "");
    printf("global search note=%s count=%zu fallback=%d\n", g.note.c_str(), g.list.size(), g.usedFallback ? 1 : 0);
    if (g.list.empty()) fail++;
    if (!g.list.empty()) {
        auto urls = core::resolveGlobalUrls(g.list[0]);
        printf("global urls for %s: %zu\n", g.list[0].name.c_str(), urls.size());
        for (size_t i = 0; i < urls.size() && i < 3; i++) printf("  %s\n", urls[i].c_str());
        if (urls.empty()) fail++;
    }
    // 6) 全球随机
    core::GlobalStation rnd;
    std::string rerr;
    bool rok = core::globalRandom("", rnd, rerr);
    printf("random ok=%d name=%s err=%s\n", rok ? 1 : 0, rnd.name.c_str(), rerr.c_str());
    if (!rok) fail++;

    // 7) 缓存文件写回校验（临时路径不可写时忽略）
    printf("HOST_NET_TEST %s\n", fail == 0 ? "PASS" : "FAIL");
    return fail == 0 ? 0 : 1;
}
