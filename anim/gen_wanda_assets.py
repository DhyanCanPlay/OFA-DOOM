#!/usr/bin/env python3
"""Generate Wanda Maximoff articulated slim-skin rig, 3D Fabric-mod accessories,
and ScarletPalette pixel-art VFX assets for DrDoom Paper plugin.

Preserves Dr. Doom assets untouched. Outputs directly into:
  src/main/resources/resourcepack/assets/drdoom/
"""
import json, math, os, random
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "anim", "wanda_src")
PACK = os.path.join(ROOT, "src", "main", "resources", "resourcepack")
ASSETS = os.path.join(PACK, "assets", "drdoom")

# Exact ScarletPalette colors extracted from the-scarlet-witch-mod-v2-fabric.jar
PAL = {
    "CORE":           (0xFF, 0xE6, 0xEC),
    "PINK":           (0xFF, 0x8C, 0xAE),
    "BRIGHT_SCARLET": (0xFF, 0x33, 0x55),
    "SCARLET":        (0xE0, 0x14, 0x3C),
    "CRIMSON":        (0xA5, 0x0C, 0x2C),
    "WINE":           (0x5C, 0x07, 0x17),
    "SHADOW":         (0x1C, 0x03, 0x07),
    "GLASS":          (0xFF, 0x1A, 0x26),
}

def rgba(name, a=255):
    return PAL[name] + (a,)

def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, separators=(",", ":"))

def write_png(path, img):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, "PNG")

def write_mcmeta(png_path, frametime=2, interpolate=False):
    write_json(png_path + ".mcmeta", {
        "animation": {
            "frametime": frametime,
            "interpolate": interpolate,
        }
    })

# ------------------------------------------------------------------
# 1. Copy Wanda's exact current 64x64 slim skin + Fabric tiara & cloak
# ------------------------------------------------------------------
def stage_base_textures():
    tex_dir = os.path.join(ASSETS, "textures", "item")
    os.makedirs(tex_dir, exist_ok=True)
    for src_name, dst_name in [
        ("wanda_skin.png", "wanda_skin.png"),
        ("wanda_tiara.png", "wanda_tiara.png"),
        ("wanda_cloak.png", "wanda_cloak.png"),
    ]:
        img = Image.open(os.path.join(SRC, src_name)).convert("RGBA")
        write_png(os.path.join(tex_dir, dst_name), img)
    # Also ensure pack.mcmeta uses MC 1.21.9+ / 26.4 min_format/max_format (no red warning)
    write_json(os.path.join(PACK, "pack.mcmeta"), {
        "pack": {
            "min_format": 65,
            "max_format": 999,
            "description": "One For All SMP - Dr Doom & Wanda animated models",
        }
    })
    # Also stitch entity/ into blocks & items atlases so untouched Doom models render cleanly too
    for atlas in ("blocks.json", "items.json"):
        write_json(os.path.join(PACK, "assets", "minecraft", "atlases", atlas), {
            "sources": [
                {"type": "directory", "source": "entity", "prefix": "entity/"},
                {"type": "directory", "source": "item",   "prefix": "item/"},
            ]
        })
    return Image.open(os.path.join(SRC, "wanda_skin.png")).convert("RGBA")

# ------------------------------------------------------------------
# 2. Build 1:1 Minecraft Slim Player (Alex) limb models from wanda_skin.png
#    ItemDisplay coords: pivot at [8, 8, 8], 1 unit = 1 skin pixel (1/16 block)
#    front = +Z (south), back = -Z (north), player's left = +X (east), right = -X (west)
# ------------------------------------------------------------------
def region_has_alpha(img, u0, v0, u1, v1):
    for y in range(int(v0), int(v1)):
        for x in range(int(u0), int(u1)):
            if img.getpixel((x, y))[3] > 10:
                return True
    return False

def uv64(u0, v0, u1, v1):
    return [round(u0 / 4.0, 4), round(v0 / 4.0, 4), round(u1 / 4.0, 4), round(v1 / 4.0, 4)]

