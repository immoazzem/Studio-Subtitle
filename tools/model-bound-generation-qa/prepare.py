"""Overlay proof-only classes into a disposable androidTest checkout. No installed app changes."""
import os
from pathlib import Path
import shutil
if os.getenv('GITHUB_ACTIONS')!='true' or os.getenv('GITHUB_REF')!='refs/heads/qa/model-owned-generation-checkpoint':
    raise SystemExit("Isolated public QA only")
target=Path('app/src/androidTest/java/com/studiosubtitle')
for p in map(Path,['tools/model-resume-gate-qa/CheckpointGate.java','tools/model-pause-receipt-qa/PrivateCheckpoint.java','tools/model-pause-android-qa/LiveCapture.java']):
    dst=target/p.name
    with dst.open('xb') as out:out.write(b'package com.studiosubtitle;\n'+p.read_bytes())
for s in ['BoundStream','BoundDevice','BoundPauseJourney']:
    dst=target/(s+'.java')
    with dst.open('xb') as out:out.write((Path('tools/model-bound-generation-qa')/dst.name).read_bytes())
