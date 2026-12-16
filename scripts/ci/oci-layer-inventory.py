#!/usr/bin/env python3
"""Inventory package metadata from every layer of a Docker save archive."""
import hashlib
import io
import json
import sys
import tarfile
from pathlib import Path


def digest(data):
    return hashlib.sha256(data).hexdigest()


def parse_apk(data):
    result = []
    for record in data.decode().split("\n\n"):
        fields = {}
        for line in record.splitlines():
            if len(line) > 2 and line[1] == ":" and line[0] in "PVLoc":
                fields[line[0]] = line[2:]
        if "P" in fields:
            if not all(fields.get(key) for key in ("P", "V", "L", "o", "c")):
                raise ValueError(f"incomplete APK package record: {fields.get('P')}")
            result.append({"name": fields["P"], "version": fields["V"],
                           "license": fields["L"], "source_origin": fields["o"],
                           "aports_commit": fields["c"]})
    return sorted(result, key=lambda package: package["name"])


def inventory(archive):
    layers = []
    states = []
    java_release = None
    with tarfile.open(archive) as image:
        manifest = json.load(image.extractfile("manifest.json"))
        if len(manifest) != 1:
            raise ValueError("expected one image")
        for index, layer_name in enumerate(manifest[0]["Layers"], 1):
            blob = image.extractfile(layer_name).read()
            entry = {"index": index, "sha256": digest(blob), "entries": 0,
                     "whiteouts": 0, "apk_database_sha256": None}
            with tarfile.open(fileobj=io.BytesIO(blob)) as layer:
                for member in layer:
                    entry["entries"] += 1
                    if Path(member.name).name.startswith(".wh."):
                        entry["whiteouts"] += 1
                    name = member.name.lstrip("./")
                    if name == "lib/apk/db/installed":
                        data = layer.extractfile(member).read()
                        entry["apk_database_sha256"] = digest(data)
                        states.append({"layer": index, "packages": parse_apk(data)})
                    if name == "opt/java/openjdk/release":
                        java_release = layer.extractfile(member).read().decode()
            layers.append(entry)
    if not states or java_release is None:
        raise ValueError("missing APK database or OpenJDK release metadata")
    final = {(p["name"], p["version"]) for p in states[-1]["packages"]}
    packages = {}
    for state in states:
        for package in state["packages"]:
            key = (package["name"], package["version"])
            prior = packages.setdefault(key, dict(package, layers=[], final=key in final))
            prior["layers"].append(state["layer"])
    return {"schema_version": 1, "archive_sha256": digest(Path(archive).read_bytes()),
            "layers": layers, "apk_states": states,
            "packages": sorted(packages.values(), key=lambda p: (p["name"], p["version"])),
            "openjdk_release": java_release}


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: oci-layer-inventory.py IMAGE_TAR OUTPUT_JSON")
    result = inventory(sys.argv[1])
    Path(sys.argv[2]).write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
    print(f"OCI inventory: {len(result['layers'])} layers, {len(result['packages'])} APK package versions")


if __name__ == "__main__":
    main()
