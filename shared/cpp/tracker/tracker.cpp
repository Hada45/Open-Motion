#include "tracker.h"
#include "net.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <stdexcept>
#include <vector>

namespace motion {
namespace {

constexpr int maximum_levels = 4;
constexpr double minimum_correlation = 0.45;
constexpr int maximum_looks = 6;
constexpr int look_levels = 3;
constexpr int look_radius = 8;
constexpr int recent_radius = 5;
constexpr int point_radius = 10;
constexpr int cloud_radius = 7;
constexpr int camera_radius = 8;
constexpr int camera_columns = 12;
constexpr int camera_rows = 7;
constexpr int maximum_window = 12;
constexpr int window_size = (2 * maximum_window + 1) * (2 * maximum_window + 1);
constexpr double camera_inertia = 0.02;
constexpr double camera_preference = 1.05;
constexpr double working_size = 1024.0;
constexpr float seen_from_here = 0.5f;
constexpr float worth_keeping = 0.6f;
constexpr double exact_correlation = 0.97;
constexpr double clearly_better = 0.1;
constexpr float some_belief = 0.1f;
constexpr double polish_reach = 1.0;
constexpr double minimum_texture = 0.01;
constexpr double visible_correlation = 0.40;
constexpr double anchored_correlation = 0.90;
constexpr double look_correlation = 0.80;
constexpr double found_correlation = 0.88;

struct Image {
    int width = 0;
    int height = 0;
    std::vector<float> pixels;
    std::vector<float> horizontal;
};

struct Patch {
    int radius = 0;
    std::vector<float> values;
    double energy = 0.0;
    double texture = 0.0;
    bool valid = false;
};

struct Warp {
    double x = 0.0;
    double y = 0.0;
    double a = 1.0;
    double b = 0.0;
};

struct Sample {
    double value;
    double gx;
    double gy;
};

struct Look {
    std::array<Patch, look_levels> patch;
    double a = 1.0;
    double b = 0.0;
    unsigned frame = 0;
};

struct PointState {
    Point origin;
    Point held;
    Warp warp;
    double ru = 0.0;
    double rv = 0.0;
    bool usable = false;
    bool visible = false;
    int seen = 0;
    int hidden = 0;
    int look_count = 0;
    std::array<Patch, maximum_levels> anchor;
    std::array<Look, maximum_looks> looks;
    Patch recent;
};

struct Stretch {
    int from = 0;
    int to = 0;
    int reach = 0;
    std::vector<int> first;
    std::vector<float> weight;

