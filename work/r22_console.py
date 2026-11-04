# r22 控制台半开档：一级分段 + 二级小页签 + 全宽品牌 chip（按 393×866dp 推）
from PIL import Image, ImageDraw, ImageFont

S = 3.0
W, H = 393, 866
BG = (11, 10, 8)
PANEL = (18, 16, 13)
RAISED = (28, 25, 21)
ACC = (255, 165, 60)
L1 = (243, 237, 227)
L2 = (182, 173, 160)
L3 = (147, 137, 123)
L4 = (105, 97, 87)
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


# 背景 / 照片
d.rectangle([0, 0, P(W), P(H)], fill=BG)
rrect(30, 96, 363, 300, 3, fill=(74, 62, 50, 255))
d.text((P(16), P(20)), "DEYVA", font=f(13, True), fill=L1)
d.text((P(80), P(23)), "/ FILM LAB", font=f(9), fill=L3)

# ---- 控制台 ----
SHEET_TOP = 336
rrect(0, SHEET_TOP, W, H, 20, fill=PANEL + (255,))
d.rectangle([0, P(SHEET_TOP + 20), P(W), P(H)], fill=PANEL)

y = SHEET_TOP
rrect(W / 2 - 18, y + 14, W / 2 + 18, y + 18, 2, fill=(58, 52, 44, 255))
y += 32

# 片名行
d.text((P(16), P(y + 6)), "Portra 400", font=f(15, True), fill=L1)
d.text((P(16), P(y + 27)), "Kodak Endura  ·  +0.00 EV", font=f(9.5), fill=L3)
rrect(W - 82, y + 9, W - 10, y + 37, 9, fill=ACC + (255,))
text_c(W - 82, y + 9, W - 10, y + 37, "导出", f(12, True), (20, 16, 12))
for cx in (W - 128, W - 100):
    d.ellipse([P(cx - 10), P(y + 13), P(cx + 10), P(y + 33)], outline=SEP, width=1)
y += 46
# ---- 一级：实心分段（30dp，11.5sp）----
ry = y + 2
seg_labels = ["选片", "调校"]
f115 = f(11.5)
f115b = f(11.5, True)
wid = [d.textlength(t, font=f115b) / S + 28 for t in seg_labels]
track_w = sum(wid) + 3
rrect(16, ry, 16 + track_w, ry + 30, 8, fill=RAISED)
ix = 16 + 1.5
for i, lab in enumerate(seg_labels):
    sel = i == 0
    if sel:
        rrect(ix, ry + 1.5, ix + wid[i], ry + 28.5, 6, fill=blend(RAISED, ACC, 0.20))
    text_c(ix, ry + 1.5, ix + wid[i], ry + 28.5, lab, f115b if sel else f115, ACC if sel else L3)
    ix += wid[i]

# ---- 一级行右端：色彩 + 微型两档（26dp，9.5sp）----
f95 = f(9.5)
f95b = f(9.5, True)
sw = [d.textlength(t, font=f95b) / S + 16 for t in ["校色", "原色"]]
seg_w = sum(sw) + 3
seg_x = W - 12 - seg_w
d.text((P(seg_x - 7 - 6 - d.textlength("色彩", font=f95) / S), P(ry + 8)), "色彩", font=f95, fill=L3)
rrect(seg_x, ry + 2, seg_x + seg_w, ry + 28, 8, fill=RAISED)
ix = seg_x + 1.5
for i, lab in enumerate(["校色", "原色"]):
    sel = i == 0
    if sel:
        rrect(ix, ry + 3.5, ix + sw[i], ry + 26.5, 6, fill=blend(RAISED, ACC, 0.20))
    text_c(ix, ry + 3.5, ix + sw[i], ry + 26.5, lab, f95b, ACC if sel else L3)
    ix += sw[i]
y += 34

# ---- 二级：左对齐小页签（30dp，12.5sp，每格 56dp）----
tab_x = 16
for i, lab in enumerate(["胶片", "相纸"]):
    text_c(tab_x + 56 * i, y, tab_x + 56 * (i + 1), y + 34, lab, f(12.5, i == 0), L1 if i == 0 else L3)
ux = tab_x + 56 * 0.5
rrect(ux - 9.5, y + 31, ux + 9.5, y + 33, 1, fill=ACC + (255,))
cnt = "26 款"
d.text((P(W - 16) - d.textlength(cnt, font=f(9.5)), P(y + 12)), cnt, font=f(9.5), fill=L4)
y += 39

