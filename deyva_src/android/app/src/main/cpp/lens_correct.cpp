// lens_correct.cpp -- see lens_correct.hpp.
#include "lens_correct.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace spkhost {

double LensRadial::at(double r) const {
    const int n = static_cast<int>(radii.size());
    if (n < 2) return 1.0;
    // Fritsch-Carlson 单调三次的斜率。相邻段斜率同号时取加权调和平均，
    // 异号（局部极值）处置 0，保证插值不越过数据点。
    std::vector<double> h(n - 1), d(n - 1), m(n, 0.0);
    for (int i = 0; i < n - 1; ++i) {
        h[i] = radii[i + 1] - radii[i];
        d[i] = (values[i + 1] - values[i]) / (h[i] > 0 ? h[i] : 1e-12);
    }
    for (int i = 0; i < n; ++i) {
        if (i == 0) m[i] = d[0];
        else if (i == n - 1) m[i] = d[n - 2];
        else if (d[i - 1] * d[i] <= 0) m[i] = 0.0;
        else {
            const double w1 = 2.0 * h[i] + h[i - 1], w2 = h[i] + 2.0 * h[i - 1];
            m[i] = (w1 + w2) / (w1 / d[i - 1] + w2 / d[i]);
        }
    }
    if (r <= radii[0]) return values[0] + m[0] * (r - radii[0]);
    if (r >= radii[n - 1]) return values[n - 1] + m[n - 1] * (r - radii[n - 1]);
    int lo = 0, hi = n - 1;
    while (hi - lo > 1) { const int mid = (lo + hi) / 2; if (radii[mid] <= r) lo = mid; else hi = mid; }
    const double hh = radii[hi] - radii[lo], t = (r - radii[lo]) / hh;
    const double t2 = t * t, t3 = t2 * t;
    return (2 * t3 - 3 * t2 + 1) * values[lo] + (t3 - 2 * t2 + t) * hh * m[lo]
         + (-2 * t3 + 3 * t2) * values[hi] + (t3 - t2) * hh * m[hi];
}

