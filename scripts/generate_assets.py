#!/usr/bin/env python3
"""Deterministically generates all pixel-art textures for Copy&Paste&Repeat.

All item textures are hand-placed 16x16 RGBA pixel art: transparent background,
1px dark outline, no anti-aliasing and no blur.
"""
from __future__ import annotations

import hashlib
import json
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "src/main/resources/assets/copy_paste_repeat"
ITEM_TEX = ASSETS / "textures/item"
ITEM_MODELS = ASSETS / "models/item"
ITEMS = ASSETS / "items"

PALETTE = {
    ".": (0, 0, 0, 0),
    "#": (21, 24, 34, 255),       # dark outline
    "w": (218, 161, 92, 255),     # warm wood
    "d": (178, 117, 59, 255),     # wood shade
    "k": (122, 75, 36, 255),      # wood deep shade
    "p": (251, 242, 216, 255),    # parchment
    "s": (229, 212, 172, 255),    # parchment shade
    "t": (122, 94, 62, 255),      # ink / parchment lines
    "c": (224, 234, 245, 255),    # bright iron
    "m": (143, 160, 181, 255),    # iron shade
    "n": (90, 104, 123, 255),     # iron dark
    "T": (52, 103, 110, 255),     # teal board
    "q": (38, 79, 86, 255),       # teal board shade
    "Q": (25, 54, 61, 255),       # teal board deep shade
    "g": (58, 228, 142, 255),     # emerald
    "G": (185, 255, 218, 255),    # emerald highlight
    "e": (14, 128, 76, 255),      # emerald shade
    "a": (255, 178, 46, 255),     # amber
    "A": (255, 230, 155, 255),    # amber highlight
    "b": (148, 83, 12, 255),      # amber shade
    "M": (255, 79, 216, 255),     # magenta
    "H": (255, 111, 168, 255),    # heart pink
    "h": (255, 190, 219, 255),    # heart highlight
    "D": (143, 29, 113, 255),     # magenta shade
    "C": (53, 220, 255, 255),     # cyan badge
    "L": (184, 248, 255, 255),    # cyan light
    "B": (13, 126, 158, 255),     # cyan dark
    "z": (125, 249, 255, 255),    # glow cube light
    "x": (39, 182, 214, 255),     # glow cube mid
    "v": (17, 92, 124, 255),      # glow cube dark
    "W": (255, 255, 255, 255),    # pure white sparkle
}


def canvas() -> list[list[str]]:
    return [["." for _ in range(16)] for _ in range(16)]


def put(grid: list[list[str]], x: int, y: int, ch: str) -> None:
    if 0 <= x < 16 and 0 <= y < 16:
        grid[y][x] = ch


def rect(grid: list[list[str]], x0: int, y0: int, x1: int, y1: int, ch: str) -> None:
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            put(grid, x, y, ch)


def frame(grid: list[list[str]], x0: int, y0: int, x1: int, y1: int, ch: str = "#") -> None:
    for x in range(x0, x1 + 1):
        put(grid, x, y0, ch)
        put(grid, x, y1, ch)
    for y in range(y0, y1 + 1):
        put(grid, x0, y, ch)
        put(grid, x1, y, ch)


def stamp(grid: list[list[str]], x0: int, y0: int, lines: list[str]) -> None:
    for dy, line in enumerate(lines):
        for dx, ch in enumerate(line):
            if ch != ".":
                put(grid, x0 + dx, y0 + dy, ch)


def to_image(grid: list[list[str]]) -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for y in range(16):
        for x in range(16):
            px[x, y] = PALETTE[grid[y][x]]
    return img


