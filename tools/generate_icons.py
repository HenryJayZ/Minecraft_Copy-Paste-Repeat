#!/usr/bin/env python3
"""Generate crisp 16x16 RGBA pixel-art icons for Copy&Paste&Repeat (Horizon).

No gradients, no anti-aliasing: every pixel is placed on the 16x16 grid and the
64x64 mod icon is a nearest-neighbour upscale of the copy clipboard.
"""
from __future__ import annotations

import hashlib
import struct
import zlib
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
TEX = ROOT / "assets" / "copy_paste_repeat" / "textures" / "item"
SIZE = 16

# 16x16 RGBA palette (straight alpha).
PAL = {
    "K": (15, 23, 42, 255),      # ink outline
    "B": (51, 65, 85, 255),      # slate board
    "b": (71, 85, 105, 255),     # slate highlight
    "d": (30, 41, 59, 255),      # slate shadow
    "C": (56, 189, 248, 255),    # cyan clip
    "c": (186, 230, 253, 255),   # cyan highlight
    "D": (2, 132, 199, 255),     # cyan shadow
    "P": (248, 250, 252, 255),   # parchment
    "p": (226, 232, 240, 255),   # parchment shadow
    "G": (148, 163, 184, 255),   # parchment border
    "S": (14, 165, 233, 255),    # blue badge
    "W": (255, 255, 255, 255),   # white sparkle
    # Paste variants (teal clipboard, emerald clip)
    "T": (23, 59, 66, 255),      # teal board
    "t": (42, 90, 99, 255),      # teal highlight
    "u": (14, 42, 48, 255),      # teal shadow
    "E": (16, 185, 129, 255),    # emerald clip
    "e": (110, 231, 183, 255),   # emerald highlight
    "F": (4, 120, 87, 255),      # emerald shadow
    "M": (236, 253, 245, 255),   # mint parchment
    "m": (167, 243, 208, 255),   # mint shadow
    "A": (52, 211, 153, 255),    # emerald arrow
    "a": (209, 250, 229, 255),   # emerald arrow highlight
    "L": (134, 239, 172, 255),   # cube light
    "N": (5, 150, 105, 255),     # cube dark
    # Entity variant (amber arrow, magenta heart)
    "R": (251, 191, 36, 255),    # amber arrow
    "r": (254, 243, 199, 255),   # amber highlight
    "H": (244, 114, 182, 255),   # magenta heart
    "h": (251, 207, 232, 255),   # heart highlight
    "Q": (190, 24, 93, 255),     # heart shadow
}


def canvas() -> list[list[tuple[int, int, int, int]]]:
    return [[(0, 0, 0, 0) for _ in range(SIZE)] for _ in range(SIZE)]


def put(px: list[list[tuple[int, int, int, int]]], x: int, y: int, key: str) -> None:
    if 0 <= x < SIZE and 0 <= y < SIZE:
        px[y][x] = PAL[key]


def rect(px, x0, y0, x1, y1, key):
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            put(px, x, y, key)


def hline(px, x0, x1, y, key):
    for x in range(x0, x1 + 1):
        put(px, x, y, key)


def vline(px, x, y0, y1, key):
    for y in range(y0, y1 + 1):
        put(px, x, y, key)


def board_rounded(px, x0, y0, x1, y1, edge, hi, fill, shadow):
    """Rounded 1px outline filled rectangle."""
    hline(px, x0 + 1, x1 - 1, y0, edge)
    hline(px, x0 + 1, x1 - 1, y1, edge)
    vline(px, x0, y0 + 1, y1 - 1, edge)
    vline(px, x1, y0 + 1, y1 - 1, edge)
    rect(px, x0 + 1, y0 + 1, x1 - 1, y1 - 1, fill)
    # light top/left inner bevel, dark bottom/right inner bevel
    hline(px, x0 + 1, x1 - 2, y0 + 1, hi)
    vline(px, x0 + 1, y0 + 1, y1 - 2, hi)
    hline(px, x0 + 2, x1 - 1, y1 - 1, shadow)
    vline(px, x1 - 1, y0 + 2, y1 - 1, shadow)


def copy_icon() -> list[list[tuple[int, int, int, int]]]:
    px = canvas()
    # Clipboard board (x 2..12, y 3..14)
    board_rounded(px, 2, 3, 12, 14, "K", "b", "B", "d")
    # Top cyan clip (x 5..9, y 0..3)
    hline(px, 6, 8, 0, "K")
    put(px, 5, 1, "K"); put(px, 6, 1, "c"); put(px, 7, 1, "C"); put(px, 8, 1, "C"); put(px, 9, 1, "K")
    put(px, 5, 2, "K"); put(px, 6, 2, "C"); put(px, 7, 2, "C"); put(px, 8, 2, "D"); put(px, 9, 2, "K")
    hline(px, 6, 8, 3, "K")
    # Blank parchment sheet (x 4..11, y 5..12)
    rect(px, 4, 5, 11, 12, "G")
    rect(px, 5, 6, 10, 11, "P")
    hline(px, 5, 10, 11, "p")
    put(px, 11, 5, "p"); put(px, 10, 6, "p")
    # Crisp tiny sheet fold
    put(px, 10, 5, "G"); put(px, 11, 5, "G"); put(px, 10, 6, "p")
    # Cyan "+" copy badge (x 10..14, y 9..14)
    rect(px, 10, 9, 14, 14, "K")
    rect(px, 11, 10, 13, 13, "S")
    put(px, 12, 10, "W"); put(px, 12, 11, "W")
    put(px, 11, 11, "W"); put(px, 12, 11, "W"); put(px, 13, 11, "W")
    put(px, 12, 12, "W"); put(px, 12, 13, "W")
    # Bright corner accents for a crisp pixel sheen
    put(px, 11, 10, "c"); put(px, 11, 12, "c")
    return px


