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

BASE = '2c09db3c1e79124cb847d8c8d95d739c0813017c'
PRIOR = BASE
PRIOR_TREE = 'ad7ed36a517b935d859c33b15b5bbb658b2f60da'
PRIOR_FILES = tuple(Path('app/src/debug/java/com/studiosubtitle')/name for name in
                    ('OwnedFixtureWorker.java','OwnedFixtureChunks.java','StudioOwnedFixtureController.kt',
                     'StudioOwnedFixtureFactory.kt')) + (
                         Path('app/src/main/java/com/studiosubtitle/ExclusiveTransferSlot.java'),)
PRIOR_REMOVE = Path('app/src/debug/java/com/studiosubtitle/OwnedFixturePublication.java')
NO_TRACE_REV = '11b758b1571cb52264666476f99b19c80f1f85ff'
NO_TRACE_TREE = '8699434847697d8a301dd31c294510596336ea6f'
NO_TRACE_FILES = tuple(Path('app/src/debug/java/com/studiosubtitle')/name for name in
                       ('OwnedFixturePublication.java','OwnedFixtureWorker.java','StudioOwnedFixtureController.kt'))
REPO = 'immoazzem/Studio-Subtitle'
REF = 'refs/heads/qa/pipeline-publish-phase-witness'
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
# Every known downloadable JVM model origin at this exact prior tree is disabled in
# the disposable APK. Retain the two historical default test pins; replace every
# remaining fixed remote URL prefix without changing the pin, name, or size.
MODEL_SOURCE_COUNTS = {
    Path('app/src/main/java/com/studiosubtitle')/name:count for name,count in (
      ('StudioJobs.kt',3),('StudioPresets.kt',4),('StudioClassicBundleContract.kt',1),
      ('StudioClassicCt2.kt',1),('StudioTranslationModel.kt',1),
      ('StudioClassicSileroAssets.kt',1),('StudioStableSileroAssets.kt',1))
}
REAL_URL = re.compile(r'https://(?:huggingface\.co|raw\.githubusercontent\.com)/[^"\s]+')
SAFETY_URL='http://127.0.0.1:37371/blocked/'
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


def disabled_source(root, path):
    source=git(root,'show',f'{BASE}:{path}').decode()
    if path==JOBS:
        for key in PINNED:
            source=source.replace(pinned_record(source,key),replacement(key))
    urls=REAL_URL.findall(source)
    require(len(urls)==MODEL_SOURCE_COUNTS[path], f'Unexpected additional origin count: {path}')
    result=REAL_URL.sub(lambda m: SAFETY_URL+m.group().split('//',1)[1],source)
    return source,result,urls


def disable_extra_origins(root,target):
    planned={p:disabled_source(root,p) for p in MODEL_SOURCE_COUNTS}
    for path,(source,_,_) in planned.items():
        require((target/path).is_file() and not (target/path).is_symlink() and
                (target/path).read_text()==source, f'Expected exact prior origin source: {path}')
    all_urls=[]
    for path,(_,result,urls) in planned.items():
        (target/path).write_text(result)
        all_urls.extend(urls)
    require(len(all_urls)==12,'Unexpected URL inventory')
    print('Disposable checkout disabled all 12 additional fixed JVM model URL literals/prefixes')
    return all_urls


def all_model_needles(root):
    # Template substitutions are compiled into separate DEX strings. Compare the
    # literal portion preceding the first '$', not a reconstructed runtime URL.
    urls=[u for p in MODEL_SOURCE_COUNTS for u in disabled_source(root,p)[2]]
    urls += [record.split('"')[3] for record in PINNED.values()]
    return {u.split('$')[0].encode() for u in urls}


def restore_prior(root, target, revision=PRIOR):
    require(git(root,'rev-parse',revision+'^{tree}').decode().strip()==PRIOR_TREE,
            'Prior worker tree differs from reviewed source')
    require((target/MANIFEST).read_text()==DEBUG_MANIFEST and (target/CONFIG).read_text()==NETWORK,
            'Prior worker replacement requires prepared disposable network policy')
    for path in MODEL_SOURCE_COUNTS:
        require((target/path).read_text()==disabled_source(root,path)[1],
                'Prior worker replacement requires all non-fixture origins disabled')
    files = {p: git(root,'show',f'{revision}:{p}') for p in PRIOR_FILES}
    require(all((target/p).is_file() and not (target/p).is_symlink() for p in files),
            'Prior worker replacement paths are not fresh regular files')
    require((target/PRIOR_REMOVE).is_file() and not (target/PRIOR_REMOVE).is_symlink(),
            'Candidate-only publication helper must exist before prior worker replacement')
    require(not git(root,'ls-tree',revision,str(PRIOR_REMOVE)),
            'Publication helper already existed in prior worker tree')
    for path, data in files.items():
        (target/path).write_bytes(data)
        require((target/path).read_bytes()==data, 'Prior worker source copy mismatch')
        print('Prior worker file', path, hashlib.sha256(data).hexdigest())
    (target/PRIOR_REMOVE).unlink()
    print('Removed candidate-only publication helper from prior worker build:',PRIOR_REMOVE)

def restore_no_trace(root, target, revision=NO_TRACE_REV):
    # Build the exact publisher that failed on Android, not a made-up missing action.
    # Instrumentation is intentionally held identical. The three known disposable
    # substitutions below mean network policy and blocked model URLs also remain identical.
    require(git(root,'rev-parse',revision+'^{tree}').decode().strip()==NO_TRACE_TREE,
            'Previous failing publisher tree mismatch')
    require((target/MANIFEST).read_text()==DEBUG_MANIFEST and (target/CONFIG).read_text()==NETWORK,
            'Expected disposable loopback policy')
    for path in MODEL_SOURCE_COUNTS:
        require((target/path).read_text()==disabled_source(root,path)[1],
                'Expected all remote model origins disabled')
    changed=set(git(root,'diff','--name-only',revision,'HEAD','--',
                    'app/src/debug','app/src/main','app/src/release').decode().splitlines())
    require(changed==set(map(str,NO_TRACE_FILES)), 'Previous publisher differs outside three debug trace sources')
    originals={p:git(root,'show',f'{revision}:{p}') for p in NO_TRACE_FILES}
    for p in originals:
        require((target/p).is_file() and not (target/p).is_symlink() and
                (target/p).read_bytes()==git(root,'show',f'HEAD:{p}'),
                'Displaced candidate publisher source changed: '+str(p))
    for p,b in originals.items():
        (target/p).write_bytes(b)
        require((target/p).read_bytes()==b, 'Prior no-trace source copy mismatch')
    print('Exact prior failing publisher restored:',revision,'app fixture differs only by three debug sources; same test APK')

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('destination', type=Path)
    variants=parser.add_mutually_exclusive_group()
    variants.add_argument('--prior-worker', action='store_true')
    variants.add_argument('--prior-publisher', action='store_true')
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
    if args.prior_worker or args.prior_publisher:
        require(target.is_dir() and not args.destination.is_symlink(),'Missing disposable checkout')
        (restore_no_trace if args.prior_publisher else restore_prior)(root,target)
        return
    require(not target.exists(),'Expected fresh disposable runner directory')
    target.mkdir()
    archive=git(root,'archive','--format=tar',ref)
    with tarfile.open(fileobj=io.BytesIO(archive),mode='r:') as tar:
        tar.extractall(target,filter='data')
    rewrite(target,git(root,'show',f'{BASE}:{JOBS}').decode())
    disable_extra_origins(root,target)
    print('Prepared from SHA',ref)


if __name__ == '__main__':
    main()
