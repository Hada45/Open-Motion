#ifndef MOTION_NET_H
#define MOTION_NET_H

#include <cstddef>
#include <cstdint>
#include <memory>

namespace motion {

struct NetPoint {
    float x = 0.0f;
    float y = 0.0f;
    float sure = 0.0f;
};

class Net {
public:
    Net(const std::uint8_t* model, std::size_t size, int points);
    ~Net();
    Net(Net&&) noexcept;
    Net& operator=(Net&&) noexcept;

    void reset() noexcept;
    const NetPoint* look(const float* picture, int width, int height, const NetPoint* start);
    void hint(int point, NetPoint place);
    void keep(int point, NetPoint place, bool good);
    void skip(int point, NetPoint place) noexcept;
    void next() noexcept;
    static bool quick() noexcept;

private:
    struct State;
    std::unique_ptr<State> state_;
};

}

#endif
