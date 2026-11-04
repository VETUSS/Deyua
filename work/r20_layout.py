# r20 布局验收：胶片页头部（导航行铺满 + 系列 chip + 26dp 校色/原色 + 网格）
# 按 393dp 宽、density=3 还原真实比例；对比 r19（两档挤在导航行右端）与 r18（32dp + 两行说明）。
from PIL import Image, ImageDraw, ImageFont

S = 3.0
W_DP, H_DP = 393, 520
W, H = int(W_DP * S), int(H_DP * S)
BG = (18, 16, 13)
RAISED = (28, 25, 21)
ACC = (255, 165, 60)
ACC_SOFT = (255, 165, 60, 51)
L1 = (243, 237, 227)
L2 = (182, 173, 160)
L3 = (147, 137, 123)
SEP = (43, 38, 32)

FONT = "C:/Windows/Fonts/msyh.ttc"


def f(sp, bold=False):
    return ImageFont.truetype("C:/Windows/Fonts/msyhbd.ttc" if bold else FONT, int(sp * S))


def dp(v):
    return int(v * S)


img = Image.new("RGBA", (W, H), BG + (255,))
d = ImageDraw.Draw(img, "RGBA")


def rr(box, radius, rgba):
    lay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(lay).rounded_rectangle(box, radius=radius, fill=rgba)
    img.alpha_composite(lay)


pad = dp(12)
inner_w = W - pad * 2

# ---- 导航行（46dp，铺满整行）----
row_h = dp(46)
y = 0
font14b = f(14, bold=True)
font14 = f(14)
item_w = inner_w / 2
for i, lab in enumerate(["胶片", "相纸"]):
    cx = pad + item_w * i + item_w / 2
    tw = d.textlength(lab, font=font14b if i == 0 else font14)
    d.text((cx - tw / 2, y + row_h / 2 - dp(10)), lab,
           font=font14b if i == 0 else font14, fill=L1 if i == 0 else L3)
    if i == 0:
        uw = item_w * 0.34
        rr([cx - uw / 2, y + row_h - dp(3), cx + uw / 2, y + row_h - dp(1)], dp(1), ACC + (255,))

# ---- 系列 chip 行 ----
y += row_h + dp(2)
chips = ["全部", "Kodak 彩色负片", "Kodak 电影卷 Vision3", "Fujifilm"]
cx = pad + dp(4)
font12 = f(12)
for i, c in enumerate(chips):
    tw = d.textlength(c, font=font12)
    cw = tw + dp(24)
    ch = dp(33)
    if cx + cw > W:
        break
    if i == 0:
        rr([cx, y, cx + cw, y + ch], dp(10), (255, 165, 60, 40))
    d.rounded_rectangle([cx, y, cx + cw, y + ch], radius=dp(10),
                        outline=(255, 165, 60, 140) if i == 0 else SEP, width=1)
    d.text((cx + dp(12), y + ch / 2 - dp(8)), c, font=font12, fill=ACC if i == 0 else L2)
    cx += cw + dp(6)

# ---- 校色 / 原色：独立一行 26dp，控件高 26dp / 字 9.5sp ----
y += dp(33) + dp(4)
row_top = y + dp(2)
font10 = f(10)
d.text((pad + dp(4), row_top + dp(13) - dp(7)), "胶片色彩", font=font10, fill=L3)
seg_x = pad + dp(4) + d.textlength("胶片色彩", font=font10) + dp(8)

seg_h = dp(26)
font95b = f(9.5, bold=True)
items = [d.textlength(lab, font=font95b) + dp(16) for lab in ["校色", "原色"]]
seg_w = sum(items) + dp(3)
d.rounded_rectangle([seg_x, row_top, seg_x + seg_w, row_top + seg_h], radius=dp(8), fill=RAISED)
ix = seg_x + dp(1.5)
for i, lab in enumerate(["校色", "原色"]):
    sel = i == 1
    if sel:
        rr([ix, row_top + dp(1.5), ix + items[i], row_top + seg_h - dp(1.5)], dp(6), ACC_SOFT)
    tw = d.textlength(lab, font=font95b)
    d.text((ix + (items[i] - tw) / 2, row_top + seg_h / 2 - dp(6.5)), lab, font=font95b,
           fill=ACC if sel else L3)
    ix += items[i]
print("mini-seg 宽 = %.1f dp，整行占用 26dp" % (seg_w / S))

# ---- 网格 ----
y = row_top + dp(28)
grid_start = y
cols, gap = 3, dp(6)
cell_w = (inner_w - gap * 2) / 3
img_h = cell_w / 1.15
step = img_h + dp(6) + dp(31) + dp(6)
rows = 0
for r in range(4):
    y0 = y + r * step
    if y0 + img_h > H:
        break
    for c in range(cols):
        x0 = pad + c * (cell_w + gap)
        d.rounded_rectangle([x0, y0, x0 + cell_w, y0 + img_h], radius=dp(8),
                            fill=(60 + r * 12, 55 + c * 8, 48), outline=(255, 255, 255, 18))
        d.text((x0 + dp(8), y0 + img_h / 2 - dp(7)), "thumb", font=f(9), fill=(120, 112, 100))
        d.text((x0 + dp(4), y0 + img_h + dp(5)), "Film %d%d" % (r, c), font=f(10), fill=L2)
    rows += 1

print("网格起点 y = %.1f dp，可见完整行数 ≈ %d" % (grid_start / S, rows))
img.convert("RGB").save("r20_film_header.png")
print("saved")
