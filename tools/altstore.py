#!/usr/bin/env python3
import argparse
import datetime
import json
import plistlib
import re
import subprocess
import tempfile
import zipfile
from pathlib import Path

from site_build import REPO, ROOT, SITE, SITE_URL

SOURCE = SITE / "altstore/source.json"
BASE = SITE_URL + "altstore/"


def read_ipa(path):
    with zipfile.ZipFile(path) as z:
        app = next(n[:-len("Info.plist")] for n in z.namelist() if re.fullmatch(r"Payload/[^/]+\.app/Info\.plist", n))
        info = plistlib.loads(z.read(app + "Info.plist"))
        with tempfile.TemporaryDirectory() as folder:
            binary = Path(folder) / "app"
            binary.write_bytes(z.read(app + info["CFBundleExecutable"]))
            signed = subprocess.run(["codesign", "-d", "--entitlements", "-", "--xml", str(binary)], capture_output=True).stdout
    return info, sorted(plistlib.loads(signed)) if signed.strip() else []


def news(version):
    text = (ROOT / "shared/assets/whats-new" / (version + ".md")).read_text()
    lead = next(line for line in text.splitlines()[1:] if line.strip())
    return re.sub(r"\*\*|\[([^\]]*)\]\([^)]*\)", lambda m: m.group(1) or "", lead).strip()


def source(info, rights, size, text, date, older):
    version = info["CFBundleShortVersionString"]
    entry = {"version": version, "buildVersion": info["CFBundleVersion"], "date": date, "localizedDescription": text,
             "downloadURL": "%s/releases/download/v%s/AbsentMotion-%s-ios.ipa" % (REPO, version, version), "size": size, "minOSVersion": info["MinimumOSVersion"]}
    about = ("AbsentMotion is a free and open source motion graphics, animation and video editor. Everything runs on your device and works offline. "
             "No account, no ads, no subscription, and your projects stay with you.\n\n"
             "• Layers on a timeline: shapes, text, pictures, videos, sound, drawings, groups and 3D models\n"
             "• Keyframes and easing curves for every value\n"
             "• More than 200 effects, one-tap transitions and animations\n"
             "• Motion tracking, masks, speed ramps, captions from speech\n"
             "• Export as MP4, MOV, GIF, sound or pictures\n"
             "• Opens projects from Alight Motion\n\n"
             "AbsentMotion is an independent project and is not affiliated with Alight Motion.\n\n" + SITE_URL)
    return {
        "name": "AbsentMotion", "subtitle": "Free motion graphics and video editor", "description": about, "iconURL": BASE + "icon.png", "headerURL": BASE + "header.png",
        "website": SITE_URL, "tintColor": "#FF5C35", "featuredApps": [info["CFBundleIdentifier"]],
        "apps": [{
            "name": "AbsentMotion", "bundleIdentifier": info["CFBundleIdentifier"], "developerName": "AbsentMotion", "subtitle": "Free motion graphics and video editor",
            "localizedDescription": about, "iconURL": BASE + "icon.png", "tintColor": "#FF5C35", "category": "photo-video",
            "screenshots": [BASE + p.name for p in sorted(SOURCE.parent.glob("[0-9].jpg"))],
            "versions": [entry] + [v for v in older if v["version"] != version],
            "appPermissions": {"entitlements": rights, "privacy": {k: v for k, v in sorted(info.items()) if re.fullmatch(r"NS\w+UsageDescription", k)}},
        }],
        "news": [],
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Writes site/altstore/source.json, the file AltStore and SideStore read, from the released .ipa")
    parser.add_argument("ipa", type=Path)
    parser.add_argument("--date", default=datetime.date.today().isoformat())
    args = parser.parse_args()
    info, rights = read_ipa(args.ipa)
    older = json.loads(SOURCE.read_text())["apps"][0]["versions"] if SOURCE.exists() else []
    made = source(info, rights, args.ipa.stat().st_size, news(info["CFBundleShortVersionString"]), args.date, older)
    SOURCE.write_text(json.dumps(made, indent=2, ensure_ascii=False) + "\n")
    print("%s: version %s, %d older" % (SOURCE.relative_to(ROOT), info["CFBundleShortVersionString"], len(made["apps"][0]["versions"]) - 1))
