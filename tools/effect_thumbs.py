#!/usr/bin/env python3
import argparse
import html
import json
import math
import os
import random
import re
import struct
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import tempfile
import wave
from concurrent.futures import ProcessPoolExecutor
from io import BytesIO
from pathlib import Path
import numpy
from PIL import Image, ImageChops, ImageColor, ImageDraw, ImageStat
from sdk import PACKAGE, adb_command

ROOT = Path(__file__).resolve().parents[1]
PACK = ROOT / "shared/assets/effects"
SLOW = ROOT / "android/src/compat/slow-assets/effects/thumb"
SHOWCASE = json.loads((ROOT / "tools/effect_showcase.json").read_text())
ADB = adb_command()
PKG = PACKAGE
APP_DIR = "files/effect-thumbs"
APP_PATH = f"/data/user/0/{PKG}/{APP_DIR}"
BEAT = "files/media/effect-thumbs-beat.wav"
OUT_DIR = f"/sdcard/Android/data/{PKG}/files"
RENDER, THUMB, MOVIE, SAME = 384, 192, 540, 2.0
PING_FPS, CHUNK, WORKERS, STALL = 120, 1200, 4, 150
MOVIE_BYTES, MOVIE_MAX, MOVIE_TOTAL = 85_000, 180_000, 14_000_000
BACKDROP = (0x2B, 0x2F, 0x38, 255)
HERO, HERO_QUALITY = 720, 55
SAMPLE = 512
OPTION = 128
BASE_FPS, ANIM_FPS, ANIM_BYTES, SLOW_BYTES, PRESET_FRAMES = 12, 30, 400_000, 150_000, 30
FREE = {"cc0", "pd"}
CREDITED = {"cc-by-3.0", "cc-by-4.0"}
EASE = "cubicBezier 0.37 0 0.63 1"
TYPES = {"point": "vec2", "color": "color", "switch": "bool", "text": "string"}
UA = {"User-Agent": "AbsentMotion-effect-thumbs/1.0"}


def adb(*args):
    return subprocess.run(ADB + [str(a) for a in args], check=True, capture_output=True, text=True).stdout


def push(local, name):
    adb("push", local, f"/data/local/tmp/am-{name}")
    adb("shell", "run-as", PKG, "cp", f"/data/local/tmp/am-{name}", f"{APP_DIR}/{name}")
    adb("shell", "rm", f"/data/local/tmp/am-{name}")


def fetch(url):
    return urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=120).read()


def download(title, path, credit=None, width=960):
    query = urllib.parse.urlencode({"action": "query", "titles": title, "prop": "imageinfo", "iiprop": "url|extmetadata",
                                    "iiurlwidth": width, "format": "json", "formatversion": 2})
    info = json.loads(fetch("https://commons.wikimedia.org/w/api.php?" + query))["query"]["pages"][0]["imageinfo"][0]
    licence = info["extmetadata"].get("License", {}).get("value", "")
    if licence in CREDITED and not credit:
        sys.exit(f"{title}: licence '{licence}' needs a \"credit\" in tools/effect_showcase.json")
    if licence not in FREE | CREDITED:
        sys.exit(f"{title}: licence '{licence}', only CC0, public domain or credited CC BY 3.0/4.0 photos may be used")
    path.write_bytes(fetch(info["thumburl"]))
    image = Image.open(path).convert("RGB")
    image.thumbnail((max(1024, width),) * 2, Image.LANCZOS)
    image.save(path, quality=92)


def photo(name, work, made, side=RENDER, width=960):
    if name in made:
        return made[name]
    spec = SHOWCASE["photos"][name]
    if "grid" in spec:
        made[name] = Image.new("RGB", (side, side), (38, 40, 50))
        draw = ImageDraw.Draw(made[name])
        for k in range(0, side + 1, spec["grid"]):
            draw.line([(k, 0), (k, side)], fill=(78, 82, 98), width=2)
            draw.line([(0, k), (side, k)], fill=(78, 82, 98), width=2)
        return made[name]
    if "stage" in spec:
        wall, floor, line = spec["stage"]
        y = numpy.linspace(0, 1, side)[:, None, None]
        tone = numpy.where(y < line, numpy.array(ImageColor.getrgb(wall)) * (0.8 + 0.3 * y / line), numpy.array(ImageColor.getrgb(floor)) * (0.7 + 0.5 * (y - line) / (1 - line)))
        made[name] = Image.fromarray(numpy.broadcast_to(tone, (side, side, 3)).round().astype(numpy.uint8), "RGB")
        return made[name]
    if "pixels" in spec:
        rows = spec["pixels"]
        small = Image.new("RGBA", (len(rows[0]), len(rows)))
        for y, row in enumerate(rows):
            for x, dot in enumerate(row):
                if dot == "#":
                    small.putpixel((x, y), ImageColor.getrgb(spec["color"]) + (255,))
        made[name] = small.resize((side, side), Image.NEAREST)
        return made[name]
    if "box" in spec:
        rows = SHOWCASE["photos"][spec["from"]]["pixels"]
        base = photo(spec["from"], work, made, side)
        full = Image.alpha_composite(Image.new("RGBA", base.size, spec["backdrop"]), base).convert("RGB")
        made[name] = full.resize((side, side), Image.NEAREST, box=[v * side / len(rows) for v in spec["box"]])
        return made[name]
    if "from" in spec:
        base = photo(spec["from"], work, made, side)
        lo, hi = spec["cut"]
        mask = base.convert("L").point(lambda v: max(0, min(255, round((v / 255 - lo) / (hi - lo) * 255))))
        made[name] = Image.composite(base, Image.new("RGB", base.size, spec["backdrop"]), mask)
        return made[name]
    source = work / f"source-{name}.jpg"
    if not source.exists():
        download(spec["commons"], source, spec.get("credit"), max(width, spec.get("width", 0)))
    image = Image.open(source).convert("RGB")
    cx, cy, part = spec["crop"]
    s = part * min(image.size)
    x = min(max(cx * image.width - s / 2, 0), image.width - s)
    y = min(max(cy * image.height - s / 2, 0), image.height - s)
    if "outline" in spec:
        mask = Image.new("L", (image.width * 4, image.height * 4))
        ImageDraw.Draw(mask).polygon([(px * mask.width, py * mask.height) for px, py in spec["outline"]], fill=255)
        image.putalpha(mask.resize(image.size, Image.LANCZOS))
    made[name] = image.resize((side, side), Image.LANCZOS, box=(x, y, x + s, y + s))
    return made[name]


