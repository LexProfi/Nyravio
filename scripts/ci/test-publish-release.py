#!/usr/bin/env python3
#
# Nyravio — Open-Source AI Workspace
#
# Copyright (c) 2026 Aleksandr Listopad.
# Developed by EvaCortex Lab.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# You may not use this file except in compliance with the License.
# You may obtain a copy of the License at:
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# SPDX-License-Identifier: Apache-2.0
#
"""Exercise the production publish script with isolated GitHub/OCI adapters.

No network or production credentials are used. The adapters simulate remote
state, not publication decisions. Cryptography and Docker runtime are covered
by the real release workflow, not claimed by this harness.
"""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

SCRIPT = Path(__file__).resolve().parent
SHA = "a" * 40
ORCH = "b" * 40
IMAGE = "ghcr.io/test/nyravio"
SBOMS = ("backend-sbom.cdx.json", "frontend-sbom.cdx.json", "container-sbom.cdx.json")
SCANS = ("grype-nyravio.json", "grype-tika.json", "grype-db.json", "grype-metadata.json",
         "deployment-assessment.json", "deployment-vex.json")
ASSETS = (*SBOMS, *SCANS, "oci-layer-inventory.json", "oci-corresponding-sources.tar.gz", "release-manifest.json", "SHA256SUMS")


def hash_bytes(data):
    return hashlib.sha256(data).hexdigest()


def adapter():
    root = Path(os.environ["MOCK_ROOT"])
    state_path = root / "state.json"
    state = json.loads(state_path.read_text())
    args = sys.argv[1:]
    tool = Path(sys.argv[0]).name

    def save(event):
        state["mutations"].append(event)
        state_path.write_text(json.dumps(state))

    def out(obj):
        print(json.dumps(obj))

    def release_data(tag):
        return state["releases"][tag]

    if tool == "curl":
        url = args[-1]
        body_path = Path(args[args.index("-o") + 1])
        if "/token?" in url:
            body_path.write_text('{"token":"fixture-token"}')
            print("200", end="")
            return
        tag = url.rsplit("/", 1)[-1]
        headers = Path(args[args.index("-D") + 1])
        if state.get("registry_error"):
            body_path.write_text("{}")
            print("503", end="")
            return
        if tag == "latest" and state.get("latest_race"):
            race = state["latest_race"]
            race["reads"] += 1
            if race["reads"] == 2:
                # Simulate an external writer, not a production script mutation.
                state["tags"][tag] = race["digest"]
            state_path.write_text(json.dumps(state))
        if state.get("malformed_absence") == tag:
            body_path.write_text('{"errors":[{"code":"MANIFEST_UNKNOWN"}]} garbage')
            print("404", end="")
            return
        digest = state["tags"].get(tag)
        if digest is None:
            body_path.write_text('{"errors":[{"code":"MANIFEST_UNKNOWN"}]}')
            print("404", end="")
            return
        body_path.write_text(state["images"][digest]["manifest"])
        headers.write_text("Docker-Content-Digest: " + digest + "\n")
        print("200", end="")
        return

    if tool == "crane":
        command, ref = args[:2]
        if command == "push":
            state["tags"][args[2].rsplit(":", 1)[-1]] = os.environ["DIGEST"]
            save("push")
            print(os.environ["DIGEST"])
        elif command == "tag":
            state["tags"][args[2]] = ref.rsplit("@", 1)[-1]
            save("tag:" + args[2])
        elif command == "config":
            image = state["images"][ref.rsplit("@", 1)[-1]]
            out({"config": {"Labels": {"org.opencontainers.image.version": image["version"]}}})
        elif command == "manifest":
            print(state["images"][ref.rsplit("@", 1)[-1]]["manifest"], end="")
        else:
            sys.exit("Unexpected crane call")
        return

    if tool == "check-jsonschema":
        # The strict schema tool is intentionally isolated in this transport
        # harness. Real schema validation is mandatory in release preparation.
        return

    if args[0] == "api":
        endpoint = args[-1]
        if "/attestations/" in endpoint:
            if state.get("attestations_unavailable"):
                sys.exit(1)
            out({"attestations": []})
        elif "/git/matching-refs/tags/" in endpoint:
            tag = endpoint.split("/tags/", 1)[1].split("?", 1)[0]
            out([{"ref": "refs/tags/" + tag, "object": {"type": "commit", "sha": state["git_tags"][tag]}}] if tag in state["git_tags"] else [])
        elif "/git/ref/tags/" in endpoint:
            tag = endpoint.rsplit("/", 1)[-1]
            out({"object": {"type": "commit", "sha": state["git_tags"][tag]}})
        elif "/releases/tags/" in endpoint:
            out(release_data(endpoint.rsplit("/", 1)[-1]))
        elif "/releases?" in endpoint:
            out(list(state["releases"].values()))
        else:
            sys.exit("Unexpected API endpoint")
        return

    if args[:2] == ["attestation", "verify"]:
        assert args[args.index("--cert-identity") + 1] == "https://github.com/test/nyravio/.github/workflows/release.yml@refs/heads/main"
        assert args[args.index("--source-digest") + 1] == ORCH
        if state.get("bad_provenance"):
            sys.exit(1)
        return

    assert args[0] == "release", args
    command, tag = args[1:3]
    remote = root / tag
    if command == "create":
        remote.mkdir()
        notes = Path(args[args.index("--notes-file") + 1]).read_text()
        state["releases"][tag] = {"tag_name": tag, "draft": True, "prerelease": "--prerelease" in args,
                                  "target_commitish": args[args.index("--target") + 1], "body": notes}
        for path in args:
            if Path(path).is_file() and Path(path).name in ASSETS:
                shutil.copyfile(path, remote / Path(path).name)
        save("create")
    elif command == "view":
        data = release_data(tag)
        out({"body": data["body"], "isDraft": data["draft"],
             "assets": [{"name": x.name} for x in remote.iterdir()]})
    elif command == "download":
        target = Path(args[args.index("--dir") + 1])
        for file in remote.iterdir():
            if "--pattern" not in args or file.name == args[args.index("--pattern") + 1]:
                shutil.copyfile(file, target / file.name)
    elif command == "upload":
        for path in args[3:]:
            dest = remote / Path(path).name
            assert not dest.exists()
            shutil.copyfile(path, dest)
        save("upload")
    elif command == "edit":
        data = release_data(tag)
        assert data["draft"] and "--draft=false" in args
        data["draft"] = False
        state["git_tags"][tag] = data["target_commitish"]
        save("publish")
    else:
        sys.exit("Unexpected release call")


