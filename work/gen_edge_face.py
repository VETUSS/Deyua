#!/usr/bin/env python3
"""把 TrueType 轮廓烘焙成引擎里的矢量字模表 (edge_face.hpp)。

引擎的 overscan_port.cpp 原来只有点阵字体：边码上的数字和片名（原厂是
Helvetica Neue Bold/Regular 由 CoreText 排出来）在这个移植里被塞进 5x7
点阵面，所以印出来是块状的点阵字，跟原版引擎完全不是一回事。

这里把 Arial / Arial Bold / Arial Narrow（与 Helvetica 同度量，字形近乎
一致）的轮廓展平成折线，按 1/1000 em 的定点数写进 C++ 头文件，运行时按
字号缩放、偶奇填充，和 CoreText 的排版结果在 1.2 mm 的字高上分不出来。

用法: python gen_edge_face.py <输出路径>
"""
import sys
import fontTools.ttLib
from fontTools.pens.recordingPen import DecomposingRecordingPen

FONTS = [
    ("kRegular", r"C:\Windows\Fonts\arial.ttf"),
    ("kBold",    r"C:\Windows\Fonts\arialbd.ttf"),
    ("kNarrow",  r"C:\Windows\Fonts\ARIALN.TTF"),
]
ASCII_FIRST, ASCII_LAST = 32, 126


def quad(p0, p1, p2, n=6):
    out = []
    for i in range(1, n + 1):
        t = i / n
        u = 1.0 - t
        out.append((u * u * p0[0] + 2 * u * t * p1[0] + t * t * p2[0],
                    u * u * p0[1] + 2 * u * t * p1[1] + t * t * p2[1]))
    return out


def cubic(p0, p1, p2, p3, n=8):
    out = []
    for i in range(1, n + 1):
        t = i / n
        u = 1.0 - t
        out.append((u**3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t**3 * p3[0],
                    u**3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t**3 * p3[1]))
    return out


def flatten(commands):
    contours, cur = [], []
    for op, args in commands:
        if op == "moveTo":
            if len(cur) > 1:
                contours.append(cur)
            cur = [args[0]]
        elif op == "lineTo":
            cur.append(args[0])
        elif op == "qCurveTo":
            pts = list(args)
            prev = cur[-1]
            offs, end = pts[:-1], pts[-1]
            if end is None:                      # 开曲线（极罕见）：收口
                end = ((offs[-1][0] + prev[0]) / 2.0, (offs[-1][1] + prev[1]) / 2.0)
                offs = offs
            for i, off in enumerate(offs):
                nxt = end if i == len(offs) - 1 else ((off[0] + offs[i + 1][0]) / 2.0,
                                                      (off[1] + offs[i + 1][1]) / 2.0)
                cur.extend(quad(prev, off, nxt))
                prev = nxt
        elif op == "curveTo":
            pts = list(args)
            prev = cur[-1]
            p1, p2, p3 = pts[-3], pts[-2], pts[-1]
            cur.extend(cubic(prev, p1, p2, p3))
        elif op == "closePath":
            if len(cur) > 1:
                contours.append(cur)
            cur = []
    if len(cur) > 1:
        contours.append(cur)
    return contours


def reduce_pts(pts, tol):
    """丢掉重合点与几乎共线的点（1/1000 em 的误差，肉眼不可见）。"""
    out = []
    for p in pts:
        if not out or abs(p[0] - out[-1][0]) > tol or abs(p[1] - out[-1][1]) > tol:
            out.append(p)
    if len(out) > 2 and abs(out[0][0] - out[-1][0]) <= tol and abs(out[0][1] - out[-1][1]) <= tol:
        out.pop()
    if len(out) < 3:
        return out
    keep = [out[0]]
    for i in range(1, len(out) - 1):
        a, b, c = keep[-1], out[i], out[i + 1]
        # 点到 a-c 直线的距离
        ax, ay = a; bx, by = b; cx, cy = c
        dx, dy = cx - ax, cy - ay
        L = (dx * dx + dy * dy) ** 0.5
        if L > 1e-9:
            d = abs(dx * (ay - by) - dy * (ax - bx)) / L
        else:
            d = 1e9
        if d > tol:
            keep.append(b)
    keep.append(out[-1])
    return keep


