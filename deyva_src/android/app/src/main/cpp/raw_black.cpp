// raw_black.cpp -- see raw_black.hpp.
#include "raw_black.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <vector>

namespace spkhost {

namespace {

// 块均值 + 块内两半的差（噪声估计），和上游 RawBlack.read 同口径。
struct Stats {
    std::vector<std::array<double, 3>> means;
    std::vector<std::array<double, 3>> halves;
};

Stats blocks(const float* rgb, int w, int h) {
    constexpr int G = 8;
    Stats s;
    s.means.reserve(G * G);
    s.halves.reserve(G * G);
    for (int gy = 0; gy < G; ++gy) {
        for (int gx = 0; gx < G; ++gx) {
            const int x0 = gx * w / G, x1 = (gx + 1) * w / G;
            const int y0 = gy * h / G, y1 = (gy + 1) * h / G;
            const int mid = (x0 + x1) / 2;
            std::array<double, 3> sum{}, hsum{};
            int n = 0, hn = 0;
            for (int y = y0; y < y1; ++y) {
                for (int x = x0; x < x1; ++x) {
                    const size_t k = (static_cast<size_t>(y) * w + x) * 3;
                    for (int c = 0; c < 3; ++c) {
                        sum[c] += rgb[k + c];
                        if (x < mid) { hsum[c] += rgb[k + c]; ++hn; }
                    }
                    ++n;
                }
            }
            if (n == 0 || hn == 0) continue;
            std::array<double, 3> m{}, hf{};
            for (int c = 0; c < 3; ++c) {
                m[c] = sum[c] / n;
                // 两半均值差的一半 ≈ 块内噪声的一个粗估（不是 RMS，但够设阈值）。
                hf[c] = std::abs(hsum[c] / hn - m[c]);
            }
            s.means.push_back(m);
            s.halves.push_back(hf);
        }
    }
    return s;
}

double noise_of(const Stats& s, int c) {
    std::vector<double> v;
    v.reserve(s.halves.size());
    for (const auto& h : s.halves) v.push_back(h[c]);
    if (v.empty()) return 0;
    std::sort(v.begin(), v.end());
    return v[v.size() / 2];   // 中位噪声，避免个别高纹理块抬高阈值
}

}  // namespace

RawBlackResult raw_black_repair(float* rgb, int w, int h, std::string& error) {
    RawBlackResult r;
    if (!rgb || w < 8 || h < 8) { error = "raw black: image too small"; return r; }
    const Stats s = blocks(rgb, w, h);
    if (s.means.size() < 32) { error = "raw black: too few blocks"; return r; }

    const double noise[3] = { noise_of(s, 0), noise_of(s, 1), noise_of(s, 2) };
    const size_t total = s.means.size();
    // 判定：某通道 ≥2% 的块低于 -2×噪声，且其中 ≥3/4 落在画面最暗的四分之一。
    // 最暗的四分之一按块的中位亮度取（亮度用 0.2126R+0.7152G+0.0722B）。
    std::vector<double> lum;
    lum.reserve(total);
    for (const auto& m : s.means) lum.push_back(0.2126 * m[0] + 0.7152 * m[1] + 0.0722 * m[2]);
    std::vector<double> sorted = lum;
    std::sort(sorted.begin(), sorted.end());
    const double dark_cut = sorted[sorted.size() / 4];

    double ped[3] = {0, 0, 0};
    bool found = false;
    for (int c = 0; c < 3; ++c) {
        const double thr = -2.0 * std::max(noise[c], 1e-5);
        std::vector<double> neg;
        size_t dark_neg = 0;
        for (size_t i = 0; i < total; ++i) {
            if (s.means[i][c] < thr) {
                neg.push_back(s.means[i][c]);
                if (lum[i] <= dark_cut) ++dark_neg;
            }
        }
        const double share = static_cast<double>(neg.size()) / total;
        if (share < 0.02 || neg.empty()) continue;
        if (static_cast<double>(dark_neg) / neg.size() < 0.75) continue;
        std::sort(neg.begin(), neg.end());
        // 0.1% 分位数，再留 2×噪声余量；不回补过头。
        const double q = neg[std::min(static_cast<size_t>(neg.size() * 0.001), neg.size() - 1)];
        ped[c] = std::max(0.0, -(q - 2.0 * noise[c]));
        if (ped[c] > 0) found = true;
    }
    if (!found) {
        r.share = 0;
        return r;   // 正确解码的文件：一个字节都不动
    }
    // 回补量要合理：超过 0.25（linear）说明不是黑电平问题，放弃。
    for (int c = 0; c < 3; ++c) if (ped[c] > 0.25) { error = "raw black: pedestal too large"; return r; }
    const size_t n = static_cast<size_t>(w) * h * 3;
    for (size_t i = 0; i < n; i += 3) {
        rgb[i] += static_cast<float>(ped[0]);
        rgb[i + 1] += static_cast<float>(ped[1]);
        rgb[i + 2] += static_cast<float>(ped[2]);
    }
    r.applied = true;
    r.pr = ped[0]; r.pg = ped[1]; r.pb = ped[2];
    return r;
}

}  // namespace spkhost
