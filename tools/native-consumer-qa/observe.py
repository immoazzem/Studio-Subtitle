#!/usr/bin/env python3
"""Host-independent readback, kill witnesses and POSIX write-lock exclusion.

All data are the bounded neutral synthetic fixture. No app repair, network
service, downloaded model, release or user-data access occurs here.
"""
from contextlib import contextmanager
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/rolling-ownership-qa"))
import epoch_journey as epoch  # independent canonical receipt/parser and readbacks
j = epoch.j
D, SEAL = epoch.D, epoch.SEAL
TERMINAL = "no_backup/qa-native-terminal"
MARK = "cache/lease-qa/"
RUNNER = "com.studiosubtitle.test/androidx.test.runner.AndroidJUnitRunner"
PROBE = None

# Fixed pathname and no O_CREAT/O_TRUNC/WRITE calls. A separate run-as process
# cannot inadvertently release the app process's POSIX reader record locks.
PROBE_C = r"""
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdio.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>
int main(void) {
    struct stat st;
    struct flock op = {.l_type=F_WRLCK,.l_whence=SEEK_SET,.l_start=0,.l_len=0};
    int fd = open("no_backup/studio-epoch-banks/readers", O_RDWR|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);
    if (fd < 0 || fstat(fd,&st) || !S_ISREG(st.st_mode) || st.st_uid != getuid() ||
        st.st_nlink != 1 || st.st_size != 0 || (st.st_mode & 0777) != 0600) return 11;
    if (fcntl(fd,F_SETLK,&op)==0) {
        printf("FREE %ld %ju %ju\n",(long)getpid(),(uintmax_t)st.st_dev,(uintmax_t)st.st_ino);
        op.l_type=F_UNLCK;
        if (fcntl(fd,F_SETLK,&op) || close(fd)) return 12;
        return 0;
    }
    const int saved=errno;
    if (saved!=EAGAIN && saved!=EACCES) return 13;
    if (fcntl(fd,F_GETLK,&op) || (op.l_type!=F_RDLCK && op.l_type!=F_WRLCK) ||
        op.l_pid<=0 || op.l_pid==getpid() || op.l_start!=0 || op.l_whence!=SEEK_SET) return 14;
    printf("BUSY %ld %ju %ju %ld %s %d\n",(long)getpid(),(uintmax_t)st.st_dev,
        (uintmax_t)st.st_ino,(long)op.l_pid,op.l_type==F_RDLCK?"READ":"WRITE",saved);
    return close(fd) ? 15 : 0;
}
"""

def guard():
    expected = {"GITHUB_ACTIONS":"true", "GITHUB_EVENT_NAME":"push",
        "GITHUB_REPOSITORY":"immoazzem/Studio-Subtitle",
        "GITHUB_SERVER_URL":"https://github.com",
        "GITHUB_REF":"refs/heads/qa/rolling-native-consumer"}
    assert all(os.environ.get(k)==v for k,v in expected.items()), "not the authorized isolated public push"
    event=json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    assert event["ref"]==expected["GITHUB_REF"] and event["after"]==os.environ["GITHUB_SHA"]
    assert event["repository"]["full_name"]==expected["GITHUB_REPOSITORY"]
    assert event["repository"]["visibility"]=="public" and event["repository"]["private"] is False
    def git(*args):
        return subprocess.check_output(["git","-C",str(ROOT),*args],text=True).strip()
    assert git("rev-parse","HEAD")==event["after"]
    assert git("rev-parse","HEAD:app")=="c67ceffde6d6ec1efd71b53e940eca825a5bc9ec"
    assert not git("status","--porcelain","--untracked-files=normal")

def sha(raw): return hashlib.sha256(raw).hexdigest().encode("ascii")

def body(n):
    assert n in (0,1,2)
    return bytes((i*31+n*53+(i>>3))&255 for i in range(257+n*173))

