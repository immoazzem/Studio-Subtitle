#!/usr/bin/env python3
"""Exact public QA push, unchanged production tree, disposable debug definitions."""
import re,sys
from pathlib import Path
from zipfile import ZipFile
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
import slot_preflight as previous
from epoch_prepare import REF
BASE="9d7cf313a89b1f3bf0f8b7647b741be493db8315"
CASES=("epochBanksRotate","epochBanksCold","epochBanksInterrupted","epochBanksColdHold")

def source():
    previous.REF=REF;previous.BASE=BASE
    return previous.source()

def apk(app,test):
    previous.apk(app,test)
    with ZipFile(app) as z:
        names=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        definitions=previous.parent.prior.previous.previous.old.dex_definitions(z,names)
        assert all(("Lcom/studiosubtitle/"+n+";").encode() in definitions for n in ("RollingBanks","BankAndroid","RollingBanks$Reader"))
    with ZipFile(test) as z:
        data=b"".join(z.read(n) for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n))
        assert all(n.encode() in data for n in CASES)
    print("Verified disposable rolling-bank classes and four explicit instrumentation cases",flush=True)

if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
