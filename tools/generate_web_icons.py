"""Generate web/ favicons and PWA icons from the Ube launcher mark.

Geometry and colours mirror app/src/main/res: ic_launcher_ube_*_foreground.xml
(path in a 100-unit box, stroke 16) and values/colors.xml (light launcher).
Run: python tools/generate_web_icons.py
"""

import math
from pathlib import Path

from PIL import Image, ImageDraw

WEB = Path(__file__).resolve().parent.parent / "web"
BG = "#7443E6"
MARK = "#F4F0F8"
PATH = "M16,78.5 V44.5 A23,23 0 0 1 62,44.5 V74.5 L84,48.5"
STROKE = 16
# Mark spans x 8..90, y 13.5..86.5; centre it at 0.56 so it stays inside the
# maskable safe circle (radius 40%).
SCALE = 0.56
SVG_SCALE = 0.72


def mark_points():
    pts = [(16, 78.5), (16, 44.5)]
    pts += [(39 + 23 * math.cos(a), 44.5 + 23 * math.sin(a))
            for a in (math.pi + math.pi * i / 48 for i in range(1, 49))]
    return pts + [(62, 74.5), (84, 48.5)]


def png(size, scale):
    ss = 4
    px = size * ss
    img = Image.new("RGB", (px, px), BG)
    draw = ImageDraw.Draw(img)
    k = px / 100 * scale
    off = px / 2 - 49 * k, px / 2 - 50 * k
    pts = [(off[0] + x * k, off[1] + y * k) for x, y in mark_points()]
    w = STROKE * k
    draw.line(pts, fill=MARK, width=round(w))
    # Discs at every vertex give round caps/joins and close PIL's joint seams.
    for x, y in pts:
        draw.ellipse((x - w / 2, y - w / 2, x + w / 2, y + w / 2), fill=MARK)
    return img.resize((size, size), Image.LANCZOS)


def svg(scale):
    tx, ty = 50 - 49 * scale, 50 - 50 * scale
    return (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">'
        f'<rect width="100" height="100" rx="22" fill="{BG}"/>'
        f'<path transform="translate({tx:g} {ty:g}) scale({scale:g})" d="{PATH}" fill="none" '
        f'stroke="{MARK}" stroke-width="{STROKE}" stroke-linecap="round" stroke-linejoin="round"/>'
        "</svg>\n"
    )


if __name__ == "__main__":
    (WEB / "favicon.svg").write_text(svg(SVG_SCALE), encoding="utf-8")
    png(256, SVG_SCALE).save(WEB / "favicon.ico", sizes=[(16, 16), (32, 32), (48, 48)])
    png(180, SCALE).save(WEB / "apple-touch-icon.png", optimize=True)
    for size in (192, 512):
        png(size, SCALE).save(WEB / f"icon-{size}.png", optimize=True)
