#include "player.h"
#include "../core/util.h"

#include <mpg123.h>
#include <chrono>
#include <cstring>

namespace player {

bool Player::init() {
    mpg123_init();
    if (!audio_.open()) return false;
    return true;
}

void Player::shutdown() {
    stop();
    audio_.close();
    mpg123_exit();
}

void Player::play(const std::string& stationId, const std::string& name, const std::vector<Candidate>& cands) {
    if (cands.empty()) {
        stop();
        return;
    }
    // 取消旧任务（异步回收旧线程，避免阻塞主线程）
    int newGen = gen_.fetch_add(1) + 1;
    retireWorker();

    audio_.clearQueue();
    audio_.setEnabled(false);
    audio_.setPaused(false);
    paused_.store(false);
    playStartMs_.store(0);
    candIdx_.store(-1);
    candTotal_.store((int)cands.size());
    {
        std::lock_guard<std::mutex> lk(mu_);
        stationId_ = stationId;
        stationName_ = name;
        nowTitle_.clear();
        errorMsg_.clear();
    }
    status_.store(Status::Connecting);
    worker_ = std::thread(&Player::workerLoop, this, newGen, cands);
}

void Player::retireWorker() {
    if (!worker_.joinable()) return;
    std::thread old = std::move(worker_);
    std::thread([t = std::move(old)]() mutable {
        if (t.joinable()) t.join();
    }).detach();
}

void Player::stop() {
    int newGen = gen_.fetch_add(1) + 1;
    (void)newGen;
    retireWorker();
    audio_.clearQueue();
    audio_.setEnabled(false);
    audio_.setPaused(false);
    paused_.store(false);
    playStartMs_.store(0);
    candIdx_.store(-1);
    candTotal_.store(0);
    {
        std::lock_guard<std::mutex> lk(mu_);
        stationId_.clear();
        stationName_.clear();
        nowTitle_.clear();
        errorMsg_.clear();
    }
    status_.store(Status::Idle);
}

void Player::togglePause() {
    Status s = status_.load();
    if (s == Status::Playing || s == Status::Buffering) {
        paused_.store(true);
        audio_.setPaused(true);
        status_.store(Status::Paused);
    } else if (s == Status::Paused) {
        paused_.store(false);
        audio_.setPaused(false);
        status_.store(audio_.queuedMs() >= 400 ? Status::Playing : Status::Buffering);
    }
}

void Player::setVolume(int percent) {
    if (percent < 0) percent = 0;
    if (percent > 100) percent = 100;
    audio_.setGain(percent / 100.0f);
}

void Player::tick() {
    Status s = status_.load();
    if (s == Status::Connecting) {
        if (audio_.queuedMs() >= 700) {
            audio_.setEnabled(true);
            if (playStartMs_.load() == 0) playStartMs_.store(util::nowMs());
            status_.store(Status::Playing);
        }
    } else if (s == Status::Buffering) {
        if (audio_.queuedMs() >= 300) {
            if (playStartMs_.load() == 0) playStartMs_.store(util::nowMs());
            status_.store(Status::Playing);
        }
    } else if (s == Status::Playing) {
        if (!paused_.load() && audio_.queuedMs() == 0) {
            // 解码暂时跟不上（网络抖动）：转缓冲
            status_.store(Status::Buffering);
        }
    }
}

void Player::updateSpectrum() {
    Status s = status_.load();
    if (s == Status::Playing && !paused_.load()) {
        int16_t buf[1024];
        audio_.copyTap(buf, 1024);
        float raw[kSpectrumBands];
        analyzeSpectrum(buf, 1024, raw);
        for (int i = 0; i < kSpectrumBands; i++) {
            float v = raw[i];
            bands_[i] = v > bands_[i] ? v : bands_[i] * 0.84f;
            if (bands_[i] < 0.002f) bands_[i] = 0.0f;
        }
    } else {
        for (int i = 0; i < kSpectrumBands; i++) {
            bands_[i] *= 0.80f;
            if (bands_[i] < 0.002f) bands_[i] = 0.0f;
        }
    }
}

std::string Player::statusText() const {
    Status s = status_.load();
    std::lock_guard<std::mutex> lk(mu_);
    switch (s) {
        case Status::Idle: return "未播放";
        case Status::Connecting: {
            int idx = candIdx_.load();
            int tot = candTotal_.load();
            return "正在连接… (" + std::to_string(idx + 1) + "/" + std::to_string(tot) + ")";
        }
        case Status::Buffering: return "正在缓冲…";
        case Status::Playing: return "正在播放";
        case Status::Paused: return "已暂停";
        case Status::Error: return errorMsg_.empty() ? "播放失败" : ("播放失败：" + errorMsg_);
    }
    return "";
}

std::string Player::stationId() const {
    std::lock_guard<std::mutex> lk(mu_);
    return stationId_;
}

std::string Player::stationName() const {
    std::lock_guard<std::mutex> lk(mu_);
    return stationName_;
}

std::string Player::nowTitle() const {
    std::lock_guard<std::mutex> lk(mu_);
    return nowTitle_;
}

int Player::elapsedSec() const {
    int64_t start = playStartMs_.load();
    if (start == 0) return 0;
    return (int)((util::nowMs() - start) / 1000);
}

int Player::queuedMs() const { return (int)audio_.queuedMs(); }

void Player::workerLoop(int gen, std::vector<Candidate> cands) {
    auto isCancelled = [this, gen]() { return gen_.load() != gen; };
    std::string lastError;

    for (int round = 0; round < 3; round++) {
        if (isCancelled()) return;
        for (size_t i = 0; i < cands.size(); i++) {
            if (isCancelled()) return;
            candIdx_.store((int)i);
            status_.store(Status::Connecting);

            bool produced = false;
            DecodeCallbacks cb;
            cb.cancelled = isCancelled;
            cb.pcm = [this, gen, &produced](const int16_t* pcm, size_t frames) -> bool {
                produced = true;
                return audio_.push(pcm, frames, [this, gen]() { return gen_.load() != gen; });
            };
            cb.title = [this, gen](const std::string& t) {
                std::lock_guard<std::mutex> lk(mu_);
                if (gen_.load() == gen) nowTitle_ = t;
            };

            std::string url = cands[i].url;
            DecodeOutcome o = decodeStream(url, cb);
            if (isCancelled() || o.result == DecodeResult::Cancelled) return;

            if (o.result == DecodeResult::Failed) {
                lastError = o.error;
            } else if (o.result == DecodeResult::Ended) {
                // 直播流意外结束：视作失败换下一候选（除非已产生音频且不可重试）
                lastError = produced ? "播放流已结束" : "该线路没有音频数据";
            }
            if (isCancelled()) return;
            // 直接换下一候选（短等待，避免对上游连续轰炸）
            for (int w = 0; w < 30; w++) {
                if (isCancelled()) return;
                // tick/取消可打断
                if (gen_.load() != gen) return;
                std::this_thread::sleep_for(std::chrono::milliseconds(20));
            }
        }
        // 一轮候选全部失败 → 退避后重试
        if (round < 2) {
            for (int w = 0; w < 60; w++) {
                if (isCancelled()) return;
                std::this_thread::sleep_for(std::chrono::milliseconds(30));
            }
        }
    }
    if (!isCancelled()) {
        {
            std::lock_guard<std::mutex> lk(mu_);
            if (gen_.load() == gen) errorMsg_ = lastError.empty() ? "所有线路均不可用" : lastError;
        }
        audio_.setEnabled(false);
        status_.store(Status::Error);
    }
}

} // namespace player
