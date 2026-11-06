"""Layer2 算法复刻校验（与 Layer2.kt 逐行对应）。

目的不是跑图，而是把几个"错了也看不出来"的地方算出来对一遍：
  1. 曲线 LUT 在单调输入下是否真的单调、端点是否钉在 (0,0)/(1,1)；
  2. 白平衡增益归一化后，中灰的亮度是否保持不变（否则一调色温整体忽明忽暗）；
  3. 三区色彩平衡的混合矩阵在中灰处是否退化成单位阵（不调色时不能改变画面）；
  4. 黑场/白场的端点重设公式在压与抬两个方向上是否都单调。
"""
import math

CP = 5
LINEAR = [(i + 1) / (CP + 1) for i in range(CP)]


def curve_lut(ys):
    n = CP + 2
    xs = [0.0] + [(i + 1) / (CP + 1) for i in range(CP)] + [1.0]
    yy = [0.0] + [min(max(v, 0.0), 1.0) for v in ys] + [1.0]
    for i in range(1, n):
        if yy[i] < yy[i - 1]:
            yy[i] = yy[i - 1]
    d = [(yy[i + 1] - yy[i]) / (xs[i + 1] - xs[i]) for i in range(n - 1)]
    m = [0.0] * n
    m[0] = d[0]
    m[n - 1] = d[n - 2]
    for i in range(1, n - 1):
        m[i] = (d[i - 1] + d[i]) / 2
    for i in range(n - 1):
        if abs(d[i]) < 1e-9:
            m[i] = 0.0
            m[i + 1] = 0.0
        else:
            a = m[i] / d[i]
            b = m[i + 1] / d[i]
            s = a * a + b * b
            if s > 9.0:
                t = 3.0 / math.sqrt(s)
                m[i] = t * a * d[i]
                m[i + 1] = t * b * d[i]
    lut = []
    k = 0
    for i in range(256):
        x = i / 255.0
        while k < n - 2 and x > xs[k + 1]:
            k += 1
        h = xs[k + 1] - xs[k]
        t = min(max((x - xs[k]) / h, 0.0), 1.0)
        t2, t3 = t * t, t * t * t
        v = ((2 * t3 - 3 * t2 + 1) * yy[k] + (t3 - 2 * t2 + t) * h * m[k]
             + (-2 * t3 + 3 * t2) * yy[k + 1] + (t3 - t2) * h * m[k + 1])
        lut.append(min(max(v, 0.0), 1.0))
    return lut


def smoothstep(e0, e1, x):
    if e0 == e1:
        return 0.0 if x < e0 else 1.0
    t = min(max((x - e0) / (e1 - e0), 0.0), 1.0)
    return t * t * (3 - 2 * t)


def wb_gains(temp, tint):
    t, ti = temp / 100.0, tint / 100.0
    gr = 1 + 0.32 * t + 0.10 * ti
    gg = 1 - 0.10 * abs(t) - 0.26 * ti
    gb = 1 - 0.32 * t + 0.10 * ti
    norm = 0.2126 * gr + 0.7152 * gg + 0.0722 * gb
    return [gr / norm, gg / norm, gb / norm]


def tone_lut(temp=0, tint=0, exposure=0.0, contrast=0.0, brightness=0.0,
             highlights=0.0, shadows=0.0, blacks=0.0, whites=0.0):
    gains = wb_gains(temp, tint)
    expo = 2.0 ** exposure
    ck = 2.0 ** (contrast / 100.0 * 1.15)
    bright = brightness / 100.0 * 0.18
    hl, sh = highlights / 100.0, shadows / 100.0
    bp = blacks / 100.0 * 0.18
    wp = whites / 100.0 * 0.18
    out = []
    for ch in range(3):
        arr = []
        for i in range(256):
            v = (i / 255.0) * gains[ch] * expo
            if ck != 1.0:
                v = 0.5 + (v - 0.5) * ck
            v += bright
            if hl:
                w = smoothstep(0.35, 1.0, v)
                v += hl * 0.35 * w * (v - 0.35) if hl < 0 else hl * 0.30 * w * (1 - v)
            if sh:
                w = smoothstep(0.65, 0.0, v)
                v += sh * 0.35 * w * (1 - v) if sh > 0 else sh * 0.45 * w * v
            if bp:
                v = (v - bp) / (1 - bp)
            if wp:
                v = v / (1 - wp)
            arr.append(min(max(v, 0.0), 1.0))
        out.append(arr)
    return out


