# r21 布局验收：① 控制台半开档（两行缩略图）② 重排后的导出面板
from PIL import Image, ImageDraw, ImageFont

S = 3.0
BG = (11, 10, 8)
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
FONTB = "C:/Windows/Fonts/msyhbd.ttc"


def f(sp, bold=False):
    return ImageFont.truetype(FONTB if bold else FONT, int(sp * S))


def dp(v):
    return int(v * S)


def mk(w_dp, h_dp, bg=BG):
    im = Image.new("RGBA", (dp(w_dp), dp(h_dp)), bg + (255,))
    return im, ImageDraw.Draw(im, "RGBA")


def rr(im, box, radius, rgba):
    """局部合成：只把这块矩形和底图混合一次，画笔 d 依旧有效（alpha_composite 会换 buffer）。"""
    x0, y0, x1, y1 = [int(v) for v in box]
    x0 = max(0, x0); y0 = max(0, y0)
    x1 = min(im.width, x1); y1 = min(im.height, y1)
    if x1 <= x0 or y1 <= y0:
        return
    w, h = x1 - x0, y1 - y0
    patch = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(patch).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=rgba)
    im.paste(Image.alpha_composite(im.crop((x0, y0, x1, y1)), patch), (x0, y0))


def centered(d, box, text, font, fill):
    tw = d.textlength(text, font=font)
    x0, y0, x1, y1 = box
    d.text((x0 + (x1 - x0 - tw) / 2, y0 + (y1 - y0 - font.size * 1.28) / 2), text, font=font, fill=fill)


