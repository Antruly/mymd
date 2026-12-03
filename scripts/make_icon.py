#!/usr/bin/env python3
"""Generate the MyMD launcher icon: a clean, premium media mark.

Concept: a white media card floating on a teal→blue gradient, with a play
triangle punched through so the gradient shows inside. No lock, no vault hint —
it reads as a normal video/photo app icon.

Outputs:
  docs/icon-1024.png                       master, squircle (store/marketing)
  docs/icon-adaptive-bg-1024.png           full-bleed gradient for adaptive bg
  docs/icon-adaptive-fg-1024.png           transparent card+play, safe zone
  app/src/main/res/mipmap-*/ic_launcher*.png
  app/src/main/res/drawable-nodpi/ic_launcher_background.png
  app/src/main/res/drawable-nodpi/ic_launcher_foreground.png

Run: python3 scripts/make_icon.py
"""
import math
import os

from PIL import Image, ImageDraw, ImageFilter

W = 1024
S = 3                     # supersample factor
C = W * S

TEAL = (0x1D, 0xE9, 0xC6)
BLUE = (0x33, 0x5A, 0xFF)


def gradient(size: int, a, b, angle: float = 132) -> Image.Image:
    img = Image.new("RGB", (size, size))
    px = img.load()
    rad = math.radians(angle)
    dx, dy = math.cos(rad), math.sin(rad)
    for y in range(size):
        for x in range(size):
            t = ((x / size) * dx + (y / size) * dy + 0.7071) / 1.4142
            t = min(1.0, max(0.0, t))
            px[x, y] = tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return img


def squircle_mask(size: int, ratio: float = 0.225) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).rounded_rectangle(
        [0, 0, size - 1, size - 1], radius=int(size * ratio), fill=255)
    return m


def rounded_triangle(size: int, cx: float, cy: float, h: float,
                     round_ratio: float = 0.14) -> Image.Image:
    """Play triangle with soft rounded corners (blur+threshold, no joint artifacts)."""
    half = h / 2
    left = cx - h * 0.40
    pts = [(left, cy - half), (left, cy + half), (left + h * 0.92, cy)]
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).polygon([(int(x), int(y)) for x, y in pts], fill=255)
    r = int(h * round_ratio)
    m = m.filter(ImageFilter.GaussianBlur(r * 0.55))
    m = m.point(lambda v: 255 if v > 127 else 0)
    return m.filter(ImageFilter.GaussianBlur(1.2)).point(lambda v: 255 if v > 110 else v)


def card_geometry(size: int, scale: float):
    """Card rect (center-based), in pixels for a given canvas size."""
    cw = int(size * 0.615 * scale)
    ch = int(size * 0.455 * scale)
    cx = size // 2
    cy = int(size * (0.495 if scale >= 1.0 else 0.50))
    return cx - cw // 2, cy - ch // 2, cx + cw // 2, cy + ch // 2


def background(size: int, bleed: bool) -> Image.Image:
    base = gradient(size, TEAL, BLUE, 132).convert("RGBA")
    glow = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse(
        [-size * .25, -size * .45, size * .75, size * .5], fill=(255, 255, 255, 62))
    glow = glow.filter(ImageFilter.GaussianBlur(size * .085))
    base = Image.alpha_composite(base, glow)
    vig = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(vig).ellipse(
        [-size * .25, size * .52, size * 1.25, size * 1.6], fill=(0, 10, 30, 86))
    vig = vig.filter(ImageFilter.GaussianBlur(size * .11))
    base = Image.alpha_composite(base, vig)
    if bleed:
        return base
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(base, (0, 0), squircle_mask(size))
    return out


def glyph(size: int, scale: float = 1.0) -> Image.Image:
    """White media card with a play cutout, soft shadow and a stacked back card."""
    l, t, r, b = card_geometry(size, scale)
    cw, ch = r - l, b - t
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))

    sh = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(sh).rounded_rectangle(
        [l + int(size * .012), t + int(size * .032),
         r + int(size * .012), b + int(size * .032)],
        radius=int(cw * .095), fill=(4, 16, 34, 110))
    sh = sh.filter(ImageFilter.GaussianBlur(size * .022))
    img = Image.alpha_composite(img, sh)

    back = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    off = int(size * .030)
    ImageDraw.Draw(back).rounded_rectangle(
        [l + off, t + int(size * .040), r + off, b + int(size * .040)],
        radius=int(cw * .095), fill=(255, 255, 255, 42))
    img = Image.alpha_composite(img, back)

    card = Image.new("L", (size, size), 0)
    ImageDraw.Draw(card).rounded_rectangle([l, t, r, b], radius=int(cw * .095), fill=255)
    hole = rounded_triangle(size, (l + r) / 2 + cw * .045, (t + b) / 2, ch * .55)
    card = Image.composite(Image.new("L", (size, size), 0), card, hole)

    white = Image.new("RGBA", (size, size), (255, 255, 255, 255))
    sheen = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    ImageDraw.Draw(sheen).rectangle([0, 0, size, int(size * .3)], fill=(255, 255, 255, 26))
    sheen = sheen.filter(ImageFilter.GaussianBlur(size * .04))
    white = Image.alpha_composite(
        white, Image.composite(sheen, Image.new("RGBA", (size, size), (0, 0, 0, 0)), card))
    return Image.composite(white, img, card)


def build_master() -> Image.Image:
    return Image.alpha_composite(background(C, bleed=False), glyph(C)).resize(
        (W, W), Image.LANCZOS)


def build_adaptive_bg() -> Image.Image:
    return background(W, bleed=True).convert("RGB")


def build_adaptive_fg() -> Image.Image:
    layer = Image.new("RGBA", (C, C), (0, 0, 0, 0))
    layer = Image.alpha_composite(layer, glyph(C, scale=0.70))
    return layer.resize((W, W), Image.LANCZOS)


def main() -> None:
    root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    res = os.path.join(root, "app", "src", "main", "res")
    docs = os.path.join(root, "docs")
    os.makedirs(docs, exist_ok=True)

    master = build_master()
    master.save(os.path.join(docs, "icon-1024.png"))
    build_adaptive_bg().save(os.path.join(docs, "icon-adaptive-bg-1024.png"))
    build_adaptive_fg().save(os.path.join(docs, "icon-adaptive-fg-1024.png"))

    drawable = os.path.join(res, "drawable-nodpi")
    os.makedirs(drawable, exist_ok=True)
    build_adaptive_bg().save(os.path.join(drawable, "ic_launcher_background.png"))
    build_adaptive_fg().save(os.path.join(drawable, "ic_launcher_foreground.png"))

    for name, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96,
                       "xxhdpi": 144, "xxxhdpi": 192}.items():
        folder = os.path.join(res, f"mipmap-{name}")
        os.makedirs(folder, exist_ok=True)
        small = master.resize((size, size), Image.LANCZOS)
        small.save(os.path.join(folder, "ic_launcher.png"))

        circle = Image.new("L", (size * 4, size * 4), 0)
        ImageDraw.Draw(circle).ellipse([0, 0, size * 4 - 1, size * 4 - 1], fill=255)
        round_img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        round_img.paste(small, (0, 0), circle.resize((size, size), Image.LANCZOS))
        round_img.save(os.path.join(folder, "ic_launcher_round.png"))


if __name__ == "__main__":
    main()
