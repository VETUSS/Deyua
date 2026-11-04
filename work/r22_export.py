# r22 导出面板：5 档分段轨 + 一行说明 + 钉底主按钮（内容宽 289dp）
from PIL import Image, ImageDraw, ImageFont

S = 3.0
W, H = 289, 600
PANEL = (18, 16, 13)
RAISED = (26, 22, 18)
TRACK = (18, 16, 13)
ACC = (255, 165, 60)
L1 = (243, 237, 227)
L2 = (182, 173, 160)
L3 = (147, 137, 123)
L4 = (105, 97, 87)
SEP = (43, 38, 32)

img = Image.new("RGBA", (int(W * S), int(H * S)), RAISED + (255,))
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
    d.text((P(x0) + (P(x1 - x0) - tw) / 2, P(y0) + (P(y1 - y0) - font.size * 1.28) / 2), s, font=font, fill=fill)


def hair(y, a=0.07):
    d.line([(0, P(y)), (P(W), P(y))], fill=(255, 255, 255, int(255 * a)), width=1)


y = 0
# 顶栏
d.text((P(16), P(14)), "导出", font=f(17, True), fill=L1)
src = "源片 4032×3024"
d.text((P(W - 40) - d.textlength(src, font=f(10)), P(20)), src, font=f(10), fill=L3)
d.text((P(W - 26), P(14)), "×", font=f(18), fill=L2)
y = 50
hair(y)
y += 1

# 配方行
y += 9
d.text((P(16), P(y + 6)), "配方", font=f(10), fill=L3)
cx = 16 + d.textlength("配方", font=f(10)) / S + 10
for i, c in enumerate(["JPEG sRGB", "JPEG P3", "PNG 无损"]):
    cw = d.textlength(c, font=f(10.5)) / S + 20
    if cx + cw > W - 22:
        break
    if i == 0:
        rrect(cx, y, cx + cw, y + 26, 9, fill=blend(RAISED, ACC, 0.22))
    rrect(cx, y, cx + cw, y + 26, 9, outline=(ACC + (255,)) if i == 0 else SEP, w=1)
    d.text((P(cx + 10), P(y + 6)), c, font=f(10.5, i == 0), fill=ACC if i == 0 else L2)
    cx += cw + 6
# 右端渐隐
fade = 20
for k in range(int(fade * S)):
    a = k / (fade * S)
    x = W - fade + k / S
    d.line([(P(x), P(y)), (P(x), P(y + 26))], fill=RAISED + (int(255 * a),))
y += 26

# 格式段
y += 12
d.text((P(16), P(y)), "格式", font=f(12, True), fill=L1)
dep = "8 位"
d.text((P(W - 16) - d.textlength(dep, font=f(10)), P(y + 2)), dep, font=f(10), fill=L3)
y += 24

# 分段轨（5 档）
tr_x0, tr_x1 = 16, W - 16
rrect(tr_x0, y, tr_x1, y + 48, 12, fill=TRACK)
inner_x0, inner_x1 = tr_x0 + 2, tr_x1 - 2
cell_w = (inner_x1 - inner_x0) / 5
fmts = [("JPEG", "通用"), ("PNG", "无损"), ("TIFF", "16 位"), ("HDR", "增益图"), ("HEIF", "半体积")]
for i, (lab, sub) in enumerate(fmts):
    x0 = inner_x0 + cell_w * i
    sel = i == 0
    if sel:
        rrect(x0, y + 2, x0 + cell_w, y + 46, 9, fill=ACC + (255,))
    col = (255, 255, 255) if sel else L2
    subc = (255, 255, 255, 200) if sel else L4
    text_c(x0, y + 4, x0 + cell_w, y + 28, lab, f(10.5, sel), col)
    text_c(x0, y + 25, x0 + cell_w, y + 43, sub, f(8), subc)
y += 48

# 说明（固定两行）
y += 6
for i, line in enumerate(["有损压缩，任何设备都能打开；", "日常分享用这个。"]):
    d.text((P(16), P(y + i * 13)), line, font=f(9.5), fill=L3)
y += 30
hair(y, 0.06)
y += 1

