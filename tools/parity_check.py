#!/usr/bin/env python3
import hashlib
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
PARITY = ROOT / "tools" / "parity.json"
STATUSES = ("works", "missing", "partial", "untested")
PLATFORMS = ("android", "macos", "windows", "linux", "ios")
DESKTOPS = PLATFORMS[1:4]
FIELDS = ("id", "name", "where", "note") + PLATFORMS
ID = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z0-9_]+)+$")
FLAG = re.compile(r"(?:const )?val (\w+)(?:: Boolean)? = (true|false)")
GATE = re.compile(r"PlatformFeatures\.(\w+)")
THROWS = re.compile(r"UnsupportedOperationException|NotImplementedError|\bTODO\(|[Nn]ot available|[Nn]ot supported")
DESKTOP_PLATFORM = "pc/src/standins/kotlin/app/absentmotion/platform/DesktopPlatform.kt"
IOS_PLATFORM = "ios/src/standins/kotlin/app/absentmotion/platform/IosPlatform.kt"
IOS_MAP = ROOT / "tools" / "parity_ios.json"
IOS_STANDINS = "ios/src/standins/kotlin"
SWIFT = "ios/App/AbsentMotion"
APP_KOTLIN = "shared/kotlin/app/absentmotion"
STRING = re.compile(r"\bR\.(?:string|plurals)\.(\w+)")
SWIFT_STRING = re.compile(r"(?:\b[RP]|\.shared)\.(\w+)")
ANDROID_KOTLIN = "android/src/main/kotlin"
ANDROID_PLATFORM = "android/src/main/kotlin/app/absentmotion/platform/AndroidPlatform.kt"
PLATFORM_FUN = re.compile(r"^(?:internal )?(?:suspend )?fun (\w+)\([^\n]*?\)(?:: [^={\n]+)? *(= *[^\n]*|\{[^\n]*)$", re.M)
EMPTY = re.compile(r"^(?:= (?:null|Unit|false|0|\"\"|emptyList\(\)|emptySet\(\)|emptyMap\(\))|\{ *\})$")
SHARED_KOTLIN = "shared/kotlin"
STANDINS = "pc/src/standins"
STATE = re.compile(r"^\s*(?:internal )?var (\w+)\b[^\n]*mutable\w*StateOf", re.M)
READ = r"\b%s\b(?!\s*=[^=])(?!\s*(?:\+\+|\.toggle\(\)))"
WRITTEN = r"\b%s\s*(?:=[^=]|\+\+|\.toggle\(\))"


def kotlin(folder):
    return sorted((ROOT / folder).rglob("*.kt"))


def rel(path):
    return path.relative_to(ROOT).as_posix()


def load(errors):
    try:
        return json.loads(PARITY.read_text(encoding="utf-8"))
    except (OSError, ValueError) as problem:
        errors.append(f"tools/parity.json cannot be read: {problem}")
        return None


def check_features(document, errors):
    features = document.get("features")
    if not isinstance(features, list) or not features:
        errors.append("parity.json needs a non-empty \"features\" list")
        return {}
    by_id = {}
    for index, entry in enumerate(features):
        label = entry.get("id", f"#{index}") if isinstance(entry, dict) else f"#{index}"
        if not isinstance(entry, dict):
            errors.append(f"feature {label} is not an object")
            continue
        for field in FIELDS:
            if not isinstance(entry.get(field), str) or (field != "note" and not entry[field].strip()):
                errors.append(f"feature {label}: field \"{field}\" must be a text" + ("" if field == "note" else " that is not empty"))
        if isinstance(entry.get("id"), str):
            if not ID.match(entry["id"]):
                errors.append(f"feature {label}: id must look like area.name (lower case, digits, underscores)")
            if entry["id"] in by_id:
                errors.append(f"feature {label}: id is used twice")
            by_id[entry["id"]] = entry
        statuses = [entry.get(p) for p in PLATFORMS]
        for platform, status in zip(PLATFORMS, statuses):
            if status not in STATUSES:
                errors.append(f"feature {label}: {platform} is \"{status}\", it must be one of {', '.join(STATUSES)}")
        if any(s in ("missing", "partial") for s in statuses[:4]) and not str(entry.get("note", "")).strip():
            errors.append(f"feature {label}: a missing or partial status needs a note that says what is missing")
        for key in ("files", "standins"):
            for name in entry.get(key, []):
                if not isinstance(name, str) or not (ROOT / name).is_file():
                    errors.append(f"feature {label}: {key} lists {name}, which is not a file")
        if entry.get("ios") in ("missing", "partial") and not (str(entry.get("note", "")).strip() or str(entry.get("ios_note", "")).strip()):
            errors.append(f"feature {label}: a missing or partial ios status needs a note or an ios_note")
        for key in ("ios_note", "ios_gate"):
            if key in entry and (not isinstance(entry[key], str) or not entry[key].strip()):
                errors.append(f"feature {label}: field \"{key}\" must be a text that is not empty")
        extra = set(entry) - set(FIELDS) - {"gate", "files", "standins", "ios_gate", "ios_note"}
        if extra:
            errors.append(f"feature {label}: unknown field {', '.join(sorted(extra))}")
    return by_id


