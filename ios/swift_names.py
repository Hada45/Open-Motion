import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "ios/App/AbsentMotion/Generated"
KEYWORDS = set("as associatedtype break case catch class continue default defer deinit do else enum extension fallthrough false fileprivate for func guard if import in init inout internal is let nil open operator private protocol public repeat rethrows return self static struct subscript super switch throw throws true try typealias var where while Type Protocol".split())


def word(name):
    return f"`{name}`" if name in KEYWORDS else name


def strings():
    names = re.findall(r'<(string|plurals)\s+name="([^"]+)"', (ROOT / "shared/res/values/strings.xml").read_text())
    out = []
    for kind, base in (("string", 0x7F100000), ("plurals", 0x7F110000)):
        found = list(dict.fromkeys(n for k, n in names if k == kind))
        out.append(f"enum {'R' if kind == 'string' else 'P'} {{")
        out += [f"    static let {word(n)}: Int32 = {base + i}" for i, n in enumerate(found)]
        out.append("}\n")
    return "\n".join(out)


def colours():
    text = (ROOT / "shared/kotlin/app/absentmotion/ui/theme/Am.kt").read_text().split("\nobject Am ", 1)[1]
    names = re.findall(r"^    val (\w+)(?:: Color)? get\(\)", text, re.M)
    return "import SwiftUI\n\nenum Am {\n" + "\n".join(f"    static var {n}: Color {{ Color(AmApp.Am.shared.{n}) }}" for n in names if n not in ("homeIsLight", "navyIsLight")) + "\n}\n"


def write(name, text):
    OUT.mkdir(parents=True, exist_ok=True)
    path = OUT / name
    if not path.exists() or path.read_text() != text:
        path.write_text(text)


write("R.swift", strings())
write("Am.swift", colours().replace("import SwiftUI", "import AmApp\nimport SwiftUI", 1))
sys.exit(0)
