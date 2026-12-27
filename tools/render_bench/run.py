#!/usr/bin/env python3
import argparse
import json
import os
import statistics
import subprocess
import sys
import tarfile
import io
from pathlib import Path
from xml.sax.saxutils import quoteattr

ROOT = Path(__file__).resolve().parents[2]
EFFECTS = ROOT / "shared/assets/effects"
SIZE, FPS, LENGTH = 1080, 30, 3999
FRAMES = [0, 1, 15, 30, 45, 60, 75, 90, 105, 119]


def effect_xml(key):
    d = json.loads((EFFECTS / f"{key}.json").read_text())
    attrs = f'id="absent.{key}"' + (f" sksl={quoteattr(d['sksl'])}" if d.get("sksl") and not d.get("native") else "") + (f" sides={quoteattr(d['sides'])}" if d.get("sides") else "")
    params = []
    for p in d.get("params", []):
        v = p.get("legacyDefault", p.get("default"))
        if p["type"] == "switch":
            v = "true" if v in (True, 1) else "false"
        elif p["type"] == "point":
            v = ",".join("%.6f" % x for x in v)
        elif p["type"] == "color":
            v = v.lower() if len(v) == 9 else "#ff" + v[1:].lower()
        elif p["type"] == "text":
            v = str(v)
        else:
            v = "%.6f" % v
        params.append(f"<param name={quoteattr(p['id'])} value={quoteattr(v)}/>")
    return (f"<effect {attrs}>" + "".join(params) + "</effect>").replace("\n", "&#10;")


def fx(key, **values):
    props = "".join(f'<property name="{k}" type="float" value="{v}"/>' for k, v in values.items())
    return f'<effect id="absent.{key}">{props}</effect>'


def anim(tag, value=None, keys=None):
    if keys:
        return f"<{tag}>" + "".join(f'<kf t="{t:.6f}" v="{v}"/>' for t, v in keys) + f"</{tag}>"
    return f'<{tag} value="{value}"/>'


def shape(i, x, y, *, w=220, h=160, s=".roundrect", media=False, color="#ffd04a6a", fill=None, location=None, extra="", effects=(),
          parent=0, tilt=None, rotation=None, start=0, end=LENGTH):
    fill = f'fillType="media" fillImage="synthetic" mediaFillMode="fill"' if media else 'fillType="color" mediaFillMode="fill"'
    transform = location or anim("location", f"{x},{y},0")
    if tilt:
        transform += anim("tilt", tilt)
    if rotation:
        transform += rotation
    attrs = f' parent="{parent}"' if parent else ""
    return (f'<shape id="{i}" label="l{i}" startTime="{start}" endTime="{end}" {fill} s="{s}"{attrs}><transform>{transform}</transform>'
            f'{fill or anim("fillColor", color)}<property name="size" type="vec2" value="{w},{h}"/>'
            f'<property name="cornerRadius" type="float" value="18"/>{extra}{"".join(effects)}</shape>')


def scene(layers, title, extra=""):
    return (f'<?xml version="1.0" encoding="UTF-8"?><scene title="{title}" width="{SIZE}" height="{SIZE}" bgcolor="#ff101418" '
            f'totalTime="{LENGTH}" fps="{FPS}"{extra}>' + "".join(layers) + "</scene>")


