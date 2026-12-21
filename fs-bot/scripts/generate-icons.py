"""Generate the desktop / window icons from the square brand icon SVG.

Source of truth is ``src/renderer/src/assets/icons/layout/icon.svg`` (viewBox
1024x1024, single even-odd path, mark centred with ~10% safe margin).  The
icon keeps the existing client badge: a dark rounded square carrying the light
brand mark, so the taskbar / dock / installer icons stay instantly
recognisable while the mark itself matches the in-app logo.

Outputs:
  build/icon.png       electron-builder icon (512)
  build/icon.ico       Windows multi-size icon (small sizes as classic BMP frames)
  build/icon.icns      macOS icon
  resources/icon.png   runtime window / drag icon (512, imported by main)
  resources/icon.ico   runtime Windows window / taskbar icon (imported by main)
"""

from __future__ import annotations

import io
import re
import struct
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
LOGO_SVG = ROOT / "src" / "renderer" / "src" / "assets" / "icons" / "layout" / "icon.svg"
BUILD_DIR = ROOT / "build"
RESOURCES_DIR = ROOT / "resources"

MASTER = 1024
SUPERSAMPLE = 4
BADGE_INSET = 8
BADGE_RADIUS = 170
BADGE_COLOR = (43, 46, 58, 255)  # #2B2E3A，沿用原有深色圆角底
MARK_COLOR = (159, 234, 249, 255)  # #9FEAF9，沿用原有亮色标志
# 标志在 viewBox 中宽 819、高 730 且居中（icon.svg 自带安全边距）；按宽度占比缩放到徽章内部。
# 0.86 让图形占到整个图标宽度的 84%，任务栏 / 桌面里不显小，又不会顶出深色圆角底。
MARK_WIDTH_RATIO = 0.86

ICO_SIZES = [16, 24, 32, 48, 64, 128, 256]
# 256 及以上用 PNG 压缩（Vista+ 支持，体积小）；小尺寸用经典 32bpp BMP，
# Windows 资源管理器 / 任务栏 / NSIS 对小图标只认 DIB 条目，PNG 条目会导致回退到默认图标
ICO_PNG_MIN_SIZE = 256
ICNS_SIZES = [32, 64, 128, 256, 512, 1024]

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


def rasterize_logo(svg_text: str, size: int) -> Image.Image:
    """Rasterize the even-odd logo path into an anti-aliased ``L`` coverage mask."""
    d = re.search(r'\sd="([^"]+)"', svg_text).group(1)
    subpaths = parse_path(d)
    hi = size * SUPERSAMPLE
    scale = hi / 1024.0
    acc = np.zeros((hi, hi), dtype=np.int16)
    for polygon in subpaths:
        layer = Image.new("L", (hi, hi), 0)
        ImageDraw.Draw(layer).polygon([(px * scale, py * scale) for px, py in polygon], fill=1)
        acc ^= np.asarray(layer, dtype=np.int16)
    mask = Image.fromarray((acc * 255).astype(np.uint8), "L")
    return mask.resize((size, size), Image.Resampling.LANCZOS)


def build_master() -> Image.Image:
    svg_text = LOGO_SVG.read_text(encoding="utf-8")
    badge_size = MASTER - BADGE_INSET * 2

    master = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    ImageDraw.Draw(master).rounded_rectangle(
        (BADGE_INSET, BADGE_INSET, MASTER - BADGE_INSET - 1, MASTER - BADGE_INSET - 1),
        radius=BADGE_RADIUS,
        fill=BADGE_COLOR,
    )

    full_mask = rasterize_logo(svg_text, MASTER)
    bounds = full_mask.getbbox()
    if bounds is None:
        raise RuntimeError("icon.svg rendered an empty shape")
    glyph_width = bounds[2] - bounds[0]
    target = round(badge_size * MARK_WIDTH_RATIO)
    scaled_size = round(MASTER * target / glyph_width)
    mask = full_mask.resize((scaled_size, scaled_size), Image.Resampling.LANCZOS)

    # viewBox 中标志本身水平/垂直居中，直接居中放置即可
    offset = (MASTER - scaled_size) // 2
    glyph = Image.merge(
        "RGBA",
        (
            *[Image.new("L", (scaled_size, scaled_size), channel) for channel in MARK_COLOR[:3]],
            mask,
        ),
    )
    mark = Image.new("RGBA", (MASTER, MASTER), (0, 0, 0, 0))
    mark.paste(glyph, (offset, offset))
    master.alpha_composite(mark)
    return master


def resize(master: Image.Image, size: int) -> Image.Image:
    return master.resize((size, size), Image.Resampling.LANCZOS)


def bmp_frame(image: Image.Image) -> bytes:
    """Encode a classic 32bpp BMP ICO frame (BITMAPINFOHEADER + BGRA pixels + AND mask)."""
    rgba = image.convert("RGBA")
    width, height = rgba.size
    pixels = rgba.load()

    xor_rows = []
    mask_row_bytes = ((width + 31) // 32) * 4
    mask_rows = []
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
    header = struct.pack(
        "<IiiHHIIiiII", 40, width, height * 2, 1, 32, 0, len(bitmap), 0, 0, 0, 0
    )
    return header + bitmap + and_mask


def png_frame(image: Image.Image) -> bytes:
    buffer = io.BytesIO()
    image.save(buffer, format="PNG", optimize=True)
    return buffer.getvalue()


def save_ico(path: Path, images: dict[int, Image.Image]) -> None:
    """Write a multi-size .ico: DIB frames for small sizes, PNG for the 256 frame."""
    frames = []
    for size in sorted(images):
        image = images[size]
        data = png_frame(image) if size >= ICO_PNG_MIN_SIZE else bmp_frame(image)
        frames.append((size, data))

    header = struct.pack("<HHH", 0, 1, len(frames))
    offset = 6 + 16 * len(frames)
    entries = bytearray()
    blob = bytearray()
    for size, data in frames:
        dimension = size if size < 256 else 0
        entries += struct.pack(
            "<BBBBHHII", dimension, dimension, 0, 0, 1, 32, len(data), offset
        )
        blob += data
        offset += len(data)
    path.write_bytes(header + bytes(entries) + bytes(blob))


def main() -> None:
    master = build_master()

    png = resize(master, 512)
    BUILD_DIR.mkdir(parents=True, exist_ok=True)
    RESOURCES_DIR.mkdir(parents=True, exist_ok=True)
    png.save(BUILD_DIR / "icon.png", optimize=True)
    png.save(RESOURCES_DIR / "icon.png", optimize=True)

    ico_images = {size: resize(master, size) for size in ICO_SIZES}
    save_ico(BUILD_DIR / "icon.ico", ico_images)
    # Windows 窗口 / 任务栏图标要按 DPI 取多尺寸，运行时也放一份 ICO（见 main/index.ts）
    save_ico(RESOURCES_DIR / "icon.ico", ico_images)

    icns_images = {size: resize(master, size) for size in ICNS_SIZES}
    icns_images[ICNS_SIZES[-1]].save(
        BUILD_DIR / "icon.icns",
        format="ICNS",
        append_images=[icns_images[size] for size in ICNS_SIZES[:-1]],
    )

    for path in (
        BUILD_DIR / "icon.png",
        BUILD_DIR / "icon.ico",
        BUILD_DIR / "icon.icns",
        RESOURCES_DIR / "icon.png",
        RESOURCES_DIR / "icon.ico",
    ):
        print(f"{path.relative_to(ROOT)}: {path.stat().st_size} bytes")


if __name__ == "__main__":
    main()