# ---------------------------------------------------------------------------
# 1) COPY: warm wooden clipboard + blank parchment + cyan/blue "+" badge
# ---------------------------------------------------------------------------
def make_wand_copy() -> Image.Image:
    g = canvas()

    # Clipboard board (x=1..10, y=2..14) with clipped corners.
    frame(g, 1, 2, 10, 14)
    for x, y in ((1, 2), (10, 2), (1, 14), (10, 14)):
        put(g, x, y, ".")
    # dark corner cuts, one pixel inward
    for x, y in ((2, 3), (9, 3), (2, 13), (9, 13)):
        put(g, x, y, "#")
    rect(g, 2, 4, 9, 12, "w")
    rect(g, 2, 4, 2, 12, "w")
    rect(g, 9, 4, 9, 12, "d")
    rect(g, 3, 13, 8, 13, "d")
    rect(g, 2, 4, 9, 4, "w")
    # wood grain accents
    for x, y in ((2, 6), (2, 10), (9, 7), (9, 11), (3, 13), (7, 13)):
        put(g, x, y, "k")

    # Metal clip at top center (x=4..7, y=0..3)
    stamp(g, 4, 0, [
        ".####.",
        "#cmn#.",
        "#cmn#.",
        ".####.",
    ])
    # tidy clip width to 4 (x=4..7): make outer 4x4 dark frame with iron core
    for y in range(4):
        for x in range(4, 8):
            put(g, x, y, ".")
    frame(g, 4, 0, 7, 2)
    put(g, 5, 1, "c")
    put(g, 6, 1, "m")
    put(g, 5, 2, "m")
    put(g, 6, 2, "n")
    put(g, 4, 3, "#")
    put(g, 7, 3, "#")
    put(g, 5, 3, "c")
    put(g, 6, 3, "m")

    # Blank parchment sheet (x=3..8, y=5..12)
    frame(g, 3, 5, 8, 12)
    rect(g, 4, 6, 7, 11, "p")
    rect(g, 4, 11, 7, 11, "s")
    put(g, 7, 6, "s")
    put(g, 7, 7, "s")
    put(g, 7, 8, "s")
    put(g, 7, 9, "s")
    # subtle ruled lines (blank sheet)
    for x in (4, 5, 6):
        put(g, x, 8, "s")
    for x in (4, 5):
        put(g, x, 10, "s")

    # Cyan/blue "+" badge at lower-right (5x5, x=10..14, y=9..13)
    stamp(g, 10, 9, [
        ".###.",
        "#LLC#",
        "#LCL#",
        "#CBB#",
        ".###.",
    ])
    # crisp plus in the center
    put(g, 12, 10, "W")
    put(g, 11, 11, "W")
    put(g, 12, 11, "W")
    put(g, 13, 11, "L")
    put(g, 12, 12, "B")
    put(g, 10, 11, "C")
    put(g, 14, 11, "B")

    # tiny sparkle at upper right
    put(g, 13, 3, "L")
    put(g, 12, 4, "C")
    put(g, 14, 4, "C")
    put(g, 13, 5, "B")

    return to_image(g)


# ---------------------------------------------------------------------------
# 2) PASTE BLOCK: darker teal/iron clipboard + emerald arrow + glowing cube
# ---------------------------------------------------------------------------
def draw_paste_clipboard(g: list[list[str]]) -> None:
    # Compact darker teal/iron clipboard on the left (x=1..8, y=2..14)
    frame(g, 1, 2, 8, 14)
    for x, y in ((1, 2), (8, 2), (1, 14), (8, 14)):
        put(g, x, y, ".")
    for x, y in ((2, 3), (7, 3), (2, 13), (7, 13)):
        put(g, x, y, "#")
    rect(g, 2, 4, 7, 12, "T")
    rect(g, 2, 4, 2, 12, "T")
    rect(g, 7, 4, 7, 12, "q")
    rect(g, 3, 13, 6, 13, "q")
    # inner inset panel
    rect(g, 3, 6, 6, 11, "q")
    rect(g, 4, 7, 5, 10, "Q")
    # teal edge highlights
    put(g, 3, 4, "q")
    put(g, 4, 4, "q")
    put(g, 5, 4, "q")
    put(g, 6, 4, "T")

    # Iron clip at top (x=3..6, y=0..2)
    frame(g, 3, 0, 6, 2)
    put(g, 4, 1, "c")
    put(g, 5, 1, "m")
    put(g, 3, 2, "#")
    put(g, 6, 2, "#")
    put(g, 4, 2, "m")
    put(g, 5, 2, "n")
    # iron rivets
    put(g, 2, 12, "m")
    put(g, 7, 12, "n")


def draw_down_arrow(g: list[list[str]], shaft: str, light: str, shade: str, outline: str = "#") -> None:
    # 5 wide x 8 tall arrow at x=9..13, y=2..9, pointing down.
    stamp(g, 9, 2, [
        f"..{outline}{outline}{outline}..",
        f".{outline}{light}{shaft}{outline}.",
        f".{outline}{light}{shaft}{outline}.",
        f"{outline}{light}{shaft}{shaft}{outline}",
        f"{outline}{light}{shaft}{shade}{outline}",
        f".{outline}{shaft}{shade}{outline}.",
        f"..{outline}{shaft}{outline}..",
        f"...{outline}{outline}...",
    ])