# 尺寸
y += 7
d.text((P(16), P(y + 9)), "尺寸", font=f(11), fill=L3)
sx = 60
for i, s in enumerate(["全尺寸", "2048", "1600", "1280"]):
    cw = d.textlength(s, font=f(11.5)) / S + 20
    if i == 0:
        rrect(sx, y + 2, sx + cw, y + 34, 9, fill=ACC + (255,))
    text_c(sx, y + 2, sx + cw, y + 34, s, f(11.5, i == 0), (255, 255, 255) if i == 0 else L2)
    sx += cw + 3
y += 36
d.text((P(60), P(y + 2)), "4032 × 3024 · 12.2 MP", font=f(10), fill=L3)
y += 18

# 色彩
d.text((P(16), P(y + 9)), "色彩", font=f(11), fill=L3)
sx = 60
for i, s in enumerate(["sRGB", "Display P3"]):
    cw = d.textlength(s, font=f(11.5)) / S + 20
    if i == 0:
        rrect(sx, y + 2, sx + cw, y + 34, 9, fill=ACC + (255,))
    text_c(sx, y + 2, sx + cw, y + 34, s, f(11.5, i == 0), (255, 255, 255) if i == 0 else L2)
    sx += cw + 3
y += 40

# 质量
d.text((P(16), P(y + 6)), "质量", font=f(11), fill=L3)
qv = "100"
d.text((P(W - 16) - d.textlength(qv, font=f(13)), P(y + 2)), qv, font=f(13), fill=L1)
d.line([(P(60), P(y + 20)), (P(W - 16), P(y + 20))], fill=(60, 54, 46, 255), width=3)
d.line([(P(60), P(y + 20)), (P(W - 16), P(y + 20))], fill=ACC + (255,), width=3)
d.ellipse([P(W - 22), P(y + 14), P(W - 14), P(y + 22)], fill=ACC + (255,))
y += 32
hair(y, 0.06)
y += 1

# 文件名
y += 7
d.text((P(16), P(y + 9)), "文件名", font=f(11), fill=L3)
tx = 60
tw = (W - 16 - 60 - 18) / 4
for i, t in enumerate(["原片名", "胶片", "相纸", "日期"]):
    on = i < 3
    x0 = tx + i * (tw + 6)
    rrect(x0, y + 2, x0 + tw, y + 34, 9, fill=blend(RAISED, ACC, 0.22) if on else (18, 16, 13))
    rrect(x0, y + 2, x0 + tw, y + 34, 9, outline=(ACC + (255,)) if on else SEP, w=1)
    text_c(x0, y + 2, x0 + tw, y + 34, t, f(10, on), ACC if on else L2)
y += 36
d.text((P(60), P(y + 2)), "IMG_4821_Portra 400_Kodak Endura.jpg", font=f(10), fill=L3)
y += 18

# 存储到
d.text((P(16), P(y + 9)), "存储到", font=f(11), fill=L3)
sx = 60
for i, s in enumerate(["照片", "文件", "共享"]):
    cw = d.textlength(s, font=f(11.5)) / S + 20
    if i == 0:
        rrect(sx, y + 2, sx + cw, y + 34, 9, fill=ACC + (255,))
    text_c(sx, y + 2, sx + cw, y + 34, s, f(11.5, i == 0), (255, 255, 255) if i == 0 else L2)
    sx += cw + 3
content_bottom = y + 40

# 钉底页脚
FOOT_H = 92
foot_top = H - FOOT_H
hair(foot_top, 0.07)
fy = foot_top + 9
d.text((P(16), P(fy)), "JPEG · sRGB · 全尺寸", font=f(10.5), fill=L2)
dest = "存入「照片」"
d.text((P(W - 16) - d.textlength(dest, font=f(9.5)), P(fy + 1)), dest, font=f(9.5), fill=L3)
rrect(16, fy + 23, W - 16, fy + 23 + 46, 14, fill=ACC + (255,))
text_c(16, fy + 23, W - 16, fy + 23 + 46, "导出", f(15.5, True), (20, 16, 12))

img.convert("RGB").save("r22_export.png")
print("内容底部=%.0f  页脚顶=%.0f  面板总高=%d  内容是否需要滚动=%s" %
      (content_bottom, foot_top, H, content_bottom > foot_top))
