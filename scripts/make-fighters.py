#!/usr/bin/env python3
"""Draws the fighters' sprite sheets (proprietary, part of the game): a samurai of about 66 px, dressed by the loadout.

Frames are 96x96, facing right, feet on row 90. Each frame is a pose. `gear` decides what is drawn: kimono, a
leather cuirass or full lamellar; a katana (two hands), a tanto (one hand, the other ready) or a naginata (a pole
held with hands apart). The stance decides how the fighter holds the weapon, and so how they guard, strike and feint.
"""
import math, os, struct, zlib
import json, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

def hexc(s): return (int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16))

INK = hexc("14110f")
SKIN, SKIN_S, SKIN_D = hexc("dba47e"), hexc("b07656"), hexc("7d4c3a")
HAIR, BEARD = hexc("1e1b26"), hexc("3a2f2c")
BAND, BAND_S = hexc("e8e1d3"), hexc("b9b1a3")
CORD = hexc("b03a3e")
STEEL, EDGE, TSUBA, GRIP, POLE = hexc("cfd5dc"), hexc("ffffff"), hexc("c9a14a"), hexc("2a2730"), hexc("6b4a2e")
SMEAR, SPARK = hexc("f4f1ea"), hexc("f2c14e")
HAKAMA, HAKAMA_S = hexc("3b3449"), hexc("29243a")
OBI = hexc("c9b79c")
ARMOURS = {
    # torso main, light, dark, lacing; arms; legs plates?
    "none":     dict(body=hexc("4a5a7a"), light=hexc("6578a0"), dark=hexc("34405a"), lace=None, arm=hexc("4a5a7a"), sode=False, haidate=False),
    "leather":  dict(body=hexc("7a4e30"), light=hexc("9a6a44"), dark=hexc("553521"), lace=hexc("c9a14a"), arm=hexc("4a5a7a"), sode=False, haidate=False),
    "lamellar": dict(body=hexc("2c3757"), light=hexc("465486"), dark=hexc("1f2740"), lace=hexc("5d6a9a"), arm=hexc("252e48"), sode=True, haidate=True),
}

W = H = 96
FOOT = 90
S = 1.4  # scale from draft 1's proportions

