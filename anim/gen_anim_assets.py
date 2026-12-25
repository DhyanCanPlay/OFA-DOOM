#!/usr/bin/env python3
"""Generate DrDoom animated-model assets.

Outputs (all derived from the bone/cuboid/animation definitions below):
  src/main/resources/resourcepack/**   item definitions, bone models, textures
  src/main/resources/animations/*.json runtime skeleton + keyframes (plugin)
  models/doom.bbmodel, models/wanda.bbmodel   Blockbench projects
  ~/workspace/your_files/drdoom-resourcepack.zip (+ .sha1)

Bone geometry is in blocks, relative to the bone pivot, front = +Z.
Item-model elements are centred on 8,8,8 (16 units = 1 block), so a
cuboid from (x0,y0,z0) to (x1,y1,z1) becomes from=[8+16x0,...].
"""
import hashlib, io, json, math, os, random, zipfile
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "src/main/resources")
PACK = os.path.join(RES, "resourcepack")

# ---------------------------------------------------------------- skeleton
# name: (parent, pivot offset from parent in blocks)
SKELETON = {
    "hips":      (None,     (0.0, 0.98, 0.0)),
    "torso":     ("hips",   (0.0, 0.34, 0.0)),
    "head":      ("torso",  (0.0, 0.36, 0.0)),
    "arm_l":     ("torso",  (0.34, 0.24, 0.0)),
    "forearm_l": ("arm_l",  (0.08, -0.40, 0.0)),
    "arm_r":     ("torso",  (-0.34, 0.24, 0.0)),
    "forearm_r": ("arm_r",  (-0.08, -0.40, 0.0)),
    "leg_l":     ("hips",   (0.13, -0.04, 0.0)),
    "shin_l":    ("leg_l",  (0.0, -0.46, 0.0)),
    "leg_r":     ("hips",   (-0.13, -0.04, 0.0)),
    "shin_r":    ("leg_r",  (0.0, -0.46, 0.0)),
    "cape":      ("torso",  (0.0, 0.28, -0.17)),
    "cape2":     ("cape",   (0.0, -0.50, 0.0)),
}
BONES = list(SKELETON.keys())

def C(x0, y0, z0, x1, y1, z1, mat, **faces):
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "mat": mat, "faces": faces}

def mirror(cuboids):
    out = []
    for c in cuboids:
        f = dict(c["faces"])
        if "east" in f or "west" in f:
            f["east"], f["west"] = f.get("west", c["mat"]), f.get("east", c["mat"])
        out.append(C(-c["to"][0], c["from"][1], c["from"][2],
                     -c["from"][0], c["to"][1], c["to"][2], c["mat"], **f))
    return out

# ---------------------------------------------------------------- geometry
def doom_geometry():
    arm = [
        C(-0.04, -0.02, -0.17, 0.22, 0.16, 0.17, "steel"),          # pauldron
        C(-0.04, 0.14, -0.17, 0.22, 0.19, 0.17, "gold"),            # pauldron trim
        C(-0.01, -0.40, -0.11, 0.17, -0.02, 0.11, "green"),         # sleeve
    ]
    forearm = [
        C(-0.09, -0.30, -0.10, 0.09, 0.0, 0.10, "steel"),           # gauntlet
        C(-0.09, -0.06, -0.11, 0.09, 0.0, 0.11, "gold"),            # cuff
        C(-0.08, -0.42, -0.09, 0.08, -0.30, 0.09, "steel_dark"),    # fist
    ]
    leg = [C(-0.11, -0.46, -0.12, 0.11, 0.02, 0.12, "green_dark")]
    shin = [
        C(-0.10, -0.34, -0.11, 0.10, 0.0, 0.11, "green_dark"),
        C(-0.10, -0.34, 0.11, 0.10, -0.04, 0.15, "steel"),          # shin guard
        C(-0.11, -0.46, -0.12, 0.11, -0.34, 0.20, "black"),         # boot
        C(-0.11, -0.38, -0.12, 0.11, -0.34, 0.20, "gold"),          # boot trim
    ]
    return {
        "hips": [
            C(-0.26, -0.16, -0.15, 0.26, 0.08, 0.15, "green_dark"),
            C(-0.27, 0.02, -0.16, 0.27, 0.10, 0.16, "steel_dark"),  # belt
            C(-0.08, -0.02, 0.16, 0.08, 0.08, 0.19, "gold"),        # buckle
            C(-0.24, -0.30, 0.10, 0.24, -0.14, 0.16, "green"),      # tunic skirt front
            C(-0.24, -0.30, -0.16, 0.24, -0.14, -0.10, "green"),
        ],
        "torso": [
            C(-0.32, -0.34, -0.17, 0.32, 0.28, 0.17, "green"),
            C(-0.28, -0.20, 0.17, 0.28, 0.26, 0.21, "steel", south="torso_front"),
            C(-0.40, 0.20, -0.20, 0.40, 0.34, 0.20, "green_dark"),  # mantle
            C(-0.40, 0.20, 0.18, 0.40, 0.26, 0.21, "gold"),
            C(-0.06, 0.10, 0.21, 0.06, 0.22, 0.24, "glow"),         # chest core
        ],
        "head": [
            C(-0.25, -0.06, -0.25, 0.25, 0.54, 0.19, "green_dark"), # hood
            C(-0.25, 0.44, -0.25, 0.25, 0.54, 0.22, "green"),       # hood crown
            C(-0.19, 0.0, 0.15, 0.19, 0.46, 0.24, "steel", south="head_face"),  # mask
            C(-0.21, 0.40, 0.18, 0.21, 0.48, 0.26, "steel_dark"),   # brow
            C(-0.13, -0.04, 0.16, 0.13, 0.04, 0.23, "steel_dark"),  # jaw
        ],
        "arm_l": arm, "arm_r": mirror(arm),
        "forearm_l": forearm,
        "forearm_r": mirror(forearm) + [
            C(-0.24, -0.50, -0.06, -0.12, -0.38, 0.06, "glow"),    # magic orb
        ],
        "leg_l": leg, "leg_r": mirror(leg),
        "shin_l": shin, "shin_r": mirror(shin),
        "cape": [
            C(-0.36, -0.50, -0.06, 0.36, 0.04, 0.0, "green", north="cape_tex", south="green_dark"),
            C(-0.36, -0.06, -0.07, 0.36, 0.04, 0.0, "gold"),
        ],
        "cape2": [
            C(-0.42, -0.52, -0.06, 0.42, 0.0, 0.0, "green", north="cape_tex", south="green_dark"),
            C(-0.42, -0.52, -0.07, 0.42, -0.44, 0.0, "gold"),
            C(-0.50, -0.40, -0.05, -0.42, 0.0, 0.0, "green_dark"),
            C(0.42, -0.40, -0.05, 0.50, 0.0, 0.0, "green_dark"),
        ],
    }

