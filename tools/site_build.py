#!/usr/bin/env python3
import argparse
import json
import os
import re
from collections import Counter
import shutil
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
from html import escape
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SITE = ROOT / "site"
ASSETS = ROOT / "shared/assets"
EFFECTS = ASSETS / "effects"
OUT = ROOT / "build/site"
HELP = ASSETS / "help"
HELP_DATA = SITE / "data/help-translations"
EFFECT_NAMES = EFFECTS / "i18n"
LANGUAGES_KT = ROOT / "android/src/main/kotlin/app/absentmotion/i18n/AppLanguage.kt"
SHORTCUTS_KT = ROOT / "shared/kotlin/app/absentmotion/desk/DeskShortcuts.kt"
STRINGS_XML = ROOT / "shared/res/values/strings.xml"
MAC_MODS = [("ctrl", "\u2303", "Control"), ("alt", "\u2325", "Option"), ("shift", "\u21e7", "Shift"), ("cmd", "\u2318", "Command")]
PC_MODS = [("cmd", "Ctrl"), ("ctrl", "Ctrl"), ("alt", "Alt"), ("shift", "Shift")]
KEY_NAMES = {
    "Comma": (",", None, ","), "Period": (".", None, "."), "Equals": ("=", None, "="), "Minus": ("-", None, "-"), "Plus": ("+", None, "+"),
    "LeftBracket": ("[", None, "["), "RightBracket": ("]", None, "]"),
    "Left": ("\u2190", "Left arrow", "\u2190"), "Right": ("\u2192", "Right arrow", "\u2192"), "Up": ("\u2191", "Up arrow", "\u2191"), "Down": ("\u2193", "Down arrow", "\u2193"),
    "Home": ("\u2196", "Home (fn \u2190)", "Home"), "End": ("\u2198", "End (fn \u2192)", "End"),
    "Delete": ("\u2326", "Forward Delete (fn \u232b)", "Delete"), "Backspace": ("\u232b", "Delete", "Backspace"),
    "Space": ("Space", None, "Space"), "Enter": ("\u21a9\ufe0e", "Return", "Enter"), "Esc": ("esc", None, "Esc"), "Tab": ("\u21e5", "Tab", "Tab"),
}
KEY_ALIASES = {"DirectionLeft": "Left", "DirectionRight": "Right", "DirectionUp": "Up", "DirectionDown": "Down", "MoveHome": "Home", "MoveEnd": "End", "Spacebar": "Space",
               "Zero": "0", "One": "1", "Two": "2", "Three": "3", "Four": "4", "Five": "5", "Six": "6", "Seven": "7", "Eight": "8", "Nine": "9"}
MOUSE = {"Click": "click", "Scroll": "scroll", "Drag": "drag"}
STRING_FOLDERS = {"id": "in"}
RTL = {"ar", "fa", "ur"}
PARTIAL = {"en-GB"}
REPO = "https://github.com/Comett1225/AbsentMotion"
SITE_URL = "https://absentmotion.com/"
LINUX_ARM64_VERSION = "5.4.1"
OWNER = REPO.split("/")[3].lower()
SHORT = {
    "repo": REPO,
    "releases": REPO + "/releases",
    "issues": REPO + "/issues",
    "report-form": "https://forms.gle/6bY8KBPMKc2iUypV6",
    "feature-form": "https://forms.gle/5ZohVpB2eBPvzhu4A",
    "discord": "https://discord.gg/xXEHj8Sx8X",
    "privacy-file": REPO + "/blob/main/PRIVACY.md",
    "license-file": REPO + "/blob/main/LICENSE",
    "notices-file": REPO + "/blob/main/THIRD_PARTY_NOTICES.md",
}
GROUPS = ["Start", "Interface", "Create", "Sound and AI", "Export and projects", "Help"]
CATEGORIES = [("color", "Color & Light"), ("drawing", "Drawing & Edge"), ("blur", "Blur"), ("distort", "Distortion/Warp"), ("procedural", "Procedural"),
              ("3d", "3D"), ("move", "Move/Transform"), ("repeat", "Repeat"), ("key", "Matte/Mask/Key"), ("opacity", "Opacity/Visibility"), ("text", "Text"), ("other", "Other")]
TIERS = {"latest", "compatible", "unsupported"}
AI_CLASSES = {"great", "good", "slow"}
DEVICE_KEYS = ["brand", "name", "aliases", "modelCodes", "year", "launchAndroid", "maxAndroid", "chip", "ramGB", "arm64",
               "vulkan11", "tier", "aiClass", "notes", "confidence"]