def beat(path):
    rate = 44100
    steps = []
    for k in range(12):
        pick = random.Random(k)
        steps.append([(math.exp(pick.uniform(math.log(90), math.log(9000))), pick.uniform(0.03, 0.09)) for _ in range(16)])
    with wave.open(str(path), "wb") as out:
        out.setnchannels(1)
        out.setsampwidth(2)
        out.setframerate(rate)
        samples = bytearray()
        hiss = random.Random(5)
        for i in range(rate * 4):
            t = i / rate
            kick, clap, step = t % 0.5, (t + 0.25) % 0.5, t % 0.125
            tones = steps[int(t / 0.125) % 12]
            sound = (0.6 * math.exp(-9 * kick) * math.sin(2 * math.pi * 60 * kick) + 0.12 * math.exp(-18 * clap) * math.sin(9000 * clap * clap + 21000 * clap)
                     + math.exp(-12 * step) * sum(a * math.sin(2 * math.pi * f * t) for f, a in tones) + 0.1 * math.exp(-35 * step) * hiss.uniform(-1, 1))
            samples += struct.pack("<h", int(max(-1, min(1, sound)) * 30000))
        out.writeframes(bytes(samples))


def photos(work):
    work.mkdir(parents=True, exist_ok=True)
    made = {}
    for name in ("colour", "landscape", "portrait", "sunset", "greenscreen"):
        photo(name, work, made, HERO).save(work / f"{name}.png")


def before(image, at):
    over = image.convert("RGBA")
    x = round(at * RENDER)
    draw = ImageDraw.Draw(over)
    draw.rectangle([x, 0, RENDER, RENDER], fill=(0, 0, 0, 0))
    draw.rectangle([x - 2, 0, x - 1, RENDER], fill=(255, 255, 255, 255))
    return over


def value(kind, v):
    if kind == "point":
        return ",".join(f"{float(x):.6f}" for x in v)
    if kind == "color":
        c = v.lower()
        return "#ff" + c[1:] if len(c) == 7 else c
    if kind == "switch":
        return "true" if v is True or v == 1 else "false"
    if kind == "text":
        return html.escape(v)
    return f"{float(v):.6f}"


def key_tag(v, kind, format_value):
    return f'<kf t="{v["t"]:.6f}" v="{format_value(v["v"])}"' + (f' e="{v["e"]}"' if v.get("e") else "") + "/>"


def fade_keys(show):
    if "fade" not in show:
        return show.get("opacity")
    up, down, end = show["fade"] if isinstance(show["fade"], list) else (0.08, 0.8, 0.95)
    start = [{"t": 0, "v": 0}, {"t": up, "v": 1, "e": EASE}] if up else [{"t": 0, "v": 1}]
    return start + [{"t": down, "v": 1}, {"t": end, "v": 0, "e": EASE}, {"t": 1, "v": 0}]


def alpha(opacity):
    if isinstance(opacity, list) and opacity and isinstance(opacity[0], dict):
        return "<opacity>" + "".join(key_tag(k, "float", lambda x: f"{float(x):.6f}") for k in opacity) + "</opacity>"
    return f'<opacity value="{float(opacity):.6f}"/>' if opacity is not None else ""


def prop(p, v):
    kind = TYPES.get(p["type"], "float")
    if isinstance(v, dict) and "swing" in v:
        a, b, hold = *v["swing"], v.get("hold", 0)
        v = ((0, a, None), ((1 - hold) / 2, b, EASE), ((1 + hold) / 2, b, None), (1, a, EASE)) if hold else ((0, a, None), (0.5, b, EASE), (1, a, EASE))
    if isinstance(v, tuple):
        keys = "".join(f'<kf t="{t:.6f}" v="{value(p["type"], x)}"' + (f' e="{e}"' if e else "") + "/>" for t, x, e in v)
        return f'<property name="{p["id"]}" type="{kind}">{keys}</property>'
    if isinstance(v, list) and v and isinstance(v[0], dict):
        keys = "".join(key_tag(k, kind, lambda x: value(p["type"], x)) for k in v)
        return f'<property name="{p["id"]}" type="{kind}">{keys}</property>'
    if isinstance(v, list) and (p["type"] in ("float", "angle") or isinstance(v[0], list)):
        keys = "".join(f'<kf t="{k / (len(v) - 1):.6f}" v="{value(p["type"], x)}"/>' for k, x in enumerate(v))
        return f'<property name="{p["id"]}" type="{kind}">{keys}</property>'
    return f'<property name="{p["id"]}" type="{kind}" value="{value(p["type"], v)}"/>'


