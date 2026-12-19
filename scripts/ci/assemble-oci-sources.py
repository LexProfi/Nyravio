#!/usr/bin/env python3
"""Assemble verified corresponding sources for exact Alpine OCI archives."""
import gzip
import hashlib
import io
import json
import re
import shutil
import sys
import tarfile
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

JDK_SOURCE = "OpenJDK21U-jdk-sources_21.0.13.1_2.tar.gz"
JDK_SHA256 = "427e3eaec042f61c93258b5a42c86f3ddbad45a2ba95132dd4a3e3c07414bc8c"
TEMURIN_COMMIT = "8d9fd6fa96e5066571a13823b07c2934e5958d8b"
TEMURIN_SHA256 = "0c9489a96b3c58c463327af7b33c147f2855da79a032ccad7aca2b9f377e5eea"
SPDX_COMMIT = "31ba1a50e5397e00a304dbadc76531740e89ee48"  # license-list-data v3.29.0
PGVECTOR_SOURCE = "pgvector-5ffa949c3f286ec8fe3b37ec4c17dd24d2522afc.tar.gz"
PGVECTOR_SHA256 = "da29e434fa3eca443878bd6f7995b1ed9479130185a83d5e8dd7214e940dc247"
HEADERS = {"User-Agent": "Nyravio-OCI-source-assembly/1.0"}
LEGAL = re.compile(r"(?i)^(copying|copyright|licen[cs]e|notice)([._-].*)?$")