CHROME = [
    "Contents", "Effects", "Help", "On this page", "Next and previous page",
    "Start", "Interface", "Create", "Sound and AI", "Export and projects",
    "All {count} effects", "Every effect with its settings, ranges and defaults.", "Categories",
    "Added in version {version}", "Added in version 2.1.0 or earlier", "Preview of the {name} effect",
    "Presets", "Pick one from the effect\u2019s detail page in the Effects Library. Each one is a ready-made setting you can keep editing.",
    "Settings", "This effect has no settings.", "Setting", "Type", "Range", "Default", "More {category} effects",
    "Choice", "On or off", "On", "Off", "Color", "Text", "(empty)", "Point (X, Y)", "Angle", "Number",
    "{low} to {high}", "{range} (at most the layer\u2019s length)", "{color}, {percent}% opaque", ", ",
    "Palette", "{count} colors", "Computer", "or", "click", "scroll", "drag",
]
RTL_CSS = (
    "[dir=rtl] th,[dir=rtl] td{text-align:right}\n"
    "[dir=rtl] blockquote{border-left:0;border-right:4px solid var(--line)}\n"
    "[dir=rtl] .callout{border-left:0;border-right:4px solid var(--link);border-radius:.6rem 0 0 .6rem}\n"
    "[dir=rtl] .callout.warn{border-right-color:var(--bad)}\n"
    "[dir=rtl] .callout.tip{border-right-color:var(--ok)}\n"
    "[dir=rtl] .toc ul{padding-left:0;padding-right:1.1rem}\n"
    "[dir=rtl] .sw{margin-right:0;margin-left:.4em}\n"
    "[dir=rtl] pre,[dir=rtl] code{direction:ltr;unicode-bidi:isolate}\n"
    "[dir=rtl] .keys{direction:ltr;unicode-bidi:isolate}\n"
    "@media (min-width:900px){[dir=rtl] body.app figure,[dir=rtl] body.app .fx-thumb{float:left;clear:left;margin:.4rem 2rem 1rem 0}}\n"
)
OTHER_EDITORS = ("alight", "capcut", "kinemaster", "premiere pro", "davinci", "filmora", "inshot")
DEVICE_ICONS = {
    "android": '<path fill="currentColor" d="M18.4395 5.5586c-.675 1.1664-1.352 2.3318-2.0274 3.498-.0366-.0155-.0742-.0286-.1113-.043-1.8249-.6957-3.484-.8-4.42-.787-1.8551.0185-3.3544.4643-4.2597.8203-.084-.1494-1.7526-3.021-2.0215-3.4864a1.1451 1.1451 0 0 0-.1406-.1914c-.3312-.364-.9054-.4859-1.379-.203-.475.282-.7136.9361-.3886 1.5019 1.9466 3.3696-.0966-.2158 1.9473 3.3593.0172.031-.4946.2642-1.3926 1.0177C2.8987 12.176.452 14.772 0 18.9902h24c-.119-1.1108-.3686-2.099-.7461-3.0683-.7438-1.9118-1.8435-3.2928-2.7402-4.1836a12.1048 12.1048 0 0 0-2.1309-1.6875c.6594-1.122 1.312-2.2559 1.9649-3.3848.2077-.3615.1886-.7956-.0079-1.1191a1.1001 1.1001 0 0 0-.8515-.5332c-.5225-.0536-.9392.3128-1.0488.5449zm-.0391 8.461c.3944.5926.324 1.3306-.1563 1.6503-.4799.3197-1.188.0985-1.582-.4941-.3944-.5927-.324-1.3307.1563-1.6504.4727-.315 1.1812-.1086 1.582.4941zM7.207 13.5273c.4803.3197.5506 1.0577.1563 1.6504-.394.5926-1.1038.8138-1.584.4941-.48-.3197-.5503-1.0577-.1563-1.6504.4008-.6021 1.1087-.8106 1.584-.4941z"/>',
    "chromebook": '<path fill="currentColor" d="M12 0C8.21 0 4.831 1.757 2.632 4.501l3.953 6.848A5.454 5.454 0 0 1 12 6.545h10.691A12 12 0 0 0 12 0zM1.931 5.47A11.943 11.943 0 0 0 0 12c0 6.012 4.42 10.991 10.189 11.864l3.953-6.847a5.45 5.45 0 0 1-6.865-2.29zm13.342 2.166a5.446 5.446 0 0 1 1.45 7.09l.002.001h-.002l-5.344 9.257c.206.01.413.016.621.016 6.627 0 12-5.373 12-12 0-1.54-.29-3.011-.818-4.364zM12 16.364a4.364 4.364 0 1 1 0-8.728 4.364 4.364 0 0 1 0 8.728Z"/>',
    "mac": '<path fill="currentColor" d="M12.152 6.896c-.948 0-2.415-1.078-3.96-1.04-2.04.027-3.91 1.183-4.961 3.014-2.117 3.675-.546 9.103 1.519 12.09 1.013 1.454 2.208 3.09 3.792 3.039 1.52-.065 2.09-.987 3.935-.987 1.831 0 2.35.987 3.96.948 1.637-.026 2.676-1.48 3.676-2.948 1.156-1.688 1.636-3.325 1.662-3.415-.039-.013-3.182-1.221-3.22-4.857-.026-3.04 2.48-4.494 2.597-4.559-1.429-2.09-3.623-2.324-4.39-2.376-2-.156-3.675 1.09-4.61 1.09zM15.53 3.83c.843-1.012 1.4-2.427 1.245-3.83-1.207.052-2.662.805-3.532 1.818-.78.896-1.454 2.338-1.273 3.714 1.338.104 2.715-.688 3.559-1.701"/>',
    "windows": '<path fill="currentColor" d="M2 2h9.4v9.4H2zm10.6 0H22v9.4h-9.4zM2 12.6h9.4V22H2zm10.6 0H22V22h-9.4z"/>',
    "linux": '<path fill="currentColor" d="M12.504 0c-.155 0-.315.008-.48.021-4.226.333-3.105 4.807-3.17 6.298-.076 1.092-.3 1.953-1.05 3.02-.885 1.051-2.127 2.75-2.716 4.521-.278.832-.41 1.684-.287 2.489a.424.424 0 00-.11.135c-.26.268-.45.6-.663.839-.199.199-.485.267-.797.4-.313.136-.658.269-.864.68-.09.189-.136.394-.132.602 0 .199.027.4.055.536.058.399.116.728.04.97-.249.68-.28 1.145-.106 1.484.174.334.535.47.94.601.81.2 1.91.135 2.774.6.926.466 1.866.67 2.616.47.526-.116.97-.464 1.208-.946.587-.003 1.23-.269 2.26-.334.699-.058 1.574.267 2.577.2.025.134.063.198.114.333l.003.003c.391.778 1.113 1.132 1.884 1.071.771-.06 1.592-.536 2.257-1.306.631-.765 1.683-1.084 2.378-1.503.348-.199.629-.469.649-.853.023-.4-.2-.811-.714-1.376v-.097l-.003-.003c-.17-.2-.25-.535-.338-.926-.085-.401-.182-.786-.492-1.046h-.003c-.059-.054-.123-.067-.188-.135a.357.357 0 00-.19-.064c.431-1.278.264-2.55-.173-3.694-.533-1.41-1.465-2.638-2.175-3.483-.796-1.005-1.576-1.957-1.56-3.368.026-2.152.236-6.133-3.544-6.139zm.529 3.405h.013c.213 0 .396.062.584.198.19.135.33.332.438.533.105.259.158.459.166.724 0-.02.006-.04.006-.06v.105a.086.086 0 01-.004-.021l-.004-.024a1.807 1.807 0 01-.15.706.953.953 0 01-.213.335.71.71 0 00-.088-.042c-.104-.045-.198-.064-.284-.133a1.312 1.312 0 00-.22-.066c.05-.06.146-.133.183-.198.053-.128.082-.264.088-.402v-.02a1.21 1.21 0 00-.061-.4c-.045-.134-.101-.2-.183-.333-.084-.066-.167-.132-.267-.132h-.016c-.093 0-.176.03-.262.132a.8.8 0 00-.205.334 1.18 1.18 0 00-.09.4v.019c.002.089.008.179.02.267-.193-.067-.438-.135-.607-.202a1.635 1.635 0 01-.018-.2v-.02a1.772 1.772 0 01.15-.768c.082-.22.232-.406.43-.533a.985.985 0 01.594-.2zm-2.962.059h.036c.142 0 .27.048.399.135.146.129.264.288.344.465.09.199.14.4.153.667v.004c.007.134.006.2-.002.266v.08c-.03.007-.056.018-.083.024-.152.055-.274.135-.393.2.012-.09.013-.18.003-.267v-.015c-.012-.133-.04-.2-.082-.333a.613.613 0 00-.166-.267.248.248 0 00-.183-.064h-.021c-.071.006-.13.04-.186.132a.552.552 0 00-.12.27.944.944 0 00-.023.33v.015c.012.135.037.2.08.334.046.134.098.2.166.268.01.009.02.018.034.024-.07.057-.117.07-.176.136a.304.304 0 01-.131.068 2.62 2.62 0 01-.275-.402 1.772 1.772 0 01-.155-.667 1.759 1.759 0 01.08-.668 1.43 1.43 0 01.283-.535c.128-.133.26-.2.418-.2zm1.37 1.706c.332 0 .733.065 1.216.399.293.2.523.269 1.052.468h.003c.255.136.405.266.478.399v-.131a.571.571 0 01.016.47c-.123.31-.516.643-1.063.842v.002c-.268.135-.501.333-.775.465-.276.135-.588.292-1.012.267a1.139 1.139 0 01-.448-.067 3.566 3.566 0 01-.322-.198c-.195-.135-.363-.332-.612-.465v-.005h-.005c-.4-.246-.616-.512-.686-.71-.07-.268-.005-.47.193-.6.224-.135.38-.271.483-.336.104-.074.143-.102.176-.131h.002v-.003c.169-.202.436-.47.839-.601.139-.036.294-.065.466-.065zm2.8 2.142c.358 1.417 1.196 3.475 1.735 4.473.286.534.855 1.659 1.102 3.024.156-.005.33.018.513.064.646-1.671-.546-3.467-1.089-3.966-.22-.2-.232-.335-.123-.335.59.534 1.365 1.572 1.646 2.757.13.535.16 1.104.021 1.67.067.028.135.06.205.067 1.032.534 1.413.938 1.23 1.537v-.043c-.06-.003-.12 0-.18 0h-.016c.151-.467-.182-.825-1.065-1.224-.915-.4-1.646-.336-1.77.465-.008.043-.013.066-.018.135-.068.023-.139.053-.209.064-.43.268-.662.669-.793 1.187-.13.533-.17 1.156-.205 1.869v.003c-.02.334-.17.838-.319 1.35-1.5 1.072-3.58 1.538-5.348.334a2.645 2.645 0 00-.402-.533 1.45 1.45 0 00-.275-.333c.182 0 .338-.03.465-.067a.615.615 0 00.314-.334c.108-.267 0-.697-.345-1.163-.345-.467-.931-.995-1.788-1.521-.63-.4-.986-.87-1.15-1.396-.165-.534-.143-1.085-.015-1.645.245-1.07.873-2.11 1.274-2.763.107-.065.037.135-.408.974-.396.751-1.14 2.497-.122 3.854a8.123 8.123 0 01.647-2.876c.564-1.278 1.743-3.504 1.836-5.268.048.036.217.135.289.202.218.133.38.333.59.465.21.201.477.335.876.335.039.003.075.006.11.006.412 0 .73-.134.997-.268.29-.134.52-.334.74-.4h.005c.467-.135.835-.402 1.044-.7zm2.185 8.958c.037.6.343 1.245.882 1.377.588.134 1.434-.333 1.791-.765l.211-.01c.315-.007.577.01.847.268l.003.003c.208.199.305.53.391.876.085.4.154.78.409 1.066.486.527.645.906.636 1.14l.003-.007v.018l-.003-.012c-.015.262-.185.396-.498.595-.63.401-1.746.712-2.457 1.57-.618.737-1.37 1.14-2.036 1.191-.664.053-1.237-.2-1.574-.898l-.005-.003c-.21-.4-.12-1.025.056-1.69.176-.668.428-1.344.463-1.897.037-.714.076-1.335.195-1.814.12-.465.308-.797.641-.984l.045-.022zm-10.814.049h.01c.053 0 .105.005.157.014.376.055.706.333 1.023.752l.91 1.664.003.003c.243.533.754 1.064 1.189 1.637.434.598.77 1.131.729 1.57v.006c-.057.744-.48 1.148-1.125 1.294-.645.135-1.52.002-2.395-.464-.968-.536-2.118-.469-2.857-.602-.369-.066-.61-.2-.723-.4-.11-.2-.113-.602.123-1.23v-.004l.002-.003c.117-.334.03-.752-.027-1.118-.055-.401-.083-.71.043-.94.16-.334.396-.4.69-.533.294-.135.64-.202.915-.47h.002v-.002c.256-.268.445-.601.668-.838.19-.201.38-.336.663-.336zm7.159-9.074c-.435.201-.945.535-1.488.535-.542 0-.97-.267-1.28-.466-.154-.134-.28-.268-.373-.335-.164-.134-.144-.333-.074-.333.109.016.129.134.199.2.096.066.215.2.36.333.292.2.68.467 1.167.467.485 0 1.053-.267 1.398-.466.195-.135.445-.334.648-.467.156-.136.149-.267.279-.267.128.016.034.134-.147.332a8.097 8.097 0 01-.69.468zm-1.082-1.583V5.64c-.006-.02.013-.042.029-.05.074-.043.18-.027.26.004.063 0 .16.067.15.135-.006.049-.085.066-.135.066-.055 0-.092-.043-.141-.068-.052-.018-.146-.008-.163-.065zm-.551 0c-.02.058-.113.049-.166.066-.047.025-.086.068-.14.068-.05 0-.13-.02-.136-.068-.01-.066.088-.133.15-.133.08-.031.184-.047.259-.005.019.009.036.03.03.05v.02h.003z"/>',
    "ios": '<path fill="currentColor" d="M1.1 6.05C.486 6.05 0 6.53 0 7.13A1.08 1.08 0 0 0 1.1 8.21C1.72 8.21 2.21 7.73 2.21 7.13C2.21 6.53 1.72 6.05 1.1 6.05M8.71 6.07C5.35 6.07 3.25 8.36 3.25 12C3.25 15.67 5.35 17.95 8.71 17.95C12.05 17.95 14.16 15.67 14.16 12C14.16 8.36 12.05 6.07 8.71 6.07M19.55 6.07C17.05 6.07 15.27 7.45 15.27 9.5C15.27 11.13 16.28 12.15 18.4 12.64L19.89 13C21.34 13.33 21.93 13.81 21.93 14.64C21.93 15.6 20.96 16.28 19.58 16.28C18.17 16.28 17.11 15.59 17 14.53H15C15.08 16.65 16.82 17.95 19.46 17.95C22.25 17.95 24 16.58 24 14.4C24 12.69 23 11.72 20.68 11.19L19.35 10.89C17.94 10.55 17.36 10.1 17.36 9.34C17.36 8.38 18.24 7.74 19.54 7.74C20.85 7.74 21.75 8.39 21.85 9.46H23.81C23.76 7.44 22.09 6.07 19.55 6.07M8.71 7.82C10.75 7.82 12.06 9.45 12.06 12C12.06 14.57 10.75 16.2 8.71 16.2C6.65 16.2 5.35 14.57 5.35 12C5.35 9.45 6.65 7.82 8.71 7.82M.111 9.31V17.76H2.1V9.31H.11Z"/>',
}
DOWNLOAD_ICONS = {
    "dl-foss": "android", "dl-compatible": "android", "dl-compatible32": "android", "dl-x86": "chromebook", "dl-foss-x86": "chromebook", "dl-compatible-x86": "chromebook",
    "dl-mac-arm64": "mac", "dl-mac-x64": "mac", "dl-windows": "windows", "dl-linux-x86_64-appimage": "linux", "dl-linux-arm64-appimage": "linux", "dl-ios": "ios",
}


def version():
    for line in (ROOT / "version.properties").read_text().splitlines():
        if line.startswith("versionName="):
            return line.split("=", 1)[1].strip()
    raise SystemExit("version.properties has no versionName")


def read_strings(path):
    if not path.is_file():
        return {}
    return {node.get("name"): "".join(node.itertext()).replace("\\'", "'").replace('\\"', '"').strip() for node in ET.parse(path).getroot().findall("string")}


def load_shortcuts(tag=None):
    strings = read_strings(STRINGS_XML)
    if tag:
        strings.update({k: v for k, v in read_strings(ROOT / "shared/res" / ("values-" + re.sub(r"-(\w+)$", r"-r\1", STRING_FOLDERS.get(tag, tag))) / "strings.xml").items() if v})
    text = SHORTCUTS_KT.read_text()
    body = text.split("enum class Shortcut(", 1)[1]
    body = body[body.index("{") + 1:body.index(";\n")]
    groups = {}
    everywhere = []
    for line in body.strip().split("\n"):
        if re.match(r"\s*\w+\(R\.string\.\w+, R\.string\.\w+, emptyList\(\)", line):
            continue
        m = re.match(r"\s*(\w+)\(R\.string\.(\w+), R\.string\.(\w+), listOf\(", line)
        chords = re.findall(r"(cmd|plain)\(Key\.(\w+)((?:, \w+ = true)*)\)", line)
        if not m or not chords or any(k not in strings for k in m.group(2, 3)):
            raise SystemExit("site_build: cannot read this shortcut in %s: %s" % (SHORTCUTS_KT.relative_to(ROOT), line.strip()))
        keys = [(("cmd",) if kind == "cmd" else ()) + tuple(f for f in ("alt", "shift") if f + " = true" in flags) for kind, _, flags in chords]
        keys = [(mods, KEY_ALIASES.get(key, key)) for mods, (_, key, _) in zip(keys, chords)]
        shown = [(mods, key) for mods, key in keys if not key.startswith("NumPad") and not ("shift" in mods and (tuple(x for x in mods if x != "shift"), key) in keys)]
        label = (strings["play_play"] + " / " + strings["play_pause"] if m.group(1) == "PlayPause" else strings[m.group(3)]).rstrip("\u2026.")
        groups.setdefault(m.group(2), (strings[m.group(2)], []))[1].append((label, ", ".join(" ".join(mods + (key,)) for mods, key in shown)))
        if "global = true" in line:
            everywhere.append(label)
    return list(groups.values()), everywhere


