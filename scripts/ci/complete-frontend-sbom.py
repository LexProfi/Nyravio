#!/usr/bin/env python3
"""Complete missing license metadata from a verified installed npm package."""

import hashlib
import json
import sys
from pathlib import Path


REPOSITORY = Path(__file__).resolve().parents[2]
PACKAGE = "khroma"
VERSION = "2.1.0"
LICENSE_SHA256 = "66b333b0f66759a0b710459e03f7029abe17f4358114a128d2c972e642961b49"


def main() -> None:
    if len(sys.argv) != 2:
        raise SystemExit("Usage: complete-frontend-sbom.py <CycloneDX JSON>")

    installed = REPOSITORY / "frontend/node_modules/khroma/license"
    distributed = REPOSITORY / "licenses/third-party/khroma-2.1.0-MIT.txt"
    license_bytes = installed.read_bytes()
    if hashlib.sha256(license_bytes).hexdigest() != LICENSE_SHA256:
        raise SystemExit("khroma license differs from reviewed npm package")
    if license_bytes != distributed.read_bytes():
        raise SystemExit("distributed khroma license differs from installed package")

    lock = json.loads((REPOSITORY / "frontend/package-lock.json").read_text())
    if lock["packages"]["node_modules/khroma"]["version"] != VERSION:
        raise SystemExit("khroma version changed; review its license again")

    output = Path(sys.argv[1])
    sbom = json.loads(output.read_text())
    components = [item for item in sbom["components"] if item.get("name") == PACKAGE]
    if len(components) != 1 or components[0].get("version") != VERSION:
        raise SystemExit("frontend SBOM does not contain the reviewed khroma version exactly once")
    licenses = components[0].get("licenses", [])
    if licenses and licenses != [{"license": {"id": "MIT"}}]:
        raise SystemExit("khroma SBOM license metadata changed; review before release")
    components[0]["licenses"] = [{"license": {"id": "MIT"}}]
    output.write_text(json.dumps(sbom, separators=(",", ":")) + "\n")


if __name__ == "__main__":
    main()
