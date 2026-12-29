#!/usr/bin/env python3
"""Prepare only a disposable host-owned checkout; no actual app files changed."""
import argparse,io,json,os,sys,tarfile,subprocess,shutil
from pathlib import Path
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"tools/model-pipeline-owned-qa"))
import prepare as prev
BASE="069a85dddc51813effc723a8c80922f9159614f7"
REF="refs/heads/qa/linkfree-xattr-publication-feasibility"

def guard():
    expected={"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":"immoazzem/Studio-Subtitle","GITHUB_REF":REF,"GITHUB_EVENT_NAME":"push","GITHUB_SERVER_URL":"https://github.com"}
    assert all(os.environ.get(k)==v for k,v in expected.items())
    e=json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text()); r=e["repository"]
    assert e["ref"]==REF and r["private"] is False and r["visibility"]=="public" and r["full_name"]==expected["GITHUB_REPOSITORY"]
    ref=prev.git(ROOT,"rev-parse","HEAD").decode().strip()
    assert ref==os.environ["GITHUB_SHA"]
    subprocess.run(["git","-C",str(ROOT),"merge-base","--is-ancestor",BASE,ref],check=True)
    assert not prev.git(ROOT,"status","--porcelain","--untracked-files=normal")
    subprocess.run(["git","-C",str(ROOT),"diff","--exit-code",BASE,ref,"--","app"],check=True)
    print("Tracked app source, including all routing/catalog/release/permissions: byte-for-byte unchanged",flush=True)
    return ref

def main():
    ref=guard()
    target=Path(os.environ["RUNNER_TEMP"])/"studio-linkfree"
    assert not target.exists()
    target.mkdir()
    with tarfile.open(fileobj=io.BytesIO(prev.git(ROOT,"archive","--format=tar",ref)),mode="r:") as tar:tar.extractall(target,filter="data")
    prev.rewrite(target,prev.git(ROOT,"show",f"{prev.BASE}:{prev.JOBS}").decode())
    prev.disable_extra_origins(ROOT,target)
    into=target/"app/src/androidTest/java/com/studiosubtitle"
    for n in ("LinkFreeGate.java","LinkFreeJourney.java"):
        src=ROOT/"tools/model-linkfree-qa"/n
        assert not (into/n).exists()
        shutil.copyfile(src,into/n)
        assert src.read_bytes()==(into/n).read_bytes()
    print("Exactly two test-only sources copied into disposable Android test build; no app source changes beyond existing QA network isolation",flush=True)
if __name__=="__main__": main()