class Frame:
    def __init__(self): self.px = [[None] * W for _ in range(H)]
    def set(self, x, y, c):
        x, y = int(round(x)), int(round(y))
        if 0 <= x < W and 0 <= y < H: self.px[y][x] = c
    def get(self, x, y):
        x, y = int(round(x)), int(round(y))
        return self.px[y][x] if 0 <= x < W and 0 <= y < H else INK
    def line(self, x0, y0, x1, y1, w, c):
        n = max(1, int(max(abs(x1 - x0), abs(y1 - y0)) * 2))
        r = w / 2
        for i in range(n + 1):
            x = x0 + (x1 - x0) * i / n; y = y0 + (y1 - y0) * i / n
            for dx in range(-int(r) - 1, int(r) + 2):
                for dy in range(-int(r) - 1, int(r) + 2):
                    if dx * dx + dy * dy <= r * r + 0.25: self.set(x + dx, y + dy, c)
    def rect(self, x0, y0, x1, y1, c):
        for y in range(int(round(y0)), int(round(y1))):
            for x in range(int(round(x0)), int(round(x1))): self.set(x, y, c)
    def outline(self, skip=(SMEAR, SPARK)):
        out = [row[:] for row in self.px]
        for y in range(H):
            for x in range(W):
                if self.px[y][x] is None and any(0 <= x + dx < W and 0 <= y + dy < H and self.px[y + dy][x + dx] not in (None,) + skip
                                                 for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                    out[y][x] = INK
        self.px = out

def elbow(sx, sy, hx, hy, l1, l2):
    """Two-bone arm: of the two places the elbow can be, the lower one (elbows hang)."""
    d = max(0.01, math.hypot(hx - sx, hy - sy)); d2 = min(d, l1 + l2 - 0.01)
    a = (l1 * l1 - l2 * l2 + d2 * d2) / (2 * d2)
    h = math.sqrt(max(0.0, l1 * l1 - a * a))
    ux, uy = (hx - sx) / d, (hy - sy) / d
    mx, my = sx + ux * a, sy + uy * a
    c1, c2 = (mx - uy * h, my + ux * h), (mx + uy * h, my - ux * h)
    return c1 if c1[1] >= c2[1] else c2

# --- stances: how each weapon is held in each stance (hand offset from the shoulder, blade angle) -------------------
HOLD = {
    "katana":   {"High": ((4, -16), -60), "Mid": ((14, 2), -18), "Low": ((12, 9), 30)},
    "tanto":    {"High": ((8, -12), -50), "Mid": ((13, 4), -5),  "Low": ((11, 10), 20)},
    "naginata": {"High": ((6, -14), -35), "Mid": ((14, 4), -12), "Low": ((12, 10), 15)},
}

def pose(**kw):
    p = dict(x=40, crouch=0, lean=0, front=12, back=-10, lift=0, blade=-18, hand=(14, 2), tail=0, flash=False, smear=None,
             breath=0, spark=None, kneel=False, head=0, sheath=False, free=None)
    p.update(kw); return p

def held(weapon, stance, **kw):
    (hx, hy), a = HOLD[weapon][stance]
    return pose(hand=(hx, hy), blade=a, **kw)

def mix(c, d, t): return tuple(int(round(a + (b - a) * t)) for a, b in zip(c, d))

def colours(armour, tint):
    """The armour's colours; an opponent's colour replaces the cloth (and the lamellar's lacquer)."""
    A = dict(ARMOURS[armour])
    if tint is not None:
        shades = dict(body=tint, light=mix(tint, (255, 255, 255), 0.25), dark=mix(tint, (0, 0, 0), 0.35))
        if armour in ("none", "lamellar"): A.update(shades)
        A["arm"] = mix(tint, (0, 0, 0), 0.15) if armour != "lamellar" else shades["dark"]
        if armour == "lamellar": A["lace"] = mix(tint, (255, 255, 255), 0.45)
    return A

def draw(p, gear):
    weapon, armour, tint = gear
    A = colours(armour, tint)
    f = Frame()
    bx = p["x"]
    hip_y = FOOT - 30 + p["crouch"]
    hip_x = bx + p["lean"] * 0.3
    sh_x, sh_y = bx + p["lean"], hip_y - 20 + p["breath"]
    if p["kneel"]:
        hip_y += 10; sh_y += 10
    # legs: wide hakama, pleats, sandals; lamellar adds thigh plates (haidate)
    for i, (foot, col) in enumerate(((p["back"], HAKAMA_S), (p["front"], HAKAMA))):
        fx = bx + foot; fy = FOOT - (p["lift"] if i == 1 else 0)
        if p["kneel"] and i == 0:
            kx, ky = hip_x - 6, FOOT - 2
            f.line(hip_x, hip_y, kx, ky, 9, col); f.line(kx, ky, kx - 9, FOOT - 1, 6, col)
            continue
        kx, ky = (hip_x + fx) / 2 + (2 if i else -1), (hip_y + fy) / 2 - 2
        f.line(hip_x, hip_y, kx, ky, 9, col)
        f.line(kx, ky, fx, fy - 3, 8, col)
        f.line(fx - 2, fy - 4, fx + 3, fy - 4, 5, col)
        f.rect(fx - 2, fy - 1, fx + 6, fy + 1, INK if i == 0 else hexc("4a3a30"))
        f.rect(fx, fy - 3, fx + 3, fy - 1, SKIN_S)
        f.line(kx - 1, ky + 2, fx, fy - 6, 1, HAKAMA_S if i else hexc("1d1928"))  # a pleat
        if A["haidate"]:
            f.line(hip_x, hip_y + 1, kx, ky - 1, 6, A["dark"])
            f.line(hip_x + 1, hip_y + 4, kx + 1, ky + 2, 1, A["lace"])
    # torso
    f.line(hip_x, hip_y - 2, sh_x, sh_y + 3, 15, A["body"])
    f.line(hip_x - 5, hip_y - 2, sh_x - 5, sh_y + 3, 3, A["dark"])          # back shading
    if A["lace"]:
        for row in range(4 if armour == "lamellar" else 2):
            t = 0.2 + row * 0.2
            yx = hip_x + (sh_x - hip_x) * t; yy = hip_y - 2 + (sh_y + 3 - hip_y + 2) * t
            f.line(yx - 6, yy, yx + 6, yy, 1, A["lace"])
    else:  # kimono: a crossed collar
        f.line(sh_x + 4, sh_y + 2, sh_x - 2, sh_y + 12, 1, A["light"])
        f.line(sh_x + 2, sh_y + 1, sh_x + 6, sh_y + 10, 1, hexc("d8d0c0"))
    f.line(hip_x - 7, hip_y - 2, hip_x + 7, hip_y - 2, 3, OBI)
    f.line(hip_x + 6, hip_y, hip_x + 7, hip_y + 4, 1, CORD)
    if p["sheath"] or weapon != "naginata":   # the scabbard at the left hip, pointing back
        f.line(hip_x - 2, hip_y - 3, hip_x - 16, hip_y + 4, 2, hexc("2a1e1a"))
    # head
    hx, hy = sh_x + 2 + p["head"], sh_y - 12
    f.rect(hx - 6, hy - 6, hx + 6, hy + 7, HAIR)
    f.rect(hx - 1, hy - 4, hx + 6, hy + 7, SKIN)
    f.rect(hx - 1, hy + 4, hx + 5, hy + 7, BEARD)                           # stubble and jaw
    f.rect(hx + 1, hy - 1, hx + 5, hy, HAIR)                                 # a stern brow
    f.set(hx + 3, hy + 1, INK); f.set(hx + 4, hy + 1, INK)                   # eye
    f.set(hx + 6, hy + 2, SKIN_S); f.set(hx + 6, hy + 3, SKIN_S)             # nose
    f.rect(hx - 4, hy - 9, hx, hy - 6, HAIR)                                 # topknot
    f.rect(hx - 6, hy - 3, hx + 6, hy - 1, BAND)
    w = p["tail"]
    for i, c in enumerate((BAND, BAND_S)):
        f.line(hx - 6, hy - 2 + i, hx - 12, hy + i + w, 1, c)
        f.line(hx - 12, hy + i + w, hx - 18, hy - 2 + i - w, 1, c)
    # arms and weapon
    a = math.radians(p["blade"]); dx, dy = math.cos(a), math.sin(a)
    gx, gy = sh_x + p["hand"][0], sh_y + p["hand"][1] + 10
    L = 10
    if weapon == "katana":
        back_hand, front_hand = (gx - dx * 4, gy - dy * 4), (gx, gy)
    elif weapon == "naginata":
        back_hand, front_hand = (gx - dx * 13, gy - dy * 13), (gx, gy)
    else:
        front_hand = (gx, gy)
        back_hand = p["free"] or (sh_x + 6, sh_y + 10)                       # the free hand, ready at the chest
    f.rect(sh_x - 9, sh_y, sh_x - 2, sh_y + 10, A["dark"])                  # back shoulder
    ex, ey = elbow(sh_x - 3, sh_y + 3, *back_hand, L, L)
    f.line(sh_x - 3, sh_y + 3, ex, ey, 4, A["arm"]); f.line(ex, ey, *back_hand, 4, A["arm"])
    # the weapon, behind the front arm
    if weapon == "naginata":
        f.line(gx - dx * 34, gy - dy * 34, gx + dx * 22, gy + dy * 22, 2, POLE)
        tip = [(gx + dx * (22 + t) + (-dy) * (t * t / 40.0), gy + dy * (22 + t) + dx * (t * t / 40.0)) for t in range(0, 17)]
        for i in range(len(tip) - 1): f.line(*tip[i], *tip[i + 1], 2, STEEL)
        f.line(gx + dx * 21 - dy * 2, gy + dy * 21 + dx * 2, gx + dx * 21 + dy * 2, gy + dy * 21 - dx * 2, 1, TSUBA)
        blade_tip = tip[-1]
    else:
        length, handle = (32, 7) if weapon == "katana" else (14, 4)
        f.line(gx - dx * handle, gy - dy * handle, gx, gy, 3, GRIP)
        f.line(gx - dy * 3, gy + dx * 3, gx + dy * 3, gy - dx * 3, 2, TSUBA)
        f.line(gx + dx * 2, gy + dy * 2, gx + dx * length, gy + dy * length, 2, STEEL)
        f.line(gx + dx * 3 + dy, gy + dy * 3 - dx, gx + dx * (length - 1) + dy, gy + dy * (length - 1) - dx, 1, EDGE)
        blade_tip = (gx + dx * length, gy + dy * length)
    ex, ey = elbow(sh_x + 3, sh_y + 3, *front_hand, L, L)
    f.line(sh_x + 3, sh_y + 3, ex, ey, 5, A["arm"]); f.line(ex, ey, *front_hand, 4, A["arm"])
    if A["sode"]:
        f.rect(sh_x - 1, sh_y - 2, sh_x + 9, sh_y + 9, A["light"])
        for r in (1, 4, 7): f.line(sh_x - 1, sh_y + r, sh_x + 8, sh_y + r, 1, A["lace"])
        f.set(sh_x + 8, sh_y + 9, CORD)
    elif armour == "leather":
        f.rect(sh_x, sh_y - 1, sh_x + 7, sh_y + 4, A["light"])
    for hxy in (front_hand, back_hand):
        f.rect(hxy[0] - 2, hxy[1] - 2, hxy[0] + 2, hxy[1] + 2, SKIN)
    f.outline()
    if p["smear"]:
        a0, a1 = (math.radians(v) for v in p["smear"])
        reach = 34 if weapon == "katana" else 18 if weapon == "tanto" else 40
        for i in range(48):
            t = a0 + (a1 - a0) * i / 47
            thick = 1 + int(3 * math.sin(math.pi * i / 47))
            for r in range(reach - thick, reach + 1):
                x, y = gx + math.cos(t) * r, gy + math.sin(t) * r
                if f.get(x, y) is None: f.set(x, y, SMEAR)
    if p["spark"]:
        sx, sy = blade_tip if p["spark"] == "tip" else (gx + dx * 12, gy + dy * 12)
        for k in range(8):
            t = k * math.pi / 4
            f.line(sx + math.cos(t) * 2, sy + math.sin(t) * 2, sx + math.cos(t) * 6, sy + math.sin(t) * 6, 1, SPARK)
    if p["flash"]:
        for y in range(H):
            for x in range(W):
                if f.px[y][x] not in (None, SMEAR, SPARK): f.px[y][x] = EDGE if (x + y) % 2 else SPARK
    return f

# --- the moves, per stance ------------------------------------------------------------------------------------------

# Tanto and naginata swing paths: (hand, blade angle, lean, crouch, front foot, swing arc) for frames 2 to 7.
SWINGS = {
    ("tanto", "High"):    [((4, -16), -70, -1, 0, 12, None), ((6, -14), -60, 0, 1, 12, None), ((16, -2), 10, 6, 3, 16, (-70, 10)),
                           ((20, 4), 40, 8, 4, 17, (-30, 40)), ((19, 6), 45, 7, 4, 17, None), ((14, 4), 10, 3, 2, 14, None)],
    ("tanto", "Mid"):     [((8, 2), -10, -3, 0, 11, None), ((7, 2), -8, -3, 1, 11, None), ((20, 3), -2, 8, 3, 18, None),
                           ((26, 4), 0, 11, 4, 20, (-12, 4)), ((25, 4), 0, 10, 4, 20, None), ((16, 4), -4, 4, 2, 15, None)],
    ("tanto", "Low"):     [((8, 13), 40, -1, 3, 12, None), ((7, 14), 50, 0, 3, 12, None), ((16, 6), -10, 5, 2, 16, (50, -10)),
                           ((18, -4), -50, 6, 1, 16, (10, -50)), ((17, -6), -55, 5, 0, 16, None), ((13, 4), 0, 2, 1, 14, None)],
    ("naginata", "High"): [((2, -18), -140, -3, 1, 12, None), ((4, -17), -130, -2, 1, 12, None), ((14, -6), -45, 4, 3, 15, (-140, -45)),
                           ((17, 4), 15, 7, 5, 17, (-90, 15)), ((15, 8), 35, 6, 5, 17, None), ((13, 5), 0, 3, 3, 14, None)],
    ("naginata", "Mid"):  [((6, 0), -70, -3, 1, 11, None), ((5, -2), -80, -3, 1, 11, None), ((16, 2), -25, 4, 2, 15, (-80, -25)),
                           ((19, 4), 25, 7, 3, 17, (-40, 25)), ((18, 5), 35, 6, 3, 17, None), ((15, 4), 0, 3, 2, 14, None)],
    ("naginata", "Low"):  [((8, 12), 70, -2, 3, 11, None), ((7, 12), 80, -2, 4, 11, None), ((15, 10), 30, 4, 5, 15, (80, 30)),
                           ((19, 9), 5, 7, 6, 17, (50, 5)), ((18, 8), 0, 6, 5, 17, None), ((14, 8), 10, 3, 3, 14, None)],
}

def strike(weapon, stance):
    (hx, hy), a = HOLD[weapon][stance]
    h = lambda **k: pose(**k)
    if weapon != "katana":
        d = [8, 4, 3, 3, 10, 8]  # the same timing as the katana, so every sheet shares one table
        frames = [(held(weapon, stance), 8)]
        for (hand, blade, lean, crouch, front, smear), dur in zip(SWINGS[(weapon, stance)], d):
            frames.append((pose(hand=hand, blade=blade, lean=lean, crouch=crouch, front=front, smear=smear), dur))
        return frames + [(held(weapon, stance), 10)]
    if stance == "High":     # a downward cut from over the head
        return [(held(weapon, stance), 8), (h(hand=(2, -18), blade=-110, lean=-2, crouch=1), 8), (h(hand=(6, -14), blade=-95, lean=-1, crouch=1), 4),
                (h(hand=(14, -4), blade=-35, lean=4, crouch=3, front=15, smear=(-110, -35)), 3),
                (h(hand=(16, 4), blade=10, lean=6, crouch=5, front=16, smear=(-80, 10)), 3), (h(hand=(14, 10), blade=40, lean=5, crouch=5, front=16), 10),
                (h(hand=(12, 6), blade=10, lean=3, crouch=3, front=14), 8), (held(weapon, stance), 10)]
    if stance == "Mid":      # a forward cut and thrust at the body
        return [(held(weapon, stance), 8), (h(hand=(8, -2), blade=-40, lean=-2), 8), (h(hand=(10, -4), blade=-50, lean=-1), 4),
                (h(hand=(18, 0), blade=-10, lean=5, crouch=2, front=16, smear=(-55, -10)), 3),
                (h(hand=(21, 3), blade=2, lean=8, crouch=3, front=18, back=-12, smear=(-30, 2)), 3), (h(hand=(21, 3), blade=5, lean=8, crouch=3, front=18, back=-12), 10),
                (h(hand=(16, 3), blade=-10, lean=4, crouch=2, front=15), 8), (held(weapon, stance), 10)]
    return [(held(weapon, stance), 8), (h(hand=(8, 12), blade=60, lean=-1, crouch=2), 8), (h(hand=(6, 13), blade=75, crouch=3), 4),   # Low: a rising cut
            (h(hand=(14, 8), blade=20, lean=4, crouch=2, front=15, smear=(75, 20)), 3),
            (h(hand=(16, -2), blade=-35, lean=5, crouch=1, front=16, smear=(40, -35)), 3), (h(hand=(14, -8), blade=-60, lean=4, front=16), 10),
            (h(hand=(12, 2), blade=0, lean=2, crouch=1, front=14), 8), (held(weapon, stance), 10)]

def guard(weapon, stance):
    if stance == "High":   g = dict(hand=(8, -18), blade=-170, crouch=2)      # the blade across, over the head
    elif stance == "Mid":  g = dict(hand=(11, -4), blade=-92, crouch=2)       # upright before the body
    else:                  g = dict(hand=(11, 8), blade=60, crouch=4)         # sloping down to cover the legs
    return [(held(weapon, stance), 8), (pose(back=-12, **g), 6), (pose(back=-12, tail=1, **g), 24)]

def feint(weapon, stance):
    s = strike(weapon, stance)
    # the strike's wind-up, a half-start toward the cut, then a sharp pull back to the stance
    return [s[0], s[1], (s[3][0] | dict(smear=None), 3), (held(weapon, stance, lean=-2), 5), (held(weapon, stance), 10)]

def parry(weapon, stance):
    g = guard(weapon, stance)
    return [g[0], g[1], (g[2][0] | dict(spark="mid"), 4), (g[2][0] | dict(spark="mid", lean=-1), 4), (g[2][0], 6),
            (held(weapon, stance, lean=3, front=14), 10)]

def step(weapon, stance):
    (hx, hy), a = HOLD[weapon][stance]
    seq = [(-10, 12, 0), (-8, 13, 4), (-4, 12, 5), (0, 10, 3), (-6, 13, 0), (-10, 12, 0)]
    return [(pose(x=34 + i * 2, back=b, front=fr, lift=l, hand=(hx, hy), blade=a, tail=i % 2, crouch=1 if l else 0), 6) for i, (b, fr, l) in enumerate(seq)]

def react_back(weapon, stance):
    (hx, hy), a = HOLD[weapon][stance]
    return [(held(weapon, stance), 6), (pose(x=38, lean=-4, crouch=3, back=-12, front=10, hand=(hx, hy), blade=a), 4),
            (pose(x=33, lean=-3, crouch=-2, back=-14, front=8, lift=4, hand=(hx - 2, hy), blade=a - 10, tail=1), 5),
            (pose(x=30, crouch=3, back=-12, front=10, hand=(hx, hy), blade=a), 6), (pose(x=30, hand=(hx, hy), blade=a), 10)]

def hit(weapon, stance):
    (hx, hy), a = HOLD[weapon][stance]
    return [(held(weapon, stance), 6), (pose(flash=True, lean=-6, blade=a - 20, hand=(hx - 4, hy)), 3),
            (pose(lean=-7, blade=a - 25, hand=(hx - 5, hy + 2), crouch=2, back=-13, head=-1), 10), (pose(lean=-3, blade=a, hand=(hx - 2, hy), crouch=1), 8),
            (held(weapon, stance), 10)]

def off_balance(weapon, stance):
    return [(pose(lean=-7, blade=25, hand=(6, 10), crouch=4, front=14, back=-14, tail=t, free=(22, 20)), 12) for t in (0, 1, 1, 0)]

def victory(weapon, stance):
    # chiburi: a sharp flick to clear the blade, then the blade held low and a nod
    return [(held(weapon, stance), 10), (pose(hand=(12, -6), blade=-60), 6), (pose(hand=(18, 6), blade=40, smear=(-60, 40), lean=2), 4),
            (pose(hand=(16, 10), blade=55, lean=1), 16), (pose(hand=(14, 10), blade=60, head=1, crouch=1), 30)]

def defeat(weapon, stance):
    return [(held(weapon, stance), 8), (pose(lean=-4, blade=40, hand=(10, 12), crouch=4), 8),
            (pose(kneel=True, lean=3, blade=75, hand=(14, 10), head=1), 12), (pose(kneel=True, lean=5, blade=88, hand=(15, 12), head=2), 40)]

def idle(weapon, stance):
    return [(held(weapon, stance, breath=b, tail=t), 14) for b, t in ((0, 0), (0, 1), (1, 1), (1, 0))]


# --- sheets ---------------------------------------------------------------------------------------------------------

MOVES = [("idle", idle), ("step", step), ("strike", strike), ("guard", guard), ("feint", feint), ("parry", parry),
         ("react", react_back), ("hit", hit), ("offbalance", off_balance), ("victory", victory), ("defeat", defeat)]
STANCES = ("High", "Mid", "Low")
COLS = 8

def sheets():
    """Every sheet the game needs: the player in each weapon and armour, and each opponent in its own gear and colour."""
    out = [("player", w, a, None) for w in ("katana", "tanto", "naginata") for a in ("none", "leather", "lamellar")]
    for o in json.load(open(os.path.join(ROOT, "assets/data/opponents.json"))):
        out.append((o["id"], o["weapon"], o["armour"], hexc(o["color"])))
        if o["id"] == "kenji":  # the tutorial's Sensei: Kenji's colour and blade, without armour (see Lessons.sensei)
            out.append(("sensei", o["weapon"], "none", hexc(o["color"])))
    return out

def png(rows):
    h, w = len(rows), len(rows[0])
    raw = b"".join(b"\x00" + b"".join(bytes(c) + b"\xff" if c is not None else b"\x00\x00\x00\x00" for c in row) for row in rows)
    def chunk(k, d): return struct.pack(">I", len(d)) + k + d + struct.pack(">I", zlib.crc32(k + d) & 0xFFFFFFFF)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")

def sheet(weapon, armour, tint):
    rows = [[None] * (COLS * W) for _ in range(len(MOVES) * len(STANCES) * H)]
    table = {}
    for m, (name, fn) in enumerate(MOVES):
        for si, stance in enumerate(STANCES):
            seq = fn(weapon, stance)
            assert len(seq) <= COLS, (name, len(seq))
            table[(name, stance)] = [d for _, d in seq]
            r = (m * len(STANCES) + si) * H
            for c, (p, _) in enumerate(seq):
                fr = draw(p, (weapon, armour, tint))
                for y in range(H):
                    rows[r + y][c * W:(c + 1) * W] = fr.px[y]
    return png(rows), table

def scala(names, table):
    lines = ["package ronin.game", "", "// Generated by scripts/make-fighters.py. Do not edit.", "",
             "/** The fighters' sprite sheets: 96x96 frames, one row per move and stance (High, Mid, Low), feet on row 90. */",
             "object FighterData:", "", f"  val FrameSize: Int = {W}", f"  val FeetRow: Int   = {FOOT}", f"  val HipColumn: Int = 40", "",
             "  /** Sheet asset names. */", "  val sheets: List[String] = List(" + ", ".join(f'"{n}"' for n in names) + ")", "",
             "  /** Moves in sheet order. */", "  val moves: List[String] = List(" + ", ".join(f'"{n}"' for n, _ in MOVES) + ")", "",
             "  /** Each frame's length in 60ths of a second, for a move and a stance (0 High, 1 Mid, 2 Low). */",
             "  val durations: Map[(String, Int), Vector[Int]] = Map("]
    for (name, stance), ds in table.items():
        lines.append(f'    ("{name}", {STANCES.index(stance)}) -> Vector({", ".join(map(str, ds))}),')
    lines += ["  )"]
    return "\n".join(lines) + "\n"

def outputs():
    files, table = {}, None
    names = []
    for who, w, a, tint in sheets():
        name = f"fighter-{who}-{w}-{a}"
        data, t = sheet(w, a, tint)
        files[f"assets/fighters/{name}.png"] = data
        names.append(name)
        assert table is None or table == t, "every sheet must have the same frames"
        table = t
    files["modules/game/src/main/scala/ronin/game/FighterData.scala"] = scala(names, table).encode()
    return files

def main():
    check = "--check" in sys.argv
    stale = []
    for path, data in outputs().items():
        full = os.path.join(ROOT, path)
        if check:
            if not os.path.exists(full) or open(full, "rb").read() != data: stale.append(path)
        else:
            os.makedirs(os.path.dirname(full), exist_ok=True)
            open(full, "wb").write(data)
            print("wrote", path)
    if stale: sys.exit("Out of date, run scripts/make-fighters.py: " + ", ".join(stale))

if __name__ == "__main__":
    main()
