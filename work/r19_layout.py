# r19 布局验收：胶片页头部（导航行 + 微型两档 + 系列 chip + 网格）
# 按 393dp 宽、density=3 还原真实比例，只为检查"右端两档会不会挤、网格多出多少"。
from PIL import Image, ImageDraw, ImageFont

S = 3.0                     # density
W_DP, H_DP = 393, 500
W, H = int(W_DP * S), int(H_DP * S)
BG = (18, 16, 13)
PANEL = (18, 16, 13)
RAISED = (28, 25, 21)
ACC = (255, 165, 60)
ACC_SOFT = (255, 165, 60, 51)
L1 = (243, 237, 227)
L2 = (182, 173, 160)
L3 = (147, 137, 123)
L4 = (51, 45, 38)
SEP = (43, 38, 32)

FONT = "C:/Windows/Fonts/msyh.ttc"
def f(sp, bold=False):
    return ImageFont.truetype("C:/Windows/Fonts/msyhbd.ttc" if bold else FONT, int(sp * S))

def dp(v): return int(v * S)

def rr(box, radius, rgba):
    lay = Image.new("RGBA", img.size, (0, 0, 0, 0))
    ImageDraw.Draw(lay).rounded_rectangle(box, radius=radius, fill=rgba)
    img.alpha_composite(lay)


img = Image.new("RGBA", (W, H), BG + (255,))
d = ImageDraw.Draw(img, "RGBA")

pad = dp(12)
inner_w = W - pad * 2

# ---- 导航行（46dp）----
row_h = dp(46)
y = 0
slot_w = dp(88)
tabs_w = inner_w - slot_w
for i, lab in enumerate(["胶片", "相纸"]):
    item_w = tabs_w / 2
    cx = pad + item_w * i + item_w / 2
    font = f(14, bold=(i == 0))
    tw = d.textlength(lab, font=font)
    d.text((cx - tw / 2, y + row_h / 2 - dp(10)), lab, font=font,
           fill=L1 if i == 0 else L3)
    uw = item_w * 0.34
    if i == 0: rr([cx - uw / 2, y + row_h - dp(3), cx + uw / 2, y + row_h - dp(1)], dp(1), ACC + (255,))

# ---- 右端微型两档 ----
x = pad + tabs_w
box_w = slot_w
seg_h = dp(32)
seg_y = y + (row_h - seg_h) / 2
# 用实际文字宽度算两档总宽，检查 88dp 够不够
font10 = f(10, bold=True)
items = []
for lab in ["校色", "原色"]:
    tw = d.textlength(lab, font=font10)
    items.append(tw + dp(18))
seg_w = sum(items) + dp(4)
sx = x + box_w - seg_w
d.rounded_rectangle([sx, seg_y, sx + seg_w, seg_y + seg_h], radius=dp(9), fill=RAISED)
ix = sx + dp(2)
for i, lab in enumerate(["校色", "原色"]):
    sel = i == 1
    if sel: rr([ix, seg_y + dp(2), ix + items[i], seg_y + seg_h - dp(2)], dp(7), ACC_SOFT)
    tw = d.textlength(lab, font=font10)
    d.text((ix + (items[i] - tw) / 2, seg_y + seg_h / 2 - dp(7)), lab, font=font10,
           fill=ACC if sel else L3)
    ix += items[i]
print("mini-seg 宽 = %.1f dp (槽位 88dp)" % (seg_w / S))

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
    if i == 0: rr([cx, y, cx + cw, y + ch], dp(10), (255, 165, 60, 40))
    d.rounded_rectangle([cx, y, cx + cw, y + ch], radius=dp(10), outline=(255, 165, 60, 140) if i == 0 else SEP, width=1)
    d.text((cx + dp(12), y + ch / 2 - dp(8)), c, font=font12, fill=ACC if i == 0 else L2)
    cx += cw + dp(6)

# ---- 网格 ----
y += dp(33) + dp(4) + dp(4)
cols, gap = 3, dp(6)
cell_w = (inner_w - gap * 2) / 3
img_h = cell_w / 1.15
rows = 0
for r in range(3):
    for c in range(cols):
        x0 = pad + c * (cell_w + gap)
        y0 = y + r * (img_h + dp(6) + dp(31) + dp(6))
        if y0 + img_h > H:
            break
        d.rounded_rectangle([x0, y0, x0 + cell_w, y0 + img_h], radius=dp(8),
                            fill=(60 + r * 12, 55 + c * 8, 48), outline=(255, 255, 255, 18))
        d.text((x0 + dp(8), y0 + img_h / 2 - dp(7)), "thumb", font=f(9), fill=(120, 112, 100))
        d.text((x0 + dp(4), y0 + img_h + dp(5)), "Film %d%d" % (r, c), font=f(10), fill=L2)
    rows += 1
    if y + (r + 1) * (img_h + dp(6) + dp(31) + dp(6)) > H:
        break
print("可见完整行数 ≈", rows, " 网格起点 y = %.1f dp" % (y / S))

img.convert("RGB").save("r19_film_header.png")
print("saved")