def skin_box_element(x0, y0, z0, x1, y1, z1, tx, ty, w, h, d, skin_img=None, skip_empty=False):
    """Build a Minecraft player skin box centered around item pivot [8,8,8]."""
    raw_faces = {
        "up":    (tx + d,         ty,     tx + d + w,         ty + d),
        "down":  (tx + d + w,     ty,     tx + d + 2 * w,     ty + d),
        "west":  (tx,             ty + d, tx + d,             ty + d + h),
        "south": (tx + d,         ty + d, tx + d + w,         ty + d + h),
        "east":  (tx + d + w,     ty + d, tx + 2 * d + w,     ty + d + h),
        "north": (tx + 2 * d + w, ty + d, tx + 2 * d + 2 * w, ty + d + h),
    }
    faces = {}
    for fname, (u0, v0, u1, v1) in raw_faces.items():
        if skip_empty and skin_img is not None and not region_has_alpha(skin_img, u0, v0, u1, v1):
            continue
        faces[fname] = {"uv": uv64(u0, v0, u1, v1), "texture": "#0"}
    if not faces:
        return None
    return {
        "from": [round(8.0 + x0, 4), round(8.0 + y0, 4), round(8.0 + z0, 4)],
        "to":   [round(8.0 + x1, 4), round(8.0 + y1, 4), round(8.0 + z1, 4)],
        "faces": faces,
    }

def build_limb_model(skin_img, base_box, base_uv, over_box, over_uv, dims):
    w, h, d = dims
    elems = []
    b = skin_box_element(*base_box, base_uv[0], base_uv[1], w, h, d)
    if b:
        elems.append(b)
    o = skin_box_element(*over_box, over_uv[0], over_uv[1], w, h, d, skin_img=skin_img, skip_empty=True)
    if o:
        elems.append(o)
    return {
        "textures": {"0": "drdoom:item/wanda_skin", "particle": "drdoom:item/wanda_skin"},
        "elements": elems,
    }

def build_slim_player_models(skin_img):
    out_dir = os.path.join(ASSETS, "models", "wanda")
    os.makedirs(out_dir, exist_ok=True)
    specs = {
        # Head: pivot at neck (y=0..8)
        "head":  ((-4, 0, -4, 4, 8, 4),     (0, 0),   (-4.5, -0.5, -4.5, 4.5, 8.5, 4.5),     (32, 0),  (8, 8, 8)),
        # Body: pivot at neck (y=-12..0)
        "body":  ((-4, -12, -2, 4, 0, 2),   (16, 16), (-4.25, -12.25, -2.25, 4.25, 0.25, 2.25), (16, 32), (8, 12, 4)),
        # Slim left arm (+X): 3px wide, pivot at shoulder (x=+5, y=21.5), box x=[-1..2], y=[-10..2]
        "arm_l": ((-1, -10, -2, 2, 2, 2),   (32, 48), (-1.25, -10.25, -2.25, 2.25, 2.25, 2.25), (48, 48), (3, 12, 4)),
        # Slim right arm (-X): 3px wide, pivot at shoulder (x=-5, y=21.5), box x=[-2..1], y=[-10..2]
        "arm_r": ((-2, -10, -2, 1, 2, 2),   (40, 16), (-2.25, -10.25, -2.25, 1.25, 2.25, 2.25), (40, 32), (3, 12, 4)),
        # Left leg (+X): pivot at hip (y=12), box y=[-12..0]
        "leg_l": ((-2, -12, -2, 2, 0, 2),   (16, 48), (-2.25, -12.25, -2.25, 2.25, 0.25, 2.25), (0, 48),  (4, 12, 4)),
        # Right leg (-X): pivot at hip (y=12), box y=[-12..0]
        "leg_r": ((-2, -12, -2, 2, 0, 2),   (0, 16),  (-2.25, -12.25, -2.25, 2.25, 0.25, 2.25), (0, 32),  (4, 12, 4)),
    }
    for name, (bb, buv, ob, ouv, dims) in specs.items():
        write_json(os.path.join(out_dir, f"{name}.json"),
                   build_limb_model(skin_img, bb, buv, ob, ouv, dims))

# ------------------------------------------------------------------
# 3. Glowing crimson eyes aligned pixel-perfectly to Wanda's face
#    Face is y=[8..16], x=[4..12], z=12.0. Eye pixels on skin:
#    y=13..14 (from top of 8px face: rows 5..6 -> item y=9..11),
#    x=9..10 (cols 1..2 -> item x=5..7) & x=13..14 (cols 5..6 -> item x=9..11).
# ------------------------------------------------------------------
def build_eyes_assets():
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    # 4x4 bright crimson eye glow texture (core center, scarlet outer)
    for y in range(16):
        for x in range(16):
            dist = math.hypot((x - 7.5) / 7.5, (y - 7.5) / 7.5)
            if dist < 0.48:
                d.point((x, y), fill=rgba("CORE", 255))
            elif dist < 0.78:
                d.point((x, y), fill=rgba("BRIGHT_SCARLET", 245))
            elif dist < 1.05:
                d.point((x, y), fill=rgba("SCARLET", 210))
            else:
                d.point((x, y), fill=rgba("CRIMSON", 120))
    write_png(os.path.join(ASSETS, "textures", "item", "wanda_eyes.png"), img)
    z0, z1 = 12.04, 12.14
    face_uv = {"south": {"uv": [0, 0, 16, 16], "texture": "#0"}}
    model = {
        "textures": {"0": "drdoom:item/wanda_eyes", "particle": "drdoom:item/wanda_eyes"},
        "elements": [
            # Right eye (viewer's left)
            {"from": [5.0, 9.0, z0], "to": [7.0, 11.0, z1], "shade": False, "faces": face_uv},
            # Left eye (viewer's right)
            {"from": [9.0, 9.0, z0], "to": [11.0, 11.0, z1], "shade": False, "faces": face_uv},
        ],
    }
    write_json(os.path.join(ASSETS, "models", "wanda", "eyes.json"), model)

