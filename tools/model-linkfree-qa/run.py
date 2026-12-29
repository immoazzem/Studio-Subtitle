#!/usr/bin/env python3
"""Independent fixed-slot observation; exactly one isolated API35 emulator, only QA UID."""
import hashlib,json,os,re,stat,subprocess,time,uuid

PKG="com.studiosubtitle"
RUNNER=PKG+".test/androidx.test.runner.AndroidJUnitRunner"
METHOD=PKG+".LinkFreeJourney#"
BASE="no_backup/qa-linkfree-v1"
PIN="6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b"
OLD_PIN="ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532"
N=24607
RECEIPT=148
seen=set()

def adb(*args,checking=True,seconds=15,raw=False):
    p=subprocess.run(["adb",*args],capture_output=True,timeout=seconds)
    if checking and p.returncode!=0: raise AssertionError("adb failed: "+str(args[:3]))
    return p if raw else p.stdout.decode("ascii",errors="replace").strip()

def file(path,cap):
    r=adb("shell","-T","run-as",PKG,"stat","-c","%f:%d:%i:%s:%h",path,checking=False,raw=True)
    if r.returncode:
        if b"No such file" in r.stdout+r.stderr:return None
        raise AssertionError("stat failed on fixed path "+path)
    m=re.fullmatch(r"([0-9a-fA-F]+):([0-9]+):([0-9]+):([0-9]+):([0-9]+)",r.stdout.decode().strip())
    assert m
    mode=int(m[1],16);dev,ino,size,nlink=map(int,m.groups()[1:])
    assert stat.S_ISREG(mode) and nlink==1 and 0<=size<=cap,(path,mode,size,nlink)
    data=adb("exec-out","run-as",PKG,"head","-c",str(cap+1),path,raw=True).stdout
    assert len(data)==size
    rr=adb("shell","-T","run-as",PKG,"stat","-c","%f:%d:%i:%s:%h",path,raw=True)
    assert r.stdout==rr.stdout,(path,"unstable")
    return {"dev":dev,"ino":ino,"size":size,"nlink":nlink,"sha":hashlib.sha256(data).hexdigest()},data

def snapshot(case):
    prefix=BASE+"/"+case
    specs={"owner":("studio-model-owner-v1",512),"archive":("publication/owner-settled",512),
           "target":("publication/old-target.bin",N),"stage":("publication/candidate.bin",N),
           "receipt":("publication/binding.receipt",RECEIPT)}
    r={};b={}
    for name,(p,cap) in specs.items():
        try:v=file(prefix+"/"+p,cap)
        except Exception as exc:
            r[name]={"error":type(exc).__name__};continue
        r[name]=v[0] if v else None;b[name]=v[1] if v else None
    print("LINKFREE-WITNESS",case,json.dumps(r,sort_keys=True,separators=(",",":")),flush=True)
    return r,b

def exact_marker(blob):
    assert blob is not None
    lines=blob.decode("ascii").splitlines()
    assert len(lines)==6 and lines[0]=="STUDIO_MODEL_OWNER 2"
    g=lines[1];assert str(uuid.UUID(g))==g
    assert lines[2:]==["qa-linkfree-synthetic.bin",hashlib.sha256(b"synthetic-xattr-local-v1").hexdigest(),str(N),PIN]
    return g

def staged(case,with_receipt=True):
    r,b=snapshot(case);exact_marker(b["owner"])
    assert r["archive"] is None and r["target"]["sha"]==OLD_PIN and r["stage"]["sha"]==PIN
    assert r["target"]["dev"]==r["stage"]["dev"] and r["target"]["ino"]!=r["stage"]["ino"]
    if with_receipt:
        record=b["receipt"];assert record is not None and len(record)==RECEIPT
        assert hashlib.sha256(record[:-32]).digest()==record[-32:]
        # Independent parsing, never a UI/path hint. Receipt must bind exact UUID,
        # both dev/inodes and distinct 32-byte nonces from newly created files.
        assert int.from_bytes(record[:4],"big")==0x58514731
        assert str(uuid.UUID(bytes=record[4:20]))==exact_marker(b["owner"])
        assert int.from_bytes(record[20:28],"big",signed=True)==r["target"]["dev"]
        assert int.from_bytes(record[28:36],"big",signed=True)==r["target"]["ino"]
        assert int.from_bytes(record[68:76],"big",signed=True)==r["stage"]["dev"]
        assert int.from_bytes(record[76:84],"big",signed=True)==r["stage"]["ino"]
        assert record[36:68]!=record[84:116]
    else:assert r["receipt"] is None
    return r,b