def layer(id, image, effect="", half=RENDER // 2, keys=None, end=999, shape=".rect", opacity=None):
    c = RENDER // 2
    hw, hh = half if isinstance(half, list) else (half, half)
    if not keys:
        location = f'<location value="{c},{c},0"/>'
    elif isinstance(keys[0], dict):
        location = "<location>" + "".join(key_tag(k, "vec2", lambda xy: f"{c + xy[0]},{c + xy[1]},0") for k in keys) + "</location>"
    else:
        location = "<location>" + "".join(f'<kf t="{k / (len(keys) - 1):.6f}" v="{c + x},{c + y},0"/>' for k, (x, y) in enumerate(keys)) + "</location>"
    return (f'<shape id="{id}" label="{image}" startTime="0" endTime="{end}" s="{shape}" fillType="media" mediaFillMode="fill" '
            f'fillImage="file://{APP_PATH}/{image}.png"><transform>{location}{alpha(opacity)}</transform>'
            f'<property name="size" type="vec2" value="{hw},{hh}"/>{effect}</shape>')


def parented(id, image, effect, half, end):
    c = RENDER // 2
    keys = lambda tag, values: f"<{tag}>" + "".join(f'<kf t="{k / (len(values) - 1):.6f}" v="{v}"/>' for k, v in enumerate(values)) + f"</{tag}>"
    parent = (f'<nullobj id="{id}" label="parent" startTime="0" endTime="{end}"><transform><location value="{c},{c},0"/>'
              f'{keys("scale", ["1,1", "1.6,1.6", "1,1"])}{keys("rotation", [0, 360])}</transform></nullobj>')
    child = (f'<shape id="{id + 1}" label="{image}" startTime="0" endTime="{end}" s=".rect" fillType="media" mediaFillMode="fill" '
             f'fillImage="file://{APP_PATH}/{image}.png" parent="{id}"><transform><location value="{RENDER // 5},0,0"/></transform>'
             f'<property name="size" type="vec2" value="{half},{half}"/>{effect}</shape>')
    return parent + child


def words(id, content, effect="", end=999, font="googlefonts?name=Montserrat&amp;weight=700", size=18, y=0, opacity=None, wrap=RENDER - 48):
    c = RENDER // 2
    return (f'<text id="{id}" label="text" startTime="0" endTime="{end}" fillType="color" size="{size}" wrapWidth="{wrap}" '
            f'align="center" font="{font}"><transform><location value="{c},{c + y},0"/>{alpha(opacity)}</transform>'
            f'<fillColor value="#ffffffff"/><content>{content}</content>{effect}</text>')


def floor_bar(at, end):
    c = RENDER // 2
    return (f'<shape id="5" label="floor" startTime="0" endTime="{end}" s=".rect" fillType="color">'
            f'<transform><location value="{c},{at * RENDER:.2f},0"/></transform>'
            f'<property name="size" type="vec2" value="{c - 28},2"/><fillColor value="#99ffffff"/></shape>')


def sketch(id, effect="", end=999):
    c = RENDER // 2
    spiral = [(math.cos(k / 9) * (14 + k * 1.1), math.sin(k / 9) * (14 + k * 1.1)) for k in range(100)]
    wave = [(-130 + k * 6.5, 130 + math.sin(k / 3) * 18) for k in range(41)]
    strokes = "".join(f'<stroke color="{colour}" width="{width}" type="pen" points="' + ";".join(f"{x:.1f},{y:.1f},1" for x, y in line) + '"/>'
                      for line, colour, width in [(spiral, "#ffffc23d", 16), (wave, "#ff5eb7d9", 12)])
    return (f'<drawing id="{id}" label="drawing" startTime="0" endTime="{end}"><transform><location value="{c},{c - 20},0"/></transform>'
            f"{strokes}{effect}</drawing>")


def skeleton(joints):
    out = ""
    for k, (parent, x, y, *turn) in enumerate(joints, 1):
        out += prop({"id": f"joint{k}", "type": "point"}, [x, y]) + prop({"id": f"parent{k}", "type": "float"}, parent)
        out += prop({"id": f"turn{k}", "type": "float"}, turn[0]) if turn else ""
    return out


def skeleton_lines(joints, effect, end):
    c = RENDER // 2
    lines = [((x, y), joints[parent - 1][1:3]) for parent, x, y, *_ in joints if parent] + [((x, y), (x + 0.1, y)) for _, x, y, *_ in joints]
    strokes = "".join(f'<stroke color="{colour}" width="{width if a[0] - b[0] != -0.1 else width * 2.4}" type="pen" points="{a[0]},{a[1]},1;{b[0]},{b[1]},1"/>'
                      for colour, width in (("#ff20242e", 9), ("#ffffffff", 5)) for a, b in lines)
    return f'<drawing id="6" label="bones" startTime="0" endTime="{end}"><transform><location value="{c},{c},0"/></transform>{strokes}{effect}</drawing>'


def backdrops(show):
    return [show["under"]] if "under" in show else ["grid"] if show.get("layout") in ("move", "repeat", "text", "drawing", "parent") else []


def path_layer(show, end):
    c, (shape, half) = RENDER // 2, show["path"]
    return (f'<shape id="4" label="path" startTime="0" endTime="{end}" fillType="none" s="{shape}"><transform>'
            f'<location value="{c},{c},0"/></transform><property name="size" type="vec2" value="{half},{half}"/>'
            '<path-stroke><color value="#66ffffff"/><size value="3"/></path-stroke></shape>')


def slug(name):
    return re.sub("[^a-z0-9]+", "-", name.lower()).strip("-")


def preset_params(preset, seconds):
    out = {}
    for pid, v in preset["params"].items():
        if isinstance(v, list) and v and isinstance(v[0], list):
            fit = min(1, seconds / max(max(k[0] for k in v), 1e-3))
            out[pid] = tuple((min(1, k[0] * fit / seconds), k[1], k[2] if len(k) > 2 else None) for k in v)
        else:
            out[pid] = v
    return out


def timeline(show):
    count, warm, loop = span(show["animate"]), show.get("warm", 0), show.get("loop")
    if loop in ("pingpong", "mirror"):
        reach = show.get("reach", show["animate"] / BASE_FPS / 2)
        run = (lambda x: (1 - math.cos(2 * math.pi * x)) / 2) if loop == "pingpong" else (lambda x: 1 - abs(1 - 2 * x))
        frames = [round((warm + reach * run(i / count)) * PING_FPS) for i in range(count)]
        return PING_FPS, round((warm + reach) * 1000) + 100, frames, 0
    blend = round(count * show.get("blend", 0.4)) if loop == "cross" else 0
    first = round(warm * ANIM_FPS)
    total = round((first + count + blend) * 1000 / ANIM_FPS) if first or blend else round(show["animate"] * 1000 / BASE_FPS)
    return ANIM_FPS, total, list(range(first, first + count + blend)), blend


def scene(show, effect, preset=None):
    fx = ""
    if effect:
        params = {p["id"]: p["default"] for p in effect["params"]}
        chosen = {**preset_params(preset, timeline(show)[1] / 1000), **show.get("params", {})} if preset else show.get("params", {})
        unknown = set(chosen) - set(params)
        if unknown:
            sys.exit(f"{effect['id']}: no such parameter {', '.join(sorted(unknown))}")
        params.update(chosen)
        pins = "".join(prop({"id": f"rest{k}", "type": "point"}, rest) + prop({"id": f"pin{k}", "type": "point"}, at)
                       for k, (rest, at) in enumerate(show.get("pins", []), 1))
        fx = f'<effect id="absent.{effect["id"]}" hidden="false">' + "".join(prop(p, params[p["id"]]) for p in effect["params"]) + pins + skeleton(show.get("joints", [])) + show.get("xml", "") + "</effect>"
    fps, total = timeline(show)[:2] if "animate" in show else (30, 1000)
    layers = [layer(1, name, end=total - 1) for name in backdrops(show)]
    if show.get("sound"):
        layers.append(f'<audio id="7" label="beat" startTime="0" endTime="{total - 1}" src="file:///data/user/0/{PKG}/{BEAT}"/>')
    if "path" in show:
        layers.append(path_layer(show, total - 1))
    if "floor" in show:
        layers.append(floor_bar(show["floor"], total - 1))
    if show.get("layout") == "text":
        layers.append(words(2, show["text"], fx, total - 1, show.get("font", "googlefonts?name=Montserrat&amp;weight=700"), show.get("size", 18), show.get("y", 0), fade_keys(show), show.get("wrap", RENDER - 48)))
    elif show.get("layout") == "drawing":
        layers.append(sketch(2, fx, total - 1))
    elif show.get("layout") == "parent":
        layers.append(parented(2, show["photo"], fx, show.get("half") or RENDER // 8, total - 1))
    elif "pages" in show:
        inner = "".join(layer(10 + k, name, end=total - 1) for k, name in enumerate(show["pages"]))
        layers.append(f'<embedScene id="2" label="pages" startTime="0" endTime="{total - 1}"><transform><location value="{RENDER // 2},{RENDER // 2},0"/></transform>'
                      f'<scene width="{RENDER}" height="{RENDER}" fps="{fps}" totalTime="{total}" bgcolor="#00000000">{inner}</scene>{fx}</embedScene>')
    else:
        half = show.get("half") or {"move": 120, "repeat": RENDER // 12}.get(show.get("layout"), RENDER // 2)
        layers.append(layer(2, show["photo"], fx, half, show.get("keys"), total - 1, show.get("shape", ".rect"), fade_keys(show)))
    if "joints" in show:
        layers.append(skeleton_lines(show["joints"], fx, total - 1))
    if "split" in show:
        layers.append(layer(3, f'{show["photo"]}-before{round(show["split"] * 100)}', end=total - 1))
    return (f'<scene title="thumb" width="{RENDER}" height="{RENDER}" fps="{fps}" totalTime="{total}" bgcolor="#00000000">'
            + "".join(layers) + "</scene>")


class Batch:
    def __init__(self, work, tag="0"):
        self.work, self.jobs, self.stage, self.raw = work, [], work / "xml", work / f"raw{tag}"
        self.stage.mkdir(exist_ok=True)
        self.raw.mkdir(exist_ok=True)

    def add(self, name, xml, frames, size=None):
        (self.stage / f"{name}.xml").write_text(xml)
        names = [f"thumbs-{name}-{f}" for f in frames]
        for out, f in dict(zip(names, frames)).items():
            self.jobs.append(f"{APP_PATH}/{name}.xml {f} {out}" + (f" {size}" if size else ""))
        return names

    def path(self, name):
        return self.raw / f"{name}.png"

    def run(self):
        (self.stage / "list.txt").write_text("\n".join(self.jobs) + "\n")
        adb("push", f"{self.stage}/.", "/data/local/tmp/am-xml/")
        adb("shell", "chmod", "-R", "755", "/data/local/tmp/am-xml")
        adb("shell", "run-as", PKG, "cp", "-r", "/data/local/tmp/am-xml/.", f"{APP_DIR}/")
        adb("shell", "rm", "-r", "/data/local/tmp/am-xml")
        adb("logcat", "-c")
        adb("shell", "am", "force-stop", PKG)
        adb("shell", "am", "start", "-n", f"{PKG}/app.absentmotion.MainActivity", "--es", "batch", f"{APP_PATH}/list.txt")
        seen, moved = 0, time.time()
        while "batch done" not in (log := adb("logcat", "-d", "-s", "AMTest")):
            if log.count(" ok=") != seen:
                seen, moved = log.count(" ok="), time.time()
            if time.time() > moved + STALL:
                adb("shell", "am", "force-stop", PKG)
                sys.exit(f"the app stands still at {self.jobs[min(seen, len(self.jobs) - 1)].split()[2]}: restart the emulator and add \"keep\": true to that effect in tools/effect_showcase.json")
            time.sleep(1)
        for job in self.jobs:
            out = job.split()[2]
            if f"still {out} ok=true" not in log:
                sys.exit(f"{out}: the app could not render the still")
        send = subprocess.Popen(ADB + ["exec-out", f"cd {OUT_DIR} && tar cf - thumbs-*.png"], stdout=subprocess.PIPE)
        subprocess.run(["tar", "xf", "-", "-C", str(self.raw)], stdin=send.stdout, check=True)
        send.wait()
        adb("shell", f"rm {OUT_DIR}/thumbs-*.png")


def span(count):
    return round(count * ANIM_FPS / BASE_FPS)


WORDS = ROOT / "tools/publish_forbidden.txt"
FORBIDDEN = [re.compile(w.strip().encode(), re.I) for w in WORDS.read_text(encoding="utf-8").splitlines() if w.strip()] if WORDS.exists() else []
QUALITIES = [q - step for q in range(80, 20, -10) for step in (0, 2, 4)]


def clean(data):
    return not any(p.search(data) for p in FORBIDDEN)


def save_still(image, path, quality, **options):
    for q in range(quality, quality - 6, -1):
        image.save(path, quality=q, **options)
        if clean(path.read_bytes()):
            return
    sys.exit(f"{path.name}: its bytes keep spelling a word tools/publish_check.sh refuses")


def lowest(values, fits):
    low, high, best = 0, len(values) - 1, None
    while low <= high:
        mid = (low + high) // 2
        data = fits(values[mid])
        if data:
            best, high = (values[mid], data), mid - 1
        else:
            low = mid + 1
    return best


ALPHA = 100


def encode(frames, fps, quality, method):
    out = BytesIO()
    frames[0].save(out, "WEBP", save_all=True, append_images=frames[1:], duration=round(1000 / fps), loop=0,
                   quality=quality, method=method, minimize_size=False, alpha_quality=ALPHA)
    return out.getvalue()


def save_animated(frames, path, fps=ANIM_FPS, limit=ANIM_BYTES):
    opaque = all(f.getextrema()[3][0] == 255 for f in frames)
    frames = [f.convert("RGB") if opaque else f for f in frames]
    fits = lambda data: len(data) <= limit and clean(data)
    rough = lowest(QUALITIES, lambda q: next((d for d in [encode(frames, fps, q, 4)] if fits(d)), None))
    if not rough:
        sys.exit(f"{path.name} stays above {limit} bytes")
    at = QUALITIES.index(rough[0])
    data = encode(frames, fps, QUALITIES[at], 6)
    ratio = len(data) / len(rough[1])
    while not fits(data) and at < len(QUALITIES) - 1:
        at += 1
        data = encode(frames, fps, QUALITIES[at], 6)
    while at > 0 and len(encode(frames, fps, QUALITIES[at - 1], 4)) * ratio <= limit * 1.02:
        better = encode(frames, fps, QUALITIES[at - 1], 6)
        if not fits(better):
            break
        data, at = better, at - 1
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    return QUALITIES[at]


def save_slow(frames, path):
    count = round(len(frames) * BASE_FPS / ANIM_FPS)
    return save_animated([frames[min(len(frames) - 1, round(i * ANIM_FPS / BASE_FPS))] for i in range(count)], path, BASE_FPS, SLOW_BYTES)


def save_movie(frames, path):
    side = frames[0].width
    raw = b"".join(Image.alpha_composite(Image.new("RGBA", f.size, BACKDROP), f).convert("RGB").tobytes() for f in frames)
    with tempfile.TemporaryDirectory() as scratch:
        target = Path(scratch) / "loop.mp4"

        def fits(limit):
            def encode(crf):
                subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{side}x{side}", "-r", str(ANIM_FPS), "-i", "-",
                                "-vf", "scale=out_color_matrix=bt709:out_range=tv:flags=accurate_rnd+full_chroma_int,format=yuv420p", "-an",
                                "-c:v", "libx264", "-threads", "1", "-preset", "slower", "-crf", str(crf), "-bf", "0", "-g", "100000", "-keyint_min", "100000", "-sc_threshold", "0",
                                "-x264-params", "colorprim=bt709:transfer=bt709:colormatrix=bt709:range=tv",
                                "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv",
                                "-bsf:v", "filter_units=remove_types=6", "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:v", "+bitexact", "-metadata:s:v:0", "encoder=",
                                "-movflags", "+faststart", str(target)], input=raw, check=True)
                data = target.read_bytes()
                return data if len(data) <= limit and clean(data) else None
            return encode

        best = lowest(list(range(14, 41)), fits(MOVIE_BYTES)) or lowest(list(range(41, 52)), fits(MOVIE_MAX))
    if not best:
        sys.exit(f"{path.name} stays above {MOVIE_MAX} bytes")
    path.write_bytes(best[1])
    return best[0]


def grid(images, size=THUMB):
    if len(images) == 1:
        return images[0]
    side = size // 2
    out = Image.new("RGBA", (size, size))
    for i, image in enumerate(images):
        cell = Image.alpha_composite(Image.new("RGBA", image.size, (0, 0, 0, 255)), image).resize((side - 4, side - 4), Image.LANCZOS)
        out.paste(cell, (i % 2 * side + 2, i // 2 * side + 2))
    return out


def detail(image):
    return ImageStat.Stat(Image.alpha_composite(Image.new("RGBA", image.size, (128, 128, 128, 255)), image).convert("L")).stddev[0]


def change(a, b):
    grey = Image.new("RGBA", a.size, (128, 128, 128, 255))
    a, b = Image.alpha_composite(grey, a).convert("RGB"), Image.alpha_composite(grey, b).convert("RGB")
    return sum(ImageStat.Stat(ImageChops.difference(a, b)).mean) / 3


def sheet(path, thumbs):
    cols = 8
    rows = -(-len(thumbs) // cols)
    out = Image.new("RGB", (cols * (THUMB + 8), rows * (THUMB + 24)), (34, 36, 44))
    draw = ImageDraw.Draw(out)
    for i, (key, image, diff) in enumerate(thumbs):
        x, y = (i % cols) * (THUMB + 8) + 4, (i // cols) * (THUMB + 24) + 4
        out.paste(Image.alpha_composite(Image.new("RGBA", image.size, (60, 62, 72, 255)), image).convert("RGB"), (x, y))
        draw.text((x, y + THUMB + 4), f"{key} {diff:.1f}", fill=(255, 255, 255) if diff >= SAME else (255, 90, 90))
    out.save(path)


def mix(a, b, k):
    x, y = numpy.asarray(a, numpy.float32), numpy.asarray(b, numpy.float32)
    alpha = x[..., 3] * (1 - k) + y[..., 3] * k
    rgb = (x[..., :3] * x[..., 3:] * (1 - k) + y[..., :3] * y[..., 3:] * k) / numpy.maximum(alpha[..., None], 1)
    return Image.fromarray(numpy.concatenate([rgb, alpha[..., None]], -1).round().astype(numpy.uint8), "RGBA")


def seamless(frames, blend):
    count = len(frames) - blend
    out = frames[:count]
    for i in range(blend):
        k = (i + 1) / (blend + 1)
        out[i] = mix(frames[count + i], frames[i], k * k * (3 - 2 * k))
    return out


def shrink(frames):
    return [f if f.width == THUMB else f.resize((THUMB, THUMB), Image.LANCZOS) for f in frames]


def build(task):
    global ALPHA
    ALPHA = task["alpha"]
    load = lambda paths: [Image.open(p).convert("RGBA") for p in paths]
    target, key, blend = Path(task["target"]), task["key"], task["blend"]
    frames, reference = load(task["paths"]), shrink(load(task["ref"]))
    small = shrink(frames)
    result = {"key": key, "label": task["label"], "movie": False, "order": task["order"]}
    if not task["animated"]:
        image = grid(small)
        result.update(diff=change(image, grid(reference)), moving=None, note="")
        if not task["loops"]:
            save_still(image if image.getextrema()[3][0] < 255 else image.convert("RGB"), target, 82, method=6)
        result["image"] = image
        return result
    changes = [change(f, r) for f, r in zip(small, reference)]
    count = len(small) - blend
    diff, moving = max(changes[:count]), max(change(small[0], f) for f in small[:count])
    result.update(diff=diff, moving=moving, image=small[changes.index(diff)], note="")
    final = seamless(frames, blend)
    turn = round(task["start"] * len(final))
    final = final[turn:] + final[:turn]
    if task["bounce"]:
        final = final + final[-2:0:-1]
    thumbs = shrink(final)
    if not task["loops"]:
        quality = save_animated(thumbs[::task["step"]], target, ANIM_FPS / task["step"], task["limit"])
        result["note"] = f"   animated q{quality} {target.stat().st_size // 1024} KB"
    slow = Path(task["slow"])
    if len(set(f.tobytes() for f in thumbs)) > 1:
        if not task["loops"]:
            result["note"] += f", compatible q{save_slow(thumbs, slow)} {slow.stat().st_size // 1024} KB"
        if task["movie"]:
            movie = Path(task["movie"])
            result["note"] += f", loop crf{save_movie(final, movie)} {movie.stat().st_size // 1024} KB"
            Path(task["hero"]).unlink(missing_ok=True)
            result["movie"] = True
    else:
        slow.unlink(missing_ok=True)
        if task["movie"]:
            Path(task["movie"]).unlink(missing_ok=True)
    return result


def heroes(work, planned):
    batch, jobs, total = Batch(work, "h"), [], 0
    for key, show in planned:
        effect = json.loads((PACK / f"{show.get('effect', key)}.json").read_text())
        frames = show.get("frames", [show.get("frame", 0)])
        jobs.append((key, batch.add(f"{key}.hero", scene(show, effect), frames, HERO if len(frames) == 1 else None)))
    batch.run()
    for key, names in jobs:
        images = [Image.open(batch.path(n)).convert("RGBA") for n in names]
        image = grid(images, HERO) if len(images) > 1 else images[0].resize((HERO, HERO), Image.LANCZOS)
        out = image if image.getextrema()[3][0] < 255 else image.convert("RGB")
        target = PACK / "thumb" / f"{key}.hero.avif"
        save_still(out, target, HERO_QUALITY)
        total += target.stat().st_size
        print(f"{target.name:40} {target.stat().st_size // 1024} KB", flush=True)
    print(f"{len(jobs)} large pictures, {total // 1024} KB in all", flush=True)


def main():
    args = argparse.ArgumentParser(description="Renders the effect thumbnails on the emulator from tools/effect_showcase.json.")
    args.add_argument("--work", type=Path, required=True, help="folder for the downloaded photos and renders, outside the repository")
    args.add_argument("--sheet", type=Path, help="also write a contact sheet of the thumbnails here")
    args.add_argument("--only-options", action="store_true", help="render only the per-option pictures of choice settings listed under \"options\"")
    args.add_argument("--heroes", action="store_true", help="write only the large pictures of effects that stand still (thumb/<key>.hero.avif)")
    args.add_argument("--loops", action="store_true", help="write only the large moving pictures (thumb/<key>.loop.mp4)")
    args.add_argument("--photos", action="store_true", help="only write the photos Community effect thumbnails are rendered on (<work>/<name>.png) and stop")
    args.add_argument("--sample", type=Path, help="only write the photo the app previews added effects on (WebP) and stop")
    args.add_argument("keys", nargs="*", help="only these effects (default: every effect in index.json)")
    opts = args.parse_args()
    if opts.photos:
        return photos(opts.work)
    if opts.sample:
        opts.work.mkdir(parents=True, exist_ok=True)
        return save_still(photo("colour", opts.work, {}, SAMPLE), opts.sample, 80, method=6)
    index = json.loads((PACK / "index.json").read_text())
    keys = opts.keys or index + [s["key"] for k in index for s in json.loads((PACK / f"{k}.json").read_text()).get("shortcuts", [])]
    missing = [k for k in keys if k not in SHOWCASE["effects"]]
    if missing and opts.keys:
        sys.exit("no showcase for " + " ".join(missing))
    missing += [k for k in keys if SHOWCASE["effects"].get(k, {}).get("keep")]
    keys = [k for k in keys if k in SHOWCASE["effects"] and not SHOWCASE["effects"][k].get("keep")]
    if opts.loops or opts.heroes:
        keys = [k for k in keys if bool(SHOWCASE["effects"][k].get("animate")) == bool(opts.loops)]
    opts.work.mkdir(parents=True, exist_ok=True)
    adb("shell", "am", "force-stop", PKG)
    adb("shell", "run-as", PKG, "mkdir", "-p", APP_DIR)
    made, pushed = {}, set()
    def need(show):
        for name in ([show["photo"]] if "photo" in show else show.get("pages", [])) + backdrops(show):
            if name not in pushed:
                photo(name, opts.work, made).save(opts.work / f"{name}.png")
                push(opts.work / f"{name}.png", f"{name}.png")
                pushed.add(name)

    beat(opts.work / "beat.wav")
    push(opts.work / "beat.wav", "beat.wav")
    adb("shell", "run-as", PKG, "mkdir", "-p", "files/media")
    adb("shell", "run-as", PKG, "cp", f"{APP_DIR}/beat.wav", BEAT)
    for key in keys:
        show = SHOWCASE["effects"][key]
        need(show)
        if "split" in show:
            name = f'{show["photo"]}-before{round(show["split"] * 100)}'
            if name not in pushed:
                before(made[show["photo"]], show["split"]).save(opts.work / f"{name}.png")
                push(opts.work / f"{name}.png", f"{name}.png")
                pushed.add(name)
    if opts.heroes:
        heroes(opts.work, [(k, SHOWCASE["effects"][k]) for k in keys])
        adb("shell", "run-as", PKG, "rm", "-r", APP_DIR, BEAT)
        return
    pool, thumbs, unchanged, runs = ProcessPoolExecutor(WORKERS), [], [], []
    state = {"batch": Batch(opts.work, "0"), "plain": {}, "planned": [], "options": [], "round": 0}
    def settle(wait):
        for futures, raw in list(runs):
            if wait or all(f.done() for f in futures):
                for f in futures:
                    try:
                        r = f.result()
                    except SystemExit as stop:
                        failed.append(str(stop))
                        print(stop, flush=True)
                        continue
                    if r["image"] is not None:
                        thumbs.append((r["order"], r["key"], r["image"], r["diff"]))
                    print(f"{r['key']:20} {r['label']:12} {r['diff']:6.1f}{r['note']}", flush=True)
                    if r["diff"] < SAME or (r["moving"] is not None and r["moving"] < SAME):
                        unchanged.append(r["key"])
                    if r["movie"]:
                        looped.add(r["key"])
                runs.remove((futures, raw))
                subprocess.run(["rm", "-rf", str(raw)])
    looped, failed = set(), []
    def flush():
        batch, plain = state["batch"], state["plain"]
        if not batch.jobs:
            return
        batch.run()
        for out, target in state["options"]:
            image = Image.open(batch.path(out)).convert("RGBA")
            left = (image.width - OPTION) // 2
            picture = Image.alpha_composite(Image.new("RGBA", image.size, (0, 0, 0, 255)), image).crop((left, left, left + OPTION, left + OPTION)).convert("RGB")
            save_still(picture, target, 80, lossless=True, method=6)
            print(f"{target.name:32} {target.stat().st_size // 1024} KB", flush=True)
        futures = []
        for order, key, show, base, rendered, target, movie in state["planned"]:
            futures.append(pool.submit(build, {
                "key": key, "label": show.get("photo", show.get("layout", "group")), "target": str(target), "animated": bool(show.get("animate")),
                "paths": [str(batch.path(n)) for n in rendered], "ref": [str(batch.path(n)) for n in plain[base]], "blend": timeline(show)[3] if show.get("animate") else 0,
                "bounce": bool(show.get("bounce")), "loops": opts.loops, "order": order, "step": show.get("step", 1), "start": show.get("start", 0), "alpha": show.get("alpha", 100), "limit": show.get("limit", ANIM_BYTES),
                "movie": str(PACK / "thumb" / f"{key}.loop.mp4") if movie else None, "slow": str(SLOW / target.name),
                "hero": str(PACK / "thumb" / f"{key}.hero.avif")}))
        runs.append((futures, batch.raw))
        state.update(batch=Batch(opts.work, str(state["round"] + 1)), round=state["round"] + 1, plain={}, planned=[], options=[])
        settle(False)
    names, option_names, moving_names = {}, set(), set()
    for order, key in enumerate(keys):
        show = SHOWCASE["effects"][key]
        animated = show.get("animate", 0)
        fps, total, frames, blend = timeline(show) if animated else (30, 1000, show.get("frames", [show.get("frame", 0)]), 0)
        batch, plain = state["batch"], state["plain"]
        base = (show.get("photo"), show.get("text"), show.get("under"), show.get("split"), tuple(frames), show.get("layout"),
                json.dumps(show.get("keys")), animated, json.dumps(show.get("path")), json.dumps(show.get("half")), show.get("shape"),
                show.get("y"), json.dumps(show.get("opacity")), show.get("floor"), json.dumps(show.get("joints")), json.dumps(show.get("pages")), fps, total)
        if base not in plain:
            plain[base] = batch.add(f"plain{len(plain)}", scene(show, None), frames)
        effect = json.loads((PACK / f"{show.get('effect', key)}.json").read_text())
        for pid in [] if opts.loops else show.get("options", []):
            param = next(p for p in effect["params"] if p["id"] == pid and p["type"] == "choice")
            for i in range(len(param["options"])):
                name = f"{key}.{pid}.{i}"
                look = dict(show, params={**show.get("params", {}), pid: i})
                state["options"].append((batch.add(name, scene(look, effect), [frames[0]])[0], PACK / "thumb" / f"{name}.webp"))
                option_names.add(f"{name}.webp")
        if opts.only_options:
            continue
        names[key] = PACK / "thumb" / f"{key}.webp"
        moving_names |= {names[key].name} if animated else set()
        state["planned"].append((order, key, show, base, batch.add(key, scene(show, effect), frames, MOVIE if animated else None), names[key], bool(animated)))
        for preset in [] if opts.heroes or opts.loops else effect.get("presets", []):
            name = f'{key}.{slug(preset["name"])}'
            custom = show.get("presets", {}).get(slug(preset["name"]), preset["name"])
            sample = {k: show[k] for k in ("layout", "photo", "pages", "half", "shape", "under", "loop", "warm", "reach", "blend", "fade", "size", "font", "y", "wrap", "start", "limit", "alpha") if k in show}
            sample.update(custom if isinstance(custom, dict) else {"text": custom})
            sample.setdefault("animate", show.get("preset_animate", PRESET_FRAMES))
            need(sample)
            pfps, ptotal, pframes, pblend = timeline(sample)
            pbase = ("preset", json.dumps(sample, sort_keys=True))
            if pbase not in plain:
                plain[pbase] = batch.add(f"plain{len(plain)}", scene(sample, None), pframes)
            names[name] = PACK / "thumb" / f"{name}.webp"
            moving_names.add(names[name].name)
            state["planned"].append((order, name, sample, pbase, batch.add(name, scene(sample, effect, preset), pframes), names[name], False))
        if len(state["batch"].jobs) >= CHUNK:
            flush()
    flush()
    settle(True)
    adb("shell", "run-as", PKG, "rm", "-r", APP_DIR, BEAT)
    if not opts.keys and not opts.only_options and not opts.loops:
        stills = {k for k in keys if k not in looped}
        wanted = {p.name for p in names.values()} | {f"{k}.loop.mp4" for k in looped} | {f"{k}.hero.avif" for k in stills}
        for stale in (PACK / "thumb").iterdir():
            if stale.name not in wanted | option_names and stale.name.split(".")[0] not in missing:
                stale.unlink()
        for stale in SLOW.iterdir():
            if stale.name not in moving_names and stale.name.split(".")[0] not in missing:
                stale.unlink()
    movies = sum(p.stat().st_size for p in (PACK / "thumb").glob("*.loop.mp4"))
    print(f"{len(list((PACK / 'thumb').glob('*.loop.mp4')))} loop pictures, {movies // 1024} KB in all", flush=True)
    if movies > MOVIE_TOTAL:
        sys.exit(f"the loop pictures add up to {movies} bytes, more than {MOVIE_TOTAL}")
    if opts.sheet:
        sheet(opts.sheet, [(k, i, d) for _, k, i, d in sorted(thumbs, key=lambda t: t[0])])
    if failed:
        sys.exit("not written: " + "; ".join(failed))
    if unchanged:
        sys.exit("hardly visible: " + " ".join(unchanged))


if __name__ == "__main__":
    main()
