#!/usr/bin/env python3
"""Reject private or development files in a Docker save archive."""

import io
import json
import sys
import tarfile
import zipfile
from pathlib import PurePosixPath


FORBIDDEN = {"AGENTS.md", "CLAUDE.md", ".internal", ".private", "spec", ".git", ".env"}
ALLOWED_APP_ROOTS = {"app.jar", "frontend", "licenses", "LICENSE", "NOTICE", "THIRD_PARTY_NOTICES.md", "data"}


def validate_app_path(path: str) -> None:
    parts = PurePosixPath(path.lstrip("./")).parts
    if not parts or parts[0] != "app":
        return
    if any(part in FORBIDDEN or part.startswith(".env.") for part in parts):
        raise ValueError(f"private path in image: {path}")
    if len(parts) > 1 and parts[1] not in ALLOWED_APP_ROOTS:
        raise ValueError(f"unexpected app path in image: {path}")


def main() -> None:
    archive_path = sys.argv[1]
    count = 0
    jar_count = 0
    with tarfile.open(archive_path) as image:
        manifest = json.load(image.extractfile("manifest.json"))
        if len(manifest) != 1:
            raise ValueError("expected one candidate image")
        for layer_name in manifest[0]["Layers"]:
            with tarfile.open(fileobj=image.extractfile(layer_name), mode="r|*") as layer:
                for member in layer:
                    validate_app_path(member.name)
                    if member.name.lstrip("./") == "app/app.jar":
                        jar_count += 1
                        jar_bytes = layer.extractfile(member).read()
                        with zipfile.ZipFile(io.BytesIO(jar_bytes)) as jar:
                            for name in jar.namelist():
                                if any(part in FORBIDDEN for part in PurePosixPath(name).parts):
                                    raise ValueError(f"private path in application JAR: {name}")
                    count += 1
    if jar_count != 1:
        raise ValueError(f"expected one application JAR, found {jar_count}")
    print(f"PASS: image layer paths and application JAR ({count} entries)")


if __name__ == "__main__":
    main()
