#!/usr/bin/env python3
"""Assess complete Grype reports against image-bound, evidence-backed VEX."""
import argparse
import hashlib
import json
import re
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

SERVICES = ("nyravio", "tika", "db")
DIGEST = re.compile(r"sha256:[0-9a-f]{64}\Z")
BLOCKING = {"High", "Critical"}


def read_json(path):
    return json.loads(path.read_text())


def assessment(directory, statements):
    metadata = read_json(directory / "grype-metadata.json")
    if "Version:" not in metadata.get("scanner", "") or "Built:" not in metadata.get("database", ""):
        raise ValueError("missing scanner or database version")
    built = re.search(r"Built:\s*(\S+)", metadata["database"])
    if not built:
        raise ValueError("missing database build time")
    built_at = datetime.fromisoformat(built.group(1).replace("Z", "+00:00"))
    scanned_at = datetime.fromisoformat(metadata["scanned_at"].replace("Z", "+00:00"))
    if built_at > scanned_at + timedelta(hours=1) or scanned_at - built_at > timedelta(days=7):
        raise ValueError("advisory database is stale or future-dated")
    images = {item["service"]: item["image"] for item in metadata["images"]}
    image_ids = {item["service"]: item["image_id"] for item in metadata["images"]}
    if (set(images) != set(SERVICES) or set(image_ids) != set(SERVICES)
            or not all(DIGEST.fullmatch(value) for value in image_ids.values())
            or image_ids["nyravio"] != metadata.get("candidate_image_id")):
        raise ValueError("incomplete image identities")
    vex = read_json(statements)
    if vex.get("schema_version") != 1 or not isinstance(vex.get("statements"), list):
        raise ValueError("invalid VEX document")
    allowed = {}
    for item in vex["statements"]:
        key = tuple(item.get(field) for field in ("service", "image", "image_id", "vulnerability", "source_component", "package", "version"))
        if (len(key) != 7 or any(not isinstance(part, str) or not part for part in key)
                or key[0] not in SERVICES or key[1] != images[key[0]] or key[2] != image_ids[key[0]]
                or item.get("status") != "not_affected"
                or not item.get("justification") or not item.get("evidence")
                or not all(isinstance(url, str) and url.startswith("https://") for url in item["evidence"])
                or key in allowed):
            raise ValueError("invalid, unbound, or duplicate VEX statement")
        allowed[key] = item
    used = set()
    findings = []
    reports = {}
    for service in SERVICES:
        path = directory / f"grype-{service}.json"
        raw = path.read_bytes()
        report = json.loads(raw)
        target = report.get("source", {}).get("target", {})
        ref = images[service] if service != "nyravio" else "nyravio:verify"
        identity = image_ids[service]
        if target.get("userInput") != ref:
            raise ValueError(f"scan target mismatch: {service}")
        local_ref = {"tika": "nyravio-tika:local", "db": "nyravio-pgvector:local"}.get(service)
        if (service != "nyravio" and ref != local_ref
                and not re.fullmatch(r"[^@]+@sha256:[0-9a-f]{64}", ref)):
            raise ValueError(f"mutable image reference: {service}")
        report_identity = ref.split("@")[-1] if "@" in ref else identity
        if not any(value.endswith("@" + report_identity) for value in target.get("repoDigests", [])):
            raise ValueError(f"scan identity mismatch: {service}")
        if not isinstance(report.get("matches"), list):
            raise ValueError(f"invalid scan matches: {service}")
        reports[service] = hashlib.sha256(raw).hexdigest()
        grouped = {}
        for match in report["matches"]:
            vuln = match["vulnerability"]
            if vuln["severity"] not in BLOCKING:
                continue
            artifact = match["artifact"]
            upstreams = artifact.get("upstreams") or []
            source = upstreams[0].get("name") if upstreams else artifact["name"]
            source = source or artifact["name"]
            key = (service, images[service], identity, vuln["id"], source, artifact["name"], artifact["version"])
            grouped.setdefault(key, {"key": key, "severity": vuln["severity"], "matches": 0})["matches"] += 1
        for key, finding in grouped.items():
            finding = {"service": key[0], "image": key[1], "image_id": key[2], "vulnerability": key[3],
                       "source_component": key[4], "package": key[5], "version": key[6],
                       "severity": finding["severity"], "matches": finding["matches"]}
            if key in allowed:
                used.add(key)
                finding["status"] = "not_affected"
                finding["justification"] = allowed[key]["justification"]
                finding["evidence"] = allowed[key]["evidence"]
            else:
                finding["status"] = "unresolved"
            findings.append(finding)
    if used != set(allowed):
        raise ValueError("VEX statement has no exact matching finding")
    findings.sort(key=lambda f: (f["service"], f["vulnerability"], f["source_component"], f["package"], f["version"]))
    return {"schema_version": 1, "candidate_image_id": metadata["candidate_image_id"],
            "images": images, "image_ids": image_ids, "report_sha256": reports,
            "vex_sha256": hashlib.sha256(statements.read_bytes()).hexdigest(),
            "findings": findings,
            "unresolved": sum(f["status"] == "unresolved" for f in findings)}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("statements", type=Path)
    parser.add_argument("--verify", type=Path)
    args = parser.parse_args()
    try:
        result = assessment(args.directory, args.statements)
        if args.verify:
            if read_json(args.verify) != result:
                raise ValueError("assessment differs from complete scan reports")
        else:
            (args.directory / "deployment-assessment.json").write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
        print(f"Deployment assessment: {len(result['findings'])} grouped High/Critical findings; {result['unresolved']} unresolved")
        if result["unresolved"]:
            return 1
        return 0
    except (OSError, ValueError, KeyError, TypeError, json.JSONDecodeError) as exc:
        print(f"FAIL: deployment assessment: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
