#include "util.h"

#include <mbedtls/md5.h>
#include <sys/stat.h>
#include <cstdio>
#include <cstring>
#include <cctype>
#include <fstream>
#include <sstream>
#include <algorithm>
#include <chrono>

namespace util {

std::string trim(const std::string& s) {
    size_t a = 0, b = s.size();
    while (a < b && (unsigned char)s[a] <= ' ') a++;
    while (b > a && (unsigned char)s[b - 1] <= ' ') b--;
    return s.substr(a, b - a);
}

std::string lower(std::string s) {
    for (auto& c : s) if (c >= 'A' && c <= 'Z') c = (char)(c - 'A' + 'a');
    return s;
}

std::string upper(std::string s) {
    for (auto& c : s) if (c >= 'a' && c <= 'z') c = (char)(c - 'a' + 'A');
    return s;
}

bool startsWith(const std::string& s, const std::string& prefix) {
    return s.size() >= prefix.size() && s.compare(0, prefix.size(), prefix) == 0;
}

bool endsWith(const std::string& s, const std::string& suffix) {
    return s.size() >= suffix.size() && s.compare(s.size() - suffix.size(), suffix.size(), suffix) == 0;
}

bool contains(const std::string& s, const std::string& needle) {
    return s.find(needle) != std::string::npos;
}

std::string replaceAll(std::string s, const std::string& from, const std::string& to) {
    if (from.empty()) return s;
    size_t pos = 0;
    while ((pos = s.find(from, pos)) != std::string::npos) {
        s.replace(pos, from.size(), to);
        pos += to.size();
    }
    return s;
}

std::vector<std::string> split(const std::string& s, char sep) {
    std::vector<std::string> out;
    size_t start = 0;
    while (true) {
        size_t p = s.find(sep, start);
        if (p == std::string::npos) {
            out.push_back(s.substr(start));
            break;
        }
        out.push_back(s.substr(start, p - start));
        start = p + 1;
    }
    return out;
}

std::string join(const std::vector<std::string>& v, const std::string& sep) {
    std::string out;
    for (size_t i = 0; i < v.size(); i++) {
        if (i) out += sep;
        out += v[i];
    }
    return out;
}

std::string urlEncode(const std::string& s) {
    static const char* hex = "0123456789ABCDEF";
    std::string out;
    out.reserve(s.size() * 3);
    for (unsigned char c : s) {
        if (isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') {
            out.push_back((char)c);
        } else {
            out.push_back('%');
            out.push_back(hex[c >> 4]);
            out.push_back(hex[c & 15]);
        }
    }
    return out;
}

std::string urlDecode(const std::string& s) {
    auto hexv = [](char c) -> int {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    };
    std::string out;
    out.reserve(s.size());
    for (size_t i = 0; i < s.size(); i++) {
        char c = s[i];
        if (c == '%' && i + 2 < s.size() && hexv(s[i + 1]) >= 0 && hexv(s[i + 2]) >= 0) {
            out.push_back((char)(hexv(s[i + 1]) * 16 + hexv(s[i + 2])));
            i += 2;
        } else if (c == '+') {
            out.push_back(' ');
        } else {
            out.push_back(c);
        }
    }
    return out;
}

static std::string normalizePath(const std::string& path) {
    // 规范化 /./ 与 /../（只处理路径部分，查询串保留在更外层）
    std::vector<std::string> segs = split(path, '/');
    std::vector<std::string> out;
    for (const auto& seg : segs) {
        if (seg == "." || seg.empty()) continue;
        if (seg == "..") {
            if (!out.empty()) out.pop_back();
            continue;
        }
        out.push_back(seg);
    }
    std::string r;
    for (const auto& s : out) {
        r += "/";
        r += s;
    }
    if (r.empty()) r = "/";
    return r;
}

std::string baseDirOf(const std::string& url) {
    std::string u = url;
    size_t q = u.find_first_of("?#");
    if (q != std::string::npos) u = u.substr(0, q);
    size_t p = u.rfind('/');
    if (p == std::string::npos) return u + "/";
    return u.substr(0, p + 1);
}

std::string hostOf(const std::string& url) {
    size_t p = url.find("://");
    if (p == std::string::npos) return "";
    size_t a = p + 3;
    size_t b = url.find_first_of("/?#", a);
    std::string hp = url.substr(a, b == std::string::npos ? std::string::npos : b - a);
    size_t c = hp.find(':');
    if (c != std::string::npos) hp = hp.substr(0, c);
    return lower(hp);
}

bool isHttpUrl(const std::string& s) {
    std::string l = lower(s);
    return startsWith(l, "http://") || startsWith(l, "https://");
}

std::string urlResolve(const std::string& base, const std::string& relRaw) {
    std::string rel = trim(relRaw);
    if (rel.empty()) return "";
    if (isHttpUrl(rel)) return rel;
    size_t schemePos = base.find("://");
    if (schemePos == std::string::npos) return rel;
    std::string scheme = base.substr(0, schemePos + 3); // "http://"
    size_t authStart = schemePos + 3;
    size_t authEnd = base.find_first_of("/?#", authStart);
    std::string auth = base.substr(authStart, authEnd == std::string::npos ? std::string::npos : authEnd - authStart);
    if (startsWith(rel, "//")) return scheme + rel.substr(2);
    if (rel[0] == '/') {
        size_t q = rel.find_first_of("?#");
        std::string path = q == std::string::npos ? rel : rel.substr(0, q);
        std::string tail = q == std::string::npos ? "" : rel.substr(q);
        return scheme + auth + normalizePath(path) + tail;
    }
    std::string dir = baseDirOf(base);
    // 拆出目录路径（不含 scheme+auth）
    size_t dirPathStart = dir.find('/', authStart);
    std::string dirPath = dirPathStart == std::string::npos ? "/" : dir.substr(dirPathStart);
    size_t q = rel.find_first_of("?#");
    std::string relPath = q == std::string::npos ? rel : rel.substr(0, q);
    std::string tail = q == std::string::npos ? "" : rel.substr(q);
    return scheme + auth + normalizePath(dirPath + relPath) + tail;
}

std::string queryParam(const std::string& url, const std::string& key) {
    size_t q = url.find('?');
    if (q == std::string::npos) return "";
    std::string qs = url.substr(q + 1);
    size_t h = qs.find('#');
    if (h != std::string::npos) qs = qs.substr(0, h);
    for (const auto& kv : split(qs, '&')) {
        size_t e = kv.find('=');
        std::string k = e == std::string::npos ? kv : kv.substr(0, e);
        std::string v = e == std::string::npos ? "" : kv.substr(e + 1);
        if (urlDecode(k) == key) return urlDecode(v);
    }
    return "";
}

std::string md5HexUpper(const std::string& data) {
    unsigned char digest[16];
    mbedtls_md5((const unsigned char*)data.data(), data.size(), digest);
    static const char* hex = "0123456789ABCDEF";
    std::string out;
    out.reserve(32);
    for (int i = 0; i < 16; i++) {
        out.push_back(hex[digest[i] >> 4]);
        out.push_back(hex[digest[i] & 15]);
    }
    return out;
}

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

std::string fmtClock(int seconds) {
    if (seconds < 0) seconds = 0;
    char buf[32];
    snprintf(buf, sizeof(buf), "%02d:%02d", seconds / 60, seconds % 60);
    return buf;
}

std::string utf8Substr(const std::string& s, int maxBytes) {
    if (maxBytes <= 0) return "";
    if ((int)s.size() <= maxBytes) return s;
    int n = maxBytes;
    // 回退到字符起始字节（10xxxxxx 为延续字节）
    while (n > 0 && ((unsigned char)s[n] & 0xC0) == 0x80) n--;
    return s.substr(0, n);
}

void ensureDir(const std::string& path) {
    // 逐级 mkdir，兼容 "sdmc:/switch/ChunLeiFM/cache"
    for (size_t i = 1; i < path.size(); i++) {
        if (path[i] == '/' || path[i] == '\\') {
            std::string sub = path.substr(0, i);
            // 只对带盘符/设备前缀（如 sdmc:/switch）的路径逐级创建，跳过 "sdmc" 这类伪目录
            if (!sub.empty() && !endsWith(sub, ":") && sub.find(':') != std::string::npos) {
                mkdir(sub.c_str(), 0777);
            }
        }
    }
    mkdir(path.c_str(), 0777);
}

bool readFile(const std::string& path, std::string& out) {
    std::ifstream f(path, std::ios::binary);
    if (!f.good()) return false;
    std::ostringstream ss;
    ss << f.rdbuf();
    out = ss.str();
    return true;
}

bool writeFileAtomic(const std::string& path, const std::string& data) {
    // 去掉文件名部分以确保目录存在
    size_t p = path.rfind('/');
    if (p != std::string::npos) ensureDir(path.substr(0, p));
    std::string tmp = path + ".tmp";
    {
        std::ofstream f(tmp, std::ios::binary | std::ios::trunc);
        if (!f.good()) return false;
        f.write(data.data(), (std::streamsize)data.size());
        if (!f.good()) return false;
    }
    std::remove(path.c_str());
    if (std::rename(tmp.c_str(), path.c_str()) != 0) {
        std::remove(tmp.c_str());
        return false;
    }
    return true;
}

bool fileExists(const std::string& path) {
    struct stat st;
    return stat(path.c_str(), &st) == 0;
}

long long fileMtimeMs(const std::string& path) {
    struct stat st;
    if (stat(path.c_str(), &st) != 0) return 0;
    return (long long)st.st_mtime * 1000LL;
}

} // namespace util