def latest_changes(text):
    entry = re.split(r"^## ", text, flags=re.M)[1]
    head, _, body = entry.partition("\n")
    out = ["## Version " + head.split("]")[0].strip("[ ")]
    for part in re.split(r"^### ", body, flags=re.M)[1:]:
        name, _, rest = part.partition("\n")
        out.append("## " + {"Added": "New", "Changed": "Improvements", "Fixed": "Bug fixes"}.get(name.strip(), name.strip()))
        items = [line[2:] for line in rest.splitlines() if line.startswith("- ")]
        labels = [(re.match(r"([^:.]{2,40}): ", item) or [None, None])[1] for item in items]
        groups = {}
        for item, label in zip(items, labels):
            grouped = label and labels.count(label) > 2
            item = item[len(label) + 2:] if grouped else item
            groups.setdefault(label if grouped else "", []).append("- " + re.sub(r"^([^.:]{2,70}?) - ", r"**\1** - ", item[0].upper() + item[1:]))
        for label, lines in sorted(groups.items(), key=lambda g: g[0] != ""):
            out += (["### " + label] if label else []) + ["\n".join(lines)]
    return "\n\n".join(out) + "\n"


def front(text):
    meta = {}
    if text.startswith("---\n"):
        head, _, body = text[4:].partition("\n---\n")
        for line in head.splitlines():
            key, _, value = line.partition(":")
            meta[key.strip()] = value.strip()
        return meta, body
    return meta, text


def image_size(path):
    data = path.read_bytes()[:64]
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return struct.unpack(">II", data[16:24])
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        kind = data[12:16]
        if kind == b"VP8X":
            return 1 + int.from_bytes(data[24:27], "little"), 1 + int.from_bytes(data[27:30], "little")
        if kind == b"VP8L":
            bits = int.from_bytes(data[21:25], "little")
            return 1 + (bits & 0x3FFF), 1 + ((bits >> 14) & 0x3FFF)
        if kind == b"VP8 ":
            return struct.unpack("<HH", data[26:30])[0] & 0x3FFF, struct.unpack("<HH", data[26:30])[1] & 0x3FFF
    raise SystemExit("cannot read the size of " + str(path))


def slugify(text):
    return re.sub(r"[^a-z0-9]+", "-", re.sub(r"<[^>]+>", "", text).lower()).strip("-") or "section"


def number(value):
    text = ("%.4f" % value).rstrip("0").rstrip(".")
    return "0" if text in ("", "-0") else text


class Page:
    def __init__(self, slug, meta, body):
        self.slug = slug
        self.meta = meta
        self.body = body
        self.title = meta.get("title", slug)
        self.kind = meta.get("kind", "guide")
        self.site_only = meta.get("site_only") == "true"
        self.group = meta.get("group", "")
        self.order = int(meta.get("order", "0") or 0)
        self.summary = meta.get("summary", "")


class Locale:
    def __init__(self, tag, data, names):
        self.tag = tag
        self.pages = data.get("pages", {})
        self.effect_md = data.get("effects", {})
        self.chrome = data.get("chrome", {})
        self.fx = names.get("effects", {})
        self.categories = names.get("categories", {})