# ------------------------------------------------------------------
# 4. 3D Witch Tiara from Fabric mod (front voxel-extruded crest + sculpted side wings)
# ------------------------------------------------------------------
def build_tiara_model():
    tiara_img = Image.open(os.path.join(SRC, "wanda_tiara.png")).convert("RGBA")
    tw, th = tiara_img.size  # 20x20
    # Map 20x20 tiara across width 9.4 px (x = 3.3..12.7) and height 9.4 px
    # y_top = 18.0 aligns row 8 (brow band) at y=13.8..14.2, row 10 (V-dip) at y=12.8..13.3,
    # row 17 (cheek guards) beside eyes at y=9.5..10.0, and row 2 (peaks) rising to y=17.1!
    scale = 9.4 / tw
    x_origin = 8.0 - (tw * scale) / 2.0
    y_top = 18.0
    z_front_0 = 12.22
    z_front_1 = 12.78

    elements = []
    # Merge horizontal runs of opaque pixels into crisp 3D bars
    for py in range(th):
        px = 0
        while px < tw:
            if tiara_img.getpixel((px, py))[3] <= 20:
                px += 1
                continue
            start = px
            while px < tw and tiara_img.getpixel((px, py))[3] > 20:
                px += 1
            end = px
            u0 = round(start * 16.0 / tw, 4)
            u1 = round(end * 16.0 / tw, 4)
            v0 = round(py * 16.0 / th, 4)
            v1 = round((py + 1) * 16.0 / th, 4)
            # Item X runs left(-X)->right(+X), south face matches u0->u1
            fx0 = round(x_origin + start * scale, 4)
            fx1 = round(x_origin + end * scale, 4)
            fy1 = round(y_top - py * scale, 4)
            fy0 = round(y_top - (py + 1) * scale, 4)
            # Small curvature wrap near outer temples
            mid_u = (start + end) * 0.5 / tw
            edge = abs(mid_u - 0.5) * 2.0
            z_push = -0.30 * max(0.0, edge - 0.65)
            elements.append({
                "from": [fx0, fy0, round(z_front_0 + z_push, 4)],
                "to":   [fx1, fy1, round(z_front_1 + z_push, 4)],
                "faces": {
                    "south": {"uv": [u0, v0, u1, v1], "texture": "#0"},
                    "north": {"uv": [u1, v0, u0, v1], "texture": "#0"},
                    "east":  {"uv": [max(u0, u1 - 0.8), v0, u1, v1], "texture": "#0"},
                    "west":  {"uv": [u0, v0, min(u1, u0 + 0.8), v1], "texture": "#0"},
                    "up":    {"uv": [u0, v0, u1, v1], "texture": "#0"},
                    "down":  {"uv": [u0, v0, u1, v1], "texture": "#0"},
                },
            })

    # Add sculpted 3D temple side wings matching Fabric's witch_tiara_worn_sides.json
    # Head sides sit at x = 3.5..12.5, temples wrap back from z = 12.5 to z = 9.4
    side_uv = [13.6, 7.68, 14.56, 12.48]
    side_faces = {f: {"uv": side_uv, "texture": "#0"}
                  for f in ("north", "south", "east", "west", "up", "down")}
    # (y0, y1, back_depth_from_front) aligned to y_top = 18.0 tiara silhouette
    wing_strips = [
        (9.8,  10.4, 0.9),
        (10.4, 11.2, 1.3),
        (11.2, 12.4, 1.8),
        (12.4, 13.7, 2.3),
        (13.7, 15.1, 2.9),
        (15.1, 16.2, 2.0),
        (16.2, 16.9, 1.2),
    ]
    for y0, y1, depth in wing_strips:
        z_back = round(12.55 - depth, 4)
        z_f = 12.55
        # Right temple (-X side)
        elements.append({"from": [3.22, y0, z_back], "to": [3.62, y1, z_f], "faces": side_faces})
        # Left temple (+X side)
        elements.append({"from": [12.38, y0, z_back], "to": [12.78, y1, z_f], "faces": side_faces})

    write_json(os.path.join(ASSETS, "models", "wanda", "tiara.json"), {
        "textures": {"0": "drdoom:item/wanda_tiara", "particle": "drdoom:item/wanda_tiara"},
        "elements": elements,
    })

