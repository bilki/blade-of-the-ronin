#!/usr/bin/env python3
"""Hazama (間) preview art generator.

Draws the storyboard panels, animated GIFs and contact sheets for the Hazama skill-moment proposal. Everything is
drawn procedurally at the game's logical resolution (480x270) with hard pixels and the game palette, then upscaled
with nearest-neighbour. The duel backdrop and the fighters come straight from assets/stage and assets/fighters, and
the lettering uses the game's own Kenzan font atlas (assets/fonts, glyph tables read from FontData.scala).

Run from anywhere:  python3 docs/previews/hazama/make_previews.py        (needs Pillow: pip install pillow)

This is throwaway preview art. Nothing here is game code or a final asset.
"""
from __future__ import annotations

import math
import re
from functools import lru_cache
from pathlib import Path
from random import Random

from PIL import Image, ImageDraw

OUT = Path(__file__).resolve().parent
ROOT = OUT.parents[2]
W, H = 480, 270
BAR = 28  # letterbox bar height once fully in
STILL_SCALE = 3
GIF_SCALE = 2


def hx(s: str) -> tuple[int, int, int]:
    return tuple(int(s[i:i + 2], 16) for i in (0, 2, 4))  # type: ignore[return-value]


# Game palette (Palette.scala) plus a few derived shades of those hues.
INK = hx("14110f"); CRIMSON = hx("a4161a"); STEEL = hx("d8dde3"); SPARK = hx("f2c14e")
BALANCE = hx("4aa3a2"); WOUND = hx("ff4d4d"); ARMOUR = hx("b07a3c"); MIST = hx("c9b79c")
SKY_TOP = hx("2b2d42"); SKY_MID = hx("6d4c5c"); HORIZON = hx("e0a458"); GRASS_D = hx("5c4a1f")
# derived
CRIM_D = hx("5e0e11"); CRIM_DD = hx("3a1416"); STEEL_D = hx("8d949e"); ARM_D = hx("6e4a22"); ARM_L = hx("d9a15e")
LEATHER = hx("6b4a2e"); LEATHER_L = hx("8a6240"); WHITE = hx("ffffff")

# ---------------------------------------------------------------------------------------------------------------
# Timing (ms). Counted length = hit-stop + trigger + intro + play + outcome. Lead-in and return are context frames.
LEAD, HITSTOP, TRIG, INTRO, PLAY = 300, 80, 200, 250, 3000
T_HS = LEAD
T_TR = T_HS + HITSTOP
T_IN = T_TR + TRIG
T_PL = T_IN + INTRO
RETURN_MS = 600

# ---------------------------------------------------------------------------------------------------------------
# Glyphs for the stamps (rendered once from Noto Serif JP Black, thresholded to hard pixels, 32x32).
GLYPHS: dict[str, list[str]] = {
    "隙": [
        "................................",
        "................................",
        "................................",
        "................................",
        "...#......#........#####........",
        "...###...###...#...####.........",
        "...##########.####.####.###.....",
        "...####..##############..####...",
        "...####.#####.####.####...####..",
        "...####.####.####..####...####..",
        "...####.###..###...####...####..",
        "...####.###.###....####..###....",
        "...####.##..#.###..####.#####...",
        "...####.##....###############...",
        "...####.#.....####......####....",
        "...####.#.....####......####....",
        "...####.##....####......####....",
        "...####..##...##############....",
        "...####..###..####......####....",
        "...####..###..####......####....",
        "...####..####.####......####....",
        "...####..####.##############....",
        "...####..####.####.####.####....",
        "...##########.##...####.#.......",
        "...####.#####.##...####.###.....",
        "...####.####.#####.####..###....",
        "...####.####.####..####..####...",
        "...####.##..####...####...####..",
        "...####.....###....####...####..",
        "...####....###...######...####..",
        "...####...##......#####....###..",
        "...####...........####..........",
    ],
    "受": [
        "................................",
        "................................",
        "................................",
        ".......................#........",
        "...................######.......",
        "...............###########......",
        "..........#################.....",
        "....################..#.........",
        ".......##.....###.....###.......",
        ".......####...####...######.....",
        "........####..####...#####......",
        "........####..#####..####.......",
        ".....#..####...###...##...##....",
        ".....##..##.........##...####...",
        ".....#########################..",
        "....###..................#####..",
        "...####.................####....",
        "..#####..............##.###.....",
        "..####..............#####.......",
        "...###.##################.......",
        "..........#........######.......",
        "...........#......######........",
        "...........##.....#####.........",
        "...........###...#####..........",
        "............#########...........",
        ".............#######............",
        "..............#######...........",
        "............##############......",
        "...........###################..",
        ".........#####...###########....",
        ".......#####.......#########....",
        ".....####.............#####.....",
    ],
    "斬": [
        "................................",
        "................................",
        "................................",
        ".......####.....................",
        ".......####.............###.....",
        ".......####..#.........#####....",
        ".......####.###..#....#######...",
        ".......####.####.##########.....",
        "..###################...........",
        ".......####......####...........",
        "...##..####.##...####...........",
        "...#############.####...........",
        "...###.########..####.....##....",
        "...###.########..####.....###...",
        "...###.########..####....#####..",
        "...###.########..#############..",
        "...############..####..####.....",
        "...###.########..####..####.....",
        "...###.########..####..####.....",
        "...###.########..####..####.....",
        "...###.########..####..####.....",
        "...############..####..####.....",
        "...###.#######...####..####.....",
        ".......####..#..####...####.....",
        ".......####.########...####.....",
        "..##################...####.....",
        ".......####.....###....####.....",
        ".......####....####....####.....",
        ".......####....###.....####.....",
        ".......####....##......####.....",
        ".......####...##.......####.....",
        ".......####...#........####.....",
    ],
    "止": [
        "................................",
        "................................",
        "................................",
        "................................",
        "..............######............",
        "..............#####.............",
        "..............#####.............",
        "..............#####.............",
        "..............#####.............",
        "..............#####.............",
        "..............#####.............",
        "......######..#####.............",
        "......#####...#####.............",
        "......#####...#####....###......",
        "......#####...#####....####.....",
        "......#####...#####...######....",
        "......#####...##############....",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####.............",
        "......#####...#####......##.....",
        "......#####...#####.....####....",
        "......#####...#####.....#####...",
        "..############################..",
        "................................",
    ],
}


def ease_out(t: float) -> float:
    t = min(1.0, max(0.0, t))
    return 1 - (1 - t) ** 3


def ease_io(t: float) -> float:
    t = min(1.0, max(0.0, t))
    return 4 * t ** 3 if t < 0.5 else 1 - (-2 * t + 2) ** 3 / 2


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def clamp01(t: float) -> float:
    return min(1.0, max(0.0, t))


# ---------------------------------------------------------------------------------------------------------------
# Canvas and fonts
class Cv:
    def __init__(self, img: Image.Image | None = None):
        self.img = img if img is not None else Image.new("RGB", (W, H), INK)
        self.d = ImageDraw.Draw(self.img)

    def rect(self, x0, y0, x1, y1, c):
        self.d.rectangle([round(x0), round(y0), round(x1), round(y1)], fill=c)

    def line(self, p, q, c, w=1):
        self.d.line([(round(p[0]), round(p[1])), (round(q[0]), round(q[1]))], fill=c, width=w)

    def poly(self, pts, c):
        self.d.polygon([(round(x), round(y)) for x, y in pts], fill=c)

    def ring(self, x, y, r, c, w=1):
        self.d.ellipse([round(x - r), round(y - r), round(x + r), round(y + r)], outline=c, width=w)

    def disc(self, x, y, r, c):
        self.d.ellipse([round(x - r), round(y - r), round(x + r), round(y + r)], fill=c)

    def px(self, x, y, c):
        self.d.point((round(x), round(y)), fill=c)

    def paste(self, im: Image.Image, x: int, y: int):
        self.img.paste(im, (round(x), round(y)), im if im.mode == "RGBA" else None)
        self.d = ImageDraw.Draw(self.img)

    def tint(self, c, a: float):
        self.img.paste(Image.blend(self.img, Image.new("RGB", self.img.size, c), a))
        self.d = ImageDraw.Draw(self.img)

    def copy(self) -> "Cv":
        return Cv(self.img.copy())