namespace {

// 极简 JSON：只取需要的对象与数字数组，不引入第三方库。
const char* skip_ws(const char* p) { while (*p && (*p == ' ' || *p == '\n' || *p == '\r' || *p == '\t')) ++p; return p; }

bool find_key(const std::string& json, const char* key, std::string& value) {
    const char* p = skip_ws(json.c_str());
    while (*p) {
        if (*p != '{' && *p != ',') { ++p; continue; }
        ++p; p = skip_ws(p);
        if (*p != '"') { ++p; continue; }
        const char* ks = ++p;
        while (*p && *p != '"') ++p;
        const std::string k(ks, static_cast<size_t>(p - ks));
        if (*p == '"') ++p;
        p = skip_ws(p);
        if (*p == ':') ++p;
        p = skip_ws(p);
        const char* vs = p;
        int depth = 0; bool in_str = false;
        while (*p) {
            if (*p == '"') in_str = !in_str;
            else if (!in_str && (*p == '[' || *p == '{')) ++depth;
            else if (!in_str && (*p == ']' || *p == '}')) {
                if (depth == 0) break;
                --depth;
            } else if (!in_str && depth == 0 && *p == ',') break;
            ++p;
        }
        if (k == key) {
            while (vs < p && (*vs == ' ' || *vs == '\t' || *vs == '\n' || *vs == '\r')) ++vs;
            const char* ve = p;
            while (ve > vs && (*(ve - 1) == ' ' || *(ve - 1) == '\t' || *(ve - 1) == '\n' || *(ve - 1) == '\r')) --ve;
            value.assign(vs, static_cast<size_t>(ve - vs));
            return true;
        }
    }
    return false;
}

bool numbers(const std::string& s, std::vector<double>& out) {
    out.clear();
    const char* p = skip_ws(s.c_str());
    if (*p != '[') return false;
    ++p;
    while (*p && *p != ']') {
        p = skip_ws(p);
        if (*p == ',') { ++p; continue; }
        char* end = nullptr;
        const double v = std::strtod(p, &end);
        if (end == p) return false;
        out.push_back(v);
        p = end;
    }
    return !out.empty();
}

bool radial(const std::string& json, const char* key, LensRadial& out) {
    std::string obj;
    if (!find_key(json, key, obj)) return false;
    std::string arr;
    if (!find_key(obj, "radii", arr) || !numbers(arr, out.radii)) return false;
    if (!find_key(obj, "values", arr) || !numbers(arr, out.values)) return false;
    return out.valid();
}

inline float sample(const float* rgb, int w, int h, int c, float x, float y) {
    x = std::clamp(x, 0.0f, static_cast<float>(w - 1));
    y = std::clamp(y, 0.0f, static_cast<float>(h - 1));
    const int x0 = static_cast<int>(x), y0 = static_cast<int>(y);
    const int x1 = std::min(x0 + 1, w - 1), y1 = std::min(y0 + 1, h - 1);
    const float fx = x - static_cast<float>(x0), fy = y - static_cast<float>(y0);
    const float a = rgb[(y0 * w + x0) * 3 + c], b = rgb[(y0 * w + x1) * 3 + c];
    const float cc = rgb[(y1 * w + x0) * 3 + c], d = rgb[(y1 * w + x1) * 3 + c];
    return (a * (1 - fx) + b * fx) * (1 - fy) + (cc * (1 - fx) + d * fx) * fy;
}

/** 三通道同点双线性采样（无横向色差时三个通道用同一组坐标）。 */
inline void sample3(const float* rgb, int w, int h, float x, float y, float* out) {
    x = std::clamp(x, 0.0f, static_cast<float>(w - 1));
    y = std::clamp(y, 0.0f, static_cast<float>(h - 1));
    const int x0 = static_cast<int>(x), y0 = static_cast<int>(y);
    const int x1 = std::min(x0 + 1, w - 1), y1 = std::min(y0 + 1, h - 1);
    const float fx = x - static_cast<float>(x0), fy = y - static_cast<float>(y0);
    const float* p00 = rgb + (static_cast<std::size_t>(y0) * w + x0) * 3;
    const float* p01 = rgb + (static_cast<std::size_t>(y0) * w + x1) * 3;
    const float* p10 = rgb + (static_cast<std::size_t>(y1) * w + x0) * 3;
    const float* p11 = rgb + (static_cast<std::size_t>(y1) * w + x1) * 3;
    for (int c = 0; c < 3; ++c) {
        const float a = p00[c] * (1 - fx) + p01[c] * fx;
        const float b = p10[c] * (1 - fx) + p11[c] * fx;
        out[c] = a * (1 - fy) + b * fy;
    }
}

/**
 * 径向曲线的采样表。
 *
 * [r171.10] 这里是导入慢的真正原因，不是去马赛克：`LensRadial::at()` 每次调用
 * 都要重算 Fritsch-Carlson 单调三次的斜率，并且为此分配三个 std::vector。
 * 每个像素要查四条曲线（畸变、暗角、红/蓝横向色差），24.6 MP 就是近一亿次
 * 调用 —— 每次几微秒，加起来 4.2 秒，占整次导入的七成。
 *
 * 曲线在一次导入里是常量，所以先按归一化半径采成表。半径的有效范围是
 * [0, 2]：像素半径最大约 1.12（远处角点），暗角按 r·d 查、另有 1.5 的钳位，
 * 采到 2 足够覆盖；采样点用原 `at()` 算，包含两端的线性外插，语义不变。
 * 2048 段的线性插值误差上界是 (h²/8)·|f''| ≈ 1e-6，比像素坐标本身的
 * 1/7000 小两个数量级，也比 16 bit 量化（1/65535）小一个数量级。
 */
constexpr double kRadialMax = 2.0;
constexpr int kRadialSegments = 2048;

struct RadialTable {
    std::vector<float> v;
    void build(const LensRadial& curve) {
        v.resize(kRadialSegments + 1);
        for (int i = 0; i <= kRadialSegments; ++i) {
            const double r = kRadialMax * i / kRadialSegments;
            v[i] = static_cast<float>(curve.valid() ? curve.at(r) : 1.0);
        }
    }
    /// 曲线缺失时返回 1（等价于“不校正”），与原来的 `valid() ? at() : 1.0` 一致。
    inline float at(float r, bool present) const {
        if (!present) return 1.0f;
        float u = r * static_cast<float>(kRadialSegments / kRadialMax);
        if (u <= 0.0f) return v[0];
        if (u >= static_cast<float>(kRadialSegments)) return v[kRadialSegments];
        const int i = static_cast<int>(u);
        const float f = u - static_cast<float>(i);
        return v[i] + (v[i + 1] - v[i]) * f;
    }
};

}  // namespace