# ------------------------------------------------------------------
# 5. 5-Segment Articulated Scarlet Cloak using Fabric's exact witch_cape.png (128x128)
#    Front art: (2..22, 2..46), Inner lining: (24..44, 2..46)
#    In 128x128 texture -> divide pixel coords by 8.0 for [0..16] item UV space.
# ------------------------------------------------------------------
def build_cloak_models():
    out_dir = os.path.join(ASSETS, "models", "wanda")
    n_segs = 5
    seg_h = 4.3  # 5 * 4.3 = 21.5 px (~1.34 blocks long, flowing scarlet cloak)
    v_top, v_bot = 2.0, 46.0
    v_step = (v_bot - v_top) / n_segs

    for i in range(n_segs):
        # Taper slightly wider toward the flowing hem like Fabric's MagicCloak
        half_w = 4.6 + i * 0.35
        v0 = round((v_top + i * v_step) / 8.0, 4)
        v1 = round((v_top + (i + 1) * v_step) / 8.0, 4)
        # Outer back of cloak faces -Z (north), inner lining faces +Z (south)
        outer_uv = [round(2.0 / 8.0, 4), v0, round(22.0 / 8.0, 4), v1]
        inner_uv = [round(24.0 / 8.0, 4), v0, round(44.0 / 8.0, 4), v1]
        edge_uv  = [round(0.0 / 8.0, 4), v0, round(2.0 / 8.0, 4), v1]
        model = {
            "textures": {"0": "drdoom:item/wanda_cloak", "particle": "drdoom:item/wanda_cloak"},
            "elements": [{
                "from": [round(8.0 - half_w, 4), round(8.0 - seg_h, 4), 7.68],
                "to":   [round(8.0 + half_w, 4), 8.0,                   8.32],
                "faces": {
                    "north": {"uv": outer_uv, "texture": "#0"},
                    "south": {"uv": inner_uv, "texture": "#0"},
                    "east":  {"uv": edge_uv,  "texture": "#0"},
                    "west":  {"uv": edge_uv,  "texture": "#0"},
                    "up":    {"uv": outer_uv, "texture": "#0"},
                    "down":  {"uv": outer_uv, "texture": "#0"},
                },
            }],
        }
        write_json(os.path.join(out_dir, f"cloak_{i}.json"), model)

# ------------------------------------------------------------------
# 6. Animated Pixel-Art ScarletPalette VFX Textures & 3D Models
# ------------------------------------------------------------------
def make_arm_coil_texture():
    # 4 frames of 32x32 -> 32x128 vertical strip (diagonal glowing chaos strands)
    frames = 4
    w, h = 32, 32
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        phase = fr * (2.0 * math.pi / frames)
        for y in range(h):
            t = y / float(h)
            for strand in range(3):
                s_phase = phase + strand * (2.0 * math.pi / 3.0)
                cx = (math.sin(t * 2.0 * math.pi * 1.5 + s_phase) * 0.5 + 0.5) * w
                # Also spiral wrap
                cx = (t * w * 1.4 + fr * 8 + strand * 11) % w
                for dx in range(-3, 4):
                    x = int(cx + dx) % w
                    ad = abs(dx)
                    # Fade at very top shoulder so it concentrates on forearm/wrist
                    fade = min(1.0, t * 1.5)
                    if ad == 0:
                        col = rgba("CORE" if t > 0.65 else "PINK", int(245 * fade))
                    elif ad == 1:
                        col = rgba("BRIGHT_SCARLET", int(225 * fade))
                    elif ad == 2:
                        col = rgba("SCARLET", int(165 * fade))
                    else:
                        col = rgba("CRIMSON", int(95 * fade))
                    # Brighten if overlapping
                    cur = img.getpixel((x, yoff + y))
                    if col[3] > cur[3]:
                        d.point((x, yoff + y), fill=col)
            # Subtle wrist magic ring near bottom
            if 24 <= y <= 29:
                ring_a = 210 if y in (26, 27) else 120
                for x in range(w):
                    wave = math.sin(x * 0.6 + phase)
                    if wave > -0.2:
                        col = rgba("BRIGHT_SCARLET" if wave > 0.5 else "SCARLET", ring_a)
                        cur = img.getpixel((x, yoff + y))
                        if col[3] > cur[3]:
                            d.point((x, yoff + y), fill=col)
    p = os.path.join(ASSETS, "textures", "item", "vfx_arm_coil.png")
    write_png(p, img)
    write_mcmeta(p, frametime=2)

