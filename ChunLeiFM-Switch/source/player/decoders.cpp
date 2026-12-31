#include "decoders.h"

#include "../core/http.h"
#include "../core/util.h"

#include <mpg123.h>

extern "C" {
#include <libavformat/avformat.h>
#include <libavcodec/avcodec.h>
#include <libavutil/avutil.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libavutil/samplefmt.h>
#include <libswresample/swresample.h>
}

#include <algorithm>
#include <chrono>
#include <cstring>
#include <mutex>
#include <thread>
#include <vector>

namespace player {

namespace {

constexpr int kOutRate = 48000;
constexpr int kOutChannels = 2;
const char* kStreamUa = "ChunleiRadio/1.0 (Switch)";

bool cancelled(const DecodeCallbacks& cb) {
    return cb.cancelled && cb.cancelled();
}

void sleepMs(int ms, const DecodeCallbacks& cb) {
    int slept = 0;
    while (slept < ms) {
        if (cancelled(cb)) return;
        int step = std::min(50, ms - slept);
        std::this_thread::sleep_for(std::chrono::milliseconds(step));
        slept += step;
    }
}

DecodeOutcome fail(const std::string& msg) {
    DecodeOutcome o;
    o.result = DecodeResult::Failed;
    o.error = msg;
    return o;
}

DecodeOutcome cancelledOutcome() {
    DecodeOutcome o;
    o.result = DecodeResult::Cancelled;
    o.error = "已取消";
    return o;
}

// ---------------------------------------------------------------------------
// FFmpeg 公共：解码为一帧 PCM 输出
// ---------------------------------------------------------------------------
struct PcmConverter {
    SwrContext* swr = nullptr;
    int inRate = 0;
    int inChannels = 0;
    AVSampleFormat inFmt = AV_SAMPLE_FMT_NONE;
    std::vector<int16_t> buf;

    ~PcmConverter() { reset(); }

    void reset() {
        if (swr) {
            swr_free(&swr);
            swr = nullptr;
        }
        inRate = 0;
        inChannels = 0;
        inFmt = AV_SAMPLE_FMT_NONE;
        buf.clear();
    }

    bool configure(const AVChannelLayout& inLayout, AVSampleFormat fmt, int rate) {
        int channels = inLayout.nb_channels;
        if (swr && rate == inRate && channels == inChannels && fmt == inFmt) return true;
        reset();
        AVChannelLayout outLayout;
        av_channel_layout_default(&outLayout, kOutChannels);
        int r = swr_alloc_set_opts2(&swr, &outLayout, AV_SAMPLE_FMT_S16, kOutRate, &inLayout, fmt, rate, 0,
                                    nullptr);
        av_channel_layout_uninit(&outLayout);
        if (r < 0 || !swr || swr_init(swr) < 0) {
            reset();
            return false;
        }
        inRate = rate;
        inChannels = channels;
        inFmt = fmt;
        return true;
    }