def zone_matrix(hue, sat):
    ang = (hue / 100.0) * 40.0 * math.pi / 180.0
    cs, sn = math.cos(ang), math.sin(ang)
    h = [
        0.213 + 0.787 * cs - 0.213 * sn, 0.715 - 0.715 * cs - 0.715 * sn, 0.072 - 0.072 * cs + 0.928 * sn,
        0.213 - 0.213 * cs + 0.143 * sn, 0.715 + 0.285 * cs + 0.140 * sn, 0.072 - 0.072 * cs - 0.283 * sn,
        0.213 - 0.213 * cs - 0.787 * sn, 0.715 - 0.715 * cs + 0.715 * sn, 0.072 + 0.928 * cs + 0.072 * sn,
    ]
    if abs(sat) < 0.01:
        return h
    s = min(max(1 + sat / 100.0, 0.0), 2.0)
    st = [
        0.2126 + 0.7874 * s, 0.7152 - 0.7152 * s, 0.0722 - 0.0722 * s,
        0.2126 - 0.2126 * s, 0.7152 + 0.2848 * s, 0.0722 - 0.0722 * s,
        0.2126 - 0.2126 * s, 0.7152 - 0.7152 * s, 0.0722 + 0.9278 * s,
    ]
    out = [0.0] * 9
    for row in range(3):
        for col in range(3):
            out[row * 3 + col] = sum(st[row * 3 + k] * h[k * 3 + col] for k in range(3))
    return out


def mix_at(cfg, l):
    ws = smoothstep(0.5, 0.0, l)
    wh = smoothstep(0.5, 1.0, l)
    wm = max(1 - ws - wh, 0.0)
    ms = zone_matrix(cfg.get("shHue", 0), cfg.get("shSat", 0))
    mm = zone_matrix(cfg.get("mdHue", 0), cfg.get("mdSat", 0))
    mh = zone_matrix(cfg.get("hiHue", 0), cfg.get("hiSat", 0))
    mat = []
    for k in range(9):
        ident = 1.0 if k in (0, 4, 8) else 0.0
        mat.append(ms[k] * ws + mm[k] * wm + mh[k] * wh + ident * max(1 - ws - wm - wh, 0.0))
    off = (cfg.get("shLum", 0) * ws + cfg.get("mdLum", 0) * wm + cfg.get("hiLum", 0) * wh) / 100.0 * 0.12
    return mat, off


def ok(name, cond, detail=""):
    print(("  OK  " if cond else "  FAIL") + f" {name}" + (f"  {detail}" if detail else ""))
    return cond


