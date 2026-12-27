#!/usr/bin/env python3
"""Paints the sakura stage: the duel's pixel-art background (proprietary, part of the game).

Writes:
  assets/stage/sakura.png         480x270: dusk sky, Fuji, hills, a pagoda and a torii, two cherry trees, the path
  assets/stage/sakura-clouds.png  480x40, transparent: thin clouds that drift across the upper sky

Everything is drawn from code with a fixed seed, so the images only change when this script does. The falling
petals are animated in the game (`SakuraStage.scala`). With --check, nothing is written: the script fails if an
image differs from what it would paint.
"""
import os
import random
import struct
import sys
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
W, H = 480, 270
# The path the fighters stand on (their feet are on row 202, see Layout.FeetY), and the grass below it.
PATH_TOP, GRASS_TOP = 180, 206


def hexc(s, a=255):
    return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16), a)


# Palette: a spring dusk. The top stays dark so the status bar reads; pinks sit low, behind the fighters' heads.
SKY = [hexc(c) for c in ("2b2a4c", "3d3560", "574474", "7a5486", "a26690", "c97a96", "e3959e", "f2b3a6")]
SUN, SUN_RIM = hexc("fbe6c8"), hexc("f6cdb2")
FUJI, FUJI_SHADE, SNOW, SNOW_SHADE = hexc("6d5687"), hexc("5d4979"), hexc("eee2ee"), hexc("cdbcd8")
HILL_FAR, HILL_NEAR = hexc("57426f"), hexc("443459")
DARK = hexc("2f2440")
TORII, TORII_DARK = hexc("b23a3e"), hexc("7d2530")
PATH, PATH_LIGHT, PATH_DARK = hexc("c8a97e"), hexc("dcc39c"), hexc("a98a62")
GRASS = [hexc(c) for c in ("7c9b4f", "6a8a43", "587538", "455d2c")]
TRUNK, TRUNK_DARK = hexc("5a3a36"), hexc("3a2428")
BLOSSOM = [hexc(c) for c in ("fbe0e8", "f5bfd0", "e89ab6", "c87196")]  # light to shadow
PETAL = hexc("f7c6d5")
CLOUD = hexc("e9c3d3", 120)

BAYER = [[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]]


class Canvas:
    def __init__(self, w, h, fill=(0, 0, 0, 0)):
        self.w, self.h = w, h
        self.px = [[fill] * w for _ in range(h)]

    def set(self, x, y, c):
        if 0 <= x < self.w and 0 <= y < self.h:
            self.px[y][x] = c

    def get(self, x, y):
        return self.px[y][x]

    def rect(self, x0, y0, x1, y1, c):
        for y in range(max(0, y0), min(self.h, y1)):
            for x in range(max(0, x0), min(self.w, x1)):
                self.px[y][x] = c

    def png(self):
        raw = b"".join(b"\x00" + b"".join(bytes(p) for p in row) for row in self.px)

        def chunk(kind, data):
            return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

        return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", self.w, self.h, 8, 6, 0, 0, 0))
                + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))


def sky(c):
    """A banded gradient with ordered dithering between bands, from 0 to the path."""
    top, bottom = 0, PATH_TOP
    for y in range(top, bottom):
        t = (y - top) / (bottom - top) * (len(SKY) - 1)
        i = min(int(t), len(SKY) - 2)
        frac = t - i
        for x in range(W):
            c.set(x, y, SKY[i + 1] if frac * 16 > BAYER[y % 4][x % 4] + 0.5 else SKY[i])


def sun(c, cx, cy, r):
    for y in range(cy - r - 2, cy + r + 3):
        for x in range(cx - r - 2, cx + r + 3):
            d = ((x - cx) ** 2 + (y - cy) ** 2) ** 0.5
            if d <= r:
                c.set(x, y, SUN)
            elif d <= r + 2 and (x + y) % 2 == 0:
                c.set(x, y, SUN_RIM)


