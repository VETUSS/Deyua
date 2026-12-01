// lens_correct.hpp -- RAW 解码后的径向镜头校正（移植上游 SpektraLab 的 LensProfile 模型）。
//
// 模型与上游 LensProfile.swift 一致：半径归一化到"到最远角点的距离"，
// 校正分三步：暗角增益（在源半径上查）、畸变与横向色差（一次重采样）。
// 曲线用单调三次插值（Fritsch-Carlson），端点外按端斜率延拓。
//
// 参数由 Kotlin 从 RAW 文件的内嵌标签读出，以 JSON 传进来：
// {
//   "distortion": {"radii":[...], "values":[...]},   // D(r) = 源半径/校正半径
//   "redScale":   {...}, "blueScale": {...},          // 相对绿通道的放大率
//   "vignetting": {...},                              // G(rho) 增益
//   "centre": [cx, cy]                                // 光心，归一化 0..1
// }
#pragma once
#include <string>
#include <vector>

namespace spkhost {

struct LensRadial {
    std::vector<double> radii, values;
    bool valid() const { return radii.size() >= 2 && radii.size() == values.size(); }
    // 单调三次（Fritsch-Carlson），端点外按端斜率延拓。
    double at(double r) const;
};

struct LensProfile {
    LensRadial distortion, redScale, blueScale, vignetting;
    double cx = 0.5, cy = 0.5;
    bool valid() const { return distortion.valid(); }
};

// 从 JSON 读 profile。解析失败返回 false（调用方照常出图，不因校正失败废掉照片）。
bool lens_profile_from_json(const std::string& json, LensProfile& out, std::string& error);

// 对 tightly-packed float RGB (row-major, 已应用方向) 原地校正。
// 先算暗角增益，再按 D(r) 重采样、R/B 用各自的放大率，双线性取样。
// 输出缩放使四角不出现空白（自动放大到覆盖整帧）。
bool lens_apply(float* rgb, int w, int h, const LensProfile& p, std::string& error);

}  // namespace spkhost
