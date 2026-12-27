#!/usr/bin/env python3
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SHARED = ROOT / "shared/kotlin"
STANDINS = ROOT / "ios/src/standins/kotlin"
SCREEN = re.compile(r"androidx\.compose\.(ui|foundation|animation|material3|material)\b|androidx\.compose\.runtime\.saveable\b|androidx\.(lifecycle|activity)\b")
START = re.compile(r"[@a-z]")
NAME = re.compile(r"\b(?:fun(?:\s+interface)?|val|var|class|object|interface|typealias)\s+(?:<[^>]*>\s*)?(?:[A-Za-z_][\w.]*(?:<[^()]*?>)?\??\.)?`?([A-Za-z_]\w*)`?")
SKIP = {"ui/editor/desk", "ui/theme/WholeWords.kt", "platform/StrokeGeometry.kt", "desk/DeskTyping.kt"}
WANTED = {"ui/editor/desk/DeskTimelineControls.kt", "ui/editor/desk/DeskTimelineRuler.kt"}
PAINT = re.compile(r"Brush\.sweepGradient")
LOGIC = {name for file in (ROOT / "ios/logic").glob("*.txt") for name in file.read_text().split()}
ONLY_IN_COMPOSABLES = {"selected", "stateDescription", "contentDescription", "onClick", "Row", "Column", "Box", "Text", "Icon"}
AWAITED = {name for file in (ROOT / "ios/App/AbsentMotion").rglob("*.swift") for name in re.findall(r"\bawait\s+(?:[A-Za-z_]\w*[!?]?(?:\([^()]*\))?\.)*([a-zA-Z_]\w*)\(", file.read_text())}
WAITING = re.compile(r"^( *)((?:[a-z]+ )*)suspend fun ((?:<[^>\n]*> )?(?:[A-Z][\w<>?*,. ]*\.)?)(\w+)\(", re.M)
MODIFIERS = re.compile(r"androidx\.compose\.(foundation\.layout|ui\.draw|foundation|ui\.input\.key)\.[a-z]\w*$")


def known():
    names = set()
    for path in (STANDINS / "androidx").rglob("*.kt"):
        text = path.read_text()
        package = re.search(r"^package ([\w.]+)", text, re.M).group(1)
        for part in declarations(text)[1]:
            if name := NAME.search(part):
                names.add(f"{package}.{name.group(1)}")
    return names


def standin_names():
    listed = re.findall(r'"((?:\w+/)+\w+\.kt)"', (ROOT / "ios/build.gradle.kts").read_text())
    out = {}
    for path in list((STANDINS / "app").rglob("*.kt")) + [ROOT / "pc/src/standins/kotlin/app/absentmotion" / p for p in listed]:
        if not path.exists():
            continue
        text = path.read_text()
        out.setdefault(re.search(r"^package ([\w.]+)", text, re.M).group(1), set()).update(NAME.findall(text))
    return out


def declarations(text):
    lines = text.split("\n")
    head, parts, part, raw = [], [], [], False
    begun = open_annotation = False
    for line in lines:
        starts = not raw and START.match(line)
        if not begun and (line.startswith(("package ", "import ", "@file:")) or not line.strip()):
            head.append(line)
            continue
        if starts and not open_annotation:
            if part:
                parts.append("\n".join(part))
            part = []
        begun = True
        part.append(line)
        if line.count('"""') % 2:
            raw = not raw
        if starts or open_annotation:
            open_annotation = bool(re.fullmatch(r"(@[\w.:]+(\([^()]*\))?\s*)+", line.strip()))
    if part:
        parts.append("\n".join(part))
    return "\n".join(head), parts


def imports(head):
    out = {}
    for path, name in re.findall(r"^import ([\w.]+?)(?: as (\w+))?$", head, re.M):
        out[name or path.rsplit(".", 1)[1]] = path
    return out


