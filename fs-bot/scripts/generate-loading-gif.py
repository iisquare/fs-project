"""Generate the transparent loading GIF from the square brand icon SVG.

The source of truth is ``src/renderer/src/assets/icons/layout/icon.svg``.
The loader keeps only the brand mark (in the client's accent blue, visible on
both light and dark page backgrounds) and adds two electrons orbiting it, so
the asset has no rectangular background and stays visually tied to the client's
brand.

Outputs:
  src/renderer/src/assets/images/app-loading.gif         animated loader
  src/renderer/src/assets/images/app-loading-static.png  reduced-motion fallback
"""

from __future__ import annotations

import math
import os
import re
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[1]
SOURCE_SVG = ROOT / "src" / "renderer" / "src" / "assets" / "icons" / "layout" / "icon.svg"
OUTPUT = ROOT / "src" / "renderer" / "src" / "assets" / "images" / "app-loading.gif"
STATIC = ROOT / "src" / "renderer" / "src" / "assets" / "images" / "app-loading-static.png"
PREVIEW = Path(os.environ.get("TEMP", str(ROOT))) / "app-loading-preview.png"

SIZE = 160
SUPERSAMPLE = 4
CANVAS = SIZE * SUPERSAMPLE
FRAMES = 60
DURATION_MS = 40
LOGO_PX = 108

MARK_COLOR = (58, 168, 214)
ELECTRON_A = (94, 203, 237)
ELECTRON_B = (45, 145, 191)

TOKEN = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|-?\d*\.?\d+(?:[eE][-+]?\d+)?")


def parse_path(d: str) -> list[list[tuple[float, float]]]:
    """Parse the SVG path into flattened polygons (absolute coordinates)."""
    tokens = TOKEN.findall(d)
    subpaths: list[list[tuple[float, float]]] = []
    cur: list[tuple[float, float]] = []
    x = y = start_x = start_y = 0.0
    cmd: str | None = None
    i = 0

    def num() -> float:
        nonlocal i
        value = float(tokens[i])
        i += 1
        return value

    while i < len(tokens):
        token = tokens[i]
        if token.isalpha():
            cmd = token
            i += 1
            if cmd in "Zz":
                if cur:
                    subpaths.append(cur)
                cur = []
                x, y = start_x, start_y
                continue

        if cmd == "M":
            x, y = num(), num()
            start_x, start_y = x, y
            if cur:
                subpaths.append(cur)
            cur = [(x, y)]
            cmd = "L"
        elif cmd == "m":
            x, y = x + num(), y + num()
            start_x, start_y = x, y
            if cur:
                subpaths.append(cur)
            cur = [(x, y)]
            cmd = "l"
        elif cmd == "L":
            x, y = num(), num()
            cur.append((x, y))
        elif cmd == "l":
            x, y = x + num(), y + num()
            cur.append((x, y))
        elif cmd == "H":
            x = num()
            cur.append((x, y))
        elif cmd == "h":
            x += num()
            cur.append((x, y))
        elif cmd == "V":
            y = num()
            cur.append((x, y))
        elif cmd == "v":
            y += num()
            cur.append((x, y))
        elif cmd in "Cc":
            rel = cmd == "c"
            p1 = (num() + (x if rel else 0), num() + (y if rel else 0))
            p2 = (num() + (x if rel else 0), num() + (y if rel else 0))
            p3 = (num() + (x if rel else 0), num() + (y if rel else 0))
            steps = 96
            for step in range(1, steps + 1):
                t = step / steps
                mt = 1 - t
                bx = mt**3 * x + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
                by = mt**3 * y + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
                cur.append((bx, by))
            x, y = p3
        else:
            raise ValueError(f"unsupported path command: {cmd}")

    if cur:
        subpaths.append(cur)
    return subpaths


def rasterize_mark(size: int) -> Image.Image:
    """Rasterize the even-odd logo path into an anti-aliased coverage mask."""
    d = re.search(r'\sd="([^"]+)"', SOURCE_SVG.read_text(encoding="utf-8")).group(1)
    subpaths = parse_path(d)
    acc = np.zeros((size, size), dtype=np.int16)
    for polygon in subpaths:
        layer = Image.new("L", (size, size), 0)
        ImageDraw.Draw(layer).polygon(polygon, fill=1)
        acc ^= np.asarray(layer, dtype=np.int16)
    return Image.fromarray((acc * 255).astype(np.uint8), "L")