def fuji(c, peak_x, peak_y, base_y, half):
    rng = random.Random(3)
    snow_line = [peak_y + 10 + rng.choice((0, 1, 2, 3, 5)) for _ in range(W)]
    for x in range(peak_x - half, peak_x + half + 1):
        d = abs(x - peak_x) / half
        # A concave profile: steep near the top, spreading at the foot.
        top = int(peak_y + (base_y - peak_y) * (d ** 1.6))
        if abs(x - peak_x) < 4:
            top = peak_y + 1  # a flat crater rim
        for y in range(top, base_y):
            shade = FUJI_SHADE if x > peak_x + (y - peak_y) * 0.15 else FUJI
            if y < snow_line[x % W] + (abs(x - peak_x) // 6):
                shade = SNOW_SHADE if x > peak_x else SNOW
            c.set(x, y, shade)


def hills(c, base, amp, color, phase, period):
    import math
    for x in range(W):
        top = int(base - amp * (0.6 * math.sin(x / period + phase) + 0.4 * math.sin(x / (period * 0.37) + phase * 2)))
        for y in range(top, PATH_TOP):
            c.set(x, y, color)


def pagoda(c, x, base):
    """Three roofs with upturned eaves, a spire, on the far hill."""
    tiers = [(18, 8), (14, 7), (10, 6)]
    y = base
    for w, h in tiers:
        c.rect(x - w // 2 + 3, y - h, x + w // 2 - 3, y, DARK)          # wall
        c.rect(x - w // 2, y - h - 2, x + w // 2, y - h, DARK)           # roof
        c.set(x - w // 2 - 1, y - h - 3, DARK)
        c.set(x + w // 2, y - h - 3, DARK)                                # upturned tips
        y -= h + 2
    c.rect(x - 1, y - 9, x + 1, y, DARK)                                 # spire


def torii(c, x, base, h=26, w=30):
    c.rect(x - w // 2 + 4, base - h + 4, x - w // 2 + 7, base, TORII)    # pillars
    c.rect(x + w // 2 - 7, base - h + 4, x + w // 2 - 4, base, TORII)
    c.rect(x - w // 2 + 2, base - h + 9, x + w // 2 - 2, base - h + 11, TORII)  # nuki
    c.rect(x - w // 2, base - h + 1, x + w // 2, base - h + 4, TORII)     # kasagi
    c.rect(x - w // 2 - 2, base - h, x - w // 2 + 2, base - h + 2, TORII)
    c.rect(x + w // 2 - 2, base - h, x + w // 2 + 2, base - h + 2, TORII) # upturned ends
    c.rect(x - w // 2, base - h + 3, x + w // 2, base - h + 4, TORII_DARK)
    c.rect(x - 1, base - h + 4, x + 1, base - h + 9, TORII_DARK)         # gakuzuka


def ground(c):
    rng = random.Random(7)
    c.rect(0, PATH_TOP, W, GRASS_TOP, PATH)
    c.rect(0, PATH_TOP, W, PATH_TOP + 2, PATH_LIGHT)
    for _ in range(420):
        x, y = rng.randrange(W), rng.randrange(PATH_TOP + 2, GRASS_TOP)
        c.set(x, y, rng.choice((PATH_DARK, PATH_LIGHT)))
    for i, y0 in enumerate((GRASS_TOP, GRASS_TOP + 14, GRASS_TOP + 30, GRASS_TOP + 48)):
        c.rect(0, y0, W, H, GRASS[i])
        # a ragged edge between bands
        for x in range(0, W, 2):
            if rng.random() < 0.5:
                c.set(x, y0 - 1, GRASS[i])
    for _ in range(900):  # tufts
        x, y = rng.randrange(W), rng.randrange(GRASS_TOP + 2, H)
        c.set(x, y, GRASS[min(3, max(0, (y - GRASS_TOP) // 16 - 1))])
        c.set(x, y - 1, GRASS[min(3, max(0, (y - GRASS_TOP) // 16 - 1))])
    for _ in range(180):  # fallen petals on the path and the grass
        x, y = rng.randrange(W), rng.randrange(PATH_TOP + 2, H)
        c.set(x, y, PETAL)
        if rng.random() < 0.4:
            c.set(x + 1, y, BLOSSOM[1])


def blossom(c, cx, cy, r, rng):
    """A cloud of blossom: light on top, shadow below, a dithered edge."""
    for y in range(cy - r, cy + r + 1):
        for x in range(cx - r - 3, cx + r + 4):
            d = (((x - cx) / 1.25) ** 2 + (y - cy) ** 2) ** 0.5
            if d > r:
                continue
            edge = d > r - 2
            if edge and rng.random() < 0.45:
                continue
            light = (cy - y) / r + rng.uniform(-0.35, 0.35)
            shade = BLOSSOM[0] if light > 0.45 else BLOSSOM[1] if light > -0.1 else BLOSSOM[2] if light > -0.6 else BLOSSOM[3]
            c.set(x, y, shade)


def branch(c, x0, y0, x1, y1, width):
    steps = max(abs(x1 - x0), abs(y1 - y0))
    for i in range(steps + 1):
        x = round(x0 + (x1 - x0) * i / steps)
        y = round(y0 + (y1 - y0) * i / steps)
        w = max(1, round(width * (1 - 0.6 * i / steps)))
        for k in range(w):
            c.set(x, y + k, TRUNK if k < w - 1 or w == 1 else TRUNK_DARK)


def tree(c, root_x, mirror, seed):
    rng = random.Random(seed)
    s = -1 if mirror else 1
    # trunk: leaning in toward the arena, darker on the outer side
    for y in range(84, GRASS_TOP - 2):
        lean = int((GRASS_TOP - 2 - y) * 0.18) * s
        for k in range(9):
            x = root_x + lean + k * s
            c.set(x, y, TRUNK_DARK if k < 3 else TRUNK)
    c.rect(root_x - 6 if not mirror else root_x - 8, GRASS_TOP - 6, root_x + 14 if not mirror else root_x + 6, GRASS_TOP - 2, TRUNK_DARK)  # roots
    top_x = root_x + int((GRASS_TOP - 86) * 0.18) * s + 4 * s
    branches = [(top_x, 98, top_x + 70 * s, 82, 4), (top_x, 104, top_x + 46 * s, 116, 3), (top_x, 100, top_x + 18 * s, 74, 3),
                (top_x + 40 * s, 88, top_x + 96 * s, 96, 2)]
    for b in branches:
        branch(c, *b)
    blooms = [(top_x + 6 * s, 82, 20), (top_x + 40 * s, 76, 17), (top_x + 72 * s, 84, 15), (top_x + 98 * s, 96, 11),
              (top_x + 48 * s, 112, 13), (top_x - 6 * s, 106, 14), (top_x + 22 * s, 96, 16)]
    for (bx, by, r) in blooms:
        blossom(c, bx, by, r, rng)


def stage():
    c = Canvas(W, H)
    sky(c)
    sun(c, 318, 118, 16)
    fuji(c, 214, 84, PATH_TOP, 168)
    hills(c, PATH_TOP - 16, 7, HILL_FAR, 0.4, 38)
    pagoda(c, 402, PATH_TOP - 10)
    hills(c, PATH_TOP - 7, 4, HILL_NEAR, 2.1, 24)
    torii(c, 104, PATH_TOP)
    ground(c)
    tree(c, 0, mirror=False, seed=11)
    tree(c, W - 1, mirror=True, seed=12)
    return c


def clouds():
    rng = random.Random(5)
    c = Canvas(W, 40)
    for _ in range(7):
        x, y, length = rng.randrange(W), rng.randrange(4, 34), rng.randrange(40, 110)
        for i in range(length):
            thick = 2 if length * 0.2 < i < length * 0.8 else 1
            for k in range(thick):
                c.set((x + i) % W, y + k, CLOUD)
        for i in range(int(length * 0.3), int(length * 0.6)):  # a puff on top
            c.set((x + i) % W, y - 1, CLOUD)
    return c


def outputs():
    return {"assets/stage/sakura.png": stage().png(), "assets/stage/sakura-clouds.png": clouds().png()}


def main():
    check = "--check" in sys.argv
    stale = []
    for path, data in outputs().items():
        full = os.path.join(ROOT, path)
        if check:
            if not os.path.exists(full) or open(full, "rb").read() != data:
                stale.append(path)
        else:
            os.makedirs(os.path.dirname(full), exist_ok=True)
            open(full, "wb").write(data)
            print("wrote", path)
    if stale:
        sys.exit("Out of date, run scripts/make-stage.py: " + ", ".join(stale))


if __name__ == "__main__":
    main()