def platform_flags(name):
    return dict(FLAG.findall((ROOT / name).read_text(encoding="utf-8").split("object PlatformFeatures", 1)[1].split("}", 1)[0]))


def check_gates(by_id, errors):
    flags = platform_flags(DESKTOP_PLATFORM)
    off = {name for name, value in flags.items() if value == "false"}
    listed = {}
    for entry in by_id.values():
        gate = entry.get("gate")
        if gate is None:
            continue
        if gate not in off:
            errors.append(f"feature {entry['id']}: gate \"{gate}\" is not a PlatformFeatures flag that is false on desktop")
        if any(entry.get(p) == "works" for p in DESKTOPS):
            errors.append(f"feature {entry['id']}: it sits behind PlatformFeatures.{gate}, which is false on desktop, so no desktop platform can be \"works\"")
        for name in entry.get("files", []):
            listed.setdefault(gate, set()).add(name)
    for path in kotlin(SHARED_KOTLIN):
        for flag in sorted(set(GATE.findall(path.read_text(encoding="utf-8"))) & off):
            if rel(path) not in listed.get(flag, set()):
                errors.append(f"{rel(path)} uses PlatformFeatures.{flag}, which is false on desktop: add a feature with \"gate\": \"{flag}\" and this file in \"files\" to tools/parity.json")


def check_standins(by_id, errors, notes):
    listed = {name for entry in by_id.values() for name in entry.get("standins", [])}
    for path in kotlin(STANDINS):
        if THROWS.search(path.read_text(encoding="utf-8")) and rel(path) not in listed:
            errors.append(f"{rel(path)} has a desktop stand-in that is not available: list it in \"standins\" of a feature in tools/parity.json")
    for entry in by_id.values():
        for name in entry.get("standins", []):
            if (ROOT / name).is_file() and not THROWS.search((ROOT / name).read_text(encoding="utf-8")):
                notes.append(f"{entry['id']}: {name} no longer has a not-available stand-in, so its status may be out of date")


def check_android_only(document, by_id, errors):
    mapping = document.get("android_only")
    if not isinstance(mapping, dict):
        errors.append("parity.json needs an \"android_only\" object")
        return
    base = ROOT / ANDROID_KOTLIN
    present = {path.relative_to(base).as_posix() for path in kotlin(ANDROID_KOTLIN)}
    for name in sorted(present - set(mapping)):
        errors.append(f"{ANDROID_KOTLIN}/{name} has no entry in \"android_only\" of tools/parity.json (name its desktop counterpart or say why it has none)")
    for name, entry in mapping.items():
        if name not in present:
            errors.append(f"android_only lists {name}, which does not exist under {ANDROID_KOTLIN}")
        if not isinstance(entry, dict) or not str(entry.get("reason", "")).strip():
            errors.append(f"android_only {name}: needs a \"reason\"")
            continue
        counterpart = entry.get("desktop")
        if counterpart is not None and not (ROOT / counterpart).is_file():
            errors.append(f"android_only {name}: desktop counterpart {counterpart} is not a file")
        if "desktop" not in entry:
            errors.append(f"android_only {name}: needs \"desktop\" (a path or null)")
        if "feature" in entry and entry["feature"] not in by_id:
            errors.append(f"android_only {name}: feature {entry['feature']} is not in the features list")


