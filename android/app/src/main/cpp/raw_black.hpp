// raw_black.hpp — RAW 解码后的暗部基线回补（r171.9）。
//
// 上游 SpektraLab 的 RawBlack.swift 修的是一个 Core Image 特有的问题：
// 某些机型（实测 Panasonic DC-S1M2 的 RW2）解码时每通道多减了约 10 DN 黑电平，
// 白平衡把 R/B 乘大 1.8~1.9 倍后，深阴影变成不均衡的负基线，一提亮就发绿。
//
// LibRaw 走的是另一条解码路径，未必有同样的问题 —— 所以这里不假定它一定有，
// 而是**先测量**：正确解码的 RAW 暗部不会系统性为负；只有当一个通道有足够多的
// 采样块显著低于零、且这些块集中在画面最暗的四分之一时，才认定存在负基线，
// 按该通道的低分位数加回一个常量。没有问题的文件一个字节都不动。
#pragma once
#include <string>

namespace spkhost {

struct RawBlackResult {
    bool applied = false;
    double pr = 0, pg = 0, pb = 0;   // 加回的 per-channel pedestal（linear）
    double share = 0;                // 负块占比（诊断）
};

/**
 * 采样 w×h 的 linear float RGB（row-major, 3 通道），判断是否需要回补基线。
 * 需要时原地加回。只读 8×8 块均值，不扫描全图。
 */
RawBlackResult raw_black_repair(float* rgb, int w, int h, std::string& error);

}  // namespace spkhost
