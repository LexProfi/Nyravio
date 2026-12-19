#!/usr/bin/env python3
"""Regression test for package records retained in lower OCI layers."""
import importlib.util
import io
import json
import tarfile
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("oci-layer-inventory.py")
spec = importlib.util.spec_from_file_location("oci_inventory", SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)


def tar_bytes(files):
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w") as archive:
        for name, data in files.items():
            payload = data.encode()
            entry = tarfile.TarInfo(name)
            entry.size = len(payload)
            archive.addfile(entry, io.BytesIO(payload))
    return buffer.getvalue()


def apk(name):
    return f"P:{name}\nV:1.0-r0\nL:GPL-2.0-only\no:{name}\nc:{'a' * 40}\n\n"


class InventoryTest(unittest.TestCase):
    def test_virtual_apk_group_does_not_hide_incomplete_real_package(self):
        virtual = "P:.postgresql-rundeps\nV:20261217.1\n\n"
        self.assertEqual(module.parse_apk((virtual + apk("busybox")).encode()), module.parse_apk(apk("busybox").encode()))
        with self.assertRaisesRegex(ValueError, "incomplete APK package record: busybox"):
            module.parse_apk((virtual + "P:busybox\nV:1.0-r0\n\n").encode())

    def test_replaced_dpkg_package_stays_in_deployment_inventory(self):
        def status(version):
            return ("Package: passwd\nStatus: install ok installed\n"
                    f"Version: {version}\nArchitecture: amd64\n"
                    "Source: shadow (1:4.17.4-2ubuntu3.2)\n\n")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "image.tar"
            layers = [tar_bytes({"var/lib/dpkg/status": status("1:4.17.4-2ubuntu3.1")}),
                      tar_bytes({"var/lib/dpkg/status": status("1:4.17.4-2ubuntu3.2")})]
            with tarfile.open(path, "w") as archive:
                manifest = json.dumps([{"Layers": ["layer1.tar", "layer2.tar"]}]).encode()
                entry = tarfile.TarInfo("manifest.json")
                entry.size = len(manifest)
                archive.addfile(entry, io.BytesIO(manifest))
                for index, blob in enumerate(layers, 1):
                    entry = tarfile.TarInfo(f"layer{index}.tar")
                    entry.size = len(blob)
                    archive.addfile(entry, io.BytesIO(blob))
            result = module.inventory(path, deployment=True)
            packages = {p["version"]: p for p in result["packages"]}
            self.assertFalse(packages["1:4.17.4-2ubuntu3.1"]["final"])
            self.assertTrue(packages["1:4.17.4-2ubuntu3.2"]["final"])
            self.assertEqual(packages["1:4.17.4-2ubuntu3.1"]["source_origin"], "shadow")
            self.assertEqual(packages["1:4.17.4-2ubuntu3.2"]["source_version"], "1:4.17.4-2ubuntu3.2")

    def test_removed_package_stays_in_inventory(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "image.tar"
            layers = [tar_bytes({"lib/apk/db/installed": apk("busybox") + apk("gnupg"),
                                 "opt/java/openjdk/release": 'JAVA_VERSION="21.0.13"\n'}),
                      tar_bytes({"lib/apk/db/installed": apk("busybox"),
                                 "usr/bin/.wh.gnupg": ""})]
            with tarfile.open(path, "w") as archive:
                manifest = json.dumps([{"Layers": ["layer1.tar", "layer2.tar"]}]).encode()
                entry = tarfile.TarInfo("manifest.json")
                entry.size = len(manifest)
                archive.addfile(entry, io.BytesIO(manifest))
                for index, blob in enumerate(layers, 1):
                    entry = tarfile.TarInfo(f"layer{index}.tar")
                    entry.size = len(blob)
                    archive.addfile(entry, io.BytesIO(blob))
            result = module.inventory(path)
            self.assertEqual(len(result["layers"]), 2)
            self.assertEqual(result["layers"][1]["whiteouts"], 1)
            packages = {p["name"]: p for p in result["packages"]}
            self.assertTrue(packages["busybox"]["final"])
            self.assertFalse(packages["gnupg"]["final"])
            self.assertEqual(packages["gnupg"]["layers"], [1])


if __name__ == "__main__":
    unittest.main()
