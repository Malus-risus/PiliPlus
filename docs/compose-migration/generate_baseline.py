#!/usr/bin/env python3
"""Inventory the original Dart application without compiling either application.

Run from any directory: python docs/compose-migration/generate_baseline.py
Generated records describe source requirements, never successful migration.
"""
from __future__ import annotations

import hashlib
import json
import re
import subprocess
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = Path(__file__).resolve().parent


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8-sig")


def mask(text: str, strings: bool = False) -> str:
    """Mask Dart comments, optionally strings, preserving offsets and newlines."""
    result = list(text)
    index = 0
    while index < len(text):
        if text.startswith("//", index):
            end = text.find("\n", index)
            end = len(text) if end < 0 else end
        elif text.startswith("/*", index):
            depth, end = 1, index + 2
            while end < len(text) and depth:
                if text.startswith("/*", end):
                    depth += 1
                    end += 2
                elif text.startswith("*/", end):
                    depth -= 1
                    end += 2
                else:
                    end += 1
        elif text[index] in "\"'":
            quote = text[index]
            marker = quote * (3 if text.startswith(quote * 3, index) else 1)
            end = index + len(marker)
            raw = index > 0 and text[index - 1] == "r"
            while end < len(text):
                if not raw and text[end] == "\\":
                    end += 2
                elif text.startswith(marker, end):
                    end += len(marker)
                    break
                else:
                    end += 1
            if not strings:
                index = end
                continue
        else:
            index += 1
            continue
        for position in range(index, min(end, len(text))):
            if result[position] not in "\r\n":
                result[position] = " "
        index = end
    return "".join(result)


def line(text: str, offset: int) -> int:
    return text.count("\n", 0, offset) + 1