def screen_names(head, standins):
    return {name for name, full in imports(head).items() if SCREEN.match(full) and full not in standins and not MODIFIERS.match(full) and name not in ONLY_IN_COMPOSABLES}


class Dead:
    def __init__(self, path, package, name, function, extension, private):
        self.path, self.package, self.name, self.private = path, package, name, private
        word = re.escape(name)
        if function:
            before = r"\." if extension else r"(?<![\w.])"
            self.use = re.compile(before + word + r"\s*(<[^>()]*>)?\s*[({]|::" + word + r"\b")
        else:
            before = r"\." if extension else r"(?<![\w.])"
            self.use = re.compile(before + word + r"\b(?!\s*(:|=[^=]))")
        self.local = re.compile(r"\b(val|var|fun|class|object)\s+" + word + r"\b")

    @staticmethod
    def of(path, package, part):
        m = NAME.search(part)
        if not m:
            return None
        found = m.group(0)
        if "Modifier." in found:
            return None
        return Dead(path, package, m.group(1), found.startswith("fun"), "." in found, bool(re.search(r"\bprivate\b", part[:m.start()])))

    def used_in(self, part):
        return bool(self.use.search(part)) and not self.local.search(part)


def waiting(text):
    for m in WAITING.finditer(text):
        if m.group(4) not in AWAITED or re.search(r"\b(private|override|inline)\b", m.group(2)):
            continue
        end, depth = m.end(), 1
        cuts = [end]
        while depth:
            depth += {"(": 1, "<": 1, "{": 1, ")": -1, "}": -1}.get(text[end], 0) - (text[end] == ">" and text[end - 1] != "-")
            if text[end] == "," and depth == 1:
                cuts.append(end + 1)
            end += 1
        names = [n.group(1) for a, b in zip(cuts, cuts[1:] + [end - 1]) if (n := re.match(r"\s*(\w+)\s*:", text[a:b]))]
        if body := re.match(r"(\s*:[^={\n]+?)?\s*([={])\s*", text[end:]):
            yield m, end, names, (body.group(1) or "") or (": Unit" if body.group(2) == "{" else ""), text[end + body.end():]


def settled(text):
    out, at = [], 0
    for m, end, names, kind, _ in waiting(text):
        space, words, owner, name = m.groups()
        out.append(text[at:m.start()])
        out.append(f"{space}@Throws(Exception::class)\n{space}{words}suspend fun {owner}{name}({text[m.end():end]}{kind} = fromSwift {{ {name}Settled({', '.join(names)}) }}\n\n{space}private suspend fun {owner}{name}Settled(")
        at = m.end()
    if not out:
        return text
    return re.sub(r"^(package [\w.]+)$", r"\1\n\nimport app.absentmotion.ios.fromSwift", "".join(out) + text[at:], count=1, flags=re.M)


def unsettled():
    for path in sorted((STANDINS / "app").rglob("*.kt")):
        text = path.read_text()
        for m, _, _, _, body in waiting(text):
            if not body.startswith(("fromSwift", "throw ")):
                yield f"{path.name}:{text[:m.start()].count(chr(10)) + 1} {m.group(4)} is awaited from Swift and has to be = fromSwift {{ }}"