def held_descriptor(s, pid, pg):
    """Read independently the native claimant's descriptor at each held boundary."""
    rows=[]
    for name in ("claimed", "entering"):
        raw=j.adb("cat",MARK+name,timeout=5).stdout.strip().split()
        assert len(raw)==8 and raw[0]==pid and int(raw[1])==pg.epoch
        assert raw[2].encode()==pg.key and re.fullmatch(r"[0-9]+",raw[3])
        assert tuple(map(int,raw[4:]))==s.files[D+"/bank1"].ctime
        rows.append(raw)
    assert rows[0]==rows[1], "consumer got a different descriptor than the verified claimant"
    procpath="/proc/"+pid+"/fd/"+rows[0][3]
    got=j.adb("stat","-L","-c","%d:%i:%s",procpath,timeout=5).stdout.strip()
    st=s.rows[D+"/bank1"]
    assert got==f"{st.dev}:{st.ino}:{st.size}", "native lease descriptor gone or substituted"
    print("HELD_DESCRIPTOR",pid,"fd",rows[0][3],got,flush=True)


def stage(src, dest):
    assert src.is_file() and not src.is_symlink()
    assert re.fullmatch(r"cache/[a-zA-Z0-9._-]+(?:/[a-zA-Z0-9._-]+)?", dest)
    assert j.adb("test","-e",dest,check=False,timeout=3).returncode==1
    with src.open("rb") as body:
        r=subprocess.run(["adb","shell","-T","run-as","com.studiosubtitle","sh","-c",f"'cat > {dest}'"],
            stdin=body,capture_output=True,check=True,timeout=20)
    assert not r.stdout and not r.stderr
    assert j.record(dest,cap=src.stat().st_size).body==src.read_bytes()

def installed_probe():
    # A PIE is supplied as an extracted native library by the disposable APK.
    # Never execute mutable app-data code (Android W^X), chmod, or search other apps.
    raw=j.cold.adb("shell","pm","path","com.studiosubtitle",timeout=8).stdout.strip()
    m=re.fullmatch(r"package:(/data/app/~~[A-Za-z0-9_+=-]+/com\.studiosubtitle-[A-Za-z0-9_+=-]+)/base\.apk",raw)
    assert m, "Unexpected debug APK location: "+raw
    exact=m[1]+"/lib/x86_64/libqa_lockprobe.so"
    assert j.adb("test","-f",exact,timeout=5).returncode==0 and j.adb("test","-x",exact,timeout=5).returncode==0
    return exact

def probe(s,pid=None,kind=None):
    assert PROBE is not None
    r=j.adb(PROBE,timeout=6)
    assert not r.stderr
    words=r.stdout.strip().split()
    assert len(words)==(7 if pid else 4)
    assert words[0]==("BUSY" if pid else "FREE"), (pid,words)
    assert re.fullmatch(r"[1-9][0-9]*",words[1]) and words[1]!=pid
    f=s.rows[D+"/readers"]
    assert tuple(map(int,words[2:4]))==(f.dev,f.ino)
    if pid:
        assert words[4:6]==[pid,kind] and int(words[6]) in (11,13), words
    print("CROSS_PROCESS_POSIX",r.stdout.strip(),flush=True)

def marker_text(name):
    assert re.fullmatch(r"[a-z0-9-]+",name)
    r=j.adb("cat",MARK+name,check=False,timeout=3)
    if r.returncode != 0:return None
    return r.stdout.strip()

def mark(name):
    raw=marker_text(name)
    if raw is None:return None
    m=re.fullmatch(r"([1-9][0-9]*)",raw)
    assert m, (name,raw)
    return m[1]

def alive(pid,proc):
    return proc.poll() is None and j.cold.package_pids()==[pid]

def barrier(proc,name,seen,pid=None,seconds=100):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        if proc.poll() is not None:
            raise AssertionError("test exited before "+name+": "+proc.communicate(timeout=3)[0])
        x=mark(name)
        if x and x not in seen and (pid is None or x==pid) and alive(x,proc):
            print("LIVE_BOUNDARY",name,x,flush=True)
            return x
        time.sleep(.08)
    raise AssertionError("missing live PID marker: "+name)

def signal(name):
    assert j.adb("test","-e",MARK+name,check=False,timeout=3).returncode==1, name
    j.adb("touch",MARK+name,timeout=3)

