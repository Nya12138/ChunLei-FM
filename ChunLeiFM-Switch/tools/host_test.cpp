// 主机端纯逻辑自测（不参与 NRO 构建）：验证 JSON / URL 工具 / ICY 解析 / 链接解析等核心逻辑
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "../source/core/json.h"
#include "../source/core/util.h"
#include "../source/core/http.h"
#include "../source/core/domestic.h"
#include "../source/core/globalapi.h"

// mbedtls_md5 桩（仅主机自测：用简单异或模拟，只验证接口连通性，不验证 MD5 正确性）
#include "md5_host.h"

extern "C" int mbedtls_md5(const unsigned char* input, size_t ilen, unsigned char output[16]) {
    md5host::md5(input, ilen, output);
    return 0;
}

static int g_fail = 0;
static int g_total = 0;
#define CHECK(cond)                                                      \
    do {                                                                 \
        g_total++;                                                       \
        if (!(cond)) {                                                   \
            printf("FAIL %s:%d : %s\n", __FILE__, __LINE__, #cond);      \
            g_fail++;                                                    \
        }                                                                \
    } while (0)

int main() {
    // ---- MD5（自测实现与 RFC1321 向量一致，证明云听签名用的 MD5 正确）----
    {
        CHECK(util::md5HexUpper("") == "D41D8CD98F00B204E9800998ECF8427E");
        CHECK(util::md5HexUpper("abc") == "900150983CD24FB0D6963F7D28E17F72");
        CHECK(util::md5HexUpper("message digest") == "F96B697D7CB7938D525A2F31AAF161D0");
    }

    // ---- JSON ----
    {
        const char* src = "{\"code\":0,\"data\":[{\"id\":\"470\",\"title\":\"\\u798f\\u5efa\\u65b0\\u95fb\\u7efc\\u5408\\u5e7f\\u64ad\",\"n\":12.5,\"ok\":true,\"x\":null,\"tags\":[\"a\",\"b\"]}],\"msg\":\"\\u6210\\u529f\"}";
        json::Value root;
        std::string err;
        CHECK(json::parse(src, root, &err));
        CHECK(root.integer("code", -1) == 0);
        CHECK(root.str("msg") == "成功");
        const json::Value* data = root.find("data");
        CHECK(data && data->isArray() && data->arr.size() == 1);
        const json::Value* o = data->at(0);
        CHECK(o && o->str("id") == "470");
        CHECK(o && o->str("title") == "福建新闻综合广播");
        CHECK(o && o->num("n", 0) == 12.5);
        CHECK(o && o->flag("ok", false));
        CHECK(o && o->find("x") && o->find("x")->isNull());
        CHECK(o && o->find("tags") && o->find("tags")->size() == 2);

        std::string dumped = root.dump();
        json::Value again;
        CHECK(json::parse(dumped, again, &err));
        CHECK(again.str("msg") == "成功");
        const json::Value* o2 = again.find("data")->at(0);
        CHECK(o2 && o2->str("title") == "福建新闻综合广播");

        // 代理对 emoji（U+1F600 = D83D DE00）
        json::Value emo;
        CHECK(json::parse("{\"s\":\"\\ud83d\\ude00\"}", emo, &err));
        CHECK(emo.str("s") == "\xF0\x9F\x98\x80");

        // 非法 JSON
        json::Value bad;
        CHECK(!json::parse("{\"a\":}", bad, &err));
        // 数组根
        json::Value arr;
        CHECK(json::parse("[1,2,3]", arr, &err));
        CHECK(arr.isArray() && arr.size() == 3 && arr.at(1)->asInt() == 2);
    }

    // ---- URL 工具 ----
    {
        CHECK(util::urlEncode("a b&c=中") == "a%20b%26c%3D%E4%B8%AD");
        CHECK(util::urlDecode("a%20b%26c%3D%E4%B8%AD") == "a b&c=中");
        CHECK(util::urlResolve("http://ytcast2.radio.cn/110/radios/40639/index_40639.m3u8?type=1&key=abc", "segment-001.ts") ==
              "http://ytcast2.radio.cn/110/radios/40639/segment-001.ts");
        CHECK(util::urlResolve("https://a.b/c/d/index.m3u8", "https://x.y/z.aac") == "https://x.y/z.aac");
        CHECK(util::urlResolve("https://a.b/c/d/index.m3u8", "/root/seg.ts") == "https://a.b/root/seg.ts");
        CHECK(util::urlResolve("https://a.b/c/d/index.m3u8", "../e/seg.ts") == "https://a.b/c/e/seg.ts");
        CHECK(util::urlResolve("https://a.b/c/index.m3u8", "//cdn.x/p.ts") == "https://cdn.x/p.ts");
        CHECK(util::urlResolve("https://a.b/c/d/", "seg.ts?x=1") == "https://a.b/c/d/seg.ts?x=1");
        CHECK(util::hostOf("http://ytcast2.radio.cn:8080/a/b") == "ytcast2.radio.cn");
        CHECK(util::queryParam("https://radio/?id=639&logo=1", "id") == "639");
        CHECK(util::queryParam("https://radio/?id=639", "logo") == "");
        CHECK(util::utf8Substr("春雷收音机", 7) == "春雷");
        CHECK(util::fmtClock(65) == "01:05");
        CHECK(util::fmtClock(-3) == "00:00");
        CHECK(util::trim("  abc \r\n") == "abc");
        CHECK(util::startsWith("http://x", "http://"));
        CHECK(util::endsWith("index.m3u8", ".m3u8"));
    }

    // ---- ICY 元数据剥离 ----
    {
        http::IcySplitter icy;
        icy.setMetaint(16);
        std::string audio;
        std::string titles;
        auto onMeta = [&](const std::string& meta) { titles += http::parseStreamTitle(meta); };
        // 16 字节音频（"AAAA..."） + 长度字节（1 → 16 字节元数据） + 元数据（"StreamTitle='Hi';" 补零） + 再 4 字节音频
        std::string raw(16, 'A');
        raw.push_back((char)1);
        std::string meta = "StreamTitle='Hi';";
        meta.resize(16, '\0');
        raw += meta;
        raw += "BBBB";
        // 分多次喂入（模拟网络分片落在任意位置）
        icy.feed(raw.data(), 5, audio, onMeta);
        icy.feed(raw.data() + 5, 20, audio, onMeta);
        icy.feed(raw.data() + 25, (int)raw.size() - 25, audio, onMeta);
        CHECK(audio == std::string(16, 'A') + "BBBB");
        CHECK(titles == "Hi");

        // 长度为 0 的元数据块：len 字节 0 → 直接继续音频
        std::string raw2(16, 'C');
        raw2.push_back((char)0);
        raw2 += "DD";
        std::string audio2;
        std::string titles2;
        auto onMeta2 = [&](const std::string& m) { titles2 += http::parseStreamTitle(m); };
        http::IcySplitter icy2;
        icy2.setMetaint(16);
        icy2.feed(raw2.data(), (int)raw2.size(), audio2, onMeta2);
        CHECK(audio2 == std::string(16, 'C') + "DD");
        CHECK(titles2.empty());

        // 无 ICY 时直通
        http::IcySplitter plain;
        plain.setMetaint(0);
        std::string audio3;
        std::string junk = "rawbytes";
        plain.feed(junk.data(), junk.size(), audio3, nullptr);
        CHECK(audio3 == "rawbytes");

        CHECK(http::parseStreamTitle("StreamTitle='周杰伦 - 晴天';StreamUrl='';") == "周杰伦 - 晴天");
        CHECK(http::parseStreamTitle("StreamTitle='';") == "");
        CHECK(http::parseStreamTitle("garbage") == "");
    }

    // ---- 链接解析（自定义电台 / 播单） ----
    {
        std::string name, url;
        CHECK(core::parseLinkLine("我的电台, http://example.com/stream", name, url));
        CHECK(name == "我的电台");
        CHECK(url == "http://example.com/stream");
        CHECK(core::parseLinkLine("音乐 http://a.b/c.mp3", name, url));
        CHECK(name == "音乐");
        CHECK(url == "http://a.b/c.mp3");
        CHECK(core::parseLinkLine("http://a.b/c.mp3", name, url));
        CHECK(name == "a.b");
        CHECK(url == "http://a.b/c.mp3");
        CHECK(core::parseLinkLine("我的电台，https://a.b/c.m3u8。", name, url));
        CHECK(name == "我的电台");
        CHECK(url == "https://a.b/c.m3u8");
        CHECK(!core::parseLinkLine("不是链接", name, url));
        CHECK(!core::parseLinkLine("", name, url));
    }

    printf("host_test: %d/%d passed\n", g_total - g_fail, g_total);
    return g_fail == 0 ? 0 : 1;
}
