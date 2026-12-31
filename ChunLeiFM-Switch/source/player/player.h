#pragma once

#include "audio.h"
#include "decoders.h"

#include <atomic>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace player {

enum class Status { Idle, Connecting, Buffering, Playing, Paused, Error };

struct Candidate {
    std::string url;
    std::string label;
};

class Player {
public:
    bool init();
    void shutdown();

    // 主线程调用：切换电台并开始播放候选线路
    void play(const std::string& stationId, const std::string& name, const std::vector<Candidate>& cands);
    void stop();
    void togglePause();
    void setVolume(int percent);
    void tick();             // 主线程每帧调用
    void updateSpectrum();   // 主线程每帧调用

    Status status() const { return status_.load(); }
    std::string statusText() const;
    std::string stationId() const;
    std::string stationName() const;
    std::string nowTitle() const;
    int candidateIndex() const { return candIdx_.load(); }
    int candidateCount() const { return candTotal_.load(); }
    const float* bands() const { return bands_; }
    int elapsedSec() const;
    int queuedMs() const;
    AudioOut& audio() { return audio_; }

private:
    AudioOut audio_;
    std::thread worker_;
    std::atomic<int> gen_{0};
    std::atomic<Status> status_{Status::Idle};
    std::atomic<bool> paused_{false};
    std::atomic<int> candIdx_{-1};
    std::atomic<int> candTotal_{0};
    std::atomic<int64_t> playStartMs_{0};

    mutable std::mutex mu_;
    std::string stationId_, stationName_, nowTitle_, errorMsg_;

    float bands_[kSpectrumBands] = {0.0f};

    void workerLoop(int gen, std::vector<Candidate> cands);
    void retireWorker();
};

} // namespace player
