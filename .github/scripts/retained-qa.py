#!/usr/bin/env python3
"""Validate the exact previously tested shared artifact, then extract only named APKs."""
import importlib.util
import os
import re
import zipfile
import io
from pathlib import Path
import subprocess

spec=importlib.util.spec_from_file_location("artifacts", Path(__file__).with_name("wallpaper-qa-artifacts.py"))
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)

def fetch(role):
    repo="Shomer-TCL/shomer-"+role
    run, commit, ident, digest=m.input_for(role)
    parent=m.api(f"/repos/{repo}/actions/runs/{run}")
    m.require(parent["head_sha"]==commit and (parent["status"]=="in_progress" or parent["conclusion"]=="success") and parent["path"].split("@")[0]==".github/workflows/tests.yml","Unqualified primary")
    jobs=m.api(f"/repos/{repo}/actions/runs/{run}/attempts/{parent['run_attempt']}/jobs?per_page=100")["jobs"]
    m.require(any(j["name"]=="build" and j["head_sha"]==commit and j["conclusion"]=="success" for j in jobs),"Immutable build gate missing")
    # Secondary tests may start before the primary native groups complete. This only
    # authorizes running tests; publishing still requires the primary final gate.
    if parent["status"]=="completed" or role=="launcher":
        m.require(any(j["name"]=="android-tests" and j["head_sha"]==commit and j["conclusion"]=="success" for j in jobs),"Primary gate missing")
    art=m.api(f"/repos/{repo}/actions/artifacts/{ident}")
    m.require(art["name"]==f"shared-android-qa-{run}" and art["workflow_run"]["head_sha"]==commit and art["workflow_run"]["id"]==run and art["digest"]=="sha256:"+digest,"Shared artifact provenance mismatch")
    raw=m.api(f"/repos/{repo}/actions/artifacts/{ident}/zip", m.MAX_ARCHIVE, download=True)
    m.require(m.sha(raw)==digest,"Artifact digest mismatch")
    z=zipfile.ZipFile(io.BytesIO(raw))
    m.require(len(z.namelist())==len(set(z.namelist())),"Duplicate artifact entries")
    m.require(z.read("candidate.sha").decode().strip()==commit and z.read("run.id").decode().strip()==str(run),"Wrong candidate")
    checks={}
    for line in z.read("SHA256SUMS").decode().splitlines():
        digest_,name=line.split("  ",1)
        checks[name.removeprefix("./")]=digest_
    for name,digest_ in checks.items():
        m.require(m.sha(z.read(name))==digest_,f"Incorrect {name}")
    release=[name for name in checks if name.startswith("app/build/outputs/apk/release/") and name.endswith(".apk")]
    m.require(len(release)==1,"Exactly one optimized APK required")
    if role=="settings":
        subprocess.run(["git","diff","--exit-code",commit,"HEAD","--","app","nine-core","gradle","build.gradle.kts","settings.gradle.kts","gradle.properties","gradlew","gradlew.bat"],check=True)
    return z,release[0],checks

if os.environ.get("MODE")=="joint":
    import json
    out=Path("wallpaper-joint-input");out.mkdir()
    proof={}
    for role in ("settings","launcher"):
        z,name,_=fetch(role)
        apk=z.read(name)
        (out/f"{role}-debug.apk").write_bytes(apk)
        proof[role]={"sha256":m.sha(apk),"source_file":name}
    (out/"proof.json").write_text(json.dumps(proof))
else:
    z,release,checks=fetch("settings")
    for name in checks:
        if name in ("agent.jar","old-platform-signed.apk") or name.startswith("app/build/outputs/apk/androidTest/"):
            p=Path(name);p.parent.mkdir(parents=True,exist_ok=True);p.write_bytes(z.read(name))
    apk=Path("app/build/outputs/apk/debug/app-debug.apk");apk.parent.mkdir(parents=True,exist_ok=True);apk.write_bytes(z.read(release))
    print("Exact optimized retained APK digest",m.sha(apk.read_bytes()))