def wanda_geometry():
    arm = [
        C(-0.03, -0.04, -0.14, 0.19, 0.13, 0.14, "red"),            # shoulder
        C(0.0, -0.40, -0.09, 0.15, -0.04, 0.09, "red_dark"),        # sleeve
    ]
    forearm = [
        C(-0.08, -0.28, -0.08, 0.08, 0.0, 0.08, "skin"),
        C(-0.09, -0.12, -0.09, 0.09, 0.0, 0.09, "red"),             # glove cuff
        C(-0.07, -0.40, -0.07, 0.07, -0.28, 0.07, "skin"),          # hand
        C(0.12, -0.50, -0.06, 0.24, -0.38, 0.06, "glow"),           # chaos orb
    ]
    leg = [C(-0.10, -0.46, -0.11, 0.10, 0.02, 0.11, "black")]
    shin = [
        C(-0.09, -0.36, -0.10, 0.09, 0.0, 0.10, "black"),
        C(-0.10, -0.46, -0.11, 0.10, -0.30, 0.19, "red_dark"),      # boot
        C(-0.10, -0.34, -0.11, 0.10, -0.30, 0.19, "red"),
    ]
    return {
        "hips": [
            C(-0.24, -0.14, -0.14, 0.24, 0.08, 0.14, "red_dark"),
            C(-0.25, 0.0, -0.15, 0.25, 0.08, 0.15, "black"),        # belt
            C(-0.05, 0.01, 0.15, 0.05, 0.07, 0.18, "glow"),
            C(-0.30, -0.34, -0.20, 0.30, -0.12, 0.20, "red_dark"),  # skirt top
        ],
        "torso": [
            C(-0.29, -0.34, -0.15, 0.29, 0.28, 0.15, "black"),
            C(-0.26, -0.30, 0.15, 0.26, 0.24, 0.19, "red", south="torso_front"),
            C(-0.36, 0.18, -0.17, 0.36, 0.32, 0.17, "red_dark"),    # jacket shoulders
            C(-0.05, 0.02, 0.19, 0.05, 0.14, 0.22, "glow"),         # hex core
        ],
        "head": [
            C(-0.20, -0.02, -0.20, 0.20, 0.46, 0.16, "hair"),       # hair mass
            C(-0.17, 0.02, 0.10, 0.17, 0.42, 0.20, "skin", south="head_face"),
            C(-0.23, -0.34, -0.22, 0.23, 0.10, -0.08, "hair"),      # hair fall back
            C(-0.24, -0.22, -0.10, -0.17, 0.34, 0.14, "hair"),      # hair sides
            C(0.17, -0.22, -0.10, 0.24, 0.34, 0.14, "hair"),
            C(-0.19, 0.34, 0.18, 0.19, 0.42, 0.23, "red"),          # tiara band
            C(-0.19, 0.42, 0.18, -0.11, 0.54, 0.23, "red"),         # tiara prongs
            C(0.11, 0.42, 0.18, 0.19, 0.54, 0.23, "red"),
            C(-0.04, 0.42, 0.18, 0.04, 0.50, 0.23, "red"),
        ],
        "arm_l": arm, "arm_r": mirror(arm),
        "forearm_l": forearm, "forearm_r": mirror(forearm),
        "leg_l": leg, "leg_r": mirror(leg),
        "shin_l": shin, "shin_r": mirror(shin),
        "cape": [
            C(-0.32, -0.50, -0.05, 0.32, 0.04, 0.0, "red_dark", north="cape_tex", south="black"),
        ],
        "cape2": [
            C(-0.44, -0.52, -0.05, 0.44, 0.0, 0.0, "red_dark", north="cape_tex", south="black"),
            C(-0.44, -0.52, -0.06, 0.44, -0.45, 0.0, "red"),
            C(-0.52, -0.38, -0.04, -0.44, 0.0, 0.0, "red_dark"),
            C(0.44, -0.38, -0.04, 0.52, 0.0, 0.0, "red_dark"),
        ],
    }

# ---------------------------------------------------------------- textures
# swatch cells are 8x8 px in rows 0-1; big 16x16 art regions below.
SWATCHES = ["steel", "steel_dark", "green", "green_dark", "gold", "black",
            "glow", "red", "red_dark", "skin", "hair", "white"]
def swatch_uv(name):
    i = SWATCHES.index(name)
    col, row = i % 8, i // 8
    return [col * 2, row * 2, col * 2 + 2, row * 2 + 2]
ART_UV = {"head_face": [0, 4, 4, 8], "torso_front": [4, 4, 8, 8],
          "cape_tex": [8, 4, 12, 8]}
def uv_for(mat):
    return ART_UV.get(mat) or swatch_uv(mat)

PALETTES = {
    "doom": {"steel": (150, 158, 166), "steel_dark": (92, 99, 108),
             "green": (24, 92, 48), "green_dark": (13, 56, 32),
             "gold": (196, 148, 42), "black": (26, 26, 30),
             "glow": (64, 255, 140), "red": (140, 30, 30),
             "red_dark": (90, 18, 22), "skin": (210, 160, 120),
             "hair": (70, 40, 24), "white": (230, 230, 230)},
    "wanda": {"steel": (150, 158, 166), "steel_dark": (92, 99, 108),
              "green": (24, 92, 48), "green_dark": (13, 56, 32),
              "gold": (196, 148, 42), "black": (24, 20, 26),
              "glow": (255, 64, 96), "red": (178, 26, 40),
              "red_dark": (110, 14, 28), "skin": (232, 184, 150),
              "hair": (122, 52, 26), "white": (240, 235, 230)},
}

def shade(c, f):
    return tuple(max(0, min(255, int(v * f))) for v in c)