class Site:
    def __init__(self, target, locale=None, base=None):
        self.target = target
        self.locale = locale
        self.base = base
        self.up = 1 if locale else 0
        self.prefix = locale.tag + "/" if locale else ""
        self.rtl = bool(locale) and locale.tag in RTL
        self.chrome = locale.chrome if locale else {}
        self.version = version()
        self.errors = []
        self.files = {}
        self.images = set()
        self.pages = {}
        self.plan = None
        self.id_logs = {}
        for path in sorted((SITE / "pages").glob("*.md")):
            meta, body = front(path.read_text())
            if path.stem == "changelog":
                body = latest_changes((ROOT / "CHANGELOG.md").read_text())
            page = Page(path.stem, meta, body)
            if target == "app" and page.site_only:
                continue
            if locale:
                text = locale.pages[page.slug]
                page.title, page.summary, page.body = text["title"], text.get("summary", ""), text["body"]
            self.pages[page.slug] = page
        self.effects = [self.localise(e) for e in load_effects()] if locale else load_effects()
        self.by_effect = {e["id"]: e for e in self.effects}
        self.devices = load_devices()

    def localise(self, effect):
        text = self.locale.fx[effect["id"]]
        out = dict(effect, name=text["name"], description=text["description"])
        params = []
        for p in effect["params"]:
            translated = text["params"][p["id"]]
            params.append(dict(p, label=translated["label"], **({"options": translated["options"]} if p["type"] == "choice" else {})))
        out["params"] = params
        out["presets"] = [dict(pr, slug=slugify(pr["name"]), name=text["presets"][slugify(pr["name"])]) for pr in effect.get("presets") or []]
        return out

    def raw(self, key):
        return self.chrome.get(key, key)

    def t(self, key, **values):
        text = escape(self.raw(key)).replace("\u2019", "&rsquo;")
        for name, value in values.items():
            text = text.replace("{%s}" % name, value)
        return text

    def category(self, key):
        return self.locale.categories[key] if self.locale else dict(CATEGORIES)[key]

    def heading_id(self, title, used, where):
        plan = self.plan
        if plan is not None and plan["queue"] is not None:
            if plan["queue"]:
                return plan["queue"].pop(0)
            self.fail(where, "more headings than the English page")
            return slugify(title), title
        ident = slugify(title)
        while ident in used:
            ident += "-2"
        used.add(ident)
        if plan is not None:
            plan["log"].append((ident, title))
        return ident, title

    def begin(self, key):
        self.plan = {"log": [], "queue": list(self.base.id_logs.get(key, [])) if self.locale else None}

    def end(self, key, where):
        plan, self.plan = self.plan, None
        if self.locale:
            if plan["queue"]:
                self.fail(where, "fewer headings than the English page")
        else:
            self.id_logs[key] = plan["log"]

    def out_path(self, slug):
        if self.target == "site" and slug == "download":
            return "index.html"
        if self.target == "app" and slug == "guide":
            return "index.html"
        if slug == "effects":
            return "effects/index.html"
        return slug + ".html"

    def href(self, key, depth):
        base = "../" * depth
        if key in SHORT:
            return SHORT[key]
        if key in self.pages:
            return base + self.out_path(key)
        if key.startswith("effect/") and key[7:] in self.by_effect:
            return base + "effects/" + self.by_effect[key[7:]]["page"] + ".html"
        return None

    def thumb(self, name, depth):
        if self.target == "site":
            return "../" * depth + "effects/thumb/" + name
        return "../" * (depth + 1 + self.up) + "effects/thumb/" + name

    def fail(self, where, message):
        self.errors.append("%s: %s" % (where, message))

    def inline(self, text, where, depth):
        codes = []

        def stash(match):
            codes.append(match.group(1))
            return "\x00%d\x00" % (len(codes) - 1)

        def link(match):
            label, url = match.group(1), match.group(2)
            if url.startswith("@"):
                key, _, frag = url[1:].partition("#")
                target = self.href(key, depth)
                if target is None:
                    if key == "download" and self.target == "app":
                        return label
                    self.fail(where, "unknown link @" + key)
                    return label
                return '<a href="%s%s">%s</a>' % (escape(target), "#" + frag if frag else "", label)
            if url.startswith("https://"):
                return '<a href="%s" rel="noopener">%s</a>' % (url, label)
            if url.startswith("#"):
                return '<a href="%s">%s</a>' % (url, label)
            self.fail(where, "bad link " + url)
            return label

        def image(match):
            alt, url = match.group(1), match.group(2)
            if not (SITE / "assets" / url).is_file():
                self.fail(where, "missing image " + url)
                return alt
            self.images.add(url)
            width, height = image_size(SITE / "assets" / url)
            return '<img src="%sassets/%s" width="%d" height="%d" alt="%s" loading="lazy">' % ("../" * (depth + self.up), url, width, height, alt)

        def keys(match):
            codes.append((self.keys_html(match.group(1), where),))
            return "\x00%d\x00" % (len(codes) - 1)

        text = re.sub(r"\{\{keys:([^}]+)\}\}", keys, text)
        text = re.sub(r"`([^`]+)`", stash, text)
        text = escape(text, quote=False)
        text = re.sub(r"!\[([^\]]*)\]\(([^)\s]+)\)", image, text)
        text = re.sub(r"\[([^\]]+)\]\(([^)\s]+)\)", link, text)
        text = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", text)
        text = re.sub(r"(?<![\w*])\*(?!\s)(.+?)(?<!\s)\*(?![\w*])", r"<em>\1</em>", text)

        def unstash(match):
            code = codes[int(match.group(1))]
            return code[0] if isinstance(code, tuple) else "<code>%s</code>" % escape(code, quote=False)

        return re.sub("\x00(\\d+)\x00", unstash, text)

    def keys_html(self, spec, where):
        mac, pc = [], []
        for chord in spec.split(","):
            words = chord.split()
            mods = [w for w in words if w in ("cmd", "ctrl", "alt", "shift")]
            rest = [w for w in words if w not in mods]
            if len(rest) > 1 or rest and rest[0] not in KEY_NAMES and rest[0] not in MOUSE and not re.fullmatch(r"[A-Z0-9]", rest[0]):
                self.fail(where, "unknown keys " + chord.strip())
                return escape(spec)
            key = rest[0] if rest else None
            a = "".join('<kbd title="%s">%s</kbd>' % (title, sign) for name, sign, title in MAC_MODS if name in mods)
            b = [("<kbd>%s</kbd>" % name) for mod, name in PC_MODS if mod in mods and not (mod == "ctrl" and "cmd" in mods)]
            if key in MOUSE:
                a += ('+' if a else "") + '<span class="act">%s</span>' % self.t(MOUSE[key])
                b.append('<span class="act">%s</span>' % self.t(MOUSE[key]))
            elif key:
                sign, title, name = KEY_NAMES.get(key, (key, None, key))
                a += '<kbd title="%s">%s</kbd>' % (title, escape(sign)) if title else "<kbd>%s</kbd>" % escape(sign)
                b.append("<kbd>%s</kbd>" % escape(name))
            mac.append(a)
            pc.append("+".join(b))
        either = ' <span class="or">%s</span> ' % self.t("or")
        return '<span class="keys mac">%s</span><span class="keys pc">%s</span>' % (either.join(mac), either.join(pc))

    def shortcut_markdown(self, inner, where):
        groups, everywhere = load_shortcuts(self.locale.tag if self.locale else None)
        lines = inner.strip().split("\n")
        head = [line for line in lines if line.startswith("|")]
        intro = "\n".join(line for line in lines if not line.startswith("|")).strip()
        if len(head) != 2 or intro.count("{{everywhere}}") != 1:
            self.fail(where, "the shortcuts block needs one paragraph with {{everywhere}} and a two-line table head")
        out = [intro.replace("{{everywhere}}", self.raw(", ").join(everywhere))]
        for group, rows in groups:
            out += ["", "## " + group, ""] + head + ["| %s | {{keys:%s}} |" % (label, spec) for label, spec in rows]
        return "\n".join(out)

    def markdown(self, text, where, depth, heads=None):
        lines = text.replace("{{version}}", self.version if self.target == "site" else "").replace("{{effect_count}}", str(len(self.effects))).split("\n")
        if self.target == "app" and "{{version}}" in text:
            self.fail(where, "{{version}} in the in-app help")
        out = []
        used = set()
        i = 0
        while i < len(lines):
            line = lines[i]
            if not line.strip():
                i += 1
                continue
            if line.startswith("```"):
                end = i + 1
                while end < len(lines) and not lines[end].startswith("```"):
                    end += 1
                out.append("<pre><code>%s</code></pre>" % escape("\n".join(lines[i + 1:end]), quote=False))
                i = end + 1
                continue
            match = re.match(r"^::: (\w+)\s*$", line)
            if match:
                end, level = i + 1, 1
                while end < len(lines) and level:
                    level += 1 if re.match(r"^::: \w+\s*$", lines[end]) else -1 if lines[end].strip() == ":::" else 0
                    end += 1
                inner = "\n".join(lines[i + 1:end - 1])
                kind = match.group(1)
                if kind in ("site", "app"):
                    if kind == self.target:
                        out.append(self.markdown(inner, where, depth, heads))
                elif kind == "os":
                    out.append('<div class="os-pick" role="radiogroup" aria-label="%s">%s</div>' % (self.t("Computer"), "".join(
                        '<input type="radio" name="os" id="os-%s" value="%s"%s><label for="os-%s">%s</label>' % (k, k, " checked" if k == "windows" else "", k, n)
                        for k, n in (("mac", "macOS"), ("windows", "Windows"), ("linux", "Linux")))))
                elif kind == "shortcuts":
                    out.append(self.markdown(self.shortcut_markdown(inner, where), where, depth, heads))
                elif kind in ("mac", "pc"):
                    out.append('<div class="for %s">%s</div>' % (kind, self.markdown(inner, where, depth, heads)))
                elif kind in ("note", "tip", "warn"):
                    out.append('<aside class="callout %s">%s</aside>' % (kind, self.markdown(inner, where, depth, heads)))
                else:
                    self.fail(where, "unknown block " + kind)
                i = end
                continue
            match = re.match(r"^(#{2,4}) (.*?)\s*$", line)
            if match:
                level, title = len(match.group(1)), match.group(2)
                ident, english = self.heading_id(title, used, where)
                if heads is not None and level == 2 and english != "Next":
                    heads.append((ident, re.sub(r"[`*]", "", title)))
                out.append('<h%d id="%s">%s</h%d>' % (level, ident, self.inline(title, where, depth), level))
                i += 1
                continue
            if line.startswith("|") and i + 1 < len(lines) and re.match(r"^\|[\s:|-]+\|\s*$", lines[i + 1]):
                end = i + 2
                while end < len(lines) and lines[end].startswith("|"):
                    end += 1
                out.append(self.table(lines[i], lines[i + 2:end], where, depth))
                i = end
                continue
            if re.match(r"^\s*([-*]|\d+\.)\s+", line):
                html, i = self.list(lines, i, len(line) - len(line.lstrip()), where, depth)
                out.append(html)
                continue
            if line.startswith("> "):
                end = i
                while end < len(lines) and lines[end].startswith(">"):
                    end += 1
                out.append("<blockquote>%s</blockquote>" % self.markdown("\n".join(l[1:].lstrip() for l in lines[i:end]), where, depth))
                i = end
                continue
            if line.strip() == "---":
                out.append("<hr>")
                i += 1
                continue
            end = i
            while end < len(lines) and lines[end].strip() and not re.match(r"^(#{2,4} |```|::: |\||> |\s*([-*]|\d+\.)\s+)", lines[end]):
                end += 1
            para = " ".join(l.strip() for l in lines[i:max(end, i + 1)])
            figure = re.fullmatch(r"!\[([^\]]*)\]\(([^)\s]+)\)", para)
            if figure:
                out.append("<figure>%s<figcaption>%s</figcaption></figure>" % (self.inline(para, where, depth), self.inline(figure.group(1), where, depth)))
            else:
                out.append("<p>%s</p>" % self.inline(para, where, depth))
            i = max(end, i + 1)
        return "\n".join(out)

    def table(self, head, rows, where, depth):
        def cells(row):
            return [c.strip() for c in row.strip().strip("|").split("|")]

        names = cells(head)
        html = ["<div class=\"table-wrap\"><table><thead><tr>%s</tr></thead><tbody>" % "".join("<th>%s</th>" % self.inline(n, where, depth) for n in names)]
        for row in rows:
            html.append("<tr>%s</tr>" % "".join('<td data-label="%s">%s</td>' % (escape(n), self.inline(c, where, depth)) for n, c in zip(names, cells(row))))
        html.append("</tbody></table></div>")
        return "".join(html)

    def list(self, lines, i, indent, where, depth):
        tag = "ol" if re.match(r"^\s*\d+\.", lines[i]) else "ul"
        items = []
        while i < len(lines):
            match = re.match(r"^(\s*)([-*]|\d+\.)\s+(.*)$", lines[i])
            if not match or len(match.group(1)) < indent:
                break
            if len(match.group(1)) > indent:
                sub, i = self.list(lines, i, len(match.group(1)), where, depth)
                items[-1] += sub
                continue
            text = match.group(3)
            i += 1
            while i < len(lines) and lines[i].strip() and not re.match(r"^\s*([-*]|\d+\.)\s+", lines[i]) and lines[i].startswith(" " * (indent + 2)):
                text += " " + lines[i].strip()
                i += 1
            items.append(self.inline(text, where, depth))
        return "<%s>%s</%s>" % (tag, "".join("<li>%s</li>" % item for item in items), tag), i

    def sidebar(self, current, depth):
        base = "../" * depth
        out = []
        for group in GROUPS:
            members = sorted((p for p in self.pages.values() if p.group == group), key=lambda p: p.order)
            if not members:
                continue
            out.append("<h2>%s</h2><ul>" % escape(group))
            for page in members:
                mark = ' aria-current="page"' if page.slug == current else ""
                out.append('<li><a href="%s%s"%s>%s</a></li>' % (base, self.out_path(page.slug), mark, escape(page.title)))
            out.append("</ul>")
        mark = ' aria-current="page"' if current == "effects" else ""
        out.append('<h2>Effects</h2><ul><li><a href="%seffects/index.html"%s>All %d effects</a></li></ul>' % (base, mark, len(self.effects)))
        return "".join(out)

    def sequence(self):
        return [p for g in GROUPS for p in sorted((p for p in self.pages.values() if p.group == g), key=lambda p: p.order)]

    def pager(self, slug, depth):
        order = self.sequence()
        names = [p.slug for p in order]
        if slug not in names:
            return ""
        i = names.index(slug)
        base = "../" * depth
        prev = '<a rel="prev" href="%s%s">%s %s</a>' % (base, self.out_path(order[i - 1].slug), self.back(), escape(order[i - 1].title)) if i else "<span></span>"
        nxt = '<a rel="next" href="%s%s">%s %s</a>' % (base, self.out_path(order[i + 1].slug), escape(order[i + 1].title), self.forward()) if i + 1 < len(order) else "<span></span>"
        return '<nav class="pager" aria-label="%s">%s%s</nav>' % (self.t("Next and previous page"), prev, nxt)

    def back(self):
        return "&rarr;" if self.rtl else "&larr;"

    def forward(self):
        return "&larr;" if self.rtl else "&rarr;"

    def shell(self, path, title, description, body, current, kind="guide", sidebar=True):
        depth = path.count("/")
        base = "../" * depth
        site = self.target == "site"
        if site:
            top = (
                '<header class="top"><a class="brand" href="%sindex.html"><img src="%sassets/logo.png" width="32" height="32" alt="">AbsentMotion</a>'
                '<nav class="main" aria-label="Main"><a href="%sindex.html"%s>Download</a><a href="%sguide.html"%s>Guide</a>'
                '<a href="%seffects/index.html"%s>Effects</a>'
                '<a href="%sroadmap.html"%s>Roadmap</a><a href="%s" rel="noopener">Source</a></nav></header>'
            ) % (
                base, base, base, ' aria-current="page"' if current == "download" else "", base, ' aria-current="page"' if current == "guide" else "",
                base, ' aria-current="page"' if current == "effects" else "",
                base, ' aria-current="page"' if current == "roadmap" else "", REPO)
        else:
            top = '<header class="top appbar"><nav class="main" aria-label="%s"><a href="%sindex.html">%s</a><a href="%seffects/index.html">%s</a></nav></header>' % (
                self.t("Help"), base, self.t("Contents"), base, self.t("Effects"))
        side = ""
        if sidebar and site:
            side = '<input type="checkbox" id="menu" class="menu-box" aria-label="Show the page list"><label for="menu" class="menu-btn">Pages</label><nav class="side" aria-label="Pages">%s</nav>' % self.sidebar(current, depth)
        foot = (
            '<footer><p>AbsentMotion is free and open source under the Apache License 2.0. <a href="%s" rel="noopener">Source code</a> &middot; '
            '<a href="%s" rel="noopener">Privacy</a> &middot; <a href="%scode-signing.html">Code signing policy</a> &middot; <a href="%s" rel="noopener">Report a problem</a> &middot; '
            '<a href="%s" rel="noopener">Bug report form</a> &middot; <a href="%s" rel="noopener">Feature request form</a></p>'
            '<p class="legal">Android, Chrome, ChromeOS, and Chromebook are trademarks of Google LLC; the Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the <a href="https://creativecommons.org/licenses/by/3.0/" rel="noopener">Creative Commons 3.0 Attribution License</a>. Apple, the Apple logo, Mac, macOS, iPhone, iPad, and iPadOS are trademarks of Apple Inc., registered in the U.S. and other countries. IOS is a trademark or registered trademark of Cisco in the U.S. and other countries and is used under license. Windows and the Windows logo are trademarks of Microsoft Corporation in the United States and/or other countries. Linux is the registered trademark of Linus Torvalds in the U.S. and other countries; the Linux penguin (Tux) is by Larry Ewing using GIMP. Discord and the Discord logo are trademarks of Discord Inc. All other trademarks and logos belong to their respective owners and are shown only to identify supported platforms and links.</p></footer>'
            % (REPO, SHORT["privacy-file"], base, SHORT["issues"], SHORT["report-form"], SHORT["feature-form"])) if site else ""
        script = '<script src="%sassets/site.js" defer></script>' % base if site else ""
        shared = "../" * (depth + self.up)
        html = '<html lang="%s" dir="%s">' % (self.locale.tag, "rtl" if self.rtl else "ltr") if self.locale else '<html lang="en">'
        meta = ""
        if site:
            url = page_url(path)
            meta = (
                '<link rel="icon" href="%sfavicon.ico" sizes="16x16 32x32 48x48"><link rel="icon" type="image/png" sizes="192x192" href="%sassets/icon-192.png"><link rel="apple-touch-icon" href="%sapple-touch-icon.png">'
                '<link rel="canonical" href="%s"><meta property="og:type" content="website"><meta property="og:site_name" content="AbsentMotion">'
                '<meta property="og:title" content="%s"><meta property="og:description" content="%s"><meta property="og:url" content="%s">'
                '<meta property="og:image" content="%sassets/og.png"><meta property="og:image:width" content="1200"><meta property="og:image:height" content="630">'
                '<meta property="og:image:alt" content="AbsentMotion"><meta name="twitter:card" content="summary_large_image">'
                '<meta name="theme-color" content="#ffffff" media="(prefers-color-scheme: light)"><meta name="theme-color" content="#1c1e24" media="(prefers-color-scheme: dark)">'
            ) % (base, base, base, url, escape(title), escape(description), url, SITE_URL)
            if kind == "download":
                meta += self.app_data(description)
        style = '<link rel="stylesheet" href="%sassets/site.css">' % shared + ('<link rel="stylesheet" href="%sassets/rtl.css">' % shared if self.rtl else "")
        return (
            '<!doctype html>\n%s<head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">'
            '<title>%s</title><meta name="description" content="%s"><meta name="color-scheme" content="light dark">'
            '%s%s%s</head>'
            '<body class="%s" data-page="%s">%s%s<div class="wrap">%s<main id="main">%s</main></div>%s</body></html>\n'
        ) % (html, escape(title), escape(description), meta, style, script, "site" if site else "app", kind, '<a class="skip" href="#main">Skip to the content</a>' if site else "", top, side, body, foot)

    def app_data(self, description):
        site = {"@context": "https://schema.org", "@type": "WebSite", "name": "AbsentMotion", "alternateName": ["Absent Motion"], "url": SITE_URL}
        data = {"@context": "https://schema.org", "@graph": [
            {"@type": "SoftwareApplication", "name": "AbsentMotion", "url": SITE_URL, "description": description,
             "applicationCategory": "MultimediaApplication", "applicationSubCategory": "Video editor",
             "operatingSystem": "Android 8 or newer, macOS 11 or newer, Windows 10 and 11, Linux",
             "softwareVersion": self.version, "downloadUrl": REPO + "/releases/latest", "image": SITE_URL + "assets/og.png",
             "license": "https://www.apache.org/licenses/LICENSE-2.0", "isAccessibleForFree": True,
             "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"}}]}
        return "".join('<script type="application/ld+json">%s</script>' % json.dumps(d, ensure_ascii=False).replace("</", "<\\/") for d in (site, data))

    def add_sitemap(self):
        pages = sorted((p for p in self.files if p.endswith(".html")), key=lambda p: (p != "index.html", p))
        self.files["sitemap.xml"] = ('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n%s</urlset>\n'
                                     % "".join("<url><loc>%s</loc></url>\n" % escape(page_url(p)) for p in pages)).encode()
        self.files["robots.txt"] = ("User-agent: *\nAllow: /\n\nSitemap: %ssitemap.xml\n" % SITE_URL).encode()

    def add(self, path, text):
        if self.target == "site" and path.endswith(".html"):
            text = clean_links(text)
        self.files[self.prefix + path] = text.encode()

    def build(self):
        for page in self.pages.values():
            self.render_page(page)
        self.render_effects()
        if self.target == "site":
            self.add_site_assets()
            self.add_sitemap()
        elif not self.locale:
            self.add_app_assets()
        return self.files

    def render_page(self, page):
        path = self.out_path(page.slug)
        depth = path.count("/")
        where = "site/pages/%s.md" % page.slug
        heads = []
        self.begin(page.slug)
        if page.kind == "html" and self.target == "site":
            body = (SITE / "pages" / (page.slug + ".html")).read_text()
        else:
            body = self.markdown(page.body, where, depth, heads)
        self.end(page.slug, "locale %s, page %s" % (self.locale.tag, page.slug) if self.locale else where)
        parts = ["<h1>%s</h1>" % escape(page.title)]
        if page.summary and page.kind != "download":
            parts.append('<p class="lead">%s</p>' % self.inline(page.summary, where, depth))
        if len(heads) >= 3 and page.kind in ("guide", "effects"):
            parts.append('<details class="toc"><summary>%s</summary><ul>%s</ul></details>' % (self.t("On this page"), "".join('<li><a href="#%s">%s</a></li>' % (i, escape(t)) for i, t in heads)))
        if page.kind == "download":
            parts = [self.download_top(page, depth), self.download_all(depth), body]
        elif page.kind == "toc":
            parts.append(body)
            parts.append(self.toc(depth))
        elif page.kind == "effects":
            parts.append(body)
            parts.append(self.effects_index(depth))
        else:
            parts.append(body)
        parts.append(self.pager(page.slug, depth))
        title = "AbsentMotion: free video editor for Android, Mac, Windows and Linux" if page.kind == "download" else page.title + " | AbsentMotion"
        description = page.summary or "AbsentMotion is a free and open source video editor for Android, Mac, Windows and Linux."
        self.add(path, self.shell(path, title, re.sub(r"[`*]|\]\([^)]*\)|\[", "", description), "".join(parts), page.slug, page.kind, page.kind not in ("download",)))

    def toc(self, depth):
        out = ['<div class="toc-groups">']
        for group in GROUPS:
            members = sorted((p for p in self.pages.values() if p.group == group), key=lambda p: p.order)
            if not members:
                continue
            out.append("<section><h2>%s</h2><ul>" % escape(self.raw(group)))
            for page in members:
                out.append('<li><a href="%s%s">%s</a><span>%s</span></li>' % ("../" * depth, self.out_path(page.slug), escape(page.title), self.inline(page.summary, "toc", depth)))
            out.append("</ul></section>")
        out.append('<section><h2>%s</h2><ul><li><a href="%seffects/index.html">%s</a><span>%s</span></li></ul></section></div>' % (
            self.t("Effects"), "../" * depth, self.t("All {count} effects", count=str(len(self.effects))), self.t("Every effect with its settings, ranges and defaults.")))
        return "".join(out)

    def download_links(self):
        v = self.version
        base = "%s/releases/download/v%s/AbsentMotion-%s-" % (REPO, v, v)
        return {"foss": base + "foss.apk", "compatible": base + "compatible.apk", "compatible32": base + "compatible-32bit.apk",
                "foss_x86": base + "foss-x86_64.apk", "compatible_x86": base + "compatible-x86_64.apk", "sums": "%s/releases/download/v%s/SHA256SUMS.txt" % (REPO, v),
                "mac_arm64": base + "macos-arm64.dmg", "mac_x64": base + "macos-x64.dmg", "windows": base + "windows-x64-setup.exe", "ios": base + "ios.ipa",
                **{"linux_%s_%s" % (chip, kind): "%s/releases/download/v%s/AbsentMotion-%s-linux-%s.%s" % (REPO, cv, cv, chip, ext)
                   for chip, cv in (("x86_64", v), ("arm64", LINUX_ARM64_VERSION or v)) for kind, ext in (("deb", "deb"), ("appimage", "AppImage"), ("tar", "tar.gz"))}}

    def download_top(self, page, depth):
        return (
            '<section class="hero"><img class="hero-logo" src="assets/logo.png" width="96" height="96" alt="">'
            '<h1>AbsentMotion</h1><p class="lead">%s</p>'
            '<p class="hero-actions"><a class="btn discord" href="%s"><svg viewBox="0 0 24 24" width="26" height="26" aria-hidden="true"><path fill="currentColor" d="M 20.317 4.3698 a 19.7913 19.7913 0 0 0 -4.8851 -1.5152 .0741 .0741 0 0 0 -.0785 .0371 c -.211 .3753 -.4447 .8648 -.6083 1.2495 -1.8447 -.2762 -3.68 -.2762 -5.4868 0 -.1636 -.3933 -.4058 -.8742 -.6177 -1.2495 a .077 .077 0 0 0 -.0785 -.037 19.7363 19.7363 0 0 0 -4.8852 1.515 .0699 .0699 0 0 0 -.0321 .0277 C .5334 9.0458 -.319 13.5799 .0992 18.0578 a .0824 .0824 0 0 0 .0312 .0561 c 2.0528 1.5076 4.0413 2.4228 5.9929 3.0294 a .0777 .0777 0 0 0 .0842 -.0276 c .4616 -.6304 .8731 -1.2952 1.226 -1.9942 a .076 .076 0 0 0 -.0416 -.1057 c -.6528 -.2476 -1.2743 -.5495 -1.8722 -.8923 a .077 .077 0 0 1 -.0076 -.1277 c .1258 -.0943 .2517 -.1923 .3718 -.2914 a .0743 .0743 0 0 1 .0776 -.0105 c 3.9278 1.7933 8.18 1.7933 12.0614 0 a .0739 .0739 0 0 1 .0785 .0095 c .1202 .099 .246 .1981 .3728 .2924 a .077 .077 0 0 1 -.0066 .1276 12.2986 12.2986 0 0 1 -1.873 .8914 .0766 .0766 0 0 0 -.0407 .1067 c .3604 .698 .7719 1.3628 1.225 1.9932 a .076 .076 0 0 0 .0842 .0286 c 1.961 -.6067 3.9495 -1.5219 6.0023 -3.0294 a .077 .077 0 0 0 .0313 -.0552 c .5004 -5.177 -.8382 -9.6739 -3.5485 -13.6604 a .061 .061 0 0 0 -.0312 -.0286z M 8.02 15.3312 c -1.1825 0 -2.1569 -1.0857 -2.1569 -2.419 0 -1.3332 .9555 -2.4189 2.157 -2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332 -.9555 2.4189 -2.1569 2.4189z m 7.9748 0 c -1.1825 0 -2.1569 -1.0857 -2.1569 -2.419 0 -1.3332 .9554 -2.4189 2.1569 -2.4189 1.2108 0 2.1757 1.0952 2.1568 2.419 0 1.3332 -.946 2.4189 -2.1568 2.4189Z"/></svg>Join Discord</a></p></section>'
            '<section id="rec" class="rec" aria-live="polite" data-version="%s"><p class="rec-wait">Looking at your phone&hellip;</p>'
            '<noscript><p><strong>Choose the file that matches your Android version.</strong> Android 13 or newer: the first one. Android 8 to 12: the Compatible one. '
            'Phones with a 32-bit system, often sold as Android Go edition: the Compatible 32-bit one. To find your version open Settings, About phone, Android version.</p><p><a href="changelog.html">Changelog</a></p></noscript></section>'
        ) % (self.inline(page.summary, "download", depth), SHORT["discord"], self.version)

    def download_all(self, depth):
        links = self.download_links()
        v = self.version
        items = (
            '<li><a id="dl-foss" class="btn" href="%s">Latest</a><div><strong>Android 13 or newer. Recommended.</strong> Every feature. '
            'Background removal uses its own offline model; this file contains no Google libraries. <code>AbsentMotion-%s-foss.apk</code></div></li>'
            '%s<li><a id="dl-ios" class="btn alt" href="%s">iPhone and iPad</a><div><strong>iOS and iPadOS 17 or newer.</strong> The same app, to sideload. <code>AbsentMotion-%s-ios.ipa</code></div></li>'
        ) % (links["foss"], v, self.compatible_item() + self.computer_items(), links["ios"], v)
        items = re.sub(r'<li>(?=<(?:a|span) id="([\w-]+)")', lambda m: '<li><svg class="os" viewBox="0 0 24 24" width="28" height="28" aria-hidden="true">%s</svg>' % DEVICE_ICONS[DOWNLOAD_ICONS[m.group(1)]], items)
        return (
            '<section id="all"><h2>All downloads <span class="ver">version %s</span></h2><ul class="dl">%s</ul>'
            '<p class="small"><a id="dl-sums" href="%s">SHA256SUMS.txt</a> has the checksum of every file. <a href="%s" rel="noopener">All releases and older versions</a> &middot; '
            '<a href="%s" rel="noopener">Source code</a></p></section>'
        ) % (v, items, links["sums"], SHORT["releases"], REPO)

    def computer_items(self):
        if tuple(int(part) for part in self.version.split(".")[:3]) < (5, 0, 0):
            return ""
        l, v = self.download_links(), self.version
        linux = "".join('<li><a id="dl-linux-%s-appimage" class="btn alt" href="%s">Linux %s</a><div><strong>Linux on %s</strong>, glibc 2.35 or newer (Ubuntu 22.04, Debian 12 and later). '
                        'AppImage, also as <a id="dl-linux-%s-deb" href="%s">.deb</a> and <a id="dl-linux-%s-tar" href="%s">.tar.gz</a>. <code>AbsentMotion-%s-linux-%s.AppImage</code></div></li>'
                        % (chip, l["linux_%s_appimage" % chip], chip, label, chip, l["linux_%s_deb" % chip], chip, l["linux_%s_tar" % chip], cv, chip)
                        for chip, label, cv in (("x86_64", "Intel or AMD computers (x86_64)", v), ("arm64", "ARM computers (arm64)", LINUX_ARM64_VERSION or v)))
        return ('<li><a id="dl-mac-arm64" class="btn alt" href="%s">Mac, Apple silicon</a><div><strong>Macs with Apple silicon</strong> (M1 or newer), macOS 11 or newer. <code>AbsentMotion-%s-macos-arm64.dmg</code></div></li>'
                '<li><a id="dl-mac-x64" class="btn alt" href="%s">Mac, Intel</a><div><strong>Macs with an Intel chip</strong>, macOS 11 or newer. <code>AbsentMotion-%s-macos-x64.dmg</code></div></li>'
                '<li><a id="dl-windows" class="btn alt" href="%s">Windows</a><div><strong>64-bit Windows 10 and 11.</strong> Installer for your user. <code>AbsentMotion-%s-windows-x64-setup.exe</code></div></li>'
                % (l["mac_arm64"], v, l["mac_x64"], v, l["windows"], v)) + linux

    def compatible_item(self):
        v = self.version
        released = tuple(int(part) for part in v.split(".")[:3])
        if released < (3, 3, 0):
            return ('<li><span id="dl-compatible" class="btn alt" aria-disabled="true">Compatible</span><div><strong>Android 8 to 12.</strong> '
                    'Coming with the next update. <a href="compatible.html">What it is</a>.</div></li>')
        item = ('<li><a id="dl-compatible" class="btn alt" href="%s">Compatible</a><div><strong>Android 8 to 12.</strong> Some features are left out: '
                '<a href="compatible.html">see the list</a>. <code>AbsentMotion-%s-compatible.apk</code></div></li>') % (self.download_links()["compatible"], v)
        if released < (4, 3, 0):
            return item + ('<li><span id="dl-compatible32" class="btn alt" aria-disabled="true">Compatible 32-bit</span><div><strong>Phones with a 32-bit system.</strong> '
                           'Coming with the next update.</div></li>')
        item += ('<li><a id="dl-compatible32" class="btn alt" href="%s">Compatible 32-bit</a><div><strong>Phones with a 32-bit system</strong>, often sold as Android Go edition, '
                 'Android 8 or newer. The Compatible version built for 32-bit ARM. <code>AbsentMotion-%s-compatible-32bit.apk</code></div></li>') % (self.download_links()["compatible32"], v)
        if released < (5, 0, 0):
            return item + ('<li><span id="dl-x86" class="btn alt" aria-disabled="true">Intel or AMD</span><div><strong>Chromebooks with Intel or AMD chips.</strong> '
                           'Coming with the next update.</div></li>')
        links = self.download_links()
        return item + ('<li><a id="dl-foss-x86" class="btn alt" href="%s">Latest, Intel or AMD</a><div><strong>Chromebooks with Intel or AMD chips</strong>, Android 13 or newer. '
                       'The Latest version built for x86_64. <code>AbsentMotion-%s-foss-x86_64.apk</code></div></li>'
                       '<li><a id="dl-compatible-x86" class="btn alt" href="%s">Compatible, Intel or AMD</a><div><strong>Chromebooks with Intel or AMD chips</strong> on Android 9 to 12. '
                       'The Compatible version built for x86_64. <code>AbsentMotion-%s-compatible-x86_64.apk</code></div></li>') % (links["foss_x86"], v, links["compatible_x86"], v)

    def effects_index(self, depth):
        site = self.target == "site"
        out = []
        if site:
            out.append('<div id="fx-tools" class="fx-tools" hidden><input id="fxq" type="search" placeholder="Search effects" aria-label="Search effects" autocapitalize="off" spellcheck="false">'
                       '<div id="fx-chips" class="chips"></div><p id="fx-count" class="muted" aria-live="polite"></p></div>')
        out.append('<nav class="jump" aria-label="%s">%s</nav>' % (self.t("Categories"), " ".join('<a href="#cat-%s">%s</a>' % (k, escape(self.category(k))) for k, n in CATEGORIES)))
        for key, _ in CATEGORIES:
            name = escape(self.category(key))
            members = [e for e in self.effects if e["category"] == key or key in (e.get("also") or ())]
            out.append('<section class="fx-cat" id="cat-%s" data-cat="%s"><h2>%s <span>%d</span></h2><ul class="%s">' % (key, key, name, len(members), "fx-grid" if site else "fx-list"))
            for e in members:
                text = escape((e["name"] + " " + e["description"]).lower())
                if site:
                    out.append('<li data-text="%s"><a href="%s.html"><img src="%s" width="96" height="96" alt="" loading="lazy"><span>%s</span></a></li>' % (
                        text, e["page"], "thumb/" + e["id"] + ".webp", escape(e["name"])))
                else:
                    out.append('<li><a href="%s.html">%s</a></li>' % (e["page"], escape(e["name"])))
            out.append("</ul></section>")
        return "".join(out)

    def render_effects(self):
        for n, e in enumerate(self.effects):
            path = "effects/%s.html" % e["page"]
            where = "shared/assets/effects/%s.json" % e["id"]
            extra_path = SITE / "effects" / (e["id"] + ".md")
            extra = ""
            if extra_path.is_file():
                source = self.locale.effect_md[e["id"]] if self.locale else extra_path.read_text()
                self.begin("effect/" + e["id"])
                extra = self.markdown(source, "site/effects/%s.md" % e["id"], 1)
                self.end("effect/" + e["id"], "locale %s, effect %s" % (self.locale.tag, e["id"]) if self.locale else where)
            category = escape(self.category(e["category"]))
            since = e.get("since")
            added = self.t("Added in version {version}", version=escape(since)) if since else self.t("Added in version 2.1.0 or earlier")
            body = ['<h1>%s</h1><p class="meta"><a href="index.html#cat-%s">%s</a> &middot; %s</p>' % (escape(e["name"]), e["category"], category, added)]
            body.append('<img class="fx-thumb" src="%s" width="192" height="192" alt="%s">' % (self.thumb(e["id"] + ".webp", 1), self.t("Preview of the {name} effect", name=escape(e["name"]))))
            body.append("<p>%s</p>" % escape(e["description"]))
            body.append(extra)
            body.append(self.params_html(e))
            if e.get("presets"):
                body.append("<h2>%s</h2><p>%s</p><ul class=\"presets\">" % (self.t("Presets"), self.t("Pick one from the effect\u2019s detail page in the Effects Library. Each one is a ready-made setting you can keep editing.")))
                for p in e["presets"]:
                    slug = p.get("slug") or slugify(p["name"])
                    thumb = "%s.%s.webp" % (e["id"], slug)
                    image = '<img src="%s" width="96" height="96" alt="" loading="lazy">' % self.thumb(thumb, 1) if (EFFECTS / "thumb" / thumb).is_file() else ""
                    body.append("<li>%s<span>%s</span></li>" % (image, escape(p["name"])))
                body.append("</ul>")
            same = [x for x in self.effects if x["category"] == e["category"]]
            i = same.index(e)
            prev = '<a rel="prev" href="%s.html">%s %s</a>' % (same[i - 1]["page"], self.back(), escape(same[i - 1]["name"])) if i else "<span></span>"
            nxt = '<a rel="next" href="%s.html">%s %s</a>' % (same[i + 1]["page"], escape(same[i + 1]["name"]), self.forward()) if i + 1 < len(same) else "<span></span>"
            body.append('<nav class="pager" aria-label="%s">%s%s</nav>' % (self.t("More {category} effects", category=category), prev, nxt))
            self.add(path, self.shell(path, e["name"] + (" | AbsentMotion" if self.locale else " effect | AbsentMotion"), e["description"], "".join(body), "effects", "effect"))
            if not e["description"]:
                self.fail(where, "no description")

    def params_html(self, e):
        if not e["params"]:
            return "<h2>%s</h2><p>%s</p>" % (self.t("Settings"), self.t("This effect has no settings."))
        rows = []
        names = [self.t(n) for n in ("Setting", "Type", "Range", "Default")]
        for p in e["params"]:
            if p.get("hidden"):
                continue
            kind, rng, default = self.describe(p)
            rows.append('<tr><td data-label="%s"><strong>%s</strong></td><td data-label="%s">%s</td><td data-label="%s">%s</td><td data-label="%s">%s</td></tr>' % (
                names[0], escape(p["label"]), names[1], kind, names[2], rng, names[3], default))
        return '<h2>%s</h2><div class="table-wrap"><table class="params"><thead><tr>%s</tr></thead><tbody>%s</tbody></table></div>' % (
            self.t("Settings"), "".join("<th>%s</th>" % n for n in names), "".join(rows))

    def describe(self, p):
        t = self.t
        kind = p["type"]
        low, high, default = p.get("min"), p.get("max"), p["default"]
        if kind == "choice":
            options = p["options"]
            return t("Choice"), escape(self.raw(", ").join(options)), escape(options[int(default)])
        if kind == "switch":
            return t("On or off"), "&ndash;", t("On") if default in (True, 1) else t("Off")
        if kind == "color":
            value = default.lstrip("#")
            rgb = value[-6:]
            alpha = int(value[:2], 16) / 255 if len(value) == 8 else 1
            shown = "#" + rgb.upper() if alpha > 0.995 else t("{color}, {percent}% opaque", color="#" + rgb.upper(), percent=str(round(alpha * 100)))
            return t("Color"), "&ndash;", '<span><span class="sw" style="background:#%s"></span>%s</span>' % (rgb, shown)
        if kind == "text" and p.get("palette"):
            colors = re.findall(r"[0-9a-fA-F]{6}", str(default))
            return t("Palette"), "&ndash;", t("{count} colors", count=str(len(colors)))
        if kind == "text":
            return t("Text"), "&ndash;", escape(str(default)) or t("(empty)")
        unit = ""
        scale = 1
        if p.get("percent"):
            unit, scale = "%", 100
        elif p.get("pixels"):
            unit = " px"
        elif p.get("unit"):
            unit = " " + p["unit"]
        elif kind == "angle":
            unit = "&deg;"

        def fmt(v):
            return number(v * scale) + unit

        if kind == "point":
            label = t("Point (X, Y)")
            value = "%s, %s" % (fmt(default[0]), fmt(default[1]))
        else:
            label = t({"angle": "Angle", "float": "Number"}[kind])
            value = fmt(default)
        rng = t("{low} to {high}", low=fmt(low), high=fmt(high)) if low is not None and high is not None else "&ndash;"
        if p.get("layerTime"):
            rng = t("{range} (at most the layer\u2019s length)", range=rng)
        return label, rng, value

    def add_site_assets(self):
        for name in ("site.css", "site.js", "logo.png", "icon-192.png", "og.png"):
            self.files["assets/" + name] = (SITE / "assets" / name).read_bytes()
        for name in ("favicon.ico", "apple-touch-icon.png"):
            self.files[name] = (SITE / "assets" / name).read_bytes()
        for url in self.images:
            self.files["assets/" + url] = (SITE / "assets" / url).read_bytes()
        for thumb in sorted((EFFECTS / "thumb").glob("*.webp")):
            self.files["effects/thumb/" + thumb.name] = thumb.read_bytes()
        self.files["data/devices.json"] = (SITE / "data/devices.json").read_bytes()
        for extra in sorted((SITE / "secret-56-update-early").glob("*")):
            self.files["secret-56-update-early/" + extra.name] = extra.read_bytes()
        for extra in sorted((SITE / "altstore").glob("*")):
            self.files["altstore/" + extra.name] = extra.read_bytes()

    def add_app_assets(self):
        self.files["assets/site.css"] = (SITE / "assets/site.css").read_bytes()
        for url in self.images:
            self.files["assets/" + url] = (SITE / "assets" / url).read_bytes()