    bool convert(const AVFrame* frame, std::vector<int16_t>& out) {
        out.clear();
        if (!configure(frame->ch_layout, (AVSampleFormat)frame->format, frame->sample_rate)) return false;
        int maxOut = swr_get_out_samples(swr, frame->nb_samples);
        if (maxOut <= 0) return true;
        buf.resize((size_t)maxOut * kOutChannels);
        uint8_t* outp[1] = {(uint8_t*)buf.data()};
        int got = swr_convert(swr, outp, maxOut, (const uint8_t**)(frame->extended_data), frame->nb_samples);
        if (got < 0) return false;
        out.assign(buf.begin(), buf.begin() + (size_t)got * kOutChannels);
        return true;
    }
};

// ---------------------------------------------------------------------------
// 把内存里的音频容器（TS 分片 / ADTS 分片 / fMP4 分片 / M4A 整文件）解码成 PCM
// ---------------------------------------------------------------------------
struct MemIO {
    const uint8_t* data = nullptr;
    size_t size = 0;
    size_t pos = 0;
};

int memReadCb(void* opaque, uint8_t* buf, int bufSize) {
    MemIO* io = (MemIO*)opaque;
    if (io->pos >= io->size) return AVERROR_EOF;
    size_t take = std::min(io->size - io->pos, (size_t)bufSize);
    memcpy(buf, io->data + io->pos, take);
    io->pos += take;
    return (int)take;
}

int64_t memSeekCb(void* opaque, int64_t offset, int whence) {
    MemIO* io = (MemIO*)opaque;
    if (whence == AVSEEK_SIZE) return (int64_t)io->size;
    int64_t base = 0;
    switch (whence & ~AVSEEK_FORCE) {
        case SEEK_SET: base = 0; break;
        case SEEK_CUR: base = (int64_t)io->pos; break;
        case SEEK_END: base = (int64_t)io->size; break;
        default: return -1;
    }
    int64_t np = base + offset;
    if (np < 0) np = 0;
    if (np > (int64_t)io->size) np = (int64_t)io->size;
    io->pos = (size_t)np;
    return np;
}

bool decodeAudioMemory(const uint8_t* data, size_t len,
                       const std::function<bool(const int16_t*, size_t)>& onPcm, std::string& err) {
    if (!data || len < 16) {
        err = "分片数据为空";
        return false;
    }
    MemIO io{data, len, 0};
    unsigned char* avioBuf = (unsigned char*)av_malloc(8192);
    if (!avioBuf) {
        err = "内存不足";
        return false;
    }
    AVIOContext* pb = avio_alloc_context(avioBuf, 8192, 0, &io, memReadCb, nullptr, memSeekCb);
    if (!pb) {
        av_free(avioBuf);
        err = "内存不足";
        return false;
    }
#ifdef AVIO_SEEKABLE_NORMAL
    pb->seekable = AVIO_SEEKABLE_NORMAL;
#endif

    auto cleanupPb = [&]() {
        if (pb) {
            av_freep(&pb->buffer);
            avio_context_free(&pb);
        }
    };

    const AVInputFormat* fmt = nullptr;
    if (av_probe_input_buffer2(pb, &fmt, nullptr, nullptr, 0, 0) < 0 || !fmt) {
        cleanupPb();
        err = "无法识别分片格式";
        return false;
    }
    AVFormatContext* fc = avformat_alloc_context();
    if (!fc) {
        cleanupPb();
        err = "内存不足";
        return false;
    }
    fc->pb = pb;
    fc->flags |= AVFMT_FLAG_CUSTOM_IO;
    if (avformat_open_input(&fc, nullptr, fmt, nullptr) < 0) {
        // fc 被释放，但 pb 归我们管理
        cleanupPb();
        err = "分片容器打开失败";
        return false;
    }
    if (avformat_find_stream_info(fc, nullptr) < 0) {
        avformat_close_input(&fc);
        cleanupPb();
        err = "分片流信息解析失败";
        return false;
    }
    int si = av_find_best_stream(fc, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    if (si < 0) {
        avformat_close_input(&fc);
        cleanupPb();
        err = "分片内没有音频流";
        return false;
    }
    AVCodecParameters* par = fc->streams[si]->codecpar;
    const AVCodec* codec = avcodec_find_decoder(par->codec_id);
    if (!codec) {
        avformat_close_input(&fc);
        cleanupPb();
        err = "不支持的音频编码";
        return false;
    }
    AVCodecContext* cc = avcodec_alloc_context3(codec);
    avcodec_parameters_to_context(cc, par);
    cc->pkt_timebase = fc->streams[si]->time_base;
    if (avcodec_open2(cc, codec, nullptr) < 0) {
        avcodec_free_context(&cc);
        avformat_close_input(&fc);
        cleanupPb();
        err = "解码器初始化失败";
        return false;
    }

    AVPacket* pkt = av_packet_alloc();
    AVFrame* frame = av_frame_alloc();
    PcmConverter conv;
    std::vector<int16_t> pcm;
    bool aborted = false;
    bool ok = true;

    auto drain = [&]() {
        while (avcodec_receive_frame(cc, frame) == 0) {
            if (conv.convert(frame, pcm)) {
                if (!pcm.empty() && !onPcm(pcm.data(), pcm.size() / kOutChannels)) {
                    aborted = true;
                    av_frame_unref(frame);
                    return;
                }
            }
            av_frame_unref(frame);
        }
    };

    while (av_read_frame(fc, pkt) >= 0) {
        if (pkt->stream_index == si) {
            if (avcodec_send_packet(cc, pkt) < 0) {
                ok = false;
            } else {
                drain();
            }
        }
        av_packet_unref(pkt);
        if (aborted) break;
    }
    if (!aborted) {
        avcodec_send_packet(cc, nullptr);
        drain();
    }

    av_frame_free(&frame);
    av_packet_free(&pkt);
    avcodec_free_context(&cc);
    avformat_close_input(&fc);
    cleanupPb();
    if (aborted) {
        err = "已取消";
        return false;
    }
    if (!ok) err = "解码出错";
    return ok;
}

// ---------------------------------------------------------------------------
// HLS
// ---------------------------------------------------------------------------
struct MediaPlaylist {
    int mediaSeq = 0;
    int targetDuration = 6;
    bool endList = false;
    std::vector<std::string> segments; // 已解析为绝对 URL
};

bool parseMediaPlaylist(const std::string& text, const std::string& base, MediaPlaylist& out) {
    out = MediaPlaylist();
    auto lines = util::split(text, '\n');
    for (auto& raw : lines) {
        std::string l = util::trim(raw);
        if (l.empty()) continue;
        if (l[0] == '#') {
            if (l.rfind("#EXT-X-MEDIA-SEQUENCE:", 0) == 0) {
                out.mediaSeq = atoi(l.c_str() + 22);
            } else if (l.rfind("#EXT-X-TARGETDURATION:", 0) == 0) {
                out.targetDuration = atoi(l.c_str() + 22);
            } else if (l == "#EXT-X-ENDLIST") {
                out.endList = true;
            }
            continue;
        }
        out.segments.push_back(util::urlResolve(base, l));
    }
    return !out.segments.empty();
}

std::string pickVariant(const std::string& text, const std::string& base) {
    // 选择带宽最低的变体（移动端/弱网友好）
    std::string best;
    long bestBw = -1;
    bool haveInf = false;
    long curBw = 0;
    for (auto& raw : util::split(text, '\n')) {
        std::string l = util::trim(raw);
        if (l.empty()) continue;
        if (l.rfind("#EXT-X-STREAM-INF", 0) == 0) {
            haveInf = true;
            curBw = 0;
            size_t p = l.find("BANDWIDTH=");
            if (p != std::string::npos) curBw = atol(l.c_str() + p + 10);
            continue;
        }
        if (l[0] == '#') continue;
        if (haveInf) {
            std::string u = util::urlResolve(base, l);
            if (best.empty() || bestBw < 0 || (curBw > 0 && (bestBw <= 0 || curBw < bestBw))) {
                best = u;
                bestBw = curBw;
            }
            haveInf = false;
        }
    }
    return best;
}

DecodeOutcome decodeHls(const std::string& url, const DecodeCallbacks& cb) {
    std::string playlistUrl = url;
    std::string lastErr;

    // 展开 master playlist
    for (int hop = 0; hop < 4; hop++) {
        auto r = http::get(playlistUrl, {"User-Agent: " + std::string(kStreamUa)}, 9000, 1024 * 1024);
        if (!r.ok) return fail("播放列表获取失败：" + (r.error.empty() ? "网络错误" : r.error));
        std::string text = r.body;
        size_t p = text.find("#EXTM3U");
        if (p == std::string::npos) return fail("播放列表内容无效");
        if (text.find("#EXT-X-STREAM-INF") != std::string::npos) {
            std::string variant = pickVariant(text, playlistUrl);
            if (variant.empty()) return fail("播放列表没有可用子列表");
            playlistUrl = variant;
            continue;
        }
        // 是媒体播放列表，进入正式循环（复用这次文本）
        int nextSeq = -1;
        int consecutiveFailures = 0;
        int emptyRounds = 0;
        bool first = true;
        std::string curText = text;
        while (!cancelled(cb)) {
            if (!first) {
                sleepMs(200, cb);
                if (cancelled(cb)) return cancelledOutcome();
                auto rr = http::get(playlistUrl, {"User-Agent: " + std::string(kStreamUa)}, 9000, 1024 * 1024);
                if (!rr.ok) {
                    if (++consecutiveFailures >= 5) return fail("播放列表刷新失败：" + rr.error);
                    continue;
                }
                curText = rr.body;
            }
            first = false;
            MediaPlaylist mp;
            if (!parseMediaPlaylist(curText, playlistUrl, mp)) {
                if (mp.endList) break;
                emptyRounds++;
                if (emptyRounds > 30) return fail("播放列表为空");
                sleepMs(std::max(500, mp.targetDuration * 500), cb);
                continue;
            }
            emptyRounds = 0;
            int firstSeq = mp.mediaSeq;
            if (nextSeq < 0) nextSeq = firstSeq;
            if (nextSeq < firstSeq) nextSeq = firstSeq; // 旧分片已滑出窗口

            bool playedSomething = false;
            while (nextSeq >= firstSeq && nextSeq < firstSeq + (int)mp.segments.size()) {
                if (cancelled(cb)) return cancelledOutcome();
                int idx = nextSeq - firstSeq;
                std::string segUrl = mp.segments[(size_t)idx];
                auto seg = http::get(segUrl, {"User-Agent: " + std::string(kStreamUa)}, 9000, 8 * 1024 * 1024);
                if (!seg.ok) {
                    // 同分片重试
                    int retry = 0;
                    while (retry < 2 && !seg.ok && !cancelled(cb)) {
                        sleepMs(300, cb);
                        retry++;
                        seg = http::get(segUrl, {"User-Agent: " + std::string(kStreamUa)}, 9000, 8 * 1024 * 1024);
                    }
                    if (!seg.ok) {
                        consecutiveFailures++;
                        lastErr = "分片下载失败：" + seg.error;
                        if (consecutiveFailures >= 3) return fail(lastErr);
                        nextSeq++;
                        continue;
                    }
                }
                consecutiveFailures = 0;
                std::string derr;
                bool ok = decodeAudioMemory((const uint8_t*)seg.body.data(), seg.body.size(), [&](const int16_t* pcm, size_t frames) {
                    if (!cb.pcm) return false;
                    return cb.pcm(pcm, frames);
                }, derr);
                if (!ok) {
                    if (cancelled(cb)) return cancelledOutcome();
                    // 单个分片坏片不致命，跳过
                    nextSeq++;
                    continue;
                }
                playedSomething = true;
                nextSeq++;
            }
            if (mp.endList && nextSeq >= firstSeq + (int)mp.segments.size()) {
                DecodeOutcome o;
                o.result = DecodeResult::Ended;
                return o;
            }
            if (!playedSomething) {
                // 等待新分片出现
                sleepMs(std::max(500, std::min(mp.targetDuration * 500, 2500)), cb);
            }
        }
        return cancelledOutcome();
    }
    return fail("播放列表重定向层级过多");
}

// ---------------------------------------------------------------------------
// MP3 直播流（mpg123 + ICY 元数据剥离）
// ---------------------------------------------------------------------------
DecodeOutcome decodeMp3Loop(http::CurlStream& st, const std::string& initial, const DecodeCallbacks& cb) {
    int err = 0;
    mpg123_handle* mh = mpg123_new(nullptr, &err);
    if (!mh) return fail("MP3 解码器初始化失败");
    mpg123_param(mh, MPG123_ADD_FLAGS, MPG123_QUIET, 0.0);
    mpg123_param(mh, MPG123_FORCE_RATE, kOutRate, 0.0);
    if (mpg123_open_feed(mh) != MPG123_OK) {
        mpg123_delete(mh);
        return fail("MP3 解码器打开失败");
    }
    mpg123_format_none(mh);
    if (mpg123_format(mh, kOutRate, MPG123_STEREO, MPG123_ENC_SIGNED_16) != MPG123_OK) {
        mpg123_delete(mh);
        return fail("MP3 解码器采样格式设置失败");
    }

    http::IcySplitter icy;
    icy.setMetaint(st.icyMetaint());
    std::string pendingAudio;
    std::vector<int16_t> pcmBuf(8192);
    bool producedAny = false;
    bool decodeError = false;

    auto pumpAudio = [&]() -> bool {
        if (pendingAudio.size() < 1024) return true;
        size_t off = 0;
        while (off < pendingAudio.size()) {
            size_t chunk = std::min<size_t>(8192, pendingAudio.size() - off);
            int r = mpg123_feed(mh, (const unsigned char*)pendingAudio.data() + off, chunk);
            off += chunk;
            if (r != MPG123_OK) {
                decodeError = true;
                return false;
            }
            while (true) {
                size_t done = 0;
                int rr = mpg123_read(mh, (unsigned char*)pcmBuf.data(), pcmBuf.size() * sizeof(int16_t), &done);
                if (rr == MPG123_OK && done > 0) {
                    size_t frames = done / (2 * sizeof(int16_t));
                    if (frames > 0) {
                        producedAny = true;
                        if (!cb.pcm || !cb.pcm(pcmBuf.data(), frames)) return false;
                    }
                    continue;
                }
                if (rr == MPG123_NEW_FORMAT) continue;
                if (rr == MPG123_NEED_MORE || rr == MPG123_DONE) break;
                if (rr == MPG123_OK) break;
                decodeError = true;
                return false;
            }
        }
        pendingAudio.clear();
        return true;
    };

    auto onAudio = [&](const char* data, size_t n) -> bool {
        if (n == 0) return true;
        if (icy.metaint() > 0) {
            std::string audioOut;
            icy.feed(data, n, audioOut, [&](const std::string& meta) {
                std::string title = http::parseStreamTitle(meta);
                if (!title.empty() && cb.title) cb.title(title);
            });
            pendingAudio.append(audioOut);
        } else {
            pendingAudio.append(data, n);
        }
        return pumpAudio();
    };

    if (!initial.empty()) {
        if (!onAudio(initial.data(), initial.size())) {
            mpg123_delete(mh);
            return cancelled(cb) ? cancelledOutcome() : fail("MP3 解码失败");
        }
    }

    int64_t lastData = util::nowMs();
    DecodeOutcome outcome;
    outcome.result = DecodeResult::Ended;
    while (true) {
        if (cancelled(cb)) {
            outcome = cancelledOutcome();
            break;
        }
        if (st.avail() > 0) {
            lastData = util::nowMs();
            const char* p = st.data();
            size_t n = st.avail();
            bool cont = onAudio(p, n);
            st.consume(n);
            if (!cont) {
                if (cancelled(cb)) outcome = cancelledOutcome();
                else outcome = fail("MP3 解码失败");
                break;
            }
            continue;
        }
        if (st.finished() || st.failed()) {
            if (st.failed()) {
                outcome = producedAny ? DecodeOutcome{DecodeResult::Ended, ""} : fail("连接中断：" + st.error());
            } else {
                outcome.result = DecodeResult::Ended;
            }
            break;
        }
        if (util::nowMs() - lastData > 12000) {
            outcome = producedAny ? DecodeOutcome{DecodeResult::Ended, ""} : fail("连接超时：长时间没有数据");
            break;
        }
        st.pump(60);
    }
    if (outcome.result == DecodeResult::Ended && decodeError && !producedAny) outcome = fail("MP3 解码失败");
    mpg123_delete(mh);
    return outcome;
}

// ---------------------------------------------------------------------------
// AAC ADTS 直播流（FFmpeg AVCodec + swresample，自解析 ADTS 帧）
// ---------------------------------------------------------------------------
DecodeOutcome decodeAdtsLoop(http::CurlStream& st, const std::string& initial, const DecodeCallbacks& cb) {
    const AVCodec* codec = avcodec_find_decoder(AV_CODEC_ID_AAC);
    if (!codec) return fail("AAC 解码器不可用");
    AVCodecContext* cc = avcodec_alloc_context3(codec);
    if (!cc) return fail("内存不足");
    if (avcodec_open2(cc, codec, nullptr) < 0) {
        avcodec_free_context(&cc);
        return fail("AAC 解码器初始化失败");
    }
    AVPacket* pkt = av_packet_alloc();
    AVFrame* frame = av_frame_alloc();
    PcmConverter conv;
    std::vector<int16_t> pcm;
    std::string buf;
    http::IcySplitter icy;
    icy.setMetaint(st.icyMetaint());
    bool producedAny = false;
    DecodeOutcome outcome;
    outcome.result = DecodeResult::Ended;

    auto drainFrames = [&]() {
        while (avcodec_receive_frame(cc, frame) == 0) {
            if (conv.convert(frame, pcm) && !pcm.empty()) {
                producedAny = true;
                if (!cb.pcm || !cb.pcm(pcm.data(), pcm.size() / kOutChannels)) {
                    av_frame_unref(frame);
                    return false;
                }
            }
            av_frame_unref(frame);
        }
        return true;
    };

    auto parseFrames = [&]() -> bool {
        size_t pos = 0;
        while (true) {
            // 找同步字
            while (pos + 7 <= buf.size()) {
                const uint8_t* b = (const uint8_t*)buf.data() + pos;
                if (b[0] == 0xFF && (b[1] & 0xF0) == 0xF0 && (b[1] & 0x06) == 0) break;
                pos++;
            }
            if (pos + 7 > buf.size()) break;
            const uint8_t* b = (const uint8_t*)buf.data() + pos;
            bool protectionAbsent = (b[1] & 1) != 0;
            int headerLen = protectionAbsent ? 7 : 9;
            int frameLen = ((b[3] & 0x03) << 11) | (b[4] << 3) | (b[5] >> 5);
            if (frameLen < headerLen || frameLen > 8192) {
                pos++;
                continue;
            }
            if (pos + (size_t)frameLen > buf.size()) break;
            if (av_new_packet(pkt, frameLen) >= 0) {
                memcpy(pkt->data, b, frameLen);
                if (avcodec_send_packet(cc, pkt) >= 0) {
                    if (!drainFrames()) {
                        av_packet_unref(pkt);
                        return false;
                    }
                }
                av_packet_unref(pkt);
            }
            pos += (size_t)frameLen;
        }
        if (pos > 0) buf.erase(0, pos);
        return true;
    };

    auto onAudio = [&](const char* data, size_t n) -> bool {
        if (n == 0) return true;
        if (icy.metaint() > 0) {
            std::string audioOut;
            icy.feed(data, n, audioOut, [&](const std::string& meta) {
                std::string title = http::parseStreamTitle(meta);
                if (!title.empty() && cb.title) cb.title(title);
            });
            buf.append(audioOut);
        } else {
            buf.append(data, n);
        }
        return parseFrames();
    };

    if (!initial.empty()) {
        if (!onAudio(initial.data(), initial.size())) {
            outcome = cancelled(cb) ? cancelledOutcome() : fail("AAC 解码失败");
            goto done;
        }
    }

    {
        int64_t lastData = util::nowMs();
        while (true) {
            if (cancelled(cb)) {
                outcome = cancelledOutcome();
                break;
            }
            if (st.avail() > 0) {
                lastData = util::nowMs();
                const char* p = st.data();
                size_t n = st.avail();
                bool cont = onAudio(p, n);
                st.consume(n);
                if (!cont) {
                    outcome = cancelled(cb) ? cancelledOutcome() : fail("AAC 解码失败");
                    break;
                }
                continue;
            }
            if (st.finished() || st.failed()) {
                if (st.failed()) outcome = producedAny ? DecodeOutcome{DecodeResult::Ended, ""} : fail("连接中断：" + st.error());
                else outcome.result = DecodeResult::Ended;
                break;
            }
            if (util::nowMs() - lastData > 12000) {
                outcome = producedAny ? DecodeOutcome{DecodeResult::Ended, ""} : fail("连接超时：长时间没有数据");
                break;
            }
            st.pump(60);
        }
        // 冲刷解码器
        avcodec_send_packet(cc, nullptr);
        drainFrames();
    }

done:
    if (outcome.result == DecodeResult::Ended && !producedAny) outcome = fail("没有解出音频数据");
    av_frame_free(&frame);
    av_packet_free(&pkt);
    avcodec_free_context(&cc);
    return outcome;
}

// ---------------------------------------------------------------------------
// M4A / MP4 直链：整段下载后内存解码
// ---------------------------------------------------------------------------
DecodeOutcome decodeM4a(http::CurlStream& st, const std::string& initial, const DecodeCallbacks& cb) {
    std::string all = initial;
    const size_t maxBytes = 64 * 1024 * 1024;
    int64_t lastData = util::nowMs();
    while (true) {
        if (cancelled(cb)) return cancelledOutcome();
        if (st.avail() > 0) {
            lastData = util::nowMs();
            if (all.size() + st.avail() > maxBytes) return fail("文件过大");
            all.append(st.data(), st.avail());
            st.consume(st.avail());
            continue;
        }
        if (st.finished() || st.failed()) {
            if (st.failed()) return fail("下载中断：" + st.error());
            break;
        }
        if (util::nowMs() - lastData > 15000) return fail("下载超时");
        st.pump(80);
    }
    std::string err;
    bool ok = decodeAudioMemory((const uint8_t*)all.data(), all.size(),
                                [&](const int16_t* pcm, size_t frames) {
                                    if (!cb.pcm) return false;
                                    return cb.pcm(pcm, frames);
                                },
                                err);
    if (cancelled(cb)) return cancelledOutcome();
    if (!ok) return fail(err.empty() ? "M4A 解码失败" : err);
    DecodeOutcome o;
    o.result = DecodeResult::Ended;
    return o;
}

} // namespace

DecodeOutcome decodeStream(const std::string& url, const DecodeCallbacks& cb) {
    if (url.empty()) return fail("线路为空");
    std::string lowerUrl = util::lower(url);

    // HLS 直链
    if (lowerUrl.find(".m3u8") != std::string::npos) {
        return decodeHls(url, cb);
    }

    http::CurlStream st;
    std::string err;
    if (!st.open(url, {"User-Agent: " + std::string(kStreamUa), "Icy-MetaData: 1", "Accept: */*"}, &err)) {
        return fail("连接失败：" + err);
    }

    // 等到有数据或结束（最多 10 秒）
    int64_t start = util::nowMs();
    while (st.avail() == 0 && !st.finished()) {
        if (cancelled(cb)) {
            st.close();
            return cancelledOutcome();
        }
        if (!st.pump(60)) break;
        if (util::nowMs() - start > 10000) break;
    }
    if (st.avail() == 0 && (st.failed() || st.finished())) {
        long status = st.status();
        std::string e = st.error();
        st.close();
        if (status >= 400) return fail("HTTP " + std::to_string(status));
        return fail(e.empty() ? "连接没有返回数据" : ("连接中断：" + e));
    }
    if (st.status() >= 400) {
        long status = st.status();
        st.close();
        return fail("HTTP " + std::to_string(status));
    }

    std::string ct = util::lower(st.header("content-type"));

    // 首包 #EXTM3U 嗅探（无扩展名的 HLS）
    bool looksM3u = st.avail() >= 7 && strncmp(st.data(), "#EXTM3U", 7) == 0;

    // 拉一点数据用于格式判断
    if (st.avail() < 16 && !st.finished() && !looksM3u) {
        int64_t t0 = util::nowMs();
        while (st.avail() < 16 && !st.finished() && util::nowMs() - t0 < 2000 && !cancelled(cb)) {
            if (!st.pump(60)) break;
        }
    }

    if (ct.find("mpegurl") != std::string::npos || looksM3u) {
        st.close();
        return decodeHls(url, cb);
    }

    // M4A / MP4 文件
    if (ct.find("mp4") != std::string::npos || ct.find("m4a") != std::string::npos ||
        util::endsWith(lowerUrl, ".m4a") || util::endsWith(lowerUrl, ".mp4")) {
        DecodeOutcome o = decodeM4a(st, "", cb);
        st.close();
        return o;
    }

    // 从首字节嗅探
    const uint8_t* head = (const uint8_t*)st.data();
    bool sniffAdts = st.avail() >= 2 && head[0] == 0xFF && (head[1] & 0xF6) == 0xF0;
    bool isAac = ct.find("aac") != std::string::npos || ct.find("x-aac") != std::string::npos;
    bool unknownCt = ct.empty() || ct.find("octet-stream") != std::string::npos;

    DecodeOutcome out;
    if (isAac || (unknownCt && sniffAdts)) {
        out = decodeAdtsLoop(st, "", cb);
    } else if (ct.find("mpeg") != std::string::npos || ct.find("mp3") != std::string::npos || unknownCt) {
        out = decodeMp3Loop(st, "", cb);
    } else {
        out = fail("暂不支持的流格式：" + ct);
    }
    st.close();
    return out;
}

} // namespace player
