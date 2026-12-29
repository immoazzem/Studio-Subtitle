#!/usr/bin/env python3
import re,sys
from zipfile import ZipFile
import linkfree_preflight as prior
from repeat_prepare import REF
BASE="cc26748bf1a82f2f802df9ee61f0d2661f150fba"
def source():
    prior.BASE=BASE;prior.REF=REF;prior.source()
def apk(app,test):
    prior.apk(app,test)
    with ZipFile(app) as z:
        dex=[n for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n)]
        definitions=prior.previous.previous.old.dex_definitions(z,dex)
        assert all(("Lcom/studiosubtitle/"+k+";").encode() in definitions for k in ("RepeatAction","RepeatFixture","RepeatQuote","RepeatTrace","RepeatAndroidSpace"))
        raw=b"".join(z.read(n) for n in dex)
        assert all(k.encode() in raw for k in ("Check low budget 2","Publish fixture 2","Retire fixture 3","Check round limit"))
    with ZipFile(test) as z:
        raw=b"".join(z.read(n) for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n))
        assert all(k.encode() in raw for k in ("repeatOriginalQualifiedRetirement","repeatTwoRegisteredUpdates","repeatColdReadOnly"))
    print("Verified disposable repeat buttons, bounded allocation reader and instrumentation entry points",flush=True)
if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
