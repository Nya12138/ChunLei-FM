#pragma once

#include <string>
#include <vector>
#include <cstdint>

namespace util {

std::string trim(const std::string& s);
std::string lower(std::string s);
std::string upper(std::string s);
bool startsWith(const std::string& s, const std::string& prefix);
bool endsWith(const std::string& s, const std::string& suffix);
bool contains(const std::string& s, const std::string& needle);
std::string replaceAll(std::string s, const std::string& from, const std::string& to);
std::vector<std::string> split(const std::string& s, char sep);
std::string join(const std::vector<std::string>& v, const std::string& sep);

// URL 工具
std::string urlEncode(const std::string& s);
std::string urlDecode(const std::string& s);
std::string urlResolve(const std::string& base, const std::string& rel);
std::string hostOf(const std::string& url);
std::string baseDirOf(const std::string& url);
bool isHttpUrl(const std::string& s);
std::string queryParam(const std::string& url, const std::string& key);

// 加密
std::string md5HexUpper(const std::string& data);

// 时间
int64_t nowMs();              // 稳态时钟毫秒（单调递增）
std::string fmtClock(int seconds); // mm:ss

// 字符截断（按 UTF-8 字节截断，不截断半个字符）
std::string utf8Substr(const std::string& s, int maxBytes);

// 文件（sdmc:）
void ensureDir(const std::string& path);
bool readFile(const std::string& path, std::string& out);
bool writeFileAtomic(const std::string& path, const std::string& data);
bool fileExists(const std::string& path);
long long fileMtimeMs(const std::string& path);

} // namespace util