def make_palm_orb_texture():
    frames = 4
    w, h = 32, 32
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        ang_off = fr * (math.pi / 4.0)
        for y in range(h):
            for x in range(w):
                dx = (x - 15.5) / 15.5
                dy = (y - 15.5) / 15.5
                r = math.hypot(dx, dy)
                ang = math.atan2(dy, dx) + ang_off
                # Starburst spikes + crisp pixel tendrils like BoltFx / ArmMagic.palm
                spike = 0.22 * (abs(math.cos(ang * 2.0)) ** 3) + 0.14 * (abs(math.sin(ang * 3.0 + fr)) ** 2)
                eff = r - spike
                if eff < 0.20:
                    d.point((x, yoff + y), fill=rgba("CORE", 255))
                elif eff < 0.36:
                    d.point((x, yoff + y), fill=rgba("PINK", 240))
                elif eff < 0.56:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 215))
                elif eff < 0.74:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 150))
                elif eff < 0.88:
                    d.point((x, yoff + y), fill=rgba("CRIMSON", 80))
    p = os.path.join(ASSETS, "textures", "item", "vfx_palm_orb.png")
    write_png(p, img)
    write_mcmeta(p, frametime=2)

def make_shock_ring_texture():
    frames = 4
    w, h = 64, 64
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        phase = fr * (math.pi / 2.0)
        for y in range(h):
            for x in range(w):
                dx = (x - 31.5) / 31.5
                dy = (y - 31.5) / 31.5
                r = math.hypot(dx, dy)
                ang = math.atan2(dy, dx)
                jag = 0.045 * math.sin(ang * 10.0 + phase) + 0.03 * math.cos(ang * 6.0 - phase)
                dr = abs(r - (0.78 + jag))
                inner_dr = abs(r - (0.56 - jag * 0.7))
                if dr < 0.045:
                    d.point((x, yoff + y), fill=rgba("CORE", 250))
                elif dr < 0.095:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 230))
                elif dr < 0.16:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 165))
                elif dr < 0.22:
                    d.point((x, yoff + y), fill=rgba("CRIMSON", 85))
                elif inner_dr < 0.04:
                    d.point((x, yoff + y), fill=rgba("PINK", 165))
                elif inner_dr < 0.08:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 90))
    p = os.path.join(ASSETS, "textures", "item", "vfx_shock_ring.png")
    write_png(p, img)
    write_mcmeta(p, frametime=2)

def make_hex_sigil_texture():
    frames = 4
    w, h = 64, 64
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        cx, cy = 31.5, yoff + 31.5
        rot = fr * (math.pi / 12.0)
        # Outer & inner glowing rings
        for y in range(h):
            for x in range(w):
                dx = (x - 31.5) / 31.5
                dy = (y - 31.5) / 31.5
                r = math.hypot(dx, dy)
                ang = math.atan2(dy, dx)
                # Regular hexagon distance
                a_hex = ((ang + rot) % (math.pi / 3.0)) - math.pi / 6.0
                r_hex = r * math.cos(a_hex) / math.cos(math.pi / 6.0)
                a_hex2 = ((ang - rot + math.pi / 6.0) % (math.pi / 3.0)) - math.pi / 6.0
                r_hex2 = r * math.cos(a_hex2) / math.cos(math.pi / 6.0)

                hit = None
                if abs(r - 0.90) < 0.035 or abs(r - 0.76) < 0.025:
                    hit = ("BRIGHT_SCARLET", 235)
                elif abs(r_hex - 0.76) < 0.035:
                    hit = ("CORE", 245)
                elif abs(r_hex2 - 0.56) < 0.03:
                    hit = ("PINK", 220)
                elif abs(r - 0.24) < 0.03:
                    hit = ("BRIGHT_SCARLET", 220)
                elif 0.77 < r < 0.89:
                    # Rune ticks around perimeter
                    tick = math.sin((ang + rot) * 18.0)
                    if tick > 0.55:
                        hit = ("CORE", 210)
                    elif tick > 0.15:
                        hit = ("SCARLET", 120)
                elif r < 0.76:
                    # Subtle translucent scarlet fill
                    hit = ("WINE", 42)
                if hit:
                    d.point((x, yoff + y), fill=rgba(hit[0], hit[1]))
        # 6 radial chaos spokes
        for k in range(6):
            a = rot + k * (math.pi / 3.0)
            x1 = cx + math.cos(a) * 8.0
            y1 = cy + math.sin(a) * 8.0
            x2 = cx + math.cos(a) * 24.0
            y2 = cy + math.sin(a) * 24.0
            d.line([(x1, y1), (x2, y2)], fill=rgba("SCARLET", 180), width=1)
    p = os.path.join(ASSETS, "textures", "item", "vfx_hex_sigil.png")
    write_png(p, img)
    write_mcmeta(p, frametime=3)

