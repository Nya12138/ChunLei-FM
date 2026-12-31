#pragma once

#include <SDL.h>
#include <cstdint>
#include <cstddef>
#include <deque>
#include <mutex>
#include <condition_variable>
#include <atomic>
#include <functional>
#include <string>

namespace player {

// 音频输出（SDL2 音频设备：Switch 上走 audout，48kHz 立体声 S16）
class AudioOut {
public:
    bool open();
    void close();
    bool running() const { return dev_ != 0; }

    void setGain(float g); // 0..1.2
    float gain() const { return gain_.load(); }
    void setPaused(bool p);
    bool paused() const { return paused_.load(); }
    void setEnabled(bool e); // 预缓冲完成前不出声
    void clearQueue();

    size_t queuedFrames() const;
    size_t queuedMs() const;

    // 解码线程调用：写入 PCM（立体声 interleaved int16）；队列满时等待，被取消返回 false
    bool push(const int16_t* stereo, size_t frames, const std::function<bool()>& cancelled);

    // 取最近输出样本（单声道，最多 count 点）用于频谱
    int copyTap(int16_t* out, int count) const;

private:
    SDL_AudioDeviceID dev_ = 0;
    mutable std::mutex mu_;
    std::condition_variable cv_;
    std::deque<int16_t> q_;
    size_t maxFrames_ = 48000 * 3;
    std::atomic<float> gain_{0.75f};
    std::atomic<bool> paused_{false};
    std::atomic<bool> enabled_{false};
    float smoothedGain_ = 0.75f;

    mutable std::mutex tapMu_;
    int16_t tap_[2048] = {0};
    int tapWrite_ = 0;
    int tapCount_ = 0;

    static void sdlCallback(void* userdata, Uint8* stream, int len);
    void render(int16_t* out, int frames);
};

// 1024 点 FFT → 16 个对数频段能量（0..1）
constexpr int kSpectrumBands = 16;
void analyzeSpectrum(const int16_t* samples, int count, float* outBands);

} // namespace player
