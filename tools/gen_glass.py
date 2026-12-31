"""Shapes for the glass theme: lit rims for every corner radius, larger corners, and the home icon.
Run: python tools/gen_glass.py   (needs Pillow)"""
import json
import math
import pathlib
from PIL import Image, ImageDraw

OUT = pathlib.Path(__file__).parent.parent / "src/main/resources/assets/pbx/textures/gui/sprites/ui"
Q = 4          # texture pixels per menu pixel
SS = 4         # samples per texture pixel, each way


def dist(x, y, size, r):
    """Distance inside a rounded square (positive inside) and the outward direction at that point."""
    hx = hy = size / 2
    px, py = x - hx, y - hy
    qx, qy = abs(px) - (hx - r), abs(py) - (hy - r)
    if qx > 0 and qy > 0:
        l = math.hypot(qx, qy)
        return r - l, (math.copysign(qx / l, px), math.copysign(qy / l, py))
    if qx > qy:
        return r - qx, (math.copysign(1, px), 0)
    return r - qy, (0, math.copysign(1, py))


def meta(name, size, border):
    (OUT / f"{name}.png.mcmeta").write_text(json.dumps({"gui": {"scaling": {"type": "nine_slice", "width": size, "height": size,
                                                                          "border": border, "stretch_inner": True}}}))


def rim(r):
    size = 40 if r > 10 else 24
    n = size * Q
    im = Image.new("RGBA", (n, n), (255, 255, 255, 0))
    px = im.load()
    for j in range(n):
        for i in range(n):
            x, y = (i + 0.5) / Q, (j + 0.5) / Q
            d, (nx, ny) = dist(x, y, size, r)
            if d < -0.25 or d > 4:
                continue
            cover = min(1, max(0, d * Q + 0.5))
            # Light falls from the top left; the far corner catches what comes out of the glass again.
            t = (x + y) / (2 * size)
            top = max(0.0, -(nx * 0.55 + ny * 0.84))
            low = max(0.0, nx * 0.55 + ny * 0.84)
            light = 0.16 + 0.84 * top ** 1.2 * (1 - 0.55 * t) + 0.5 * low ** 1.6 * (0.35 + 0.65 * t)
            line = max(0.0, 1 - d) ** 1.4                       # the bright edge
            lens = 0.16 * max(0.0, 1 - d / 4) ** 2               # a soft glow just inside it
            a = cover * min(1.0, light * (line + lens))
            px[i, j] = (255, 255, 255, round(255 * a))
    im.save(OUT / f"r{r}.png")
    meta(f"r{r}", size, min(size // 2 - 1, max(r + 1, 5)))


def solid(kind, r):
    """f filled, b/t only bottom/top corners round, o outline, g/h fading from the top."""
    size = 40
    n = size * Q
    im = Image.new("RGBA", (n, n), (255, 255, 255, 0))
    px = im.load()
    for j in range(n):
        for i in range(n):
            x, y = (i + 0.5) / Q, (j + 0.5) / Q
            d, _ = dist(x, y, size, r)
            if kind in "bh" and y < size / 2 or kind == "t" and y > size / 2:
                d = min(x, size - x, y, size - y) + 1
            a = min(1, max(0, d * Q + 0.5))
            if kind == "o" and d > 1:
                a *= max(0, 1 - (d - 1) * Q)
            if kind in "gh":
                a *= 1 - (j / n)
            px[i, j] = (255, 255, 255, round(255 * a))
    im.save(OUT / f"{kind}{r}.png")
    meta(f"{kind}{r}", size, r + 1)


def home():
    n = 64 * SS
    im = Image.new("L", (n, n), 0)
    d = ImageDraw.Draw(im)
    u = n / 16
    d.line([(2 * u, 8.2 * u), (8 * u, 2.6 * u), (14 * u, 8.2 * u)], fill=255, width=round(1.7 * u), joint="curve")
    for cx, cy in ((2 * u, 8.2 * u), (14 * u, 8.2 * u)):
        d.ellipse((cx - 0.85 * u, cy - 0.85 * u, cx + 0.85 * u, cy + 0.85 * u), fill=255)
    d.rounded_rectangle((3.8 * u, 8 * u, 12.2 * u, 14 * u), 1.2 * u, fill=255)
    d.polygon([(3.8 * u, 9 * u), (8 * u, 5 * u), (12.2 * u, 9 * u)], fill=255)
    d.rounded_rectangle((6.7 * u, 10 * u, 9.3 * u, 14.6 * u), 0.7 * u, fill=0)
    a = im.resize((64, 64), Image.LANCZOS)
    out = Image.new("RGBA", (64, 64), (255, 255, 255, 0))
    out.putalpha(a)
    out.save(OUT / "i_home.png")


for radius in (2, 3, 4, 6, 8, 10, 12, 16):
    rim(radius)
for radius in (12, 16):
    for k in "fbtogh":
        solid(k, radius)
home()
print("glass sprites written to", OUT)
