#!/usr/bin/env python3
"""Fail closed outside the single approved public branch and exact unchanged app tree."""
import argparse
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/model-pipeline-owned-qa"))
from preflight import dex_definitions
import adapter_prepare

REF = "refs/heads/qa/private-generation-store"
REPO = "immoazzem/Studio-Subtitle"
APP = "c67ceffde6d6ec1efd71b53e940eca825a5bc9ec"
BASE = "4eb80863da8e219f02e87d5c764098a653136a87"

def git(*args):
    return subprocess.check_output(["git", "-C", str(ROOT), *args], text=True).strip()

def source():
    for key, value in {"GITHUB_ACTIONS": "true", "GITHUB_SERVER_URL": "https://github.com",
                       "GITHUB_REPOSITORY": REPO, "GITHUB_EVENT_NAME": "push", "GITHUB_REF": REF}.items():
        assert os.environ.get(key) == value, key
    e = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    assert e["repository"]["full_name"] == REPO and e["repository"]["visibility"] == "public"
    assert e["repository"]["private"] is False and e["ref"] == REF
    assert e["after"] == os.environ["GITHUB_SHA"] == git("rev-parse", "HEAD")
    assert git("rev-parse", "HEAD:app") == APP
    subprocess.run(["git", "-C", str(ROOT), "merge-base", "--is-ancestor", BASE, "HEAD"], check=True)
    assert not git("status", "--porcelain")
    print("Exact source/app tree unchanged; public QA push only:", APP, flush=True)

def apk(path, test_path):
    adapter_prepare.source()
    adapter_prepare.apk_guard(path)
    with ZipFile(test_path) as z:
        dex_names = [n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex", n)]
        defs = dex_definitions(z, dex_names)
        assert b"Lcom/studiosubtitle/PipelineOwnedJourneyTest;" in defs
        dex = b"".join(z.read(n) for n in dex_names)
        for method in (b"generationRefusesActiveLegacy", b"generationPrePointerKill", b"generationPostPointerKill",
                       b"generationColdStaged", b"generationColdPublished",
                       b"generationSettleExplicitly", b"generationColdSettled"):
            assert method in dex, method
        print("Instrumentation APK: seven private-generation journey method names present", flush=True)

if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("mode", choices=["source", "apk"])
    p.add_argument("paths", nargs="*", type=Path)
    a = p.parse_args()
    source()
    if a.mode == "apk":
        assert len(a.paths) == 2
        apk(*a.paths)
    else:
        assert not a.paths