def make_shield_texture():
    frames = 4
    w, h = 64, 64
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        phase = fr * (math.pi / 2.0)
        for y in range(h):
            for x in range(w):
                dx = (x - 31.5) / 31.5
                dy = (y - 31.5) / 31.5
                r = math.hypot(dx, dy)
                if r > 0.96:
                    continue
                ang = math.atan2(dy, dx)
                # Hexagonal cell grid inside shield disc (like ShieldFx)
                gx = x / 8.0
                gy = y / 7.0
                cell_edge = abs(math.sin(gx * math.pi)) < 0.16 or abs(math.sin((gy + 0.5 * (int(gx) % 2)) * math.pi)) < 0.16
                ripple = 0.5 + 0.5 * math.sin(r * 14.0 - phase)
                if r > 0.86:
                    d.point((x, yoff + y), fill=rgba("CORE" if r > 0.91 else "BRIGHT_SCARLET", 240))
                elif r > 0.78:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 190))
                elif cell_edge:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET" if ripple > 0.6 else "SCARLET", int(140 + 70 * ripple)))
                else:
                    d.point((x, yoff + y), fill=rgba("GLASS", int(55 + 45 * ripple)))
    p = os.path.join(ASSETS, "textures", "item", "vfx_shield.png")
    write_png(p, img)
    write_mcmeta(p, frametime=2)

def make_beam_texture():
    # Vertical scrolling chaos beam: hot white-pink core + writhing scarlet tendrils
    frames = 4
    w, h = 32, 32
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        scroll = fr * 8.0
        for y in range(h):
            t = (y + scroll) / float(h) * 2.0 * math.pi
            tend1 = 15.5 + math.sin(t) * 9.5
            tend2 = 15.5 + math.sin(t + math.pi) * 9.5
            for x in range(w):
                dc = abs(x - 15.5)
                dt = min(abs(x - tend1), abs(x - tend2))
                if dc < 2.2:
                    d.point((x, yoff + y), fill=rgba("CORE", 255))
                elif dc < 4.5:
                    d.point((x, yoff + y), fill=rgba("PINK", 235))
                elif dc < 7.2:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 190))
                elif dt < 1.6:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 220))
                elif dt < 3.0:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 150))
                elif dc < 11.0:
                    d.point((x, yoff + y), fill=rgba("CRIMSON", 70))
    p = os.path.join(ASSETS, "textures", "item", "vfx_beam.png")
    write_png(p, img)
    write_mcmeta(p, frametime=1)

def make_mist_texture():
    frames = 4
    w, h = 32, 32
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        phase = fr * (math.pi / 2.0)
        for y in range(h):
            for x in range(w):
                dx = (x - 15.5) / 15.5
                dy = (y - 15.5) / 15.5
                r = math.hypot(dx, dy)
                ang = math.atan2(dy, dx)
                swirl = 0.14 * math.sin(ang * 3.0 + r * 5.0 - phase)
                eff = r + swirl
                if eff < 0.35:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 185))
                elif eff < 0.60:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 150))
                elif eff < 0.80:
                    d.point((x, yoff + y), fill=rgba("CRIMSON", 105))
                elif eff < 0.94:
                    d.point((x, yoff + y), fill=rgba("WINE", 55))
    p = os.path.join(ASSETS, "textures", "item", "vfx_mist.png")
    write_png(p, img)
    write_mcmeta(p, frametime=2)

def make_hex_wall_texture():
    frames = 4
    w, h = 32, 32
    img = Image.new("RGBA", (w, h * frames), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    for fr in range(frames):
        yoff = fr * h
        shimmer = fr * 8
        for y in range(h):
            for x in range(w):
                # Hexagonal / diamond crimson barrier mesh
                diag1 = (x + y + shimmer) % 10
                diag2 = (x - y + 32) % 10
                border = (y < 2 or y > 29)
                if border:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 215))
                elif diag1 == 0 or diag2 == 0:
                    d.point((x, yoff + y), fill=rgba("BRIGHT_SCARLET", 175))
                elif diag1 == 1 or diag2 == 1:
                    d.point((x, yoff + y), fill=rgba("SCARLET", 110))
                else:
                    d.point((x, yoff + y), fill=rgba("GLASS", 45))
    p = os.path.join(ASSETS, "textures", "item", "vfx_hex_wall.png")
    write_png(p, img)
    write_mcmeta(p, frametime=3)

