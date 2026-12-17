#!/usr/bin/env python3
"""Regression tests for image identity, grouping, and fail-closed VEX evaluation."""
import importlib.util
import json
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

SCRIPT = Path(__file__).with_name("assess-deployment-vulnerabilities.py")
spec = importlib.util.spec_from_file_location("assessment", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
IDENT = "sha256:" + "a" * 64


class AssessmentTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.refs = {"nyravio": "nyravio:verify", "tika": "apache/tika:3.4.0.0@" + IDENT,
                     "db": "pgvector/pgvector:1.0.0-pg16@" + IDENT}
        now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        self.metadata = {"scanner": "Version: 0.122.1", "database": "Built: " + now,
                         "scanned_at": now, "candidate_image_id": IDENT,
                         "images": [{"service": service, "image": ref, "image_id": IDENT} for service, ref in self.refs.items()]}
        self.write("grype-metadata.json", self.metadata)
        for service, ref in self.refs.items():
            self.write(f"grype-{service}.json", {"source": {"target": {"userInput": ref,
                      "repoDigests": [ref.split("@")[0] + "@" + IDENT]}}, "matches": []})
        self.vex = self.root / "deployment-vex.json"
        self.write("deployment-vex.json", {"schema_version": 1, "statements": []})

    def write(self, name, obj):
        (self.root / name).write_text(json.dumps(obj))

    def finding(self):
        return {"vulnerability": {"id": "CVE-TEST", "severity": "High"},
                "artifact": {"name": "binary", "version": "1.0", "upstreams": [{"name": "source"}]}}

    def test_groups_duplicates_and_blocks_unresolved(self):
        report = json.loads((self.root / "grype-tika.json").read_text())
        report["matches"] = [self.finding(), self.finding()]
        self.write("grype-tika.json", report)
        result = module.assessment(self.root, self.vex)
        self.assertEqual(result["unresolved"], 1)
        self.assertEqual(result["findings"][0]["matches"], 2)

    def test_exact_vex_binding_and_stale_statement(self):
        report = json.loads((self.root / "grype-tika.json").read_text())
        report["matches"] = [self.finding()]
        self.write("grype-tika.json", report)
        statement = {"service": "tika", "image": self.refs["tika"], "image_id": IDENT, "vulnerability": "CVE-TEST",
                     "source_component": "source", "package": "binary", "version": "1.0",
                     "status": "not_affected", "justification": "The affected binary is absent from the running service.",
                     "evidence": ["https://example.org/advisory"]}
        self.write("deployment-vex.json", {"schema_version": 1, "statements": [statement]})
        self.assertEqual(module.assessment(self.root, self.vex)["unresolved"], 0)
        statement["image_id"] = "sha256:" + "b" * 64
        self.write("deployment-vex.json", {"schema_version": 1, "statements": [statement]})
        with self.assertRaises(ValueError):
            module.assessment(self.root, self.vex)
        statement["image_id"] = IDENT
        statement["version"] = "2.0"
        self.write("deployment-vex.json", {"schema_version": 1, "statements": [statement]})
        with self.assertRaises(ValueError):
            module.assessment(self.root, self.vex)

    def test_mismatched_image_identity_blocks(self):
        report = json.loads((self.root / "grype-db.json").read_text())
        report["source"]["target"]["repoDigests"] = []
        self.write("grype-db.json", report)
        with self.assertRaisesRegex(ValueError, "scan identity mismatch"):
            module.assessment(self.root, self.vex)

    def test_stale_database_blocks(self):
        self.metadata["database"] = "Built: 2020-01-01T00:00:00Z"
        self.write("grype-metadata.json", self.metadata)
        with self.assertRaisesRegex(ValueError, "stale"):
            module.assessment(self.root, self.vex)


if __name__ == "__main__":
    unittest.main()