def load_effects():
    index = json.loads((EFFECTS / "index.json").read_text())
    out = []
    for key in index:
        data = json.loads((EFFECTS / (key + ".json")).read_text())
        if data.get("hidden") or data.get("internal"):
            continue
        out.append({k: data.get(k) for k in ("id", "name", "category", "also", "description", "params", "presets", "since")})
        out[-1]["params"] = data.get("params", [])
        out[-1]["page"] = re.sub(r"[^a-z0-9]", "", data["name"].lower())
    return out


def load_devices():
    path = SITE / "data/devices.json"
    return json.loads(path.read_text()) if path.is_file() else []


def validate_devices(devices):
    problems = []
    for d in devices:
        name = "%s %s" % (d.get("brand"), d.get("name"))
        for key in DEVICE_KEYS:
            if key not in d:
                problems.append("devices.json: %s has no %s" % (name, key))
        if d.get("tier") not in TIERS:
            problems.append("devices.json: %s has a bad tier" % name)
        if d.get("aiClass") not in AI_CLASSES:
            problems.append("devices.json: %s has a bad aiClass" % name)
        newest = d.get("maxAndroid")
        if not isinstance(newest, (int, float)):
            problems.append("devices.json: %s has no numeric maxAndroid" % name)
            continue
        expected = "unsupported" if newest < 8 else "latest" if newest >= 13 and d.get("arm64") is True else "compatible"
        if d.get("tier") != expected:
            problems.append("devices.json: %s is %s but its data says %s" % (name, d.get("tier"), expected))
    return problems