bool lens_profile_from_json(const std::string& json, LensProfile& out, std::string& error) {
    if (json.empty() || json == "{}") return false;
    if (!radial(json, "distortion", out.distortion)) {
        error = "lens profile: no usable distortion curve";
        return false;
    }
    radial(json, "redScale", out.redScale);
    radial(json, "blueScale", out.blueScale);
    radial(json, "vignetting", out.vignetting);
    std::string centre;
    if (find_key(json, "centre", centre)) {
        std::vector<double> xy;
        if (numbers(centre, xy) && xy.size() >= 2) { out.cx = xy[0]; out.cy = xy[1]; }
    }
    return true;
}

bool lens_apply(float* rgb, int w, int h, const LensProfile& p, std::string& error) {
    if (!p.valid() || w < 2 || h < 2) { error = "lens profile or image invalid"; return false; }
    const double ox = p.cx * (w - 1), oy = p.cy * (h - 1);
    // 归一化分母：光心到最远角点。与上游 LensProfile 一致。
    double far2 = 0.0;
    const double corners[4][2] = {{0, 0}, {static_cast<double>(w - 1), 0},
                                  {0, static_cast<double>(h - 1)},
                                  {static_cast<double>(w - 1), static_cast<double>(h - 1)}};
    for (const auto& c : corners) {
        const double dx = c[0] - ox, dy = c[1] - oy;
        far2 = std::max(far2, dx * dx + dy * dy);
    }
    const double far = std::sqrt(far2) > 0 ? std::sqrt(far2) : 1.0;

    // 自动缩放：D(r)=源半径/目标半径。目标图角点 r=1 时要取源图 D(1) 处，
    // 若 D(1)>1 就采样越界、露出空白角。所以把目标图的有效半径收成 1/scale，
    // scale 取"角点上 r×D(r) 的最大值"，让最远采样点刚好落在源图边界。
    double scale = 1.0;
    for (const auto& c : corners) {
        const double r = std::hypot(c[0] - ox, c[1] - oy) / far;
        scale = std::max(scale, r * p.distortion.at(r));
    }

    // 曲线只在这里查一次表；后面的像素循环里不再碰 LensRadial。
    RadialTable dist, vign, rscale, bscale;
    dist.build(p.distortion);
    vign.build(p.vignetting);
    rscale.build(p.redScale);
    bscale.build(p.blueScale);
    const bool has_ca = p.redScale.valid() || p.blueScale.valid();

    std::vector<float> out(static_cast<size_t>(w) * h * 3);
    float* dst = out.data();
    // 每个输出像素只读自己的那几个源像素，按行切开即可并行，插值核不变。
#ifdef _OPENMP
#pragma omp parallel for schedule(static)
#endif
    for (int y = 0; y < h; ++y) {
        const float ty = static_cast<float>(y - oy);
        const double dy = (y - oy) / far;
        for (int x = 0; x < w; ++x) {
            const float tx = static_cast<float>(x - ox);
            const double dx = (x - ox) / far;
            // 目标图半径（归一化），除以 scale 收进源图范围。
            const float r = static_cast<float>(std::sqrt(dx * dx + dy * dy) / scale);
            const float d = dist.at(r, true);            // 源半径 / 目标半径
            const float rho = std::min(r * d, 1.5f);      // 暗角在源半径上查
            float gain = vign.at(rho, p.vignetting.valid());
            if (!(gain > 0.0f) || gain > 8.0f) gain = 1.0f;
            const float sg = d / static_cast<float>(scale);
            const size_t k = (static_cast<size_t>(y) * w + x) * 3;
            if (!has_ca) {
                // 三条曲线同值：三个通道落在同一个源点上，一次插值就够。
                float px[3];
                sample3(rgb, w, h, static_cast<float>(ox) + tx * sg,
                        static_cast<float>(oy) + ty * sg, px);
                dst[k]     = px[0] * gain;
                dst[k + 1] = px[1] * gain;
                dst[k + 2] = px[2] * gain;
            } else {
                const float sr = d * rscale.at(r, p.redScale.valid()) / static_cast<float>(scale);
                const float sb = d * bscale.at(r, p.blueScale.valid()) / static_cast<float>(scale);
                dst[k]     = sample(rgb, w, h, 0, static_cast<float>(ox) + tx * sr,
                                    static_cast<float>(oy) + ty * sr) * gain;
                dst[k + 1] = sample(rgb, w, h, 1, static_cast<float>(ox) + tx * sg,
                                    static_cast<float>(oy) + ty * sg) * gain;
                dst[k + 2] = sample(rgb, w, h, 2, static_cast<float>(ox) + tx * sb,
                                    static_cast<float>(oy) + ty * sb) * gain;
            }
        }
    }
    std::memcpy(rgb, out.data(), out.size() * sizeof(float));
    return true;
}

}  // namespace spkhost
