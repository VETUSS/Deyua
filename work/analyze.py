from PIL import Image
import sys

def analyze(path, tag):
    im = Image.open(path).convert("RGB")
    W, H = im.size
    px = im.load()
    print(f"=== {tag}  {W}x{H} ===")

    # luminance & saturation
    lum = [[0.0] * W for _ in range(H)]
    sat = [[0.0] * W for _ in range(H)]
    for y in range(H):
        for x in range(W):
            r, g, b = px[x, y]
            mx, mn = max(r, g, b), min(r, g, b)
            lum[y][x] = 0.299 * r + 0.587 * g + 0.114 * b
            sat[y][x] = mx - mn

    def rowmean(y):
        return sum(lum[y]) / W

    def colmean(x):
        return sum(lum[y][x] for y in range(H)) / H

    # gate bbox: rows/cols whose mean is clearly above the (near black) rebate
    rme = [rowmean(y) for y in range(H)]
    cme = [colmean(x) for x in range(W)]
    rmax, cmax = max(rme), max(cme)
    rt, ct = rmax * 0.35, cmax * 0.35
    ys = [y for y in range(H) if rme[y] > rt]
    xs = [x for x in range(W) if cme[x] > ct]
    y0, y1, x0, x1 = min(ys), max(ys), min(xs), max(xs)
    print(f"gate bbox px: x {x0}..{x1} (w={x1-x0+1})  y {y0}..{y1} (h={y1-y0+1})  aspect={(x1-x0+1)/(y1-y0+1):.4f}")

    # find bright grid lines inside gate: peaks in column/row luminance profile (restricted to gate)
    def colprof(x):
        return sum(lum[y][x] for y in range(y0, y1 + 1)) / (y1 - y0 + 1)

    def rowprof(y):
        return sum(lum[y][x] for x in range(x0, x1 + 1)) / (x1 - x0 + 1)

    cp = [colprof(x) for x in range(W)]
    rp = [rowprof(y) for y in range(H)]

    def peaks(prof, lo, hi, label):
        seg = prof[lo:hi + 1]
        m = max(seg); mn = min(seg)
        thr = mn + (m - mn) * 0.72
        out = []
        for i in range(1, len(seg) - 1):
            if seg[i] >= thr and seg[i] >= seg[i - 1] and seg[i] >= seg[i + 1]:
                if out and i - out[-1][0] <= 3:
                    continue
                out.append((i, seg[i]))
        pos = [lo + i for i, _ in out]
        print(f"{label} peaks ({len(pos)}): {pos}")
        if len(pos) > 1:
            d = [pos[i+1] - pos[i] for i in range(len(pos) - 1)]
            print(f"   spacing: {d}")
        return pos

    print(f" col profile min/max in gate: {min(cp[x0:x1+1]):.1f} / {max(cp[x0:x1+1]):.1f}")
    print(f" row profile min/max in gate: {min(rp[y0:y1+1]):.1f} / {max(rp[y0:y1+1]):.1f}")
    peaks(cp, x0, x1, "VERTICAL grid lines")
    peaks(rp, y0, y1, "HORIZONTAL grid lines")

    # diagonal: within gate, find bright pixels far from any detected vertical/horizontal grid line
    print(" brightest pixels grid (sample):")
    pts = []
    for y in range(y0, y1 + 1, 4):
        best = None
        for x in range(x0, x1 + 1, 2):
            if lum[y][x] > 120 and sat[y][x] < 40:
                if best is None or lum[y][x] > best[0]:
                    best = (lum[y][x], x)
        if best:
            pts.append((y, best[1]))
    if len(pts) > 6:
        print(f"   bright-lowSat pts (y,x) first/last: {pts[0]} ... {pts[-1]}  n={len(pts)}")
    return (x0, y0, x1, y1)


if __name__ == "__main__":
    for p, t in [(sys.argv[1], "IMG A (135_half)"), (sys.argv[2], "IMG B (135)")]:
        analyze(p, t)
        print()
