#!/usr/bin/env python3
import sys
from pathlib import Path

from PIL import Image, ImageDraw
from effect_thumbs import photo

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "shared/assets/presets/placeholders"
SIDE = 1080
BIG = SIDE * 2
PHOTOS = {"hills": "landscape", "city": "city", "ocean": "sunset"}


def gradient(top, bottom, size=BIG):
    image = Image.new("RGB", (size, size))
    draw = ImageDraw.Draw(image)
    for y in range(size):
        t = y / (size - 1)
        draw.line([(0, y), (size, y)], fill=tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return image


def shapes():
    image = gradient((255, 236, 210), (200, 225, 255))
    draw = ImageDraw.Draw(image)
    draw.ellipse([180, 220, 1060, 1100], fill=(255, 112, 120))
    draw.rounded_rectangle([1050, 260, 1880, 1090], radius=160, fill=(70, 120, 255))
    draw.polygon([(420, 1950), (980, 1050), (1540, 1950)], fill=(255, 196, 60))
    draw.ellipse([1380, 1240, 1980, 1840], outline=(40, 190, 140), width=90)
    draw.rounded_rectangle([160, 1300, 560, 1700], radius=60, fill=(150, 90, 230))
    return image.resize((SIDE, SIDE), Image.LANCZOS)


def main():
    work = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/preset-placeholders"
    work.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(parents=True, exist_ok=True)
    for name in ("hills", "city", "shapes", "ocean"):
        target = OUT / f"{name}.webp"
        image = photo(PHOTOS[name], work, {}, SIDE, 2400) if name in PHOTOS else shapes()
        image.save(target, "WEBP", quality=80, method=6)
        print(target.relative_to(ROOT), target.stat().st_size)


if __name__ == "__main__":
    main()