def build_vfx_models():
    make_arm_coil_texture()
    make_palm_orb_texture()
    make_shock_ring_texture()
    make_hex_sigil_texture()
    make_shield_texture()
    make_beam_texture()
    make_mist_texture()
    make_hex_wall_texture()

    # Arm-attached magic coils (in wanda/ models folder so they live under drdoom:wanda item)
    # Slim arm is 3x12x4 (arm_l: x=[7..10], arm_r: x=[6..9], y=[-2..10], z=[6..10])
    wanda_dir = os.path.join(ASSETS, "models", "wanda")
    for side, x0, x1 in [("arm_fx_l", 6.2, 10.8), ("arm_fx_r", 5.2, 9.8)]:
        coil_faces = {
            f: {"uv": [0, 0, 16, 16], "texture": "#0"}
            for f in ("north", "south", "east", "west")
        }
        write_json(os.path.join(wanda_dir, f"{side}.json"), {
            "textures": {"0": "drdoom:item/vfx_arm_coil", "particle": "drdoom:item/vfx_arm_coil"},
            "elements": [
                # Outer forearm energy sleeve
                {"from": [x0, -2.5, 5.2], "to": [x1, 7.5, 10.8], "shade": False, "faces": coil_faces},
                # Tilted glowing wrist ring
                {"from": [x0 - 0.8, -1.6, 4.4], "to": [x1 + 0.8, -0.6, 11.6], "shade": False,
                 "faces": {f: {"uv": [0, 12, 16, 16], "texture": "#0"} for f in ("north", "south", "east", "west", "up", "down")}},
            ],
        })

    # Palm glowing chaos starburst (3 crossed fullbright quads centered at [8,8,8])
    quad_all = {"uv": [0, 0, 16, 16], "texture": "#0"}
    def crossed_sprite(tex, half=5.0):
        a, b = round(8.0 - half, 4), round(8.0 + half, 4)
        return {
            "textures": {"0": tex, "particle": tex},
            "elements": [
                {"from": [a, a, 7.98], "to": [b, b, 8.02], "shade": False,
                 "faces": {"north": quad_all, "south": quad_all}},
                {"from": [7.98, a, a], "to": [8.02, b, b], "shade": False,
                 "faces": {"east": quad_all, "west": quad_all}},
                {"from": [a, 7.98, a], "to": [b, 8.02, b], "shade": False,
                 "faces": {"up": quad_all, "down": quad_all}},
            ],
        }

    write_json(os.path.join(wanda_dir, "palm_fx.json"), crossed_sprite("drdoom:item/vfx_palm_orb", 4.2))

    # Standalone world VFX models (under drdoom:wanda_vfx item)
    vfx_dir = os.path.join(ASSETS, "models", "wanda_vfx")
    os.makedirs(vfx_dir, exist_ok=True)

    # 1. Chaos Bolt (3D glowing core + crossed starburst fins)
    write_json(os.path.join(vfx_dir, "bolt.json"), crossed_sprite("drdoom:item/vfx_palm_orb", 6.0))

    # 2. Release Burst / Impact Starburst
    write_json(os.path.join(vfx_dir, "burst.json"), crossed_sprite("drdoom:item/vfx_palm_orb", 8.0))

    # 3. Orb Knot (Shockwave gather orb)
    write_json(os.path.join(vfx_dir, "orb_knot.json"), crossed_sprite("drdoom:item/vfx_palm_orb", 7.0))

    # 4. Flat horizontal Shockwave Ring (1x1 block unit size, scaled on ItemDisplay!)
    def flat_disc(tex, half=8.0):
        a, b = round(8.0 - half, 4), round(8.0 + half, 4)
        return {
            "textures": {"0": tex, "particle": tex},
            "elements": [
                {"from": [a, 7.98, a], "to": [b, 8.02, b], "shade": False,
                 "faces": {"up": quad_all, "down": quad_all}},
            ],
        }

    write_json(os.path.join(vfx_dir, "shock_ring.json"), flat_disc("drdoom:item/vfx_shock_ring", 8.0))
    write_json(os.path.join(vfx_dir, "hex_sigil.json"),  flat_disc("drdoom:item/vfx_hex_sigil", 8.0))

    # 5. Vertical Chaos Shield disc (faces +Z/-Z, 1x1 block unit size, scaled on ItemDisplay!)
    write_json(os.path.join(vfx_dir, "shield.json"), {
        "textures": {"0": "drdoom:item/vfx_shield", "particle": "drdoom:item/vfx_shield"},
        "elements": [
            {"from": [0.0, 0.0, 7.95], "to": [16.0, 16.0, 8.05], "shade": False,
             "faces": {"north": quad_all, "south": quad_all}},
        ],
    })

    # 6. Beam / Telekinesis Tendril segment (extends along +Y from 0..1 block = item y=8..24,
    #    crossed planes so visible from every angle, scaled in Y for exact length!)
    write_json(os.path.join(vfx_dir, "beam_seg.json"), {
        "textures": {"0": "drdoom:item/vfx_beam", "particle": "drdoom:item/vfx_beam"},
        "elements": [
            {"from": [2.0, 8.0, 7.98], "to": [14.0, 24.0, 8.02], "shade": False,
             "faces": {"north": quad_all, "south": quad_all}},
            {"from": [7.98, 8.0, 2.0], "to": [8.02, 24.0, 14.0], "shade": False,
             "faces": {"east": quad_all, "west": quad_all}},
        ],
    })

    # 7. Red Mist Puff (MistFx)
    write_json(os.path.join(vfx_dir, "mist_puff.json"), crossed_sprite("drdoom:item/vfx_mist", 7.5))

    # 8. Hex Dome Wall panel (1x1 unit vertical panel, scaled on ItemDisplay)
    write_json(os.path.join(vfx_dir, "hex_wall.json"), {
        "textures": {"0": "drdoom:item/vfx_hex_wall", "particle": "drdoom:item/vfx_hex_wall"},
        "elements": [
            {"from": [0.0, 0.0, 7.96], "to": [16.0, 16.0, 8.04], "shade": False,
             "faces": {"north": quad_all, "south": quad_all}},
        ],
    })

