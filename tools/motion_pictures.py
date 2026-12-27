#!/usr/bin/env python3
import sys
from pathlib import Path
from effect_thumbs import photo

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "shared/assets/motions"
SIDE = 256
PICTURES = {
    "move": "landscape", "bounce": "flower", "shake": "portrait", "blurshake": "meadow", "split": "colour",
    "glitch": "city", "light": "cozy", "blur": "detail", "motionblur": "sunset", "warp": "jellyfish", "flip": "balloon",
}

if __name__ == "__main__":
    work = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/motion-pictures"
    work.mkdir(parents=True, exist_ok=True)
    OUT.mkdir(exist_ok=True)
    made = {}
    for name, source in PICTURES.items():
        photo(source, work, made, SIDE).save(OUT / f"{name}.webp", quality=82, method=6)
        print(name, (OUT / f"{name}.webp").stat().st_size)