def clean_link(ref):
    if re.match(r"^([a-z]+:|//|#)", ref):
        return ref
    name, mark, frag = ref.partition("#")
    if name == "index.html" or name.endswith("/index.html"):
        name = name[:-len("index.html")] or "./"
    elif name.endswith(".html"):
        name = name[:-len(".html")]
    return name + mark + frag


def page_url(path):
    name = clean_link(path)
    return SITE_URL + ("" if name == "./" else name)


def clean_links(text):
    return re.sub(r'\bhref="([^"]*)"', lambda m: 'href="%s"' % clean_link(m.group(1)), text)


MOVED = {"liftgammagain": "colorwheels", "splittone": "splittone", "exposure": "exposure", "highlightsshadows": "highlightshadow",
         "edgedetect": "edgedetect", "halftone": "halftone", "framerate": "timequant",
         "adjustmentlayer": "backdrop", "lightflare": "lensflare"}


def add_moved(files, effects, site):
    if site and "download.html" not in files and "index.html" in files:
        page = files["index.html"].decode()
        files["download.html"] = ('<!doctype html>\n%s<head><meta charset="utf-8"><meta http-equiv="refresh" content="0; url=./"><link rel="canonical" href="%s">'
                                  '<meta name="robots" content="noindex"><title>Download | AbsentMotion</title></head><body><p><a href="./">Download AbsentMotion</a></p></body></html>\n'
                                  % (re.search(r"<html[^>]*>", page).group(0), SITE_URL)).encode()
    pages = {e["id"]: e["page"] + ".html" for e in effects}
    for old, key in MOVED.items():
        new = pages[key]
        for path in [p for p in files if p == "effects/" + new or p.endswith("/effects/" + new)]:
            stub = path[:-len(new)] + old + ".html"
            if stub in files:
                continue
            page = files[path].decode()
            name = re.search(r"<h1>(.*?)</h1>", page).group(1)
            target = clean_link(new) if site else new
            files[stub] = ('<!doctype html>\n%s<head><meta charset="utf-8"><meta http-equiv="refresh" content="0; url=%s"><link rel="canonical" href="%s">'
                           '<meta name="robots" content="noindex"><title>%s | AbsentMotion</title></head><body><p><a href="%s">%s</a></p></body></html>\n'
                           % (re.search(r"<html[^>]*>", page).group(0), target, page_url(path) if site else new, name, target, name)).encode()