@contextmanager
def case(name):
    proc=subprocess.Popen(["adb","shell","am","instrument","-w","-e","class",
        "com.studiosubtitle.NativeConsumerJourneyTest#"+name,RUNNER],
        stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    try: yield proc
    finally:
        if proc.poll() is None:
            proc.terminate()
            try: proc.communicate(timeout=8)
            except subprocess.TimeoutExpired:
                proc.kill();proc.communicate(timeout=5)

def success(name,proc,seconds=120):
    out=proc.communicate(timeout=seconds)[0]
    print("INSTRUMENTATION",name,"exit",proc.returncode,out,flush=True)
    assert proc.returncode==0 and re.search(r"^OK \(1 test\)\s*$",out,re.M),name

def kill(name,proc,pid):
    assert alive(pid,proc)
    j.adb("kill","-9",pid,timeout=4)
    j.cold.wait_for("literal acknowledged app PID gone",lambda:pid not in j.cold.package_pids(),20)
    out=proc.communicate(timeout=30)[0]
    assert re.search(r"shortMsg\s*=\s*Process crashed",out,re.I) and not re.search(r"^OK \(",out,re.M),out
    print("LITERAL_SIGKILL",name,pid,out,flush=True)

def original_record(model):
    r=j.record(TERMINAL,cap=len(model))
    assert r.body==model and stat.S_IMODE(r.identity[0])==0o400
    return r,j.creation_stamp(TERMINAL),j.creation_stamp(TERMINAL,modtime=True)

def read_page(s,index,n,body):
    scope=sha(b"".join(epoch.contents(s,"seal").splitlines(keepends=True)[:11]))
    return epoch.verify_page(s,scope,index,n,body)

def main():
    global PROBE
    assert os.environ["ANDROID_SERIAL"]=="emulator-5554"
    runner=Path(os.environ["RUNNER_TEMP"])
    fixture=runner/"whisperseg-qa"
    model=(fixture/"detector.onnx").read_bytes()
    assert 128<len(model)<4096
    j.adb("mkdir","-p","cache/whisperseg-stop-qa",timeout=5)
    for n in ("detector.onnx","unused-generator","silence.wav"):
        stage(fixture/n,"cache/whisperseg-stop-qa/"+n)
    PROBE=installed_probe()
    assert not j.cold.package_pids()
    seen=set()
    # Writer waits immediately after the first concrete 128-byte copy.
    with case("killWriterDuringTerminalCopy") as proc:
        pid=barrier(proc,"writer-active",seen)
        dirty=epoch.snapshot()
        original=original_record(model)
        seal=epoch.contents(dirty,"seal")
        # The exact origin binding is minted by the adapter from the original native
        # generation/birthtime evidence; this shell can independently verify the
        # referenced physical objects and exact seed bytes, not Android's ioctl tuple.
        origin=seal.splitlines()[1]
        assert epoch.hex64(origin)
        scope,genesis=epoch.verify_anchor(dirty,origin)
        first=body(0)
        assert epoch.contents(dirty,"bank0")==first
        parent=read_page(dirty,0,0,first)
        receipt=epoch.parse_intent(epoch.contents(dirty,"intent"),scope)
        epoch.parse_permit(epoch.contents(dirty,"permit"),scope,receipt,dirty.files[D+"/intent"].ctime)
        assert (receipt.epoch,receipt.target,receipt.parent,receipt.size,receipt.pin)==(0,1,parent.key,len(model),sha(model))
        assert receipt.binding==origin!=epoch.ZERO and parent.key==genesis[0]==receipt.parent
        assert receipt.parent_stamp==epoch.stamp(dirty.files[D+"/page0"].ctime)==genesis[1]
        assert receipt.old_page==sha(b"") and receipt.old_page_stamp==genesis[3]==epoch.stamp(dirty.files[D+"/page1"].ctime)
        assert epoch.stamp(receipt.old_body_stamp)==genesis[2]
        assert epoch.stamp(receipt.old_intent_stamp)==genesis[4] and epoch.stamp(receipt.old_permit_stamp)==genesis[5]
        assert epoch.contents(dirty,"bank1")==model[:128] and epoch.contents(dirty,"page1")==b""
        probe(dirty,pid,"WRITE")
        kill("writer",proc,pid);seen.add(pid)
    assert epoch.snapshot()==dirty and original_record(model)==original
    probe(dirty)

    # Same file/model must be recovered then read under an actual native consumer lease.
    with case("recoverAndStopRealDetector") as proc:
        pid=barrier(proc,"native-live",seen)
        barrier(proc,"before-close",seen,pid,180)
        result=marker_text("result-"+pid)
        assert result and result.startswith("ORT:") and "terminat" in result.lower(), result
        assert mark("finished")!=pid
        ready=epoch.snapshot();epoch.same_identity(dirty,ready)
        for name in ("bank0","page0","intent","permit"):epoch.stable_path(dirty,ready,name)
        pg=read_page(ready,1,1,model)
        assert pg.nonce==receipt.nonce and pg.previous==parent.key and pg.prevstamp==receipt.parent_stamp
        assert original_record(model)==original
        held_descriptor(ready,pid,pg)
        probe(ready,pid,"READ")
        assert alive(pid,proc)
        signal("allow-before-close")
        barrier(proc,"after-close",seen,pid)
        assert mark("finished")!=pid
        assert epoch.snapshot()==ready and original_record(model)==original
        held_descriptor(ready,pid,pg)
        probe(ready,pid,"READ")
        assert alive(pid,proc)
        signal("allow-after-close")
        success("recoverAndStopRealDetector",proc);seen.add(pid)
    assert mark("finished")==pid
    assert epoch.snapshot()==ready and original_record(model)==original
    probe(ready)

    # Do not slow the process-death checkpoint with reads before killing native ORT.
    # This test attests the actual JNI stack immediately before writing kill-active.
    with case("killReaderInNative") as proc:
        pid=barrier(proc,"kill-active",seen)
        kill("reader",proc,pid);seen.add(pid)
    assert marker_text("result-"+pid) is None
    assert mark("before-close")!=pid and mark("after-close")!=pid and mark("finished")!=pid
    assert epoch.snapshot()==ready and original_record(model)==original
    probe(ready)

    # New process executes the verified detector normally. Only then roll twice.
    with case("coldReopenThenReplace") as proc:
        pid=barrier(proc,"rolled-once",seen,seconds=240)
        assert mark("finished")==pid and mark("after-close")==pid
        assert marker_text("result-"+pid)=="RETURNED"
        assert marker_text("logits-"+pid)=="1500 -41.5 -41.5"
        once=epoch.snapshot();epoch.same_identity(ready,once)
        for name in ("bank1","page1"):epoch.stable_path(ready,once,name)
        b1=body(1)
        assert epoch.contents(once,"bank0")==b1
        one=read_page(once,0,2,b1)
        p1=epoch.verify_intent(once,ready,scope,pg,b1,epoch.ZERO)
        assert p1.nonce==one.nonce and original_record(model)==original
        probe(once)
        assert alive(pid,proc)
        signal("allow-roll-second")
        success("coldReopenThenReplace",proc,180)
    final=epoch.snapshot();epoch.same_identity(once,final)
    for name in ("bank0","page0"):epoch.stable_path(once,final,name)
    b2=body(2)
    assert epoch.contents(final,"bank1")==b2
    end=read_page(final,1,3,b2)
    p2=epoch.verify_intent(final,once,scope,one,b2,epoch.ZERO)
    assert p2.nonce==end.nonce and original_record(model)==original
    probe(final)
    print("NATIVE_LEASE_OBSERVER_PASS", "terminal",len(model),sha(model).decode(),
          "bank1_inode_reused", final.rows[D+"/bank1"].ino,
          "replacement",len(b2),sha(b2).decode(),
          "2 ordinary successful Android tests + 2 literal process deaths; no artifact",flush=True)

if __name__=="__main__":
    if sys.argv[1:]==["--probe-source"]: print(PROBE_C,end="")
    elif sys.argv[1:]==["--guard"]: guard()
    elif sys.argv[1:]==["--scenario"]: guard();main()
    else: raise SystemExit("expected --guard, --probe-source or --scenario")