# ------------------------------------------------------------------
# 7. Item model select definitions (drdoom:wanda and drdoom:wanda_vfx)
# ------------------------------------------------------------------
def build_item_definitions():
    wanda_bones = [
        "head", "body", "arm_l", "arm_r", "leg_l", "leg_r",
        "eyes", "tiara",
        "cloak_0", "cloak_1", "cloak_2", "cloak_3", "cloak_4",
        "arm_fx_l", "arm_fx_r", "palm_fx",
    ]
    write_json(os.path.join(ASSETS, "items", "wanda.json"), {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:custom_model_data",
            "cases": [
                {"when": b, "model": {"type": "minecraft:model", "model": f"drdoom:wanda/{b}"}}
                for b in wanda_bones
            ],
            "fallback": {"type": "minecraft:model", "model": "drdoom:wanda/body"},
        }
    })

    vfx_parts = [
        "bolt", "burst", "orb_knot", "shock_ring", "hex_sigil",
        "shield", "beam_seg", "mist_puff", "hex_wall",
    ]
    write_json(os.path.join(ASSETS, "items", "wanda_vfx.json"), {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:custom_model_data",
            "cases": [
                {"when": p, "model": {"type": "minecraft:model", "model": f"drdoom:wanda_vfx/{p}"}}
                for p in vfx_parts
            ],
            "fallback": {"type": "minecraft:model", "model": "drdoom:wanda_vfx/bolt"},
        }
    })

def build_pack_zip():
    """Build deterministic drdoom-resourcepack.zip + .sha1 at repo root (ready for GitHub hosting)."""
    import hashlib, zipfile
    zip_path = os.path.join(ROOT, "drdoom-resourcepack.zip")
    files = []
    for dirpath, _, filenames in os.walk(PACK):
        for fn in filenames:
            full = os.path.join(dirpath, fn)
            rel = os.path.relpath(full, PACK).replace("\\", "/")
            files.append((rel, full))
    files.sort()
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
        for rel, full in files:
            info = zipfile.ZipInfo(rel, date_time=(2026, 12, 25, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            with open(full, "rb") as f:
                z.writestr(info, f.read())
    sha1 = hashlib.sha1(open(zip_path, "rb").read()).hexdigest()
    with open(zip_path + ".sha1", "w", encoding="utf-8") as f:
        f.write(sha1 + "\n")
    print(f"Built {zip_path} ({len(files)} files, {os.path.getsize(zip_path)} bytes, sha1={sha1})")

def main():
    skin_img = stage_base_textures()
    build_slim_player_models(skin_img)
    build_eyes_assets()
    build_tiara_model()
    build_cloak_models()
    build_vfx_models()
    build_item_definitions()
    build_pack_zip()
    print("Generated Wanda slim-skin rig (16 parts) + 9 ScarletPalette VFX models + animated flipbooks.")

if __name__ == "__main__":
    main()
