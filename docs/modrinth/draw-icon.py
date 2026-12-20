"""Draws the Simply Seasons icon: a pixel-art tree whose crown shows the four seasons. No libraries needed."""
import math, struct, sys, zlib

N = 32  # pixels across, drawn larger without smoothing


def hexc(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5)) + (255,)


def noise(x, y, seed):
    v = math.sin(x * 12.9898 + y * 78.233 + seed * 37.719) * 43758.5453
    return v - math.floor(v)


img = [[(0, 0, 0, 0)] * N for _ in range(N)]

# Rounded square background: sky fading from blue at the top to pale at the horizon.
top, bottom = hexc('#3d6fb0'), hexc('#a9d3ee')
for y in range(N):
    for x in range(N):
        cx, cy = min(x, N - 1 - x), min(y, N - 1 - y)
        r = 4
        if cx < r and cy < r and (r - cx - 0.5) ** 2 + (r - cy - 0.5) ** 2 > r * r:
            continue
        t = y / (N - 1)
        img[y][x] = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3)) + (255,)

# Ground: snow on the left (winter side), autumn grass on the right.
for y in range(25, N):
    for x in range(N):
        if img[y][x][3] == 0:
            continue
        if x < 16:
            c = hexc('#eef5fb') if noise(x, y, 1) > 0.25 else hexc('#c9dcec')
        else:
            c = hexc('#c9a227') if noise(x, y, 2) > 0.3 else hexc('#a87d1c')
        if y == 25:
            c = hexc('#ffffff') if x < 16 else hexc('#d8b43a')
        img[y][x] = c

# Trunk and a couple of branches.
bark, barkDark = hexc('#6b4226'), hexc('#4a2c18')
for y in range(19, 26):
    for x in range(14, 18):
        img[y][x] = barkDark if x == 17 or (y > 23 and x == 14) else bark

# Crown: a circle split into four seasons, starting top left and going round.
cx, cy, R = 16.0, 12.0, 10.5
seasons = {
    'spring': (hexc('#8bd96a'), hexc('#5fb24a'), hexc('#f6a6c9')),   # fresh green, blossoms
    'summer': (hexc('#2f9e44'), hexc('#1f7a33'), None),             # deep green
    'autumn': (hexc('#ec7a2c'), hexc('#c4471f'), hexc('#f2c23a')),   # orange, red, yellow flecks
    'winter': (hexc('#ffffff'), hexc('#8fa9bf'), hexc('#d9e6f0')),   # snow resting on frosty branches
}
for y in range(N):
    for x in range(N):
        dx, dy = x + 0.5 - cx, y + 0.5 - cy
        d = math.hypot(dx, dy * 1.05)
        if d > R:
            continue
        # Lumpy edge, like leaves.
        if d > R - 1.0 and noise(x, y, 3) > 0.6:
            continue
        if dx < 0 and dy < 0:
            name = 'spring'
        elif dx >= 0 and dy < 0:
            name = 'summer'
        elif dx >= 0:
            name = 'autumn'
        else:
            name = 'winter'
        light, dark, fleck = seasons[name]
        # Light from the top left: shade the lower right of the crown.
        shade = (dx * 0.6 + dy * 0.8) / R + (noise(x, y, 4) - 0.5) * 0.5
        c = dark if shade > (-0.15 if name == 'winter' else 0.35) else light
        if fleck and noise(x, y, 5) > 0.82:
            c = fleck
        img[y][x] = c

# Two snowflakes falling on the winter side, a sun glint on the summer side.
for (x, y) in ((3, 9), (6, 4), (2, 15)):
    img[y][x] = hexc('#ffffff')
for (x, y) in ((28, 3), (27, 3), (28, 4), (27, 4)):
    img[y][x] = hexc('#ffe27a')


def write_png(path, scale):
    raw = b''
    for y in range(N * scale):
        row = img[y // scale]
        raw += b'\x00' + b''.join(bytes(row[x // scale]) for x in range(N * scale))
    def chunk(t, data):
        return struct.pack('>I', len(data)) + t + data + struct.pack('>I', zlib.crc32(t + data) & 0xffffffff)
    png = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', N * scale, N * scale, 8, 6, 0, 0, 0))
    png += chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')
    open(path, 'wb').write(png)


write_png(sys.argv[1], 4)    # 128 px, in the mod
write_png(sys.argv[2], 16)   # 512 px, for Modrinth
print('ok')
