#include "http.h"

#include <curl/curl.h>
#include <mutex>
#include <cstdlib>
#include <cstring>
#include <cctype>

namespace http {

static const char* kUserAgent = "ChunleiRadio/1.0 (Switch)";

void globalInit() {
    static std::once_flag once;
    std::call_once(once, []() { curl_global_init(CURL_GLOBAL_DEFAULT); });
}

std::string headerValue(const HttpResponse& r, const std::string& name) {
    auto it = r.headers.find(name);
    return it == r.headers.end() ? "" : it->second;
}

namespace {

struct SyncContext {
    HttpResponse* resp;
    size_t maxBytes;
    bool overflow = false;
};

size_t syncWriteCb(char* ptr, size_t size, size_t nmemb, void* userdata) {
    SyncContext* ctx = (SyncContext*)userdata;
    size_t n = size * nmemb;
    if (ctx->resp->body.size() + n > ctx->maxBytes) {
        ctx->overflow = true;
        return 0; // 中止
    }
    ctx->resp->body.append(ptr, n);
    return n;
}

size_t syncHeaderCb(char* buffer, size_t size, size_t nitems, void* userdata) {
    SyncContext* ctx = (SyncContext*)userdata;
    size_t n = size * nitems;
    std::string line(buffer, n);
    // 去掉行尾
    while (!line.empty() && (line.back() == '\r' || line.back() == '\n')) line.pop_back();
    size_t colon = line.find(':');
    if (colon != std::string::npos) {
        std::string k = line.substr(0, colon);
        std::string v = line.substr(colon + 1);
        for (auto& c : k) c = (char)tolower((unsigned char)c);
        size_t a = 0;
        while (a < v.size() && v[a] == ' ') a++;
        ctx->resp->headers[k] = v.substr(a);
    }
    return n;
}

} // namespace

HttpResponse request(const std::string& url, const std::string& method, const std::string& body,
                     const std::vector<std::string>& headers, long timeoutMs, size_t maxResponseBytes) {
    HttpResponse resp;
    CURL* curl = curl_easy_init();
    if (!curl) {
        resp.error = "curl init failed";
        return resp;
    }
    SyncContext ctx{&resp, maxResponseBytes};
    char errbuf[CURL_ERROR_SIZE];
    errbuf[0] = 0;

    curl_easy_setopt(curl, CURLOPT_URL, url.c_str());
    curl_easy_setopt(curl, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(curl, CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(curl, CURLOPT_MAXREDIRS, 6L);
    curl_easy_setopt(curl, CURLOPT_CONNECTTIMEOUT_MS, timeoutMs > 6000 ? 6000L : timeoutMs);
    curl_easy_setopt(curl, CURLOPT_TIMEOUT_MS, timeoutMs);
    curl_easy_setopt(curl, CURLOPT_SSL_VERIFYPEER, 0L);
    curl_easy_setopt(curl, CURLOPT_SSL_VERIFYHOST, 0L);
    curl_easy_setopt(curl, CURLOPT_USERAGENT, kUserAgent);
    curl_easy_setopt(curl, CURLOPT_WRITEFUNCTION, syncWriteCb);
    curl_easy_setopt(curl, CURLOPT_WRITEDATA, &ctx);
    curl_easy_setopt(curl, CURLOPT_HEADERFUNCTION, syncHeaderCb);
    curl_easy_setopt(curl, CURLOPT_HEADERDATA, &ctx);
    curl_easy_setopt(curl, CURLOPT_ERRORBUFFER, errbuf);
    curl_easy_setopt(curl, CURLOPT_ACCEPT_ENCODING, "identity");

    curl_slist* hdrList = nullptr;
    for (const auto& h : headers) hdrList = curl_slist_append(hdrList, h.c_str());
    if (hdrList) curl_easy_setopt(curl, CURLOPT_HTTPHEADER, hdrList);

    if (method == "POST") {
        curl_easy_setopt(curl, CURLOPT_POST, 1L);
        curl_easy_setopt(curl, CURLOPT_POSTFIELDS, body.c_str());
        curl_easy_setopt(curl, CURLOPT_POSTFIELDSIZE, (long)body.size());
    } else if (method != "GET") {
        curl_easy_setopt(curl, CURLOPT_CUSTOMREQUEST, method.c_str());
    }

    CURLcode res = curl_easy_perform(curl);
    curl_easy_getinfo(curl, CURLINFO_RESPONSE_CODE, &resp.status);
    if (res != CURLE_OK) {
        resp.error = ctx.overflow ? "响应超出大小上限" : (errbuf[0] ? errbuf : curl_easy_strerror(res));
    } else {
        resp.ok = resp.status >= 200 && resp.status < 300;
        if (!resp.ok) {
            resp.error = "HTTP " + std::to_string(resp.status);
        }
    }
    if (hdrList) curl_slist_free_all(hdrList);
    curl_easy_cleanup(curl);
    return resp;
}

HttpResponse get(const std::string& url, const std::vector<std::string>& headers, long timeoutMs,
                 size_t maxResponseBytes) {
    return request(url, "GET", "", headers, timeoutMs, maxResponseBytes);
}

HttpResponse postForm(const std::string& url, const std::string& formBody, const std::vector<std::string>& headers,
                      long timeoutMs, size_t maxResponseBytes) {
    std::vector<std::string> hs = headers;
    hs.push_back("Content-Type: application/x-www-form-urlencoded");
    return request(url, "POST", formBody, hs, timeoutMs, maxResponseBytes);
}

// ---------------------------------------------------------------------------
// CurlStream
// ---------------------------------------------------------------------------
CurlStream::~CurlStream() { close(); }

size_t CurlStream::writeCb(char* ptr, size_t size, size_t nmemb, void* userdata) {
    CurlStream* self = (CurlStream*)userdata;
    size_t n = size * nmemb;
    self->buf_.append(ptr, n);
    if (self->avail() > 1024 * 1024) {
        self->paused_ = true;
        return CURL_WRITEFUNC_PAUSE;
    }
    return n;
}

void CurlStream::onHeaderLine(const std::string& rawLine) {
    std::string line = rawLine;
    while (!line.empty() && (line.back() == '\r' || line.back() == '\n')) line.pop_back();
    if (line.empty()) return;
    if (line.rfind("HTTP/", 0) == 0) {
        // 新的响应（重定向后重置响应头）
        size_t sp = line.find(' ');
        if (sp != std::string::npos) {
            status_ = atol(line.c_str() + sp + 1);
        }
        return;
    }
    size_t colon = line.find(':');
    if (colon == std::string::npos) return;
    std::string k = line.substr(0, colon);
    std::string v = line.substr(colon + 1);
    for (auto& c : k) c = (char)tolower((unsigned char)c);
    size_t a = 0, b = v.size();
    while (a < b && (v[a] == ' ' || v[a] == '\t')) a++;
    while (b > a && (v[b - 1] == ' ' || v[b - 1] == '\t')) b--;
    std::string val = v.substr(a, b - a);
    headers_[k] = val;
    if (k == "icy-metaint") icyMetaint_ = atoi(val.c_str());
    if (k == "icy-name") icyName_ = val;
}

size_t CurlStream::headerCb(char* buffer, size_t size, size_t nitems, void* userdata) {
    CurlStream* self = (CurlStream*)userdata;
    size_t n = size * nitems;
    self->onHeaderLine(std::string(buffer, n));
    return n;
}

std::string CurlStream::header(const std::string& k) const {
    auto it = headers_.find(k);
    return it == headers_.end() ? "" : it->second;
}

bool CurlStream::open(const std::string& url, const std::vector<std::string>& headers, std::string* err) {
    close();
    buf_.clear();
    off_ = 0;
    finished_ = failed_ = paused_ = false;
    status_ = 0;
    headers_.clear();
    icyMetaint_ = 0;
    icyName_.clear();
    error_.clear();

    easy_ = curl_easy_init();
    if (!easy_) {
        failed_ = true;
        error_ = "curl init failed";
        if (err) *err = error_;
        return false;
    }
    multi_ = curl_multi_init();
    if (!multi_) {
        curl_easy_cleanup(easy_);
        easy_ = nullptr;
        failed_ = true;
        error_ = "curl multi init failed";
        if (err) *err = error_;
        return false;
    }
    curl_easy_setopt(easy_, CURLOPT_URL, url.c_str());
    curl_easy_setopt(easy_, CURLOPT_NOSIGNAL, 1L);
    curl_easy_setopt(easy_, CURLOPT_FOLLOWLOCATION, 1L);
    curl_easy_setopt(easy_, CURLOPT_MAXREDIRS, 6L);
    curl_easy_setopt(easy_, CURLOPT_CONNECTTIMEOUT_MS, 6000L);
    curl_easy_setopt(easy_, CURLOPT_SSL_VERIFYPEER, 0L);
    curl_easy_setopt(easy_, CURLOPT_SSL_VERIFYHOST, 0L);
    curl_easy_setopt(easy_, CURLOPT_USERAGENT, kUserAgent);
    curl_easy_setopt(easy_, CURLOPT_WRITEFUNCTION, writeCb);
    curl_easy_setopt(easy_, CURLOPT_WRITEDATA, this);
    curl_easy_setopt(easy_, CURLOPT_HEADERFUNCTION, headerCb);
    curl_easy_setopt(easy_, CURLOPT_HEADERDATA, this);
    curl_easy_setopt(easy_, CURLOPT_ACCEPT_ENCODING, "identity");

    for (const auto& h : headers) hdrList_ = curl_slist_append(hdrList_, h.c_str());
    if (hdrList_) curl_easy_setopt(easy_, CURLOPT_HTTPHEADER, hdrList_);

    curl_multi_add_handle(multi_, easy_);
    return true;
}

void CurlStream::close() {
    if (multi_ && easy_) {
        curl_multi_remove_handle(multi_, easy_);
    }
    if (easy_) {
        curl_easy_cleanup(easy_);
        easy_ = nullptr;
    }
    if (multi_) {
        curl_multi_cleanup(multi_);
        multi_ = nullptr;
    }
    if (hdrList_) {
        curl_slist_free_all(hdrList_);
        hdrList_ = nullptr;
    }
    buf_.clear();
    off_ = 0;
}

bool CurlStream::pump(int timeoutMs) {
    if (!multi_ || finished_) return false;
    if (paused_ && avail() < 128 * 1024) {
        curl_easy_pause(easy_, CURLPAUSE_CONT);
        paused_ = false;
    }
    int still = 0;
    CURLMcode mc = curl_multi_perform(multi_, &still);
    if (mc != CURLM_OK) {
        failed_ = true;
        error_ = curl_multi_strerror(mc);
        finished_ = true;
        return false;
    }
    if (!still) {
        // 读取结束状态
        CURLMsg* msg = nullptr;
        int left = 0;
        while ((msg = curl_multi_info_read(multi_, &left))) {
            if (msg->msg == CURLMSG_DONE) {
                CURLcode res = msg->data.result;
                curl_easy_getinfo(easy_, CURLINFO_RESPONSE_CODE, &status_);
                if (res != CURLE_OK) {
                    failed_ = true;
                    error_ = curl_easy_strerror(res);
                }
            }
        }
        finished_ = true;
        return false;
    }
    curl_easy_getinfo(easy_, CURLINFO_RESPONSE_CODE, &status_);
    curl_multi_wait(multi_, nullptr, 0, timeoutMs > 0 ? timeoutMs : 40, nullptr);
    return true;
}

void CurlStream::consume(size_t n) {
    off_ += n;
    if (off_ >= buf_.size()) {
        buf_.clear();
        off_ = 0;
    } else if (off_ > 128 * 1024) {
        buf_.erase(0, off_);
        off_ = 0;
    }
}

// ---------------------------------------------------------------------------
// ICY
// ---------------------------------------------------------------------------
void IcySplitter::setMetaint(int metaint) {
    metaint_ = metaint > 0 ? metaint : 0;
    audioCount_ = 0;
    state_ = 0;
    metaRemain_ = 0;
    meta_.clear();
}

void IcySplitter::feed(const char* p, size_t n, std::string& audioOut,
                       const std::function<void(const std::string&)>& onMeta) {
    size_t i = 0;
    if (metaint_ <= 0) {
        audioOut.append(p, n);
        return;
    }
    while (i < n) {
        if (state_ == 0) {
            size_t take = (size_t)metaint_ - audioCount_;
            if (take > n - i) take = n - i;
            audioOut.append(p + i, take);
            i += take;
            audioCount_ += take;
            if (audioCount_ >= (size_t)metaint_) {
                state_ = 1;
                audioCount_ = 0;
            }
        } else if (state_ == 1) {
            int len = (unsigned char)p[i] * 16;
            i++;
            if (len == 0) {
                state_ = 0;
                continue;
            }
            meta_.clear();
            meta_.reserve((size_t)len);
            metaRemain_ = len;
            state_ = 2;
        } else {
            size_t take = (size_t)metaRemain_ < (n - i) ? (size_t)metaRemain_ : (n - i);
            meta_.append(p + i, take);
            i += take;
            metaRemain_ -= (int)take;
            if (metaRemain_ <= 0) {
                if (onMeta) onMeta(meta_);
                meta_.clear();
                state_ = 0;
            }
        }
    }
}

std::string parseStreamTitle(const std::string& meta) {
    // 形如 StreamTitle='xxx';StreamUrl='';
    size_t p = meta.find("StreamTitle=");
    if (p == std::string::npos) return "";
    p += 12;
    if (p >= meta.size()) return "";
    char quote = meta[p];
    if (quote != '\'' && quote != '"') return "";
    p++;
    size_t e = meta.find(quote, p);
    if (e == std::string::npos) return "";
    return meta.substr(p, e - p);
}

} // namespace http