def main():
    if loose := list(unsettled()):
        sys.exit("\n".join(loose))
    into = Path(sys.argv[1])
    standins = known()
    files, gone = {}, set()
    for path in sorted(SHARED.rglob("*.kt")):
        relative = path.relative_to(SHARED / "app/absentmotion").as_posix()
        if relative not in WANTED and any(relative.startswith(s) for s in SKIP):
            continue
        head, parts = declarations(path.read_text())
        bad = screen_names(head, standins)
        files[path] = (head, parts, bad)
    kept, dropped = {}, {}
    for path, (head, parts, bad) in files.items():
        words = re.compile(r"(?<![\w.])(" + "|".join(map(re.escape, bad)) + r")\b") if bad else None
        keep, drop = [], []
        for part in parts:
            full = [m for m in re.findall(r"androidx\.[\w.]+", part) if SCREEN.match(m) and not any(m == s or m.startswith(s + ".") for s in standins)]
            screen = ("@Composable" in part and not ((m := NAME.search(part)) and m.group(1) in LOGIC)) or PAINT.search(part) or full or (words and words.search(part))
            (drop if screen else keep).append(part)
        kept[path], dropped[path] = keep, drop
    packages = {path: re.search(r"^package ([\w.]+)", head, re.M).group(1) for path, (head, _, _) in files.items()}
    imported = {path: set(imports(head).values()) for path, (head, _, _) in files.items()}
    changed = True
    while changed:
        changed = False
        alive = {(packages[path], m.group(1)) for path, parts in kept.items() for p in parts if (m := NAME.search(p))}
        dead = [d for path, parts in dropped.items() for p in parts if (d := Dead.of(path, packages[path], p)) and (d.package, d.name) not in alive]
        by_file, by_package = {}, {}
        for d in dead:
            (by_file.setdefault(d.path, []) if d.private else by_package.setdefault(d.package, [])).append(d)
        for path, parts in kept.items():
            if "/ui/" not in path.as_posix():
                continue
            near = by_file.get(path, []) + by_package.get(packages[path], [])
            near += [d for full in imported[path] for d in by_package.get(full.rsplit(".", 1)[0], []) if d.name == full.rsplit(".", 1)[1]]
            for part in list(parts):
                if used := next((d for d in near if d.used_in(part)), None):
                    parts.remove(part)
                    dropped[path].append(part)
                    gone.add((path.name, NAME.search(part).group(1) if NAME.search(part) else "?", used.name))
                    changed = True
    living = standin_names()
    for path, parts in kept.items():
        package = re.search(r"^package ([\w.]+)", files[path][0], re.M).group(1)
        living.setdefault(package, set()).update(m.group(1) for p in parts if (m := NAME.search(p)))
    count = 0
    for path, parts in kept.items():
        if not parts:
            continue
        head = files[path][0]
        lines = []
        words = set(re.findall(r"\w+", "\n".join(parts)))
        for line in head.split("\n"):
            m = re.match(r"import ([\w.]+?)\.(\w+|\*)(?: as (\w+))?$", line)
            if m and (m.group(1).startswith(("androidx.", "app.")) or m.group(2) == "*") and (SCREEN.match(m.group(1)) if m.group(2) == "*" else (m.group(3) or m.group(2)) not in words | {"getValue", "setValue"}):
                continue
            if m and SCREEN.match(m.group(1) + "." + m.group(2)) and f"{m.group(1)}.{m.group(2)}" not in standins:
                continue
            if m and m.group(1) in living and (m.group(1).startswith("app.absentmotion.ui") or m.group(2) == "text") and m.group(2) not in living[m.group(1)]:
                continue
            lines.append(line)
        target = into / path.relative_to(SHARED)
        target.parent.mkdir(parents=True, exist_ok=True)
        text = "\n".join(lines) + "\n" + "\n\n".join(parts) + "\n"
        text = re.sub(r"\binternal ((?:suspend |inline |data |sealed |abstract |open |operator |infix |enum |value |const |lateinit |tailrec )*(?:fun|val|var|class|object|interface|typealias)\b)", r"\1", text)
        text = settled(re.sub(r"\binternal set\b", "set", text))
        target.write_text(text)
        count += text.count("\n")
    if "-v" in sys.argv:
        for row in sorted(gone):
            print("  dropped", *row)
        for path, parts in kept.items():
            if "/ui/" in path.as_posix() and parts:
                print(path.relative_to(SHARED / "app/absentmotion/ui").as_posix(), " ".join(m.group(1) for p in parts if (m := NAME.search(p))))
    print(f"{count} lines of logic")


if __name__ == "__main__":
    main()
