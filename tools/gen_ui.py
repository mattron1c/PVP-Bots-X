"""White shape masks and line icons for the themed menu (tinted at run time). Run: python tools/gen_ui.py  (needs Pillow)"""
import json, math, pathlib, sys
from PIL import Image, ImageDraw, ImageFilter

OUT = pathlib.Path(__file__).parent.parent / "src/main/resources/assets/pbx/textures/gui/sprites/ui"
OUT.mkdir(parents=True, exist_ok=True)
K = 4        # texture pixels per menu pixel: smooth corners at every GUI scale
SS = 4       # supersampling on top of that


def white(mask):
    im = Image.new("RGBA", mask.size, (255, 255, 255, 0))
    im.putalpha(mask)
    return im


def save(name, im, nominal=None, border=None):
    im.save(OUT / f"{name}.png", optimize=True)
    if border:
        meta = {"gui": {"scaling": {"type": "nine_slice", "width": nominal, "height": nominal, "border": border, "stretch_inner": True}}}
        (OUT / f"{name}.png.mcmeta").write_text(json.dumps(meta))


def rounded(n, r, inset=0.0, corners=(True, True, True, True)):
    s = K * SS
    m = Image.new("L", (n * s, n * s), 0)
    i = inset * s
    ImageDraw.Draw(m).rounded_rectangle((i, i, n * s - 1 - i, n * s - 1 - i), max(0, (r - inset) * s), fill=255, corners=corners)
    return m


