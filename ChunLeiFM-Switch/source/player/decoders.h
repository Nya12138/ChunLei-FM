#pragma once

#include <cstdint>
#include <string>
#include <functional>

namespace player {

struct DecodeCallbacks {
    // 送入解码后的 PCM（48000Hz 立体声 S16 interleaved）；返回 false 表示用户取消/换台
    std::function<bool(const int16_t* stereo, size_t frames)> pcm;
    // ICY 曲目信息
    std::function<void(const std::string&)> title;
    // 取消检查
    std::function<bool()> cancelled;
};

enum class DecodeResult { Ended, Failed, Cancelled };

struct DecodeOutcome {
    DecodeResult result = DecodeResult::Failed;
    std::string error;
};

// 播放任意音频流：自动识别 HLS（m3u8）/ MP3 / AAC(ADTS) / M4A 文件
DecodeOutcome decodeStream(const std::string& url, const DecodeCallbacks& cb);

} // namespace player
