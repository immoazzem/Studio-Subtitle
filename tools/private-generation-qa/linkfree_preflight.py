#!/usr/bin/env python3
"""Public synthetic branch, unchanged app tree, exact disposable qualified native witness."""
import re,sys
from zipfile import ZipFile
import retirement_preflight as previous
from linkfree_prepare import REF
BASE="d9d50e00bafc566eb4f2f94e84fbab314aebafb2"

def source():
    previous.BASE=BASE
    previous.REF=REF
    return previous.source()

def apk(app,test):
    previous.apk(app,test)
    with ZipFile(app) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        definitions=previous.previous.old.dex_definitions(z,names)
        data=b"".join(z.read(n) for n in names)
        assert b"Lcom/studiosubtitle/QualifiedCreation;" in definitions
        assert all(s in data for s in (b"OwnedPubDiag",b"PUB_WITNESS_CHECK_BEGIN",b"PUB_WITNESS_VERIFIED",b"PUB_STAGE_SYNCED",b"PUB_WAIT_BEGIN"))
        assert all(s not in data for s in (b"PUB_LINK_BEGIN",b"PUB_LINK_CREATED",b"PUB_LINK_DENIED"))
        p="lib/x86_64/libqa_creationprobe.so"
        assert z.namelist().count(p)==1 and z.getinfo(p).file_size>0
    with ZipFile(test) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        data=b"".join(z.read(n) for n in names)
        assert all(s in data for s in (b"QaPipelineStage",b"PANEL_PRESENT ",b"generationPrePointerKill"))
    print("DEX + native library verified qualified witness and unchanged explicit Pipeline controls",flush=True)

if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
