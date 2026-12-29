#!/usr/bin/env python3
"""Closed disposable build preparer: only two exact legacy pins and a debug-only loopback policy."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tarfile

BASE = 'b6009e93abaff7da92f2a2516d141bf0aa34f8dc'
PRIOR = '9d6cc55f5a6ae5ecacbfd0fff032b6e8669f3d3c'
PRIOR_TREE = 'f12e2c1f30cd315858f06af9cb59a43ee6a51e1a'
PRIOR_FILES = tuple(Path('app/src/debug/java/com/studiosubtitle')/name for name in
                    ('OwnedFixtureWorker.java','OwnedFixtureHeaders.java','OwnedFixtureChunks.java','StudioOwnedFixtureController.kt'))
PRIOR_REMOVE = Path('app/src/debug/java/com/studiosubtitle/OwnedFixtureBody.java')
REPO = 'immoazzem/Studio-Subtitle'
REF = 'refs/heads/qa/pipeline-owned-repeat-pause'
JOBS = Path('app/src/main/java/com/studiosubtitle/StudioJobs.kt')
MANIFEST = Path('app/src/debug/AndroidManifest.xml')
CONFIG = Path('app/src/debug/res/xml/qa_pipeline_owned_network.xml')
FACTORY = Path('java/com/studiosubtitle/StudioOwnedFixtureFactory.kt')
SIZE = 4 * 1024 * 1024
NAMES = {'speech': ('whisper-turbo-q8.bin', b'S'), 'vad': ('firered-vad.gguf', b'V')}
PINNED = {
    'speech': 'val speech = Model("whisper-turbo-q8.bin",\n        "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q8_0.bin",\n        874188075, "317eb69c11673c9de1e1f0d459b253999804ec71ac4c23c17ecf5fbe24e259a1")',
    'vad': 'val vad = Model("firered-vad.gguf",\n        "https://huggingface.co/cstr/firered-vad-GGUF/resolve/f965baa5daf11f6dbad5fd10068455666980c717/firered-vad.gguf",\n        2357952, "72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600")',
}
NETWORK = '<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>\n'
DEBUG_MANIFEST = '<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_pipeline_owned_network"/></manifest>\n'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def guard(env):
    required = {'GITHUB_ACTIONS': 'true', 'GITHUB_REPOSITORY': REPO,
                'GITHUB_REF': REF, 'GITHUB_EVENT_NAME': 'push',
                'GITHUB_SERVER_URL': 'https://github.com'}
    require(all(env.get(k) == v for k,v in required.items()), 'Refuse non-exact public QA push')
    event = json.loads(Path(env['GITHUB_EVENT_PATH']).read_text())
    repo = event.get('repository', {})
    require(repo.get('private') is False and repo.get('visibility') == 'public' and
            repo.get('full_name') == REPO and event.get('ref') == REF,
            'Refuse unknown, non-public or non-exact event')


def pinned_record(text, key):
    expected = PINNED[key]
    require(text.count(expected) == 1 and len(re.findall(r'\bval\s+'+key+r'\s*=\s*Model\(', text)) == 1,
            f'Expected exactly one original {key} record')
    return expected


def replacement(key):
    name, byte = NAMES[key]
    return f'val {key} = Model("{name}",\n        "http://127.0.0.1:37371/{key}",\n        {SIZE}, "{hashlib.sha256(byte*SIZE).hexdigest()}")'


def catalog(text):
    m = re.search(r'(?ms)^object StudioModels \{.*?^\}', text)
    require(m is not None, 'Missing production model catalog')
    return m.group(0)


def restore_catalog(text):
    for key in PINNED:
        new = replacement(key)
        require(text.count(new) == 1, f'Expected exactly one rewrite for {key}')
        text = text.replace(new, PINNED[key])
    return text


def rewrite(root, base_jobs):
    target = root/JOBS
    source = target.read_text()
    require(catalog(source) == catalog(base_jobs), 'Production catalog differs from exact base')
    require(not (root/MANIFEST).exists() and not (root/CONFIG).exists(), 'Disposable network policy already exists')
    text = source
    for key in PINNED:
        original = pinned_record(source,key)
        text = text.replace(original,replacement(key))
    require(restore_catalog(text) == source and text.count('http://127.0.0.1:37371/') == 2,
            'Rewrites do not round-trip to input')
    target.write_text(text)
    (root/CONFIG).parent.mkdir(parents=True,exist_ok=True)
    (root/MANIFEST).write_text(DEBUG_MANIFEST)
    (root/CONFIG).write_text(NETWORK)
    print('Disposable debug checkout: exactly 2 legacy pins on dead loopback :37371, loopback-only HTTP policy; no production mutation')


def git(root,*args):
    return subprocess.check_output(['git', '-C', str(root), *args])


def restore_prior(root, target, revision=PRIOR):
    require(git(root,'rev-parse',revision+'^{tree}').decode().strip()==PRIOR_TREE,
            'Prior worker tree differs from reviewed source')
    require((target/MANIFEST).read_text()==DEBUG_MANIFEST and (target/CONFIG).read_text()==NETWORK,
            'Prior worker replacement requires prepared disposable network policy')
    require(catalog(restore_catalog((target/JOBS).read_text()))==catalog(git(root,'show',f'{BASE}:{JOBS}').decode()),
            'Prior worker replacement requires exact two-pin catalog')
    files = {p: git(root,'show',f'{revision}:{p}') for p in PRIOR_FILES}
    require(all((target/p).is_file() and not (target/p).is_symlink() for p in files),
            'Prior worker replacement paths are not fresh regular files')
    require((target/PRIOR_REMOVE).is_file() and not (target/PRIOR_REMOVE).is_symlink(),
            'Candidate-only body must exist before prior worker replacement')
    require(not git(root,'ls-tree',revision,str(PRIOR_REMOVE)),
            'Body actually existed in prior worker tree')
    for path, data in files.items():
        (target/path).write_bytes(data)
        require((target/path).read_bytes()==data, 'Prior worker source copy mismatch')
        print('Prior worker file', path, hashlib.sha256(data).hexdigest())
    (target/PRIOR_REMOVE).unlink()
    print('Removed candidate-only body from prior worker build:',PRIOR_REMOVE)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('destination', type=Path)
    parser.add_argument('--prior-worker', action='store_true')
    args=parser.parse_args()
    guard(os.environ)
    root=Path(__file__).resolve().parents[2]
    ref=git(root,'rev-parse','HEAD').decode().strip()
    require(ref == os.environ['GITHUB_SHA'], 'Checkout is not exact pushed SHA')
    subprocess.run(['git','-C',str(root),'merge-base','--is-ancestor',BASE,ref], check=True)
    require(not git(root,'status','--porcelain','--untracked-files=normal'), 'Checkout is not clean')
    target=args.destination.resolve()
    runner=Path(os.environ['RUNNER_TEMP']).resolve()
    require(target.parent == runner and target.name == 'studio-pipeline-disposable',
            'Expected named disposable runner directory')
    if args.prior_worker:
        require(target.is_dir() and not args.destination.is_symlink(),'Missing disposable checkout')
        restore_prior(root,target)
        return
    require(not target.exists(),'Expected fresh disposable runner directory')
    target.mkdir()
    archive=git(root,'archive','--format=tar',ref)
    with tarfile.open(fileobj=io.BytesIO(archive),mode='r:') as tar:
        tar.extractall(target,filter='data')
    rewrite(target,git(root,'show',f'{BASE}:{JOBS}').decode())
    print('Prepared from SHA',ref)


if __name__ == '__main__':
    main()