    void set(int source, int target) {
        if (from == source && to == target) return;
        from = source;
        to = target;
        const double ratio = static_cast<double>(source) / target;
        reach = ratio > 1.0 ? static_cast<int>(std::ceil(ratio)) + 1 : 2;
        first.assign(target, 0);
        weight.assign(static_cast<std::size_t>(target) * reach, 0.0f);
        for (int i = 0; i < target; ++i) {
            float* w = weight.data() + static_cast<std::size_t>(i) * reach;
            if (ratio > 1.0) {
                const double left = i * ratio;
                const double right = (i + 1) * ratio;
                first[i] = std::min(static_cast<int>(left), source - 1);
                for (int k = 0; k < reach; ++k) {
                    const double cover = std::min(right, first[i] + k + 1.0) - std::max(left, static_cast<double>(first[i] + k));
                    w[k] = static_cast<float>(std::max(0.0, cover) / ratio);
                }
            } else {
                const double x = (i + 0.5) * ratio - 0.5;
                const double low = std::floor(x);
                first[i] = static_cast<int>(low);
                w[1] = static_cast<float>(x - low);
                w[0] = 1.0f - w[1];
            }
        }
    }
};

struct Motion {
    double a = 1.0;
    double b = 0.0;
    double x = 0.0;
    double y = 0.0;
};

double square(double value) {
    return value * value;
}

bool contains(const Image& image, const Warp& warp, int radius) {
    const double extent = radius * (std::abs(warp.a) + std::abs(warp.b));
    return std::isfinite(warp.x) && std::isfinite(warp.y) &&
           std::isfinite(extent) && warp.x - extent >= 0.0 &&
           warp.y - extent >= 0.0 && warp.x + extent < image.width - 1.001 &&
           warp.y + extent < image.height - 1.001;
}

Sample sample_gradient(const Image& image, double x, double y) {
    const int ix = static_cast<int>(x);
    const int iy = static_cast<int>(y);
    const double fx = x - ix;
    const double fy = y - iy;
    const float* row = image.pixels.data() + static_cast<std::size_t>(iy) * image.width + ix;
    const double p00 = row[0];
    const double p10 = row[1];
    const double p01 = row[image.width];
    const double p11 = row[image.width + 1];
    return {p00 + fx * (p10 - p00) + fy * (p01 - p00) +
                fx * fy * (p11 - p10 - p01 + p00),
            (1.0 - fy) * (p10 - p00) + fy * (p11 - p01),
            (1.0 - fx) * (p01 - p00) + fx * (p11 - p10)};
}

double sample(const Image& image, double x, double y) {
    return sample_gradient(image, x, y).value;
}

float filtered_luma(const std::uint8_t* row, int width, int x) {
    return (row[std::max(0, x - 2)] + 4.0f * row[std::max(0, x - 1)] +
            6.0f * row[x] + 4.0f * row[std::min(width - 1, x + 1)] +
            row[std::min(width - 1, x + 2)]) * 0.0625f;
}

void prepare_patch(Patch& patch, int radius) {
    patch.radius = radius;
    patch.values.resize(static_cast<std::size_t>(2 * radius + 1) * (2 * radius + 1));
}

void extract_patch(Patch& patch, const Image& image, const Warp& warp) {
    patch.valid = false;
    patch.energy = 0.0;
    patch.texture = 0.0;
    if (!contains(image, warp, patch.radius)) {
        return;
    }
    double sum = 0.0;
    std::size_t index = 0;
    for (int y = -patch.radius; y <= patch.radius; ++y) {
        for (int x = -patch.radius; x <= patch.radius; ++x) {
            const double value = sample(image, warp.x + warp.a * x - warp.b * y,
                                        warp.y + warp.b * x + warp.a * y);
            patch.values[index++] = static_cast<float>(value);
            sum += value;
        }
    }
    const double mean = sum / patch.values.size();
    for (float& value : patch.values) {
        value = static_cast<float>(value - mean);
        patch.energy += square(value);
    }
    double xx = 0.0;
    double xy = 0.0;
    double yy = 0.0;
    const int side = 2 * patch.radius + 1;
    for (int y = 1; y < side - 1; ++y) {
        for (int x = 1; x < side - 1; ++x) {
            const std::size_t offset = static_cast<std::size_t>(y) * side + x;
            const double gx = 0.5 * (patch.values[offset + 1] - patch.values[offset - 1]);
            const double gy = 0.5 * (patch.values[offset + side] - patch.values[offset - side]);
            xx += gx * gx;
            xy += gx * gy;
            yy += gy * gy;
        }
    }
    const double eigenvalue = 0.5 * (xx + yy - std::hypot(xx - yy, 2.0 * xy));
    patch.texture = std::min(1.0, eigenvalue / (4.0 * square(side - 2)));
    patch.texture *= std::min(1.0, patch.energy / (100.0 * patch.values.size()));
    patch.valid = patch.energy > 1.0 && patch.texture > 0.01;
}

double clamped_sample(const Image& image, double x, double y) {
    return sample(image, std::clamp(x, 0.0, std::max(0.0, image.width - 1.001)),
                  std::clamp(y, 0.0, std::max(0.0, image.height - 1.001)));
}

void extract_clamped(Patch& patch, const Image& image, const Warp& warp) {
    double sum = 0.0;
    std::size_t index = 0;
    for (int y = -patch.radius; y <= patch.radius; ++y) {
        for (int x = -patch.radius; x <= patch.radius; ++x) {
            const double value = clamped_sample(image, warp.x + warp.a * x - warp.b * y,
                                                warp.y + warp.b * x + warp.a * y);
            patch.values[index++] = static_cast<float>(value);
            sum += value;
        }
    }
    const double mean = sum / patch.values.size();
    patch.energy = 0.0;
    for (float& value : patch.values) {
        value = static_cast<float>(value - mean);
        patch.energy += square(value);
    }
    patch.valid = patch.energy > 2.0 * patch.values.size();
}

double clamped_correlation(const Patch& patch, const Image& image, const Warp& warp) {
    double sum = 0.0;
    double sum_square = 0.0;
    double product = 0.0;
    std::size_t index = 0;
    for (int y = -patch.radius; y <= patch.radius; ++y) {
        for (int x = -patch.radius; x <= patch.radius; ++x) {
            const double value = clamped_sample(image, warp.x + warp.a * x - warp.b * y,
                                                warp.y + warp.b * x + warp.a * y);
            sum += value;
            sum_square += value * value;
            product += value * patch.values[index++];
        }
    }
    const double count = static_cast<double>(patch.values.size());
    const double energy = std::max(0.0, sum_square - sum * sum / count);
    return product / std::sqrt((patch.energy + 4.0 * count) * (energy + 4.0 * count));
}

void read_window(const Image& image, double x, double y, int radius, float* output) {
    const int side = 2 * radius + 1;
    const double left = std::floor(x);
    const double top = std::floor(y);
    const float fx = static_cast<float>(x - left);
    const float fy = static_cast<float>(y - top);
    const int ix = static_cast<int>(left) - radius;
    const int iy = static_cast<int>(top) - radius;
    if (ix >= 0 && iy >= 0 && ix + side < image.width && iy + side < image.height) {
        const float w00 = (1.0f - fx) * (1.0f - fy);
        const float w10 = fx * (1.0f - fy);
        const float w01 = (1.0f - fx) * fy;
        const float w11 = fx * fy;
        for (int j = 0; j < side; ++j) {
            const float* row = image.pixels.data() + static_cast<std::size_t>(iy + j) * image.width + ix;
            const float* next = row + image.width;
            for (int i = 0; i < side; ++i) {
                output[i] = w00 * row[i] + w10 * row[i + 1] + w01 * next[i] + w11 * next[i + 1];
            }
            output += side;
        }
        return;
    }
    for (int j = -radius; j <= radius; ++j) {
        for (int i = -radius; i <= radius; ++i) {
            *output++ = static_cast<float>(clamped_sample(image, x + i, y + j));
        }
    }
}

using Pyramid = std::array<Image, maximum_levels>;

bool follow_window(const Pyramid& from, const Pyramid& to, double x, double y,
                   double& u, double& v, int radius, int top_level, double* similarity) {
    const int side = 2 * radius + 1;
    const int count = side * side;
    const int outer = side + 2;
    float wide[(2 * maximum_window + 3) * (2 * maximum_window + 3)];
    float values[window_size];
    float horizontal[window_size];
    float vertical[window_size];
    float current[window_size];
    for (int level = top_level; level >= 0; --level) {
        const double scale = 1.0 / (1 << level);
        read_window(from[level], x * scale, y * scale, radius + 1, wide);
        float mean = 0.0f;
        float mean_x = 0.0f;
        float mean_y = 0.0f;
        for (int j = 0; j < side; ++j) {
            const float* row = wide + (j + 1) * outer + 1;
            for (int i = 0; i < side; ++i) {
                const int index = j * side + i;
                values[index] = row[i];
                horizontal[index] = 0.5f * (row[i + 1] - row[i - 1]);
                vertical[index] = 0.5f * (row[i + outer] - row[i - outer]);
                mean += values[index];
                mean_x += horizontal[index];
                mean_y += vertical[index];
            }
        }
        mean /= count;
        mean_x /= count;
        mean_y /= count;
        float xx = 0.02f * count;
        float yy = 0.02f * count;
        float xy = 0.0f;
        float energy = 0.0f;
        for (int i = 0; i < count; ++i) {
            values[i] -= mean;
            horizontal[i] -= mean_x;
            vertical[i] -= mean_y;
            xx += horizontal[i] * horizontal[i];
            xy += horizontal[i] * vertical[i];
            yy += vertical[i] * vertical[i];
            energy += values[i] * values[i];
        }
        const double determinant = double(xx) * yy - double(xy) * xy;
        double du = u * scale;
        double dv = v * scale;
        for (int iteration = 0; iteration < 10; ++iteration) {
            read_window(to[level], x * scale + du, y * scale + dv, radius, current);
            float average = 0.0f;
            for (int i = 0; i < count; ++i) {
                average += current[i];
            }
            average /= count;
            float ex = 0.0f;
            float ey = 0.0f;
            for (int i = 0; i < count; ++i) {
                const float error = current[i] - average - values[i];
                ex += error * horizontal[i];
                ey += error * vertical[i];
            }
            double step_x = -(double(yy) * ex - double(xy) * ey) / determinant;
            double step_y = -(double(xx) * ey - double(xy) * ex) / determinant;
            const double length = std::hypot(step_x, step_y);
            if (!std::isfinite(length)) {
                return false;
            }
            if (length > 2.0) {
                step_x *= 2.0 / length;
                step_y *= 2.0 / length;
            }
            du += step_x;
            dv += step_y;
            if (length < 0.02) {
                break;
            }
        }
        if (level == 0 && similarity != nullptr) {
            read_window(to[0], x + du, y + dv, radius, current);
            float average = 0.0f;
            for (int i = 0; i < count; ++i) {
                average += current[i];
            }
            average /= count;
            float other = 0.0f;
            float product = 0.0f;
            for (int i = 0; i < count; ++i) {
                const float value = current[i] - average;
                other += value * value;
                product += value * values[i];
            }
            *similarity = product / std::sqrt((double(energy) + 4.0 * count) * (double(other) + 4.0 * count));
        }
        u = du / scale;
        v = dv / scale;
    }
    return true;
}

double follow(const Pyramid& from, const Pyramid& to, double x, double y, double guess_u, double guess_v,
              int radius, bool retry, double& u, double& v, double& similarity) {
    double best = std::numeric_limits<double>::infinity();
    for (int attempt = 0; attempt < (retry ? 2 : 1); ++attempt) {
        double forward_u = attempt == 0 ? guess_u : 0.0;
        double forward_v = attempt == 0 ? guess_v : 0.0;
        double score = 0.0;
        const int top_level = attempt == 0 ? 2 : 3;
        if (!follow_window(from, to, x, y, forward_u, forward_v, radius, top_level, &score)) {
            continue;
        }
        double back_u = -forward_u;
        double back_v = -forward_v;
        if (!follow_window(to, from, x + forward_u, y + forward_v, back_u, back_v, radius, top_level, nullptr)) {
            continue;
        }
        const double error = std::hypot(forward_u + back_u, forward_v + back_v);
        if (error < best - 0.05) {
            best = error;
            u = forward_u;
            v = forward_v;
            similarity = score;
        }
        if (best < 0.5) {
            break;
        }
    }
    return best;
}

template <std::size_t Capacity>
double weighted_median(const std::array<double, Capacity>& values, const std::array<double, Capacity>& weights, int count) {
    std::array<int, Capacity> order;
    double total = 0.0;
    for (int i = 0; i < count; ++i) {
        order[i] = i;
        total += weights[i];
    }
    std::sort(order.begin(), order.begin() + count, [&](int left, int right) {
        return values[left] < values[right] || (values[left] == values[right] && left < right);
    });
    double sum = 0.0;
    for (int i = 0; i < count; ++i) {
        sum += weights[order[i]];
        if (sum >= 0.5 * total) {
            return values[order[i]];
        }
    }
    return values[order[count - 1]];
}

double correlation(const Patch& patch, const Image& image, const Warp& warp) {
    if (!patch.valid || !contains(image, warp, patch.radius)) {
        return -1.0;
    }
    double sum = 0.0;
    double sum_square = 0.0;
    double product = 0.0;
    std::size_t index = 0;
    for (int y = -patch.radius; y <= patch.radius; ++y) {
        for (int x = -patch.radius; x <= patch.radius; ++x) {
            const double value = sample(image, warp.x + warp.a * x - warp.b * y,
                                        warp.y + warp.b * x + warp.a * y);
            sum += value;
            sum_square += value * value;
            product += value * patch.values[index++];
        }
    }
    const double energy = sum_square - sum * sum / patch.values.size();
    if (energy < patch.values.size()) {
        return -1.0;
    }
    return std::clamp(product / std::sqrt(patch.energy * energy), -1.0, 1.0);
}

bool solve(double matrix[4][4], double right[4], double answer[4]) {
    double maximum = 0.0;
    for (int i = 0; i < 4; ++i) {
        maximum = std::max(maximum, matrix[i][i]);
    }
    for (int column = 0; column < 4; ++column) {
        int pivot = column;
        for (int row = column + 1; row < 4; ++row) {
            if (std::abs(matrix[row][column]) > std::abs(matrix[pivot][column])) {
                pivot = row;
            }
        }
        if (std::abs(matrix[pivot][column]) < std::max(1e-8, maximum * 1e-7)) {
            return false;
        }
        if (pivot != column) {
            for (int j = column; j < 4; ++j) {
                std::swap(matrix[pivot][j], matrix[column][j]);
            }
            std::swap(right[pivot], right[column]);
        }
        for (int row = column + 1; row < 4; ++row) {
            const double factor = matrix[row][column] / matrix[column][column];
            for (int j = column + 1; j < 4; ++j) {
                matrix[row][j] -= factor * matrix[column][j];
            }
            right[row] -= factor * right[column];
        }
    }
    for (int row = 3; row >= 0; --row) {
        double value = right[row];
        for (int column = row + 1; column < 4; ++column) {
            value -= matrix[row][column] * answer[column];
        }
        answer[row] = value / matrix[row][row];
        if (!std::isfinite(answer[row])) {
            return false;
        }
    }
    return true;
}

bool allowed_shape(const Warp& warp, double reference_scale) {
    const double scale = std::hypot(warp.a, warp.b);
    return scale >= 0.25 && scale <= 4.0 &&
           scale >= reference_scale * 0.75 && scale <= reference_scale * 1.34;
}

double refine(const Patch& patch, const Image& image, Warp& warp,
              double reference_scale, int iterations, std::vector<Sample>& samples) {
    double score = correlation(patch, image, warp);
    if (score < -0.5) {
        return score;
    }
    const double count = static_cast<double>(patch.values.size());
    const double radius = patch.radius;
    for (int iteration = 0; iteration < iterations; ++iteration) {
        double sum = 0.0;
        double sum_square = 0.0;
        double sum_j[4]{};
        double sum_ij[4]{};
        std::size_t index = 0;
        for (int y = -patch.radius; y <= patch.radius; ++y) {
            for (int x = -patch.radius; x <= patch.radius; ++x) {
                const Sample value = sample_gradient(image, warp.x + warp.a * x - warp.b * y,
                                                     warp.y + warp.b * x + warp.a * y);
                samples[index++] = value;
                const double jacobian[4] = {value.gx, value.gy,
                    (value.gx * x + value.gy * y) / radius,
                    (-value.gx * y + value.gy * x) / radius};
                sum += value.value;
                sum_square += value.value * value.value;
                for (int j = 0; j < 4; ++j) {
                    sum_j[j] += jacobian[j];
                    sum_ij[j] += value.value * jacobian[j];
                }
            }
        }
        const double mean = sum / count;
        const double energy = sum_square - sum * mean;
        if (energy < count) {
            break;
        }
        const double gain = std::sqrt(energy / patch.energy);
        double projection[4];
        for (int j = 0; j < 4; ++j) {
            projection[j] = (sum_ij[j] - mean * sum_j[j]) / energy;
            sum_j[j] /= count;
        }
        double matrix[4][4]{};
        double right[4]{};
        index = 0;
        for (int y = -patch.radius; y <= patch.radius; ++y) {
            for (int x = -patch.radius; x <= patch.radius; ++x) {
                const Sample value = samples[index];
                const double centered = value.value - mean;
                const double residual = centered - gain * patch.values[index++];
                double jacobian[4] = {value.gx, value.gy,
                    (value.gx * x + value.gy * y) / radius,
                    (-value.gx * y + value.gy * x) / radius};
                const double weight = std::min(1.0, 15.0 / std::max(0.001, std::abs(residual)));
                for (int j = 0; j < 4; ++j) {
                    jacobian[j] -= sum_j[j] + centered * projection[j];
                }
                for (int row = 0; row < 4; ++row) {
                    right[row] -= weight * jacobian[row] * residual;
                    for (int column = row; column < 4; ++column) {
                        matrix[row][column] += weight * jacobian[row] * jacobian[column];
                    }
                }
            }
        }
        for (int row = 0; row < 4; ++row) {
            for (int column = 0; column < row; ++column) {
                matrix[row][column] = matrix[column][row];
            }
        }
        double step[4]{};
        if (!solve(matrix, right, step)) {
            break;
        }
        const double movement = std::hypot(step[0], step[1]) + std::hypot(step[2], step[3]);
        if (movement < 0.003) {
            break;
        }
        double fraction = std::min(1.0, 3.0 / movement);
        bool improved = false;
        for (int attempt = 0; attempt < 6; ++attempt) {
            Warp candidate{warp.x + fraction * step[0], warp.y + fraction * step[1],
                           warp.a + fraction * step[2] / radius,
                           warp.b + fraction * step[3] / radius};
            const double next_score = allowed_shape(candidate, reference_scale)
                ? correlation(patch, image, candidate) : -1.0;
            if (next_score > score + 1e-9) {
                warp = candidate;
                const double improvement = next_score - score;
                score = next_score;
                improved = true;
                if (improvement < 1e-8 || fraction * movement < 0.003) {
                    return score;
                }
                break;
            }
            fraction *= 0.5;
        }
        if (!improved) {
            break;
        }
    }
    return score;
}

Transform fit(const std::array<PointState, 4>& states, const Result& result,
              unsigned mask) {
    double weight_sum = 0.0;
    Point source;
    Point target;
    for (std::size_t i = 0; i < result.count; ++i) {
        if ((mask & (1U << i)) == 0) {
            continue;
        }
        const double weight = square(result.points[i].confidence);
        weight_sum += weight;
        source.x += weight * states[i].origin.x;
        source.y += weight * states[i].origin.y;
        target.x += weight * result.points[i].position.x;
        target.y += weight * result.points[i].position.y;
    }
    if (weight_sum <= 0.0) {
        return {};
    }
    source.x /= weight_sum;
    source.y /= weight_sum;
    target.x /= weight_sum;
    target.y /= weight_sum;
    double denominator = 0.0;
    double real = 0.0;
    double imaginary = 0.0;
    for (std::size_t i = 0; i < result.count; ++i) {
        if ((mask & (1U << i)) == 0) {
            continue;
        }
        const double weight = square(result.points[i].confidence);
        const double x = states[i].origin.x - source.x;
        const double y = states[i].origin.y - source.y;
        const double u = result.points[i].position.x - target.x;
        const double v = result.points[i].position.y - target.y;
        denominator += weight * (x * x + y * y);
        real += weight * (x * u + y * v);
        imaginary += weight * (x * v - y * u);
    }
    Transform transform;
    if (denominator > 1e-12 && result.count > 1) {
        transform.a = real / denominator;
        transform.b = imaginary / denominator;
    }
    transform.tx = target.x - transform.a * source.x + transform.b * source.y;
    transform.ty = target.y - transform.b * source.x - transform.a * source.y;
    return transform;
}

int bit_count(unsigned mask) {
    int count = 0;
    while (mask != 0) {
        count += static_cast<int>(mask & 1U);
        mask >>= 1U;
    }
    return count;
}

Transform relative_transform(const Transform& current, const Transform& previous) {
    const double denominator = square(previous.a) + square(previous.b);
    Transform result;
    result.a = (current.a * previous.a + current.b * previous.b) / denominator;
    result.b = (current.b * previous.a - current.a * previous.b) / denominator;
    result.tx = current.tx - result.a * previous.tx + result.b * previous.ty;
    result.ty = current.ty - result.b * previous.tx - result.a * previous.ty;
    return result;
}

}

struct Tracker::State {
    std::unique_ptr<Net> net;
    Stretch across;
    Stretch down;
    std::vector<float> lines;
    std::vector<float> picture;
    int fine_width = 0;
    int fine_height = 0;
    Options options;
    std::size_t count;
    std::array<PointState, 4> points;
    Pyramid previous;
    Pyramid pyramid;
    std::vector<Sample> samples;
    Transform group;
    Motion camera;
    double unit = 1.0;
    int width = 0;
    int height = 0;
    unsigned frame = 0;
    bool initialized = false;