def make_wand_paste_block() -> Image.Image:
    g = canvas()
    draw_paste_clipboard(g)
    draw_down_arrow(g, "G", "G", "e")
    # re-color emerald arrow body (draw_down_arrow with G/g/e)
    # Our arrow uses light=G, shaft=G -> too pale; replace interior shaft with g for richness.
    for y in range(2, 10):
        for x in range(9, 14):
            if g[y][x] == "G":
                g[y][x] = "g"
    # highlight column & shade column
    for y in (3, 4, 5, 6):
        put(g, 10, y, "G")
    for y in (5, 6, 7):
        put(g, 12, y, "e")
    put(g, 11, 8, "e")
    put(g, 12, 4, "e")

    # Tiny glowing cube at bottom right (x=9..14, y=11..15? keep y=10..14)
    stamp(g, 9, 10, [
        "..###.",
        ".#zzz#",
        "#zzxxx#",
        "#zxxxx#",
        ".#####.",
    ])
    # The stamp above is 6 wide/5 tall, make a clean 6x5 isometric-ish cube:
    # Row0 top edge, row1 top face, row2-3 front faces, row4 bottom.
    for y in range(10, 15):
        for x in range(9, 15):
            put(g, x, y, ".")
    stamp(g, 9, 10, [
        ".####.",
        "#zzzx#",
        "#zxxx#",
        "#xxvx#",
        ".####.",
    ])
    # bright glow core + corner sparkles
    put(g, 11, 11, "W")
    put(g, 12, 11, "z")
    put(g, 11, 12, "z")
    put(g, 12, 12, "x")
    put(g, 10, 12, "x")
    put(g, 13, 12, "v")
    put(g, 11, 13, "v")
    put(g, 12, 13, "v")
    # glow motes
    put(g, 15, 10, "z")
    put(g, 15, 14, "x")
    put(g, 8, 9, "G")
    put(g, 14, 9, "G")
    put(g, 15, 8, "z")

    return to_image(g)


# ---------------------------------------------------------------------------
# 3) PASTE ENTITY: teal/iron clipboard + amber/magenta arrow + heart badge
# ---------------------------------------------------------------------------
def make_wand_paste_entity() -> Image.Image:
    g = canvas()
    draw_paste_clipboard(g)
    # Amber arrow with magenta outline tint at top? Keep dark outline with amber body.
    draw_down_arrow(g, "a", "A", "b")
    # body shading
    for y in (3, 4, 5, 6):
        put(g, 10, y, "A")
    for y in (4, 5, 6, 7):
        put(g, 12, y, "b")
    put(g, 11, 7, "b")
    put(g, 11, 8, "b")
    # magenta collar accents on arrow shaft
    put(g, 9, 5, "M")
    put(g, 13, 5, "M")
    put(g, 11, 2, "M")
    put(g, 11, 3, "M")

    # Heart / mob-spark badge (x=9..14, y=9..14)
    stamp(g, 9, 9, [
        ".##.##.",
        "#hHHHH#",
        "#HHMHH#",
        ".#HHH#.",
        "..#H#..",
        "...#...",
    ])
    # highlight + magenta spark core
    put(g, 10, 10, "W")
    put(g, 11, 10, "h")
    put(g, 12, 11, "M")
    put(g, 11, 11, "H")
    put(g, 11, 12, "D")
    # amber/magenta sparkles around badge
    put(g, 15, 8, "M")
    put(g, 15, 9, "A")
    put(g, 14, 8, "A")
    put(g, 14, 15, "M")
    put(g, 8, 9, "M")
    put(g, 15, 14, "A")
    put(g, 9, 15, "A")

    return to_image(g)