def check_ios_gates(by_id, flags, errors):
    off = {name for name, value in flags.items() if value == "false"}
    listed = set()
    for entry in by_id.values():
        gate = entry.get("ios_gate")
        if gate is None:
            continue
        listed.add(gate)
        if gate not in off:
            errors.append(f"feature {entry['id']}: ios_gate \"{gate}\" is not a PlatformFeatures flag that is false on iOS")
        if entry.get("ios") == "works":
            errors.append(f"feature {entry['id']}: it sits behind PlatformFeatures.{gate}, which is false on iOS, so ios cannot be \"works\"")
    for flag in sorted(off - listed):
        errors.append(f"PlatformFeatures.{flag} is false on iOS: add a feature with \"ios_gate\": \"{flag}\" to tools/parity.json")


def short_hash(parts):
    return hashlib.sha256(re.sub(r"\s+", " ", "\n".join(parts)).strip().encode()).hexdigest()[:12]


def returns_value(part):
    found = re.search(r"\bfun\b[^(]*\(", part)
    if not found:
        return False
    depth, index = 1, found.end()
    while index < len(part) and depth:
        depth += (part[index] == "(") - (part[index] == ")")
        index += 1
    return part[index:].lstrip().startswith(":")


def screen_parts(parts):
    return [p for p in parts if "@Composable" in p and "@Preview" not in p and not returns_value(p)]


def shared_logic():
    sys.path.insert(0, str(ROOT / "ios"))
    import shared_logic
    return shared_logic


def kotlin_screens():
    logic = shared_logic()
    base = ROOT / APP_KOTLIN
    screens, plain = {}, set()
    for path in kotlin(APP_KOTLIN):
        name = path.relative_to(base).as_posix()
        parts = logic.declarations(path.read_text(encoding="utf-8"))[1]
        ui = screen_parts(parts)
        if ui:
            screens[name] = ui
        skipped = name not in logic.WANTED and (name.startswith(tuple(logic.SKIP)) or name.startswith("editor/Physics"))
        if not skipped:
            plain.update(STRING.findall("\n".join(p for p in parts if "@Composable" not in p)))
    borrowed = re.search(r"val pcStandins = listOf\((.*?)\n\)", (ROOT / "ios/build.gradle.kts").read_text(encoding="utf-8"), re.S).group(1)
    for path in kotlin(IOS_STANDINS) + [ROOT / STANDINS / "kotlin/app/absentmotion" / name for name in re.findall(r'"([^"]+)"', borrowed)]:
        plain.update(STRING.findall(path.read_text(encoding="utf-8")))
    return screens, plain


def swift_files():
    base = ROOT / SWIFT
    return {p.relative_to(base).as_posix(): p for p in sorted(base.rglob("*.swift")) if "Generated" not in p.parts}


def swift_strings(files):
    return set().union(*(set(SWIFT_STRING.findall(p.read_text(encoding="utf-8"))) for p in files.values()))


def check_ios_screens(mapping, hashes, swift, errors):
    for name in sorted(set(hashes) - set(mapping)):
        errors.append(f"{name} has composables and no entry in tools/parity_ios.json (list its Swift files or say why it has none)")
    for name, entry in mapping.items():
        if name not in hashes:
            errors.append(f"parity_ios.json lists {name}, which no longer exists or has no composables")
            continue
        files = entry.get("swift")
        if not isinstance(files, list) or (not files and not str(entry.get("reason", "")).strip()):
            errors.append(f"parity_ios.json {name}: \"swift\" must be a list, and a reason is needed when it is empty")
            continue
        for file in files:
            if file not in swift:
                errors.append(f"parity_ios.json {name}: {file} is not a Swift file under {SWIFT}")
        if entry.get("hash") != hashes[name]:
            errors.append(f"{name} changed since the Swift version was last compared: update {', '.join(files) or 'the Swift side if needed'}, then run python3 tools/parity_check.py --accept-ios {name}")


def accepted_strings(table):
    out = {}
    for key, value in table.items():
        if isinstance(value, list):
            out.update({name: key for name in value})
        else:
            out[key] = value
    return out


def check_ios_strings(accepted, used, known, errors):
    open_names = used - known
    for name in sorted(open_names - set(accepted)):
        errors.append(f"string {name} is used on Android but nowhere in the Swift app: build it in Swift, or list it in \"strings\" of tools/parity_ios.json with a reason")
    for name in sorted(set(accepted) - open_names):
        errors.append(f"parity_ios.json lists string {name}, which is now used in Swift or no longer used in a composable: remove it")


