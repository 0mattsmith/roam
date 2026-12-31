#!/usr/bin/env python3
"""
Draws the desktop app's icon and its installer's pictures from the launcher
mark, so there is one shape behind every one of them.

    python desktop/art.py        (pip install cairosvg pillow)

Writes desktop/src-tauri/icons and desktop/src-tauri/installer. The colours and
the geometry are tools/webui-icons.py's; what differs is the size of the mark.
A launcher icon leaves room for Android to cut it to any shape, and on a taskbar
that room is just a small icon.
"""
import io
import os

import cairosvg
from PIL import Image

HERE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "src-tauri")
INK = "#070B0D"  # the app's own background, so a picture has no edge against it

PLAY = '<path d="M184.4,182.15 L184.4,319.75 L254.9,250.95 Z" fill="#fff" stroke="#fff" stroke-width="22.36" stroke-linejoin="round"/>'
NEAR = '<path d="M277.27,206.23 A55.04,55.04 0 0 1 277.27,295.67" fill="none" stroke="#2DD4BF" stroke-width="{w}" stroke-linecap="round"/>'
FAR = '<path d="M285,166.7 A101.48,101.48 0 0 1 285,335.2" fill="none" stroke="#14B8A6" stroke-width="{w}" stroke-linecap="round" stroke-opacity=".9"/>'


def mark(cx, cy, scale, small=False):
    """The mark with its middle at (cx, cy). Small, it loses the outer arc: at
    sixteen pixels two arcs are one smudge."""
    middle = (244, 251) if small else (257, 251)
    arcs = NEAR.format(w=30) if small else NEAR.format(w=22.36) + FAR.format(w=22.36)
    return f'<g transform="translate({cx},{cy}) scale({scale}) translate({-middle[0]},{-middle[1]})">{PLAY}{arcs}</g>'


def draw(svg, width, height):
    return Image.open(io.BytesIO(cairosvg.svg2png(svg.encode(), output_width=width, output_height=height))).convert("RGBA")


def icon(size):
    small = size <= 24
    # Lit from the top and edged in teal, because a taskbar is dark as well.
    edge = 20 if small else 9
    svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
      <defs><linearGradient id="b" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#17544F"/><stop offset=".55" stop-color="#0D2A2B"/><stop offset="1" stop-color="#0A1417"/></linearGradient>
      <linearGradient id="e" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#5EEAD4" stop-opacity=".75"/><stop offset="1" stop-color="#0D9488" stop-opacity=".35"/></linearGradient></defs>
      <rect x="{8 + edge / 2}" y="{8 + edge / 2}" width="{496 - edge}" height="{496 - edge}" rx="112" fill="url(#b)" stroke="url(#e)" stroke-width="{edge}"/>
      {mark(256, 256, 2.05 if small else 1.72, small)}</svg>'''
    return draw(svg, size, size)


def rings(cx, cy, radii):
    """The mark's sound, carried on across the picture and fading as it goes."""
    out = ""
    for i, r in enumerate(radii):
        dx, dy = r * .57, r * .82
        out += (f'<path d="M{cx + dx},{cy - dy} A{r},{r} 0 0 1 {cx + dx},{cy + dy}" fill="none" stroke="#2DD4BF" '
                f'stroke-width="{7 + i * 1.2}" stroke-linecap="round" stroke-opacity="{.5 * .62 ** i:.3f}"/>')
    return out


def sidebar(caption):
    # Twice the size Windows asks for, and it is scaled down: at 200% a picture
    # of the right size would be scaled UP.
    return draw(f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 328 628">
      <defs><radialGradient id="g" cx=".3" cy=".36" r=".75"><stop offset="0" stop-color="#14514C"/><stop offset=".6" stop-color="#0A1D1F"/><stop offset="1" stop-color="{INK}"/></radialGradient>
      <linearGradient id="f" x1="0" x2="1"><stop offset=".55" stop-color="{INK}" stop-opacity="0"/><stop offset="1" stop-color="{INK}"/></linearGradient></defs>
      <rect width="328" height="628" fill="url(#g)"/>
      {rings(92, 226, [150, 196, 242, 288])}
      {mark(116, 226, .92)}
      <rect width="328" height="628" fill="url(#f)"/>
      <text x="38" y="540" font-family="Inter,Segoe UI,sans-serif" font-size="56" font-weight="700" letter-spacing="-1.6" fill="#E8EFF0">Roam</text>
      <text x="40" y="578" font-family="Inter,Segoe UI,sans-serif" font-size="21" fill="#9AAAB0">{caption}</text></svg>''', 328, 628)


def header():
    return draw(f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 300 114"><rect width="300" height="114" fill="{INK}"/>
      {rings(206, 57, [52, 68, 84])}{mark(214, 57, .33)}</svg>''', 300, 114)


def save(name, image):
    path = os.path.join(HERE, *name.split("/"))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if name.endswith(".bmp"):  # the installer reads 24-bit and nothing newer
        image = image.convert("RGB")
    image.save(path)


if __name__ == "__main__":
    save("icons/32x32.png", icon(32))
    save("icons/128x128.png", icon(128))
    save("icons/128x128@2x.png", icon(256))
    sizes = [16, 20, 24, 32, 40, 48, 64, 96, 128, 256]
    drawn = [icon(s) for s in sizes]
    drawn[-1].save(os.path.join(HERE, "icons", "icon.ico"), sizes=[(s, s) for s in sizes], append_images=drawn[:-1])
    save("installer/sidebar.bmp", sidebar("Your music, your Drive"))
    save("installer/header.bmp", header())