    State(const Point* positions, std::size_t point_count, Options settings)
        : options(settings), count(point_count) {
        const int side = 2 * std::max(options.patch_radius, look_radius) + 1;
        samples.resize(static_cast<std::size_t>(side) * side);
        for (std::size_t i = 0; i < count; ++i) {
            points[i].origin = positions[i];
            for (int level = 0; level < options.pyramid_levels; ++level) {
                const int divisor = 1 << level;
                prepare_patch(points[i].anchor[level], std::max(4, (options.patch_radius + divisor - 1) / divisor));
            }
            for (Look& look : points[i].looks) {
                for (Patch& patch : look.patch) {
                    prepare_patch(patch, look_radius);
                }
            }
            prepare_patch(points[i].recent, recent_radius);
        }
    }

    void allocate(int frame_width, int frame_height) {
        const int target_width = frame_width;
        const int target_height = frame_height;
        width = height = 0;
        initialized = false;
        for (int level = 0; level < maximum_levels; ++level) {
            for (Image* image : {&pyramid[level], &previous[level]}) {
                image->width = frame_width;
                image->height = frame_height;
                image->pixels.resize(static_cast<std::size_t>(frame_width) * frame_height);
                if (level + 1 < maximum_levels) {
                    image->horizontal.resize(static_cast<std::size_t>(level == 0 ? frame_width :
                        (frame_width + 1) / 2) * frame_height);
                }
            }
            frame_width = (frame_width + 1) / 2;
            frame_height = (frame_height + 1) / 2;
        }
        width = target_width;
        height = target_height;
        unit = std::clamp(std::min(width, height) / 480.0, 0.5, 4.0);
        if (net) {
            const double size = working_size / std::sqrt(static_cast<double>(width) * height);
            fine_width = std::max(1, static_cast<int>(std::lround(width * size / 64.0))) * 64;
            fine_height = std::max(1, static_cast<int>(std::lround(height * size / 64.0))) * 64;
            across.set(width, fine_width);
            down.set(height, fine_height);
            lines.resize(static_cast<std::size_t>(fine_width) * height);
            picture.resize(static_cast<std::size_t>(fine_width) * fine_height);
        }
    }