def grid(n):
    return [(200 + (k % 3) * 340, 220 + (k // 3) * 320) for k in range(n)]


def scenes():
    heavy = [fx("tiles", zoom=2), fx("glow", radius=60), fx("huesaturation", hue=30), fx("vignette")]
    blur = fx("motionblur")
    out = {}
    out["steady_effects"] = scene([shape(10 + k, x, y, media=k % 2 == 0, effects=[heavy[k % 4], heavy[(k + 1) % 4], blur])
                                   for k, (x, y) in enumerate(grid(6))], "steady")

    def hold(k, x, y):
        return anim("location", keys=[(0, f"{x - 150},{y},0"), (0.35, f"{x},{y},0"), (1, f"{x},{y},0")])
    out["hold_motion"] = scene([shape(20 + k, x, y, media=k % 2 == 1, location=hold(k, x, y), effects=[heavy[k % 4], blur])
                                for k, (x, y) in enumerate(grid(6))], "hold")

    def moving(k, x, y):
        return anim("location", keys=[(0, f"{x - 120},{y - 40},0"), (1, f"{x + 120},{y + 40},0")])
    out["moving_motion"] = scene([shape(30 + k, x, y, media=k % 2 == 0, location=moving(k, x, y), effects=[heavy[k % 4], blur])
                                  for k, (x, y) in enumerate(grid(6))], "moving")
    varying = [
        shape(40, 200, 220, fill=anim("fillColor", keys=[(0, "#ffff0000"), (1, "#ff0000ff")]), effects=[fx("glow", radius=40), blur]),
        shape(41, 540, 220, media=True, effects=[fx("noise", amount=0.5), blur]),
        shape(42, 880, 220, effects=[fx("pulseopacity"), fx("tiles", zoom=2), blur]),
        '<nullobj id="49" label="p" startTime="0" endTime="3999"><transform>'
        + anim("location", keys=[(0, "300,500,0"), (1, "700,700,0")]) + "</transform></nullobj>",
        shape(43, 0, 0, media=True, parent=49, effects=[fx("huesaturation"), blur]),
        shape(44, 540, 880, effects=[fx("spin", rpm=20), fx("vignette"), blur]),
        shape(45, 880, 880, media=True, effects=[fx("filmgrain"), blur]),
    ]
    out["varying_content"] = scene(varying, "varying")
    group_children = "".join(shape(60 + k, 150 + 220 * k, 300, effects=[fx("glow", radius=30), blur]) for k in range(3))
    group = (f'<embedScene id="59" label="g" startTime="0" endTime="{LENGTH}"><transform>{anim("location", "540,760,0")}</transform>'
             f'<scene width="800" height="600" fps="{FPS}" totalTime="{LENGTH}">{group_children}</scene>'
             f'{fx("motionblur")}</embedScene>')
    out["tilt_group"] = scene([shape(50, 300, 260, media=True, tilt="20,10", effects=[fx("glow", radius=40), blur]),
                               shape(51, 760, 260, tilt="0,25", effects=[fx("tiles", zoom=2), blur]), group], "tilt")
    out["shutter_echo"] = scene([shape(70, 300, 300, media=True, effects=[fx("tiles", zoom=2), fx("shutterblur", samples=12)]),
                                 shape(71, 760, 300, effects=[fx("glow", radius=50), fx("echo", count=3, seconds=0.3), blur]),
                                 shape(72, 540, 760, media=True, start=500, end=2500, effects=[fx("huesaturation"), blur])], "shutter")
    camera = f'<camera id="80" label="c" startTime="0" endTime="{LENGTH}"><transform>{anim("location", "540,540,-935.3")}</transform></camera>'
    fracture = shape(81, 540, 540, w=260, h=200, media=True, s=".rect", location=anim("location", keys=[(0, "420,540,-200"), (1, "660,540,250")]),
                     effects=['<effect id="absent.fracture3d"><property name="progress" type="float"><kf t="0" v="0.05"/><kf t="1" v="0.7"/></property>'
                              '<property name="pieces" type="float" value="128"/><property name="depthPush" type="float" value="400"/>'
                              '<property name="force" type="float" value="120"/></effect>'])
    scatter = shape(82, 540, 540, w=150, h=100, color="#ff4ad0ff", s=".rect", tilt="10,25", effects=[fx("scatter3d", spacing=20, scatter=60, spin=90)])
    ball = (f'<model id="83" label="m" startTime="0" endTime="{LENGTH}" src="sphere"><transform>'
            + anim("location", keys=[(0, "700,500,300"), (1, "380,580,-250")]) + '</transform><property name="size" type="float" value="380"/></model>')
    zoom = '<scale><kf t="0" v="1,1"/><kf t="0.5" v="2.5,2.5"/><kf t="1" v="1,1"/></scale>'
    photo = lambda i, effects: shape(i, 540, 540, w=1080, h=1080, s=".rect", media=True, location=anim("location", "540,540,0") + zoom, effects=effects)
    out["zoom_blur_twice"] = scene([photo(89, [blur, blur])], "zoomblurtwice")
    out["zoom_blur"] = scene([photo(90, [blur])], "zoomblur")
    out["zoom_blur_glow"] = scene([photo(91, [fx("glow", radius=40), blur])], "zoomblurglow")
    out["blur_glow_moving"] = scene([shape(92, 540, 540, w=400, h=300, media=True, location=anim("location", keys=[(0, "300,540,0"), (1, "780,540,0")]),
                                           effects=[fx("glow", radius=40), blur]),
                                     shape(93, 540, 300, w=300, h=200, location=anim("location", keys=[(0, "200,300,0"), (1, "880,300,0")]),
                                           effects=[fx("edgeglow"), blur])], "blurglow")
    big = '<scale><kf t="0" v="3,3"/><kf t="1" v="3,3"/></scale>'
    out["big_glow_shapes"] = scene([shape(94 + k, x, y, w=120, h=90, location=anim("location", f"{x},{y},0") + big, effects=[fx("glow", radius=30), fx("dropshadow")])
                                    for k, (x, y) in enumerate(grid(4))], "bigglow")
    spin = '<rotation><kf t="0" v="0"/><kf t="1" v="360"/></rotation>'
    inside = "".join(shape(101 + k, 60 + 40 * k, 100 + 20 * k, w=60, h=60, s=(".roundrect", ".star5", ".circle")[k % 3], rotation=spin,
                           effects=[fx("glow", radius=12)] if k % 3 == 0 else []) for k in range(7))
    group = lambda i, effect: (f'<embedScene id="{i}" label="g" startTime="0" endTime="{LENGTH}"><transform>{anim("location", "540,540,0")}</transform>'
                               f'<scene width="400" height="400" fps="{FPS}" totalTime="{LENGTH}">{inside}</scene>{effect}</embedScene>')
    out["repeat_group"] = scene([group(100, fx("radialrepeat", count=12, radius=300))], "repeatgroup")
    out["repeat_group_time"] = scene([group(100, fx("radialrepeat", count=12, radius=300, copyDelay=0.05))], "repeatgrouptime")
    border = lambda size, color: f'<border enabled="true" direction="outside"><color value="{color}"/><size value="{size}"/></border>'
    plain = "".join(shape(121 + k, 60 + 40 * k, 100 + 20 * k, w=60, h=60, s=".star5", rotation=spin) for k in range(7))
    out["border_group"] = scene([f'<embedScene id="120" label="g" startTime="0" endTime="{LENGTH}"><transform>{moving(0, 540, 540)}</transform>'
                                 f'<scene width="400" height="400" fps="{FPS}" totalTime="{LENGTH}">{plain}</scene>{border(24, "#ffffffff") + border(12, "#ff202020")}</embedScene>'], "bordergroup")
    out["borders"] = scene([shape(110 + k, x, y, media=k % 2 == 0, location=moving(k, x, y), extra=border(24, "#ffffffff") + border(12, "#ff202020"))
                            for k, (x, y) in enumerate(grid(6))], "borders")
    out["pieces_whole"] = scene([camera, fracture, scatter, ball], "pieces", ' depthOrder="true"')
    out["pieces_mix"] = scene([camera, fracture, scatter, ball], "pieces", ' depthOrder="true" depthSort="piece"')
    return out


def effect_keys(text):
    import re
    return sorted(set(re.findall(r'effect id="absent\.([a-z0-9]+)"', text)))


def build(source, out):
    subprocess.run(["sh", str(ROOT / "tools/render_bench/build.sh"), str(source), str(out)], check=True)


def head_sources(rev, work):
    dest = work / f"src-{rev}"
    if not (dest / "shared/cpp").exists():
        data = subprocess.run(["git", "-C", str(ROOT), "archive", rev, "shared/cpp"], check=True, capture_output=True).stdout
        tarfile.open(fileobj=io.BytesIO(data)).extractall(dest)
    return dest / "shared/cpp"


def run(binary, effects, scene_file, scale, runs, outdir, playing=False, gpu=False):
    outdir.mkdir(parents=True, exist_ok=True)
    ms = [str(f * 1000.0 / FPS) for f in FRAMES]
    env = {k: v for k, v in os.environ.items() if k not in ("AM_FAST", "AM_GPU")}
    env.update({"AM_FAST": "1"} if playing else {})
    env.update({"AM_GPU": "1"} if gpu else {})
    p = subprocess.run([str(binary), str(effects), str(scene_file), str(scale), str(runs), str(outdir)] + ms,
                       capture_output=True, text=True, check=True, env=env)
    if p.stderr.strip():
        print(p.stderr.strip(), file=sys.stderr)
    return [json.loads(line) for line in p.stdout.splitlines() if line.startswith("{")]


def summary(results):
    cold = sum(results[0]["ms"])
    warm = [sum(r["ms"]) for r in results[1:]]
    per = sorted(x for r in results[1:] for x in r["ms"])
    p95 = per[min(len(per) - 1, int(round(0.95 * (len(per) - 1))))]
    return {"cold_ms": round(cold, 2), "warm_ms": [round(w, 2) for w in warm], "warm_median_ms": round(statistics.median(warm), 2),
            "warm_frame_p95_ms": round(p95, 2), "breaks": results[-1]["breaks"]}


def compare(a, b, width, height):
    import numpy as np
    worst, changed, exact = 0, 0, 0
    for f in range(len(FRAMES)):
        x = np.fromfile(a / f"frame{f}.rgba", dtype=np.uint8).astype(np.int16)
        y = np.fromfile(b / f"frame{f}.rgba", dtype=np.uint8).astype(np.int16)
        d = np.abs(x - y)
        worst = max(worst, int(d.max()))
        changed += int((d > 0).sum())
        exact += int(d.max() == 0)
    return {"max_channel_diff": worst, "changed_channels": changed, "identical_frames": exact, "frames": len(FRAMES),
            "channels": width * height * 4 * len(FRAMES)}


LEFT_OUT = {"v5.7.1": {"zoom_blur": 2.5, "zoom_blur_twice": 2.5}}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--work", default=str(ROOT / "build/render_bench"))
    ap.add_argument("--base", default="HEAD")
    ap.add_argument("--scale", type=float, default=0.5)
    ap.add_argument("--runs", type=int, default=3)
    ap.add_argument("--only", default="")
    ap.add_argument("--report", default="")
    ap.add_argument("--no-build", action="store_true")
    ap.add_argument("--playing", action="store_true", help="draw like the preview while it plays")
    ap.add_argument("--gpu", action="store_true", help="draw on the Mac GPU like the app")
    ap.add_argument("--gate", type=float, default=0, help="fail when a scene is this much slower than the base, e.g. 1.15")
    args = ap.parse_args()
    work = Path(args.work)
    work.mkdir(parents=True, exist_ok=True)
    base_bin, cur_bin = work / "base/render_bench", work / "current/render_bench"
    if not args.no_build:
        build(head_sources(args.base, work), work / "base")
        build(ROOT / "shared/cpp", work / "current")
    report = {"base": args.base, "scale": args.scale, "runs": args.runs, "frames": FRAMES, "scenes": {}}
    for name, text in scenes().items():
        if args.only and name not in args.only.split(","):
            continue
        (work / "scenes").mkdir(exist_ok=True)
        scene_file = work / "scenes" / f"{name}.xml"
        scene_file.write_text(text)
        effects = work / "scenes" / f"{name}.effects"
        effects.write_text("\n".join(effect_xml(k) for k in effect_keys(text)) + "\n")
        base = run(base_bin, effects, scene_file, args.scale, args.runs, work / "out" / name / "base", args.playing, args.gpu)
        cur = run(cur_bin, effects, scene_file, args.scale, args.runs, work / "out" / name / "current", args.playing, args.gpu)
        entry = {"base": summary(base), "current": summary(cur),
                 "pixels": compare(work / "out" / name / "base", work / "out" / name / "current", base[0]["width"], base[0]["height"])}
        entry["speedup"] = round(entry["base"]["warm_median_ms"] / max(entry["current"]["warm_median_ms"], 1e-9), 2)
        report["scenes"][name] = entry
        print(name, json.dumps(entry))
    if args.report:
        Path(args.report).write_text(json.dumps(report, indent=1) + "\n")
    if args.gate:
        extra = LEFT_OUT.get(args.base, {})
        for n in sorted(extra.keys() & report["scenes"].keys()):
            print(f"{n}: {args.base} left the blur out while playing, so up to {extra[n]}x is allowed; now {round(1 / report['scenes'][n]['speedup'], 2)}x")
        slower = {n: e["speedup"] for n, e in report["scenes"].items() if e["speedup"] * extra.get(n, args.gate) < 1}
        if slower:
            sys.exit("slower than " + args.base + ": " + ", ".join(f"{n} {round(1 / v, 2)}x" for n, v in slower.items()))
        print("no scene is slower than", args.base)


if __name__ == "__main__":
    main()
