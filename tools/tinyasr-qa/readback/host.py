"""A fresh disposable emulator. Bound all reads to our one test file and its dedicated dir."""
import base64
import hashlib
import json
import re
import secrets
import subprocess
import sys

PKG = "com.studiosubtitle"
ROOT = "/storage/emulated/0/Android/data/" + PKG + "/files/studio-models/"
NAME = "qa-ordinary.bin"
BAD = ROOT + "qa-no-such-file.bin"
SIZE = 3079

def insist(v, why):
    if not v:
        raise AssertionError(why)

def oracle(seed):
    return bytes((seed + 29*i + i//7) % 256 for i in range(SIZE))

def match(actual, seed):
    expected = oracle(seed)
    insist(len(actual) == len(expected), "incomplete stream")
    insist(actual == expected, "stream differs from host's challenge")
    return hashlib.sha256(actual).hexdigest()

def ident(s):
    insist(re.fullmatch(r"[0-9]+:[0-9]+:[0-9]+", s), "bad dev:ino:size: "+s)
    return tuple(map(int, s.split(":")))

def step(name, extra=()):
    cmd = ["adb","shell","-T","am","instrument","-w","-r","-e","class",
           PKG+".TinyOrdinaryReadbackTest#"+name,*extra,PKG+".test/androidx.test.runner.AndroidJUnitRunner"]
    r = subprocess.run(cmd,capture_output=True,timeout=180)
    lines = r.stdout.decode().splitlines()
    key = "INSTRUMENTATION_STATUS: qa_readback="
    payload = [x[len(key):] for x in lines if x.startswith(key)]
    if r.returncode or len(payload)!=1 or "INSTRUMENTATION_CODE: -1" not in lines or not any("OK (1 test)" in x for x in lines):
        print("instrumentation failure",r.returncode,r.stderr.decode(errors="replace")[:550],
              "\n".join(x for x in lines if not x.startswith(key))[-3500:],flush=True)
        raise AssertionError(name)
    return json.loads(payload[0])

def probe(label, *argv, binary=False):
    r = subprocess.run(["adb","shell","-T","run-as",PKG,*argv],capture_output=True,timeout=15)
    out,err = r.stdout,r.stderr.decode(errors="replace").strip()[:500]
    printable = f"bytes={len(out)} sha256={hashlib.sha256(out).hexdigest()}" if binary else repr(out.decode(errors="replace")[:420])
    print(f"RUN_AS {label} rc={r.returncode} stdout={printable} stderr={err!r}",flush=True)
    return r.returncode,out

def device():
    seed=secrets.randbelow(251)
    w=step("createOrdinaryFile",["-e","seed",str(seed)])
    insist(w["dir"]+"/"==ROOT and w["name"]==NAME and w["negativeErrno"]==2,"writer/path control")
    di=ident(w["dirId"]); fi=ident(w["fileId"]); insist(fi[2]==SIZE,"writer size")
    print("APP_WRITE",json.dumps(w),flush=True)
    rc,uid=probe("id","id","-u"); insist(rc==0 and int(uid.strip())==w["uid"],"wrong run-as uid")
    probe("previous-list","ls","-1A",ROOT)
    probe("toybox-list","/system/bin/toybox","ls","-a","-1",ROOT)
    probe("toybox-root-stat","/system/bin/toybox","stat","-Lc","%d:%i:%s",ROOT)
    rcstat,st=probe("toybox-file-stat","/system/bin/toybox","stat","-Lc","%d:%i:%s",ROOT+NAME)
    rc,b=probe("toybox-file-stream","/system/bin/toybox","cat",ROOT+NAME,binary=True)
    bad,out=probe("wrong-path","/system/bin/toybox","cat",BAD,binary=True)
    insist(bad!=0 and not out,"wrong-path accepted")
    if rc==0:
        print("DIRECT_STREAM",match(b,seed),"same-stat",rcstat==0 and st.decode().strip()==w["fileId"])
    else:
        insist(not b,"partial direct stream")
    # Run even if the direct route passes. Never seed this second invocation.
    rd=step("readWithOrdinaryChild")
    data=base64.b64decode(rd.pop("body"),validate=True)
    insist(rd["uid"]==w["uid"] and int(rd["childUid"])==w["uid"] and rd["dir"]+"/"==ROOT,
           "ordinary reader context differs")
    insist(ident(rd["dirId"])[:2]==di[:2] and ident(rd["fileId"])==ident(rd["openedId"])==fi,
           "reader not on original directory/opened file")
    insist(rd["negativeExit"] and rd["negativeStderr"],"missing child wrong-path refusal")
    print("APP_CHILD",json.dumps(rd),flush=True)
    print("HOST_VERIFIED",len(data),match(data,seed),"dir",di[:2],"opened",fi,flush=True)

def controls():
    seed=19; v=oracle(seed)
    insist(v[:8]==bytes([19,48,77,106,135,164,193,223]),"known prefix")
    insist(len(match(v,seed))==64,"positive oracle")
    for bad in (v[:-1],bytes([v[0]^1])+v[1:],oracle(20)):
        try: match(bad,seed)
        except AssertionError: continue
        raise AssertionError("oracle accepted wrong bytes")
    print("4 host stream controls (correct, short, changed, stale seed) passed")
if __name__=="__main__":
    (controls if sys.argv[1:]==["controls"] else device)()