# ============================================================ ① 控制台
def console():
    W, H = 393, 851
    im, d = mk(W, H)
    # 预览
    d.rectangle([0, 0, dp(W), dp(H)], fill=(32, 27, 22))
    rr(im, [dp(30), dp(90), dp(363), dp(470)], dp(2), (72, 60, 48, 255))
    # 顶栏
    d.text((dp(16), dp(18)), "DEYVA", font=f(13, True), fill=L1)
    d.text((dp(80), dp(20)), "/ FILM LAB", font=f(9), fill=L3)

    sheet_h = 519
    top = H - sheet_h
    rr(im, [0, dp(top), dp(W), dp(H)], dp(20), PANEL + (255,))
    d.rectangle([0, dp(top + 20), dp(W), dp(H)], fill=PANEL)
    d.line([(dp(0), dp(top + 0.5)), (dp(W), dp(top + 0.5))], fill=(255, 255, 255, 26), width=1)

    y = top
    # 把手
    rr(im, [dp(W / 2 - 18), dp(y + 14), dp(W / 2 + 18), dp(y + 18)], dp(2), (60, 54, 46, 255))
    y += 32
    # 片名行
    d.text((dp(16), dp(y + 8)), "Portra 400", font=f(15, True), fill=L1)
    d.text((dp(16), dp(y + 28)), "Kodak Endura 相纸  ·  +0.00 EV", font=f(9.5), fill=L3)
    # 图标 + 导出
    for i, cx in enumerate([W - 150, W - 110]):
        d.ellipse([dp(cx - 12), dp(y + 12), dp(cx + 12), dp(y + 36)], outline=SEP, width=1)
    rr(im, [dp(W - 92), dp(y + 10), dp(W - 16), dp(y + 38)], dp(9), ACC + (255,))
    centered(d, [dp(W - 92), dp(y + 10), dp(W - 16), dp(y + 38)], "导出", f(12, True), (20, 16, 12))
    y += 46

    # 页签 1：胶片 / 调校（36dp, 13.5sp）
    item = (W - 20) / 2
    for i, lab in enumerate(["胶片", "调校"]):
        cx = 10 + item * i + item / 2
        centered(d, [dp(10 + item * i), dp(y), dp(10 + item * (i + 1)), dp(y + 36)], lab,
                 f(13.5, i == 0), L1 if i == 0 else L3)
        if i == 0:
            uw = item * 0.34
            rr(im, [dp(cx - uw / 2), dp(y + 33), dp(cx + uw / 2), dp(y + 35)], dp(1), ACC + (255,))
    y += 36

    # 页签 2：胶片 / 相纸（34dp, 13sp）
    pad = 12
    inner = W - pad * 2
    item = inner / 2
    for i, lab in enumerate(["胶片", "相纸"]):
        cx = pad + item * i + item / 2
        centered(d, [dp(pad + item * i), dp(y), dp(pad + item * (i + 1)), dp(y + 34)], lab,
                 f(13, i == 0), L1 if i == 0 else L3)
        if i == 0:
            uw = item * 0.34
            rr(im, [dp(cx - uw / 2), dp(y + 31), dp(cx + uw / 2), dp(y + 33)], dp(1), ACC + (255,))
    y += 34

    # 品牌 chip 行（dense: 高 28）+ 右端 色彩/校色原色
    row_top = y + 1
    font11 = f(11)
    chips = ["全部", "柯达 彩色负片", "富士"]
    cx = pad + dp(4)
    for i, c in enumerate(chips):
        tw = d.textlength(c, font=font11)
        cw = tw + dp(20)
        ch = dp(28)
        if i == 0:
            rr(im, [cx, row_top, cx + cw, row_top + ch], dp(10), (255, 165, 60, 40))
        d.rounded_rectangle([cx, row_top, cx + cw, row_top + ch], radius=dp(10),
                            outline=(255, 165, 60, 140) if i == 0 else SEP, width=1)
        d.text((cx + dp(10), row_top + ch / 2 - dp(7.5)), c, font=font11, fill=ACC if i == 0 else L2)
        cx += cw + dp(6)

    # 右端
    seg_h = dp(26)
    font95b = f(9.5, True)
    items = [d.textlength(lab, font=font95b) + dp(16) for lab in ["校色", "原色"]]
    seg_w = sum(items) + dp(3)
    seg_x = dp(W - pad - 2) - seg_w
    lab_x = seg_x - dp(7) - d.textlength("色彩", font=f(9.5)) - dp(6)
    d.text((lab_x, row_top + seg_h / 2 - dp(6)), "色彩", font=f(9.5), fill=L3)
    d.rectangle([lab_x - dp(7), row_top + dp(6), lab_x - dp(6), row_top + dp(20)], fill=SEP)
    d.rounded_rectangle([seg_x, row_top, seg_x + seg_w, row_top + seg_h], radius=dp(8), fill=RAISED)
    ix = seg_x + dp(1.5)
    for i, lab in enumerate(["校色", "原色"]):
        sel = i == 0
        if sel:
            rr(im, [ix, row_top + dp(1.5), ix + items[i], row_top + seg_h - dp(1.5)], dp(6), ACC_SOFT)
        centered(d, [ix, row_top + dp(1.5), ix + items[i], row_top + seg_h - dp(1.5)],
                 lab, font95b, ACC if sel else L3)
        ix += items[i]
    y += 30

    # 网格：起点
    y += 4
    grid_top = y
    gap = dp(6)
    cell_w = (inner - gap * 2) / 3
    img_h = cell_w / 1.28
    step = img_h + dp(3) + dp(4) + dp(25) + dp(2) + dp(3) + gap
    tones = [(96, 74, 58), (86, 68, 56), (104, 84, 62), (74, 62, 54), (94, 78, 64), (110, 92, 70)]
    names = ["Portra 400", "Portra 800", "Ektar 100", "Gold 200", "Ultramax 400", "ColorPlus 200"]
    rows = 0
    for r in range(3):
        y0 = grid_top + r * step
        if y0 + step - gap > dp(H) - dp(120):
            break
        for c in range(3):
            x0 = dp(pad) + c * (cell_w + gap)
            sel = (r == 0 and c == 0)
            rr(im, [x0, y0, x0 + cell_w, y0 + img_h], dp(8), tones[(r * 3 + c) % 6] + (255,))
            d.rounded_rectangle([x0, y0, x0 + cell_w, y0 + img_h], radius=dp(8),
                                outline=ACC + (255,) if sel else (255, 255, 255, 18), width=2 if sel else 1)
            nm = names[(r * 3 + c) % 6]
            d.text((x0 + dp(4), y0 + img_h + dp(7)), nm, font=f(10, sel), fill=ACC if sel else L2)
        rows += 1
    # 底部渐隐


    # 曝光行
    ey = H - 74
    d.text((dp(pad + 2), dp(ey)), "胶片曝光", font=f(12.5), fill=L2)
    d.text((dp(pad + 2 + 52), dp(ey + 1)), "—3…+3", font=f(9), fill=L3)
    d.text((dp(W - pad - 62), dp(ey)), "+0.00 EV", font=f(12.5), fill=L1)
    # 刻度滑杆
    bx0, bx1 = dp(pad + 2), dp(W - pad - 40)
    base_y = dp(ey + 30)
    for i in range(49):
        x = bx0 + (bx1 - bx0) * i / 48
        h = dp(9) if i % 8 else dp(13)
        d.line([(x, base_y), (x, base_y - h)], fill=(255, 255, 255, 60 if i % 8 else 130), width=2)
    cur = bx0 + (bx1 - bx0) * 0.5
    d.line([(cur, base_y), (cur, base_y - dp(18))], fill=L1, width=3)

    im.convert("RGB").save("r21_console.png")
    print("sheet=%.1f%% grid_top=%.0fdp 可见行数=%d 网格底部余量=%.0f dp" %
          (519 / H * 100, grid_top, rows, (H - 120) - (grid_top + rows * step)))