def make_texture(kind):
    pal = PALETTES[kind]
    img = Image.new("RGBA", (64, 64), (0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    rnd = random.Random(kind)
    for name in SWATCHES:
        i = SWATCHES.index(name); col, row = i % 8, i // 8
        x, y = col * 8, row * 8
        base = pal[name]
        for py in range(8):
            for px in range(8):
                f = 0.88 + rnd.random() * 0.24
                if py == 0: f *= 1.12
                if py == 7: f *= 0.78
                d.point((x + px, y + py), fill=shade(base, f) + (255,))
        if name in ("steel", "gold"):  # rivets
            for rx, ry in ((1, 1), (6, 1), (1, 6), (6, 6)):
                d.point((x + rx, y + ry), fill=shade(base, 0.55) + (255,))
    # head face 16x16 at (0,16)
    if kind == "doom":
        d.rectangle([0, 16, 15, 31], fill=pal["steel"] + (255,))
        for py in range(16):
            for px in range(16):
                if rnd.random() < 0.25:
                    d.point((px, 16 + py), fill=shade(pal["steel"], 0.85 + rnd.random() * 0.3) + (255,))
        d.rectangle([0, 16, 15, 18], fill=pal["steel_dark"] + (255,))       # brow plate
        d.rectangle([7, 16, 8, 31], fill=shade(pal["steel"], 0.8) + (255,)) # centre ridge
        d.rectangle([2, 21, 5, 22], fill=(8, 20, 12, 255))                  # eye slits
        d.rectangle([10, 21, 13, 22], fill=(8, 20, 12, 255))
        d.rectangle([3, 21, 4, 21], fill=pal["glow"] + (255,))
        d.rectangle([11, 21, 12, 21], fill=pal["glow"] + (255,))
        for gx in (4, 6, 9, 11):                                            # mouth grille
            d.rectangle([gx, 27, gx, 30], fill=(20, 22, 24, 255))
        d.rectangle([2, 25, 13, 25], fill=pal["steel_dark"] + (255,))
        for rx in (1, 14):
            for ry in (19, 24, 29):
                d.point((rx, 16 + ry - 16), fill=pal["gold"] + (255,))
    else:
        d.rectangle([0, 16, 15, 31], fill=pal["skin"] + (255,))
        d.rectangle([0, 16, 15, 19], fill=pal["hair"] + (255,))            # hairline
        d.rectangle([0, 16, 1, 31], fill=pal["hair"] + (255,))
        d.rectangle([14, 16, 15, 31], fill=pal["hair"] + (255,))
        d.rectangle([2, 20, 13, 21], fill=pal["red"] + (255,))             # tiara shadow line
        d.rectangle([3, 23, 5, 23], fill=(30, 18, 14, 255))                 # eyes
        d.rectangle([10, 23, 12, 23], fill=(30, 18, 14, 255))
        d.point((4, 23), fill=pal["glow"] + (255,))
        d.point((11, 23), fill=pal["glow"] + (255,))
        d.rectangle([3, 22, 5, 22], fill=shade(pal["hair"], 0.7) + (255,)) # brows
        d.rectangle([10, 22, 12, 22], fill=shade(pal["hair"], 0.7) + (255,))
        d.rectangle([6, 28, 9, 28], fill=(150, 44, 52, 255))               # lips
        d.point((2, 26), fill=(226, 150, 140, 255))
        d.point((13, 26), fill=(226, 150, 140, 255))
    # torso front 16x16 at (16,16)
    if kind == "doom":
        d.rectangle([16, 16, 31, 31], fill=pal["steel"] + (255,))
        d.rectangle([16, 16, 31, 19], fill=pal["green_dark"] + (255,))
        d.rectangle([16, 28, 31, 31], fill=pal["green"] + (255,))
        for px in range(16, 32):
            if rnd.random() < 0.4:
                d.point((px, 16 + rnd.randrange(4, 12)), fill=shade(pal["steel"], 0.85) + (255,))
        d.rectangle([22, 20, 25, 23], fill=pal["gold"] + (255,))           # medallion
        d.rectangle([23, 21, 24, 22], fill=pal["glow"] + (255,))
        d.line([16, 24, 22, 20], fill=pal["steel_dark"] + (255,))
        d.line([31, 24, 25, 20], fill=pal["steel_dark"] + (255,))
        for rx in (17, 30):
            for ry in (21, 26):
                d.point((rx, ry), fill=pal["gold"] + (255,))
    else:
        d.rectangle([16, 16, 31, 31], fill=pal["red"] + (255,))
        d.rectangle([16, 16, 19, 31], fill=pal["black"] + (255,))
        d.rectangle([28, 16, 31, 31], fill=pal["black"] + (255,))
        d.rectangle([20, 16, 27, 19], fill=pal["skin"] + (255,))           # neckline
        d.polygon([(20, 19), (27, 19), (23, 24)], fill=pal["skin"] + (255,))
        d.rectangle([22, 22, 25, 25], fill=pal["glow"] + (255,))           # hex core
        d.rectangle([23, 23, 24, 24], fill=(255, 200, 210, 255))
        d.line([20, 26, 27, 26], fill=pal["red_dark"] + (255,))
        d.line([20, 29, 27, 29], fill=pal["red_dark"] + (255,))
    # cape 16x16 at (32,16)
    base = pal["green"] if kind == "doom" else pal["red_dark"]
    d.rectangle([32, 16, 47, 31], fill=base + (255,))
    for px in range(32, 48):
        f = 0.8 + 0.35 * abs(math.sin((px - 32) / 15 * math.pi * 3))
        d.line([px, 16, px, 31], fill=shade(base, f) + (255,))
    d.rectangle([32, 16, 47, 17], fill=pal["gold" if kind == "doom" else "red"] + (255,))
    d.rectangle([32, 30, 47, 31], fill=pal["gold" if kind == "doom" else "red"] + (255,))
    # emblem: diamond
    cx, cy = 40, 23
    d.polygon([(cx, cy - 4), (cx + 3, cy), (cx, cy + 4), (cx - 3, cy)],
              fill=pal["gold" if kind == "doom" else "glow"] + (255,))
    d.point((cx, cy), fill=(20, 20, 20, 255))
    return img

# ---------------------------------------------------------------- animations
# track: bone -> [(time, [rx,ry,rz] deg, [tx,ty,tz] blocks), ...]
def K(t, rot=(0, 0, 0), pos=(0, 0, 0)):
    return [t, list(rot), list(pos)]

ANIMATIONS = {
    "doom": {
        "idle": {"length": 4.0, "loop": True, "tracks": {
            "__root": [K(0, pos=(0, 0, 0)), K(2, pos=(0, 0.015, 0)), K(4, pos=(0, 0, 0))],
            "torso": [K(0, (2, 0, 0)), K(2, (3.5, 0, 0)), K(4, (2, 0, 0))],
            "head": [K(0, (0, -14, 0)), K(1.4, (0, 10, 0)), K(2.6, (4, 16, 0)), K(4, (0, -14, 0))],
            "arm_l": [K(0, (0, 0, 6)), K(2, (-4, 0, 8)), K(4, (0, 0, 6))],
            "arm_r": [K(0, (0, 0, -6)), K(2, (-4, 0, -8)), K(4, (0, 0, -6))],
            "forearm_l": [K(0, (-8, 0, 0)), K(2, (-14, 0, 0)), K(4, (-8, 0, 0))],
            "forearm_r": [K(0, (-8, 0, 0)), K(2, (-14, 0, 0)), K(4, (-8, 0, 0))],
            "cape": [K(0, (4, 0, 0)), K(2, (9, 0, 2)), K(4, (4, 0, 0))],
            "cape2": [K(0, (3, 0, -2)), K(2, (10, 0, 3)), K(4, (3, 0, -2))],
        }},
        "walk": {"length": 1.0, "loop": True, "tracks": {
            "__root": [K(0, pos=(0, 0, 0)), K(0.25, pos=(0, 0.05, 0)), K(0.5, pos=(0, 0, 0)),
                       K(0.75, pos=(0, 0.05, 0)), K(1, pos=(0, 0, 0))],
            "hips": [K(0, (0, 6, 2)), K(0.5, (0, -6, -2)), K(1, (0, 6, 2))],
            "torso": [K(0, (6, -7, 0)), K(0.5, (6, 7, 0)), K(1, (6, -7, 0))],
            "arm_l": [K(0, (32, 0, 7)), K(0.5, (-32, 0, 7)), K(1, (32, 0, 7))],
            "arm_r": [K(0, (-32, 0, -7)), K(0.5, (32, 0, -7)), K(1, (-32, 0, -7))],
            "forearm_l": [K(0, (-18, 0, 0)), K(0.5, (-38, 0, 0)), K(1, (-18, 0, 0))],
            "forearm_r": [K(0, (-38, 0, 0)), K(0.5, (-18, 0, 0)), K(1, (-38, 0, 0))],
            "leg_l": [K(0, (-34, 0, 0)), K(0.5, (30, 0, 0)), K(1, (-34, 0, 0))],
            "leg_r": [K(0, (30, 0, 0)), K(0.5, (-34, 0, 0)), K(1, (30, 0, 0))],
            "shin_l": [K(0, (12, 0, 0)), K(0.25, (48, 0, 0)), K(0.5, (8, 0, 0)), K(1, (12, 0, 0))],
            "shin_r": [K(0, (8, 0, 0)), K(0.5, (12, 0, 0)), K(0.75, (48, 0, 0)), K(1, (8, 0, 0))],
            "cape": [K(0, (14, 0, 3)), K(0.5, (18, 0, -3)), K(1, (14, 0, 3))],
            "cape2": [K(0, (12, 0, -5)), K(0.5, (16, 0, 5)), K(1, (12, 0, -5))],
        }},
        "cast": {"length": 1.6, "loop": False, "tracks": {
            "torso": [K(0, (2, 0, 0)), K(0.5, (-6, -12, 0)), K(1.0, (8, 8, 0)), K(1.6, (2, 0, 0))],
            "head": [K(0, (0, 0, 0)), K(0.5, (-8, 0, 0)), K(1.0, (6, 0, 0)), K(1.6, (0, 0, 0))],
            "arm_l": [K(0, (0, 0, 6)), K(0.5, (-70, 0, 38)), K(1.0, (-96, 0, 14)), K(1.6, (0, 0, 6))],
            "arm_r": [K(0, (0, 0, -6)), K(0.5, (-70, 0, -38)), K(1.0, (-96, 0, -14)), K(1.6, (0, 0, -6))],
            "forearm_l": [K(0, (-8, 0, 0)), K(0.5, (-30, 0, 0)), K(1.0, (-6, 0, 0)), K(1.6, (-8, 0, 0))],
            "forearm_r": [K(0, (-8, 0, 0)), K(0.5, (-30, 0, 0)), K(1.0, (-6, 0, 0)), K(1.6, (-8, 0, 0))],
            "cape": [K(0, (4, 0, 0)), K(1.0, (26, 0, 0)), K(1.6, (4, 0, 0))],
            "cape2": [K(0, (3, 0, 0)), K(1.0, (30, 0, 0)), K(1.6, (3, 0, 0))],
        }},
        "slash": {"length": 1.1, "loop": False, "tracks": {
            "__root": [K(0), K(0.45, (0, -18, 0), (0, 0.04, 0.12)), K(1.1)],
            "torso": [K(0, (2, 0, 0)), K(0.3, (-4, 34, 0)), K(0.55, (12, -38, 0)), K(1.1, (2, 0, 0))],
            "arm_r": [K(0, (0, 0, -6)), K(0.3, (-150, 0, -30)), K(0.55, (-40, 0, 55)), K(1.1, (0, 0, -6))],
            "forearm_r": [K(0, (-8, 0, 0)), K(0.3, (-55, 0, 0)), K(0.55, (-4, 0, 0)), K(1.1, (-8, 0, 0))],
            "arm_l": [K(0, (0, 0, 6)), K(0.3, (30, 0, 22)), K(0.55, (-24, 0, 10)), K(1.1, (0, 0, 6))],
            "cape": [K(0, (4, 0, 0)), K(0.55, (20, 0, -14)), K(1.1, (4, 0, 0))],
            "cape2": [K(0, (3, 0, 0)), K(0.55, (26, 0, -20)), K(1.1, (3, 0, 0))],
        }},
        "slam": {"length": 1.8, "loop": False, "tracks": {
            "__root": [K(0), K(0.7, pos=(0, 0.22, 0)), K(1.0, pos=(0, -0.10, 0.18)), K(1.8)],
            "torso": [K(0, (2, 0, 0)), K(0.7, (-16, 0, 0)), K(1.0, (38, 0, 0)), K(1.8, (2, 0, 0))],
            "arm_l": [K(0, (0, 0, 6)), K(0.7, (-172, 0, 20)), K(1.0, (-18, 0, 10)), K(1.8, (0, 0, 6))],
            "arm_r": [K(0, (0, 0, -6)), K(0.7, (-172, 0, -20)), K(1.0, (-18, 0, -10)), K(1.8, (0, 0, -6))],
            "forearm_l": [K(0, (-8, 0, 0)), K(0.7, (-24, 0, 0)), K(1.0, (-2, 0, 0)), K(1.8, (-8, 0, 0))],
            "forearm_r": [K(0, (-8, 0, 0)), K(0.7, (-24, 0, 0)), K(1.0, (-2, 0, 0)), K(1.8, (-8, 0, 0))],
            "leg_l": [K(0), K(0.7, (14, 0, 0)), K(1.0, (-22, 0, 0)), K(1.8)],
            "leg_r": [K(0), K(0.7, (-10, 0, 0)), K(1.0, (16, 0, 0)), K(1.8)],
            "cape": [K(0, (4, 0, 0)), K(0.7, (34, 0, 0)), K(1.0, (-8, 0, 0)), K(1.8, (4, 0, 0))],
            "cape2": [K(0, (3, 0, 0)), K(0.7, (42, 0, 0)), K(1.0, (-14, 0, 0)), K(1.8, (3, 0, 0))],
        }},
        "revive": {"length": 3.2, "loop": False, "tracks": {
            "__root": [K(0), K(1.2, pos=(0, -0.34, 0)), K(2.4, pos=(0, -0.34, 0)), K(3.2)],
            "leg_l": [K(0), K(1.2, (-78, 0, 0)), K(2.4, (-78, 0, 0)), K(3.2)],
            "shin_l": [K(0), K(1.2, (96, 0, 0)), K(2.4, (96, 0, 0)), K(3.2)],
            "leg_r": [K(0), K(1.2, (26, 0, 0)), K(2.4, (26, 0, 0)), K(3.2)],
            "shin_r": [K(0), K(1.2, (70, 0, 0)), K(2.4, (70, 0, 0)), K(3.2)],
            "torso": [K(0, (2, 0, 0)), K(1.2, (26, 0, 0)), K(2.0, (10, 0, 0)), K(3.2, (2, 0, 0))],
            "head": [K(0), K(1.2, (22, 0, 0)), K(2.0, (-14, 0, 0)), K(3.2)],
            "arm_r": [K(0, (0, 0, -6)), K(1.2, (-30, 0, -10)), K(2.0, (-128, 0, -16)), K(3.2, (0, 0, -6))],
            "forearm_r": [K(0, (-8, 0, 0)), K(2.0, (-18, 0, 0)), K(3.2, (-8, 0, 0))],
            "arm_l": [K(0, (0, 0, 6)), K(1.2, (24, 0, 12)), K(3.2, (0, 0, 6))],
            "cape": [K(0, (4, 0, 0)), K(1.2, (18, 0, 0)), K(3.2, (4, 0, 0))],
            "cape2": [K(0, (3, 0, 0)), K(1.2, (30, 0, 0)), K(3.2, (3, 0, 0))],
        }},
        "spawn": {"length": 2.0, "loop": False, "tracks": {
            "__root": [K(0, (0, 180, 0), (0, -0.5, 0)), K(1.2, (0, 20, 0), (0, 0.1, 0)), K(2.0)],
            "arm_l": [K(0, (0, 0, 70)), K(1.2, (-40, 0, 55)), K(2.0, (0, 0, 6))],
            "arm_r": [K(0, (0, 0, -70)), K(1.2, (-40, 0, -55)), K(2.0, (0, 0, -6))],
            "head": [K(0, (26, 0, 0)), K(1.2, (-10, 0, 0)), K(2.0)],
            "cape": [K(0, (48, 0, 0)), K(2.0, (4, 0, 0))],
            "cape2": [K(0, (60, 0, 0)), K(2.0, (3, 0, 0))],
        }},
        "death": {"length": 2.2, "loop": False, "tracks": {
            "__root": [K(0), K(0.8, pos=(0, 0.06, -0.1)), K(1.6, (-84, 0, 0), (0, -0.82, -0.35)), K(2.2, (-88, 0, 0), (0, -0.86, -0.38))],
            "arm_l": [K(0, (0, 0, 6)), K(1.0, (-120, 0, 60)), K(2.2, (-160, 0, 80))],
            "arm_r": [K(0, (0, 0, -6)), K(1.0, (-90, 0, -70)), K(2.2, (-140, 0, -85))],
            "head": [K(0), K(1.2, (-30, 24, 0)), K(2.2, (-36, 30, 0))],
            "cape": [K(0, (4, 0, 0)), K(2.2, (70, 0, 0))],
            "cape2": [K(0, (3, 0, 0)), K(2.2, (84, 0, 0))],
        }},
    },
    "wanda": {
        "idle": {"length": 3.6, "loop": True, "tracks": {
            "__root": [K(0, pos=(0, 0.16, 0)), K(1.8, pos=(0, 0.30, 0)), K(3.6, pos=(0, 0.16, 0))],
            "torso": [K(0, (-3, 0, 2)), K(1.8, (-5, 0, -2)), K(3.6, (-3, 0, 2))],
            "head": [K(0, (0, -10, 4)), K(1.8, (0, 10, -4)), K(3.6, (0, -10, 4))],
            "arm_l": [K(0, (-16, 0, 34)), K(1.8, (-26, 0, 44)), K(3.6, (-16, 0, 34))],
            "arm_r": [K(0, (-16, 0, -34)), K(1.8, (-26, 0, -44)), K(3.6, (-16, 0, -34))],
            "forearm_l": [K(0, (-34, 0, 0)), K(1.8, (-52, 0, 0)), K(3.6, (-34, 0, 0))],
            "forearm_r": [K(0, (-52, 0, 0)), K(1.8, (-34, 0, 0)), K(3.6, (-52, 0, 0))],
            "leg_l": [K(0, (8, 0, 3)), K(1.8, (14, 0, 5)), K(3.6, (8, 0, 3))],
            "leg_r": [K(0, (-6, 0, -3)), K(1.8, (-12, 0, -5)), K(3.6, (-6, 0, -3))],
            "shin_l": [K(0, (18, 0, 0)), K(1.8, (28, 0, 0)), K(3.6, (18, 0, 0))],
            "shin_r": [K(0, (24, 0, 0)), K(1.8, (14, 0, 0)), K(3.6, (24, 0, 0))],
            "cape": [K(0, (10, 0, 3)), K(1.8, (18, 0, -3)), K(3.6, (10, 0, 3))],
            "cape2": [K(0, (14, 0, -5)), K(1.8, (24, 0, 5)), K(3.6, (14, 0, -5))],
        }},
        "walk": {"length": 1.2, "loop": True, "tracks": {
            "__root": [K(0, (10, 0, 0), (0, 0.22, 0)), K(0.6, (13, 0, 0), (0, 0.34, 0)), K(1.2, (10, 0, 0), (0, 0.22, 0))],
            "arm_l": [K(0, (24, 0, 30)), K(0.6, (-30, 0, 36)), K(1.2, (24, 0, 30))],
            "arm_r": [K(0, (-30, 0, -36)), K(0.6, (24, 0, -30)), K(1.2, (-30, 0, -36))],
            "forearm_l": [K(0, (-44, 0, 0)), K(0.6, (-20, 0, 0)), K(1.2, (-44, 0, 0))],
            "forearm_r": [K(0, (-20, 0, 0)), K(0.6, (-44, 0, 0)), K(1.2, (-20, 0, 0))],
            "leg_l": [K(0, (18, 0, 2)), K(0.6, (30, 0, 4)), K(1.2, (18, 0, 2))],
            "leg_r": [K(0, (28, 0, -4)), K(0.6, (14, 0, -2)), K(1.2, (28, 0, -4))],
            "cape": [K(0, (26, 0, 4)), K(0.6, (34, 0, -4)), K(1.2, (26, 0, 4))],
            "cape2": [K(0, (32, 0, -7)), K(0.6, (42, 0, 7)), K(1.2, (32, 0, -7))],
        }},
        "cast": {"length": 1.5, "loop": False, "tracks": {
            "__root": [K(0, pos=(0, 0.2, 0)), K(0.6, pos=(0, 0.34, -0.08)), K(1.0, pos=(0, 0.26, 0.14)), K(1.5, pos=(0, 0.2, 0))],
            "torso": [K(0, (-3, 0, 0)), K(0.6, (-12, 0, 0)), K(1.0, (10, 0, 0)), K(1.5, (-3, 0, 0))],
            "arm_l": [K(0, (-16, 0, 34)), K(0.6, (-58, 0, 52)), K(1.0, (-98, 0, 12)), K(1.5, (-16, 0, 34))],
            "arm_r": [K(0, (-16, 0, -34)), K(0.6, (-58, 0, -52)), K(1.0, (-98, 0, -12)), K(1.5, (-16, 0, -34))],
            "forearm_l": [K(0, (-34, 0, 0)), K(0.6, (-64, 0, 0)), K(1.0, (-4, 0, 0)), K(1.5, (-34, 0, 0))],
            "forearm_r": [K(0, (-34, 0, 0)), K(0.6, (-64, 0, 0)), K(1.0, (-4, 0, 0)), K(1.5, (-34, 0, 0))],
            "head": [K(0), K(0.6, (-12, 0, 0)), K(1.0, (8, 0, 0)), K(1.5)],
            "cape": [K(0, (12, 0, 0)), K(1.0, (38, 0, 0)), K(1.5, (12, 0, 0))],
            "cape2": [K(0, (16, 0, 0)), K(1.0, (48, 0, 0)), K(1.5, (16, 0, 0))],
        }},
        "chaos": {"length": 2.0, "loop": True, "tracks": {
            "__root": [K(0, (0, 0, 0), (0, 0.24, 0)), K(1.0, (0, 14, 0), (0, 0.38, 0)), K(2.0, (0, 0, 0), (0, 0.24, 0))],
            "torso": [K(0, (-4, -16, 4)), K(1.0, (-4, 16, -4)), K(2.0, (-4, -16, 4))],
            "arm_l": [K(0, (-120, 0, 30)), K(0.5, (-40, 0, 64)), K(1.0, (-120, 0, 30)), K(1.5, (-40, 0, 64)), K(2.0, (-120, 0, 30))],
            "arm_r": [K(0, (-40, 0, -64)), K(0.5, (-120, 0, -30)), K(1.0, (-40, 0, -64)), K(1.5, (-120, 0, -30)), K(2.0, (-40, 0, -64))],
            "forearm_l": [K(0, (-20, 0, 0)), K(0.5, (-78, 0, 0)), K(1.0, (-20, 0, 0)), K(1.5, (-78, 0, 0)), K(2.0, (-20, 0, 0))],
            "forearm_r": [K(0, (-78, 0, 0)), K(0.5, (-20, 0, 0)), K(1.0, (-78, 0, 0)), K(1.5, (-20, 0, 0)), K(2.0, (-78, 0, 0))],
            "head": [K(0, (-8, -18, 0)), K(1.0, (-8, 18, 0)), K(2.0, (-8, -18, 0))],
            "cape": [K(0, (18, 0, 8)), K(1.0, (26, 0, -8)), K(2.0, (18, 0, 8))],
            "cape2": [K(0, (24, 0, -12)), K(1.0, (36, 0, 12)), K(2.0, (24, 0, -12))],
        }},
        "grab": {"length": 1.8, "loop": False, "tracks": {
            "__root": [K(0, pos=(0, 0.2, 0)), K(0.8, pos=(0, 0.42, 0)), K(1.8, pos=(0, 0.2, 0))],
            "arm_r": [K(0, (-16, 0, -34)), K(0.8, (-168, 0, -12)), K(1.2, (-150, 0, -20)), K(1.8, (-16, 0, -34))],
            "forearm_r": [K(0, (-34, 0, 0)), K(0.8, (-16, 0, 0)), K(1.2, (-58, 0, 0)), K(1.8, (-34, 0, 0))],
            "arm_l": [K(0, (-16, 0, 34)), K(0.8, (18, 0, 48)), K(1.8, (-16, 0, 34))],
            "torso": [K(0, (-3, 0, 0)), K(0.8, (-14, -14, -6)), K(1.8, (-3, 0, 0))],
            "head": [K(0), K(0.8, (-18, -10, 0)), K(1.8)],
            "cape": [K(0, (12, 0, 0)), K(0.8, (30, 0, 0)), K(1.8, (12, 0, 0))],
            "cape2": [K(0, (16, 0, 0)), K(0.8, (40, 0, 0)), K(1.8, (16, 0, 0))],
        }},
        "rift": {"length": 1.4, "loop": False, "tracks": {
            "__root": [K(0, (0, 0, 0), (0, 0.2, 0)), K(0.7, (0, 360, 0), (0, 0.5, 0)), K(1.4, (0, 720, 0), (0, 0.2, 0))],
            "arm_l": [K(0, (-16, 0, 34)), K(0.7, (-90, 0, 84)), K(1.4, (-16, 0, 34))],
            "arm_r": [K(0, (-16, 0, -34)), K(0.7, (-90, 0, -84)), K(1.4, (-16, 0, -34))],
            "cape": [K(0, (12, 0, 0)), K(0.7, (44, 0, 0)), K(1.4, (12, 0, 0))],
            "cape2": [K(0, (16, 0, 0)), K(0.7, (58, 0, 0)), K(1.4, (16, 0, 0))],
        }},
        "hex": {"length": 2.4, "loop": False, "tracks": {
            "__root": [K(0, pos=(0, 0.2, 0)), K(1.2, pos=(0, 0.55, 0)), K(2.4, pos=(0, 0.2, 0))],
            "arm_l": [K(0, (-16, 0, 34)), K(1.2, (-160, 0, 58)), K(2.4, (-16, 0, 34))],
            "arm_r": [K(0, (-16, 0, -34)), K(1.2, (-160, 0, -58)), K(2.4, (-16, 0, -34))],
            "forearm_l": [K(0, (-34, 0, 0)), K(1.2, (-30, 0, 0)), K(2.4, (-34, 0, 0))],
            "forearm_r": [K(0, (-34, 0, 0)), K(1.2, (-30, 0, 0)), K(2.4, (-34, 0, 0))],
            "torso": [K(0, (-3, 0, 0)), K(1.2, (-18, 0, 0)), K(2.4, (-3, 0, 0))],
            "head": [K(0), K(1.2, (-24, 0, 0)), K(2.4)],
            "leg_l": [K(0, (8, 0, 3)), K(1.2, (26, 0, 10)), K(2.4, (8, 0, 3))],
            "leg_r": [K(0, (-6, 0, -3)), K(1.2, (18, 0, -10)), K(2.4, (-6, 0, -3))],
            "cape": [K(0, (12, 0, 0)), K(1.2, (40, 0, 0)), K(2.4, (12, 0, 0))],
            "cape2": [K(0, (16, 0, 0)), K(1.2, (54, 0, 0)), K(2.4, (16, 0, 0))],
        }},
        "spawn": {"length": 2.0, "loop": False, "tracks": {
            "__root": [K(0, (0, 0, 0), (0, -0.4, 0)), K(1.2, (0, 0, 0), (0, 0.45, 0)), K(2.0, (0, 0, 0), (0, 0.2, 0))],
            "arm_l": [K(0, (30, 0, 70)), K(1.2, (-70, 0, 60)), K(2.0, (-16, 0, 34))],
            "arm_r": [K(0, (30, 0, -70)), K(1.2, (-70, 0, -60)), K(2.0, (-16, 0, -34))],
            "head": [K(0, (30, 0, 0)), K(1.2, (-14, 0, 0)), K(2.0)],
            "cape": [K(0, (52, 0, 0)), K(2.0, (12, 0, 0))],
            "cape2": [K(0, (64, 0, 0)), K(2.0, (16, 0, 0))],
        }},
        "death": {"length": 2.2, "loop": False, "tracks": {
            "__root": [K(0, pos=(0, 0.3, 0)), K(0.9, pos=(0, 0.55, -0.1)), K(1.8, (-80, 0, 0), (0, -0.62, -0.3)), K(2.2, (-86, 0, 0), (0, -0.68, -0.34))],
            "arm_l": [K(0, (-16, 0, 34)), K(1.2, (-140, 0, 70)), K(2.2, (-170, 0, 84))],
            "arm_r": [K(0, (-16, 0, -34)), K(1.2, (-110, 0, -76)), K(2.2, (-150, 0, -88))],
            "head": [K(0), K(1.4, (-32, 26, 0)), K(2.2, (-38, 32, 0))],
            "cape": [K(0, (12, 0, 0)), K(2.2, (74, 0, 0))],
            "cape2": [K(0, (16, 0, 0)), K(2.2, (88, 0, 0))],
        }},
    },
}
# aliases so combat code can ask for generic names
ALIASES = {"hover": "idle", "attack": "cast", "prahar": "slam",
           "telekinesis": "grab", "orbital": "hex", "wave": "cast"}

CHARACTERS = {"doom": doom_geometry, "wanda": wanda_geometry}

# ---------------------------------------------------------------- writers
def write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    mode = "wb" if isinstance(data, bytes) else "w"
    with open(path, mode) as f:
        f.write(data)

def bone_model_json(kind, bone, cuboids):
    elements = []
    for c in cuboids:
        faces = {}
        for face in ("north", "south", "east", "west", "up", "down"):
            mat = c["faces"].get(face, c["mat"])
            faces[face] = {"uv": uv_for(mat), "texture": "#0"}
        elements.append({
            "from": [round(8 + 16 * v, 3) for v in c["from"]],
            "to": [round(8 + 16 * v, 3) for v in c["to"]],
            "faces": faces,
        })
    return {"textures": {"0": f"drdoom:entity/{kind}", "particle": f"drdoom:entity/{kind}"},
            "elements": elements}

def item_definition(kind):
    cases = [{"when": bone,
              "model": {"type": "minecraft:model", "model": f"drdoom:{kind}/{bone}"}}
             for bone in BONES]
    return {"model": {"type": "minecraft:select",
                      "property": "minecraft:custom_model_data",
                      "cases": cases,
                      "fallback": {"type": "minecraft:model",
                                   "model": f"drdoom:{kind}/hips"}}}

def bbmodel(kind, geometry):
    # Blockbench generic model: groups=bones, cubes in 16ths, animations.
    uuids = {}
    def uid(s):
        return hashlib.md5(f"{kind}:{s}".encode()).hexdigest()
    outliner, elements = [], []
    # absolute pivot positions
    abs_pivot = {}
    for bone in BONES:
        parent, off = SKELETON[bone]
        base = abs_pivot[parent] if parent else (0, 0, 0)
        abs_pivot[bone] = tuple(base[i] + off[i] for i in range(3))
    groups = {}
    for bone in BONES:
        groups[bone] = {"name": bone, "origin": [round(v * 16, 2) for v in abs_pivot[bone]],
                        "uuid": uid("group:" + bone), "children": []}
    for bone in BONES:
        parent, _ = SKELETON[bone]
        if parent:
            groups[parent]["children"].append(groups[bone])
        else:
            outliner.append(groups[bone])
    for bone in BONES:
        piv = abs_pivot[bone]
        for i, c in enumerate(geometry[bone]):
            eu = uid(f"cube:{bone}:{i}")
            elements.append({
                "name": f"{bone}_{i}", "box_uv": False, "rescale": False,
                "locked": False, "render_order": "default", "allow_mirror_modeling": True,
                "from": [round((piv[j] + c["from"][j]) * 16, 2) for j in range(3)],
                "to": [round((piv[j] + c["to"][j]) * 16, 2) for j in range(3)],
                "autouv": 0, "color": 0, "origin": [round(v * 16, 2) for v in piv],
                "faces": {f: {"uv": [u * 4 for u in uv_for(c["faces"].get(f, c["mat"]))],
                              "texture": 0}
                          for f in ("north", "south", "east", "west", "up", "down")},
                "type": "cube", "uuid": eu})
            groups[bone]["children"].append(eu)
    animations = []
    for name, anim in ANIMATIONS[kind].items():
        animators = {}
        for bone, keys in anim["tracks"].items():
            if bone == "__root":
                continue
            kfs = []
            for t, rot, pos in keys:
                kfs.append({"channel": "rotation", "data_points": [
                    {"x": str(rot[0]), "y": str(rot[1]), "z": str(rot[2])}],
                    "uuid": uid(f"kf:{name}:{bone}:{t}:r"), "time": t,
                    "color": -1, "interpolation": "catmullrom"})
                if any(pos):
                    kfs.append({"channel": "position", "data_points": [
                        {"x": str(pos[0] * 16), "y": str(pos[1] * 16), "z": str(pos[2] * 16)}],
                        "uuid": uid(f"kf:{name}:{bone}:{t}:p"), "time": t,
                        "color": -1, "interpolation": "catmullrom"})
            animators[uid("group:" + bone)] = {"name": bone, "type": "bone", "keyframes": kfs}
        animations.append({"uuid": uid("anim:" + name), "name": name,
                           "loop": "loop" if anim["loop"] else "once",
                           "override": False, "length": anim["length"],
                           "snapping": 20, "selected": False, "anim_time_update": "",
                           "blend_weight": "", "start_delay": "", "loop_delay": "",
                           "animators": animators})
    tex = make_texture(kind)
    buf = io.BytesIO(); tex.save(buf, "PNG")
    import base64
    return {
        "meta": {"format_version": "4.10", "model_format": "generic", "box_uv": False},
        "name": kind, "model_identifier": f"drdoom_{kind}",
        "parent": "", "ambientocclusion": True, "front_gui_light": False,
        "visible_box": [2, 3, 2], "variable_placeholders": "",
        "resolution": {"width": 64, "height": 64},
        "elements": elements, "outliner": outliner,
        "textures": [{"path": "", "name": f"{kind}.png", "folder": "entity",
                      "namespace": "drdoom", "id": "0", "group": "",
                      "width": 64, "height": 64, "uv_width": 64, "uv_height": 64,
                      "particle": False, "use_as_default": True, "layers_enabled": False,
                      "sync_to_project": "", "render_mode": "default",
                      "render_sides": "auto", "frame_time": 1, "frame_order_type": "loop",
                      "frame_order": "", "frame_interpolate": False,
                      "visible": True, "mode": "bitmap", "saved": True,
                      "uuid": uid("texture"), "relative_path": f"../textures/entity/{kind}.png",
                      "source": "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode()}],
        "animations": animations,
    }

def main():
    pack_files = {}
    # pack_format 34 + supported_formats wide range, same proven shape as
    # other model plugins on this version; item definitions need >=46
    # semantics which the client reads regardless of the declared floor.
    pack_files["pack.mcmeta"] = json.dumps({"pack": {
        "pack_format": 46,
        "supported_formats": {"min_inclusive": 34, "max_inclusive": 999},
        "description": "One For All SMP - Dr Doom & Wanda animated models"}}, indent=2)
    for kind, geo_fn in CHARACTERS.items():
        geometry = geo_fn()
        tex = make_texture(kind)
        buf = io.BytesIO(); tex.save(buf, "PNG")
        pack_files[f"assets/drdoom/textures/entity/{kind}.png"] = buf.getvalue()
        pack_files[f"assets/drdoom/items/{kind}.json"] = json.dumps(item_definition(kind))
        for bone in BONES:
            pack_files[f"assets/drdoom/models/{kind}/{bone}.json"] = json.dumps(
                bone_model_json(kind, bone, geometry[bone]))
        runtime = {
            "kind": kind,
            "itemModel": f"drdoom:{kind}",
            "bones": {b: {"parent": SKELETON[b][0], "pivot": list(SKELETON[b][1])}
                      for b in BONES},
            "animations": ANIMATIONS[kind],
            "aliases": ALIASES,
        }
        write(os.path.join(RES, f"animations/{kind}.json"), json.dumps(runtime))
        write(os.path.join(ROOT, f"models/{kind}.bbmodel"),
              json.dumps(bbmodel(kind, geometry), indent=1))
        print(kind, "bones", len(BONES), "cuboids",
              sum(len(v) for v in geometry.values()),
              "animations", ", ".join(ANIMATIONS[kind]))
    for rel, data in pack_files.items():
        write(os.path.join(PACK, rel), data)
    zip_path = os.path.expanduser("~/workspace/your_files/drdoom-resourcepack.zip")
    os.makedirs(os.path.dirname(zip_path), exist_ok=True)
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for rel in sorted(pack_files):
            info = zipfile.ZipInfo(rel, date_time=(2026, 12, 25, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, pack_files[rel])
    sha1 = hashlib.sha1(open(zip_path, "rb").read()).hexdigest()
    write(zip_path + ".sha1", sha1 + "\n")
    print("pack", zip_path, os.path.getsize(zip_path), "bytes sha1", sha1)

if __name__ == "__main__":
    main()