# ---------------------------------------------------------------------------
# 64x64 mod icon: crisp nearest-neighbour scaled copy wand on rounded badge
# ---------------------------------------------------------------------------
def make_icon(copy_img: Image.Image) -> Image.Image:
    size = 64
    icon = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    px = icon.load()
    # rounded-square gradient background (crisp, no blur)
    for y in range(size):
        for x in range(size):
            # rounded corners radius 11
            dx = 0
            dy = 0
            cx = 10 if x < 11 else (size - 11 if x >= size - 11 else None)
            cy = 10 if y < 11 else (size - 11 if y >= size - 11 else None)
            if cx is not None and cy is not None:
                dx = x - cx
                dy = y - cy
                if dx * dx + dy * dy > 11 * 11:
                    continue
            t = (x + y) / (2 * (size - 1))
            r = int(25 + 18 * t)
            g = int(42 + 34 * (1 - t))
            b = int(86 + 56 * (1 - t))
            # subtle checker dither for pixel-art texture
            if (x // 4 + y // 4) % 2 == 0:
                r += 5
                g += 5
                b += 5
            px[x, y] = (min(r, 255), min(g, 255), min(b, 255), 255)
    # crisp border
    for i in range(size):
        for j in (0, size - 1):
            if icon.getpixel((i, j))[3]:
                icon.putpixel((i, j), (15, 20, 38, 255))
            if icon.getpixel((j, i))[3]:
                icon.putpixel((j, i), (15, 20, 38, 255))
    # inner cyan frame
    for i in range(4, size - 4):
        for j in (3, size - 4):
            if icon.getpixel((i, j))[3]:
                icon.putpixel((i, j), (53, 220, 255, 255) if i % 2 == 0 else (31, 146, 181, 255))
            if icon.getpixel((j, i))[3]:
                icon.putpixel((j, i), (53, 220, 255, 255) if i % 2 == 0 else (31, 146, 181, 255))
    # scale copy wand 3x -> 48x48, center at (8,8)
    scaled = copy_img.resize((48, 48), Image.Resampling.NEAREST)
    icon.alpha_composite(scaled, (8, 8))
    # corner star sparkles in cyan/amber
    for x, y, c in ((6, 8, (255, 255, 255, 255)), (57, 9, (255, 230, 155, 255)), (55, 55, (184, 248, 255, 255))):
        icon.putpixel((x, y), c)
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            if 0 <= x + dx < size and 0 <= y + dy < size:
                if icon.getpixel((x + dx, y + dy))[3]:
                    icon.putpixel((x + dx, y + dy), c)
    return icon


def write_models() -> None:
    ITEM_MODELS.mkdir(parents=True, exist_ok=True)
    for name in ("wand_copy", "wand_paste_block", "wand_paste_entity"):
        (ITEM_MODELS / f"{name}.json").write_text(json.dumps({
            "parent": "minecraft:item/generated",
            "textures": {"layer0": f"copy_paste_repeat:item/{name}"}
        }, indent=2) + "\n", encoding="utf-8")

    ITEMS.mkdir(parents=True, exist_ok=True)
    definition = {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:custom_model_data",
            "cases": [
                {"when": "copy", "model": {"type": "minecraft:model", "model": "copy_paste_repeat:item/wand_copy"}},
                {"when": "paste_block", "model": {"type": "minecraft:model", "model": "copy_paste_repeat:item/wand_paste_block"}},
                {"when": "paste_entity", "model": {"type": "minecraft:model", "model": "copy_paste_repeat:item/wand_paste_entity"}}
            ],
            "fallback": {"type": "minecraft:model", "model": "copy_paste_repeat:item/wand_copy"}
        }
    }
    (ITEMS / "copy_paste_wand.json").write_text(json.dumps(definition, indent=2) + "\n", encoding="utf-8")


def main() -> None:
    ITEM_TEX.mkdir(parents=True, exist_ok=True)
    copy_img = make_wand_copy()
    block_img = make_wand_paste_block()
    entity_img = make_wand_paste_entity()
    icon_img = make_icon(copy_img)

    outputs = {
        ITEM_TEX / "wand_copy.png": copy_img,
        ITEM_TEX / "wand_paste_block.png": block_img,
        ITEM_TEX / "wand_paste_entity.png": entity_img,
        ASSETS / "icon.png": icon_img,
    }
    hashes = {}
    for path, img in outputs.items():
        img.save(path, format="PNG", optimize=False)
        data = path.read_bytes()
        hashes[str(path.relative_to(ROOT))] = hashlib.sha256(data).hexdigest()
        print(f"{path.relative_to(ROOT)}: size={img.size} mode={img.mode} bytes={len(data)} sha256={hashes[str(path.relative_to(ROOT))]}")
    assert len({hashes[k] for k in hashes if "textures/item" in k}) == 3, "item textures must be distinct"
    write_models()
    print("models and item definition written")


if __name__ == "__main__":
    main()