def relative(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def source(path: Path, number: int = 1) -> str:
    return f"{relative(path)}:{number}"


def unverified() -> dict:
    return {"implementation_status": "unverified", "verification_status": "unverified",
            "evidence": [], "native_source": None}


def target(route: str) -> str:
    if route in {"/webview", "/dlna", "/logs", "/danmakuBlock", "/liveDmBlockPage", "/sponsorBlock"}:
        return "android/feature/tools"
    if route == "/loginPage":
        return "android/feature/account"
    if route == "/download":
        return "android/feature/download"
    if route in {"/videoV", "/liveRoom", "/audio", "/musicDetail"}:
        return "android/feature/player"
    if route in {"/setting", "/settingsSearch", "/colorSetting", "/fontSetting", "/displayModeSetting", "/playSpeedSet", "/barSetting"}:
        return "android/feature/settings"
    return "android/feature/browse" if route != "/" else "android/app"


def routes() -> list[dict]:
    path = ROOT / "lib/router/app_pages.dart"
    text = read(path)
    clean = mask(text)
    imported = []
    for match in re.finditer(r"import\s+'package:PiliPlus/([^']+)';", clean):
        candidate = ROOT / "lib" / match.group(1)
        if candidate.is_file():
            imported.append((candidate, mask(read(candidate))))
    entries = []
    for match in re.finditer(r"GetPage\s*\(\s*name:\s*'([^']+)'\s*,\s*page:\s*\(\)\s*=>\s*(?:const\s+)?(\w+)\s*\(", clean):
        route, page = match.groups()
        definitions = [source(p, line(t, m.start())) for p, t in imported
                       if (m := re.search(r"\bclass\s+" + re.escape(page) + r"\b", t))]
        entries.append({"route": route, "page_class": page,
                        "source": source(path, line(text, match.start())),
                        "page_sources": definitions, "target_module": target(route),
                        "acceptance": ["The original route opens its native page with preserved arguments.",
                                       "The page's original user operations and error/empty/loading behavior are exercised.",
                                       "Android GitHub Actions build and relevant tests pass."], **unverified()})
    declared = len(re.findall(r"\bGetPage\s*\(", clean))
    assert declared == len(entries), f"Unparsed GetPage declarations: {declared} != {len(entries)}"
    assert len({entry["route"] for entry in entries}) == len(entries), "Duplicate routes"
    assert all(entry["page_sources"] for entry in entries), "Unresolved imported page class"
    return entries


def settings(classes: tuple[str, ...] = ("SettingBoxKey", "VideoBoxKey")) -> list[dict]:
    path = ROOT / "lib/utils/storage_key.dart"
    text = read(path)
    clean = mask(text)
    entries = []
    references: dict[str, list[str]] = {}
    reference_pattern = re.compile(r"\b(" + "|".join(map(re.escape, classes)) + r")\.(\w+)\b")
    for candidate in sorted((ROOT / "lib").rglob("*.dart")):
        content = read(candidate)
        if not any(name in content for name in classes):
            continue
        for found in reference_pattern.finditer(mask(content, strings=True)):
            references.setdefault(".".join(found.groups()), []).append(source(candidate, line(content, found.start())))
    for name in classes:
        start = re.search(r"\bclass\s+" + re.escape(name) + r"\s*\{", clean).end()
        end = clean.index("}", start)
        for match in re.finditer(r"\b(\w+)\s*=\s*(['\"])([^'\"]*)\2", clean[start:end]):
            symbol, _, value = match.groups()
            entries.append({"box": name, "symbol": symbol, "storage_key": value,
                            "source": source(path, line(text, start + match.start())),
                            "references": references.get(f"{name}.{symbol}", []), "target_module": "android/core/data",
                            "acceptance": ["Preserve the setting's type, default, range and persisted key.",
                                           "The native feature consumes the setting and its behavior is exercised.",
                                           "Persist/restart behavior is verified by Android GitHub Actions tests."], **unverified()})
    assert len({(entry["box"], entry["symbol"]) for entry in entries}) == len(entries), "Duplicate setting symbols"
    return entries


def readme_features() -> list[dict]:
    path = ROOT / "README.md"
    entries, section = [], "README"
    for number, text in enumerate(read(path).splitlines(), 1):
        if heading := re.match(r"^(#{1,6})\s+(.+)", text):
            section = heading.group(2)
        if match := re.match(r"^(\s*)[-*]\s+\[([ xX])\]\s+(.+)", text):
            indent, checked, name = match.groups()
            entries.append({"feature": name.strip(), "section": section,
                            "indent": len(indent), "original_checked": checked.lower() == "x",
                            "source": source(path, number),
                            "acceptance": ["Compare the original feature with the native implementation on Android.",
                                           "Record exact native source and behavior evidence; do not infer parity from compilation."],
                            **unverified()})
    return entries


def http_methods() -> list[dict]:
    entries = []
    for path in sorted((ROOT / "lib/http").glob("*.dart")):
        text = read(path)
        clean, code = mask(text), mask(text, strings=True)
        for match in re.finditer(r"\bstatic\s+", code):
            index, angle = match.end(), 0
            while index < len(code):
                character = code[index]
                if character == "<":
                    angle += 1
                elif character == ">":
                    angle = max(0, angle - 1)
                elif angle == 0 and character in "={;":
                    break
                elif angle == 0 and character == "(":
                    prefix = code[match.end():index]
                    name = re.search(r"([A-Za-z_$][\w$]*)\s*$", prefix)
                    if name and not name.group(1).startswith("_"):
                        depth, finish = 1, index + 1
                        while finish < len(code) and depth:
                            depth += (code[finish] == "(") - (code[finish] == ")")
                            finish += 1
                        brace = code.find("{", finish)
                        arrow = code.find("=>", finish)
                        if arrow >= 0 and (brace < 0 or arrow < brace):
                            body_end = code.find(";", arrow)
                        elif brace >= 0:
                            balance, body_end = 1, brace + 1
                            while body_end < len(code) and balance:
                                balance += (code[body_end] == "{") - (code[body_end] == "}")
                                body_end += 1
                        else:
                            body_end = finish
                        body = clean[finish:body_end]
                        entries.append({"method": name.group(1), "source": source(path, line(text, match.start())),
                                        "signature": re.sub(r"\s+", " ", clean[match.start():finish]).strip(),
                                        "endpoint_symbols": sorted(set(re.findall(r"\b(?:Api|SponsorBlockApi)\.(\w+)", body))),
                                        "verbs_observed": sorted(set(re.findall(r"\.(get|post|put|delete|patch)\s*\(", body))),
                                        "target_module": "android/feature/tools" if path.name.startswith("sponsor_block") else "android/core/network",
                                        "acceptance": ["Preserve request arguments, identity/signing, response interpretation and failure handling.",
                                                       "Exercise the corresponding native user operation; API declaration alone is insufficient."], **unverified()})
                    break
                index += 1
    return entries


def http_support_methods() -> list[dict]:
    """Inventory public typed named methods; omit factories/getters/operators."""
    entries = []
    excluded = {"static", "class", "abstract", "enum", "import", "export", "typedef", "factory", "final", "const", "var", "return", "if", "else", "for", "while", "switch", "assert", "throw"}
    for path in sorted((ROOT / "lib/http").glob("*.dart")):
        text = read(path)
        clean, code = mask(text), mask(text, strings=True)
        for match in re.finditer(r"(?m)^(?:  )?([A-Za-z_]\w*)\b", code):
            if match.group(1) in excluded:
                continue
            index, angle = match.start(), 0
            while index < min(len(code), match.start() + 1500):
                character = code[index]
                if character == "<": angle += 1
                elif character == ">": angle = max(0, angle - 1)
                elif angle == 0 and character in "={;": break
                elif angle == 0 and character == "(":
                    prefix = code[match.start():index].strip()
                    name_match = re.search(r"([A-Za-z_]\w*)(?:<[^<>]*>)?\s*$", prefix)
                    if not name_match or name_match.group(1).startswith("_") or name_match.start() == 0:
                        break
                    depth, finish = 1, index + 1
                    while finish < len(code) and depth:
                        depth += (code[finish] == "(") - (code[finish] == ")")
                        finish += 1
                    marker = re.match(r"\s*(?:async\*?\s*)?(=>|\{)", code[finish:])
                    if not marker:
                        break
                    body_start = finish + marker.end()
                    if marker.group(1) == "=>":
                        body_end = code.find(";", body_start)
                    else:
                        depth, body_end = 1, body_start
                        while body_end < len(code) and depth:
                            depth += (code[body_end] == "{") - (code[body_end] == "}")
                            body_end += 1
                    body = clean[finish:body_end]
                    entries.append({"method": name_match.group(1), "source": source(path, line(text, match.start())),
                                    "signature": re.sub(r"\s+", " ", clean[match.start():finish]).strip(),
                                    "scope": "instance_or_top_level", "endpoint_symbols": sorted(set(re.findall(r"\b(?:Api|SponsorBlockApi)\.(\w+)", body))),
                                    "verbs_observed": sorted(set(re.findall(r"\.(get|post|put|delete|patch)\s*\(", body))),
                                    "target_module": "android/core/network", "acceptance": ["Equivalent native HTTP/result support behavior has precise tests and CI evidence."], **unverified()})
                    break
                index += 1
    return entries


def md(value: str) -> str:
    return value.replace("|", "\\|").replace("\n", " ")


def write_markdown(data: dict) -> None:
    summary = data["counts"]
    lines = ["# Android Compose migration source baseline", "",
             "This is a source inventory and acceptance matrix, not a completion report. All native implementation and verification statuses start as `unverified`. Source checkboxes describe the old app only.", "",
             f"Source commit: `{data['source_commit']}`. Target scope: native Android only; compilation and tests run only in GitHub Actions.", "",
             f"Inventoried: **{summary['routes']} registered routes**, **{summary['settings']} persisted setting declarations**, **{summary['readme_features']} README checklist entries**, **{summary['http_methods']} public static HTTP-layer methods**.", "",
             f"Also inventoried: **{summary['local_cache_keys']} local-cache keys** and **{summary['http_support_methods']} typed instance/top-level HTTP support methods**. These are separate from application settings and static domain APIs.", "",
             "`baseline.json` retains source line numbers, page definitions, setting references, method signatures, acceptance criteria and empty evidence fields. `generate_baseline.py` regenerates these files without compiling the app. Do not overwrite recorded future validation with a fresh unverified inventory; keep validation evidence in a separate report.", "",
             "## Registered routes", "", "| Route | Original page/source | Native module target | Verification |", "|---|---|---|---|"]
    lines += [f"| `{e['route']}` | `{e['page_class']}` — `{', '.join(e['page_sources'])}` | `{e['target_module']}` | unverified |" for e in data["routes"]]
    lines += ["", "## Persisted settings", "", "A persisted key appearing in native source does not prove that its feature consumes it. Each key requires type/default/range, restart persistence and observable feature behavior checks.", "", "| Symbol | Stored key | Source | Verification |", "|---|---|---|---|"]
    lines += [f"| `{e['box']}.{e['symbol']}` | `{e['storage_key']}` | `{e['source']}` | unverified |" for e in data["settings"]]
    lines += ["", "## Original README checklist", "", "| Section | Feature | Original checkbox | Native verification |", "|---|---|---|---|"]
    lines += [f"| {md(e['section'])} | {md(e['feature'])} | {'checked' if e['original_checked'] else 'unchecked'} | unverified |" for e in data["readme_features"]]
    lines += ["", "## Public HTTP-layer methods", "", "Verb and endpoint columns are statically observed references, not runtime traces. Empty entries can denote wrappers or non-network helpers and require review.", "", "| Source method | Endpoints referenced | Verbs observed | Native verification |", "|---|---|---|---|"]
    lines += [f"| `{e['source']}` `{e['method']}` | {', '.join(e['endpoint_symbols'])} | {', '.join(e['verbs_observed'])} | unverified |" for e in data["http_methods"]]
    lines += ["", "## HTTP infrastructure methods", "",
              "This additional list covers public typed named instance/top-level methods. Factories, getters, operators and private methods are outside this inventory category.", "",
              "| Source method | Signature | Native verification |", "|---|---|---|"]
    lines += [f"| `{e['source']}` `{e['method']}` | `{md(e['signature'])}` | unverified |" for e in data["http_support_methods"]]
    lines += ["", "## Completion gate", "",
              "1. Every source route has a native page with preserved arguments and user operations, and unsupported gaps are resolved.",
              "2. Every in-scope README capability has concrete Android behavior evidence, including playback, account, downloads and platform integration.",
              "3. Settings preserve data semantics and drive native feature behavior; compile-only mappings are insufficient.",
              "4. Original HTTP operations used by in-scope flows are implemented with equivalent arguments, signing, identity and failure handling.",
              "5. GitHub Actions provides a successful Android build, relevant unit/instrumentation tests, APK artifact and reproducible source revision.",
              "6. Existing account/settings/offline-data upgrade behavior and release app identity are exercised before declaring parity.", ""]
    (OUT / "BASELINE.md").write_text("\n".join(lines), encoding="utf-8")


def main() -> None:
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    categories = {"routes": routes(), "settings": settings(), "local_cache_keys": settings(("LocalCacheKey",)),
                  "readme_features": readme_features(), "http_methods": http_methods(), "http_support_methods": http_support_methods()}
    files = [ROOT / "lib/router/app_pages.dart", ROOT / "lib/utils/storage_key.dart", ROOT / "README.md",
             *(ROOT / "lib/http").glob("*.dart")]
    data = {"schema_version": 2, "source_commit": commit,
            "target_scope": "native Android Compose; build and tests only in GitHub Actions",
            "source_sha256": {relative(p): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(files)},
            "counts": {name: len(entries) for name, entries in categories.items()}, **categories}
    (OUT / "baseline.json").write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    write_markdown(data)
    print(json.dumps({"source_commit": commit, **data["counts"]}, ensure_ascii=False))


if __name__ == "__main__":
    main()
