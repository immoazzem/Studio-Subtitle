"""Independent read-only observation of one allowlisted object from a disposable private QA generation. A short or unverifiable ADB read always rejects; it never retries, releases, repairs or
writes to Android. A caller must still compare the host output against the independent original.
"""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import uuid

FULL = (33554469, "7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce")
PART = (8388608, "1e6db8b80f4a476c50322ae441cdec5555820e110ca2417bd23d2058cf91cfa8")
PKG = "com.studiosubtitle"

def command(args, stdout=subprocess.PIPE):
    try:
        p = subprocess.run(["adb", *args], stdout=stdout, stderr=subprocess.PIPE, timeout=120)
        return {"rc":p.returncode,"out":(p.stdout or b"")[:512].decode("utf-8","replace").strip(),
                "err":(p.stderr or b"")[:512].decode("utf-8","replace").strip()}
    except (subprocess.TimeoutExpired,OSError) as e:
        return {"rc":None,"out":"","err":str(e)[:512]}

def probe(relative):
    stat = command(["shell","-T","run-as",PKG,"stat","-c","%s:%b:%d:%i",relative])
    sha = command(["shell","-T","run-as",PKG,"sha256sum",relative])
    return {"adb":command(["get-state"]),"stat":stat,"sha":sha}

def classify(record, expected):
    size, pin = expected
    errors = []
    for phase in ("before", "after"):
        for key in ("adb", "stat", "sha"):
            if record[phase][key].get("err"):
                errors.append(phase+" "+key+" returned diagnostic stderr")
    if record["copy"].get("err"):
        errors.append("binary ADB command returned diagnostic stderr")
    compared_stats = {}
    for label in ("before","after"):
        p = record[label]
        if p["adb"]["rc"] != 0 or p["adb"]["out"] != "device":
            errors.append(label+" ADB state unconfirmed")
        st = p["stat"]; fields = st["out"].split(":")
        if st["rc"] != 0 or len(fields)!=4 or any(not x.isdecimal() for x in fields):
            errors.append(label+" remote stat unconfirmed")
        else:
            if not st.get("err"):
                compared_stats[label] = tuple(int(x) for x in fields)
            if int(fields[0]) != size:
                errors.append(label+f" remote expected={size} observed={fields[0]}")
        dig = p["sha"]
        if dig["rc"]!=0 or not re.fullmatch(re.escape(pin)+r"[ \t]+"+re.escape(record["relative"]),dig["out"]):
            errors.append(label+" remote hash unavailable or different")
    if len(compared_stats)==2 and compared_stats["before"] != compared_stats["after"]:
        errors.append("remote size/blocks/device/inode changed across copy")
    if record["copy"]["rc"] != 0:
        errors.append("binary ADB command did not succeed")
    if record["count"] != size:
        errors.append(f"host candidate expected={size} observed={record['count']}")
    if record["sha"] != pin:
        errors.append("host hash different")
    return errors

def digest(path):
    h=hashlib.sha256()
    with path.open("rb") as f:
        for block in iter(lambda:f.read(65536),b""):
            h.update(block)
    return h.hexdigest()

def main():
    a=argparse.ArgumentParser(description=__doc__)
    a.add_argument("generation",type=uuid.UUID)
    a.add_argument("extent",choices=("full","partial"))
    a.add_argument("new_host_file",type=Path)
    args=a.parse_args()
    def prop(k):return command(["shell","getprop",k])["out"]
    if prop("ro.build.version.sdk")!="35" or prop("ro.product.cpu.abi")!="x86_64" or not any(
            prop(k)=="1" for k in ("ro.kernel.qemu","ro.boot.qemu")):
        raise SystemExit("requires a disposable API 35 x86_64 emulator")
    expected = FULL if args.extent=="full" else PART
    rel="no_backup/studio-model-job-"+str(args.generation)+"/qa-candidate.bin"
    capture(rel,expected,args.new_host_file)


def validate_target(rel,expected):
    pat=r"no_backup/studio-model-job-([a-f0-9-]{36})/(chunks\.sqlite|qa-candidate\.bin|qa-explicit-retry\.bin)"
    m=re.fullmatch(pat,rel)
    if not m or str(uuid.UUID(m[1]))!=m[1]:raise ValueError("not a private generated QA path")
    n,pin=expected
    if not re.fullmatch("[a-f0-9]{64}",pin):raise ValueError("invalid expected digest")
    legal=(m[2]=="chunks.sqlite" and 0<n<=40*(1<<20) or
           m[2]=="qa-candidate.bin" and expected in (FULL,PART) or
           m[2]=="qa-explicit-retry.bin" and expected==FULL)
    if not legal:raise ValueError("invalid extent for QA object")

def capture(rel,expected,hostfile):
    validate_target(rel,expected)
    record={"relative":rel,"expected_count":expected[0],"expected_sha":expected[1],"before":probe(rel)}
    # Private, already-created QA generation only. Use shell-v2 with a PTY explicitly disabled.
    # Capture the command's own result even if a later ADB probe also fails.
    with hostfile.open("xb") as out:
        record["copy"]=command(["shell","-T","run-as",PKG,"head","-c",str(expected[0]+1),rel],stdout=out)
    record["count"]=hostfile.stat().st_size
    record["sha"]=digest(hostfile)
    record["after"]=probe(rel)
    record["errors"]=classify(record,expected)
    print(json.dumps(record,sort_keys=True),flush=True)
    if record["errors"]:raise RuntimeError("binary capture rejected: "+str(record["errors"]))
    return record

if __name__=="__main__":main()
