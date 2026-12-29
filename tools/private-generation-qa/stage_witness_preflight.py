#!/usr/bin/env python3
"""Keep original retirement APK guard; verify extra bounded diagnostic literals."""
import re,sys
from zipfile import ZipFile
import retirement_preflight as previous
from stage_witness_prepare import REF
BASE="00bd3bb979c110bbeab4b4be0f52a56bffe3f01f"

def source():
    previous.BASE=BASE
    previous.REF=REF
    return previous.source()

def data(path):
    with ZipFile(path) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        return b"".join(z.read(n) for n in names)

def apk(app,test):
    previous.apk(app,test)
    app_bytes=data(app);test_bytes=data(test)
    assert all(s in app_bytes for s in (b"OwnedPubDiag",b"PUB_LINK_BEGIN",b"PUB_LINK_CREATED",b"PUB_LINK_DENIED",b"PUB_LINK_FAILED",b"PUB_FAILED",b"PUB_STAGE_SYNCED",b"PUB_WAIT_BEGIN"))
    assert all(s in test_bytes for s in (b"QaPipelineStage",b"PANEL_PRESENT ",b"generationPrePointerKill"))
    print("DEX verified original Android Publish test and bounded stage diagnostics",flush=True)

if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