    void shrink(Frame frame) {
        for (int y = 0; y < height; ++y) {
            const std::uint8_t* source = frame.data + static_cast<std::size_t>(y) * frame.stride;
            float* to = lines.data() + static_cast<std::size_t>(y) * fine_width;
            for (int x = 0; x < fine_width; ++x) {
                const float* w = across.weight.data() + static_cast<std::size_t>(x) * across.reach;
                float sum = 0.0f;
                for (int k = 0; k < across.reach; ++k) sum += w[k] * source[std::clamp(across.first[x] + k, 0, width - 1)];
                to[x] = sum;
            }
        }
        for (int y = 0; y < fine_height; ++y) {
            const float* w = down.weight.data() + static_cast<std::size_t>(y) * down.reach;
            float* to = picture.data() + static_cast<std::size_t>(y) * fine_width;
            std::fill(to, to + fine_width, -16.0f / 219.0f);
            for (int k = 0; k < down.reach; ++k) {
                const float* from = lines.data() + static_cast<std::size_t>(std::clamp(down.first[y] + k, 0, height - 1)) * fine_width;
                const float scale = w[k] / 219.0f;
                for (int x = 0; x < fine_width; ++x) to[x] += scale * from[x];
            }
        }
    }

    NetPoint fine(double x, double y) const {
        return {static_cast<float>((x + 0.5) * fine_width / width - 0.5), static_cast<float>((y + 0.5) * fine_height / height - 0.5), 1.0f};
    }
    Point full(NetPoint p) const { return {(p.x + 0.5) * width / fine_width - 0.5, (p.y + 0.5) * height / fine_height - 0.5}; }

    void build_pyramid(Frame frame) {
        Image& base = pyramid[0];
        for (int y = 0; y < height; ++y) {
            const std::uint8_t* source = frame.data + static_cast<std::size_t>(y) * frame.stride;
            float* destination = base.horizontal.data() + static_cast<std::size_t>(y) * width;
            int x = 0;
            for (; x < std::min(width, 2); ++x) {
                destination[x] = filtered_luma(source, width, x);
            }
            for (; x < width - 2; ++x) {
                destination[x] = (source[x - 2] + 4.0f * source[x - 1] + 6.0f * source[x] +
                                  4.0f * source[x + 1] + source[x + 2]) * 0.0625f;
            }
            for (; x < width; ++x) {
                destination[x] = filtered_luma(source, width, x);
            }
        }
        for (int y = 0; y < height; ++y) {
            const float* rows[5];
            for (int k = 0; k < 5; ++k) {
                rows[k] = base.horizontal.data() +
                    static_cast<std::size_t>(std::clamp(y + k - 2, 0, height - 1)) * width;
            }
            float* destination = base.pixels.data() + static_cast<std::size_t>(y) * width;
            for (int x = 0; x < width; ++x) {
                destination[x] = (rows[0][x] + 4.0f * rows[1][x] + 6.0f * rows[2][x] +
                                  4.0f * rows[3][x] + rows[4][x]) * 0.0625f;
            }
        }
        for (int level = 1; level < maximum_levels; ++level) {
            Image& source = pyramid[level - 1];
            Image& destination = pyramid[level];
            for (int y = 0; y < source.height; ++y) {
                const float* row = source.pixels.data() + static_cast<std::size_t>(y) * source.width;
                float* output = source.horizontal.data() + static_cast<std::size_t>(y) * destination.width;
                for (int x = 0; x < destination.width; ++x) {
                    const int center = 2 * x;
                    output[x] = (row[std::max(0, center - 2)] +
                        4.0f * row[std::max(0, center - 1)] + 6.0f * row[center] +
                        4.0f * row[std::min(source.width - 1, center + 1)] +
                        row[std::min(source.width - 1, center + 2)]) * 0.0625f;
                }
            }
            for (int y = 0; y < destination.height; ++y) {
                const int center = 2 * y;
                const float* rows[5];
                for (int k = 0; k < 5; ++k) {
                    rows[k] = source.horizontal.data() +
                        static_cast<std::size_t>(std::clamp(center + k - 2, 0, source.height - 1)) * destination.width;
                }
                float* output = destination.pixels.data() + static_cast<std::size_t>(y) * destination.width;
                for (int x = 0; x < destination.width; ++x) {
                    output[x] = (rows[0][x] + 4.0f * rows[1][x] + 6.0f * rows[2][x] +
                                 4.0f * rows[3][x] + rows[4][x]) * 0.0625f;
                }
            }
        }
    }

    Result initialize() {
        group = {};
        camera = {};
        frame = 0;
        Result result;
        result.count = count;
        unsigned mask = 0;
        for (std::size_t i = 0; i < count; ++i) {
            PointState& point = points[i];
            point.warp = {point.origin.x, point.origin.y, 1.0, 0.0};
            point.ru = point.rv = 0.0;
            point.seen = point.hidden = point.look_count = 0;
            for (int level = 0; level < options.pyramid_levels; ++level) {
                const double divisor = 1 << level;
                extract_patch(point.anchor[level], pyramid[level],
                              {point.origin.x / divisor, point.origin.y / divisor, 1.0, 0.0});
            }
            result.points[i].position = point.origin;
            result.points[i].confidence = point.anchor[0].valid ? point.anchor[0].texture : 0.0;
            if (!point.anchor[0].valid) {
                for (int radius = std::min(options.patch_radius, look_radius); radius >= 4; radius /= 2) {
                    Patch& patch = point.looks[0].patch[0];
                    patch.radius = radius;
                    patch.values.resize(static_cast<std::size_t>(2 * radius + 1) * (2 * radius + 1));
                    extract_patch(patch, pyramid[0], point.warp);
                    result.points[i].confidence = std::max(result.points[i].confidence, patch.valid ? patch.texture : 0.0);
                }
                prepare_patch(point.looks[0].patch[0], look_radius);
            }
            point.usable = point.visible = result.points[i].confidence >= minimum_texture;
            result.points[i].lost = !point.usable;
            if (point.usable) {
                remember(point);
                mask |= 1U << i;
            }
        }
        result.lost = bit_count(mask) < (count == 1 ? 1 : 2);
        initialized = true;
        if (net) {
            std::array<NetPoint, 4> places{};
            for (std::size_t i = 0; i < count; ++i) places[i] = fine(points[i].origin.x, points[i].origin.y);
            led = frame;
            shrink(current);
            net->reset();
            net->look(picture.data(), fine_width, fine_height, places.data());
            for (std::size_t i = 0; i < count; ++i) net->keep(static_cast<int>(i), places[i], false);
            net->next();
        }
        return result;
    }

