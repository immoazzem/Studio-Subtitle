#!/usr/bin/env python3
"""Scope checks and real APK class/pin exclusions before any isolated emulator execution."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import re
import tempfile
from zipfile import ZipFile

from prepare import BASE,PRIOR,PRIOR_FILES,PRIOR_REMOVE,JOBS,FACTORY,CONFIG,MANIFEST,PINNED,guard,catalog,git,require,all_model_needles
import os

ROOT = Path(__file__).resolve().parents[2]
JAVA = 'java/com/studiosubtitle/'
MAIN = 'app/src/main/'+JAVA
DEBUG = 'app/src/debug/'+JAVA
RELEASE = 'app/src/release/'+JAVA
MAIN_GATE = MAIN+'ExclusiveTransferSlot.java'
PUBLICATION_CLASS = DEBUG+'OwnedFixturePublication.java'
ANDROID_TEST = 'app/src/androidTest/'+JAVA+'PipelineOwnedJourneyTest.kt'
ALLOWED = {str(p) for p in PRIOR_FILES}|{str(PRIOR_REMOVE),ANDROID_TEST}
REQUIRED = {MAIN_GATE,PUBLICATION_CLASS,ANDROID_TEST,DEBUG+'StudioOwnedFixtureController.kt',DEBUG+'StudioOwnedFixtureFactory.kt'}
PIN = b'6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b'
FIXTURE_URL = b'http://127.0.0.1:37372/model'
DEAD_URL = b'http://127.0.0.1:37371/'
DEBUG_ONLY = [b'Lcom/studiosubtitle/'+n for n in (b'OwnedFixtureWorker', b'OwnedFixtureChunks', b'OwnedFixtureHeaders', b'StudioOwnedFixtureController')]
BODY_DESC = b'Lcom/studiosubtitle/OwnedFixtureBody;'
FACTORY_DESC = b'Lcom/studiosubtitle/StudioOwnedFixtureFactory;'
DEBUG_LABELS = [b'Local QA model selected', b'Receiving QA model', b'Paused QA model', b'Verified QA model', b'QA transfer held', b'studio_owned_fixture_qa']
PUBLICATION_DESC=b'Lcom/studiosubtitle/OwnedFixturePublication;'
PUBLICATION_LABELS=[
    b'studio-owned-publication-fixture-v1',b'synthetic-slot.bin',
    b'holdBeforeRename',b'Publish QA fixture',b'Settle QA fixture',
    b'QA fixture published; owner held',b'QA fixture settled',b'QA candidate staged',
]
TRACE_DESC=b'Lcom/studiosubtitle/OwnedFixturePublication$Trace;'
TRACE_LABELS=[TRACE_DESC,b'OwnedPubDiag',b'CLOSE_CANDIDATE',b'REOPEN_SQL']
RELEASE_FACTORY_SHA = 'ffcae93197b5f41dd10b8c890a1f7d18e99bd4201213cf29e29ac0914691bed1'


def release_factory_guard(content):
    require(hashlib.sha256(content).hexdigest()==RELEASE_FACTORY_SHA,
            'Release implementation differs from reviewed null-provider, inline pass-through stub')


def validate_app_diff(changed):
    names=set()
    for item in changed:
        status,path=item.split('\t')
        require(path in ALLOWED and status==('A' if path==PUBLICATION_CLASS else 'M'),
                'Unexpected app source modification: '+item)
        names.add(path)
    require(REQUIRED<=names,'Missing required app source changes: '+str(sorted(REQUIRED-names)))


def source_guard(root):
    guard(os.environ)
    ref=git(root,'rev-parse','HEAD').decode().strip()
    require(ref==os.environ['GITHUB_SHA'],'Unexpected checkout SHA')
    subprocess.run(['git','-C',str(root),'merge-base','--is-ancestor',BASE,ref],check=True)
    require(not git(root,'status','--porcelain','--untracked-files=normal'),'Unclean checkout')
    changed=git(root,'diff','--name-status','--no-renames',BASE,ref,'--','app').decode().splitlines()
    validate_app_diff(changed)
    old=git(root,'show',f'{BASE}:{MAIN_GATE}').decode()
    current=(root/MAIN_GATE).read_text()
    # The main code may only gain a narrow, neutral callback-under-lease helper.
    # Every prior source line, particularly release's exact terminal check, stays intact.
    import difflib
    changes=list(difflib.unified_diff(old.splitlines(),current.splitlines(),n=3))
    additions=[line[1:] for line in changes if line.startswith('+') and not line.startswith('+++')]
    removals=[line[1:] for line in changes if line.startswith('-') and not line.startswith('---')]
    require(not removals and 0<len(additions)<=45 and 'withOwnedWriter' in '\n'.join(additions),
            'Unexpected change outside additive neutral owner helper')
    require(not any(token.decode() in current for token in PUBLICATION_LABELS+[PUBLICATION_DESC]),
            'Synthetic slot data leaked into main guard')
    print('Main gate additive helper only; original release/terminal code preserved')
    for line in changes: print(line)
    # Verify the changed debug sources cannot add a second network origin.
    # The only live fixed URL is the prior tiny localhost HTTP fixture.
    for row in changed:
        _,name=row.split('\t')
        if name.startswith(DEBUG):
            source=(root/name).read_text()
            for url in re.findall(r'https?://[^"\s]+', source):
                require(url==FIXTURE_URL.decode(),'Unexpected debug source URL: '+name)
    require(catalog((root/JOBS).read_text())==catalog(git(root,'show',f'{BASE}:{JOBS}').decode()),'Production catalog must exactly match original base')
    require(not (root/MANIFEST).exists() and not (root/CONFIG).exists(),'Disposable debug network policy in ordinary source')
    release_factory_guard((root/'app/src/release'/FACTORY).read_bytes())
    print('Exact QA ref/source inventory verified; catalog unchanged:',ref)
    for line in changed: print(line)


def dex_definitions(apk,dex_names):
    tools=sorted((Path(os.environ['ANDROID_HOME'])/'build-tools').glob('*/dexdump'))
    require(tools,'Android SDK dexdump unavailable')
    dexdump=tools[-1]
    definitions=set()
    with tempfile.TemporaryDirectory() as tmp:
        for name in dex_names:
            p=Path(tmp)/name
            p.write_bytes(apk.read(name))
            require(p.read_bytes()[:4]==b'dex\n','Invalid DEX file')
            with subprocess.Popen([str(dexdump),str(p)],stdout=subprocess.PIPE,stderr=subprocess.PIPE) as proc:
                for line in proc.stdout:
                    m=re.search(rb"Class descriptor\s*:\s*'([^']+)'",line)
                    if m: definitions.add(m.group(1))
                errors=proc.stderr.read()
                require(proc.wait()==0,'dexdump failed: '+errors.decode(errors='replace'))
    require(definitions,'dexdump found no class definitions')
    return definitions


def dex_guard(path,variant):
    with ZipFile(path) as apk:
        names = apk.namelist()
        dex_names = [name for name in names if re.fullmatch(r'classes(?:[0-9]+)?\.dex',name)]
        dex = b''.join(apk.read(name) for name in dex_names)
        definitions = dex_definitions(apk,dex_names)
        require(dex and FACTORY_DESC in definitions, f'{variant}: missing actual factory class')
        owned_defs = [n+b';' in definitions for n in DEBUG_ONLY]
        if variant=='release':
            require(not any(owned_defs) and PUBLICATION_DESC not in definitions and not any(needle in dex for needle in DEBUG_ONLY+DEBUG_LABELS+PUBLICATION_LABELS+TRACE_LABELS+[PUBLICATION_DESC,BODY_DESC,PIN,FIXTURE_URL,DEAD_URL]), 'Fixture classes, publication data or local fixture pins in actual release DEX')
        elif variant=='debug':
            require(all(owned_defs) and FIXTURE_URL in dex and PIN in dex and DEAD_URL not in dex,
                    'Ordinary debug APK lacks owned classes/pin or has disposable legacy pin')
        elif variant in ('baseline','candidate','no-trace'):
            require(all(owned_defs) and FIXTURE_URL in dex and PIN in dex and DEAD_URL in dex,
                    'Candidate missing debug classes/local pins')
        require((BODY_DESC in definitions)==(variant in ('debug','baseline','candidate','no-trace')),
                'Unexpected candidate-only body class disposition')
        if variant in ('candidate','debug','no-trace'):
            require(PUBLICATION_DESC in definitions and all(n in dex for n in PUBLICATION_LABELS),
                    'Publication implementation/controls missing from actual debug DEX')
        elif variant=='baseline':
            require(PUBLICATION_DESC not in definitions and not any(n in dex for n in PUBLICATION_LABELS+[PUBLICATION_DESC]),
                    'Publication code leaked into genuine prior APK')
        if variant in ('candidate','debug'):
            require(TRACE_DESC in definitions and all(n in dex for n in TRACE_LABELS),
                    'Diagnostic class or phase vocabulary missing from actual debug DEX')
        else:
            require(TRACE_DESC not in definitions and not any(n in dex for n in TRACE_LABELS),
                    'Diagnostic leaked into exact old publisher or ordinary release')
        if variant in ('release','debug'):
            require('res/xml/qa_pipeline_owned_network.xml' not in names, 'Disposable cleartext policy leaked into ordinary APK')
            for url in all_model_needles(ROOT):
                require(url in dex, 'Original model URL absent from ordinary APK')
        else:
            require('res/xml/qa_pipeline_owned_network.xml' in names,'Isolated network policy absent')
            for url in all_model_needles(ROOT):
                require(url not in dex,'Real model URL literal or compiled prefix present in disposable build')
    print(f'{variant}: APK checked directly ({len(dex)} DEX bytes, {len(definitions)} class definitions); factory, exact source URL disposition and fixture isolation verified')


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('mode',choices=['source','release','debug','baseline','candidate','no-trace'])
    parser.add_argument('apk',type=Path,nargs='?')
    args=parser.parse_args()
    if args.mode=='source': source_guard(ROOT)
    else: dex_guard(args.apk,args.mode)


if __name__=='__main__': main()
