"""Layer2 端到端复刻：拿一张测试图跑完整管线，输出前后对比图。

Kotlin 那边是逐像素循环，这里用 numpy 向量化实现同一套公式（顺序、系数、量化级数
全部照抄），目的是用眼睛确认"这套参数组合出来的画面是合理的" —— 公式校验
（verify_layer2.py）只能证明单步单调，证明不了整体观感。
"""
import sys
import numpy as np
from PIL import Image

sys.path.insert(0, ".")
from verify_layer2 import curve_lut, tone_lut, mix_at, LINEAR  # noqa: E402


def make_test_image(w=640, h=480):
    """一张有天空、草地、肤色、灰阶的假照片。"""
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    v = yy / h
    u = xx / w
    img = np.zeros((h, w, 3), np.float32)

    # 天空：上蓝下白
    sky = v < 0.55
    img[..., 0][sky] = (0.35 + 0.55 * (v[sky] / 0.55)) * 255
    img[..., 1][sky] = (0.55 + 0.40 * (v[sky] / 0.55)) * 255
    img[..., 2][sky] = (0.85 + 0.15 * (v[sky] / 0.55)) * 255

    # 草地：绿，带明暗
    grass = ~sky
    n = (np.sin(u * 40) * 0.5 + 0.5) * 0.25 + 0.5
    img[..., 0][grass] = (0.18 * n[grass] + 0.10) * 255
    img[..., 1][grass] = (0.42 * n[grass] + 0.18) * 255
    img[..., 2][grass] = (0.16 * n[grass] + 0.08) * 255

    # 肤色块
    cy, cx = int(h * 0.42), int(w * 0.30)
    r = 70
    m = ((yy - cy) ** 2 + (xx - cx) ** 2) < r * r
    img[..., 0][m] = 220
    img[..., 1][m] = 172
    img[..., 2][m] = 146

    # 灰阶条
    for i in range(8):
        x0 = int(w * 0.58 + i * (w * 0.40) / 8)
        x1 = int(w * 0.58 + (i + 1) * (w * 0.40) / 8)
        val = i / 7 * 255
        img[int(h * 0.74):int(h * 0.92), x0:x1, :] = val

    # 高光点（模拟过曝）
    m2 = ((yy - int(h * 0.2)) ** 2 + (xx - int(w * 0.75)) ** 2) < 30 ** 2
    img[m2] = 255
    return np.clip(img, 0, 255).astype(np.uint8)


def apply(img, cfg, dither=True):
    h, w, _ = img.shape
    lut = tone_lut(
        temp=cfg.get("temp", 0), tint=cfg.get("tint", 0),
        exposure=cfg.get("exposure", 0.0), contrast=cfg.get("contrast", 0.0),
        brightness=cfg.get("brightness", 0.0), highlights=cfg.get("highlights", 0.0),
        shadows=cfg.get("shadows", 0.0), blacks=cfg.get("blacks", 0.0),
        whites=cfg.get("whites", 0.0),
    )
    luts = np.array(lut, np.float32)                      # 3 × 256

    crgb = curve_lut(cfg.get("curveRgb", LINEAR))
    out_lut = np.zeros((3, 256), np.float32)
    for ch in range(3):
        sub = curve_lut(cfg.get(ch_name(ch), LINEAR))
        idx = np.clip((np.array(crgb) * 255 + 0.5).astype(int), 0, 255)
        out_lut[ch] = np.array(sub, np.float32)[idx]

    x = img.astype(np.float32) / 255.0
    for ch in range(3):
        idx = np.clip((x[..., ch] * 255 + 0.5).astype(np.int32), 0, 255)
        x[..., ch] = luts[ch][idx]

    sat = 1 + cfg.get("saturation", 0) / 100.0
    if sat != 1:
        l = 0.2126 * x[..., 0] + 0.7152 * x[..., 1] + 0.0722 * x[..., 2]
        x = l[..., None] + (x - l[..., None]) * sat

    l2 = 0.2126 * x[..., 0] + 0.7152 * x[..., 1] + 0.0722 * x[..., 2]
    zi = np.clip((l2 * 32).astype(np.int32), 0, 32)
    flat = x.reshape(-1, 3)
    zf = zi.reshape(-1)
    out = np.empty_like(flat)
    for zv in np.unique(zf):
        m, off = mix_at(cfg, zv / 32.0)
        Mm = np.array(m, np.float32).reshape(3, 3)
        sel = zf == zv
        out[sel] = flat[sel] @ Mm.T + off
    x = out.reshape(h, w, 3)

    for ch in range(3):
        idx = np.clip((x[..., ch] * 255 + 0.5).astype(np.int32), 0, 255)
        x[..., ch] = out_lut[ch][idx]

    vg = cfg.get("vignette", 0) / 100.0 * 0.85
    if abs(vg) > 0.001:
        cyx, cyy = (w - 1) / 2, (h - 1) / 2
        dx = (np.arange(w) - cyx) / cyx
        dy = (np.arange(h) - cyy) / cyy
        r2 = dy[:, None] ** 2 + dx[None, :] ** 2
        mid = min(max(cfg.get("vignetteMid", 50) / 100.0, 0.02), 0.98) ** 2
        t = np.clip((r2 - mid) / (1 - mid), 0, 1)
        s = t * t * (3 - 2 * t)
        x = x * (1 - vg * s)[..., None]

    if dither:
        bayer = np.array([[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]],
                         np.float32) / 16 - 0.5
        bm = np.tile(bayer, (h // 4 + 1, w // 4 + 1))[:h, :w]
        x = x * 255 + bm[..., None]
    else:
        x = x * 255
    return np.clip(x, 0, 255).astype(np.uint8)


def ch_name(i):
    return ["curveR", "curveG", "curveB"][i]


def stats(a, tag):
    f = a.astype(np.float32)
    l = 0.2126 * f[..., 0] + 0.7152 * f[..., 1] + 0.0722 * f[..., 2]
    print(f"  {tag}: 亮度 均值 {l.mean():6.1f} 中位 {np.median(l):6.1f} "
          f"p2 {np.percentile(l,2):5.1f} p98 {np.percentile(l,98):5.1f}")


def main():
    src = make_test_image()
    cfgs = [
        ("暖 + 对比", dict(temp=45, contrast=30)),
        ("S 曲线", dict(curveRgb=[0.08, 0.26, 0.5, 0.74, 0.94])),
        ("压高光提阴影", dict(highlights=-70, shadows=65)),
        ("冷暖分离", dict(shHue=-40, shSat=30, hiHue=30, hiSat=20)),
        ("暗角 40", dict(vignette=40, vignetteMid=55)),
    ]
    tiles = [src]
    print("原图 / 各组")
    stats(src, "原图")
    for name, c in cfgs:
        out = apply(src, c)
        stats(out, name)
        tiles.append(out)

    gap = 8
    W = 640 * 3 + gap * 2
    H = 480 * 2 + gap
    canvas = np.full((H, W, 3), 24, np.uint8)
    for i, t in enumerate(tiles):
        row, col = divmod(i, 3)
        y0 = row * (480 + gap)
        x0 = col * (640 + gap)
        canvas[y0:y0 + 480, x0:x0 + 640] = t
    Image.fromarray(canvas).save("layer2_preview.png")
    print("\n已写出 layer2_preview.png")


if __name__ == "__main__":
    main()
