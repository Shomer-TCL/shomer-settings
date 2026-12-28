#!/usr/bin/env python3
"""Fetch proven primary debug APKs for a fresh cross-app emulator only; never rebuild."""
import hashlib
import io
import json
import os
from pathlib import Path
import re
import urllib.error
import urllib.parse
import urllib.request
import zipfile

API = "https://api.github.com"
OUT = Path("wallpaper-joint-input")
MAX_ARCHIVE = 30 * 1024 * 1024
MAX_APK = 25 * 1024 * 1024


def require(cond, message):
    if not cond:
        raise RuntimeError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


class SecureRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        require(urllib.parse.urlsplit(newurl).scheme == "https", "Non-HTTPS artifact redirect")
        # Authorization was set as an unredirected header; explicitly strip it too.
        redirected = super().redirect_request(req, fp, code, msg, headers, newurl)
        if redirected is not None:
            redirected.remove_header("Authorization")
        return redirected


def api(path, limit=2 * 1024 * 1024, download=False):
    req = urllib.request.Request(API + path, headers={
        "Accept": "application/vnd.github+json", "User-Agent": "ShomerWallpaperJointQA",
        "X-GitHub-Api-Version": "2022-11-28"})
    token = os.environ.get("GH_TOKEN")
    require(token, "Read-only workflow token not available")
    req.add_unredirected_header("Authorization", "Bearer " + token)
    opener = urllib.request.build_opener(SecureRedirect())
    try:
        with opener.open(req, timeout=30) as response:
            data = response.read(limit + 1)
    except urllib.error.HTTPError as exc:
        # Public metadata can be read anonymously when a repository-scoped workflow token
        # cannot inspect the other public repo. Artifact archives still require authorization.
        if not download and exc.code in (403, 404):
            req.remove_header("Authorization")
            with opener.open(req, timeout=30) as response:
                data = response.read(limit + 1)
        else:
            raise RuntimeError(f"GitHub artifact API refused {path} (HTTP {exc.code}); no other credentials or rebuild allowed") from None
    require(len(data) <= limit, "Oversized artifact metadata or archive")
    return data if download else json.loads(data)


def input_for(role):
    prefix = role.upper() + "_"
    run = os.environ.get(prefix + "RUN", "")
    commit = os.environ.get(prefix + "SHA", "").lower()
    artifact = os.environ.get(prefix + "ARTIFACT", "")
    digest = os.environ.get(prefix + "DIGEST", "").lower()
    require(re.fullmatch(r"[1-9][0-9]{0,18}", run) and re.fullmatch(r"[1-9][0-9]{0,18}", artifact),
            f"{role}: invalid run/artifact ID")
    require(re.fullmatch(r"[a-f0-9]{40}", commit) and re.fullmatch(r"[a-f0-9]{64}", digest),
            f"{role}: full SHA and artifact ZIP digest required")
    return int(run), commit, int(artifact), digest


def exact_primary(role, repository):
    run_id, commit, artifact_id, digest = input_for(role)
    require(role != "settings" or commit == os.environ.get("GITHUB_SHA"),
            "Joint Settings checkout differs from exact primary candidate")
    run = api(f"/repos/{repository}/actions/runs/{run_id}")
    require(run.get("id") == run_id and run.get("head_sha") == commit
            and run.get("repository", {}).get("full_name") == repository
            and run.get("head_repository", {}).get("full_name") == repository
            and run.get("path", "").split("@")[0] == ".github/workflows/tests.yml"
            and run.get("event") == "workflow_dispatch"
            and run.get("status") == "completed" and run.get("conclusion") == "success",
            f"{role}: run is not a successful exact primary workflow_dispatch")
    attempt = run.get("run_attempt")
    require(isinstance(attempt, int) and attempt > 0, "Invalid run attempt")
    jobs = api(f"/repos/{repository}/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100").get("jobs", [])
    primary = [j for j in jobs if j.get("name") == "android-tests"]
    require(len(primary) == 1 and primary[0].get("conclusion") == "success"
            and primary[0].get("head_sha") == commit, f"{role}: real primary Android QA did not succeed")
    if role == "settings":
        joint = [j for j in jobs if j.get("name") == "wallpaper-joint"]
        require(len(joint) == 1 and joint[0].get("conclusion") == "skipped",
                "Settings primary run must skip the joint-only job")
    artifact = api(f"/repos/{repository}/actions/artifacts/{artifact_id}")
    name = f"wallpaper-{role}-qa-{run_id}-{attempt}"
    require(artifact.get("id") == artifact_id and artifact.get("name") == name
            and artifact.get("expired") is False
            and artifact.get("workflow_run", {}).get("id") == run_id
            and artifact.get("workflow_run", {}).get("head_sha") == commit
            and artifact.get("digest") == "sha256:" + digest
            and 0 < artifact.get("size_in_bytes", 0) <= MAX_ARCHIVE,
            f"{role}: artifact identity, attempt, size or digest mismatch")
    data = api(f"/repos/{repository}/actions/artifacts/{artifact_id}/zip", MAX_ARCHIVE, download=True)
    require(sha(data) == digest, f"{role}: actual ZIP SHA256 mismatch")
    apk_name = f"{role}-debug.apk"
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        require(sorted(archive.namelist()) == sorted([apk_name, "provenance.json"]), "Unexpected artifact files")
        require(0 < archive.getinfo("provenance.json").file_size <= 4096
                and 0 < archive.getinfo(apk_name).file_size <= MAX_APK, "Oversized or empty fixture")
        proof = json.loads(archive.read("provenance.json"))
        apk = archive.read(apk_name)
    expected = {"repo": repository, "head_sha": commit, "run_id": run_id, "run_attempt": attempt,
                "apk": apk_name, "size": len(apk), "sha256": sha(apk)}
    require(proof == expected, f"{role}: primary fixture manifest mismatch")
    # No extraction path is ever derived from ZIP data.
    (OUT / apk_name).write_bytes(apk)
    return expected | {"artifact_id": artifact_id, "artifact_sha256": digest, "primary_job_id": primary[0]["id"]}


def main():
    require(os.environ.get("GITHUB_REPOSITORY") == "Shomer-TCL/shomer-settings", "Wrong joint repository")
    OUT.mkdir(exist_ok=False)
    proof = {role: exact_primary(role, f"Shomer-TCL/shomer-{role}") for role in ("settings", "launcher")}
    (OUT / "proof.json").write_text(json.dumps(proof, indent=2, sort_keys=True) + "\n")
    print(json.dumps(proof, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
