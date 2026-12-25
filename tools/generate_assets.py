#!/usr/bin/env python3
"""Generate WiStream launcher/splash images (Bold W, blue default).

The repository is text-only (pushed via an API that cannot carry
binary files), so the PNG/WebP artwork is generated in CI before
Gradle runs. Geometry matches the previously committed artwork:
dark rounded tile (28% corners, #16242E -> #0D151B diagonal),
Bold W polygon in a light-to-deep blue gradient (#5EC8FF ->
#1677FF), same file names and pixel sizes as before:

  drawable-nodpi/ic_launcher_foreground.png  432x432 (tile 54%,
      centred, inside the adaptive-icon safe zone)
  drawable-nodpi/wistream_splash_logo.webp   512x512 (tile 72%)
  mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png
      48/72/96/144/192 (tile 86%, rounded corners)
  mipmap-*/ic_launcher_round.png, same sizes (full circle)

Deterministic: supersampled 4x, no randomness, no fonts.
Requires Pillow (CI installs it; `pip install Pillow` locally).
Run from the repository root:  python3 tools/generate_assets.py
"""

from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
SS = 4  # supersampling factor for smooth edges

TILE_TOP = (0x16, 0x24, 0x2E)
TILE_BOTTOM = (0x0D, 0x15, 0x1B)
W_LIGHT = (0x5E, 0xC8, 0xFF)
W_DEEP = (0x16, 0x77, 0xFF)
# Bold W polygon, 100-unit viewBox (same points as LogoMark in
# Theme.kt), inset into the tile as 0.12 + 0.76 * p / 100.
W_POINTS = [
    (12, 28), (30, 74), (46, 42), (58, 66), (72, 30),
    (88, 28), (66, 82), (52, 58), (40, 82),
]


def _lerp(a, b, t):
    return tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3))


def _diagonal_gradient(size, top, bottom):
    """Linear gradient from top-left (top) to bottom-right."""
    small = Image.new("RGB", (64, 64))
    px = small.load()
    for y in range(64):
        for x in range(64):
            px[x, y] = _lerp(top, bottom, (x + y) / 126.0)
    return small.resize((size, size), Image.BILINEAR)


def render(canvas, tile_fraction, shape):
    """One icon: transparent canvas, centred tile, Bold W.

    shape: "rounded" (28% corner radius) or "circle".
    """
    size = canvas * SS
    tile = round(size * tile_fraction)
    offset = (size - tile) // 2

    mask = Image.new("L", (size, size), 0)
    draw = ImageDraw.Draw(mask)
    if shape == "circle":
        draw.ellipse([offset, offset, offset + tile - 1,
                      offset + tile - 1], fill=255)
    else:
        draw.rounded_rectangle(
            [offset, offset, offset + tile - 1, offset + tile - 1],
            radius=round(tile * 0.28), fill=255)

    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    tile_grad = _diagonal_gradient(size, TILE_TOP, TILE_BOTTOM)
    img.paste(tile_grad, (0, 0), mask)

    w_mask = Image.new("L", (size, size), 0)
    points = [
        (offset + tile * (0.12 + 0.76 * x / 100.0),
         offset + tile * (0.12 + 0.76 * y / 100.0))
        for x, y in W_POINTS
    ]
    ImageDraw.Draw(w_mask).polygon(points, fill=255)
    w_grad = _diagonal_gradient(size, W_LIGHT, W_DEEP)
    img.paste(w_grad, (0, 0), w_mask)

    img = img.resize((canvas, canvas), Image.LANCZOS)
    # Lanczos bleeds a faint alpha fringe past the tile edge;
    # clear near-invisible pixels so the tile keeps its exact
    # size/position (transparent outside, as before).
    alpha = img.getchannel("A").point(lambda a: 0 if a < 16 else a)
    img.putalpha(alpha)
    return img


def save(img, rel_path, **kwargs):
    path = RES / rel_path
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, **kwargs)
    print(f"generated {path.relative_to(ROOT)} {img.size[0]}x{img.size[1]}")


def main():
    save(render(432, 0.54, "rounded"),
         "drawable-nodpi/ic_launcher_foreground.png")
    save(render(512, 0.72, "rounded"),
         "drawable-nodpi/wistream_splash_logo.webp",
         format="WEBP", lossless=True)
    for density, px in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                        ("xxhdpi", 144), ("xxxhdpi", 192)]:
        save(render(px, 0.86, "rounded"),
             f"mipmap-{density}/ic_launcher.png")
        save(render(px, 1.0, "circle"),
             f"mipmap-{density}/ic_launcher_round.png")


if __name__ == "__main__":
    main()
