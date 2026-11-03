#!/usr/bin/env python3
"""从生成的 edge_face.hpp 里读字模，按引擎的偶奇填充规则渲染一行边码，
存成 PNG 供肉眼核对（和 overscan_port.cpp 里的 text 光栅化同一套数学）。"""
import re, sys
import numpy as np
from PIL import Image

HDR = r"D:\xm\deyva_src\upstream\engine\src\pipeline\edge_face.hpp"
src = open(HDR, encoding="utf-8").read()


def arr(name):
    m = re.search(r"inline const \w+ %s\[\] = \{(.*?)\};" % name, src, re.S)
    body = re.sub(r"//.*", "", m.group(1))
    return [int(v) for v in re.findall(r"-?\d+", body)]


PTS = arr("kPts")
PTS = [(PTS[i], PTS[i + 1]) for i in range(0, len(PTS), 2)]
CONT = arr("kContours")
CONT = [(CONT[i], CONT[i + 1]) for i in range(0, len(CONT), 2)]
_gl = re.search(r"inline const GlyphInfo kGlyphs\[\] = \{(.*?)\};", src, re.S).group(1)
GL = [(float(a), int(b), int(c)) for a, b, c in
      re.findall(r"\{([-\d.]+)f?, *(\d+), *(\d+)\}", _gl)]
_first = re.search(r"inline const uint16_t kFaceFirst\[\] = \{(.*?)\};", src, re.S).group(1)
FIRST = [int(v) for v in re.findall(r"-?\d+", _first)]
_ascii = re.search(r"inline const int16_t kAscii\[\] = \{(.*?)\};", src, re.S).group(1)
ASCII = [int(v) for v in re.findall(r"-?\d+", _ascii)]

FACES = {"regular": 0, "bold": 1, "narrow": 2}


def glyph(face, ch):
    code = ord(ch) - 32
    if code < 0 or code >= 95 or ASCII[code] < 0:
        return None
    adv, c0, nc = GL[FIRST[face] + ASCII[code]]
    return adv, [(CONT[c0 + k][0], CONT[c0 + k][1]) for k in range(nc)]


def render(text, cap_mm=1.22, px_per_mm=37.0, face="bold", ss=3, pad=8):
    # em 大小：Arial 的 cap height = 0.716 em
    size_mm = cap_mm / 0.716
    em = size_mm * px_per_mm
    # 量宽度
    pen = 0.0
    lay = []
    for ch in text:
        g = glyph(FACES[face], ch)
        if g is None:
            pen += 0.5 * size_mm
            continue
        adv, contours = g
        lay.append((pen, contours))
        pen += adv / 1000.0 * size_mm
    W = int(round(pen * px_per_mm)) + 2 * pad
    H = int(round(em)) + 2 * pad
    img = np.zeros((H, W), np.float64)

    # 每个字形一组轮廓（em -> mm -> px，y 向上 -> 图像行向下）
    polys = []
    for p0, contours in lay:
        cs = []
        for pt0, n in contours:
            pts = [(p0 + PTS[pt0 + k][0] / 1000.0 * size_mm,
                    PTS[pt0 + k][1] / 1000.0 * size_mm) for k in range(n)]
            cs.append([(x * px_per_mm + pad, H - pad - y * px_per_mm) for x, y in pts])
        polys.append(cs)

    ys, xs = np.mgrid[0:H, 0:W]
    hits = np.zeros((H, W), np.float64)
    for sy in range(ss):
        for sx in range(ss):
            X = xs + (sx + 0.5) / ss
            Y = ys + (sy + 0.5) / ss
            for cs in polys:
                inside = np.zeros((H, W), bool)
                for poly in cs:
                    n = len(poly)
                    for a in range(n):
                        xi, yi = poly[a]
                        xj, yj = poly[(a + 1) % n]
                        if yi == yj:
                            continue
                        cond = ((yi > Y) != (yj > Y))
                        with np.errstate(divide="ignore", invalid="ignore"):
                            xc = (xj - xi) * (Y - yi) / (yj - yi) + xi
                        inside ^= (cond & (X < xc))
                hits += inside
    img[...] = hits / (ss * ss)
    out = (img * 255).astype(np.uint8)
    return Image.fromarray(out).convert("L")


if __name__ == "__main__":
    rows = [("KODAK PORTRA 400", "bold"), ("KODAK GB 200-7", "bold"),
            ("19  24  25A", "bold"), ("KODAK 200", "regular"), ("EASTMAN 5219", "narrow")]
    ims = [render(t, 1.22, 60.0, f) for t, f in rows]
    W = max(i.width for i in ims) + 16
    H = sum(i.height for i in ims) + 8 * len(ims)
    canvas = Image.new("L", (W, H), 0)
    y = 0
    for im in ims:
        canvas.paste(im, (8, y))
        y += im.height + 8
    canvas.save(r"D:\xm\work\edge_face_preview.png")
    print(canvas.size)