# ---- 品牌 chip：全宽，右端渐隐 ----
row_y = y + 1
cx = 16
chips = ["全部", "Kodak 彩色负片", "Kodak 电影卷 Vision3", "Fujifilm"]
chip_right = []
for i, c in enumerate(chips):
    fnt = f(11)
    cw = d.textlength(c, font=fnt) / S + 20
    if cx + cw > W + 40:
        break
    if i == 0:
        rrect(cx, row_y, cx + cw, row_y + 28, 10, fill=blend(PANEL, ACC, 0.20))
    rrect(cx, row_y, cx + cw, row_y + 28, 10, outline=(ACC + (255,)) if i == 0 else SEP, w=1)
    d.text((P(cx + 10), P(row_y + 6.5)), c, font=fnt, fill=ACC if i == 0 else L2)
    chip_right.append(cx + cw)
    cx += cw + 6
# 右端 24dp 渐隐（采样合成，模拟 Compose 的 drawWithContent 渐变）
fade = 24
for k in range(int(fade * S)):
    a = k / (fade * S)
    x = W - fade + k / S
    d.line([(P(x), P(row_y)), (P(x), P(row_y + 28))], fill=PANEL + (int(255 * a),))
y = row_y + 30 + 4

# ---- 网格 ----
pad = 12
inner = W - pad * 2
gap, cols = 6, 3
cw = (inner - gap * 2) / 3
thumb_h = cw / 1.28
cell_h = 3 + thumb_h + 4 + 25 + 2 + 3
EV_BLOCK = 74
bottom_limit = H - EV_BLOCK
grid_top = y
rows = int((bottom_limit - grid_top + gap) // (cell_h + gap))

names = ["Portra 400", "Portra 800", "Ektar 100", "Gold 200", "Ultramax 400", "ColorPlus 200",
         "Portra 160", "Ektachrome", "Vision3 500T"]
tones = [(120, 92, 66), (108, 84, 62), (132, 104, 78), (96, 76, 58), (116, 88, 64), (124, 98, 72),
         (110, 86, 66), (94, 88, 80), (86, 74, 66)]
for r in range(rows + 1):
    for c in range(cols):
        i = r * cols + c
        if i >= len(names):
            break
        x0 = pad + c * (cw + gap)
        y0 = grid_top + r * (cell_h + gap)
        if y0 + thumb_h > bottom_limit - 30:
            continue
        sel = i == 0
        rrect(x0 + 3, y0 + 3, x0 + 3 + cw - 6, y0 + 3 + thumb_h, 8, fill=tones[i % 9] + (255,))
        rrect(x0 + 3, y0 + 3, x0 + 3 + cw - 6, y0 + 3 + thumb_h, 8,
              outline=(ACC + (255,)) if sel else (255, 255, 255, 18), w=2 if sel else 1)
        d.text((P(x0 + 4), P(y0 + 3 + thumb_h + 5)), names[i], font=f(10, sel), fill=ACC if sel else L2)

# ---- 曝光条 ----
ey = H - EV_BLOCK + 6
d.text((P(pad + 2), P(ey)), "胶片曝光", font=f(12.5), fill=L2)
d.text((P(pad + 56), P(ey + 1)), "—3…+3", font=f(9), fill=L3)
ev = "+0.00 EV"
d.text((P(W - pad - 2) - d.textlength(ev, font=f(12.5)), P(ey)), ev, font=f(12.5), fill=L1)
bx0, bx1 = pad + 2, W - pad - 40
base = ey + 36
for i in range(49):
    x = bx0 + (bx1 - bx0) * i / 48
    hh = 9 if i % 8 else 14
    d.line([(P(x), P(base)), (P(x), P(base - hh))],
           fill=(255, 255, 255, 60 if i % 8 else 130), width=2)
cur = (bx0 + bx1) / 2
d.line([(P(cur), P(base)), (P(cur), P(base - 18))], fill=L1, width=3)

img.convert("RGB").save("r22_console.png")
print("sheet=%.0f%% 头部=%.0fdp 网格顶=%.0fdp 完整行=%d 行高=%.0f 底部余=%.0f" %
      (SHEET_TOP / H * 100, grid_top - SHEET_TOP, grid_top, rows, cell_h,
       bottom_limit - (grid_top + rows * (cell_h + gap))))