def page_key(files, key):
    if key in files:
        return key
    for candidate in (key + ".html", (key + "/" if key else "") + "index.html"):
        if candidate in files:
            return candidate
    return key


def check_links(files, target):
    problems = []
    ids = {}
    for path, data in files.items():
        if path.endswith(".html"):
            ids[path] = set(re.findall(r'\bid="([^"]+)"', data.decode()))
    for path, data in files.items():
        if not path.endswith(".html"):
            continue
        text = data.decode()
        for attr, ref in re.findall(r'\b(href|src)="([^"]*)"', text):
            if re.match(r"^(https://|mailto:)", ref):
                continue
            name, _, frag = ref.partition("#")
            if not name:
                if frag and frag not in ids[path]:
                    problems.append("%s: no anchor #%s" % (path, frag))
                continue
            resolved = (Path(path).parent / name)
            parts = []
            for part in resolved.parts:
                if part == "..":
                    if parts:
                        parts.pop()
                    else:
                        parts.append("..")
                elif part != ".":
                    parts.append(part)
            key = page_key(files, "/".join(parts))
            if key in files:
                if frag and key.endswith(".html") and frag not in ids[key]:
                    problems.append("%s: %s has no anchor #%s" % (path, key, frag))
                continue
            if target == "app" and key.startswith("../effects/thumb/") and (EFFECTS / "thumb" / key.split("/")[-1]).is_file():
                continue
            problems.append("%s: broken %s %s" % (path, attr, ref))
    return problems


def check_text(files):
    problems = []
    for path, data in files.items():
        if not path.endswith((".html", ".css", ".js", ".json")):
            continue
        text = data.decode()
        lower = text.lower()
        for word in OTHER_EDITORS:
            if path == "altstore/source.json" and word == "alight" or path in ("roadmap.html", "index.html") and word in ("alight", "capcut") or path.endswith("projects.html") and word == "davinci" or path == "changelog.html":
                continue
            if word in lower and not path.startswith("effects/thumb"):
                problems.append("%s: names another editor (%s)" % (path, word))
        if "<!--" in text:
            problems.append(path + ": HTML comment")
        if re.search(r"github\.io", lower):
            problems.append(path + ": a Pages address")
        if re.search(r"/(Users|home)/\w|@[a-z0-9-]+\.(com|net|org)\b", text):
            problems.append(path + ": a path or e-mail address")
        if OWNER in text.replace(REPO, "").lower():
            problems.append(path + ": the repository owner name outside the repository address")
    return problems


def supported_tags():
    return re.findall(r'^\s+\w+\("([A-Za-z-]+)", "[^"]+"\)', LANGUAGES_KT.read_text(), re.M)


def completed(data, names, english):
    pages = {slug: {k: v for k, v in (("title", p.title), ("summary", p.summary), ("body", p.body)) if v} for slug, p in english.pages.items()}
    texts = {e["id"]: (SITE / "effects" / (e["id"] + ".md")) for e in english.effects}
    effects = {}
    for e in english.effects:
        have = names["effects"].get(e["id"], {})
        params = have.get("params", {})
        presets = {slugify(p["name"]): p["name"] for p in e.get("presets") or []}
        effects[e["id"]] = dict({"name": e["name"], "description": e["description"]}, **dict(
            have, params={p["id"]: dict({"label": p["label"], "options": p.get("options")}, **params.get(p["id"], {})) for p in e["params"]}, presets=dict(presets, **have.get("presets", {}))))
    return (dict(pages=dict(pages, **data["pages"]), effects=dict({k: v.read_text() for k, v in texts.items() if v.is_file()}, **data["effects"]), chrome=dict({k: k for k in CHROME}, **data["chrome"])),
            {"categories": dict(CATEGORIES, **names["categories"]), "effects": effects})


def load_locales(problems, english=None):
    out = []
    supported = set(supported_tags()) - {"en"}
    if not HELP_DATA.is_dir():
        return out
    for path in sorted(HELP_DATA.glob("*.json")):
        tag = path.stem
        where = "site/data/help-translations/" + path.name
        if tag not in supported:
            problems.append("%s: %s is not an app language" % (where, tag))
            continue
        names = EFFECT_NAMES / (tag + ".json")
        if not names.is_file():
            problems.append("%s: shared/assets/effects/i18n/%s.json is missing" % (where, tag))
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
            names = json.loads(names.read_text(encoding="utf-8"))
        except ValueError as error:
            problems.append("%s: not valid JSON (%s)" % (where, error))
            continue
        if not isinstance(data, dict) or set(data) != {"pages", "effects", "chrome"} or not all(isinstance(data[k], dict) for k in data):
            problems.append("%s: needs exactly the objects pages, effects and chrome" % where)
            continue
        if tag in PARTIAL:
            data, names = completed(data, names, english)
        out.append(Locale(tag, data, names))
    return out


