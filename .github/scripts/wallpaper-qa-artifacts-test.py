#!/usr/bin/env python3
"""Host-only synthetic tests for exact-run and artifact admission; no network."""
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

spec = importlib.util.spec_from_file_location("fixture_artifacts", Path(__file__).with_name("wallpaper-qa-artifacts.py"))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
SHA = "a" * 40
REPO = "Shomer-TCL/shomer-settings"


def fixture():
    apk = b"synthetic APK bytes"
    manifest = {"repo": REPO, "head_sha": SHA, "run_id": 11, "run_attempt": 2,
                "apk": "settings-debug.apk", "size": len(apk), "sha256": m.sha(apk)}
    def artifact_zip(proof, extra=False):
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as z:
            z.writestr("settings-debug.apk", apk)
            z.writestr("provenance.json", json.dumps(proof))
            if extra:
                z.writestr("../unexpected", "no")
        return out.getvalue()
    data = artifact_zip(manifest)
    run = {"id": 11, "head_sha": SHA, "repository": {"full_name": REPO},
           "head_repository": {"full_name": REPO}, "run_attempt": 2, "path": ".github/workflows/tests.yml",
           "event": "workflow_dispatch", "status": "completed", "conclusion": "success"}
    jobs = {"jobs": [{"name": "android-tests", "id": 12, "head_sha": SHA, "conclusion": "success"},
                     {"name": "wallpaper-joint", "id": 13, "conclusion": "skipped"}]}
    artifact = {"id": 14, "name": "wallpaper-settings-qa-11-2", "expired": False,
                "workflow_run": {"id": 11, "head_sha": SHA}, "digest": "sha256:" + m.sha(data),
                "size_in_bytes": len(data)}
    values = {f"/repos/{REPO}/actions/runs/11": run,
              f"/repos/{REPO}/actions/runs/11/attempts/2/jobs?per_page=100": jobs,
              f"/repos/{REPO}/actions/artifacts/14": artifact,
              f"/repos/{REPO}/actions/artifacts/14/zip": data}
    return values, manifest, artifact_zip


class ArtifactTests(unittest.TestCase):
    def run_case(self, edit=lambda values, proof, zipper: None, valid=False):
        values, proof, zipper = fixture()
        edit(values, proof, zipper)
        artifact = values[f"/repos/{REPO}/actions/artifacts/14"]
        env = {"SETTINGS_RUN": "11", "SETTINGS_SHA": SHA, "SETTINGS_ARTIFACT": "14",
               "SETTINGS_DIGEST": artifact["digest"].removeprefix("sha256:"), "GITHUB_SHA": SHA}
        with tempfile.TemporaryDirectory() as d, patch.dict(os.environ, env), patch.object(m, "OUT", Path(d)), patch.object(m, "api", lambda path, *a, **kw: values[path]):
            if valid:
                self.assertEqual(m.exact_primary("settings", REPO)["sha256"], proof["sha256"])
                self.assertTrue((Path(d) / "settings-debug.apk").is_file())
            else:
                with self.assertRaises(RuntimeError):
                    m.exact_primary("settings", REPO)
                self.assertFalse((Path(d) / "settings-debug.apk").exists())

    def test_exact(self):
        self.run_case(valid=True)

    def test_wrong_head(self):
        self.run_case(lambda v, p, z: v[f"/repos/{REPO}/actions/runs/11"].update(head_sha="b" * 40))

    def test_joint_not_skipped(self):
        self.run_case(lambda v, p, z: v[f"/repos/{REPO}/actions/runs/11/attempts/2/jobs?per_page=100"]["jobs"][1].update(conclusion="success"))

    def test_failed_primary(self):
        self.run_case(lambda v, p, z: v[f"/repos/{REPO}/actions/runs/11/attempts/2/jobs?per_page=100"]["jobs"][0].update(conclusion="failure"))

    def test_wrong_attempt(self):
        self.run_case(lambda v, p, z: v[f"/repos/{REPO}/actions/artifacts/14"].update(name="wallpaper-settings-qa-11-1"))

    def test_zip_digest(self):
        self.run_case(lambda v, p, z: v.update({f"/repos/{REPO}/actions/artifacts/14/zip": b"tampered"}))

    def test_invalid_proof_and_extra_path(self):
        def edit(v,p,z,extra=False):
            p["sha256"] = "0" * 64
            data = z(p,extra)
            v[f"/repos/{REPO}/actions/artifacts/14/zip"] = data
            v[f"/repos/{REPO}/actions/artifacts/14"].update(digest="sha256:" + m.sha(data),size_in_bytes=len(data))
        self.run_case(edit)
        self.run_case(lambda v,p,z: edit(v,p,z,True))


if __name__ == "__main__":
    unittest.main()