    void remember(PointState& point) {
        if (point.look_count == maximum_looks) {
            for (int i = 1; i + 1 < maximum_looks; ++i) {
                std::swap(point.looks[i], point.looks[i + 1]);
            }
            --point.look_count;
        }
        Look& look = point.looks[point.look_count++];
        for (int level = 0; level < look_levels; ++level) {
            const double divisor = 1 << level;
            extract_clamped(look.patch[level], pyramid[level],
                            {point.warp.x / divisor, point.warp.y / divisor, 1.0, 0.0});
        }
        look.a = point.warp.a;
        look.b = point.warp.b;
        look.frame = frame;
    }

    Motion move_camera() const {
        const Image& before = previous[3];
        const Image& after = pyramid[3];
        const int reach = std::min(14, std::min(before.width, before.height) / 3);
        double sum = 0.0;
        for (std::size_t i = 0; i < before.pixels.size(); ++i) {
            sum += after.pixels[i] - before.pixels[i];
        }
        const float offset = static_cast<float>(sum / before.pixels.size());
        const double expected_x = camera.x / 8.0;
        const double expected_y = camera.y / 8.0;
        double best = std::numeric_limits<double>::infinity();
        int best_x = 0;
        int best_y = 0;
        for (int dy = -reach; dy <= reach; ++dy) {
            for (int dx = -reach; dx <= reach; ++dx) {
                float total = 0.0f;
                int used = 0;
                for (int y = std::max(0, -dy); y < std::min(before.height, before.height - dy); y += 2) {
                    const float* row = before.pixels.data() + static_cast<std::size_t>(y) * before.width;
                    const float* other = after.pixels.data() + static_cast<std::size_t>(y + dy) * after.width + dx;
                    for (int x = std::max(0, -dx); x < std::min(before.width, before.width - dx); x += 2) {
                        total += std::min(40.0f, std::abs(other[x] - row[x] - offset));
                        ++used;
                    }
                }
                const double distance = std::min(std::hypot(dx, dy), std::hypot(dx - expected_x, dy - expected_y));
                const double cost = total / std::max(1, used) + camera_inertia * distance;
                if (cost < best) {
                    best = cost;
                    best_x = dx;
                    best_y = dy;
                }
            }
        }
        Motion far{1.0, 0.0, best_x * 8.0, best_y * 8.0};
        const double far_score = measure_camera(far);
        if (std::hypot(best_x - expected_x, best_y - expected_y) < 1.0) {
            return far;
        }
        Motion steady{1.0, 0.0, camera.x, camera.y};
        const double steady_score = measure_camera(steady);
        return far_score >= steady_score * camera_preference ? far : steady;
    }

    double measure_camera(Motion& motion) const {
        const double start_x = motion.x;
        const double start_y = motion.y;
        std::array<double, camera_columns * camera_rows> x;
        std::array<double, camera_columns * camera_rows> y;
        std::array<double, camera_columns * camera_rows> u;
        std::array<double, camera_columns * camera_rows> v;
        std::array<double, camera_columns * camera_rows> trust;
        int found = 0;
        for (int row = 0; row < camera_rows; ++row) {
            for (int column = 0; column < camera_columns; ++column) {
                const double px = (column + 0.5) * width / camera_columns;
                const double py = (row + 0.5) * height / camera_rows;
                double du = 0.0;
                double dv = 0.0;
                double similarity = 0.0;
                const double error = follow(previous, pyramid, px, py, start_x, start_y,
                                            camera_radius, false, du, dv, similarity);
                if (error < 1.0 && similarity > 0.8) {
                    x[found] = px - 0.5 * width;
                    y[found] = py - 0.5 * height;
                    u[found] = x[found] + du;
                    v[found] = y[found] + dv;
                    trust[found] = square((similarity - 0.8) / 0.2);
                    ++found;
                }
            }
        }
        if (found < 8) {
            return 0.0;
        }
        const auto distance = [&](const Motion& m, int i) {
            return std::hypot(m.a * x[i] - m.b * y[i] + m.x - u[i], m.b * x[i] + m.a * y[i] + m.y - v[i]);
        };
        double best_score = 0.0;
        std::uint32_t random = 1;
        for (int attempt = 0; attempt < 120; ++attempt) {
            random = random * 1103515245U + 12345U;
            const int i = static_cast<int>((random >> 8) % found);
            random = random * 1103515245U + 12345U;
            const int j = static_cast<int>((random >> 8) % found);
            const double dx = x[j] - x[i];
            const double dy = y[j] - y[i];
            const double length = dx * dx + dy * dy;
            if (length < 1000.0) {
                continue;
            }
            const double du = u[j] - u[i];
            const double dv = v[j] - v[i];
            Motion candidate{(dx * du + dy * dv) / length, (dx * dv - dy * du) / length, 0.0, 0.0};
            const double scale = std::hypot(candidate.a, candidate.b);
            if (scale < 0.8 || scale > 1.25) {
                continue;
            }
            candidate.x = u[i] - candidate.a * x[i] + candidate.b * y[i];
            candidate.y = v[i] - candidate.b * x[i] - candidate.a * y[i];
            double score = 0.0;
            for (int k = 0; k < found; ++k) {
                score += std::max(0.0, 1.0 - distance(candidate, k) / 3.0);
            }
            if (score > best_score) {
                best_score = score;
                motion = candidate;
            }
        }
        double tolerance = 4.0;
        for (int iteration = 0; iteration < 4; ++iteration) {
            double total = 0.0;
            double mx = 0.0;
            double my = 0.0;
            double mu = 0.0;
            double mv = 0.0;
            std::array<double, camera_columns * camera_rows> weight;
            for (int k = 0; k < found; ++k) {
                weight[k] = std::max(0.0, 1.0 - distance(motion, k) / tolerance);
                total += weight[k];
                mx += weight[k] * x[k];
                my += weight[k] * y[k];
                mu += weight[k] * u[k];
                mv += weight[k] * v[k];
            }
            if (total < 3.0) {
                break;
            }
            mx /= total;
            my /= total;
            mu /= total;
            mv /= total;
            double spread = 0.0;
            double real = 0.0;
            double imaginary = 0.0;
            for (int k = 0; k < found; ++k) {
                const double dx = x[k] - mx;
                const double dy = y[k] - my;
                spread += weight[k] * (dx * dx + dy * dy);
                real += weight[k] * (dx * (u[k] - mu) + dy * (v[k] - mv));
                imaginary += weight[k] * (dx * (v[k] - mv) - dy * (u[k] - mu));
            }
            if (spread < 1000.0) {
                break;
            }
            motion.a = real / spread;
            motion.b = imaginary / spread;
            motion.x = mu - motion.a * mx + motion.b * my;
            motion.y = mv - motion.b * mx - motion.a * my;
            tolerance = std::max(1.5, tolerance * 0.7);
        }
        double score = 0.0;
        for (int k = 0; k < found; ++k) {
            score += trust[k] * std::max(0.0, 1.0 - distance(motion, k) / 3.0);
        }
        return score;
    }

    Point carried(const Warp& warp) const {
        const double x = warp.x - 0.5 * width;
        const double y = warp.y - 0.5 * height;
        return {camera.a * x - camera.b * y + camera.x + 0.5 * width,
                camera.b * x + camera.a * y + camera.y + 0.5 * height};
    }

    bool inside(const Warp& warp) const {
        return warp.x >= 0.0 && warp.y >= 0.0 && warp.x <= width - 1.0 && warp.y <= height - 1.0;
    }

