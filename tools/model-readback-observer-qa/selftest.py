"""Host evidence classifier only, not Android or an ADB transport test."""
from copy import deepcopy
from candidate_pull import classify, FULL
P="no_backup/studio-model-job-11111111-0000-0000-0000-000000000000/qa-candidate.bin"
def val(s,rc=0):return dict(rc=rc,out=s,err="")
x=dict(adb=val("device"),stat=val(str(FULL[0])+":65552:9:102"),sha=val(FULL[1]+"  "+P))
base=dict(relative=P,before=x,after=deepcopy(x),copy=val(""),count=FULL[0],sha=FULL[1])
assert classify(base,FULL)==[]
def check(change):
    y=deepcopy(base);change(y);return classify(y,FULL)
assert f"host candidate expected={FULL[0]} observed=11" in check(lambda y:y.update(count=11))
assert "host hash different" in check(lambda y:y.update(sha="0"*64))
assert "after ADB state unconfirmed" in check(lambda y:y["after"].update(adb=val("offline",1)))
assert "before remote stat unconfirmed" in check(lambda y:y["before"].update(stat=val("",1)))
assert "after remote hash unavailable or different" in check(lambda y:y["after"].update(sha=val("",1)))
assert "remote size/blocks/device/inode changed across copy" in check(lambda y:y["after"].update(stat=val(str(FULL[0])+":65552:9:103")))
assert "binary ADB command did not succeed" in check(lambda y:y.update(copy=val("",1)))
# Evidence-shaped regression: the runner lost the device during the 33,554,469-byte capture.
# Failure is mandatory, but an unavailable post-stat cannot establish a changed inode or size.
lost=deepcopy(base);lost["count"]=1941504;lost["sha"]="b3ff64d010277a6d746d6f712fe1671daf60466b3d97e11bf517f92ebaefbff4"
lost["copy"]=val("",255)
for name in ("adb","stat","sha"):lost["after"][name]=dict(rc=1,out="",err="device offline")
why=classify(lost,FULL)
assert {"after ADB state unconfirmed","after remote stat unconfirmed","binary ADB command did not succeed",
        "host candidate expected=33554469 observed=1941504","host hash different"}.issubset(why)
assert "remote size/blocks/device/inode changed across copy" not in why
assert "remote size/blocks/device/inode changed across copy" not in check(lambda y:y["before"].update(stat=val("",1)))
print("10/10 host observer evidence cases; unavailable is not changed; no Android or transport assertion")
