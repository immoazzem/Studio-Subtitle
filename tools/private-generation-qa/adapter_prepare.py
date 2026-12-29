#!/usr/bin/env python3
"""Exact, disposable debug Pipeline overlay for the cooperative generation QA.
Tracked app tree stays pinned. All real downloadable model origins are blocked;
only the tiny pre-existing fixed loopback fixture can speak HTTP.
"""
import argparse
import io
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile
from zipfile import ZipFile

QA=Path(__file__).resolve().parent
ROOT=QA.parents[1]
sys.path.insert(0,str(ROOT/'tools/model-pipeline-owned-qa'))
import prepare as previous
import preflight as apkcheck

REF='refs/heads/qa/private-generation-store'
TREE='c67ceffde6d6ec1efd71b53e940eca825a5bc9ec'
DEBUG=Path('app/src/debug/java/com/studiosubtitle')
TESTS=Path('app/src/androidTest/java/com/studiosubtitle')
FILES={
    'adapter_OwnedFixturePublication.java':DEBUG/'OwnedFixturePublication.java',
    'PrivateGenerations.java':DEBUG/'PrivateGenerations.java',
    'LegacyInput.java':DEBUG/'LegacyInput.java',
    'LegacyAndroid.java':DEBUG/'LegacyAndroid.java',
    'PipelineOwnedJourneyTest.kt':TESTS/'PipelineOwnedJourneyTest.kt',
}

def source():
    previous.REF=REF
    previous.guard(os.environ)
    ref=previous.git(ROOT,'rev-parse','HEAD').decode().strip()
    previous.require(ref==os.environ['GITHUB_SHA'],'Checkout SHA mismatch')
    event=json.loads(Path(os.environ['GITHUB_EVENT_PATH']).read_text())
    previous.require(event.get('after')==ref,'Event head SHA mismatch')
    previous.require(previous.git(ROOT,'rev-parse','HEAD:app').decode().strip()==TREE,'App tree changed')
    previous.require(not previous.git(ROOT,'status','--porcelain','--untracked-files=normal'),'Dirty checkout')
    previous.BASE=ref  # exact pinned tree; no stale historical refs needed
    return ref

def prepare(target,ref):
    target=target.resolve()
    runner=Path(os.environ['RUNNER_TEMP']).resolve()
    previous.require(target.parent==runner and target.name=='studio-pipeline-disposable' and not target.exists(),
                     'Expected a fresh runner-owned disposable directory')
    target.mkdir()
    archive=previous.git(ROOT,'archive','--format=tar',ref)
    with tarfile.open(fileobj=io.BytesIO(archive),mode='r:') as tf:
        tf.extractall(target,filter='data')
    previous.rewrite(target,previous.git(ROOT,'show',f'{ref}:{previous.JOBS}').decode())
    previous.disable_extra_origins(ROOT,target)
    for name,relative in FILES.items():
        src=QA/name; dest=target/relative
        previous.require(src.is_file() and not src.is_symlink(),'Missing exact QA overlay: '+name)
        if name in ('adapter_OwnedFixturePublication.java','PipelineOwnedJourneyTest.kt'):
            previous.require(dest.is_file() and not dest.is_symlink(),'Expected existing overlay target')
        else:
            previous.require(not dest.exists(),'New QA class unexpectedly exists')
        data=src.read_bytes()
        # Overlay classes may not introduce model origins or any other network peer.
        if name.endswith('.java'):
            previous.require(not re.search(rb'https?://',data),'Overlay Java introduced a URL')
        dest.write_bytes(data)
        previous.require(dest.read_bytes()==data,'Overlay write mismatch')
        print('Disposable QA overlay only:',relative.as_posix(),flush=True)
    print('Tracked app tree unchanged; exact root ref',ref,flush=True)

def apk_guard(path):
    with ZipFile(path) as apk:
        files=apk.namelist()
        names=[n for n in files if re.fullmatch(r'classes(?:[0-9]+)?\.dex',n)]
        data=b''.join(apk.read(n) for n in names)
        definitions=apkcheck.dex_definitions(apk,names)
        for name in ('PrivateGenerations','LegacyInput','LegacyAndroid','OwnedFixturePublication',
                     'OwnedFixtureWorker','OwnedFixtureChunks','StudioOwnedFixtureController','StudioOwnedFixtureFactory'):
            previous.require(('Lcom/studiosubtitle/'+name+';').encode() in definitions,'Missing QA definition: '+name)
        for needle in previous.all_model_needles(ROOT):
            previous.require(needle not in data,'Real model origin retained in disposable APK')
        previous.require(apkcheck.FIXTURE_URL in data and apkcheck.DEAD_URL in data and
                         'res/xml/qa_pipeline_owned_network.xml' in files,'Expected fixture-only network policy absent')
        print('Actual disposable APK: generation/legacy adapter and real Pipeline classes verified,',
              len(definitions),'DEX definitions, no real model URL prefix',flush=True)

def main():
    p=argparse.ArgumentParser()
    p.add_argument('destination',type=Path,nargs='?')
    p.add_argument('--apk',type=Path)
    a=p.parse_args()
    previous.require((a.destination is None)!=(a.apk is None),'Choose exactly one mode')
    ref=source()
    if a.apk is not None: apk_guard(a.apk)
    else: prepare(a.destination,ref)

if __name__=='__main__': main()