def dotted(cv: Cv, pts, c, on=2, off=3):
    """A dotted polyline."""
    phase, drawing = 0.0, True
    for a, b in zip(pts, pts[1:]):
        n = max(1, int(math.dist(a, b)))
        for i in range(n):
            if drawing:
                cv.px(lerp(a[0], b[0], i / n), lerp(a[1], b[1], i / n), c)
            phase += 1
            if phase >= (on if drawing else off):
                phase, drawing = 0, not drawing


@lru_cache(maxsize=None)
def font_tables():
    src = (ROOT / "modules/game/src/main/scala/ronin/game/FontData.scala").read_text(encoding="utf-8")
    parts = {"brush": src[src.index("object Brush"):src.index("object Small")], "small": src[src.index("object Small"):]}
    rx = re.compile(r'FontChar\("((?:\\.|[^"\\])*)", (\d+), (\d+), (\d+), (\d+)\)')
    out = {}
    for name, text in parts.items():
        spacing = int(re.search(r"val spacing: Int\s*= (\d+)", text).group(1))
        height = int(re.search(r"val height: Int\s*= (\d+)", text).group(1))
        chars = {}
        for ch, x, y, w, h in rx.findall(text):
            chars[ch.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\'", "'")] = (int(x), int(y), int(w), int(h))
        atlas = Image.open(ROOT / f"assets/fonts/kenzan-{name}.png").convert("RGBA")
        out[name] = (atlas, chars, spacing, height)
    return out


def text_width(s: str, font="small", scale=1) -> int:
    _, chars, sp, _ = font_tables()[font]
    return sum((chars.get(c, chars["?"])[2] + sp) for c in s) * scale - sp * scale


def text(cv: Cv, s: str, x: int, y: int, c, font="small", scale=1, shadow=None, center=False):
    atlas, chars, sp, _ = font_tables()[font]
    if center:
        x = x - text_width(s, font, scale) // 2
    for pass_c, ox in (((shadow, 1),) if shadow else ()) + ((c, 0),):
        cx = x
        for ch in s:
            gx, gy, gw, gh = chars.get(ch, chars["?"])
            g = atlas.crop((gx, gy, gx + gw, gy + gh))
            mask = g.split()[3]
            if scale != 1:
                mask = mask.resize((gw * scale, gh * scale), Image.NEAREST)
            cv.img.paste(Image.new("RGB", mask.size, pass_c), (cx + ox * scale, y + ox * scale), mask)
            cx += (gw + sp) * scale
    cv.d = ImageDraw.Draw(cv.img)


@lru_cache(maxsize=None)
def glyph_mask(ch: str) -> Image.Image:
    m = Image.new("L", (32, 32), 0)
    for y, row in enumerate(GLYPHS[ch]):
        for x, c in enumerate(row):
            if c == "#":
                m.putpixel((x, y), 255)
    return m


def glyph(cv: Cv, ch, x, y, scale, c):
    m = glyph_mask(ch).resize((32 * scale, 32 * scale), Image.NEAREST)
    cv.img.paste(Image.new("RGB", m.size, c), (round(x), round(y)), m)
    cv.d = ImageDraw.Draw(cv.img)


def seal(cv: Cv, cx, cy, ch, scale, bg=CRIMSON, fg=STEEL):
    """A hanko-style square seal with the kanji cut out of it."""
    half = 16 * scale + 4
    cv.rect(cx - half - 1, cy - half - 1, cx + half + 1, cy + half + 1, INK)
    cv.rect(cx - half, cy - half, cx + half, cy + half, bg)
    cv.d.rectangle([cx - half + 2, cy - half + 2, cx + half - 2, cy + half - 2], outline=fg, width=1)
    glyph(cv, ch, cx - 16 * scale, cy - 16 * scale, scale, fg)


def stamp_anim(cv: Cv, cx, cy, ch, age, final, bg=CRIMSON, fg=STEEL):
    """Slam-in: big, bigger-by-one, final, with impact ticks for the first frames."""
    if age < 0:
        return
    s = final + 1 if age < 60 else final
    seal(cv, cx, cy, ch, s, bg, fg)
    if age < 220:
        r = 16 * s + 8 + int(age / 6)
        for i in range(8):
            a = i * math.pi / 4 + 0.3
            cv.line((cx + math.cos(a) * r, cy + math.sin(a) * r), (cx + math.cos(a) * (r + 8), cy + math.sin(a) * (r + 8)), fg)


# ---------------------------------------------------------------------------------------------------------------
# Duel scene (real stage + fighter sprites), duotone treatment
MOVES = ["idle", "step", "strike", "guard", "feint", "parry", "react", "hit", "offbalance", "victory", "defeat"]
FEET_Y = 232


@lru_cache(maxsize=None)
def sheet(name: str) -> Image.Image:
    return Image.open(ROOT / f"assets/fighters/{name}.png").convert("RGBA")


def sprite(name: str, move: str, frame: int, flip: bool) -> Image.Image:
    row = MOVES.index(move) * 3 + 1
    im = sheet(name).crop((frame * 96, row * 96, frame * 96 + 96, row * 96 + 96))
    return im.transpose(Image.FLIP_LEFT_RIGHT) if flip else im


ENEMIES = {  # key: (sheet name)
    "leather-katana": "fighter-kenji-katana-leather",
    "lamellar-katana": "fighter-player-katana-lamellar",
    "leather-naginata": "fighter-hanzo-naginata-leather",
    "none-tanto": "fighter-akane-tanto-none",
}


@lru_cache(maxsize=None)
def duel_scene(enemy: str, pmove: str, pf: int, emove: str, ef: int, pdx=0, edx=0) -> Image.Image:
    base = Image.open(ROOT / "assets/stage/sakura.png").convert("RGBA")
    p = sprite("fighter-player-katana-leather", pmove, pf, False)
    e = sprite(ENEMIES[enemy], emove, ef, True)
    base.alpha_composite(p, (195 - 40 + pdx, FEET_Y - 90))
    base.alpha_composite(e, (285 - 55 + edx, FEET_Y - 90))
    return base.convert("RGB")


RAMP = [INK, CRIM_DD, CRIMSON, STEEL_D, STEEL]
BAYER = [[0.0, 0.5], [0.75, 0.25]]


@lru_cache(maxsize=None)
def duotone(img_bytes: bytes, gain: float = 1.0) -> Image.Image:
    src = Image.frombytes("RGB", (W, H), img_bytes)
    g = src.convert("L")
    out = Image.new("RGB", (W, H))
    po, pg = out.load(), g.load()
    n = len(RAMP) - 1
    for y in range(H):
        for x in range(W):
            v = pg[x, y] / 255 * gain
            i = int(min(n, max(0, v * n + BAYER[y & 1][x & 1] - 0.25 + 0.0)))
            po[x, y] = RAMP[min(n, i)]
    return out


def duo(scene: Image.Image, gain=1.0) -> Image.Image:
    return duotone(scene.tobytes(), gain)


# ---------------------------------------------------------------------------------------------------------------
# Shared effects and HUD
def speed_lines(cv: Cv, seed: int, amount=1.0, inner=95, col=STEEL, col2=CRIMSON):
    rnd = Random(seed)
    cx, cy = W / 2, H / 2
    for i in range(int(70 * amount)):
        a = rnd.uniform(0, 2 * math.pi)
        r0 = inner + rnd.uniform(0, 150)
        r1 = r0 + rnd.uniform(25, 90)
        u = (math.cos(a) * 1.55, math.sin(a))
        cv.line((cx + u[0] * r0, cy + u[1] * r0), (cx + u[0] * r1, cy + u[1] * r1), rnd.choice([col, col2, col2]))


def sparks(cv: Cv, c, n, r0, r1, seed, cols=(SPARK, STEEL, WHITE), prog=1.0):
    rnd = Random(seed)
    k = ease_out(prog)
    for _ in range(n):
        a = rnd.uniform(0, 2 * math.pi)
        s0 = r0 + rnd.uniform(0, 0.3) * (r1 - r0) * k
        s1 = s0 + rnd.uniform(0.3, 1) * (r1 - r0) * k
        cv.line((c[0] + math.cos(a) * s0, c[1] + math.sin(a) * s0), (c[0] + math.cos(a) * s1, c[1] + math.sin(a) * s1), rnd.choice(cols))


def star(cv: Cv, c, r, col=WHITE):
    pts = []
    for i in range(16):
        a = i * math.pi / 8
        rr = r if i % 2 == 0 else r * 0.35
        pts.append((c[0] + math.cos(a) * rr, c[1] + math.sin(a) * rr))
    cv.poly(pts, col)


def incense(cv: Cv, frac: float, tms: float, barh: int):
    """The senko timer inside the top bar: a stick burning from right to left, ash trailing, smoke curling up."""
    yo = barh - BAR
    y = yo + 17
    x0, xe = 46, 428
    tip = x0 + (xe - x0) * clamp01(frac)
    cv.rect(x0 - 16, y - 4, x0 - 8, y + 5, CRIM_D)       # holder
    cv.rect(x0 - 16, y - 4, x0 - 8, y - 3, CRIMSON)
    cv.rect(x0 - 8, y - 1, tip, y + 1, ARM_D)             # stick
    cv.rect(x0 - 8, y - 1, tip, y - 1, ARMOUR)
    rnd = Random(4)
    ax = tip
    while ax < xe:                                         # ash line
        cv.px(ax, y + rnd.choice([0, 0, 1]), MIST if int(ax) % 3 else STEEL_D)
        ax += 2
    if frac > 0:
        cv.rect(tip - 1, y - 2, tip + 2, y + 2, CRIMSON)  # ember
        cv.rect(tip, y - 1, tip + 1, y + 1, SPARK if int(tms / 90) % 2 else WOUND)
        for i in range(7):                                 # smoke
            sx = tip + 1 + math.sin(tms / 260 + i * 0.9) * (1 + i * 0.5)
            sy = y - 4 - i * 2
            if sy > yo + 1:
                cv.px(sx, sy, MIST if i < 4 else STEEL_D)
    label = f"{max(0.0, PLAY * frac / 1000):.1f}"
    text(cv, label, 450, yo + 9, STEEL, shadow=INK)


def bars(cv: Cv, barh: int, caption: str | None = None, cap_col=STEEL):
    if barh <= 0:
        return
    cv.rect(0, 0, W, barh - 1, INK)
    cv.rect(0, H - barh, W, H, INK)
    cv.rect(0, barh - 1, W, barh - 1, CRIM_D)
    cv.rect(0, H - barh, W, H - barh, CRIM_D)
    if caption and barh >= BAR - 2:
        text(cv, caption, W // 2, H - barh + (barh - 18) // 2 + 1, cap_col, scale=2, center=True, shadow=CRIM_D)


def finger(cv: Cv, x, y, down=True, age=0):
    """Touch indicator: a ring with a pressed dot, and a ripple when freshly pressed."""
    if not down:
        return
    cv.ring(x, y, 11, STEEL, 2)
    cv.disc(x, y, 4, SPARK)
    cv.px(x, y, WHITE)
    if 0 <= age < 200:
        cv.ring(x, y, 11 + age // 12, MIST, 1)


def shake(img: Image.Image, dx: int, dy: int) -> Image.Image:
    out = Image.new("RGB", img.size, INK)
    out.paste(img, (dx, dy))
    return out


# ---------------------------------------------------------------------------------------------------------------
# Swords
def sword(cv: Cv, tip, ang, blade_len, handle_len, bw=5, tsuba=6, bow=0.0, wrap=CRIMSON, alpha=None):
    """A sword pointing from its grip towards `tip` along `ang` degrees (screen coords, 0 is right, -90 is up)."""
    a = math.radians(ang)
    u = (math.cos(a), math.sin(a))
    n = (-u[1], u[0])

    def P(s, o):
        bo = bow * 4 * (s / blade_len) * (1 - s / blade_len) if 0 <= s <= blade_len else 0
        return (tip[0] - u[0] * s + n[0] * (o + bo), tip[1] - u[1] * s + n[1] * (o + bo))

    steps = 16
    top = [P(blade_len * i / steps, -bw / 2) for i in range(1, steps + 1)]
    bot = [P(blade_len * i / steps, bw / 2) for i in range(steps, 0, -1)]
    cv.poly([P(0, 0), P(7, -bw / 2 * 0.8)] + top + bot + [P(7, bw / 2 * 0.6)], STEEL)
    cv.line(P(8, -bw / 2 + 1), P(blade_len, -bw / 2 + 1), STEEL_D)          # mune shade
    cv.line(P(10, bw / 2 - 1), P(blade_len, bw / 2 - 1), WHITE)             # hamon edge
    # tsuba
    t = P(blade_len + 1, 0)
    cv.disc(t[0], t[1], tsuba, SPARK)
    cv.disc(t[0], t[1], tsuba - 2, INK)
    # handle
    g0, g1 = P(blade_len + tsuba, 0), P(blade_len + handle_len, 0)
    hw = max(3, bw - 1)
    cv.poly([P(blade_len + tsuba, -hw / 2), P(blade_len + handle_len, -hw / 2), P(blade_len + handle_len, hw / 2), P(blade_len + tsuba, hw / 2)], INK)
    s = blade_len + tsuba + 2
    while s < blade_len + handle_len - 1:
        cv.line(P(s, -hw / 2), P(s + 2, hw / 2), wrap)
        s += 4
    cv.disc(g1[0], g1[1], 2, wrap)
    return t


def katana(cv, tip, ang, **kw):
    return sword(cv, tip, ang, 150, 46, **kw)


def enemy_weapon(cv: Cv, kind: str, x: int, y0: int, dx=0):
    """The enemy's weapon held upright on the right of the frame."""
    x += dx
    if kind == "naginata":
        sword(cv, (x, y0 + 2), -90, 78, 160, bw=10, tsuba=4, bow=-5, wrap=ARM_D)
    elif kind == "tanto":
        sword(cv, (x, y0 + 58), -90, 50, 52, bw=6, tsuba=5, bow=0)
    else:
        sword(cv, (x, y0 + 14), -90, 92, 56, bw=6, tsuba=6, bow=-2)


# ---------------------------------------------------------------------------------------------------------------
# Armour (enemy), drawn as an RGBA layer at full frame size
ARM = (216, 40, 436, 232)


def armour_mask() -> Image.Image:
    x0, y0, x1, y1 = ARM
    m = Image.new("L", (W, H), 0)
    ImageDraw.Draw(m).polygon([(x0 + 24, y0), (x1 - 24, y0), (x1, y0 + 22), (x1, y1 - 14), (x1 - 16, y1), (x0 + 16, y1), (x0, y1 - 14), (x0, y0 + 22)], fill=255)
    return m


@lru_cache(maxsize=None)
def armour_layer(kind: str) -> Image.Image:
    x0, y0, x1, y1 = ARM
    cv = Cv(Image.new("RGB", (W, H), INK))
    if kind == "lamellar":
        row = 0
        y = y0 - 2
        while y < y1 + 12:
            off = 8 if row % 2 else 0
            x = x0 - 16 + off
            while x < x1 + 16:
                cv.rect(x, y, x + 13, y + 9, ARMOUR)
                cv.rect(x, y, x + 13, y, ARM_L)
                cv.rect(x + 12, y, x + 13, y + 9, ARM_D)
                cv.rect(x, y + 9, x + 13, y + 9, ARM_D)
                cv.rect(x + 5, y + 1, x + 6, y + 8, CRIMSON)     # vertical lacing
                cv.px(x + 2, y + 3, ARM_D)
                x += 16
            cv.rect(x0 - 20, y + 10, x1 + 20, y + 11, CRIM_D)   # horizontal lacing
            cv.rect(x0 - 20, y + 10, x1 + 20, y + 10, CRIMSON)
            y += 12
            row += 1
        for i in range(0, 220, 2):                               # shoulder cord
            cv.px(x0 + i, y0 + 3 + (i // 2) % 2, SPARK)
    else:  # leather cuirass
        cv.rect(x0, y0, x1, y1, LEATHER)
        mid = (x0 + x1) // 2
        by = y0
        i = 0
        while by < y1:                                           # horizontal bands
            bh = 30 if i % 2 == 0 else 22
            cv.rect(x0, by, x1, by + bh - 1, LEATHER if i % 2 == 0 else LEATHER_L)
            cv.rect(x0, by, x1, by, ARM_L if i % 2 else LEATHER_L)
            cv.rect(x0, by + bh - 1, x1, by + bh - 1, INK)
            x = x0 + 4
            while x < x1:                                        # stitching
                cv.rect(x, by + 3, x + 1, by + 3, CRIMSON)
                cv.rect(x, by + bh - 4, x + 1, by + bh - 4, CRIMSON)
                x += 5
            by += bh
            i += 1
        cv.rect(mid - 1, y0, mid, y1, INK)                       # centre seam with cross lacing
        for yy in range(y0 + 6, y1 - 4, 10):
            cv.line((mid - 8, yy), (mid + 8, yy + 8), CRIMSON)
            cv.line((mid + 8, yy), (mid - 8, yy + 8), CRIMSON)
        for yy in range(y0 + 14, y1, 26):                        # rivets
            for xx in (x0 + 14, x1 - 14, x0 + 44, x1 - 44):
                cv.disc(xx, yy, 1, SPARK)
        cv.rect(mid - 14, y0 + 2, mid + 14, y0 + 5, CRIM_D)      # collar
    layer = cv.img.convert("RGBA")
    m = armour_mask()
    layer.putalpha(m)
    # dark outline
    ol = Image.new("RGBA", (W, H), INK + (0,))
    edge = m.filter(__import__("PIL.ImageFilter", fromlist=["MaxFilter"]).MaxFilter(3))
    ol.putalpha(edge)
    ol.alpha_composite(layer)
    return ol


def gap_geom(tp: float) -> tuple[float, float]:
    """Gap centre y and height (8..14 px) at play time tp."""
    gy = 136 + 34 * math.sin(2 * math.pi * tp / 1900 + 0.8)
    gh = 11 + 3 * math.sin(2 * math.pi * tp / 1300 + 2.0)
    return gy, gh


def draw_gap(cv: Cv, dx: int, gy: float, gh: float, hot=None):
    x0, x1 = ARM[0] + dx - 1, ARM[2] + dx + 1
    top, bot = round(gy - gh / 2), round(gy + gh / 2)
    cv.rect(x0, top, x1, bot, INK)
    for x in range(x0, x1, 4):
        cv.px(x, round(gy), CRIM_D)
    cv.rect(x0, top - 1, x1, top - 1, MIST)
    cv.rect(x0, bot + 1, x1, bot + 1, MIST)
    cv.rect(x0, top - 2, x1, top - 2, INK)
    cv.rect(x0, bot + 2, x1, bot + 2, INK)
    if hot is not None:  # bounce: the struck edge lights up near the contact
        hx0, edge = hot
        yy = top - 1 if edge < 0 else bot + 1
        cv.rect(hx0 - 14, yy, hx0 + 14, yy, WOUND)


# ---------------------------------------------------------------------------------------------------------------
# ATTACK: "Needle the gap"
class AtkRun:
    """A scripted run of swipes. attempts: (start ms, 'pass'|'fail', side). Plays at 10 ms resolution."""
    DUR = 480
    REST = (170.0, 136.0)

    def __init__(self, attempts):
        self.pos: dict[int, tuple[float, float, bool, int]] = {}  # t -> x, y, down, press age
        self.bounces: list[tuple[int, float, float, int]] = []    # t, x, y, edge sign
        self.pass_t: int | None = None
        t = 0
        for start, kind, side in attempts:
            for ms in range(0, self.DUR + 1, 10):
                p = ms / self.DUR
                ta = start + ms
                x = lerp(150, 470, ease_io(p))
                gy, gh = gap_geom(ta)
                off = 2 * math.sin(p * 18) if kind == "pass" else side * 13 * ease_io(clamp01(p / 0.35))
                y = gy + off
                if ARM[0] <= x <= ARM[2] and abs(off) > gh / 2 - 1.5:
                    self.pos[ta // 10] = (x, y, True, ms)
                    self.bounces.append((ta, ARM[0] - 2, y, 1 if off > 0 else -1))
                    for r in range(0, 260, 10):  # recoil back to rest
                        k = ease_out(r / 240)
                        self.pos[(ta + r) // 10 + 1] = (lerp(ARM[0] - 2, self.REST[0], k), lerp(y, self.REST[1], k), False, 0)
                    break
                self.pos[ta // 10] = (x, y, True, ms)
                if x >= ARM[2] + 4 and kind == "pass":
                    self.pass_t = ta
                    break
            if self.pass_t is not None:
                break

    def state(self, tp: float):
        key = int(tp // 10)
        if key in self.pos:
            return self.pos[key]
        return (self.REST[0], self.REST[1], False, 0)

    def trail(self, tp: float):
        pts = []
        for k in range(0, 9):
            s = self.pos.get(int(tp // 10) - k)
            if s and s[2]:
                pts.append((s[0], s[1]))
        return pts


ATK_PASS = AtkRun([(780, "fail", 1), (1500, "pass", 0)])
ATK_FAIL = AtkRun([(780, "fail", -1), (1750, "fail", 1), (2450, "fail", -1)])


def backdrop(scene: Image.Image, amt=1.0) -> Image.Image:
    return duo(scene, 0.62)


class Setup:
    def __init__(self, armour: str, weapon: str, scene_key: str):
        self.armour, self.weapon, self.scene_key = armour, weapon, scene_key


def attack_scene(setup: Setup, phase="trigger"):
    if phase == "trigger":
        return duel_scene(setup.scene_key, "strike", 4, "guard", 1)
    return duel_scene(setup.scene_key, "strike", 4, "guard", 1)


def clash_point():
    return (240, 186)


def header_hud(cv: Cv, barh: int, mode: str, frac: float, tms: float, caption: str):
    bars(cv, barh, caption)
    if barh >= BAR - 2:
        incense(cv, frac, tms, barh)
        seal(cv, 30, 62, mode, 1)


def render_attack(setup: Setup, run: AtkRun, outcome: str, t: float) -> Image.Image:
    scene = attack_scene(setup)
    dark = backdrop(scene)
    cl = clash_point()
    cv = Cv(scene.copy())
    # ---- lead-in and hit-stop
    if t < T_TR:
        k = clamp01((t - 40) / 60)
        sparks(cv, cl, 14, 4, 26, 3, prog=k if t < T_HS else 1)
        star(cv, cl, 10 if t < T_HS else 16)
        if t >= T_HS:
            cv.tint(WHITE, 0.18)
        return cv.img
    # ---- trigger transition: desaturate, bars, speed lines, stamp
    if t < T_IN:
        k = ease_out((t - T_TR) / TRIG)
        sparks(cv, cl, 14, 4, 26, 3)
        star(cv, cl, 16)
        cv = Cv(Image.blend(cv.img, duo(cv.img), k))
        if k > 0.15:
            speed_lines(cv, int(t // 40), k)
        stamp_anim(cv, 392, 78, "隙", t - T_TR - 30, 2)
        bars(cv, round(BAR * k), "Blocked! Find the gap" if k > 0.8 else None)
        return cv.img
    tp = t - T_PL
    # ---- play layer: dark backdrop with faint speed lines, then armour, weapon, blade
    cv = Cv(dark.copy())
    speed_lines(cv, 7 + int(max(tp, 0) // 120), 0.5, inner=130, col=CRIM_DD, col2=CRIM_DD)
    layer = armour_layer(setup.armour)
    intro_k = clamp01((t - T_IN) / INTRO) if tp < 0 else 1.0
    e = ease_out(intro_k)
    adx = round((1 - e) * 300)
    pdx = round(-(1 - e) * 260)
    wx = 456
    # ghosts while sliding in (afterimages trailing behind the eased motion)
    if intro_k < 1:
        for g, a in ((0.16, 0.30), (0.32, 0.14)):
            ge = ease_out(max(0.0, intro_k - g))
            gl = layer.copy()
            gl.putalpha(gl.split()[3].point(lambda v, a=a: int(v * a)))
            cv.img.paste(gl, (round((1 - ge) * 300), 0), gl)
    cv.img.paste(layer, (adx, 0), layer)
    cv.d = ImageDraw.Draw(cv.img)
    enemy_weapon(cv, setup.weapon, wx, 44, adx)

    state = run.state(max(tp, 0))
    sx, sy, down, age = state
    gy, gh = gap_geom(max(tp, 0))
    # outcome timing
    end_t = run.pass_t if outcome == "pass" else PLAY
    shk = (0, 0)
    # ---- intro: katana at rest
    if tp < 0:
        katana(cv, (run.REST[0] + pdx, run.REST[1]), 0)
        draw_gap(cv, adx, 136 + 0, 12)
        header_hud(cv, BAR, "隙", 1.0, 0, "Cut through the gap")
        return cv.img
    # ---- play (before the outcome)
    flash_after = tp - end_t
    in_play = flash_after < 0
    hot = None
    last_b = None
    for bt, bx, by, edge in run.bounces:
        if 0 <= tp - bt < 700:
            last_b = (tp - bt, bx, by, edge)
    if last_b and last_b[0] < 260 and in_play:
        hot = (round(last_b[1] + 30), last_b[3])
        amp = 3 if last_b[0] < 120 else 1
        shk = (amp if int(last_b[0] // 30) % 2 else -amp, 0)
    if in_play:
        draw_gap(cv, 0, gy, gh, hot)
        trail = run.trail(tp)
        for i in range(len(trail) - 1):
            cv.line(trail[i], trail[i + 1], [STEEL, MIST, SPARK, CRIMSON][min(3, i // 2)], max(1, 3 - i // 3))
        katana(cv, (sx, sy), 0)
        if down:
            finger(cv, sx + 4, sy + 14, True, age)
        if last_b and last_b[0] < 260:
            sparks(cv, (last_b[1], last_b[2]), 16, 3, 30, 11 + int(last_b[0] // 20), prog=clamp01(last_b[0] / 120 + 0.2))
            if last_b[0] < 100:
                star(cv, (last_b[1], last_b[2]), 11, WHITE)
        frac = 1 - tp / PLAY
        header_hud(cv, BAR, "隙", frac, tp, "Cut through the gap" if not hot else "Blade bounced! Again")
        return shake(cv.img, *shk) if shk != (0, 0) else cv.img
    # ---- outcome
    ot = flash_after
    if outcome == "pass":
        # flash 0-80, slash line 40-200, split in slow motion from 200, stamp from 160
        split = ease_out((ot - 120) / 400) if ot > 120 else 0
        off = round(split * 13)
        base = dark.copy()
        cv = Cv(base)
        speed_lines(cv, 40, 0.5, inner=130, col=CRIM_DD, col2=CRIM_DD)
        cut = round(gy)
        top = layer.crop((0, 0, W, cut))
        bot = layer.crop((0, cut, W, H))
        cv.rect(ARM[0], cut - off - 1, ARM[2], cut + off + 1, INK)
        if off:
            for x in range(ARM[0], ARM[2], 3):
                cv.px(x, cut, WOUND if x % 6 else CRIMSON)
        cv.img.paste(top, (round(split * 8), -off), top)
        cv.img.paste(bot, (-round(split * 8), off), bot)
        cv.d = ImageDraw.Draw(cv.img)
        enemy_weapon(cv, setup.weapon, wx, 44)
        katana(cv, (min(W + 110, ARM[2] + 40 + ot * 0.1), gy), 0)
        if ot > 40:
            k = ease_out((ot - 40) / 120)
            half = W / 2
            cv.poly([(0, gy), (half, gy - 4 * k - 1), (W, gy), (half, gy + 4 * k + 1)], WHITE)
            cv.poly([(0, gy), (half, gy - 2 * k), (W, gy), (half, gy + 2 * k)], STEEL if ot > 200 else WHITE)
        if ot < 80:
            cv.tint(WHITE, 0.75 - ot / 120)
        frac = max(0.0, 1 - end_t / PLAY)
        header_hud(cv, BAR, "隙", frac, tp, "Cut lands!" if ot > 200 else "")
        stamp_anim(cv, 84, 124, "斬", ot - 160, 2)
        return cv.img
    # fail: the stick burns out, last clang
    cv = Cv(dark.copy())
    speed_lines(cv, 41, 0.5, inner=130, col=CRIM_DD, col2=CRIM_DD)
    cv.img.paste(layer, (0, 0), layer)
    cv.d = ImageDraw.Draw(cv.img)
    enemy_weapon(cv, setup.weapon, wx, 44)
    draw_gap(cv, 0, gy, gh, (ARM[0] + 30, 1))
    bx_, by_ = run.bounces[-1][1], run.bounces[-1][2]
    rec = ease_out(ot / 240)
    katana(cv, (lerp(bx_, 140, rec), lerp(by_, 150, rec) + ot * 0.02), -4 * rec)
    sparks(cv, (bx_, by_), 22, 3, 40, 29, prog=clamp01(ot / 140 + 0.1))
    if ot < 90:
        star(cv, (bx_, by_), 13)
    if ot < 140:
        cv.tint(WHITE, 0.2)
    header_hud(cv, BAR, "隙", 0.0, tp, "The gap closed" if ot > 120 else "")
    stamp_anim(cv, 84, 124, "止", ot - 100, 2)
    sh = 3 if int(ot // 30) % 2 and ot < 180 else (-3 if ot < 180 else 0)
    return shake(cv.img, sh, 0) if sh else cv.img


def render_return(kind: str, t: float, setup: Setup) -> Image.Image:
    """Back to the live duel after the moment (colour restored)."""
    e = setup.scene_key
    if kind == "atk-pass":
        scene = duel_scene(e, "strike", 5, "hit", 2)
        cv = Cv(scene.copy())
        star(cv, (258, 170), 12, WOUND)
        sparks(cv, (258, 170), 12, 4, 30, 5, cols=(WOUND, STEEL), prog=clamp01(t / 150))
        text(cv, "-2", 262, 130 - int(t / 40), WOUND, font="brush", shadow=INK)
        return cv.img
    if kind == "atk-fail":
        scene = duel_scene(e, "react", 2, "guard", 1, pdx=-14)
        return scene
    if kind == "grd-pass":
        scene = duel_scene(e, "parry", 3, "offbalance", 1)
        cv = Cv(scene.copy())
        sparks(cv, (240, 180), 14, 4, 30, 8, prog=clamp01(t / 150))
        balance_bar(cv, 330, 118, 0.15, flash=int(t / 90) % 2 == 0)
        return cv.img
    scene = duel_scene(e, "defeat", 3, "strike", 5)
    cv = Cv(scene.copy())
    cv.tint(CRIMSON, 0.18 if t < 200 else 0.0)
    return cv.img


def balance_bar(cv: Cv, x, y, frac, flash=False):
    cv.rect(x - 1, y - 1, x + 41, y + 5, INK)
    cv.rect(x, y, x + 40, y + 4, CRIM_DD)
    cv.rect(x, y, x + round(40 * frac), y + 4, WHITE if flash else BALANCE)
    text(cv, "Balance", x + 20, y - 12, WHITE if flash else BALANCE, center=True, shadow=INK)


# ---------------------------------------------------------------------------------------------------------------
# GUARD B: "Catch the blade"
T_HIT = 2800
RING_R0, RING_R1 = 70, 9
REST_F = (92.0, 206.0)


def ring_center(tp: float):
    return (232 + 7 * math.sin(tp / 480 + 0.4), 150 + 5 * math.sin(tp / 330 + 1.3))


def bez(p0, p1, p2, t):
    return ((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * p1[0] + t * t * p2[0], (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * p1[1] + t * t * p2[1])


def blade_p(tp: float) -> float:
    return clamp01(tp / T_HIT) ** 1.8


def enemy_arc(tp: float):
    c = ring_center(tp)
    return (452.0, 42.0), (360.0, 56.0), c


def finger_pos(run: str, tp: float):
    c = ring_center(tp)
    if run == "pass":
        k = ease_out((tp - 350) / 1200)
        tgt = (c[0] + 2 * math.sin(tp / 90), c[1] + 2 * math.cos(tp / 110))
        return (lerp(REST_F[0], tgt[0], k), lerp(REST_F[1], tgt[1], k)), tp >= 350 and tp <= T_HIT + 40
    k = ease_out((tp - 500) / 1300)
    tgt = (c[0] - 52, c[1] + 40)
    return (lerp(REST_F[0], tgt[0], k), lerp(REST_F[1], tgt[1], k)), 500 <= tp <= 2250


def render_guard_b(weapon: str, run: str, t: float) -> Image.Image:
    setup = Setup("", weapon, "")
    e_key = {"katana": "leather-katana", "naginata": "leather-naginata", "tanto": "none-tanto"}[weapon]
    scene = duel_scene(e_key, "guard", 1, "strike", 3)
    cl = (236, 176)
    cv = Cv(scene.copy())
    if t < T_TR:
        sparks(cv, cl, 10, 3, 18, 3, prog=clamp01((t - 40) / 60))
        if t >= T_HS:
            cv.tint(WHITE, 0.18)
        hp_pips(cv, 160, 112, 1)
        return cv.img
    if t < T_IN:
        k = ease_out((t - T_TR) / TRIG)
        hp_pips(cv, 160, 112, 1)
        cv = Cv(Image.blend(cv.img, duo(cv.img), k))
        if k > 0.15:
            speed_lines(cv, int(t // 40) + 90, k)
        stamp_anim(cv, 392, 78, "受", t - T_TR - 30, 2)
        bars(cv, round(BAR * k), "Lethal blow! Meet the blade" if k > 0.8 else None)
        return cv.img
    tp = t - T_PL
    dark = backdrop(scene)
    cv = Cv(dark.copy())
    speed_lines(cv, 7 + int(max(tp, 0) // 120), 0.5, inner=130, col=CRIM_DD, col2=CRIM_DD)
    intro_k = clamp01((t - T_IN) / INTRO) if tp < 0 else 1.0
    e = ease_out(intro_k)
    edx, pdx = round((1 - e) * 280), round(-(1 - e) * 240)
    tpp = max(tp, 0)
    p0, p1, p2 = enemy_arc(tpp)
    arc = [bez(p0, p1, p2, i / 40) for i in range(41)]
    dotted(cv, [(x + edx, y) for x, y in arc], STEEL_D, 2, 4)
    c = ring_center(tpp)
    outcome_t = tp - T_HIT
    fpos, fdown = finger_pos(run, tpp)
    inside = math.dist(fpos, c) < max(RING_R1, lerp(RING_R0, RING_R1, tpp / T_HIT)) + 4
    # ring
    if tp < T_HIT:
        r = lerp(RING_R0, RING_R1, clamp01(tpp / T_HIT))
        glow = abs(T_HIT - tpp) < 160
        col = WHITE if glow else (SPARK if inside else STEEL)
        cx, cy = c[0] + edx, c[1]
        cv.ring(cx, cy, r, col, 2 if r > 14 else 3)
        cv.ring(cx, cy, RING_R1, STEEL_D, 1)
        for a in range(0, 360, 90):
            cv.line((cx + math.cos(math.radians(a)) * (RING_R1 - 4), cy + math.sin(math.radians(a)) * (RING_R1 - 4)), (cx + math.cos(math.radians(a)) * (RING_R1 + 5), cy + math.sin(math.radians(a)) * (RING_R1 + 5)), col)
    # enemy blade along the arc
    p = blade_p(tpp)
    pt = bez(p0, p1, p2, p)
    nxt = bez(p0, p1, p2, min(1.0, p + 0.02))
    prv = bez(p0, p1, p2, max(0.0, p - 0.02))
    ang = math.degrees(math.atan2(nxt[1] - prv[1], nxt[0] - prv[0])) if nxt != prv else 180
    blen, hlen, bw, bow, tsz, wr = {"katana": (120, 46, 6, -3, 6, CRIMSON), "naginata": (88, 120, 10, -6, 4, ARM_D), "tanto": (60, 40, 7, 0, 5, CRIMSON)}[weapon]
    # player katana: tsuba at the finger, blade up-right
    pang = -32
    fx, fy = fpos
    if tp < 0:
        fx, fy = REST_F[0] + pdx, REST_F[1]
    pu = (math.cos(math.radians(pang)), math.sin(math.radians(pang)))
    pl = 110
    ptip = (fx + pu[0] * pl, fy + pu[1] * pl)
    shk = (0, 0)
    if outcome_t < 0:
        ex_tip = (pt[0] + edx, pt[1])
        sword(cv, ex_tip, ang, blen, hlen, bw=bw, tsuba=tsz, bow=bow, wrap=wr)
        sword(cv, ptip, pang, pl, 40, bw=5, tsuba=6)
        if fdown and tp >= 0:
            finger(cv, fx, fy, True, tpp - (350 if run == "pass" else 500))
        else:
            pass
        frac = 1 - tpp / PLAY
        header_hud(cv, BAR, "受", frac, tpp, "Meet the blade")
        return cv.img
    # ---- outcome
    ot = outcome_t
    if run == "pass":
        recoil = ease_out(ot / 260) * 46
        d = (math.cos(math.radians(ang)), math.sin(math.radians(ang)))
        ex_tip = (pt[0] - d[0] * -recoil, pt[1] - d[1] * -recoil)  # kicked back, away from the target
        sword(cv, ex_tip, ang - ease_out(ot / 300) * 18, blen, hlen, bw=bw, tsuba=tsz, bow=bow, wrap=wr)
        sword(cv, ptip, pang, pl, 40, bw=5, tsuba=6)
        if ot < 60:
            cv.tint(WHITE, 0.8)
        sparks(cv, c, 34, 4, 70, 21, prog=clamp01(ot / 160 + 0.1))
        if ot < 120:
            star(cv, c, 22 - ot // 8)
        cv.ring(c[0], c[1], 8 + ease_out(ot / 360) * 90, STEEL if ot < 200 else MIST, 3 if ot < 200 else 2)
        if 120 < ot < 400:
            cv.ring(c[0], c[1], 8 + ease_out((ot - 120) / 360) * 70, SPARK, 1)
        header_hud(cv, BAR, "受", 0.07, tpp, "Parried! Enemy staggers" if ot > 160 else "")
        stamp_anim(cv, 84, 124, "止", ot - 120, 2)
        return cv.img
    # fail: the ghost blade completes the cut through the player
    k = ease_out(ot / 200)
    d = (math.cos(math.radians(ang)), math.sin(math.radians(ang)))
    ex_tip = (pt[0] + d[0] * 150 * k, pt[1] + d[1] * 150 * k)
    # slash trail
    cv.line(pt, ex_tip, WOUND, 4)
    cv.line(pt, ex_tip, WHITE, 1)
    sword(cv, ex_tip, ang, blen, hlen, bw=bw, tsuba=tsz, bow=bow, wrap=wr)
    fall = ease_out(ot / 350)
    sword(cv, (ptip[0] - 12 * fall, ptip[1] + 44 * fall), pang + 55 * fall, pl, 40, bw=5, tsuba=6)
    if ot < 90:
        cv.tint(WOUND, 0.5 - ot / 200)
    header_hud(cv, BAR, "受", max(0.0, 1 - T_HIT / PLAY), tpp, "Too late..." if ot > 160 else "")
    stamp_anim(cv, 84, 124, "斬", ot - 100, 2, bg=WOUND, fg=INK)
    sh = 4 if int(ot // 30) % 2 and ot < 210 else (-4 if ot < 210 else 0)
    return shake(cv.img, sh, 0) if sh else cv.img


def hp_pips(cv: Cv, x, y, n, total=5):
    cv.rect(x - 1, y - 1, x + total * 6, y + 5, INK)
    for i in range(total):
        cv.rect(x + i * 6, y, x + i * 6 + 4, y + 4, WOUND if i < n else CRIM_DD)
    text(cv, "Health", x + total * 3, y - 12, WOUND, center=True, shadow=INK)


# ---------------------------------------------------------------------------------------------------------------
# GUARD A: "Mirror"
GA_Y = 176
T_CONTACT = 2800


def win_x(tp: float) -> float:
    return 290 + 82 * math.sin(2 * math.pi * tp / 2300 + 0.6)


def render_guard_a(run: str, t: float) -> Image.Image:
    scene = duel_scene("leather-katana", "guard", 1, "strike", 3)
    tp = max(0.0, t - T_PL)
    cv = Cv(duo(scene, 0.62).copy())
    speed_lines(cv, 7 + int(tp // 120), 0.5, inner=130, col=CRIM_DD, col2=CRIM_DD)
    wx = win_x(tp)
    if run == "pass":
        fx = wx + 6 * math.sin(tp / 130)
        fx = lerp(120, fx, ease_out((tp - 200) / 900)) if tp < 1100 else fx
        inside_hold = clamp01(tp / T_CONTACT)
    else:
        err = 0 if tp < 1000 else (tp - 1000) / 1800 * 70
        fx = wx - err + 4 * math.sin(tp / 130)
        fx = lerp(120, fx, ease_out((tp - 200) / 900)) if tp < 1100 else fx
    inside = abs(fx - wx) < 11
    outcome_t = tp - T_CONTACT
    # ghost line and window
    dotted(cv, [(wx, 36), (wx, GA_Y - 8)], STEEL_D, 2, 4)
    col = SPARK if inside else STEEL
    for s in (-1, 1):
        cv.rect(wx + s * 12 - 1, GA_Y - 34, wx + s * 12 + 1, GA_Y + 34, col)
        cv.rect(wx + s * 12 - (0 if s < 0 else 5), GA_Y - 34, wx + s * 12 + (5 if s < 0 else 0), GA_Y - 33, col)
        cv.rect(wx + s * 12 - (0 if s < 0 else 5), GA_Y + 33, wx + s * 12 + (5 if s < 0 else 0), GA_Y + 34, col)
    # enemy blade descends
    p = ease_io(clamp01(tp / T_CONTACT)) * 0.35 + clamp01(tp / T_CONTACT) ** 2.2 * 0.65
    ty = lerp(-90, GA_Y - 4, p)
    if outcome_t < 0:
        sword(cv, (wx, ty), 90, 120, 46, bw=6, tsuba=6, bow=-2)
        sword(cv, (fx + 75, GA_Y), 0, 150, 46, bw=5, tsuba=6)
        finger(cv, fx, GA_Y + 14, True, tp - 200)
        # hold gauge
        hold = clamp01(tp / T_CONTACT) if run == "pass" else clamp01(min(tp, 1000) / T_CONTACT)
        cv.rect(190, H - BAR - 20, 290, H - BAR - 14, INK)
        cv.rect(191, H - BAR - 19, 191 + round(98 * hold), H - BAR - 15, SPARK if inside else CRIMSON)
        text(cv, "Hold", 240, H - BAR - 34, STEEL, center=True, shadow=INK)
        header_hud(cv, BAR, "受", 1 - tp / PLAY, tp, "Hold inside the window")
        return cv.img
    ot = outcome_t
    if run == "pass":
        sword(cv, (wx, GA_Y - 4 - ease_out(ot / 260) * 40), 90 - ease_out(ot / 300) * 14, 120, 46, bw=6, tsuba=6, bow=-2)
        sword(cv, (fx + 75, GA_Y), 0, 150, 46, bw=5, tsuba=6)
        if ot < 60:
            cv.tint(WHITE, 0.7)
        sparks(cv, (wx, GA_Y), 30, 4, 60, 33, prog=clamp01(ot / 160 + 0.1))
        if ot < 120:
            star(cv, (wx, GA_Y), 20 - ot // 8)
        cv.ring(wx, GA_Y, 8 + ease_out(ot / 360) * 90, STEEL, 3 if ot < 200 else 2)
        header_hud(cv, BAR, "受", 0.07, tp, "Held! Enemy staggers" if ot > 160 else "")
        stamp_anim(cv, 84, 124, "止", ot - 120, 2)
        return cv.img
    k = ease_out(ot / 220)
    sword(cv, (wx, lerp(GA_Y - 4, GA_Y + 110, k)), 90, 120, 46, bw=6, tsuba=6, bow=-2)
    fall = ease_out(ot / 350)
    sword(cv, (fx + 75 - 20 * fall, GA_Y + 30 * fall), 25 * fall, 150, 46, bw=5, tsuba=6)
    cv.line((wx, GA_Y - 70), (wx, GA_Y + 100), WOUND, 3)
    if ot < 90:
        cv.tint(WOUND, 0.5 - ot / 200)
    header_hud(cv, BAR, "受", 0.07, tp, "Out of the window..." if ot > 160 else "")
    stamp_anim(cv, 84, 124, "斬", ot - 100, 2, bg=WOUND, fg=INK)
    return cv.img


# ---------------------------------------------------------------------------------------------------------------
# Output helpers
def up(img: Image.Image, s: int) -> Image.Image:
    return img.resize((img.width * s, img.height * s), Image.NEAREST)


def save_png(name: str, img: Image.Image):
    up(img, STILL_SCALE).save(OUT / name)
    print("wrote", name)


def save_gif(name: str, frames: list[tuple[Image.Image, int]]):
    ups = [up(f, GIF_SCALE) for f, _ in frames]
    sample = Image.new("RGB", (ups[0].width, ups[0].height * 8))
    step = max(1, len(ups) // 8)
    for i in range(8):
        sample.paste(ups[min(len(ups) - 1, i * step)], (0, i * ups[0].height))
    pal = sample.quantize(colors=96, method=Image.MEDIANCUT, dither=Image.NONE)
    q = [f.quantize(palette=pal, dither=Image.NONE) for f in ups]
    q[0].save(OUT / name, save_all=True, append_images=q[1:], duration=[d for _, d in frames], loop=0, optimize=False, disposal=1)
    print("wrote", name, f"({sum(d for _, d in frames)} ms, {len(frames)} frames)")


def timeline(fn, stops: list[tuple[float, int]]):
    """Frames from (time, duration) stops, evaluating fn(t)."""
    return [(fn(t), d) for t, d in stops]


def frame_stops(end_play: float, outcome_frames: list[tuple[float, int]], step=50):
    """Stops: lead-in, hit-stop, trigger (20 ms steps -> 40), intro (25 ms steps), play (50 ms), then the outcome."""
    s: list[tuple[float, int]] = [(0, 160), (T_HS + 10, HITSTOP)]
    s += [(T_TR + i * 40, 40) for i in range(TRIG // 40)]
    s += [(T_IN + i * 25, 25) for i in range(INTRO // 25)]
    t = 0
    while t < end_play:
        s.append((T_PL + t, step))
        t += step
    return s + outcome_frames


def attack_gif(setup: Setup, run: AtkRun, outcome: str, name: str):
    end = run.pass_t if outcome == "pass" else PLAY
    end = (end // 50) * 50
    if outcome == "pass":
        out = [(T_PL + end + 20, 60), (T_PL + end + 100, 60), (T_PL + end + 160, 100), (T_PL + end + 260, 100), (T_PL + end + 360, 100), (T_PL + end + 460, 100), (T_PL + end + 560, 300)]
        # slow-motion (~0.4 s) = the four 100 ms frames of the split
    else:
        out = [(T_PL + end + o, d) for o, d in ((20, 60), (80, 70), (150, 80), (230, 100), (330, 150), (480, 300))]
    stops = frame_stops(end, out)
    frames = [(render_attack(setup, run, outcome, t), d) for t, d in stops]
    kind = "atk-pass" if outcome == "pass" else "atk-fail"
    frames += [(render_return(kind, i * 100, setup), 100 if i < 5 else 500) for i in range(6)]
    save_gif(name, frames)


def guard_b_gif(weapon: str, run: str, name: str):
    out = [(T_PL + T_HIT + o, d) for o, d in ((10, 50), (60, 60), (120, 70), (190, 90), (280, 120), (400, 300))]
    stops = frame_stops(T_HIT - 50, out, step=50)
    frames = [(render_guard_b(weapon, run, t), d) for t, d in stops]
    setup = Setup("", "", {"katana": "leather-katana", "naginata": "leather-naginata", "tanto": "none-tanto"}[weapon])
    frames += [(render_return("grd-pass" if run == "pass" else "grd-fail", i * 100, setup), 100 if i < 5 else 500) for i in range(6)]
    save_gif(name, frames)


def guard_a_gif(name: str):
    out = [(T_PL + T_CONTACT + o, d) for o, d in ((10, 50), (60, 60), (120, 70), (190, 90), (280, 120), (400, 300))]
    stops = frame_stops(T_CONTACT - 50, out, step=50)
    frames = [(render_guard_a("pass", t), d) for t, d in stops]
    setup = Setup("", "", "leather-katana")
    frames += [(render_return("grd-pass", i * 100, setup), 100 if i < 5 else 500) for i in range(6)]
    save_gif(name, frames)


# ---------------------------------------------------------------------------------------------------------------
# Contact sheets
def sheet_canvas(cols: int, panels: list[tuple[Image.Image, str, str]], title: str, timeline_cell=None) -> Image.Image:
    pad, cap = 12, 34
    head = 30
    rows = math.ceil((len(panels) + (1 if timeline_cell else 0)) / cols)
    w = cols * (W + pad) + pad
    h = head + rows * (H + cap + pad) + pad
    cv = Cv(Image.new("RGB", (w, h), INK))
    text(cv, title.upper(), pad, 8, STEEL, font="brush", shadow=CRIM_D)
    cells = list(panels) + ([None] if timeline_cell else [])
    for i, p in enumerate(cells):
        x = pad + (i % cols) * (W + pad)
        y = head + pad + (i // cols) * (H + cap + pad)
        if p is None:
            cv.rect(x, y, x + W - 1, y + H + cap - 1, CRIM_DD)
            timeline_cell(cv, x, y)
            continue
        im, label, sub = p
        cv.img.paste(im, (x, y))
        cv.d = ImageDraw.Draw(cv.img)
        cv.d.rectangle([x - 1, y - 1, x + W, y + H], outline=CRIMSON)
        text(cv, label, x, y + H + 5, STEEL, shadow=CRIM_D)
        text(cv, sub, x, y + H + 18, MIST)
    return cv.img


def timeline_cell_factory(segs: list[tuple[str, int, tuple[int, int, int]]], notes: list[str]):
    def draw(cv: Cv, x: int, y: int):
        text(cv, "Timeline (ms)", x + 8, y + 8, SPARK)
        total = sum(ms for _, ms, _ in segs)
        bx = x + 8
        scale = (W - 16) / total
        yy = y + 30
        acc = 0
        for i, (label, ms, col) in enumerate(segs):
            x0 = bx + round(acc * scale)
            x1 = bx + round((acc + ms) * scale) - 1
            cv.rect(x0, yy, max(x0, x1), yy + 14, col)
            cv.rect(x0, yy + 14, x0, yy + 20, STEEL_D)
            ly = yy + 24 + (i % 4) * 11
            text(cv, f"{label} {ms}", x0 + 2, ly, STEEL)
            acc += ms
        text(cv, f"Total {total} ms", x + 8, yy + 74, SPARK)
        for j, n in enumerate(notes):
            text(cv, n, x + 8, yy + 92 + j * 12, MIST)
    return draw


def build_sheets(S_leather: Setup, S_lam: Setup):
    t_trig = T_TR + TRIG - 1
    t_intro = T_IN + 70
    pts = {"trigger": t_trig, "intro": t_intro, "play": T_PL + 1000}
    # Attack
    a = ATK_PASS
    pass_t = T_PL + a.pass_t + 330
    atk = [
        (render_attack(S_leather, a, "pass", t_trig), "1 Trigger", "Blocked: freeze 80 ms, desaturate, bars, kanji"),
        (render_attack(S_leather, a, "pass", t_intro), "2 Intro, 250 ms", "Ease-out cubic slide, afterimages"),
        (render_attack(S_leather, a, "pass", T_PL + 1640), "3 Play, up to 3 s", "Swipe the tip through the swaying gap"),
        (render_attack(S_leather, a, "pass", pass_t), "4a Pass", "White flash, slash, plate splits, 0.4 s slow-mo"),
        (render_attack(S_lam, ATK_FAIL, "fail", T_PL + PLAY + 330), "4b Fail", "Clang, sparks, blade recoils, shake"),
    ]
    segs = [("Hit-stop", HITSTOP, CRIMSON), ("Trigger", TRIG, CRIM_D), ("Intro", INTRO, STEEL_D), ("Play", PLAY, ARM_D), ("Result", 900, BALANCE)]
    notes = ["Play ends early on a pass.", "Retry while time remains.", "Result: 160 + 400 slow-mo + stamp."]
    sh = sheet_canvas(3, atk, "Attack: Needle the gap", timeline_cell_factory(segs, notes))
    up(sh, 2).save(OUT / "storyboard-attack.png")
    print("wrote storyboard-attack.png")
    # Guard B
    gb = [
        (render_guard_b("katana", "pass", t_trig), "1 Trigger", "Lethal blow: freeze, desaturate, seal"),
        (render_guard_b("katana", "pass", t_intro), "2 Intro, 250 ms", "Enemy blade and player katana slide in"),
        (render_guard_b("katana", "pass", T_PL + 1900), "3 Play, up to 3 s", "Drag the tsuba into the shrinking ring"),
        (render_guard_b("katana", "pass", T_PL + T_HIT + 300), "4a Pass", "Release at the flash: sparks, shockwave"),
        (render_guard_b("naginata", "fail", T_PL + T_HIT + 400), "4b Fail", "Ghost blade completes the cut"),
    ]
    segs = [("Hit-stop", HITSTOP, CRIMSON), ("Trigger", TRIG, CRIM_D), ("Intro", INTRO, STEEL_D), ("Play", T_HIT, ARM_D), ("Result", 700, BALANCE)]
    notes = ["Blade lands at 2.8 s.", "Release near the flash, tsuba in ring.", "Pass: enemy loses balance."]
    sh = sheet_canvas(3, gb, "Guard B: Catch the blade", timeline_cell_factory(segs, notes))
    up(sh, 2).save(OUT / "storyboard-guard-b.png")
    print("wrote storyboard-guard-b.png")
    # Guard A
    ga = [
        (render_guard_a("pass", T_PL + 1500), "1 Play", "Keep the blade in the moving window"),
        (render_guard_a("pass", T_PL + T_CONTACT + 300), "2a Pass", "Held until contact: spark burst"),
        (render_guard_a("fail", T_PL + T_CONTACT + 400), "2b Fail", "Out of the window: cut lands"),
    ]
    sh = sheet_canvas(3, ga, "Guard A: Mirror")
    up(sh, 2).save(OUT / "storyboard-guard-a.png")
    print("wrote storyboard-guard-a.png")


def main():
    S_leather = Setup("leather", "katana", "leather-katana")
    S_lam = Setup("lamellar", "naginata", "lamellar-katana")
    # Attack stills (leather + katana for trigger, intro, play, pass; lamellar + naginata for fail)
    a, f = ATK_PASS, ATK_FAIL
    save_png("attack-01-trigger.png", render_attack(S_leather, a, "pass", T_TR + TRIG - 1))
    save_png("attack-02-intro.png", render_attack(S_leather, a, "pass", T_IN + 70))
    save_png("attack-03-play.png", render_attack(S_leather, a, "pass", T_PL + 1640))
    save_png("attack-04-pass.png", render_attack(S_leather, a, "pass", T_PL + a.pass_t + 330))
    save_png("attack-05-fail.png", render_attack(S_lam, f, "fail", T_PL + PLAY + 330))
    # Variants: armour and weapon variety
    var = [
        render_attack(S_lam, f, "fail", T_PL + 1250),
        render_attack(Setup("lamellar", "katana", "lamellar-katana"), a, "pass", T_PL + 1000),
        render_guard_b("naginata", "pass", T_PL + 1900),
        render_guard_b("tanto", "pass", T_PL + 1900),
    ]
    sh = sheet_canvas(2, [(var[0], "Attack: lamellar plates vs naginata", "Enemy variant"), (var[1], "Attack: lamellar plates vs katana", "Enemy variant"),
                          (var[2], "Guard B: naginata cut", "Enemy variant"), (var[3], "Guard B: tanto cut", "Enemy variant")], "Weapon and armour variants")
    up(sh, 2).save(OUT / "variants.png")
    print("wrote variants.png")
    # Guard B stills
    save_png("guard-b-01-trigger.png", render_guard_b("katana", "pass", T_TR + TRIG - 1))
    save_png("guard-b-02-intro.png", render_guard_b("katana", "pass", T_IN + 70))
    save_png("guard-b-03-play.png", render_guard_b("katana", "pass", T_PL + 1900))
    save_png("guard-b-04-pass.png", render_guard_b("katana", "pass", T_PL + T_HIT + 300))
    save_png("guard-b-05-fail.png", render_guard_b("naginata", "fail", T_PL + T_HIT + 400))
    # Guard A stills
    save_png("guard-a-play.png", render_guard_a("pass", T_PL + 1500))
    save_png("guard-a-pass.png", render_guard_a("pass", T_PL + T_CONTACT + 300))
    save_png("guard-a-fail.png", render_guard_a("fail", T_PL + T_CONTACT + 400))
    build_sheets(S_leather, S_lam)
    # GIFs
    attack_gif(S_leather, ATK_PASS, "pass", "attack-pass.gif")
    attack_gif(S_lam, ATK_FAIL, "fail", "attack-fail.gif")
    guard_b_gif("katana", "pass", "guard-b-pass.gif")
    guard_b_gif("naginata", "fail", "guard-b-fail.gif")
    guard_a_gif("guard-a-play.gif")


if __name__ == "__main__":
    main()
