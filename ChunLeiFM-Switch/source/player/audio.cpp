#include "audio.h"

#include <cmath>
#include <cstring>
#include <algorithm>

namespace { constexpr float kPi = 3.14159265358979323846f; }

namespace player {

namespace {
constexpr int kRate = 48000;
constexpr int kChannels = 2;
constexpr int kBufferFrames = 2048;
} // namespace

bool AudioOut::open() {
    SDL_AudioSpec want;
    SDL_zero(want);
    want.freq = kRate;
    want.format = AUDIO_S16SYS;
    want.channels = kChannels;
    want.samples = kBufferFrames;
    want.callback = &AudioOut::sdlCallback;
    want.userdata = this;

    SDL_AudioSpec have;
    dev_ = SDL_OpenAudioDevice(nullptr, 0, &want, &have, 0);
    if (dev_ == 0) return false;
    if (have.freq != kRate || have.channels != kChannels) {
        // 设备不支持 48kHz 立体声 S16 时关闭并报告失败
        SDL_CloseAudioDevice(dev_);
        dev_ = 0;
        return false;
    }
    SDL_PauseAudioDevice(dev_, 0);
    return true;
}

void AudioOut::close() {
    if (dev_) {
        SDL_CloseAudioDevice(dev_);
        dev_ = 0;
    }
    clearQueue();
}

void AudioOut::setGain(float g) {
    if (g < 0.0f) g = 0.0f;
    if (g > 1.2f) g = 1.2f;
    gain_.store(g);
}

void AudioOut::setPaused(bool p) { paused_.store(p); }

void AudioOut::setEnabled(bool e) { enabled_.store(e); }

void AudioOut::clearQueue() {
    {
        std::lock_guard<std::mutex> lock(mu_);
        q_.clear();
    }
    cv_.notify_all();
}

size_t AudioOut::queuedFrames() const {
    std::lock_guard<std::mutex> lock(mu_);
    return q_.size() / 2;
}

size_t AudioOut::queuedMs() const {
    return queuedFrames() * 1000 / kRate;
}

bool AudioOut::push(const int16_t* stereo, size_t frames, const std::function<bool()>& cancelled) {
    if (!stereo || frames == 0) return true;
    std::unique_lock<std::mutex> lock(mu_);
    size_t pos = 0;
    while (pos < frames) {
        cv_.wait_for(lock, std::chrono::milliseconds(40), [&]() {
            return q_.size() / 2 < maxFrames_;
        });
        if (cancelled && cancelled()) return false;
        size_t room = maxFrames_ - q_.size() / 2;
        if (room == 0) continue;
        size_t take = std::min(room, frames - pos);
        q_.insert(q_.end(), stereo + pos * 2, stereo + (pos + take) * 2);
        pos += take;
    }
    return true;
}

int AudioOut::copyTap(int16_t* out, int count) const {
    std::lock_guard<std::mutex> lock(tapMu_);
    if (count > 2048) count = 2048;
    int start = (tapWrite_ - count + 2048) % 2048;
    if (count > tapCount_) {
        int pad = count - tapCount_;
        for (int i = 0; i < pad; i++) out[i] = 0;
        for (int i = pad; i < count; i++) out[i] = tap_[(start + i) % 2048];
    } else {
        for (int i = 0; i < count; i++) out[i] = tap_[(start + i) % 2048];
    }
    return count;
}

void AudioOut::sdlCallback(void* userdata, Uint8* stream, int len) {
    AudioOut* self = (AudioOut*)userdata;
    int frames = len / (int)(sizeof(int16_t) * kChannels);
    self->render((int16_t*)stream, frames);
}

void AudioOut::render(int16_t* out, int frames) {
    float target = gain_.load();
    if (paused_.load() || !enabled_.load()) {
        // 静音：不消耗队列
        memset(out, 0, sizeof(int16_t) * frames * kChannels);
        return;
    }
    // 增益平滑（约 3 个缓冲块内到位，避免切换音量时的爆音）
    smoothedGain_ += (target - smoothedGain_) * 0.35f;
    if (std::fabs(smoothedGain_ - target) < 0.001f) smoothedGain_ = target;
    float g = smoothedGain_;

    int16_t tmp[4096 * 2];
    int tmpFrames = 0;
    {
        std::lock_guard<std::mutex> lock(mu_);
        size_t availFrames = q_.size() / 2;
        tmpFrames = (int)std::min((size_t)frames, availFrames);
        if (tmpFrames > 4096) tmpFrames = 4096;
        for (int i = 0; i < tmpFrames * 2; i++) {
            tmp[i] = q_.front();
            q_.pop_front();
        }
    }
    for (int i = 0; i < tmpFrames * 2; i++) {
        float v = tmp[i] * g;
        if (v > 32767.0f) v = 32767.0f;
        if (v < -32768.0f) v = -32768.0f;
        out[i] = (int16_t)v;
    }
    if (tmpFrames < frames) {
        memset(out + tmpFrames * 2, 0, sizeof(int16_t) * (frames - tmpFrames) * kChannels);
    }
    // 频谱采样（写入 tap 环）
    {
        std::lock_guard<std::mutex> lock(tapMu_);
        for (int i = 0; i < tmpFrames; i++) {
            int32_t mono = ((int32_t)tmp[i * 2] + (int32_t)tmp[i * 2 + 1]) / 2;
            tap_[tapWrite_] = (int16_t)mono;
            tapWrite_ = (tapWrite_ + 1) % 2048;
            if (tapCount_ < 2048) tapCount_++;
        }
        if (tmpFrames == 0) {
            // 无声时也要推进一点，避免频谱僵住（UI 侧做衰减）
        }
    }
    // 唤醒等待空间的生产者
    if (tmpFrames > 0) cv_.notify_all();
}

// ---------------------------------------------------------------------------
// 频谱：1024 点基 2 FFT → 16 个对数频段
// ---------------------------------------------------------------------------
namespace {
constexpr int kN = 1024;

void fft(float* re, float* im, int n) {
    // 位反转
    for (int i = 1, j = 0; i < n; i++) {
        int bit = n >> 1;
        for (; j & bit; bit >>= 1) j ^= bit;
        j ^= bit;
        if (i < j) {
            std::swap(re[i], re[j]);
            std::swap(im[i], im[j]);
        }
    }
    for (int len = 2; len <= n; len <<= 1) {
        float ang = -2.0f * (float)kPi / (float)len;
        float wlenRe = std::cos(ang), wlenIm = std::sin(ang);
        for (int i = 0; i < n; i += len) {
            float wRe = 1.0f, wIm = 0.0f;
            for (int j = 0; j < len / 2; j++) {
                float uRe = re[i + j], uIm = im[i + j];
                float vRe = re[i + j + len / 2] * wRe - im[i + j + len / 2] * wIm;
                float vIm = re[i + j + len / 2] * wIm + im[i + j + len / 2] * wRe;
                re[i + j] = uRe + vRe;
                im[i + j] = uIm + vIm;
                re[i + j + len / 2] = uRe - vRe;
                im[i + j + len / 2] = uIm - vIm;
                float nRe = wRe * wlenRe - wIm * wlenIm;
                float nIm = wRe * wlenIm + wIm * wlenRe;
                wRe = nRe;
                wIm = nIm;
            }
        }
    }
}
} // namespace

void analyzeSpectrum(const int16_t* samples, int count, float* outBands) {
    static float re[kN], im[kN];
    for (int i = 0; i < kSpectrumBands; i++) outBands[i] = 0.0f;
    if (!samples || count <= 0) return;
    // 取最近 kN 个样本（不足补 0）
    int take = std::min(count, kN);
    int offset = count - take;
    for (int i = 0; i < kN; i++) {
        float v = 0.0f;
        if (i < take) {
            float w = 0.5f - 0.5f * std::cos(2.0f * (float)kPi * i / (kN - 1));
            v = (samples[offset + i] / 32768.0f) * w;
        }
        re[i] = v;
        im[i] = 0.0f;
    }
    fft(re, im, kN);
    // 频段：bin 2..400 对数分布（约 94Hz..18.7kHz）
    const int binLo = 2, binHi = 420;
    for (int b = 0; b < kSpectrumBands; b++) {
        float f0 = (float)binLo * std::pow((float)binHi / binLo, (float)b / kSpectrumBands);
        float f1 = (float)binLo * std::pow((float)binHi / binLo, (float)(b + 1) / kSpectrumBands);
        int i0 = std::max(binLo, (int)f0);
        int i1 = std::max(i0 + 1, (int)f1);
        float sum = 0.0f;
        int cnt = 0;
        for (int i = i0; i < i1 && i < kN / 2; i++) {
            float mag = std::sqrt(re[i] * re[i] + im[i] * im[i]);
            sum += mag * mag;
            cnt++;
        }
        float power = cnt > 0 ? sum / cnt : 0.0f;
        // 归一化到 0..1（带低频加权，视觉更均衡）
        float level = std::sqrt(power) * 6.0f;
        float tilt = 1.0f + 0.08f * b;
        level = std::min(1.0f, level * tilt);
        outBands[b] = level;
    }
}

} // namespace player