def outline(text):
    heads, blocks, fences, tables, items = [], [], 0, 0, 0
    inside = False
    for line in text.split("\n"):
        if line.startswith("```"):
            fences += 1
            inside = not inside
            continue
        if inside:
            continue
        match = re.match(r"^(#{2,4}) ", line)
        if match:
            heads.append(len(match.group(1)))
        match = re.match(r"^::: (\w+)\s*$", line)
        if match:
            blocks.append(match.group(1))
        elif line.strip() == ":::":
            blocks.append(":::")
        tables += line.startswith("|")
        items += bool(re.match(r"^\s*([-*]|\d+\.)\s+", line))
    return {
        "heading levels": heads, "blocks": blocks, "code fences": fences, "table lines": tables, "list items": items,
        "backticks": text.count("`"), "references": Counter(re.findall(r"\]\(([^)\s]+)\)", text)),
        "placeholders": Counter(re.findall(r"\{\{(?:keys:[^}]+|\w+)\}\}", text)),
    }


def unsafe(text, source=""):
    problems = []
    if len(re.findall(r"<[A-Za-z/!?]", text)) > len(re.findall(r"<[A-Za-z/!?]", source)):
        problems.append("raw HTML")
    if re.search("[‪-‮⁦-⁩]", text):
        problems.append("a bidirectional override character")
    if re.search(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]", text):
        problems.append("a control character")
    return problems


def compare(where, source, text):
    problems = []
    want, have = outline(source), outline(text)
    for key in want:
        if want[key] == have[key]:
            continue
        if isinstance(want[key], Counter):
            gone = sorted((want[key] - have[key]).elements())
            added = sorted((have[key] - want[key]).elements())
            problems.append("%s: %s differ from the English (missing %s; unexpected %s)" % (where, key, gone or "none", added or "none"))
        else:
            problems.append("%s: %s differ from the English (%s, expected %s)" % (where, key, have[key], want[key]))
    return problems + ["%s: %s" % (where, kind) for kind in unsafe(text, source)]


def one_line(where, value, source=""):
    if not isinstance(value, str) or not value.strip() or "\n" in value:
        return ["%s: must be one non-empty line" % where]
    return ["%s: %s" % (where, kind) for kind in unsafe(value, source)]


def validate_locale(locale, english):
    out = []
    where = "site/data/help-translations/%s.json" % locale.tag
    sources = english.pages
    for slug in sorted(set(sources) - set(locale.pages)):
        out.append("%s: no translation of page %s" % (where, slug))
    for slug in sorted(set(locale.pages) - set(sources)):
        out.append("%s: page %s does not exist in the app help" % (where, slug))
    for slug, page in sorted(locale.pages.items()):
        if slug not in sources:
            continue
        place = "%s: page %s" % (where, slug)
        source = sources[slug]
        if not isinstance(page, dict) or set(page) - {"title", "summary", "body"} or not {"title", "body"} <= set(page):
            out.append("%s: needs title, summary and body only" % place)
            continue
        out += one_line(place + " title", page["title"])
        if source.summary:
            out += one_line(place + " summary", page.get("summary"), source.summary)
            if isinstance(page.get("summary"), str):
                out += compare(place + " summary", source.summary, page["summary"])
        elif page.get("summary"):
            out.append("%s: has a summary but the English has none" % place)
        if not isinstance(page["body"], str) or not page["body"].strip():
            out.append("%s: empty body" % place)
        else:
            out += compare(place + " body", source.body, page["body"])
    wanted = {e["id"] for e in english.effects if (SITE / "effects" / (e["id"] + ".md")).is_file()}
    for key in sorted(wanted - set(locale.effect_md)):
        out.append("%s: no translation of effects/%s.md" % (where, key))
    for key in sorted(set(locale.effect_md) - wanted):
        out.append("%s: effects/%s.md does not exist" % (where, key))
    for key in sorted(wanted & set(locale.effect_md)):
        text = locale.effect_md[key]
        if not isinstance(text, str) or not text.strip():
            out.append("%s: effect %s is empty" % (where, key))
        else:
            out += compare("%s: effect %s" % (where, key), (SITE / "effects" / (key + ".md")).read_text(), text)
    for key in sorted(set(CHROME) - set(locale.chrome)):
        out.append("%s: no chrome label for %r" % (where, key))
    for key in sorted(set(locale.chrome) - set(CHROME)):
        out.append("%s: unknown chrome label %r" % (where, key))
    for key in CHROME:
        value = locale.chrome.get(key)
        if value is None:
            continue
        if key == ", ":
            if not isinstance(value, str) or not value or "\n" in value:
                out.append("%s: chrome label ', ' must be a non-empty separator" % where)
            continue
        out += one_line("%s: chrome label %r" % (where, key), value, key)
        if isinstance(value, str) and Counter(re.findall(r"\{\w+\}", value)) != Counter(re.findall(r"\{\w+\}", key)):
            out.append("%s: chrome label %r must keep the placeholders %s" % (where, key, re.findall(r"\{\w+\}", key)))
    return out + validate_names(locale, english, "shared/assets/effects/i18n/%s.json" % locale.tag)


def validate_names(locale, english, where):
    out = []
    for key in sorted({k for k, _ in CATEGORIES} - set(locale.categories)):
        out.append("%s: no category %s" % (where, key))
    for e in english.effects:
        text = locale.fx.get(e["id"])
        if not isinstance(text, dict) or not text.get("name") or not text.get("description"):
            out.append("%s: effect %s has no name or description" % (where, e["id"]))
            continue
        for p in e["params"]:
            translated = (text.get("params") or {}).get(p["id"]) or {}
            if not translated.get("label"):
                out.append("%s: effect %s setting %s has no label" % (where, e["id"], p["id"]))
            if p["type"] == "choice" and len(translated.get("options") or []) != len(p["options"]):
                out.append("%s: effect %s setting %s needs %d options" % (where, e["id"], p["id"], len(p["options"])))
        for preset in e.get("presets") or []:
            if not (text.get("presets") or {}).get(slugify(preset["name"])):
                out.append("%s: effect %s has no name for the preset %s" % (where, e["id"], preset["name"]))
    return out


def normal(path):
    parts = []
    for part in path.parts:
        if part == "..":
            if parts:
                parts.pop()
        elif part != ".":
            parts.append(part)
    return "/".join(parts)


def check_navigation(files, tag, english_paths):
    prefix = tag + "/"
    mine = {p[len(prefix):] for p in files if p.startswith(prefix)}
    problems = ["%s: missing %s" % (tag, p) for p in sorted(english_paths - mine)]
    problems += ["%s: unexpected %s" % (tag, p) for p in sorted(mine - english_paths)]
    seen, queue = set(), ["index.html"]
    while queue:
        current = queue.pop()
        if current in seen or prefix + current not in files:
            continue
        seen.add(current)
        for ref in re.findall(r'\bhref="([^"#]*)', files[prefix + current].decode()):
            if ref and not re.match(r"^(https://|mailto:)", ref):
                queue.append(normal(Path(current).parent / ref))
    return problems + ["%s: %s cannot be reached from the contents page" % (tag, p) for p in sorted(english_paths - seen)]


def check_app_html(files):
    problems = []
    for path, data in files.items():
        if not path.endswith(".html"):
            continue
        text = data.decode()
        if re.search(r"<(script|iframe|object|embed|form|base)\b|\son[a-z]+\s*=|javascript:|http://", text, re.I):
            problems.append(path + ": script, active content or an unsafe address")
        if not re.search(r"<html lang=\"[A-Za-z-]+\"", text):
            problems.append(path + ": no lang attribute")
    return problems


def write(files, out):
    if out.exists():
        shutil.rmtree(out)
    for path, data in files.items():
        target = out / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)


def disk_files(folder):
    return {str(p.relative_to(folder)): p.read_bytes() for p in sorted(folder.rglob("*")) if p.is_file()} if folder.is_dir() else {}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="exit 1, changing nothing, if the in-app help is out of date or a link, a device entry or a rule is broken")
    parser.add_argument("--chrome-keys", action="store_true", help="print the English interface labels each help translation must translate, as JSON")
    args = parser.parse_args()
    if args.chrome_keys:
        print(json.dumps({key: key for key in CHROME}, ensure_ascii=False, indent=2))
        return 0
    site, app = Site("site"), Site("app")
    site_files, app_files = site.build(), app.build()
    problems = site.errors + app.errors + validate_devices(site.devices)
    english_paths = {p for p in app_files if p.endswith(".html")}
    for locale in load_locales(problems, app):
        found = validate_locale(locale, app)
        problems += found
        if found:
            continue
        built = Site("app", locale, app)
        app_files.update(built.build())
        problems += built.errors + check_navigation(app_files, locale.tag, english_paths)
        if built.rtl:
            app_files["assets/rtl.css"] = RTL_CSS.encode()
    add_moved(site_files, site.effects, True)
    add_moved(app_files, app.effects, False)
    problems += check_links(site_files, "site") + check_links(app_files, "app")
    problems += check_text(site_files) + check_text(app_files) + check_app_html(app_files)
    if args.check:
        have = disk_files(HELP)
        for path in sorted(set(have) | set(app_files)):
            if have.get(path) != app_files.get(path):
                problems.append("shared/assets/help/%s is out of date: run python3 tools/site_build.py" % path)
        node = shutil.which("node")
        test = ROOT / "tools/site_test.js"
        if node and test.is_file():
            run = subprocess.run([node, str(test)], capture_output=True, text=True)
            if run.returncode:
                problems.append("tools/site_test.js failed:\n" + (run.stdout + run.stderr).strip())
        elif test.is_file() and os.environ.get("CI"):
            problems.append("node is not installed, so tools/site_test.js did not run")
        helptest = subprocess.run([sys.executable, "-I", str(ROOT / "tools/site_help_test.py")], capture_output=True, text=True)
        if helptest.returncode:
            problems.append("tools/site_help_test.py failed:\n" + (helptest.stdout + helptest.stderr).strip()[-3000:])
        for line in problems[:60]:
            print(line, file=sys.stderr)
        print("site_build: %d problem(s); %d site files, %d help files" % (len(problems), len(site_files), len(app_files)))
        return 1 if problems else 0
    if problems:
        for line in problems[:60]:
            print(line, file=sys.stderr)
        print("site_build: %d problem(s); nothing written" % len(problems), file=sys.stderr)
        return 1
    write(site_files, OUT)
    write(app_files, HELP)
    print("site_build: %d site files in build/site, %d help files in shared/assets/help (%d languages)" % (len(site_files), len(app_files), len({p.split("/")[0] for p in app_files if re.match(r"^[a-z]{2,3}(-[A-Z]{2})?/", p)})))
    return 0


if __name__ == "__main__":
    sys.exit(main())