def empty_functions(source):
    out = {}
    for name, body in PLATFORM_FUN.findall(source):
        out[name] = out.get(name, True) and bool(EMPTY.match(body.strip()))
    return out


def check_ios_empty(accepted, ios_source, android_source, errors):
    android = empty_functions(android_source)
    found = {name for name, empty in empty_functions(ios_source).items() if empty and android.get(name) is False}
    for name in sorted(found - set(accepted)):
        errors.append(f"{name} does nothing in {IOS_PLATFORM} but works on Android: build it, or list it in \"empty\" of tools/parity_ios.json with a reason")
    for name in sorted(set(accepted) - found):
        errors.append(f"parity_ios.json lists empty function {name}, which is built now or gone: remove it")


def check_ios_unread(accepted, declared, android, logic, swift, errors):
    found = {
        name for name in declared
        if any(re.search(READ % name, text) for text in android) and not re.search(READ % name, swift)
        and (re.search(WRITTEN % name, swift) or re.search(WRITTEN % name, logic))
    }
    for name in sorted(found - set(accepted)):
        errors.append(f"{name} is set on iOS but nothing there reads it, so the control behind it does nothing: read it in Swift, or list it in \"unread\" of tools/parity_ios.json with a reason")
    for name in sorted(set(accepted) - found):
        errors.append(f"parity_ios.json lists {name} as unread, which is read now or gone: remove it")


def ios_unread_inputs():
    declarations = shared_logic().declarations
    screens, logic, declared = [], [], set()
    for path in kotlin(APP_KOTLIN):
        for part in declarations(path.read_text(encoding="utf-8"))[1]:
            if "@Composable" in part:
                screens.append(part)
                continue
            logic.append(part)
            declared |= set(STATE.findall(part))
    android = screens + [path.read_text(encoding="utf-8") for path in kotlin(ANDROID_KOTLIN)]
    swift = [path.read_text(encoding="utf-8") for path in swift_files().values()] + [path.read_text(encoding="utf-8") for path in kotlin(IOS_STANDINS)]
    return declared, ["\n".join(android)], "\n".join(logic), "\n".join(swift)


def check_ios(document, errors):
    mapping = document.get("screens") if document else None
    table = document.get("strings") if document else None
    if not isinstance(mapping, dict) or not isinstance(table, dict):
        errors.append("tools/parity_ios.json needs \"screens\" and \"strings\" objects")
        return None
    screens, plain = kotlin_screens()
    swift = swift_files()
    check_ios_screens(mapping, {n: short_hash(p) for n, p in screens.items()}, swift, errors)
    used = set(STRING.findall("\n".join("\n".join(p) for p in screens.values())))
    used |= {name for path in kotlin(ANDROID_KOTLIN) for name in STRING.findall(path.read_text(encoding="utf-8"))}
    check_ios_empty(document.get("empty", {}), (ROOT / IOS_PLATFORM).read_text(encoding="utf-8"), (ROOT / ANDROID_PLATFORM).read_text(encoding="utf-8"), errors)
    check_ios_unread(document.get("unread", {}), *ios_unread_inputs(), errors)
    check_ios_strings(accepted_strings(table), used, plain | swift_strings(swift), errors)
    return mapping, table


def load_ios(errors):
    try:
        return json.loads(IOS_MAP.read_text(encoding="utf-8"))
    except (OSError, ValueError) as problem:
        errors.append(f"tools/parity_ios.json cannot be read: {problem}")
        return None


def save_ios(document):
    text = json.dumps(document, indent=2, ensure_ascii=False)
    text = re.sub(r"\[\s+((?:\"[^\"\n]*\",?\s*)+)\]", lambda m: "[" + " ".join(m.group(1).split()) + "]", text)
    IOS_MAP.write_text(text + "\n", encoding="utf-8")


def accept_ios(names):
    document = load_ios([])
    hashes = {n: short_hash(p) for n, p in kotlin_screens()[0].items()}
    mapping = document["screens"]
    chosen = sorted(mapping) if names == ["all"] else names
    for name in chosen:
        if name not in mapping or name not in hashes:
            print(f"parity_check: {name} is not listed in tools/parity_ios.json, or has no composables", file=sys.stderr)
            sys.exit(1)
        mapping[name]["hash"] = hashes[name]
    save_ios(document)
    print(f"parity_check: accepted {len(chosen)} screen(s)")