# ============================================================ ② 导出面板
def export_panel():
    PW, PH = 289, 620
    im, d = mk(PW, PH, PANEL)
    d.rectangle([0, 0, dp(PW), dp(PH)], fill=PANEL)

    pad = 16
    y = 0
    d.text((dp(pad), dp(y + 14)), "导出", font=f(17, True), fill=L1)
    src = "源片 4032×3024"
    d.text((dp(PW - 50) - d.textlength(src, font=f(10)), dp(y + 20)), src, font=f(10), fill=L3)
    centered(d, [dp(PW - 46), dp(y + 4), dp(PW - 2), dp(y + 48)], "×", f(18), L2)
    y += 50
    d.line([(0, dp(y)), (dp(PW), dp(y))], fill=(255, 255, 255, 18), width=1)

    # 配方
    y += 9
    d.text((dp(pad), dp(y + 8)), "配方", font=f(10), fill=L3)
    cx = pad + dp(10) + d.textlength("配方", font=f(10)) + dp(10)
    for i, lab in enumerate(["JPEG sRGB", "JPEG P3", "PNG 无损", "TIFF 16 位"]):
        font = f(10.5, i == 0)
        tw = d.textlength(lab, font=font)
        cw = tw + dp(20)
        if i == 0:
            rr(im, [cx, dp(y), cx + cw, dp(y + 27)], dp(9), (255, 165, 60, 40))
        d.rounded_rectangle([cx, dp(y), cx + cw, dp(y + 27)], radius=dp(9),
                            outline=(255, 165, 60, 140) if i == 0 else SEP, width=1)
        d.text((cx + dp(10), dp(y + 7)), lab, font=font, fill=ACC if i == 0 else L2)
        cx += cw + dp(6)
        if cx > dp(PW - 40):
            break
    y += 38

    # 格式
    y += 12
    d.text((dp(pad), dp(y)), "格式", font=f(12, True), fill=L1)
    spec = "有损 · 通用"
    d.text((dp(PW - pad) - d.textlength(spec, font=f(10)), dp(y + 2)), spec, font=f(10), fill=L3)
    y += 22
    tiles = [("JPEG", "有损 · 通用"), ("PNG", "无损 · 可透明"), ("TIFF", "16 位无损"),
             ("HDR JPEG", "增益图 · 高动态"), ("HEIF", "HEVC · 约半体积")]
    gap = dp(6)
    tw3 = (dp(PW) - dp(pad) * 2 - gap * 2) / 3
    for i, (name, cap) in enumerate(tiles):
        r, c = divmod(i, 3)
        x0 = dp(pad) + c * (tw3 + gap)
        y0 = dp(y) + r * (dp(50) + gap)
        sel = i == 0
        rr(im, [x0, y0, x0 + tw3, y0 + dp(50)], dp(11),
           (255, 165, 60, 26) if sel else RAISED)
        d.rounded_rectangle([x0, y0, x0 + tw3, y0 + dp(50)], radius=dp(11),
                            outline=(255, 165, 60, 184) if sel else SEP, width=1)
        d.text((x0 + dp(9), y0 + dp(9)), name, font=f(12.5, sel), fill=ACC if sel else L1)
        d.text((x0 + dp(9), y0 + dp(29)), cap, font=f(9), fill=(255, 165, 60, 204) if sel else L3)
    y += 50 * 2 + 6
    y += 8
    d.line([(0, dp(y)), (dp(PW), dp(y))], fill=(255, 255, 255, 15), width=1)

    # 行
    def seg_row(y, label, opts, sel_i):
        d.text((dp(pad), dp(y + 8)), label, font=f(11), fill=L3)
        x = dp(pad + 44)
        # 轨道
        widths = [d.textlength(o, font=f(11.5, j == sel_i)) + dp(20) for j, o in enumerate(opts)]
        total = sum(widths) + dp(4)
        rr(im, [x, dp(y), x + total, dp(y + 33)], dp(12), PANEL + (255,))
        ix = x + dp(2)
        for j, o in enumerate(opts):
            if j == sel_i:
                rr(im, [ix, dp(y + 2), ix + widths[j], dp(y + 31)], dp(10), ACC + (255,))
            centered(d, [ix, dp(y + 2), ix + widths[j], dp(y + 31)], o,
                     f(11.5, j == sel_i), (255, 255, 255) if j == sel_i else L2)
            ix += widths[j]

    y += 4
    seg_row(y, "尺寸", ["全尺寸", "2048", "1600", "1280"], 0)
    y += 33
    d.text((dp(pad + 44 + 2), dp(y + 2)), "4032 × 3024 · 12.2 MP", font=f(10), fill=L3)
    y += 17
    seg_row(y, "色彩", ["sRGB", "Display P3"], 0)
    y += 36
    d.text((dp(pad), dp(y + 8)), "质量", font=f(11), fill=L3)
    d.text((dp(PW - pad) - dp(20), dp(y + 5)), "100", font=f(13), fill=L1)
    y += 22
    # slider
    sx0, sx1 = dp(pad + 38), dp(PW - pad - 6)
    d.rounded_rectangle([sx0, dp(y + 11), sx1, dp(y + 15)], radius=dp(2), fill=PANEL)
    d.rounded_rectangle([sx0, dp(y + 11), sx1, dp(y + 15)], radius=dp(2), fill=ACC)
    d.ellipse([sx1 - dp(9), dp(y + 4), sx1 + dp(9), dp(y + 22)], fill=ACC)
    y += 30
    d.line([(0, dp(y)), (dp(PW), dp(y))], fill=(255, 255, 255, 15), width=1)
    y += 6

    # 文件名
    d.text((dp(pad), dp(y + 9)), "文件名", font=f(11), fill=L3)
    x = dp(pad + 44)
    avail = dp(PW - pad) - x
    tw4 = (avail - dp(6) * 3) / 4
    for i, lab in enumerate(["原片名", "胶片", "相纸", "日期"]):
        x0 = x + i * (tw4 + dp(6))
        on = i < 3
        rr(im, [x0, dp(y), x0 + tw4, dp(y + 30)], dp(9), (255, 165, 60, 40) if on else PANEL)
        d.rounded_rectangle([x0, dp(y), x0 + tw4, dp(y + 30)], radius=dp(9),
                            outline=(255, 165, 60, 128) if on else SEP, width=1)
        centered(d, [x0, dp(y), x0 + tw4, dp(y + 30)], lab, f(10, on), ACC if on else L2)
    y += 34
    d.text((dp(pad + 44), dp(y)), "IMG_4821_Portra 400_Kodak Endura.jpg", font=f(10), fill=L3)
    y += 19
    seg_row(y, "存储到", ["照片", "文件", "共享"], 0)
    y += 36

    # 摘要 + 整宽按钮
    y += 6
    d.line([(0, dp(y)), (dp(PW), dp(y))], fill=(255, 255, 255, 18), width=1)
    y += 12
    d.text((dp(pad), dp(y)), "JPEG · sRGB · 全尺寸", font=f(11), fill=L2)
    d.text((dp(pad), dp(y + 16)), "IMG_4821_Portra 400_Kodak Endura.jpg", font=f(9.5), fill=L3)
    y += 32
    rr(im, [dp(pad), dp(y), dp(PW - pad), dp(y + 46)], dp(14), ACC + (255,))
    centered(d, [dp(pad), dp(y), dp(PW - pad), dp(y + 46)], "导出", f(15.5, True), (20, 16, 12))
    y += 46 + 14
    print("导出面板内容高度 ≈ %d dp（上限 620）" % y)
    im.convert("RGB").save("r21_export.png")


console()
export_panel()
