#!/usr/bin/env python3
"""Exact public/disposable Android branch with no enabled external model origins or artifact uploads."""
import os,re,sys
from pathlib import Path
from zipfile import ZipFile
import journey_preflight as old
import reader_prepare as prepare

BASE="c7bd269b08c1774551143679ef468dcd37913a45"
CASES=("readerLiveSwitchOldA","readerLiveSwitchOldB","readerColdStaged","readerColdCommitted","readerColdSettled","readerColdHeld")
def source():
    old.REF=prepare.REF
    old.BASE=BASE
    old.source()
    prepare.prior.REF=prepare.REF
    return prepare.prior.source()
def apk(app,test):
    prepare.prior.apk_guard(app)
    with ZipFile(app) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        defs=old.dex_definitions(z,names)
        for name in ("QaReadPump","QaFdInput","QaReadSelection","QaReaderLanes","QaReaderLanes$Lane","StudioSpeechFiles"):
            assert ("Lcom/studiosubtitle/"+name+";").encode() in defs,name
    with ZipFile(test) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        defs=old.dex_definitions(z,names)
        assert b"Lcom/studiosubtitle/PipelineOwnedJourneyTest;" in defs
        data=b"".join(z.read(n) for n in names)
        assert all(name.encode() in data for name in CASES)
    print("DEX verified real reader, both disposable lanes and six reader instrumentation entry points.",flush=True)
if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