def self_test():
    swift = {"A/Foo.swift": None}
    shown = {"ui/A.kt": "h1", "ui/B.kt": "h2"}
    errors = []
    check_ios_screens({"ui/A.kt": {"swift": ["A/Foo.swift"], "hash": "old"}}, shown, swift, errors)
    assert any("ui/A.kt changed since" in e and "--accept-ios ui/A.kt" in e for e in errors), errors
    assert any("ui/B.kt has composables and no entry" in e for e in errors), errors
    errors = []
    check_ios_screens({"ui/A.kt": {"swift": ["A/Gone.swift"], "hash": "h1"}, "ui/B.kt": {"swift": [], "hash": "h2"}, "ui/C.kt": {"swift": [], "reason": "x", "hash": "h"}}, shown, swift, errors)
    assert len(errors) == 3, errors
    errors = []
    check_ios_screens({"ui/A.kt": {"swift": [], "reason": "computer only", "hash": "h1"}, "ui/B.kt": {"swift": ["A/Foo.swift"], "hash": "h2"}}, shown, swift, errors)
    assert not errors, errors
    errors = []
    check_ios_strings(accepted_strings({"computer only": ["a"], "b": "short"}), {"a", "c", "d"}, {"d"}, errors)
    assert any("string c " in e for e in errors) and any("string b," in e for e in errors) and len(errors) == 2, errors
    errors = []
    check_ios_unread({"old": "x"}, {"shown", "dead", "old"}, ["if (shown) a()\nif (dead) b()\nif (old) c()"], "", "state.shown = true\nif state.shown {}\nstate.dead = true", errors)
    assert len(errors) == 2 and errors[0].startswith("dead is set") and "lists old" in errors[1], errors
    errors = []
    check_ios_empty({"gone": "x"}, "fun a(): Int? = null\nfun b() = Unit\nfun c() {}\nfun d() = work()", "fun a(): Int? = find()\nfun b() = Unit\nfun c() {\n    run()\n}\nfun d() = work()", errors)
    assert len(errors) == 3 and any(e.startswith("a does nothing") for e in errors) and any(e.startswith("c does nothing") for e in errors), errors
    assert short_hash(["a  b\n c"]) == short_hash(["a b c"])
    assert returns_value("@Composable\nfun x(a: Int): Int = 1") and not returns_value("@Composable\nfun x(a: Int) {\n}")
    errors = []
    check_ios_gates({"x": {"id": "x", "ios_gate": "a", "ios": "works"}}, {"a": "false", "b": "false", "c": "true"}, errors)
    assert len(errors) == 2, errors
    print("parity_check: self-test ok")


def summary(by_id, shown=None):
    lines = ["parity: %d features" % len(by_id)]
    for platform in PLATFORMS:
        counts = {s: sum(1 for e in by_id.values() if e.get(platform) == s) for s in STATUSES}
        lines.append("  %-8s" % platform + "  ".join("%s %d" % (s, counts[s]) for s in STATUSES))
    gaps = sorted(e["id"] for e in by_id.values() if e.get("macos") in ("missing", "partial"))
    lines.append("  desktop gaps (missing or partial on macOS): %d" % len(gaps))
    if shown:
        lines.append("  iOS screens: %d mapped, %d without a Swift file, %d strings accepted" % shown)
    return lines


def main():
    if sys.argv[1:2] == ["--self-test"]:
        return self_test()
    if sys.argv[1:2] == ["--accept-ios"]:
        return accept_ios(sys.argv[2:])
    errors, notes = [], []
    document = load(errors)
    by_id = {}
    if document is not None:
        by_id = check_features(document, errors)
        check_gates(by_id, errors)
        check_standins(by_id, errors, notes)
        check_android_only(document, by_id, errors)
        check_ios_gates(by_id, platform_flags(IOS_PLATFORM), errors)
    shown = None
    ios = load_ios(errors)
    found = check_ios(ios, errors)
    if found:
        mapping, table = found
        shown = (len(mapping), sum(1 for e in mapping.values() if not e.get("swift")), len(accepted_strings(table)))
    for line in summary(by_id, shown):
        print(line)
    for note in notes:
        print("note: " + note)
    if errors:
        print("\nparity_check: %d problem(s)" % len(errors), file=sys.stderr)
        for error in errors:
            print("  " + error, file=sys.stderr)
        sys.exit(1)
    print("parity_check: ok")


if __name__ == "__main__":
    main()
