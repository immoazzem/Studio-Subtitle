#pragma once
#include <atomic>
#include <cstdint>
#include <limits>
#include <memory>
#include <stdexcept>
#include <utility>

namespace studio::classic {
// One Balanced model process-wide, shared by one-shot and persistent QA jobs.
// Each individual call owns a nonblocking atomic gate (no mutex held across
// calls; callback reentry safely rejects). The active Decoder is only accessed
// while that call's guard is held, and destroyed before releasing the guard.
template<class Decoder> class BalancedSessionRegistry final {
public:
    using Id=std::int64_t;
    template<class Make,class Check>
    Id open(Make&& make,Check&& check) {
        Guard guard(busy_);
        if(active_||generation_==std::numeric_limits<Id>::max())
            throw std::logic_error("Classic Balanced model is already open.");
        check();
        auto local=make();
        if(!local)throw std::logic_error("Classic Balanced model did not open.");
        check(); // failure/cancellation destroys local before releasing gate
        active_=std::move(local);current_=++generation_;
        return current_;
    }
    template<class Work> decltype(auto) decode(Id id,Work&& work) {
        Guard guard(busy_);
        require_current(id);
        return std::forward<Work>(work)(*active_);
    }
    template<class Work> decltype(auto) oneShot(Work&& work) {
        Guard guard(busy_);
        if(active_)throw std::logic_error("Classic Balanced model is already open.");
        return std::forward<Work>(work)();
    }
    void close(Id id) {
        Guard guard(busy_);
        require_current(id);
        // No cancellation callback here. Invalidate only this exact handle.
        current_=0;
        active_.reset();
    }
private:
    struct Guard {
        explicit Guard(std::atomic_flag& busy):busy_(busy) {
            if(busy_.test_and_set(std::memory_order_acquire))
                throw std::logic_error("Classic Balanced model is busy.");
        }
        ~Guard(){busy_.clear(std::memory_order_release);}
        Guard(const Guard&)=delete;
        Guard& operator=(const Guard&)=delete;
        std::atomic_flag& busy_;
    };
    void require_current(Id id) const {
        if(id<=0||id!=current_||!active_)throw std::invalid_argument("Stale Classic Balanced session.");
    }
    std::atomic_flag busy_=ATOMIC_FLAG_INIT;
    std::unique_ptr<Decoder> active_;
    Id generation_=0,current_=0;
};
}
