import zlib, struct, math

W, H = 1280, 960
COLS, ROWS = 8, 6
cw, ch = W // COLS, H // ROWS


def cell_color(c, r):
    return (8 + c * 30, 8 + r * 40, 120)


def px(x, y):
    col = cell_color(min(x // cw, COLS - 1), min(y // ch, ROWS - 1))
    # white grid every cell
    if x % cw == 0 or y % ch == 0:
        return (255, 255, 255)
    # 32px checker inside each cell -> reveals blur / scaling / shift
    if ((x % cw) // 32 + (y % ch) // 32) % 2 == 1:
        col = (min(255, col[0] + 30), min(255, col[1] + 30), min(255, col[2] + 30))
    # main diagonal TL->BR (asymmetry marker)
    if abs(y - (x * H / W)) < 2.0:
        return (255, 255, 255)
    # center crosshair
    cx, cy = W // 2, H // 2
    if abs(x - cx) < 2 or abs(y - cy) < 2:
        return (255, 255, 255)
    return col


# corner markers: TL red, TR green, BL blue, BR yellow (detect rotate/flip)
def corner(x, y):
    S = 90
    if x < S and y < S:
        return (255, 0, 0)
    if x >= W - S and y < S:
        return (0, 220, 0)
    if x < S and y >= H - S:
        return (0, 90, 255)
    if x >= W - S and y >= H - S:
        return (255, 230, 0)
    return None


raw = bytearray()
for y in range(H):
    raw.append(0)  # filter type 0
    row = bytearray()
    for x in range(W):
        c = corner(x, y) or px(x, y)
        row += bytes(c)
    raw += row


def chunk(tag, data):
    return (struct.pack(">I", len(data)) + tag + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))


png = b"\x89PNG\r\n\x1a\n"
png += chunk(b"IHDR", struct.pack(">IIBBBBB", W, H, 8, 2, 0, 0, 0))
png += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
png += chunk(b"IEND", b"")

out = r"C:\Users\Administrator\Desktop\overscan-test-grid.png"
with open(out, "wb") as f:
    f.write(png)
print("written:", out, len(png), "bytes")
