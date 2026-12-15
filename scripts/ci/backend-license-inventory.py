#!/usr/bin/env python3
"""Reconcile packaged backend libraries with SBOM licenses and shipped texts."""

import argparse
import json
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
OUTPUT = ROOT / "licenses/third-party/backend-bundle.txt"
TEXTS = {
    "Apache-2.0": "Apache-2.0.txt",
    "MIT": "MIT.txt",
    "MIT-0": "MIT-0.txt",
    "BSD-2-Clause": "BSD-2-Clause.txt",
    "BSD-3-Clause": "BSD-3-Clause.txt",
    "EPL-2.0": "EPL-2.0.txt",
    "Bouncy Castle Licence": "Bouncy-Castle-1.85.md",
}
SELECTED = {
    "HdrHistogram": "BSD-2-Clause",
    "angus-mail": "BSD-3-Clause",
    "jakarta.mail-api": "BSD-3-Clause",
    "jakarta.persistence-api": "BSD-3-Clause",
}


def build_inventory(jar_path: Path, sbom_path: Path) -> str:
    components = json.loads(sbom_path.read_text())["components"]
    with zipfile.ZipFile(jar_path) as jar:
        library_names = sorted(
            path.split("/")[-1] for path in jar.namelist()
            if path.startswith("BOOT-INF/lib/") and path.endswith(".jar")
        )
    if not library_names:
        raise ValueError("application JAR contains no backend libraries")
    lines = [
        "Backend JAR third-party license inventory",
        "Generated from BOOT-INF/lib and the backend CycloneDX SBOM.",
        f"Libraries: {len(library_names)}.",
    ]
    for library in library_names:
        if library == "spring-boot-jarmode-tools-4.1.3.jar":
            component = "spring-boot-jarmode-tools"
            selected = "Apache-2.0"
        else:
            matches = [
                entry for entry in components
                if library == f"{entry['name']}-{entry.get('version', '')}.jar"
                or library.startswith(f"{entry['name']}-{entry.get('version', '')}-")
            ]
            if len(matches) != 1:
                raise ValueError(f"backend library has no unique SBOM match: {library}")
            entry = matches[0]
            component = entry["name"]
            licenses = {
                item.get("license", {}).get("id") or item.get("license", {}).get("name")
                for item in entry.get("licenses", [])
            }
            selected = SELECTED.get(component, next((name for name in TEXTS if name in licenses), None))
            if selected not in licenses:
                raise ValueError(f"unsupported or missing license for {library}: {licenses}")
        text_path = ROOT / "licenses/third-party" / TEXTS[selected]
        if not text_path.is_file() or not text_path.read_bytes().strip():
            raise ValueError(f"missing license text for {library}: {text_path}")
        lines.append(f"{library} | {selected} | licenses/third-party/{TEXTS[selected]}")
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("jar", type=Path)
    parser.add_argument("sbom", type=Path)
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    inventory = build_inventory(args.jar, args.sbom)
    if args.write:
        OUTPUT.write_text(inventory)
    elif not OUTPUT.is_file() or OUTPUT.read_text() != inventory:
        raise SystemExit("backend license inventory differs from the packaged JAR")
    print(f"PASS: backend license inventory ({inventory.count('.jar |')} libraries)")


if __name__ == "__main__":
    main()
