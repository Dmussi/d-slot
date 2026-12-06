#!/usr/bin/env python3
"""Checks the JNI link between the Kotlin app and the Rust library.

Every `external fun` in the app's Kotlin sources must have a matching
`Java_<package>_<Class>_<method>` export in the Rust crates, every Rust
export must have its Kotlin declaration, and every method or class name
that Rust looks up by string must exist in Kotlin. A mismatch is a crash
at launch (UnsatisfiedLinkError / NoSuchMethodError), which no compiler
reports. Run from the repository root: python3 tools/check_jni.py
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
KOTLIN = ROOT / "android/app/src/main/java"
RUST = ROOT / "crates"


def mangle(text):
    """JNI short-name mangling: '_' -> '_1', '/' or '.' -> '_'."""
    out = []
    for ch in text:
        if ch == "_":
            out.append("_1")
        elif ch in "./":
            out.append("_")
        elif ch.isalnum():
            out.append(ch)
        else:
            out.append("_0%04x" % ord(ch))
    return "".join(out)


def kotlin_declarations():
    found = {}
    methods = set()
    classes = set()
    for path in KOTLIN.rglob("*.kt"):
        text = path.read_text(encoding="utf-8")
        package = re.search(r"^package\s+([\w.]+)", text, re.M).group(1)
        for m in re.finditer(r"^\s*(?:(?:private|internal|public|protected|data|sealed|abstract|open|enum)\s+)*(?:class|object|interface)\s+(\w+)", text, re.M):
            classes.add(package.replace(".", "/") + "/" + m.group(1))
        for m in re.finditer(r"\bfun\s+(?:[\w.<>]+\.)?(\w+)\s*\(", text):
            methods.add(m.group(1))
        # Enclosing top-level class or object of each external fun.
        tops = [(m.start(), m.group(1)) for m in re.finditer(
            r"^(?:(?:private|internal|public|data|sealed|abstract|open)\s+)*(?:class|object)\s+(\w+)", text, re.M)]
        for m in re.finditer(r"external\s+fun\s+(\w+)\s*\(", text):
            owner = [name for start, name in tops if start < m.start()]
            if not owner:
                print(f"{path}: external fun {m.group(1)} outside a class", file=sys.stderr)
                continue
            line_start = text.rfind("\n", 0, m.start()) + 1
            before = text[max(0, line_start - 200):m.start()]
            # Inside a companion object without @JvmStatic the class is
            # Owner$Companion; the app declares none like that today.
            symbol = "Java_" + mangle(package) + "_" + mangle(owner[-1]) + "_" + mangle(m.group(1))
            found[symbol] = f"{path.relative_to(ROOT)}: {owner[-1]}.{m.group(1)}"
    return found, methods, classes


def rust_sources():
    for path in RUST.rglob("*.rs"):
        if "/target/" in str(path):
            continue
        yield path, path.read_text(encoding="utf-8")


def main():
    kotlin, methods, classes = kotlin_declarations()
    exports = {}
    method_strings = []
    class_strings = []
    for path, text in rust_sources():
        for m in re.finditer(r"\bfn\s+(Java_\w+)\s*[<(]", text):
            exports[m.group(1)] = str(path.relative_to(ROOT))
        for m in re.finditer(r"\.(?:call_method|call_static_method|get_method_id|get_static_method_id)\s*\(\s*[^,]+,\s*\"(\w+)\"", text):
            method_strings.append((m.group(1), str(path.relative_to(ROOT))))
        for m in re.finditer(r"\"((?:[a-z]\w*/)+[A-Z]\w*(?:\$\w+)?)\"", text):
            if m.group(1).startswith(("fyi/", "com/dmussi/")):
                class_strings.append((m.group(1), str(path.relative_to(ROOT))))
    problems = []
    warnings = []
    for symbol, where in sorted(kotlin.items()):
        if symbol not in exports:
            problems.append(f"missing Rust export {symbol} for {where}")
    for symbol, where in sorted(exports.items()):
        if symbol not in kotlin:
            warnings.append(f"warning: Rust export {symbol} ({where}) has no Kotlin external fun (never called)")
    for name, where in method_strings:
        if name not in methods:
            problems.append(f"{where} calls Kotlin method \"{name}\", not found in Kotlin")
    for name, where in class_strings:
        if name.split("$")[0] not in classes:
            problems.append(f"{where} looks up class \"{name}\", not found in Kotlin")
    for line in warnings + problems:
        print(line)
    print(f"{len(kotlin)} external funs, {len(exports)} Rust exports, "
          f"{len(method_strings)} method lookups, {len(class_strings)} class lookups: "
          f"{'OK' if not problems else str(len(problems)) + ' problem(s)'}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
