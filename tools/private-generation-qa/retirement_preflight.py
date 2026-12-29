#!/usr/bin/env python3
"""Exact public retirement branch, no real model origins, unchanged production app tree."""
import re,sys
from zipfile import ZipFile
import reader_preflight as previous
from retirement_prepare import REF
BASE="58c4dfdc72c3d80673791c4a120d01322773687e"
CASES=("retireLiveReaders","retireInterruptedAtBoundary","retireColdNoAutomaticCleanup","retireColdUnknownRefuses")

def source():
    previous.BASE=BASE
    previous.prepare.REF=REF
    return previous.source()

def apk(app,test):
    previous.apk(app,test)
    with ZipFile(app) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        data=b"".join(z.read(n) for n in names)
        defs=previous.old.dex_definitions(z,names)
        assert b"Lcom/studiosubtitle/QaRetireAction;" in defs
        assert b"Retire QA predecessor" in data
    with ZipFile(test) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        data=b"".join(z.read(n) for n in names)
        assert all(case.encode() in data for case in CASES)
    print("DEX verified explicit retirement action and Android instrumentation entry points",flush=True)

if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