def main():
    out_path = sys.argv[1]
    pts_all, contours_all, glyphs_all, faces_first = [], [], [], []
    ascii_map = None

    for face_name, path in FONTS:
        face = fontTools.ttLib.TTFont(path, fontNumber=0)
        upem = face["head"].unitsPerEm
        cmap = face.getBestCmap()
        gs = face.getGlyphSet()
        hmtx = face["hmtx"]
        faces_first.append(len(glyphs_all))
        face_ascii = []
        for code in range(ASCII_FIRST, ASCII_LAST + 1):
            ch = chr(code)
            gname = cmap.get(code)
            if not gname:
                face_ascii.append(-1)
                continue
            pen = DecomposingRecordingPen(gs)
            gs[gname].draw(pen)
            contours = [reduce_pts([(x / upem * 1000.0, y / upem * 1000.0) for x, y in c], 0.6)
                        for c in flatten(pen.value)]
            contours = [c for c in contours if len(c) >= 3]
            adv = hmtx[gname][0] / upem * 1000.0
            if gname == ".notdef":
                face_ascii.append(-1)
                continue
            face_ascii.append(len(glyphs_all) - faces_first[-1])
            c0 = len(contours_all)
            for c in contours:
                contours_all.append((len(pts_all) // 2, len(c)))
                for x, y in c:
                    pts_all.append(int(round(x)))
                    pts_all.append(int(round(y)))
            glyphs_all.append((adv, c0, len(contours)))
        if ascii_map is None:
            ascii_map = face_ascii
        else:
            for i, v in enumerate(face_ascii):
                if ascii_map[i] >= 0 and v < 0:
                    ascii_map[i] = -1

    faces_first.append(len(glyphs_all))

    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        w = f.write
        w("// edge_face.hpp -- 边码的矢量字模（生成文件，勿手改）。\n")
        w("//\n")
        w("// 由 work/gen_edge_face.py 从 Arial / Arial Bold / Arial Narrow 的 TrueType\n")
        w("// 轮廓展平而来：与原版引擎（macOS 上 CoreText + Helvetica Neue）同一套度量，\n")
        w("// 所以边码上的片名、帧号印出来是光滑的矢量字，而不是 5x7 点阵块。\n")
        w("// 坐标单位 1/1000 em，y 向上，基线 y=0；adv 也是 1/1000 em。\n")
        w("#pragma once\n")
        w("#include <cstddef>\n")
        w("#include <cstdint>\n")
        w("\nnamespace spk {\nnamespace vface {\n\n")
        w("enum Face { kRegular = 0, kBold = 1, kNarrow = 2, kFaceCount = 3 };\n\n")
        w("struct GlyphInfo { float adv; uint16_t contour0; uint16_t ncontours; };\n")
        w("struct ContourInfo { uint32_t pt0; uint16_t n; };\n\n")
        w("inline constexpr int kAsciiFirst = %d;\n" % ASCII_FIRST)
        w("inline constexpr int kAsciiCount = %d;\n\n" % (ASCII_LAST - ASCII_FIRST + 1))

        w("inline const int16_t kPts[] = {\n")
        for i in range(0, len(pts_all), 16):
            w("    " + ", ".join(str(v) for v in pts_all[i:i + 16]) + ",\n")
        w("};\n\n")

        w("inline const ContourInfo kContours[] = {\n")
        for pt0, n in contours_all:
            w("    {%d, %d},\n" % (pt0, n))
        w("};\n\n")

        w("inline const GlyphInfo kGlyphs[] = {\n")
        for adv, c0, nc in glyphs_all:
            w("    {%.1ff, %d, %d},\n" % (adv, c0, nc))
        w("};\n\n")

        w("inline const uint16_t kFaceFirst[] = { %s };\n\n" %
          ", ".join(str(v) for v in faces_first))

        w("inline const int16_t kAscii[] = {\n    ")
        for i in range(0, len(ascii_map), 20):
            w(", ".join(str(v) for v in ascii_map[i:i + 20]) + ",\n    ")
        w("\n};\n\n")

        w("""// 一个字符在某个字面里的字形；没有这个字返回 nullptr。
inline const GlyphInfo* glyph(int face, char ch) {
    if (face < 0 || face >= kFaceCount) return nullptr;
    const int code = int(static_cast<unsigned char>(ch)) - kAsciiFirst;
    if (code < 0 || code >= kAsciiCount) return nullptr;
    const int slot = kAscii[code];
    if (slot < 0) return nullptr;
    return &kGlyphs[kFaceFirst[face] + slot];
}

// 一条轮廓的顶点（x,y 交替，1/1000 em）。
inline const int16_t* contour(const ContourInfo& c) { return &kPts[c.pt0 * 2]; }

}  // namespace vface
}  // namespace spk
""")

    print("glyphs=%d contours=%d pts=%d" % (len(glyphs_all), len(contours_all), len(pts_all) // 2))


if __name__ == "__main__":
    main()