def expect_published(original,settled=False):
    r,b=snapshot("main");old,old_b=original
    assert r["stage"] is None and r["receipt"]==old["receipt"] and b["receipt"]==old_b["receipt"]
    assert r["target"]==old["stage"] and b["target"]==old_b["stage"]
    if settled:
        assert r["owner"] is None and b["archive"]==old_b["owner"] and r["archive"]==old["owner"]
    else:
        assert r["archive"] is None and r["owner"]==old["owner"] and b["owner"]==old_b["owner"]
    return r,b

def command(name):
    return ["adb","shell","am","instrument","-w","-e","xattrProbe","xattr-v1","-e","class",METHOD+name,RUNNER]

def pids():
    return adb("shell","pidof",PKG,checking=False).split()

def read_stamp(stamp):
    v=file(BASE+"/"+stamp+".pid",16)
    if v is None:return None
    s=v[1].decode("ascii")
    assert re.fullmatch(r"[1-9][0-9]*",s) and s not in seen, ("stale stamp",stamp,s)
    return s

def run(name,stamp):
    p=subprocess.run(command(name),capture_output=True,text=True,timeout=100)
    out=p.stdout+p.stderr;print("INSTRUMENT",name,"exit",p.returncode,out,flush=True)
    assert p.returncode==0 and re.search(r"^OK \(1 test\)\s*$",out,re.M),name
    pid=read_stamp(stamp);assert pid
    seen.add(pid)

def kill_at(name,stamp,case,check):
    p=subprocess.Popen(command(name),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    try:
        end=time.monotonic()+65
        pid=None
        while time.monotonic()<end:
            if p.poll() is not None:
                out=p.communicate(timeout=5)[0]
                raise AssertionError("premature instrumentation exit "+name+" "+out)
            pid=read_stamp(stamp)
            if pid and pids()==[pid]:break
            time.sleep(.2)
        else:raise AssertionError("no live phase "+stamp)
        result=check()
        assert p.poll() is None and pids()==[pid]
        adb("shell","run-as",PKG,"kill","-9",pid)
        end=time.monotonic()+20
        while pid in pids() and time.monotonic()<end:time.sleep(.2)
        assert pid not in pids()
        out=p.communicate(timeout=30)[0]
        assert re.search(r"shortMsg\s*=\s*Process crashed",out,re.I) and not re.search(r"^OK \(",out,re.M),out
        seen.add(pid);print("LITERAL SIGKILL",stamp,pid,out,flush=True)
        return result
    except BaseException:
        try:snapshot(case)
        except Exception as e:print("snapshot unavailable",type(e).__name__,flush=True)
        try:print("APP TRACE",adb("logcat","-d","-v","brief","-s","LinkFreeQA:I","TestRunner:E","AndroidRuntime:E"),flush=True)
        except Exception:pass
        raise
    finally:
        if p.poll() is None:
            p.terminate()
            try:p.communicate(timeout=5)
            except subprocess.TimeoutExpired:p.kill();p.communicate(timeout=5)

def main():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REPOSITORY")=="immoazzem/Studio-Subtitle"
    assert os.getenv("GITHUB_REF")=="refs/heads/qa/linkfree-xattr-publication-feasibility"
    assert adb("devices").splitlines()==["List of devices attached","emulator-5554\tdevice"]
    assert adb("shell","getprop","ro.build.version.sdk")=="35"
    assert adb("shell","getprop","ro.product.cpu.abi")=="x86_64"
    assert any(adb("shell","getprop",k)=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    try:
        before=kill_at("interruptedBeforeReceipt","noReceipt","unreceipted",lambda:staged("unreceipted",False))
        run("coldUnreceipted","coldNoReceipt")
        assert staged("unreceipted",False)==before
        original=kill_at("stageAndWait","preRename","main",lambda:staged("main"))
        assert staged("main")==original
        published=kill_at("coldStagedNegativesAndPublish","postRename","main",lambda:expect_published(original))
        assert expect_published(original)==published
        run("coldPublishedNegativesAndSettle","explicitSettlement")
        settled=expect_published(original,True)
        run("coldSettled","coldSettled")
        assert expect_published(original,True)==settled
        run("attemptInodeRecycle","reuse");snapshot("reuse")
        print("LINKFREE VERIFIED three live app-UID SIGKILLs; four normal fresh-process instrumentations; exact old receipt, same-inode rename, explicit archive, substitution controls",flush=True)
    finally:
        print("APP TRACE",adb("logcat","-d","-v","brief","-s","LinkFreeQA:I"),flush=True)

if __name__=="__main__":main()
