# r21 控制台半开档：干净版（所有坐标按 dp 从顶往下推，一次性画完）
from PIL import Image, ImageDraw, ImageFont

S = 3.0
W, H = 393, 851
BG = (11, 10, 8)
PANEL = (18, 16, 13)
RAISED = (28, 25, 21)
ACC = (255, 165, 60)
L1 = (243, 237, 227)
L2 = (182, 173, 160)
L3 = (147, 137, 123)
SEP = (43, 38, 32)

img = Image.new("RGBA", (int(W * S), int(H * S)), BG + (255,))
d = ImageDraw.Draw(img, "RGBA")


def f(sp, bold=False):
    return ImageFont.truetype("C:/Windows/Fonts/msyhbd.ttc" if bold else "C:/Windows/Fonts/msyh.ttc",
                              int(sp * S))


def P(v):
    return v * S


def rrect(x0, y0, x1, y1, r, fill=None, outline=None, w=1):
    d.rounded_rectangle([P(x0), P(y0), P(x1), P(y1)], radius=P(r), fill=fill, outline=outline, width=w)


def blend(base, fg, a):
    return tuple(int(base[i] * (1 - a) + fg[i] * a) for i in range(3))


def text_c(x0, y0, x1, y1, s, font, fill):
    tw = d.textlength(s, font=font)
    d.text((P(x0) + (P(x1 - x0) - tw) / 2, P(y0) + (P(y1 - y0) - font.size * 1.30) / 2), s, font=font, fill=fill)


# 预览区
d.rectangle([0, 0, P(W), P(H)], fill=BG)
rrect(30, 90, 363, 470, 3, fill=(74, 62, 50, 255))

# 顶栏
d.text((P(16), P(18)), "DEYVA", font=f(13, True), fill=L1)
d.text((P(80), P(21)), "/ FILM LAB", font=f(9), fill=L3)

# ---- 控制台 ----
SHEET_TOP = 323
rrect(0, SHEET_TOP, W, H, 20, fill=PANEL + (255,))
d.rectangle([0, P(SHEET_TOP + 20), P(W), P(H)], fill=PANEL)
d.line([(0, P(SHEET_TOP)), (P(W), P(SHEET_TOP))], fill=(255, 255, 255, 26), width=1)

y = SHEET_TOP
rrect(W / 2 - 18, y + 14, W / 2 + 18, y + 18, 2, fill=(58, 52, 44, 255))
y += 32

d.text((P(16), P(y + 6)), "Portra 400", font=f(15, True), fill=L1)
d.text((P(16), P(y + 27)), "Kodak Endura · +0.00 EV", font=f(9.5), fill=L3)
rrect(W - 92, y + 10, W - 16, y + 38, 9, fill=ACC + (255,))
text_c(W - 92, y + 10, W - 16, y + 38, "导出", f(12, True), (20, 16, 12))
for cx in (W - 150, W - 113):
    d.ellipse([P(cx - 11), P(y + 13), P(cx + 11), P(y + 35)], outline=SEP, width=1)
y += 46

# 页签 1（36dp / 13.5sp）
item = (W - 20) / 2
for i, lab in enumerate(["胶片", "调校"]):
    text_c(10 + item * i, y, 10 + item * (i + 1), y + 36, lab, f(13.5, i == 0), L1 if i == 0 else L3)
ux = 10 + item * 0.5
rrect(ux - item * 0.17, y + 33, ux + item * 0.17, y + 35, 1, fill=ACC + (255,))
y += 36

# 页签 2（34dp / 13sp）
pad = 12
inner = W - pad * 2
item = inner / 2
for i, lab in enumerate(["胶片", "相纸"]):
    text_c(pad + item * i, y, pad + item * (i + 1), y + 34, lab, f(13, i == 0), L1 if i == 0 else L3)
ux = pad + item * 0.5
rrect(ux - item * 0.17, y + 31, ux + item * 0.17, y + 33, 1, fill=ACC + (255,))
y += 34

# 品牌 chip（28dp） + 右端色彩
row_y = y + 1
cx = pad + 4
for i, c in enumerate(["全部", "柯达 彩色负片", "富士"]):
    font = f(11)
    cw = d.textlength(c, font=font) / S + 20
    if i == 0:
        rrect(cx, row_y, cx + cw, row_y + 28, 10, fill=blend(RAISED, ACC, 0.20))
    rrect(cx, row_y, cx + cw, row_y + 28, 10, outline=(ACC + (255,)) if i == 0 else SEP, w=1)
    d.text((P(cx + 10), P(row_y + 6.5)), c, font=font, fill=ACC if i == 0 else L2)
    cx += cw + 6