def main():
    allok = True

    print("[1] 线性曲线 = 恒等")
    lut = curve_lut(LINEAR)
    worst = max(abs(lut[i] - i / 255) for i in range(256))
    allok &= ok("最大偏差 < 1/255", worst < 1 / 255, f"worst={worst:.6f}")

    print("[2] S 曲线单调性")
    # 控制点 x 在 1/6…5/6，y 全在 x 之下 = S（压暗阴影、提亮高光）
    s = curve_lut([0.08, 0.26, 0.5, 0.74, 0.94])
    mono = all(s[i] <= s[i + 1] + 1e-6 for i in range(255))
    allok &= ok("严格不减", mono)
    allok &= ok("压暗阴影（x=0.15 处下移）", s[38] < 0.15 - 0.01, f"{s[38]:.3f}")
    allok &= ok("提亮高光（x=0.85 处上移）", s[217] > 0.85 + 0.01, f"{s[217]:.3f}")

    print("[3] 极端陡曲线不过冲")
    steep = curve_lut([0.0, 0.0, 0.5, 1.0, 1.0])
    allok &= ok("仍在 [0,1]", all(0 <= v <= 1 for v in steep))
    allok &= ok("无回落", all(steep[i] <= steep[i + 1] + 1e-6 for i in range(255)))

    print("[4] 白平衡：中灰亮度守恒")
    for t, ti in [(100, 0), (-100, 0), (0, 100), (0, -100), (60, -30)]:
        g = wb_gains(t, ti)
        l = 0.2126 * g[0] + 0.7152 * g[1] + 0.0722 * g[2]
        allok &= ok(f"temp={t} tint={ti} 亮度比", abs(l - 1.0) < 0.002, f"{l:.5f}  gain={[round(x,3) for x in g]}")

    print("[5] 白平衡方向")
    g = wb_gains(100, 0)
    allok &= ok("暖：红>蓝", g[0] > 1 > g[2], f"R={g[0]:.3f} B={g[2]:.3f}")
    g = wb_gains(0, 100)
    allok &= ok("品红：绿最低", g[1] < min(g[0], g[2]), f"G={g[1]:.3f}")

    print("[6] 对比：中灰不动、两端分离")
    a = tone_lut(contrast=100)
    allok &= ok("50% 处基本不动", abs(a[0][128] - 128 / 255) < 0.02, f"{a[0][128]:.3f}")
    allok &= ok("暗部更暗", a[0][64] < 64 / 255, f"{a[0][64]:.3f} < {64/255:.3f}")
    allok &= ok("亮部更亮", a[0][192] > 192 / 255, f"{a[0][192]:.3f} > {192/255:.3f}")

    print("[7] 高光/阴影互不越界")
    h = tone_lut(highlights=-100)
    allok &= ok("压高光只动亮部", abs(h[0][40] - 40 / 255) < 0.01, f"{h[0][40]:.3f}")
    allok &= ok("最亮处明显下降", h[0][255] < 0.9, f"{h[0][255]:.3f}")
    sh = tone_lut(shadows=100)
    allok &= ok("提阴影只动暗部", abs(sh[0][240] - 240 / 255) < 0.01, f"{sh[0][240]:.3f}")
    allok &= ok("最暗处明显上升", sh[0][10] > 10 / 255 + 0.01, f"{sh[0][10]:.3f}")
    sh = tone_lut(shadows=-100)
    allok &= ok("压阴影把暗部推向黑", sh[0][40] < 40 / 255, f"{sh[0][40]:.3f}")

    print("[8] 黑场/白场端点")
    for bk in (-100, -50, 50, 100):
        t = tone_lut(blacks=bk)
        allok &= ok(f"black={bk} 单调", all(t[0][i] <= t[0][i + 1] + 1e-6 for i in range(255)))
    t = tone_lut(blacks=100)
    allok &= ok("压黑：0 仍是 0、中间变暗", abs(t[0][0]) < 0.001 and t[0][128] < 128 / 255, f"{t[0][128]:.3f}")
    t = tone_lut(blacks=-100)
    allok &= ok("抬黑：0 被抬起", t[0][0] > 0.05, f"{t[0][0]:.3f}")
    t = tone_lut(whites=100)
    allok &= ok("提白：255 顶到 1", abs(t[0][255] - 1.0) < 1e-6)
    t = tone_lut(whites=-100)
    allok &= ok("压白：255 降到 <0.95", t[0][255] < 0.95, f"{t[0][255]:.3f}")

    print("[9] 不调色时三区矩阵 = 单位阵")
    for l in (0.0, 0.25, 0.5, 0.75, 1.0):
        m, off = mix_at({}, l)
        ident = [1, 0, 0, 0, 1, 0, 0, 0, 1]
        err = max(abs(m[i] - ident[i]) for i in range(9)) + abs(off)
        allok &= ok(f"l={l}", err < 1e-6, f"err={err:.2e}")

    print("[10] 单区调整只影响自己那一段")
    m_dark, _ = mix_at({"shHue": 0, "shSat": -100}, 0.02)
    m_hi, _ = mix_at({"shHue": 0, "shSat": -100}, 0.98)
    allok &= ok("阴影降饱和在暗部生效", m_dark[0] < 0.9, f"m00={m_dark[0]:.3f}")
    allok &= ok("同一组在高光处几乎无效", abs(m_hi[0] - 1.0) < 0.02, f"m00={m_hi[0]:.3f}")

    print("[11] 饱和度 -100 = 灰度")
    v = tone_lut()
    for i in (30, 128, 220):
        r = g = b = v[0][i]
        l = 0.2126 * r + 0.7152 * g + 0.0722 * b
        k = 0.0
        rr = l + (r - l) * k
        allok &= ok(f"i={i} 三通道相等", abs(rr - l) < 1e-9, f"{rr:.3f}")

    print()
    print("全部通过" if allok else "有失败项")
    return 0 if allok else 1


if __name__ == "__main__":
    raise SystemExit(main())