def paste_clipboard(board, hi, shadow, clip, clip_hi, clip_lo, paper, paper_shadow) -> list[list[tuple[int, int, int, int]]]:
    px = canvas()
    # Narrow clipboard (x 1..9, y 3..13) leaving room for the paste arrow and badge.
    board_rounded(px, 1, 3, 9, 13, "K", hi, board, shadow)
    hline(px, 4, 6, 0, "K")
    put(px, 3, 1, "K"); put(px, 4, 1, clip_hi); put(px, 5, 1, clip); put(px, 6, 1, clip); put(px, 7, 1, "K")
    put(px, 3, 2, "K"); put(px, 4, 2, clip); put(px, 5, 2, clip); put(px, 6, 2, clip_lo); put(px, 7, 2, "K")
    hline(px, 4, 6, 3, "K")
    # Parchment (x 3..7, y 5..11)
    rect(px, 3, 5, 7, 11, "G")
    rect(px, 4, 6, 6, 10, paper)
    hline(px, 4, 6, 10, paper_shadow)
    # Folded corner
    put(px, 7, 5, "G"); put(px, 6, 6, paper_shadow)
    return px


def draw_arrow(px, fill, hi):
    # Dark silhouette, then bright fill (shaft, head).
    for x, y in [(12, 1), (11, 2), (13, 2), (11, 3), (13, 3), (11, 4), (13, 4),
                 (10, 5), (14, 5), (10, 6), (14, 6), (11, 7), (13, 7), (12, 8)]:
        put(px, x, y, "K")
    for x, y in [(12, 2), (12, 3), (12, 4), (11, 5), (12, 5), (13, 5),
                 (11, 6), (12, 6), (13, 6), (12, 7)]:
        put(px, x, y, fill)
    # 1px highlight down the left of the shaft/head
    put(px, 11, 5, hi); put(px, 11, 6, hi); put(px, 12, 2, hi)


def paste_block_icon() -> list[list[tuple[int, int, int, int]]]:
    px = paste_clipboard("T", "t", "u", "E", "e", "F", "M", "m")
    draw_arrow(px, "A", "a")
    # Glowing emerald cube badge (x 10..14, y 10..14)
    rect(px, 10, 10, 14, 14, "K")
    rect(px, 11, 11, 13, 13, "L")
    put(px, 11, 12, "L"); put(px, 12, 12, "A"); put(px, 13, 12, "N")
    put(px, 11, 13, "A"); put(px, 12, 13, "N"); put(px, 13, 13, "N")
    # sparkle highlights
    put(px, 11, 11, "a"); put(px, 12, 11, "e")
    return px


def paste_entity_icon() -> list[list[tuple[int, int, int, int]]]:
    px = paste_clipboard("T", "t", "u", "E", "e", "F", "M", "m")
    draw_arrow(px, "R", "r")
    # Magenta heart badge (x 10..14, y 10..14)
    rect(px, 10, 10, 14, 14, "K")
    rect(px, 11, 11, 13, 13, "Q")
    # 3x3 heart in the inner panel
    put(px, 11, 11, "h"); put(px, 12, 11, "H"); put(px, 13, 11, "H")
    put(px, 11, 12, "H"); put(px, 12, 12, "H"); put(px, 13, 12, "H")
    put(px, 11, 13, "Q"); put(px, 12, 13, "H"); put(px, 13, 13, "Q")
    put(px, 10, 10, "K"); put(px, 14, 10, "K"); put(px, 10, 14, "K"); put(px, 14, 14, "K")
    return px


def to_image(px) -> Image.Image:
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    flat = [pixel for row in px for pixel in row]
    img.putdata(flat)
    return img


def png_chunks(path: Path) -> bytes:
    """Re-encode deterministically with stdlib zlib (still the same RGBA pixels)."""
    data = path.read_bytes()
    return data


def main() -> None:
    TEX.mkdir(parents=True, exist_ok=True)
    icons = {
        "wand_copy.png": to_image(copy_icon()),
        "wand_paste_block.png": to_image(paste_block_icon()),
        "wand_paste_entity.png": to_image(paste_entity_icon()),
    }
    hashes = {}
    for name, img in icons.items():
        path = TEX / name
        img.save(path, "PNG", optimize=False)
        raw = path.read_bytes()
        hashes[name] = hashlib.sha256(raw).hexdigest()
        print(f"{name}: {img.size} {img.mode} sha256={hashes[name]}")
        # ASCII preview so the pixel art can be reviewed in CI logs.
        pixels = list(img.getdata())
        reverse = {v: k for k, v in PAL.items()}
        for y in range(SIZE):
            row = "".join(reverse.get(pixels[y * SIZE + x], "." if pixels[y * SIZE + x][3] == 0 else "?") for x in range(SIZE))
            print("  " + row)
    if len(set(hashes.values())) != 3:
        raise SystemExit("icon SHA-256 values are not distinct")
    # 64x64 mod icon: nearest-neighbour upscale of the copy clipboard (crisp pixels).
    icon = icons["wand_copy.png"].resize((64, 64), Image.Resampling.NEAREST)
    icon.save(ROOT / "icon.png", "PNG", optimize=False)
    print("icon.png: 64x64 RGBA sha256=" + hashlib.sha256((ROOT / "icon.png").read_bytes()).hexdigest())


if __name__ == "__main__":
    main()