f95b = f(9.5, True)
seg_items = [d.textlength(t, font=f95b) / S + 16 for t in ["校色", "原色"]]
seg_w = sum(seg_items) + 3
seg_x = W - pad - 2 - seg_w
lab_w = d.textlength("色彩", font=f(9.5)) / S
d.text((P(seg_x - 7 - 6 - lab_w), P(row_y + 7.5)), "色彩", font=f(9.5), fill=L3)
d.line([(P(seg_x - 7), P(row_y + 6)), (P(seg_x - 7), P(row_y + 20))], fill=SEP, width=1)
rrect(seg_x, row_y, seg_x + seg_w, row_y + 26, 8, fill=RAISED)
ix = seg_x + 1.5
for i, lab in enumerate(["校色", "原色"]):
    sel = i == 0
    if sel:
        rrect(ix, row_y + 1.5, ix + seg_items[i], row_y + 24.5, 6, fill=blend(RAISED, ACC, 0.20))
    text_c(ix, row_y + 1.5, ix + seg_items[i], row_y + 24.5, lab, f95b, ACC if sel else L3)
    ix += seg_items[i]
y = row_y + 30 + 4

grid_top = y
gap, cols = 6, 3
cw = (inner - gap * 2) / 3
thumb_h = cw / 1.28
cell_h = 3 + thumb_h + 4 + 25 + 2 + 3

EV_BLOCK = 67
bottom_limit = H - EV_BLOCK - 6
rows = int((bottom_limit - grid_top + gap) // (cell_h + gap))
names = ["Portra 400", "Portra 800", "Ektar 100", "Gold 200", "Ultramax 400", "ColorPlus 200",
         "Portra 160", "Ektachrome", "Vision3 500T"]
tones = [(120, 92, 66), (108, 84, 62), (132, 104, 78), (96, 76, 58), (116, 88, 64), (124, 98, 72),
         (110, 86, 66), (94, 88, 80), (86, 74, 66)]
for r in range(rows):
    for c in range(cols):
        i = r * cols + c
        x0 = pad + c * (cw + gap)
        y0 = grid_top + r * (cell_h + gap)
        sel = i == 0
        rrect(x0 + 3, y0 + 3, x0 + 3 + cw - 6, y0 + 3 + thumb_h, 8, fill=tones[i % 9] + (255,))
        rrect(x0 + 3, y0 + 3, x0 + 3 + cw - 6, y0 + 3 + thumb_h, 8,
              outline=(ACC + (255,)) if sel else (255, 255, 255, 18), w=2 if sel else 1)
        d.text((P(x0 + 4), P(y0 + 3 + thumb_h + 5)), names[i], font=f(10, sel), fill=ACC if sel else L2)

# 曝光
ey = H - EV_BLOCK + 4
d.text((P(pad + 2), P(ey)), "胶片曝光", font=f(12.5), fill=L2)
d.text((P(pad + 56), P(ey + 1)), "—3…+3", font=f(9), fill=L3)
ev = "+0.00 EV"
d.text((P(W - pad - 2) - d.textlength(ev, font=f(12.5)), P(ey)), ev, font=f(12.5), fill=L1)
bx0, bx1 = pad + 2, W - pad - 40
base = ey + 34
for i in range(49):
    x = bx0 + (bx1 - bx0) * i / 48
    hh = 9 if i % 8 else 14
    d.line([(P(x), P(base)), (P(x), P(base - hh))],
           fill=(255, 255, 255, 60 if i % 8 else 130), width=2)
cur = (bx0 + bx1) / 2
d.line([(P(cur), P(base)), (P(cur), P(base - 18))], fill=L1, width=3)

img.convert("RGB").save("r21_console.png")
print("sheet=%.0f%%  网格顶=%.0fdp  完整行数=%d  余量=%.0fdp  行高=%.0fdp" %
      (SHEET_TOP / H * 100, grid_top, rows, bottom_limit - (grid_top + rows * (cell_h + gap)), cell_h))
