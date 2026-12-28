#!/usr/bin/env python3
"""Copy existing host proof sources into the disposable Android test variant, not a release/source set."""
import os
from pathlib import Path
import shutil

BRANCH = 'refs/heads/qa/model-pause-android-owned-loopback'
if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('GITHUB_REF') != BRANCH:
    raise SystemExit('Only for the isolated public QA workflow')
src = Path('tools/model-pause-android-qa')
dst = Path('app/src/androidTest/java/com/studiosubtitle/ownedqa')
dst.mkdir()
for p in (Path('tools/model-resume-gate-qa/CheckpointGate.java'),
          Path('tools/model-pause-receipt-qa/PrivateCheckpoint.java'), src/'LiveCapture.java'):
    # Same source body, no conditional HTTP/disk behavior or fake filesystem on Android.
    (dst/p.name).write_bytes(b'package com.studiosubtitle.ownedqa;\n'+p.read_bytes())
for name in ('AndroidOwned.java', 'OwnedPauseTest.java'):
    shutil.copyfile(src/name, dst/name)
# A disposable debug resource permits only literal loopback. No model descriptor, app's
# manifest, default app configuration, platform permission or normal debug build changes.
root=Path('app/src/debug')
manifest=root/'AndroidManifest.xml'
config=root/'res/xml/qa_owned_loopback.xml'
assert not manifest.exists() and not config.exists()
config.parent.mkdir(parents=True, exist_ok=True)
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_owned_loopback"/></manifest>')
config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
