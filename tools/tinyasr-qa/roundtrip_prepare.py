#!/usr/bin/env python3
"""Exact production-tree verification and fresh disposable model-origin overlay."""
from pathlib import Path
from zipfile import ZipFile
import json
import os
import re
import subprocess
import sys
import tarfile

ROOT=Path(__file__).resolve().parents[2]
MAIN=Path("app/src/main/java/com/studiosubtitle")
TINY=MAIN/"StudioTinyAsrModels.kt"
REF="refs/heads/qa/tinyasr-download-backup-roundtrip"
REPO="immoazzem/Studio-Subtitle"
BASE="43f42f33275a92c15dd73e495cbd23dfba8b9b63"
APP="b7080decb47428da3ac9eac8d48ae784c11923ae"
PINNED="https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
LIVE="http://127.0.0.1:37371/models/"
BLOCKED="http://127.0.0.1:37371/blocked/"
ORIGIN=re.compile(r'https://(?:huggingface\.co|raw\.githubusercontent\.com)/')
COUNTS={MAIN/name:count for name,count in (
    ("StudioTinyAsrModels.kt",1),("StudioJobs.kt",5),("StudioPresets.kt",4),
    ("StudioClassicSileroAssets.kt",1),("StudioClassicCt2.kt",1),("StudioTranslationModel.kt",1))}
NETWORK='<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>\n'
MANIFEST='<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_tinyasr_network"><activity android:name=".QaTinyAsrSafActivity" android:exported="false"/></application></manifest>\n'
ASSETS=("ja.tzf.gz","silero_vad.onnx.gz","ja.tzf","silero_vad.onnx")
PIN_TEXT=(
    'StudioModels.Model("ja.tzf.gz", base + "ja.tzf.gz", 38_764_152L,',
    'StudioModels.Model("silero_vad.onnx.gz", base + "silero_vad.onnx.gz", 1_936_861L,',
    'a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7',
    '4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13',
    'const val japaneseRawBytes = 43_302_166L',
    'const val vadRawBytes = 2_204_103L',
    'a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8',
    'f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31',
)

def git(*args):
    return subprocess.check_output(["git","-C",str(ROOT),*args],text=True).strip()

def guard():
    required={"GITHUB_ACTIONS":"true","GITHUB_EVENT_NAME":"push","GITHUB_REPOSITORY":REPO,
              "GITHUB_SERVER_URL":"https://github.com","GITHUB_REF":REF}
    assert all(os.environ.get(k)==v for k,v in required.items()),"Refuse non-exact public QA job"
    event=json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    assert event["repository"]["full_name"]==REPO and event["repository"]["private"] is False
    assert event["repository"]["visibility"]=="public" and event["ref"]==REF
    assert git("rev-parse","HEAD")==event["after"]==os.environ["GITHUB_SHA"]
    assert git("rev-parse","HEAD:app")==APP,"original app source tree changed"
    assert not git("status","--porcelain")
    subprocess.run(["git","-C",str(ROOT),"merge-base","--is-ancestor",BASE,"HEAD"],check=True)
    print("Isolated QA source tree and unchanged entire app tree verified:",APP,flush=True)

def model_sources(root):
    return {p.relative_to(root):raw for p in sorted((root/MAIN).glob("*.kt"))
            if ORIGIN.search(raw:=p.read_text())}

def model_overlay(files):
    assert set(files)==set(COUNTS)
    for p,n in COUNTS.items():assert len(ORIGIN.findall(files[p]))==n,p
    original=files[TINY]
    assert original.count(PINNED)==1 and all(original.count(v)==1 for v in PIN_TEXT)
    changed={p:(s.replace(PINNED,LIVE) if p==TINY else ORIGIN.sub(BLOCKED,s)) for p,s in files.items()}
    assert not any(ORIGIN.search(s) for s in changed.values())
    return changed

def prepare(target):
    guard()
    tmp=Path(os.environ["RUNNER_TEMP"]).resolve()
    assert target.resolve()==tmp/"studio-tinyasr-roundtrip" and not target.exists()
    target.mkdir()
    archive=subprocess.check_output(["git","-C",str(ROOT),"archive","--format=tar","HEAD"])
    import io
    with tarfile.open(fileobj=io.BytesIO(archive)) as tf:tf.extractall(target,filter="data")
    for p,s in model_overlay(model_sources(target)).items():(target/p).write_text(s)
    q=target/"tools/tinyasr-qa"
    paths={
        "app/src/debug/AndroidManifest.xml":MANIFEST,
        "app/src/debug/res/xml/qa_tinyasr_network.xml":NETWORK,
        "app/src/debug/java/com/studiosubtitle/QaTinyAsrSafActivity.kt":(q/"QaTinyAsrSafActivity.kt").read_text(),
        "app/src/androidTest/java/com/studiosubtitle/TinyAsrDownloadBackupJourneyTest.kt":(q/"TinyAsrDownloadBackupJourneyTest.kt").read_text(),
    }
    for name,content in paths.items():
        p=target/name
        assert not p.exists()
        p.parent.mkdir(parents=True,exist_ok=True);p.write_text(content)
    print("Disposable debug overlay: official two exact asset pins routed only to local 37371; all other model origins blocked; real SAF helper only.",flush=True)

def verify_apk(app,tests):
    guard()
    for path in (app,tests):
        with ZipFile(path) as z:
            names=z.namelist()
            assert not any(n.rsplit("/",1)[-1] in ASSETS for n in names)
            dex=b"".join(z.read(n) for n in names if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n))
            assert dex
            # Real catalog origin disabled in disposable main and no large model assets.
            assert b"https://huggingface.co/" not in dex and b"https://raw.githubusercontent.com/" not in dex
            if path==app:
                assert LIVE.encode() in dex and BLOCKED.encode() in dex
                assert b"Lcom/studiosubtitle/QaTinyAsrSafActivity;" in dex
                assert "res/xml/qa_tinyasr_network.xml" in names
                assert [n for n in names if n.endswith("/libstudiosubtitle_tinyasr.so")]==["lib/x86_64/libstudiosubtitle_tinyasr.so"]
            else:assert b"Lcom/studiosubtitle/TinyAsrDownloadBackupJourneyTest;" in dex
    print("Temporary APKs: fixed loopback catalog, actual x86_64 bridge, test and real SAF helper, no compressed or raw model assets.",flush=True)

if __name__=="__main__":
    if sys.argv[1:]==["source"]:guard()
    elif len(sys.argv)==3 and sys.argv[1]=="build":prepare(Path(sys.argv[2]))
    elif len(sys.argv)==4 and sys.argv[1]=="apk":verify_apk(Path(sys.argv[2]),Path(sys.argv[3]))
    else:raise SystemExit("source, build <runner-temp>/studio-tinyasr-roundtrip, apk <app> <tests>")
