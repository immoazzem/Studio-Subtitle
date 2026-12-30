#!/usr/bin/env python3
import re,sys
from zipfile import ZipFile
import repeat_preflight as parent
from slot_prepare import REF
BASE="00f8d9b0042c648fcd0494ae5d4f29765bea4a67"
def source():
    parent.BASE=BASE;parent.REF=REF;parent.source()
def apk(app,test):
    parent.apk(app,test)
    for path,names in ((app,("Lcom/studiosubtitle/SlotSeed;","Lcom/studiosubtitle/SlotAction;","Lcom/studiosubtitle/SlotLineage;","Enroll second in slot","Publish third in slot")),
                       (test,("slotTwoNewActives","slotColdReadOnly"))):
        with ZipFile(path) as z:
            data=b"".join(z.read(n) for n in z.namelist() if re.fullmatch(r"classes(?:[0-9]+)?\.dex",n))
            assert all(n.encode() in data for n in names)
    print("Slot enrollment, explicit Pipeline buttons and read-only cold test present",flush=True)
if __name__=="__main__":
    source()
    if sys.argv[1:2]==["apk"] and len(sys.argv)==4:apk(*sys.argv[2:])
    else:assert sys.argv[1:]==["source"]
