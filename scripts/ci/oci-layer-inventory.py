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


def file_digest(path):
    value = hashlib.sha256()
    with open(path, "rb") as source:
        for block in iter(lambda: source.read(1024 * 1024), b""):
            value.update(block)
    return value.hexdigest()


def parse_apk(data):
    result = []
    for record in data.decode().split("\n\n"):
        fields = {}
        for line in record.splitlines():
            if len(line) > 2 and line[1] == ":" and line[0] in "PVLoc":
                fields[line[0]] = line[2:]
        if "P" in fields:
            if fields["P"].startswith(".") and not any(fields.get(key) for key in ("L", "o", "c")):
                continue  # apk virtual dependency group, not an installed binary package
            if not all(fields.get(key) for key in ("P", "V", "L", "o", "c")):
                raise ValueError(f"incomplete APK package record: {fields.get('P')}")
            result.append({"name": fields["P"], "version": fields["V"],
                           "license": fields["L"], "source_origin": fields["o"],
                           "aports_commit": fields["c"]})
    return sorted(result, key=lambda package: package["name"])


def parse_dpkg(data):
    result = []
    for record in data.decode().split("\n\n"):
        fields = {}
        for line in record.splitlines():
            if line.startswith(" "):
                continue
            if ": " in line:
                key, value = line.split(": ", 1)
                fields[key] = value
        if fields.get("Status") != "install ok installed":
            continue
        if not all(fields.get(key) for key in ("Package", "Version", "Architecture")):
            raise ValueError("incomplete dpkg package record")
        source = fields.get("Source", fields["Package"])
        origin, _, source_version = source.partition(" (")
        result.append({"name": fields["Package"], "version": fields["Version"],
                       "architecture": fields["Architecture"], "source_origin": origin,
                       "source_version": source_version.removesuffix(")") if source_version else fields["Version"]})
    return sorted(result, key=lambda package: package["name"])


def inventory(archive, deployment=False):
    layers = []
    apk_states = []
    dpkg_states = []
    java_release = None
    with tarfile.open(archive) as image:
        manifest = json.load(image.extractfile("manifest.json"))
        if len(manifest) != 1:
            raise ValueError("expected one image")
        for index, layer_name in enumerate(manifest[0]["Layers"], 1):
            blob = image.extractfile(layer_name).read()
            entry = {"index": index, "sha256": digest(blob), "entries": 0,
                     "whiteouts": 0, "apk_database_sha256": None, "dpkg_database_sha256": None}
            with tarfile.open(fileobj=io.BytesIO(blob)) as layer:
                for member in layer:
                    entry["entries"] += 1
                    if Path(member.name).name.startswith(".wh."):
                        entry["whiteouts"] += 1
                    name = member.name.lstrip("./")
                    if name == "lib/apk/db/installed":
                        data = layer.extractfile(member).read()
                        entry["apk_database_sha256"] = digest(data)
                        apk_states.append({"layer": index, "packages": parse_apk(data)})
                    if name == "var/lib/dpkg/status":
                        data = layer.extractfile(member).read()
                        entry["dpkg_database_sha256"] = digest(data)
                        dpkg_states.append({"layer": index, "packages": parse_dpkg(data)})
                    if name == "opt/java/openjdk/release":
                        java_release = layer.extractfile(member).read().decode()
            layers.append(entry)
    if not deployment and (not apk_states or java_release is None):
        raise ValueError("missing APK database or OpenJDK release metadata")
    if deployment and bool(apk_states) == bool(dpkg_states):
        raise ValueError("expected exactly one deployment package database type")
    states = apk_states or dpkg_states
    final = {(p["name"], p["version"]) for p in states[-1]["packages"]}
    packages = {}
    for state in states:
        for package in state["packages"]:
            key = (package["name"], package["version"])
            prior = packages.setdefault(key, dict(package, layers=[], final=key in final))
            prior["layers"].append(state["layer"])
    result = {"schema_version": 1, "archive_sha256": file_digest(archive),
              "layers": layers, "packages": sorted(packages.values(), key=lambda p: (p["name"], p["version"]))}
    if apk_states:
        result["apk_states"] = apk_states
    if dpkg_states:
        result["dpkg_states"] = dpkg_states
    if java_release is not None:
        result["openjdk_release"] = java_release
    return result


def main():
    deployment = len(sys.argv) == 4 and sys.argv[1] == "--deployment"
    if len(sys.argv) != (4 if deployment else 3):
        raise SystemExit("Usage: oci-layer-inventory.py [--deployment] IMAGE_TAR OUTPUT_JSON")
    image_path, output_path = sys.argv[-2:]
    result = inventory(image_path, deployment=deployment)
    Path(output_path).write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
    print(f"OCI inventory: {len(result['layers'])} layers, {len(result['packages'])} package versions")


if __name__ == "__main__":
    main()