def sha(path, algorithm="sha256"):
    digest = hashlib.new(algorithm)
    with open(path, "rb") as source:
        for chunk in iter(lambda: source.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def fetch(url, target, expected=None, algorithm="sha256"):
    if target.exists() and (expected is None or sha(target, algorithm) == expected):
        return
    request = urllib.request.Request(url, headers=HEADERS)
    with urllib.request.urlopen(request, timeout=120) as response, open(target, "wb") as output:
        shutil.copyfileobj(response, output)
    if expected is not None and sha(target, algorithm) != expected:
        target.unlink()
        raise ValueError(f"checksum mismatch: {target.name}")


def recipe(archive, origin):
    with tarfile.open(archive) as source:
        apkbuilds = [entry for entry in source if entry.name.endswith("/APKBUILD")]
        if len(apkbuilds) != 1:
            raise ValueError(f"missing or duplicate APKBUILD: {origin}")
        apkbuild = apkbuilds[0]
        prefix = apkbuild.name[:-8]
        content = source.extractfile(apkbuild).read().decode()
        checksum_list = re.search(r'(?ms)^sha512sums="(.*?)"', content)
        if not checksum_list:
            if "source=" in content:
                raise ValueError(f"missing source checksums: {origin}")
            return {}
        local = {entry.name[len(prefix):]: entry for entry in source
                 if entry.isfile() and entry.name.startswith(prefix)}
        external = {}
        for line in checksum_list.group(1).splitlines():
            if not line.strip():
                continue
            match = re.fullmatch(r"([0-9a-f]{128})\s+(\S+)", line.strip())
            if not match:
                raise ValueError(f"malformed source checksum: {origin}")
            expected, name = match.groups()
            if name in local:
                if hashlib.sha512(source.extractfile(local[name]).read()).hexdigest() != expected:
                    raise ValueError(f"recipe patch checksum mismatch: {origin}/{name}")
            else:
                external[name] = expected
        return external


def legal_files(archive, prefix, root):
    found = []
    try:
        if tarfile.is_tarfile(archive):
            with tarfile.open(archive) as source:
                entries = ((entry.name, source.extractfile(entry).read()) for entry in source
                           if entry.isfile() and LEGAL.match(Path(entry.name).name)
                           and entry.size <= 1024 * 1024)
                for name, data in entries:
                    output = root / prefix / Path(name).name
                    output.parent.mkdir(parents=True, exist_ok=True)
                    if output.exists() and output.read_bytes() != data:
                        output = output.with_name(hashlib.sha256(name.encode()).hexdigest()[:12] + "-" + output.name)
                    output.write_bytes(data)
                    found.append(str(output.relative_to(root)))
        elif zipfile.is_zipfile(archive):
            with zipfile.ZipFile(archive) as source:
                for name in source.namelist():
                    if not LEGAL.match(Path(name).name) or source.getinfo(name).file_size > 1024 * 1024:
                        continue
                    output = root / prefix / Path(name).name
                    output.parent.mkdir(parents=True, exist_ok=True)
                    output.write_bytes(source.read(name))
                    found.append(str(output.relative_to(root)))
    except (tarfile.TarError, zipfile.BadZipFile) as exc:
        raise ValueError(f"cannot inspect license files: {archive.name}") from exc
    return sorted(set(found))


def java_legal(image_tar, target):
    count = 0
    with tarfile.open(image_tar) as image:
        manifest = json.load(image.extractfile("manifest.json"))
        if len(manifest) != 1:
            raise ValueError("expected one image in archive")
        for name in manifest[0]["Layers"]:
            with tarfile.open(fileobj=image.extractfile(name)) as layer:
                for entry in layer:
                    path = entry.name.lstrip("./")
                    if entry.isfile() and path.startswith("opt/java/openjdk/legal/"):
                        output = target / path
                        output.parent.mkdir(parents=True, exist_ok=True)
                        with open(output, "wb") as destination:
                            shutil.copyfileobj(layer.extractfile(entry), destination)
                        count += 1
    if not count:
        raise ValueError("OpenJDK legal materials missing from image")
    return count


def bundle(inventory_path, image_path, output_path, cache, kind="application"):
    inventory = json.loads(inventory_path.read_text())
    if inventory["archive_sha256"] != sha(image_path):
        raise ValueError("OCI inventory does not match image archive")
    if kind == "application" and 'IMPLEMENTOR_VERSION="Temurin-21.0.13.1+2"' not in inventory["openjdk_release"]:
        raise ValueError("unsupported OpenJDK source identity")
    if kind == "pgvector" and "openjdk_release" in inventory:
        raise ValueError("unexpected OpenJDK in pgvector image")
    origins = sorted({(item["source_origin"], item["aports_commit"])
                      for item in inventory["packages"]})
    with tempfile.TemporaryDirectory() as temporary:
        root = Path(temporary)
        (root / "aports").mkdir()
        (root / "distfiles").mkdir()
        source_hashes = {}
        recipe_rows = []
        for origin, commit in origins:
            name = f"{origin}-{commit}.tar.gz"
            target = root / "aports" / name
            cached = cache / "aports" / name
            if cached.exists():
                shutil.copyfile(cached, target)
            else:
                for section in ("main", "community"):
                    url = ("https://gitlab.alpinelinux.org/api/v4/projects/alpine%2Faports/"
                           f"repository/archive.tar.gz?sha={commit}&path="
                           + urllib.parse.quote(f"{section}/{origin}", safe=""))
                    try:
                        fetch(url, target)
                        break
                    except urllib.error.HTTPError as exc:
                        if exc.code != 404:
                            raise
                if not target.exists():
                    raise ValueError(f"missing aports recipe: {origin}@{commit}")
            external = recipe(target, origin)
            recipe_rows.append({"origin": origin, "commit": commit, "file": f"aports/{name}",
                                "sha256": sha(target)})
            for filename, expected in external.items():
                if filename in source_hashes and source_hashes[filename] != expected:
                    raise ValueError(f"conflicting distfile checksum: {filename}")
                source_hashes[filename] = expected
        distfile_rows = []
        for name, expected in sorted(source_hashes.items()):
            if Path(name).name != name:
                raise ValueError(f"unsafe distfile name: {name}")
            target = root / "distfiles" / name
            cached = cache / "distfiles" / name
            if cached.exists() and sha(cached, "sha512") == expected:
                shutil.copyfile(cached, target)
            else:
                urls = [f"https://distfiles.alpinelinux.org/distfiles/{branch}/{urllib.parse.quote(name)}"
                        for branch in ("v3.24", "v3.25", "v3.23", "edge")]
                if name.startswith("openssl-") and name.endswith(".tar.gz"):
                    version = name.removeprefix("openssl-").removesuffix(".tar.gz")
                    urls.append(f"https://github.com/openssl/openssl/releases/download/openssl-{version}/{name}")
                for url in urls:
                    try:
                        fetch(url, target, expected, "sha512")
                        break
                    except (urllib.error.HTTPError, ValueError):
                        continue
                if not target.exists():
                    raise ValueError(f"missing verified upstream source: {name}")
            distfile_rows.append({"file": f"distfiles/{name}", "sha512": expected,
                                  "sha256": sha(target)})
        license_ids = {identifier for item in inventory["packages"]
                       for identifier in re.split(r"\s+(?:AND|OR)\s+", item["license"])
                       if identifier not in ("Public Domain", "Public-Domain")}
        (root / "license-texts").mkdir()
        license_rows = []
        for identifier in sorted(license_ids):
            if not re.fullmatch(r"[A-Za-z0-9.+-]+", identifier):
                raise ValueError(f"unrecognized license expression: {identifier}")
            name = f"license-texts/{identifier}.txt"
            fetch(f"https://raw.githubusercontent.com/spdx/license-list-data/{SPDX_COMMIT}/text/{identifier}.txt",
                  root / name)
            license_rows.append({"identifier": identifier, "file": name,
                                 "sha256": sha(root / name)})
        extras = {}
        if kind == "application":
            jdk = root / JDK_SOURCE
            cached_jdk = cache / JDK_SOURCE
            if cached_jdk.exists() and sha(cached_jdk) == JDK_SHA256:
                shutil.copyfile(cached_jdk, jdk)
            else:
                fetch("https://github.com/adoptium/temurin21-binaries/releases/download/"
                      "jdk-21.0.13.1%2B2/" + JDK_SOURCE, jdk, JDK_SHA256)
            build_name = f"temurin-build-{TEMURIN_COMMIT}.tar.gz"
            build = root / build_name
            cached_build = cache / build_name
            if cached_build.exists() and sha(cached_build) == TEMURIN_SHA256:
                shutil.copyfile(cached_build, build)
            else:
                fetch(f"https://github.com/adoptium/temurin-build/archive/{TEMURIN_COMMIT}.tar.gz",
                      build, TEMURIN_SHA256)
            legal_count = java_legal(image_path, root)
            extras = {"openjdk_sources": {"file": JDK_SOURCE, "sha256": JDK_SHA256},
                      "temurin_build": {"file": build_name, "commit": TEMURIN_COMMIT,
                                        "sha256": TEMURIN_SHA256},
                      "openjdk_legal_files": legal_count}
        else:
            source = root / PGVECTOR_SOURCE
            cached_source = cache / PGVECTOR_SOURCE
            if cached_source.exists() and sha(cached_source) == PGVECTOR_SHA256:
                shutil.copyfile(cached_source, source)
            else:
                fetch(f"https://github.com/pgvector/pgvector/archive/5ffa949c3f286ec8fe3b37ec4c17dd24d2522afc.tar.gz",
                      source, PGVECTOR_SHA256)
            build_files = []
            for name in ("Dockerfile", "db-entrypoint.sh", "init-volume-marker.sh"):
                path = f"build-materials/{name}"
                target = root / path
                target.parent.mkdir(exist_ok=True)
                shutil.copyfile(Path(__file__).resolve().parents[2] / "deploy/pgvector" / name, target)
                build_files.append({"file": path, "sha256": sha(target)})
            extras = {"pgvector_source": {"file": PGVECTOR_SOURCE, "sha256": PGVECTOR_SHA256},
                      "build_materials": build_files}
            legal_count = 0
        legal_index = {}
        for row in distfile_rows:
            name = Path(row["file"]).name
            legal_index[name] = ["source-legal/" + path for path in
                                 legal_files(root / row["file"], name, root / "source-legal")]
        if kind == "pgvector":
            legal_index[PGVECTOR_SOURCE] = ["source-legal/" + path for path in
                                            legal_files(root / PGVECTOR_SOURCE, PGVECTOR_SOURCE, root / "source-legal")]
        metadata = {"schema_version": 1, "image_archive_sha256": sha(image_path),
                    "kind": kind,
                    "inventory_sha256": sha(inventory_path), "packages": inventory["packages"],
                    "aports": recipe_rows, "distfiles": distfile_rows,
                    "spdx_license_list_commit": SPDX_COMMIT, "license_texts": license_rows,
                    "source_legal_index": legal_index, **extras}
        (root / "manifest.json").write_text(json.dumps(metadata, indent=2, sort_keys=True) + "\n")
        with open(output_path, "wb") as destination, gzip.GzipFile(fileobj=destination, mode="wb", mtime=0) as compressed:
            with tarfile.open(fileobj=compressed, mode="w|") as archive:
                for path in sorted(root.rglob("*")):
                    if path.is_file():
                        entry = archive.gettarinfo(str(path), arcname=str(path.relative_to(root)))
                        entry.mtime = entry.uid = entry.gid = 0
                        entry.uname = entry.gname = ""
                        with open(path, "rb") as source:
                            archive.addfile(entry, source)
    print(f"OCI {kind} source bundle: {len(origins)} recipes, {len(distfile_rows)} verified distfiles, "
          f"{legal_count} OpenJDK legal files; SHA-256 {sha(output_path)}")


def verify(bundle_path, inventory_path, image_path):
    inventory = json.loads(inventory_path.read_text())
    with tarfile.open(bundle_path) as archive:
        members = archive.getmembers()
        names = [entry.name for entry in members]
        if len(names) != len(set(names)) or any(not entry.isfile() for entry in members):
            raise ValueError("duplicate or non-file source bundle member")
        manifest = json.load(archive.extractfile("manifest.json"))
        if manifest["image_archive_sha256"] != sha(image_path) or manifest["inventory_sha256"] != sha(inventory_path):
            raise ValueError("source bundle identity does not match exact OCI archive")
        if manifest["packages"] != inventory["packages"]:
            raise ValueError("source bundle package inventory mismatch")
        if {(row["origin"], row["commit"]) for row in manifest["aports"]} != {
                (item["source_origin"], item["aports_commit"]) for item in inventory["packages"]}:
            raise ValueError("incomplete source recipe set")
        kind = manifest.get("kind", "application")
        expected = {"manifest.json"}
        if kind == "application":
            expected.update((JDK_SOURCE, manifest["temurin_build"]["file"]))
        elif kind == "pgvector":
            expected.add(PGVECTOR_SOURCE)
            expected.update(row["file"] for row in manifest["build_materials"])
        else:
            raise ValueError("unknown OCI source bundle kind")
        expected.update(row["file"] for row in manifest["aports"] + manifest["distfiles"])
        expected.update(row["file"] for row in manifest["license_texts"])
        expected.update(name for entries in manifest["source_legal_index"].values() for name in entries)
        java_legal_names = {name for name in names if name.startswith("opt/java/openjdk/legal/")}
        if len(java_legal_names) != manifest.get("openjdk_legal_files", 0):
            raise ValueError("OpenJDK legal material count mismatch")
        expected.update(java_legal_names)
        if set(names) != expected:
            raise ValueError("source bundle file set mismatch")
        checked = {row["file"]: ("sha256", row["sha256"]) for row in manifest["aports"]}
        checked.update({row["file"]: ("sha512", row["sha512"]) for row in manifest["distfiles"]})
        checked.update({row["file"]: ("sha256", row["sha256"]) for row in manifest["license_texts"]})
        if kind == "application":
            checked[JDK_SOURCE] = ("sha256", JDK_SHA256)
            checked[manifest["temurin_build"]["file"]] = ("sha256", TEMURIN_SHA256)
        else:
            checked[PGVECTOR_SOURCE] = ("sha256", PGVECTOR_SHA256)
            checked.update({row["file"]: ("sha256", row["sha256"]) for row in manifest["build_materials"]})
        for name, (algorithm, expected_hash) in checked.items():
            digest = hashlib.new(algorithm)
            with archive.extractfile(name) as source:
                for chunk in iter(lambda: source.read(1024 * 1024), b""):
                    digest.update(chunk)
            if digest.hexdigest() != expected_hash:
                raise ValueError(f"source bundle member checksum mismatch: {name}")
    print(f"PASS: exact OCI source bundle verified ({len(checked)} source archives)")


if __name__ == "__main__":
    if len(sys.argv) == 5 and sys.argv[1] == "--verify":
        verify(Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]))
    elif len(sys.argv) in (5, 6) and sys.argv[1] == "--deployment-pgvector":
        bundle(Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]),
               Path(sys.argv[5]) if len(sys.argv) == 6 else Path("/nonexistent"), "pgvector")
    elif len(sys.argv) in (4, 5):
        bundle(Path(sys.argv[1]), Path(sys.argv[2]), Path(sys.argv[3]),
               Path(sys.argv[4]) if len(sys.argv) == 5 else Path("/nonexistent"))
    else:
        raise SystemExit("Usage: assemble-oci-sources.py INVENTORY IMAGE_TAR OUTPUT_TAR [CACHE_DIR]")