    static Warp seen_from(const Look& look, const Warp& warp) {
        const double scale = square(look.a) + square(look.b);
        return {warp.x, warp.y, (warp.a * look.a + warp.b * look.b) / scale,
                (warp.b * look.a - warp.a * look.b) / scale};
    }

    static Warp from_look(const Look& look, const Warp& warp) {
        return {warp.x, warp.y, warp.a * look.a - warp.b * look.b, warp.b * look.a + warp.a * look.b};
    }

    Warp surroundings(const PointState& point, const Warp& start, int& found) const {
        constexpr int span = 3;
        constexpr std::size_t capacity = (2 * span + 1) * (2 * span + 1);
        std::array<double, capacity> x;
        std::array<double, capacity> y;
        std::array<double, capacity> u;
        std::array<double, capacity> v;
        std::array<double, capacity> weight;
        found = 0;
        const double spacing = 16.0 * unit / span;
        const double shade = clamped_sample(previous[1], 0.5 * point.warp.x, 0.5 * point.warp.y);
        for (int row = -span; row <= span; ++row) {
            for (int column = -span; column <= span; ++column) {
                const double px = point.warp.x + column * spacing;
                const double py = point.warp.y + row * spacing;
                if (px < 1.0 || py < 1.0 || px > width - 2.0 || py > height - 2.0) {
                    continue;
                }
                double du = 0.0;
                double dv = 0.0;
                double similarity = 0.0;
                if (follow(previous, pyramid, px, py, start.x, start.y, cloud_radius, true, du, dv, similarity) > 1.5) {
                    continue;
                }
                const double contrast = clamped_sample(previous[1], 0.5 * px, 0.5 * py) - shade;
                x[found] = column * spacing;
                y[found] = row * spacing;
                u[found] = du;
                v[found] = dv;
                weight[found] = std::exp(-(row * row + column * column) / 4.0 - contrast * contrast / 1800.0);
                ++found;
            }
        }
        if (found < 4) {
            return {start.x, start.y, 0.0, 0.0};
        }
        const double du = weighted_median(u, weight, found);
        const double dv = weighted_median(v, weight, found);
        double spread = 0.0;
        double real = 0.0;
        double imaginary = 0.0;
        for (int i = 0; i < found; ++i) {
            if (std::hypot(u[i] - du, v[i] - dv) > 2.0 * unit) {
                continue;
            }
            const double tx = x[i] + u[i] - du;
            const double ty = y[i] + v[i] - dv;
            spread += weight[i] * (x[i] * x[i] + y[i] * y[i]);
            real += weight[i] * (x[i] * tx + y[i] * ty);
            imaginary += weight[i] * (x[i] * ty - y[i] * tx);
        }
        if (spread <= 1.0) {
            return {du, dv, 1.0, 0.0};
        }
        return {du, dv, std::clamp(real / spread, 0.93, 1.07), std::clamp(imaginary / spread, -0.07, 0.07)};
    }

    bool follow_point(PointState& point, Warp& found, double& score) {
        const Point moved = carried(point.warp);
        Warp motion{moved.x - point.warp.x, moved.y - point.warp.y, 0.0, 0.0};
        const Warp camera_motion = motion;
        double similarity = 0.0;
        double u = motion.x;
        double v = motion.y;
        const double error = follow(previous, pyramid, point.warp.x, point.warp.y, motion.x, motion.y,
                                    point_radius, true, u, v, similarity);
        int support = 0;
        motion = surroundings(point, {u, v, 0.0, 0.0}, support);
        const bool supported = motion.a != 0.0 || motion.b != 0.0;
        const bool visible = error < 1.5 || support >= 8;
        Warp warp{point.warp.x + motion.x, point.warp.y + motion.y, point.warp.a, point.warp.b};
        if (supported) {
            warp.a = point.warp.a * motion.a - point.warp.b * motion.b;
            warp.b = point.warp.a * motion.b + point.warp.b * motion.a;
        }
        if (!visible || !std::isfinite(warp.x) || !std::isfinite(warp.y)) {
            return false;
        }
        const double reference_scale = std::hypot(warp.a, warp.b);
        bool corrected = false;
        score = -1.0;
        if (point.anchor[0].valid) {
            Warp candidate = warp;
            for (int level = 1; level >= 0; --level) {
                if (!point.anchor[level].valid) {
                    continue;
                }
                const double divisor = 1 << level;
                Warp local{candidate.x / divisor, candidate.y / divisor, candidate.a, candidate.b};
                refine(point.anchor[level], pyramid[level], local, reference_scale, options.max_iterations, samples);
                candidate = {local.x * divisor, local.y * divisor, local.a, local.b};
            }
            const double value = correlation(point.anchor[0], pyramid[0], candidate);
            if (value > anchored_correlation && std::hypot(candidate.x - warp.x, candidate.y - warp.y) < 3.0 * unit) {
                warp = candidate;
                score = value;
                corrected = true;
            }
        }
        for (int i = 0; i < point.look_count; ++i) {
            const Look& look = point.looks[i];
            Warp candidate = seen_from(look, warp);
            double value = clamped_correlation(look.patch[0], pyramid[0], candidate);
            if (!corrected && look.patch[0].valid) {
                const double scale = std::hypot(candidate.a, candidate.b);
                if (i == 0) {
                    const Warp half{candidate.x * 0.5, candidate.y * 0.5, candidate.a, candidate.b};
                    Warp local = half;
                    refine(look.patch[1], pyramid[1], local, scale, 10, samples);
                    candidate = {local.x * 2.0, local.y * 2.0, local.a, local.b};
                }
                refine(look.patch[0], pyramid[0], candidate, scale, 10, samples);
                const double refined = clamped_correlation(look.patch[0], pyramid[0], candidate);
                if (refined > look_correlation && std::hypot(candidate.x - warp.x, candidate.y - warp.y) < 2.0 * unit) {
                    if (i == 0) {
                        warp = from_look(look, candidate);
                    } else {
                        warp.x = candidate.x;
                        warp.y = candidate.y;
                    }
                    value = refined;
                    corrected = true;
                }
            }
            score = std::max(score, value);
        }
        if (score < visible_correlation || !inside(warp)) {
            return false;
        }
        const double ru = warp.x - point.warp.x - camera_motion.x;
        const double rv = warp.y - point.warp.y - camera_motion.y;
        if (point.seen > 3 && std::hypot(ru - point.ru, rv - point.rv) > 4.0 * unit) {
            extract_clamped(point.recent, previous[0], point.warp);
            if (clamped_correlation(point.recent, pyramid[0], warp) < look_correlation) {
                return false;
            }
        }
        point.ru = ru;
        point.rv = rv;
        found = warp;
        return true;
    }

    bool find_again(PointState& point, const Warp& start, Warp& found, double& score) {
        const double limit = std::min(48.0, 16.0 + 4.0 * point.hidden) * unit;
        constexpr int coarse = look_levels - 1;
        constexpr double coarse_size = 1 << coarse;
        const int radius = static_cast<int>(limit / coarse_size + 0.5);
        double best = -1.0;
        Warp best_warp;
        for (int i = 0; i < point.look_count; ++i) {
            const Look& look = point.looks[i];
            if (!look.patch[0].valid || !look.patch[coarse].valid) {
                continue;
            }
            const Warp seen = seen_from(look, start);
            const double scale = std::hypot(seen.a, seen.b);
            double peak = 0.5;
            Warp candidate;
            bool any = false;
            for (int y = -radius; y <= radius; ++y) {
                for (int x = -radius; x <= radius; ++x) {
                    const Warp place{seen.x / coarse_size + x, seen.y / coarse_size + y, seen.a, seen.b};
                    if (place.x < 0.0 || place.y < 0.0 || place.x > pyramid[coarse].width - 1.0 ||
                        place.y > pyramid[coarse].height - 1.0) {
                        continue;
                    }
                    const double value = clamped_correlation(look.patch[coarse], pyramid[coarse], place);
                    if (value > peak) {
                        peak = value;
                        candidate = place;
                        any = true;
                    }
                }
            }
            if (!any) {
                continue;
            }
            candidate.x *= coarse_size;
            candidate.y *= coarse_size;
            for (int level = coarse; level >= 0; --level) {
                const double divisor = 1 << level;
                Warp local{candidate.x / divisor, candidate.y / divisor, candidate.a, candidate.b};
                refine(look.patch[level], pyramid[level], local, scale, 10, samples);
                candidate = {local.x * divisor, local.y * divisor, local.a, local.b};
            }
            const double distance = std::hypot(candidate.x - start.x, candidate.y - start.y);
            const double near = std::min(1.0, distance / (14.0 * unit));
            double value = clamped_correlation(look.patch[0], pyramid[0], candidate) -
                0.06 * std::min(1.0, distance / (24.0 * unit)) + 0.12 * (1.0 - near);
            double lookalike = -1.0;
            for (int y = -3; y <= 3; ++y) {
                for (int x = -3; x <= 3; ++x) {
                    if (std::abs(x) >= 2 || std::abs(y) >= 2) {
                        lookalike = std::max(lookalike, clamped_correlation(look.patch[1], pyramid[1],
                            {0.5 * candidate.x + 3.0 * x, 0.5 * candidate.y + 3.0 * y, candidate.a, candidate.b}));
                    }
                }
            }
            value -= std::max(0.0, lookalike - 0.8) * near;
            if (value > best) {
                best = value;
                best_warp = from_look(look, candidate);
            }
        }
        if (best <= found_correlation || !inside(best_warp) ||
            std::hypot(best_warp.x - start.x, best_warp.y - start.y) >= 1.3 * limit) {
            return false;
        }
        found = best_warp;
        score = std::min(1.0, best);
        return true;
    }

