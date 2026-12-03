#!/usr/bin/env python3
"""Generate the MyMD launcher icon (master PNG + all mipmap densities).

Design: deep navy rounded square, a teal play triangle filled with a mosaic
checkerboard (video + mosaic editing), and a small padlock badge in the lower
right corner (the encrypted vault). Drawn at 4x and downsampled so the edges
stay clean at 48 px.

Run from the repo root:  python3 scripts/make_icon.py
"""
import os
from PIL import Image, ImageDraw, ImageFilter

S = 4                       # supersample factor
W = 1024                    # master size
CANVAS = W * S

BG_TOP = (0x10, 0x1C, 0x30)
BG_BOTTOM = (0x1B, 0x2C, 0x46)
TEAL_A = (0x3B, 0xE8, 0xC8)
TEAL_B = (0x22, 0x9E, 0x9A)
GLOW = (0x2B, 0xC4, 0xB4)
INK = (0x0B, 0x14, 0x24)
PAPER = (0xEC, 0xF4, 0xFF)


def rounded_mask(size: int, radius: int) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, size - 1, size - 1], radius=radius, fill=255)
    return m


def vertical_gradient(size: int, top, bottom) -> Image.Image:
    g = Image.new("RGB", (1, size))
    px = g.load()
    for y in range(size):
        t = y / (size - 1)
        px[0, y] = tuple(round(top[i] + (bottom[i] - top[i]) * t) for i in range(3))
    return g.resize((size, size), Image.BILINEAR)


def triangle() -> list:
    return [
        (int(CANVAS * 0.325), int(CANVAS * 0.245)),
        (int(CANVAS * 0.325), int(CANVAS * 0.755)),
        (int(CANVAS * 0.760), int(CANVAS * 0.500)),
    ]


def draw_glyph() -> Image.Image:
    """The play/mosaic mark + padlock, on transparent."""
    tri = triangle()
    glyph = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))

    tri_mask = Image.new("L", (CANVAS, CANVAS), 0)
    ImageDraw.Draw(tri_mask).polygon(tri, fill=255)

    mosaic = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    md = ImageDraw.Draw(mosaic)
    cell = CANVAS // 7
    for gy, y in enumerate(range(0, CANVAS, cell)):
        for gx, x in enumerate(range(0, CANVAS, cell)):
            color = TEAL_A if (gx + gy) % 2 == 0 else TEAL_B
            md.rectangle([x, y, x + cell, y + cell], fill=color + (255,))

    # diagonal highlight: brighter toward the tip
    shade = Image.new("L", (CANVAS, CANVAS), 0)
    ImageDraw.Draw(shade).polygon(tri, fill=80)
    shade = shade.filter(ImageFilter.GaussianBlur(CANVAS * 0.035))
    light = Image.new("RGBA", (CANVAS, CANVAS), (255, 255, 255, 255))
    mosaic = Image.composite(Image.blend(mosaic, light, 0.16), mosaic, shade)

    glyph.paste(mosaic, (0, 0), tri_mask)
    ring = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    ImageDraw.Draw(ring).line(tri + [tri[0]], fill=PAPER + (255,),
                              width=int(CANVAS * 0.017), joint="curve")
    glyph = Image.alpha_composite(glyph, ring)

    # padlock badge, lower right
    bw = int(CANVAS * 0.240)
    bx = int(CANVAS * 0.640)
    by = int(CANVAS * 0.620)
    badge = Image.new("RGBA", (bw, bw), (0, 0, 0, 0))
    bd = ImageDraw.Draw(badge)
    bd.rounded_rectangle([0, 0, bw - 1, bw - 1], radius=int(bw * 0.26),
                         fill=INK + (255,), outline=PAPER + (255,),
                         width=int(bw * 0.042))
    sh_w = int(bw * 0.42)
    sh_h = int(bw * 0.36)
    sh_x = (bw - sh_w) // 2
    sh_y = int(bw * 0.19)
    bd.arc([sh_x, sh_y, sh_x + sh_w, sh_y + sh_h * 2], start=180, end=360,
           fill=PAPER + (255,), width=int(bw * 0.085))
    lw = int(bw * 0.52)
    lh = int(bw * 0.34)
    lx = (bw - lw) // 2
    ly = int(bw * 0.50)
    bd.rounded_rectangle([lx, ly, lx + lw, ly + lh], radius=int(bw * 0.07),
                         fill=TEAL_A + (255,))
    hole = int(bw * 0.10)
    hx, hy = bw // 2, ly + int(lh * 0.45)
    bd.ellipse([hx - hole // 2, hy - hole // 2, hx + hole // 2, hy + hole // 2],
               fill=INK + (255,))

    layer = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    layer.paste(badge, (bx, by), rounded_mask(bw, int(bw * 0.26)))
    return Image.alpha_composite(glyph, layer)


def build_full() -> Image.Image:
    base = vertical_gradient(CANVAS, BG_TOP, BG_BOTTOM).convert("RGBA")
    glow = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    cx, cy, r = int(CANVAS * 0.44), int(CANVAS * 0.455), int(CANVAS * 0.42)
    ImageDraw.Draw(glow).ellipse([cx - r, cy - r, cx + r, cy + r], fill=GLOW + (72,))
    glow = glow.filter(ImageFilter.GaussianBlur(CANVAS * 0.06))
    base = Image.alpha_composite(base, glow)

    img = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    img.paste(base, (0, 0), rounded_mask(CANVAS, int(CANVAS * 0.222)))
    return Image.alpha_composite(img, draw_glyph())


def main() -> None:
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    res = os.path.join(root, "app", "src", "main", "res")
    master = build_full().resize((W, W), Image.LANCZOS)
    os.makedirs(os.path.join(root, "docs"), exist_ok=True)
    master.save(os.path.join(root, "docs", "icon-1024.png"))

    for name, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96,
                       "xxhdpi": 144, "xxxhdpi": 192}.items():
        folder = os.path.join(res, f"mipmap-{name}")
        os.makedirs(folder, exist_ok=True)
        small = master.resize((size, size), Image.LANCZOS)
        small.save(os.path.join(folder, "ic_launcher.png"))
        m = Image.new("L", (size * 4, size * 4), 0)
        ImageDraw.Draw(m).ellipse([0, 0, size * 4 - 1, size * 4 - 1], fill=255)
        out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        out.paste(small, (0, 0), m.resize((size, size), Image.LANCZOS))
        out.save(os.path.join(folder, "ic_launcher_round.png"))

    # adaptive foreground: glyph only, scaled into the 66% safe zone of 108dp
    glyph = draw_glyph()
    fg = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    scale = 0.74
    g2 = glyph.resize((int(CANVAS * scale), int(CANVAS * scale)), Image.LANCZOS)
    fg.paste(g2, ((CANVAS - g2.width) // 2, (CANVAS - g2.height) // 2), g2)
    drawable = os.path.join(res, "drawable-nodpi")
    os.makedirs(drawable, exist_ok=True)
    fg.resize((W, W), Image.LANCZOS).save(os.path.join(drawable, "ic_launcher_foreground.png"))


if __name__ == "__main__":
    main()