def down(m):
    return m.resize((m.width // SS, m.height // SS), Image.BOX)


for r in (2, 3, 4, 6, 8, 10):
    n = 24
    full = rounded(n, r)
    save(f"f{r}", white(down(full)), n, r + 1)
    ring = Image.composite(Image.new("L", full.size, 0), full, rounded(n, r, 1.0))
    save(f"o{r}", white(down(ring)), n, r + 1)
    save(f"t{r}", white(down(rounded(n, r, corners=(True, True, False, False)))), n, r + 1)
    save(f"b{r}", white(down(rounded(n, r, corners=(False, False, True, True)))), n, r + 1)
    # Fades from solid at the top to clear at the bottom: two flat tints become a gradient.
    m = down(full)
    px = m.load()
    for y in range(m.height):
        for x in range(m.width):
            px[x, y] = px[x, y] * (m.height - 1 - y) // (m.height - 1)
    save(f"g{r}", white(m), n, r + 1)
    m = down(rounded(n, r, corners=(False, False, True, True)))
    px = m.load()
    for y in range(m.height):
        for x in range(m.width):
            px[x, y] = px[x, y] * (m.height - 1 - y) // (m.height - 1)
    save(f"h{r}", white(m), n, r + 1)

# soft drop shadow (nominal 48, 20 wide edge) and a round light for the cursor
n, edge = 48, 20
m = Image.new("L", (n * 2, n * 2), 0)
ImageDraw.Draw(m).rounded_rectangle((edge * 2 - 6, edge * 2 - 6, (n - edge) * 2 + 6, (n - edge) * 2 + 6), 12, fill=255)
save("shadow", white(m.filter(ImageFilter.GaussianBlur(11))), n, edge)
m = Image.new("L", (128, 128), 0)
px = m.load()
for y in range(128):
    for x in range(128):
        d = math.hypot(x - 63.5, y - 63.5) / 63.5
        px[x, y] = round(255 * max(0, 1 - d) ** 2)
save("glow", white(m))
m = Image.new("L", (16 * K * SS, 16 * K * SS), 0)
ImageDraw.Draw(m).ellipse((0, 0, m.width - 1, m.height - 1), fill=255)
save("dot", white(down(m)))
m = Image.new("L", (22 * K * SS, 12 * K * SS), 0)
ImageDraw.Draw(m).rounded_rectangle((0, 0, m.width - 1, m.height - 1), m.height // 2, fill=255)
save("pill", white(down(m)))


# --- icons, on a 24 x 24 grid with round 2-unit strokes ---------------------------------------
G = 64 * SS / 24.0


class Pen:
    def __init__(self):
        self.m = Image.new("L", (64 * SS, 64 * SS), 0)
        self.d = ImageDraw.Draw(self.m)
        self.w = 1.9

    def dotat(self, x, y, r=None, fill=255):
        r = (self.w / 2 if r is None else r) * G
        self.d.ellipse((x * G - r, y * G - r, x * G + r, y * G + r), fill=fill)
        return self

    def line(self, *p, close=False):
        pts = [(p[i], p[i + 1]) for i in range(0, len(p), 2)]
        if close:
            pts.append(pts[0])
        for a, b in zip(pts, pts[1:]):
            self.d.line((a[0] * G, a[1] * G, b[0] * G, b[1] * G), fill=255, width=round(self.w * G))
        for x, y in pts:
            self.dotat(x, y)
        return self

    def arc(self, x, y, r, a, b):
        steps = max(6, int(abs(b - a) / 8))
        pts = []
        for i in range(steps + 1):
            t = math.radians(a + (b - a) * i / steps)
            pts += [x + math.cos(t) * r, y + math.sin(t) * r]
        return self.line(*pts)

    def circle(self, x, y, r):
        return self.arc(x, y, r, 0, 360)

    def rect(self, x0, y0, x1, y1, r=2):
        self.line(x0 + r, y0, x1 - r, y0).line(x1, y0 + r, x1, y1 - r).line(x1 - r, y1, x0 + r, y1).line(x0, y1 - r, x0, y0 + r)
        if r:
            self.arc(x0 + r, y0 + r, r, 180, 270).arc(x1 - r, y0 + r, r, 270, 360).arc(x1 - r, y1 - r, r, 0, 90).arc(x0 + r, y1 - r, r, 90, 180)
        return self

    def poly(self, *p):
        self.d.polygon([(p[i] * G, p[i + 1] * G) for i in range(0, len(p), 2)], fill=255)
        return self.line(*p, close=True)


def icon(name, pen):
    save("i_" + name, white(pen.m.resize((64, 64), Image.BOX)))


icon("bots", Pen().rect(4, 8, 20, 20, 3).line(12, 8, 12, 4).dotat(12, 3.6, 1.6).line(9, 13, 9, 15).line(15, 13, 15, 15).line(1.8, 13, 1.8, 15.5).line(22.2, 13, 22.2, 15.5))
icon("spawn", Pen().circle(9, 7.5, 3.8).arc(9, 20.5, 6.5, 180, 360).line(19, 7, 19, 13).line(16, 10, 22, 10))
icon("orders", Pen().line(5, 21.5, 5, 3.5).line(5, 4, 19, 4, 16, 9, 19, 14, 5, 14))
icon("practice", Pen().circle(12, 12, 9.2).circle(12, 12, 5).dotat(12, 12, 1.7))
icon("kits", Pen().rect(4, 9, 20, 21, 2.5).arc(12, 9, 5.5, 180, 360).line(4, 14, 20, 14).line(12, 13, 12, 16.5))
icon("teams", Pen().circle(9, 8, 3.6).arc(9, 20.5, 6.2, 180, 360).arc(16, 8, 3.6, -70, 70).arc(16.2, 20.5, 5.6, -75, 0))
icon("missions", Pen().line(3, 6, 9, 3.5, 15, 6, 21, 3.5, 21, 18, 15, 20.5, 9, 18, 3, 20.5, close=True).line(9, 3.5, 9, 18).line(15, 6, 15, 20.5))
icon("sub_teams", Pen().rect(9, 2.5, 15, 8, 1.2).rect(2.5, 16, 8.5, 21.5, 1.2).rect(15.5, 16, 21.5, 21.5, 1.2).line(12, 8, 12, 12).line(5.5, 16, 5.5, 12, 18.5, 12, 18.5, 16))
icon("relations", Pen().line(4, 4, 17, 17).line(20, 4, 7, 17).line(3.5, 15, 9, 20.5).line(20.5, 15, 15, 20.5).line(5.5, 18.5, 3.5, 20.5).line(18.5, 18.5, 20.5, 20.5))
icon("settings", Pen().line(3, 6, 12, 6).line(17, 6, 21, 6).circle(14.5, 6, 2.2).line(3, 12, 6, 12).line(11, 12, 21, 12).circle(8.5, 12, 2.2).line(3, 18, 13, 18).line(18, 18, 21, 18).circle(15.5, 18, 2.2))
p = Pen().arc(12, 12, 9.2, 70, 360).arc(16.4, 12.2, 4.8, 0, 90).line(16.4, 17, 14.5, 17).arc(14.8, 19, 2, 270, 130)
icon("appearance", p.dotat(8, 9, 1.4).dotat(12.5, 6.8, 1.4).dotat(16.6, 9.4, 1.4).dotat(7, 13.6, 1.4))
icon("search", Pen().circle(10.5, 10.5, 7).line(15.8, 15.8, 21, 21))
icon("close", Pen().line(5.5, 5.5, 18.5, 18.5).line(18.5, 5.5, 5.5, 18.5))
icon("back", Pen().line(14.5, 5, 7.5, 12, 14.5, 19))
icon("forward", Pen().line(9.5, 5, 16.5, 12, 9.5, 19))
icon("star", Pen().line(*[v for i in range(10) for v in (12 + math.cos(math.radians(-90 + i * 36)) * (9.4 if i % 2 == 0 else 4.2), 12.6 + math.sin(math.radians(-90 + i * 36)) * (9.4 if i % 2 == 0 else 4.2))], close=True))
icon("star_on", Pen().poly(*[v for i in range(10) for v in (12 + math.cos(math.radians(-90 + i * 36)) * (9.4 if i % 2 == 0 else 4.2), 12.6 + math.sin(math.radians(-90 + i * 36)) * (9.4 if i % 2 == 0 else 4.2))]))
icon("music", Pen().line(9, 18, 9, 5, 20, 3, 20, 16).circle(6.2, 18, 2.8).circle(17.2, 16, 2.8))
icon("mute", Pen().line(3, 9.5, 7, 9.5, 12, 5, 12, 19, 7, 14.5, 3, 14.5, close=True).line(16, 9.5, 21, 14.5).line(21, 9.5, 16, 14.5))
icon("sound", Pen().line(3, 9.5, 7, 9.5, 12, 5, 12, 19, 7, 14.5, 3, 14.5, close=True).arc(12.5, 12, 4.5, -45, 45).arc(12.5, 12, 8.5, -45, 45))
icon("copy", Pen().rect(8.5, 8.5, 20.5, 20.5, 2.2).line(5, 15.5, 4.5, 15.5).arc(5.6, 13.4, 2.1, 90, 180).line(3.5, 13.4, 3.5, 5.6).arc(5.6, 5.6, 2.1, 180, 270).line(5.6, 3.5, 13.4, 3.5).arc(13.4, 5.6, 2.1, 270, 360))
icon("share", Pen().circle(18, 5, 2.8).circle(6, 12, 2.8).circle(18, 19, 2.8).line(8.5, 10.6, 15.5, 6.5).line(8.5, 13.4, 15.5, 17.5))
icon("trash", Pen().line(3.5, 6, 20.5, 6).line(5.8, 6, 6.8, 21, 17.2, 21, 18.2, 6).line(9, 6, 9, 3, 15, 3, 15, 6).line(10, 10.5, 10, 16.5).line(14, 10.5, 14, 16.5))
icon("save", Pen().line(3.5, 3.5, 16, 3.5, 20.5, 8, 20.5, 20.5, 3.5, 20.5, close=True).line(7.5, 20, 7.5, 13.5, 16.5, 13.5, 16.5, 20).line(7.5, 4, 7.5, 8, 14, 8))
icon("play", Pen().poly(7, 4.5, 19, 12, 7, 19.5))
icon("stop", Pen().poly(6, 6, 18, 6, 18, 18, 6, 18))
icon("edit", Pen().line(4, 20, 4.8, 15.8, 16.5, 4, 20, 7.5, 8.2, 19.2, close=True).line(13.8, 6.8, 17.2, 10.2))
icon("plus", Pen().line(12, 4.5, 12, 19.5).line(4.5, 12, 19.5, 12))
icon("minus", Pen().line(4.5, 12, 19.5, 12))
icon("check", Pen().line(4.5, 12.5, 9.8, 17.8, 19.5, 6.8))
icon("hud", Pen().rect(3, 3.5, 21, 20.5, 2.2).line(3, 9, 21, 9).line(9, 9, 9, 20.5))
icon("chat", Pen().line(4, 20.5, 5.4, 16).arc(12.4, 11.5, 8.4, 148, 460).line(4, 20.5, 9.6, 19.4))
icon("trophy", Pen().line(7, 3.5, 17, 3.5, 17, 9).arc(12, 9, 5, 0, 180).line(7, 9, 7, 3.5).arc(6.5, 7.5, 3, 80, 270).arc(17.5, 7.5, 3, -90, 100).line(12, 14, 12, 18).line(8, 20.5, 16, 20.5).line(9.5, 18, 14.5, 18))
icon("refresh", Pen().arc(12, 12, 8.4, 20, 300).line(20.4, 3.5, 20.2, 8.6, 15.2, 8.2))
icon("eye", Pen().arc(12, 19.5, 12.4, 219, 321).arc(12, 4.5, 12.4, 39, 141).circle(12, 12, 2.9))
icon("down", Pen().line(5.5, 9.5, 12, 15.5, 18.5, 9.5))
icon("sword", Pen().line(20.5, 3.5, 20, 8, 10, 18, 6, 14, 16, 4, close=True).line(4.5, 12.5, 11.5, 19.5).line(6.5, 17.5, 3.5, 20.5))
icon("shield", Pen().line(12, 2.8, 20, 5.8, 20, 11.5).arc(10.6, 11.5, 9.4, 0, 62).line(15, 19.8, 12, 21.3, 9, 19.8).arc(13.4, 11.5, 9.4, 118, 180).line(4, 11.5, 4, 5.8, 12, 2.8))
icon("dice", Pen().rect(3.5, 3.5, 20.5, 20.5, 3).dotat(8.3, 8.3, 1.5).dotat(15.7, 15.7, 1.5).dotat(12, 12, 1.5).dotat(15.7, 8.3, 1.5).dotat(8.3, 15.7, 1.5))
icon("import", Pen().line(12, 3, 12, 15).line(7, 10.5, 12, 15.5, 17, 10.5).line(4, 16, 4, 20.5, 20, 20.5, 20, 16))
print("ui sprites written to", OUT, sum(f.stat().st_size for f in OUT.iterdir()) // 1024, "kB")
if len(sys.argv) > 1:
    names = sorted(OUT.glob("i_*.png"))
    sheet = Image.new("RGBA", (12 * 72, (len(names) + 11) // 12 * 72), (26, 29, 35, 255))
    for i, f in enumerate(names):
        im = Image.open(f)
        sheet.paste(im, (i % 12 * 72 + 4, i // 12 * 72 + 4), im)
    sheet.save(sys.argv[1])