def run_scenarios():
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        bin_dir = root / "bin"
        bin_dir.mkdir()
        for tool in ("gh", "curl", "crane", "check-jsonschema"):
            (bin_dir / tool).symlink_to(Path(__file__).resolve())
        state_path = root / "state.json"
        package = root / "release-package"
        state = {"images": {}, "tags": {}, "git_tags": {}, "releases": {}, "mutations": []}

        def save_state():
            state_path.write_text(json.dumps(state))

        def reload_state():
            state.clear()
            state.update(json.loads(state_path.read_text()))

        def prepare(version):
            if package.exists():
                shutil.rmtree(package)
            assets = package / "assets"
            assets.mkdir(parents=True)
            config_id = "sha256:" + hash_bytes(version.encode())
            body = json.dumps({"schemaVersion": 2, "mediaType": "application/vnd.oci.image.manifest.v1+json",
                               "config": {"mediaType": "application/vnd.oci.image.config.v1+json",
                                          "digest": config_id, "size": 20}, "layers": []})
            digest = "sha256:" + hash_bytes(body.encode())
            state["images"][digest] = {"manifest": body, "version": version}
            for name in SBOMS:
                (assets / name).write_text(json.dumps({"bomFormat": "CycloneDX", "specVersion": "1.5",
                    "metadata": {"component": {"name": "test", "version": version, "type": "application"}},
                    "components": [{"type": "library", "name": "dependency", "version": "1.0.0"}]}))
            refs = {"nyravio": "nyravio:verify", "tika": "apache/tika:3.4.0.0@" + config_id,
                    "db": "pgvector/pgvector:1.0.0-pg16@" + config_id}
            for service, ref in refs.items():
                (assets / f"grype-{service}.json").write_text(json.dumps({
                    "source": {"target": {"userInput": ref,
                                          "repoDigests": [ref.split("@")[0] + "@" + config_id]}},
                    "matches": []}))
            from datetime import datetime, timezone
            now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            (assets / "grype-metadata.json").write_text(json.dumps({
                "scanner": "Version: 0.122.1", "database": "Built: " + now,
                "scanned_at": now, "candidate_image_id": config_id,
                "images": [{"service": service, "image": ref, "image_id": config_id} for service, ref in refs.items()]}))
            (assets / "deployment-vex.json").write_text('{"schema_version":1,"statements":[]}\n')
            subprocess.run([sys.executable, str(SCRIPT / "assess-deployment-vulnerabilities.py"),
                            str(assets), str(assets / "deployment-vex.json")], check=True, capture_output=True)
            (assets / "oci-layer-inventory.json").write_text('{"schema_version":1,"layers":[],"packages":[]}\n')
            (assets / "oci-corresponding-sources.tar.gz").write_bytes(b"source fixture\n")
            (package / "image.tar").write_text("fixture archive")
            (package / "notes.md").write_text("Release notes for " + version)
            manifest = {"schema_version": 1, "version": version, "source_sha": SHA, "orchestration_sha": ORCH,
                        "distribution_scope": {"published_images": ["nyravio"], "deployment_images": "local-source-build"},
                        "candidate_image_id": config_id, "registry_digest": digest, "expected_digest": digest,
                        "registry_image": IMAGE + ":" + version, "workflow_run_id": "1", "run_attempt": "1",
                        "archive_sha256": hash_bytes((package / "image.tar").read_bytes()),
                        "notes_sha256": hash_bytes((package / "notes.md").read_bytes()),
                        "sbom_sha256": {name: hash_bytes((assets / name).read_bytes()) for name in SBOMS},
                        "scan_sha256": {name: hash_bytes((assets / name).read_bytes()) for name in SCANS},
                        "oci_inventory_sha256": hash_bytes((assets / "oci-layer-inventory.json").read_bytes()),
                        "oci_sources_sha256": hash_bytes((assets / "oci-corresponding-sources.tar.gz").read_bytes())}
            (assets / "release-manifest.json").write_text(json.dumps(manifest))
            (assets / "SHA256SUMS").write_text("".join(hash_bytes((assets / name).read_bytes()) + "  " + name + "\n" for name in ASSETS[:-1]))
            save_state()
            return dict(os.environ, PATH=str(bin_dir) + os.pathsep + os.environ["PATH"], MOCK_ROOT=str(root),
                        RUNNER_TEMP=str(root), GITHUB_OUTPUT=str(root / "output"), GITHUB_REPOSITORY="test/nyravio",
                        GITHUB_SERVER_URL="https://github.com", GH_ACTOR="fixture", GH_TOKEN="fixture",
                        GH_REPO="test/nyravio", VERSION=version, SOURCE_SHA=SHA, ORCH_SHA=ORCH, IMAGE=IMAGE, DIGEST=digest)

        def run(stage, env, success=True, reason=None):
            result = subprocess.run(["bash", str(SCRIPT / "publish-release.sh"), stage], env=env,
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            reload_state()
            assert (result.returncode == 0) == success, (stage, result.returncode, result.stdout)
            if reason is not None:
                assert reason in result.stdout, (reason, result.stdout)

        env = prepare("1.0.0")
        run("image", env)
        run("finalize", env)
        assert state["mutations"] == ["push", "create", "publish", "tag:latest"]
        assert state["tags"]["latest"] == env["DIGEST"]
        before = list(state["mutations"])
        run("image", env)
        run("finalize", env)
        assert state["mutations"] == before
        print("PASS: first stable and exact published no-op")

        env = prepare("1.1.0-rc.1")
        latest = state["tags"]["latest"]
        run("image", env)
        run("finalize", env)
        assert state["tags"]["latest"] == latest and state["releases"]["v1.1.0-rc.1"]["prerelease"]
        print("PASS: prerelease does not promote")

        env = prepare("0.9.0")
        run("image", env)
        run("finalize", env)
        assert state["tags"]["latest"] == latest
        print("PASS: maintenance does not downgrade")

        env = prepare("1.1.0")
        run("image", env)
        run("finalize", env)
        assert state["tags"]["latest"] == env["DIGEST"]
        print("PASS: newer stable advances latest")

        env = prepare("2.0.0")
        state["tags"]["2.0.0"] = latest
        save_state()
        before = list(state["mutations"])
        run("image", env, False)
        assert state["mutations"] == before
        del state["tags"]["2.0.0"]
        state["malformed_absence"] = "2.0.0"
        save_state()
        run("image", env, False, "UNKNOWN:non_oci_404")
        assert state["mutations"] == before
        del state["malformed_absence"]
        state["registry_error"] = True
        save_state()
        run("image", env, False)
        assert state["mutations"] == before
        state["registry_error"] = False
        state["git_tags"]["v2.0.0"] = "c" * 40
        save_state()
        run("image", env, False)
        assert state["mutations"] == before
        del state["git_tags"]["v2.0.0"]
        save_state()
        print("PASS: registry conflict, unknown state and wrong Git tag block writes")

        state["attestations_unavailable"] = True
        save_state()
        run("image", env)
        assert state["mutations"] == before + ["push"]
        state["attestations_unavailable"] = False
        save_state()
        print("PASS: first image push precedes image attestation")
        state["bad_provenance"] = True
        save_state()
        before = list(state["mutations"])
        run("finalize", env, False)
        assert state["mutations"] == before and "v2.0.0" not in state["releases"]
        state["bad_provenance"] = False
        state["malformed_absence"] = "latest"
        save_state()
        run("finalize", env, False, "latest registry state is unknown: UNKNOWN:non_oci_404")
        assert state["mutations"] == before
        del state["malformed_absence"]
        # Simulate a partial draft created by a failed upload in the same run.
        tag = "v2.0.0"
        (root / tag).mkdir()
        state["releases"][tag] = {"tag_name": tag, "draft": True, "prerelease": False,
                                  "target_commitish": SHA, "body": (package / "notes.md").read_text()}
        shutil.copyfile(package / "assets" / ASSETS[0], root / tag / ASSETS[0])
        save_state()
        original_notes = state["releases"][tag]["body"]
        state["releases"][tag]["body"] = "conflicting notes"
        save_state()
        run("finalize", env, False, "release notes differ from approved notes")
        assert state["mutations"] == before
        state["releases"][tag]["body"] = original_notes
        save_state()
        (root / tag / ASSETS[0]).write_text("conflicting asset")
        before = list(state["mutations"])
        run("finalize", env, False)
        assert state["mutations"] == before
        shutil.copyfile(package / "assets" / ASSETS[0], root / tag / ASSETS[0])
        run("finalize", env)
        assert state["mutations"][-3:] == ["upload", "publish", "tag:latest"]
        assert state["tags"]["latest"] == env["DIGEST"]
        print("PASS: invalid provenance blocks finalization; matching partial draft resumes")

        # Fail after release publication but before retag; retry the same package.
        env = prepare("2.1.0")
        run("image", env)
        state["latest_race"] = {"reads": 0, "digest": state["tags"]["1.1.0"]}
        save_state()
        before = list(state["mutations"])
        run("finalize", env, False, "latest changed after verification; promotion refused")
        assert state["mutations"] == before + ["create", "publish"]
        assert state["tags"]["latest"] == state["tags"]["1.1.0"]
        assert state["releases"]["v2.1.0"]["draft"] is False
        del state["latest_race"]
        save_state()
        before = list(state["mutations"])
        run("image", env)
        run("finalize", env)
        assert state["mutations"] == before + ["tag:latest"]
        assert state["tags"]["latest"] == env["DIGEST"]
        print("PASS: latest race blocks retag and same-run retry completes promotion only")


if __name__ == "__main__":
    if Path(sys.argv[0]).name in {"gh", "curl", "crane", "check-jsonschema"}:
        adapter()
    else:
        run_scenarios()
