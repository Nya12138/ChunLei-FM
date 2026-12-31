#pragma once

#include <string>
#include <vector>
#include <map>
#include <functional>
#include <cstddef>

#include <curl/curl.h>

namespace http {

void globalInit();

struct HttpResponse {
    bool ok = false;
    long status = 0;
    std::string body;
    std::map<std::string, std::string> headers; // key 小写
    std::string error;
};

std::string headerValue(const HttpResponse& r, const std::string& name);

// 同步请求（阻塞当前线程）
HttpResponse request(const std::string& url,
                     const std::string& method = "GET",
                     const std::string& body = "",
                     const std::vector<std::string>& headers = {},
                     long timeoutMs = 8000,
                     size_t maxResponseBytes = 8 * 1024 * 1024);

HttpResponse get(const std::string& url, const std::vector<std::string>& headers = {}, long timeoutMs = 8000,
                 size_t maxResponseBytes = 8 * 1024 * 1024);

HttpResponse postForm(const std::string& url, const std::string& formBody, const std::vector<std::string>& headers = {},
                      long timeoutMs = 8000, size_t maxResponseBytes = 8 * 1024 * 1024);

// 流式连接（用于直播音频流）：curl multi 泵 + 暂停背压
class CurlStream {
public:
    CurlStream() = default;
    ~CurlStream();
    CurlStream(const CurlStream&) = delete;
    CurlStream& operator=(const CurlStream&) = delete;

    bool open(const std::string& url, const std::vector<std::string>& headers = {}, std::string* err = nullptr);
    void close();

    // 泵一次网络 I/O，最多等待 timeoutMs；返回 false 表示连接已结束（正常或失败）
    bool pump(int timeoutMs);

    bool finished() const { return finished_; }
    bool failed() const { return failed_; }
    const std::string& error() const { return error_; }
    long status() const { return status_; }
    const std::map<std::string, std::string>& headers() const { return headers_; }
    std::string header(const std::string& k) const;
    int icyMetaint() const { return icyMetaint_; }
    const std::string& icyName() const { return icyName_; }

    // 未消费数据
    const char* data() const { return buf_.data() + off_; }
    size_t avail() const { return buf_.size() - off_; }
    void consume(size_t n);

private:
    CURLM* multi_ = nullptr;
    CURL* easy_ = nullptr;
    curl_slist* hdrList_ = nullptr;
    std::string buf_;
    size_t off_ = 0;
    bool finished_ = false;
    bool failed_ = false;
    bool paused_ = false;
    long status_ = 0;
    std::map<std::string, std::string> headers_;
    int icyMetaint_ = 0;
    std::string icyName_;
    std::string error_;

    static size_t writeCb(char* ptr, size_t size, size_t nmemb, void* userdata);
    static size_t headerCb(char* buffer, size_t size, size_t nitems, void* userdata);
    void onHeaderLine(const std::string& line);
};

// ICY 元数据剥离（Icy-MetaData:1 时音频流每 metaint 字节插入一段元数据）
class IcySplitter {
public:
    void setMetaint(int metaint);
    int metaint() const { return metaint_; }
    void feed(const char* p, size_t n, std::string& audioOut, const std::function<void(const std::string&)>& onMeta);

private:
    int metaint_ = 0;
    size_t audioCount_ = 0;
    int state_ = 0; // 0=音频 1=读长度 2=读元数据
    int metaRemain_ = 0;
    std::string meta_;
};

// 从 ICY 元数据块中提取 StreamTitle
std::string parseStreamTitle(const std::string& meta);

} // namespace http
