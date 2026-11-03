from PIL import Image
import sys, statistics

def lum(r, g, b):
    return 0.299 * r + 0.587 * g + 0.114 * b

def gate_bbox(im):
    W, H = im.size
    px = im.load()
    L = [[lum(*px[x, y][:3]) for x in range(W)] for y in range(H)]
    # median-based: rebate is majority-black; sprocket holes are white but few
    cmed = [statistics.median(L[y][x] for y in range(H)) for x in range(W)]
    rmed = [statistics.median(L[y][x] for x in range(W)) for y in range(H)]
    thr_c = max(cmed) * 0.4
    thr_r = max(rmed) * 0.4
    xs = [x for x in range(W) if cmed[x] > thr_c]
    ys = [y for y in range(H) if rmed[y] > thr_r]
    return min(xs), max(xs), min(ys), max(ys)

for path, tag, out in [
    (r"C:\Users\Administrator\.workbuddy\clipboard-images\clipboard-2026-11-02T18-08-33-637Z-cb7fb495.jpg", "B_135", r"C:\Android\crop_B.png"),
    (r"C:\Users\Administrator\.workbuddy\clipboard-images\clipboard-2026-11-02T18-08-33-638Z-c2f197d0.jpg", "A_135half", r"C:\Android\crop_A.png"),
]:
    im = Image.open(path).convert("RGB")
    W, H = im.size
    x0, x1, y0, y1 = gate_bbox(im)
    print(f"{tag}: image {W}x{H}  gate approx x {x0}..{x1} (w={x1-x0+1}) y {y0}..{y1} (h={y1-y0+1}) aspect={(x1-x0+1)/(y1-y0+1):.4f}")
    pad = 4
    box = (max(0, x0 - pad), max(0, y0 - pad), min(W, x1 + pad), min(H, y1 + pad))
    crop = im.crop(box)
    # upscale to ~1000 wide for inspection
    s = 1000 / crop.width
    crop = crop.resize((int(crop.width * s), int(crop.height * s)), Image.LANCZOS)
    crop.save(out)
    print("   saved", out, crop.size)
