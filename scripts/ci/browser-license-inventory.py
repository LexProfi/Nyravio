#!/usr/bin/env python3
"""Verify license texts for packages included in the static browser bundle."""

import argparse
import glob
import hashlib
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
FRONTEND = ROOT / "frontend"
OUTPUT = ROOT / "licenses/third-party/browser-bundle.txt"
LICENSE_NAMES = ("license", "licence", "copying", "notice")


def package_key(source: str) -> str | None:
    parts = source.split("/")
    positions = [index for index, part in enumerate(parts) if part == "node_modules"]
    if not positions:
        return None
    last = positions[-1]
    end = last + (2 if parts[last + 1].startswith("@") else 1)
    return "/".join(parts[positions[0] : end + 1])


def license_texts(directory: Path, package: str) -> list[tuple[str, str]]:
    files = sorted(
        path for path in directory.iterdir()
        if path.is_file() and path.name.lower().startswith(LICENSE_NAMES)
    )
    if not files and package == "fastdom":
        readme = (directory / "README.md").read_text()
        marker = "## License\n"
        if readme.count(marker) != 1:
            raise ValueError("fastdom license section is missing or ambiguous")
        return [("README.md#License", readme.split(marker, 1)[1].strip())]
    if not files:
        raise ValueError(f"missing license text: {directory}")
    return [(path.name, "\n".join(line.rstrip() for line in path.read_text().splitlines()).strip()) for path in files]


def build_inventory() -> str:
    lock = json.loads((FRONTEND / "package-lock.json").read_text())["packages"]
    maps = glob.glob(str(FRONTEND / "build/**/*.map"), recursive=True)
    if not maps:
        raise ValueError("browser source maps are missing")
    packages = set()
    for filename in maps:
        for source in json.loads(Path(filename).read_text()).get("sources", []):
            key = package_key(source)
            if key:
                packages.add(key)
    if not packages:
        raise ValueError("browser source maps contain no npm packages")

    font_files = sorted(
        path.name for path in (FRONTEND / "build").rglob("*")
        if path.is_file() and path.suffix.lower() in (".woff", ".woff2", ".ttf", ".otf")
    )
    if not font_files or any(not name.startswith("KaTeX_") for name in font_files):
        raise ValueError("browser fonts differ from the reviewed KaTeX set")
    if not (ROOT / "licenses/third-party/SIL-OFL-1.1.txt").is_file():
        raise ValueError("KaTeX font license is missing")

    lines = [
        "Browser bundle third-party license inventory",
        "Generated from static build source maps and the npm lockfile.",
        f"Packages: {len(packages)}; KaTeX font files: {len(font_files)}.",
        "KaTeX font license: licenses/third-party/SIL-OFL-1.1.txt.",
    ]
    for key in sorted(packages):
        entry = lock.get(key)
        if not entry:
            raise ValueError(f"browser package absent from lockfile: {key}")
        package = key.split("node_modules/")[-1]
        version = entry["version"]
        expression = entry.get("license")
        if package == "khroma" and version == "2.1.0":
            expression = "MIT"
        if not expression:
            raise ValueError(f"unknown license: {key}@{version}")
        directory = FRONTEND / key
        texts = license_texts(directory, package)
        if package == "khroma":
            digest = hashlib.sha256((directory / "license").read_bytes()).hexdigest()
            if digest != "66b333b0f66759a0b710459e03f7029abe17f4358114a128d2c972e642961b49":
                raise ValueError("khroma license differs from reviewed npm package")
        lines.extend(("", f"=== {key}@{version} [{expression}] ==="))
        for name, content in texts:
            lines.extend((f"--- {name} ---", content))
    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--write", action="store_true")
    args = parser.parse_args()
    inventory = build_inventory()
    if args.write:
        OUTPUT.write_text(inventory)
    elif not OUTPUT.is_file() or OUTPUT.read_text() != inventory:
        raise SystemExit("browser license inventory differs from the built bundle")
    print(f"PASS: browser license inventory ({inventory.count('=== node_modules/')} packages)")


if __name__ == "__main__":
    main()