    bool within_search(const PointState& point, const Warp& warp) const {
        return std::abs(warp.x - point.warp.x) <= options.search_radius + 0.1 &&
               std::abs(warp.y - point.warp.y) <= options.search_radius + 0.1 &&
               allowed_shape(warp, std::hypot(point.warp.a, point.warp.b));
    }

    unsigned consensus(const Result& result, unsigned mask) {
        if (bit_count(mask) <= 2) {
            return mask;
        }
        int best_count = -1;
        double best_weight = -1.0;
        double best_error = std::numeric_limits<double>::infinity();
        unsigned best_mask = mask;
        for (std::size_t i = 0; i < count; ++i) {
            for (std::size_t j = i + 1; j < count; ++j) {
                const unsigned pair = (1U << i) | (1U << j);
                if ((mask & pair) != pair) {
                    continue;
                }
                const Transform model = fit(points, result, pair);
                unsigned inliers = 0;
                double weight = 0.0;
                double error = 0.0;
                for (std::size_t k = 0; k < count; ++k) {
                    if ((mask & (1U << k)) == 0) {
                        continue;
                    }
                    const Point predicted = model.apply(points[k].origin);
                    const double distance = square(predicted.x - result.points[k].position.x) +
                                            square(predicted.y - result.points[k].position.y);
                    if (distance <= 2.25) {
                        inliers |= 1U << k;
                        weight += square(result.points[k].confidence);
                        error += distance;
                    }
                }
                const int inlier_count = bit_count(inliers);
                if (inlier_count > best_count || (inlier_count == best_count &&
                    (weight > best_weight + 1e-9 ||
                     (std::abs(weight - best_weight) <= 1e-9 && error < best_error)))) {
                    best_count = inlier_count;
                    best_weight = weight;
                    best_error = error;
                    best_mask = inliers;
                }
            }
        }
        return best_mask;
    }

    bool polish(const PointState& point, Warp& place, double& score, double& first_look) {
        const double limit = polish_reach * std::sqrt(static_cast<double>(width) * height) / 256.0;
        const double scale = std::hypot(place.a, place.b);
        const auto measure = [&](const auto& patches, int top) {
            Warp candidate = place;
            for (int level = top; level >= 0; --level) {
                if (!patches[level].valid) continue;
                const double divisor = 1 << level;
                Warp local{candidate.x / divisor, candidate.y / divisor, candidate.a, candidate.b};
                refine(patches[level], pyramid[level], local, scale, options.max_iterations, samples);
                candidate = {local.x * divisor, local.y * divisor, local.a, local.b};
            }
            if (!patches[0].valid || std::hypot(candidate.x - place.x, candidate.y - place.y) > limit) return false;
            const double value = correlation(patches[0], pyramid[0], candidate);
            if (top > 1) first_look = value;
            if (value < exact_correlation) return false;
            place = candidate;
            score = value;
            return true;
        };
        return measure(point.anchor, 2) || measure(point.looks[0].patch, 1);
    }

    unsigned follow_all(Result& result, std::array<Warp, 4>& found) {
        unsigned mask = 0;
        for (std::size_t i = 0; i < count; ++i) {
            PointState& point = points[i];
            found[i] = point.warp;
            double confidence = 0.0;
            bool lost = true;
            if (point.usable) {
                const Point moved = carried(point.warp);
                const Warp start{moved.x, moved.y, point.warp.a, point.warp.b};
                double score = -1.0;
                lost = !(point.visible ? follow_point(point, found[i], score) : find_again(point, start, found[i], score));
                confidence = std::clamp(score, 0.0, 1.0);
                if (lost) {
                    found[i] = start;
                }
            }
            result.points[i] = {{found[i].x, found[i].y}, confidence, lost};
            if (!result.points[i].lost) {
                mask |= 1U << i;
            }
        }
        return mask;
    }

    unsigned led = 0;
    Frame current{};

    bool easy(const Result& own, const std::array<Warp, 4>& by_hand) const {
        for (std::size_t i = 0; i < count; ++i) {
            if (!points[i].usable) continue;
            if (!points[i].visible || own.points[i].lost || correlation(points[i].anchor[0], pyramid[0], by_hand[i]) < exact_correlation) return false;
        }
        return true;
    }

    unsigned lead(Result& result, std::array<Warp, 4>& found, std::array<bool, 4>& good) {
        Result own;
        std::array<Warp, 4> by_hand{};
        camera = move_camera();
        follow_all(own, by_hand);
        if (frame - led < (Net::quick() ? 2U : 8U) && easy(own, by_hand)) {
            unsigned mask = 0;
            for (std::size_t i = 0; i < count; ++i) {
                found[i] = by_hand[i];
                result.points[i] = own.points[i];
                sharp[i] = true;
                if (!own.points[i].lost) mask |= 1U << i;
            }
            return mask;
        }
        led = frame;
        shrink(current);
        const NetPoint* seen = net->look(picture.data(), fine_width, fine_height, nullptr);
        if (count > 1) {
            std::size_t surest = 0;
            for (std::size_t i = 1; i < count; ++i) if (seen[i].sure > seen[surest].sure) surest = i;
            const Point there = full(seen[surest]);
            for (std::size_t i = 0; i < count; ++i) {
                if (i == surest || seen[surest].sure < worth_keeping || !points[i].usable) continue;
                const double x = points[i].origin.x - points[surest].origin.x;
                const double y = points[i].origin.y - points[surest].origin.y;
                net->hint(static_cast<int>(i), fine(there.x + group.a * x - group.b * y, there.y + group.b * x + group.a * y));
            }
        }
        unsigned mask = 0;
        for (std::size_t i = 0; i < count; ++i) {
            const PointState& point = points[i];
            const Point there = full(seen[i]);
            const Warp& turned = own.points[i].lost ? point.warp : by_hand[i];
            found[i] = {there.x, there.y, turned.a, turned.b};
            double confidence = point.usable ? seen[i].sure : 0.0;
            bool visible = point.usable && seen[i].sure >= seen_from_here;
            bool exact = false;
            double score = 0.0;
            double first_look = 0.0;
            good[i] = seen[i].sure > worth_keeping;
            belief[i] = seen[i].sure;
            if (visible) {
                exact = polish(point, found[i], score, first_look);
                if (exact) confidence = std::max(confidence, score);
            }
            if (point.usable && !own.points[i].lost) {
                const double value = correlation(point.anchor[0], pyramid[0], by_hand[i]);
                if (value >= exact_correlation && value > first_look + clearly_better) {
                    found[i] = by_hand[i];
                    confidence = value;
                    visible = exact = good[i] = true;
                }
            }
            result.points[i] = {{found[i].x, found[i].y}, confidence, !visible};
            sharp[i] = exact;
            if (visible) mask |= 1U << i;
        }
        return mask;
    }