def build_mark() -> Image.Image:
    """Brand mark trimmed to its bounds, centered on a square with a small margin."""
    hi = rasterize_mark(1024)
    bounds = hi.getbbox()
    if bounds is None:
        raise RuntimeError("The brand logo rendered an empty shape")
    glyph = hi.crop(bounds)
    width, height = glyph.size
    side = round(max(width, height) * 1.03)
    square_mask = Image.new("L", (side, side), 0)
    square_mask.paste(glyph, ((side - width) // 2, (side - height) // 2))

    target = LOGO_PX * SUPERSAMPLE
    mask = square_mask.resize((target, target), Image.Resampling.LANCZOS)
    mark = Image.merge(
        "RGBA",
        (
            *[Image.new("L", (target, target), channel) for channel in MARK_COLOR],
            mask,
        ),
    )
    return mark


def orbit_point(angle: float, radius_x: float, radius_y: float, rotation: float) -> tuple[float, float]:
    x = math.cos(angle) * radius_x
    y = math.sin(angle) * radius_y
    cos_r = math.cos(rotation)
    sin_r = math.sin(rotation)
    return x * cos_r - y * sin_r, x * sin_r + y * cos_r


def render_frame(mark: Image.Image, index: int) -> Image.Image:
    progress = index / FRAMES
    phase = progress * math.tau
    frame = Image.new("RGBA", (CANVAS, CANVAS), (0, 0, 0, 0))
    draw = ImageDraw.Draw(frame)

    # The mark breathes very slightly and floats by a couple of pixels.
    pulse = 1.0 + 0.022 * math.sin(phase)
    float_y = 2.0 * math.sin(phase - math.pi / 2)
    logo_size = round(mark.width * pulse)
    logo = mark.resize((logo_size, logo_size), Image.Resampling.LANCZOS)
    logo = logo.rotate(
        1.5 * math.sin(phase),
        resample=Image.Resampling.BICUBIC,
        expand=True,
    )
    frame.alpha_composite(
        logo,
        (
            (CANVAS - logo.width) // 2,
            round((CANVAS - logo.height) / 2 + float_y * SUPERSAMPLE),
        ),
    )

    center = CANVAS / 2
    radius_x = 70.0 * SUPERSAMPLE
    radius_y = 43.0 * SUPERSAMPLE
    rotation = math.radians(-21)

    # Two electrons with short trails: smaller trailing dots read as motion
    # without relying on alpha, which GIF cannot blend.
    for base_angle, color, head_radius, direction in (
        (phase, ELECTRON_A, 5.0, 1.0),
        (phase + math.pi, ELECTRON_B, 4.2, 1.0),
    ):
        for trail, scale in ((0.0, 1.0), (-0.055, 0.68), (-0.105, 0.44), (-0.15, 0.24)):
            angle = base_angle + direction * trail
            x, y = orbit_point(angle, radius_x, radius_y, rotation)
            radius = head_radius * scale * SUPERSAMPLE
            draw.ellipse(
                (
                    center + x - radius,
                    center + y - radius,
                    center + x + radius,
                    center + y + radius,
                ),
                fill=(*color, 255),
            )
            if trail == 0.0:
                glint = radius * 0.36
                draw.ellipse(
                    (
                        center + x - glint,
                        center + y - glint,
                        center + x + glint,
                        center + y + glint,
                    ),
                    fill=(238, 252, 255, 255),
                )

    return frame.resize((SIZE, SIZE), Image.Resampling.LANCZOS)


def to_gif_frame(frame: Image.Image) -> Image.Image:
    alpha = frame.getchannel("A").point(lambda value: 255 if value >= 112 else 0)
    palette = frame.convert("RGB").quantize(colors=255, method=Image.Quantize.MEDIANCUT)
    colors = palette.getpalette() or []
    colors += [0, 0, 0] * (768 - len(colors))
    palette.putpalette(colors[:768])
    transparent = alpha.point(lambda value: 255 if value == 0 else 0)
    palette.paste(255, mask=transparent)
    return palette


def main() -> None:
    mark = build_mark()
    render_frame(mark, 0).save(STATIC, optimize=True)
    frames = [to_gif_frame(render_frame(mark, index)) for index in range(FRAMES)]

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    frames[0].save(
        OUTPUT,
        save_all=True,
        append_images=frames[1:],
        duration=DURATION_MS,
        loop=0,
        transparency=255,
        disposal=2,
        optimize=True,
    )

    # Four-frame contact sheet for visual review.
    samples = [render_frame(mark, index) for index in (0, 15, 30, 45)]
    sheet = Image.new("RGB", (SIZE * len(samples), SIZE), (247, 249, 252))
    for offset, sample in enumerate(samples):
        sheet.paste(sample, (offset * SIZE, 0), sample)
    sheet.save(PREVIEW)

    print(f"gif: {OUTPUT}")
    print(f"static: {STATIC}")
    print(f"preview: {PREVIEW}")
    print(f"size: {OUTPUT.stat().st_size} bytes")


if __name__ == "__main__":
    main()
