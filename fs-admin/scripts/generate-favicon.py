"""Generate the browser favicon from the square brand icon SVG.

Source of truth is ``src/assets/icons/layout/icon.svg`` (viewBox 1024x1024,
single even-odd path, mark centred with ~10% safe margin).

Outputs:
  public/favicon.ico   16 / 32 / 48 frames (32bpp BMP), transparent glyph in
                       the light-theme brand blue (#1289B3)
  public/icon.svg      SVG favicon (same mark, fixed #1289B3); its viewBox is
                       cropped so the glyph fills 90% of the box, matching the
                       visual size of the PNG favicons

Run:  python scripts/generate-favicon.py
"""

from __future__ import annotations

import re
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
SOURCE_SVG = ROOT / "src" / "assets" / "icons" / "layout" / "icon.svg"
PUBLIC_DIR = ROOT / "public"

BRAND = (18, 137, 179)  # #1289B3，与 --fs-brand-color 一致
ICO_SIZES = [16, 32, 48]
GLYPH_RATIO = 0.92  # 页签里尽量放大图形，四边仍留 1~2px
SVG_RATIO = 0.90  # SVG favicon：与 PNG 页签图标视觉大小对齐
SUPERSAMPLE = 16

TOKEN = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|-?\d*\.?\d+(?:[eE][-+]?\d+)?")


def parse_path(d: str) -> list[list[tuple[float, float]]]:
    """Parse the even-odd SVG path into flattened polygons (absolute coords)."""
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
        elif cmd == "C":
            p1 = (num(), num())
            p2 = (num(), num())
            p3 = (num(), num())
            steps = 64
            for step in range(1, steps + 1):
                t = step / steps
                mt = 1 - t
                cur.append(
                    (
                        mt**3 * x + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0],
                        mt**3 * y + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1],
                    )
                )
            x, y = p3
        elif cmd == "Z":
            pass
        else:
            raise ValueError(f"unsupported path command: {cmd}")

    if cur:
        subpaths.append(cur)
    return subpaths


def render(polygons: list[list[tuple[float, float]]], size: int) -> Image.Image:
    xs = [p[0] for poly in polygons for p in poly]
    ys = [p[1] for poly in polygons for p in poly]
    x0, x1 = min(xs), max(xs)
    y0, y1 = min(ys), max(ys)

    hi = size * SUPERSAMPLE
    scale = hi * GLYPH_RATIO / (x1 - x0)
    ox = (hi - (x1 - x0) * scale) / 2 - x0 * scale
    oy = (hi - (y1 - y0) * scale) / 2 - y0 * scale

    acc = np.zeros((hi, hi), dtype=np.int16)
    for polygon in polygons:
        layer = Image.new("L", (hi, hi), 0)
        ImageDraw.Draw(layer).polygon(
            [(px * scale + ox, py * scale + oy) for px, py in polygon], fill=1
        )
        acc ^= np.asarray(layer, dtype=np.int16)
    mask = Image.fromarray((acc * 255).astype(np.uint8), "L").resize(
        (size, size), Image.Resampling.LANCZOS
    )
    if size <= 16:
        # 16px 下细笔画不足 2px，抬一点覆盖率，页签里才读得出形状
        mask = mask.point(lambda v: min(255, round(v * 1.45)))

    glyph = Image.new("RGBA", (size, size), (*BRAND, 0))
    glyph.putalpha(mask)
    return glyph


def bmp_frame(image: Image.Image) -> bytes:
    rgba = image.convert("RGBA")
    width, height = rgba.size
    pixels = rgba.load()
    xor_rows, mask_rows = [], []
    mask_row_bytes = ((width + 31) // 32) * 4
    for y in range(height - 1, -1, -1):
        row = bytearray()
        mask = bytearray(mask_row_bytes)
        for x in range(width):
            r, g, b, a = pixels[x, y]
            row += bytes((b, g, r, a))
            if a == 0:
                mask[x // 8] |= 0x80 >> (x % 8)
        xor_rows.append(bytes(row))
        mask_rows.append(bytes(mask))
    bitmap = b"".join(xor_rows)
    and_mask = b"".join(mask_rows)
    header = struct.pack("<IiiHHIIiiII", 40, width, height * 2, 1, 32, 0, len(bitmap), 0, 0, 0, 0)
    return header + bitmap + and_mask


def save_ico(path: Path, images: dict[int, Image.Image]) -> None:
    frames = [(size, bmp_frame(image)) for size, image in sorted(images.items())]
    header = struct.pack("<HHH", 0, 1, len(frames))
    offset = 6 + 16 * len(frames)
    entries, blob = bytearray(), bytearray()
    for size, data in frames:
        entries += struct.pack("<BBBBHHII", size, size, 0, 0, 1, 32, len(data), offset)
        blob += data
        offset += len(data)
    path.write_bytes(header + bytes(entries) + bytes(blob))


def write_svg(path: Path, d: str, polygons: list[list[tuple[float, float]]], ratio: float) -> None:
    """Square SVG favicon: crop the padded viewBox so the glyph fills ``ratio`` of the box."""
    xs = [p[0] for poly in polygons for p in poly]
    ys = [p[1] for poly in polygons for p in poly]
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    side = (max(xs) - min(xs)) / ratio
    x0, y0 = cx - side / 2, cy - side / 2
    svg = (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{x0:.1f} {y0:.1f} {side:.1f} {side:.1f}">\n'
        f'  <path fill="#{BRAND[0]:02X}{BRAND[1]:02X}{BRAND[2]:02X}" fill-rule="evenodd" d="{d}"/>\n'
        '</svg>\n'
    )
    path.write_text(svg, encoding="utf-8", newline="\n")


def main() -> None:
    d = re.search(r'\sd="([^"]+)"', SOURCE_SVG.read_text(encoding="utf-8")).group(1)
    polygons = parse_path(d)
    PUBLIC_DIR.mkdir(parents=True, exist_ok=True)
    ico_path = PUBLIC_DIR / "favicon.ico"
    save_ico(ico_path, {size: render(polygons, size) for size in ICO_SIZES})
    print(f"{ico_path.relative_to(ROOT)}: {ico_path.stat().st_size} bytes")
    svg_path = PUBLIC_DIR / "icon.svg"
    write_svg(svg_path, d, polygons, SVG_RATIO)
    print(f"{svg_path.relative_to(ROOT)}: {svg_path.stat().st_size} bytes")


if __name__ == "__main__":
    main()