    std::array<bool, 4> sharp{};
    std::array<float, 4> belief{};

    Result update() {
        ++frame;
        Result result;
        result.count = count;
        std::array<Warp, 4> found{};
        std::array<bool, 4> good{};
        unsigned mask = 0;
        if (net) {
            mask = lead(result, found, good);
        } else {
            camera = move_camera();
            mask = follow_all(result, found);
        }
        const std::array<Warp, 4> seen = found;
        mask = consensus(result, mask);
        if (count > 1 && bit_count(mask) >= 1) {
            Transform model = fit(points, result, mask);
            if (bit_count(mask) == 1) {
                for (std::size_t i = 0; i < count; ++i) {
                    if ((mask & (1U << i)) != 0) {
                        model.a = found[i].a;
                        model.b = found[i].b;
                        model.tx = found[i].x - model.a * points[i].origin.x + model.b * points[i].origin.y;
                        model.ty = found[i].y - model.b * points[i].origin.x - model.a * points[i].origin.y;
                    }
                }
            }
            for (std::size_t i = 0; i < count; ++i) {
                if ((mask & (1U << i)) != 0 || !points[i].usable || !points[i].anchor[0].valid) {
                    continue;
                }
                PointState& point = points[i];
                const Point predicted = model.apply(point.origin);
                Warp candidate{predicted.x, predicted.y, model.a, model.b};
                const double reference_scale = std::hypot(point.warp.a, point.warp.b);
                for (int level = options.pyramid_levels - 1; level >= 0; --level) {
                    const double divisor = 1 << level;
                    Warp local{candidate.x / divisor, candidate.y / divisor, candidate.a, candidate.b};
                    refine(point.anchor[level], pyramid[level], local, reference_scale,
                           options.max_iterations, samples);
                    candidate = {local.x * divisor, local.y * divisor, local.a, local.b};
                }
                const double score = correlation(point.anchor[0], pyramid[0], candidate);
                const double confidence = point.anchor[0].texture *
                    std::clamp((score - minimum_correlation) / (1.0 - minimum_correlation), 0.0, 1.0);
                if (confidence >= options.min_confidence &&
                    (square(candidate.x - predicted.x) + square(candidate.y - predicted.y)) <= 2.25 &&
                    within_search(point, candidate)) {
                    found[i] = candidate;
                    result.points[i] = {{candidate.x, candidate.y}, confidence, false};
                    mask |= 1U << i;
                }
            }
        }
        result.lost = bit_count(mask) < (count == 1 ? 1 : 2);
        result.transform = result.lost ? group : fit(points, result, mask);
        if (!std::isfinite(result.transform.scale()) || result.transform.scale() < 1e-6) {
            result.lost = true;
            result.transform = group;
        }
        result.motion = result.lost ? Transform{} : relative_transform(result.transform, group);
        std::size_t lone = count;
        if (net && count > 1 && bit_count(mask) == 1) {
            for (std::size_t i = 0; i < count; ++i) if ((mask & (1U << i)) != 0) lone = i;
        }
        for (std::size_t i = 0; i < count; ++i) {
            PointState& point = points[i];
            const bool visible = (mask & (1U << i)) != 0;
            if (visible) {
                point.warp = found[i];
                point.held = {found[i].x, found[i].y};
                if (!point.visible) {
                    point.ru = point.rv = 0.0;
                }
                point.seen = point.visible ? point.seen + 1 : 0;
                point.hidden = 0;
                const unsigned age = frame - point.looks[point.look_count - 1].frame;
                if ((!net || sharp[i]) && result.points[i].confidence > look_correlation &&
                    age >= static_cast<unsigned>(options.refresh_interval)) {
                    remember(point);
                }
            } else {
                result.points[i].lost = true;
                result.points[i].confidence = std::min(result.points[i].confidence, options.min_confidence * 0.5);
                while (point.visible && point.look_count > 1 &&
                       frame - point.looks[point.look_count - 1].frame < 8U) {
                    --point.look_count;
                }
                if (point.usable) {
                    const Point moved = net ? Point{seen[i].x, seen[i].y} : carried(point.warp);
                    point.warp.x = moved.x;
                    point.warp.y = moved.y;
                    if (!result.lost && count > 1) {
                        const Point predicted = result.transform.apply(point.origin);
                        point.warp = {predicted.x, predicted.y, result.transform.a, result.transform.b};
                    }
                    point.warp.x = std::clamp(point.warp.x, -1.0 * width, 2.0 * width);
                    point.warp.y = std::clamp(point.warp.y, -1.0 * height, 2.0 * height);
                    ++point.hidden;
                    if (lone < count) {
                        const double x = point.origin.x - points[lone].origin.x;
                        const double y = point.origin.y - points[lone].origin.y;
                        point.held = {found[lone].x + group.a * x - group.b * y, found[lone].y + group.b * x + group.a * y};
                    } else if (!net || !result.lost || (count == 1 && belief[i] > some_belief)) {
                        point.held = {point.warp.x, point.warp.y};
                    } else {
                        const Point moved_along = carried({point.held.x, point.held.y, 1.0, 0.0});
                        point.held = {std::clamp(moved_along.x, -1.0 * width, 2.0 * width), std::clamp(moved_along.y, -1.0 * height, 2.0 * height)};
                    }
                }
                point.seen = 0;
                result.points[i].position = point.usable ? point.held : Point{point.warp.x, point.warp.y};
            }
            point.visible = visible;
        }
        group = result.transform;
        if (net) {
            for (std::size_t i = 0; i < count; ++i) {
                const NetPoint place = fine(points[i].warp.x, points[i].warp.y);
                if (led == frame) net->keep(static_cast<int>(i), place, points[i].visible && good[i]);
                else net->skip(static_cast<int>(i), place);
            }
            if (led == frame) net->next();
        }
        return result;
    }
};

Point Transform::apply(Point point) const noexcept {
    return {a * point.x - b * point.y + tx, b * point.x + a * point.y + ty};
}

double Transform::scale() const noexcept {
    return std::hypot(a, b);
}

double Transform::rotation() const noexcept {
    return std::atan2(b, a);
}

Tracker::Tracker(const Point* points, std::size_t count, Options options, const std::uint8_t* model, std::size_t model_size) {
    if (points == nullptr || count < 1 || count > 4 ||
        options.patch_radius < 8 || options.patch_radius > 48 ||
        options.search_radius < 1 || options.search_radius > 512 ||
        options.pyramid_levels < 3 || options.pyramid_levels > 4 ||
        options.max_iterations < 1 || options.max_iterations > 100 ||
        options.refresh_interval < 1 || !std::isfinite(options.min_confidence) ||
        options.min_confidence <= 0.0 || options.min_confidence > 1.0) {
        throw std::invalid_argument("invalid tracker configuration");
    }
    for (std::size_t i = 0; i < count; ++i) {
        if (!std::isfinite(points[i].x) || !std::isfinite(points[i].y)) {
            throw std::invalid_argument("nonfinite point");
        }
        for (std::size_t j = 0; j < i; ++j) {
            if (std::hypot(points[i].x - points[j].x, points[i].y - points[j].y) < 0.001) {
                throw std::invalid_argument("coincident points");
            }
        }
    }
    state_ = std::make_unique<State>(points, count, options);
    if (model != nullptr) state_->net = std::make_unique<Net>(model, model_size, static_cast<int>(count));
}

Tracker::~Tracker() = default;
Tracker::Tracker(Tracker&&) noexcept = default;
Tracker& Tracker::operator=(Tracker&&) noexcept = default;

Result Tracker::track(Frame frame) {
    if (!state_) {
        throw std::logic_error("moved tracker");
    }
    if (frame.data == nullptr || frame.width < 1 || frame.height < 1 ||
        frame.width > 16384 || frame.height > 16384 || frame.stride < frame.width) {
        throw std::invalid_argument("invalid luma frame");
    }
    if (frame.width != state_->width || frame.height != state_->height) {
        state_->allocate(frame.width, frame.height);
    }
    std::swap(state_->previous, state_->pyramid);
    state_->build_pyramid(frame);
    state_->current = frame;
    return state_->initialized ? state_->update() : state_->initialize();
}

void Tracker::reset() noexcept {
    if (state_) {
        state_->initialized = false;
    }
}

}
