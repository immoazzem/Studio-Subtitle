#!/usr/bin/env python3
"""Host-independent readback, kill witnesses and POSIX write-lock exclusion.

All data are the bounded neutral synthetic fixture. Only the prescribed
loopback HTTP peer serves model bytes. No real model origin or user-data access.
"""
from contextlib import contextmanager
import errno
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import volume_witness as volume
import stage_oracle
import claimant_oracle
import successor_oracle
import preparing_oracle
import successor_peer
import watcher_oracle
from dataclasses import asdict
import stat
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/rolling-ownership-qa"))
import epoch_journey as epoch  # independent canonical receipt/parser and readbacks
j = epoch.j
import repeat_peer as rp
D, SEAL = epoch.D, epoch.SEAL
OWNER = "no_backup/studio-model-owner-v1"
ADMISSION = "no_backup/studio-model-admission-v1.lock"
RETIRE_PERMIT = "no_backup/studio-transfer-retire-permit"
RETIRE_DECISION = "no_backup/studio-transfer-retire-decision"
PROVIDER_NAME = "qa-retirement-provider.bin"
PROVIDER_URL = "http://127.0.0.1:37371/retirement-provider"
PROVIDER_DIR = None  # Set only after a bound, positive independent read.
QUALIFIED_VOLUME = None
PROVIDER_TOTAL = 4194304
PROVIDER_JOURNAL = "shared_prefs/studio_model_downloads_v1.xml"
MODEL_NAME = "whisperseg-ja-asmr.onnx"
PREFIX = 8193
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
#include <string.h>
#include <unistd.h>
static int uuid_ok(const char *s) {
    if (strlen(s)!=36) return 0;
    for (unsigned i=0;i<36;i++) {
        if (i==8||i==13||i==18||i==23) { if (s[i]!='-') return 0; }
        else if (!((s[i]>='0'&&s[i]<='9')||(s[i]>='a'&&s[i]<='f'))) return 0;
    }
    return 1;
}
int main(int argc,char **argv) {
    const char *path="no_backup/studio-epoch-banks/readers";
    char job_path[100];
    if (argc==2 && uuid_ok(argv[1])) {
        int n=snprintf(job_path,sizeof(job_path),"no_backup/studio-model-job-%s/writer.lock",argv[1]);
        if(n<0||(size_t)n>=sizeof(job_path)) return 10;
        path=job_path;
    } else if(argc!=1) return 10;
    struct stat st;
    struct flock op = {.l_type=F_WRLCK,.l_whence=SEEK_SET,.l_start=0,.l_len=0};
    int fd = open(path, O_RDWR|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);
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
        "GITHUB_REF":"refs/heads/qa/rolling-successor-preparing-crash"}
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

def installed_probe(name="libqa_lockprobe.so"):
    assert name in ("libqa_lockprobe.so","libqa_volumeprobe.so")
    # A PIE is supplied as an extracted native library by the disposable APK.
    # Never execute mutable app-data code (Android W^X), chmod, or search other apps.
    raw=j.cold.adb("shell","pm","path","com.studiosubtitle",timeout=8).stdout.strip()
    m=re.fullmatch(r"package:(/data/app/~~[A-Za-z0-9_+=-]+/com\.studiosubtitle-[A-Za-z0-9_+=-]+)/base\.apk",raw)
    assert m, "Unexpected debug APK location: "+raw
    exact=m[1]+"/lib/x86_64/"+name
    assert j.adb("test","-f",exact,timeout=5).returncode==0 and j.adb("test","-x",exact,timeout=5).returncode==0
    return exact

def probe(s,pid=None,kind=None,job=None):
    assert PROBE is not None
    if job is None:
        f=s.rows[D+"/readers"]; expected=(f.dev,f.ino); args=()
    else:
        assert str(uuid.UUID(job))==job
        expected=s["lock"].record.identity[1:3];args=(job,)
    r=j.adb(PROBE,*args,timeout=6)
    assert not r.stderr
    words=r.stdout.strip().split()
    assert len(words)==(7 if pid else 4)
    assert words[0]==("BUSY" if pid else "FREE"), (pid,words)
    assert re.fullmatch(r"[1-9][0-9]*",words[1]) and words[1]!=pid
    assert tuple(map(int,words[2:4]))==expected
    if pid:
        assert words[4:6]==[pid,kind] and int(words[6]) in (11,13), words
    print("CROSS_PROCESS_POSIX", "JOB" if job else "BANK", r.stdout.strip(),flush=True)

def claimant_log():
    # Main-buffer-only, exact diagnostic tag: no account, native data, model or system dump.
    r=subprocess.run(["adb","logcat","-b","main","-d","-v","raw","QaJobTrace:I","*:S"],
        capture_output=True,text=True,timeout=8,check=True)
    assert not r.stderr.strip() and 0<len(r.stdout)<400000,"missing/unbounded writer trace"
    return r.stdout

def seq_at(name):
    seq=marker_text(name+"-seq")
    assert seq is not None and re.fullmatch(r"[1-9][0-9]{0,8}",seq),(name,seq)
    return int(seq)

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

def exact_spec(job,model):
    assert str(uuid.UUID(job))==job and len(model)==rp.TOTAL
    return b"\n".join((job.encode("ascii"),MODEL_NAME.encode("ascii"),
        sha(b"http://127.0.0.1:37372/model"),str(len(model)).encode("ascii"),sha(model)))+b"\n"

def physical(path, cap):
    r=j.record(path,cap=cap)
    c=j.creation_stamp(path)
    m=j.creation_stamp(path,modtime=True)
    assert r.identity[1:3]==c[:2]==m[:2]
    j.owner_uid(path)
    return epoch.Physical(r,c,m)

def job_record(job,model,prefix):
    directory="no_backup/studio-model-job-"+job
    assert j.entries(directory)=={"writer.lock","chunks.sqlite"}, "unexpected source stage or sidecar"
    assert {x for x in j.entries("no_backup") if x.startswith("studio-model-job-")}=={"studio-model-job-"+job}
    j.absent("no_backup/qa-native-terminal")
    j.absent("cache/whisperseg-stop-qa/detector.onnx")
    owner=physical(OWNER,1024)
    db=physical(directory+"/chunks.sqlite",512*1024)
    lock=physical(directory+"/writer.lock",0)
    assert owner.record.body==b"STUDIO_MODEL_OWNER 2\n"+exact_spec(job,model)
    assert lock.record.body==b"" and stat.S_IMODE(lock.record.identity[0])==0o600
    assert len({owner.record.identity[1:3],db.record.identity[1:3],lock.record.identity[1:3]})==3
    sql=rp.snapshot_bytes(db.record.body,job,prefix,PREFIX,body=model,
        pin=sha(model).decode("ascii"),name=MODEL_NAME)
    return dict(owner=owner,db=db,lock=lock,sql=sql)

def source_binding(job,model,source):
    """Verify the app's qualified creation tuples against independent SQL and path evidence."""
    raw=j.record(MARK+"sql-witness",cap=2048).body
    assert raw.endswith(b"\n")
    rows=raw.splitlines(keepends=True)
    spec=b"QA-HTTP-SQL-NATIVE-1\n"+exact_spec(job,model)
    assert len(rows)==14 and b"".join(rows[:6])==spec
    assert rows[6:10]==[source["sql"].stream.encode("ascii")+b"\n",
        rp.TAG.encode("ascii")+b"\n",str(PREFIX).encode("ascii")+b"\n",
        sha(model[:PREFIX])+b"\n"]
    for kind,path,ix in (("db","no_backup/studio-model-job-"+job+"/chunks.sqlite",10),
                         ("owner",OWNER,12)):
        f=source[kind];stable=j.stable_fields(rows[ix])
        assert stable[:2]==f.record.identity[1:3] and (stable[5],stable[6])==(j.owner_uid(path),61267)
        birth=j.birthtime(path)
        if birth is not None: assert birth==stable[2:4]
        assert rows[ix+1]==(" ".join(map(str,f.ctime))+"\n").encode("ascii")
    digest=sha(raw)
    print("HTTP_SQL_SOURCE_BINDING", job, source["sql"].stream, digest.decode(),
          "db",source["db"].record.identity[1:3],"owner",source["owner"].record.identity[1:3],flush=True)
    return digest

def no_banks():
    j.absent(D); j.absent(SEAL)
    assert all(not n.startswith("studio-epoch-") for n in j.entries("no_backup"))

def read_page(s,index,n,body):
    scope=sha(b"".join(epoch.contents(s,"seal").splitlines(keepends=True)[:11]))
    return epoch.verify_page(s,scope,index,n,body)

def stamp_text(stamp):
    return " ".join(map(str,stamp)).encode("ascii")


def bank_retire_permit(snapshot,pg,origin):
    """Reconstruct exact previous issuance and committed selected object stamps."""
    raw=epoch.contents(snapshot,"permit")
    issued=sha(b"ROLL-RETRY-1\n"+sha(raw)+b"\n"+stamp_text(snapshot.files[D+"/permit"].ctime)+b"\n")
    index=str(pg.epoch%2)
    fields=[b"ROLL-RETIRE-1",pg.scope,pg.key,str(pg.size).encode("ascii"),pg.pin,origin,issued,
            stamp_text(snapshot.files[D+"/page"+index].ctime),stamp_text(snapshot.files[D+"/bank"+index].ctime)]
    return sha(b"\n".join(fields)+b"\n")


def receipt_lines(raw, length, magic):
    assert 0<len(raw)<=4096 and raw.endswith(b"\n"),"missing or oversized receipt"
    rows=raw.split(b"\n")
    assert len(rows)==length+1 and rows[-1]==b"" and rows[0]==magic,"noncanonical retirement receipt"
    assert epoch.hex64(rows[-2]) and sha(b"\n".join(rows[:-2])+b"\n")==rows[-2],"invalid retirement receipt checksum"
    return rows[:-1]


def change_fields(raw):
    assert re.fullmatch(rb"[1-9][0-9]* [1-9][0-9]* [1-9][0-9]* (?:0|[1-9][0-9]*)",raw)
    a=tuple(map(int,raw.split()))
    assert a[3]<10**9 and all(x<=2**63-1 for x in a)
    return a


def retire_receipt(permit,decision,job,key,origin,bank_ticket,committed):
    assert str(uuid.UUID(job))==job and all(epoch.hex64(x) for x in (key,origin,bank_ticket))
    common=[job.encode("ascii"),key,origin,bank_ticket]
    rows=receipt_lines(permit.record.body,9,b"OWNER-RETIRE-PERMIT-1")
    assert rows[1:5]==common,"retirement permit wrong generation, source or stage"
    pstamp,dstamp=(j.stable_fields(x+b"\n") for x in rows[5:7]);blank=change_fields(rows[7])
    assert stat.S_IMODE(permit.record.identity[0])==0o400 and permit.record.identity[4]==1
    assert pstamp[:2]==permit.record.identity[1:3]==permit.ctime[:2] and pstamp[6]==61267
    assert dstamp[:2]==decision.record.identity[1:3]==decision.ctime[:2]==blank[:2] and dstamp[6]==61267
    assert permit.record.identity[1:3]!=decision.record.identity[1:3] and decision.record.identity[4]==1
    offer=sha(b"OWNER-RETIRE-OFFER-1\n"+sha(permit.record.body)+b"\n"+stamp_text(permit.ctime)+b"\n")
    if not committed:
        assert not decision.record.body and stat.S_IMODE(decision.record.identity[0])==0o600
        assert decision.ctime==blank,"blank decision changed before commitment"
    else:
        rows=receipt_lines(decision.record.body,7,b"OWNER-RETIRE-DECISION-1")
        assert rows[1:6]==common+[offer],"decision not committed to this exact offer"
        assert stat.S_IMODE(decision.record.identity[0])==0o400 and decision.ctime[2:]>blank[2:],"unqualified decision issuance"
    return offer,pstamp,dstamp


def retirement_snapshot(job,key,origin,bank_ticket,committed):
    permit,decision=physical(RETIRE_PERMIT,4096),physical(RETIRE_DECISION,4096)
    offer,*tuples=retire_receipt(permit,decision,job,key,origin,bank_ticket,committed)
    for path,identity in zip((RETIRE_PERMIT,RETIRE_DECISION),tuples):
        assert identity[5]==j.owner_uid(path)
        b=j.birthtime(path)
        if b is not None:assert b==identity[2:4]
    assert marker_text("retirement-offer")==offer.decode("ascii"),"instrumented explicit choice disagrees with independent permit"
    print("RETIREMENT_"+("COMMITTED" if committed else "OFFERED"),"generation",job,"bank",key.decode(),
        "stage_permit",bank_ticket.decode(),"offer",offer.decode(),"permit",permit.ctime,
        "decision",decision.ctime,flush=True)
    return permit,decision,offer


def no_retirement():
    for path in (RETIRE_PERMIT,RETIRE_DECISION):j.absent(path)


def provider_journal():
    records_on_disk=private_inventory("shared_prefs")
    base=PROVIDER_JOURNAL.split("/")[-1]
    assert "studio_owned_fixture_qa.xml" in records_on_disk,"unqualified private preference directory"
    assert not any((base+s) in records_on_disk for s in (".bak",".new",".tmp"))
    if base not in records_on_disk:return {}
    raw=j.record(PROVIDER_JOURNAL,cap=65536).body
    assert b"<!" not in raw
    root=ET.fromstring(raw)
    assert root.tag=="map" and not root.attrib and not (root.text or "").strip()
    records={}
    for entry in root:
        name=entry.get("name")
        assert name and name not in records and not len(entry) and not (entry.tail or "").strip()
        if entry.tag=="long":
            assert set(entry.attrib)=={"name","value"} and not (entry.text or "").strip()
            records[name]=int(entry.get("value"))
        else:
            assert entry.tag=="string" and set(entry.attrib)=={"name"}
            records[name]=entry.text or ""
    return records


def volume_direct(exe,c,challenge):
    r=subprocess.run(["adb","shell","-T","run-as",j.cold.PACKAGE,exe,c.selected],
                     stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,timeout=10,check=False)
    # No assumption that a run-as command has the app's external-storage view.
    # In particular never turn a nonzero ls/test/exec into "no stage".
    words=r.stdout.strip().split()
    print("VOLUME_DIRECT",c.selected,"rc",r.returncode,"fields",words[:9],"stderr",r.stderr[:500],flush=True)
    return volume.observation(r.returncode,r.stdout,r.stderr,c,challenge)


def private_inventory(path):
    # Positive parent enumeration: an inaccessible or linked private directory is not empty.
    def ident():
        s=j.adb("stat","-c","%f:%d:%i",path,timeout=6).stdout.strip()
        m=re.fullmatch(r"([a-fA-F0-9]+):([1-9][0-9]*):([1-9][0-9]*)",s)
        assert m and stat.S_ISDIR(int(m[1],16)),(path,s)
        return s
    before=ident()
    rows=j.adb("ls","-1A",path,timeout=8).stdout.splitlines()
    assert len(rows)<=64 and len(set(rows))==len(rows) and before==ident(),path
    return set(rows)


def quiet_private_models():
    root="files/studio"
    names=private_inventory(root)
    assert {"projects","audio"}<=names
    for n in ("models","studio-models"):
        if n in names:
            actual=private_inventory(root+"/"+n)
            assert not any(x.startswith(PROVIDER_NAME) or x.lower().endswith(".part") or
                (x.startswith(".studio-model-restore-") and x.lower().endswith(".partial")) for x in actual),n


def stage_view(mode,token=None,row_id=None):
    assert QUALIFIED_VOLUME is not None and PROVIDER_DIR==QUALIFIED_VOLUME[0].selected
    c,challenge,handle=QUALIFIED_VOLUME
    quiet_private_models()
    nonce=secrets.token_hex(16)
    active=j.cold.package_pids()
    args=["adb","shell","am","broadcast","--user","0","--include-stopped-packages","--receiver-foreground",
          "-n","com.studiosubtitle/.StageWitnessReceiver","-a","com.studiosubtitle.qa.OBSERVE",
          "--es","mode",mode,"--es","nonce",nonce,"--es","session",handle]
    if token is not None:
        assert str(uuid.UUID(token))==token
        args+=["--es","token",token]
    res=subprocess.run(args,capture_output=True,text=True,timeout=25)
    assert res.returncode==0 and not res.stderr.strip(),"ordered receiver transport failed"
    after=j.cold.package_pids()
    assert set(after)<=set(active),"read-only observer launched an unexpected default process"
    got=stage_oracle.parse(res.stdout,nonce,c,challenge,active+after,mode,token,row_id)
    print("QUALIFIED_PROVIDER_VIEW",mode,"receiver",got.process,"reader",got.reader,"default_process",active,
        "original_directory_and_marker",c.ids,"observed_node",got.identity,"read_through_eof",got.size,
        "actual_R_prefix",got.prefix,"real_OS_row_bytes",got.count,"read_sha256",got.digest,flush=True)
    return got


def provider_quiet():
    stage_view("quiet")
    assert provider_journal()=={},"provider journal existed before retirement"
    for suffix in (".bak",".new",".tmp"):j.absent(PROVIDER_JOURNAL+suffix)


def successor_journal():
    f=physical(PROVIDER_JOURNAL,4096)
    values=provider_journal()
    assert physical(PROVIDER_JOURNAL,4096)==f,"provider journal changed while reading"
    return values,(*f.record.identity[1:3],sha(f.record.body).decode("ascii"))

def provider_admitted():
    raw=marker_text("provider-id");assert raw and re.fullmatch(r"[1-9][0-9]*",raw)
    rowid=int(raw);token=marker_text("provider-token");assert token and str(uuid.UUID(token))==token
    # ID returned by the actual Android enqueue call must agree with the sole
    # independently queried binder row, despite durable journal still at -2.
    before=successor_journal()
    preparing_oracle.checked_journal(before,rowid=rowid,token=token,preparing=True)
    live=stage_view("stage",token,rowid)
    assert successor_journal()==before,"PREPARING changed during independent Android row read"
    print("ACTUAL_ACCEPTED_ENQUEUE_WITH_PREPARING","row",rowid,"token",token,
          "journal",before,"stage",live.identity,"actual prefix",live.prefix,"row counter",live.count,flush=True)
    return live,token,rowid,before


def provider_completed(staged):
    live,token,rowid=staged
    final=stage_view("final",token,rowid)
    stage_oracle.same_install(live,final)
    assert provider_journal()=={},"the completed provider journal was not cleared"
    print("PROVIDER_FINAL_READBACK",final.size,final.digest,final.identity,"same staged inode",flush=True)


def main():
    global PROBE,PROVIDER_DIR,QUALIFIED_VOLUME
    assert os.environ["ANDROID_SERIAL"]=="emulator-5554"
    runner=Path(os.environ["RUNNER_TEMP"])
    fixture=runner/"whisperseg-qa"
    model=(fixture/"detector.onnx").read_bytes()
    assert len(model)==rp.TOTAL
    j.adb("mkdir","-p","cache/whisperseg-stop-qa",timeout=5)
    for n in ("unused-generator","silence.wav"):
        stage(fixture/n,"cache/whisperseg-stop-qa/"+n)
    challenge=secrets.token_bytes(48)
    challenge_file=runner/"volume-qa-challenge"
    with challenge_file.open("xb") as f:f.write(challenge)
    stage(challenge_file,"cache/volume-qa-challenge")
    # A disposable session handle authorizes only these read-only observation commands.
    # The receiver does not receive the marker bytes or their digest.
    handle=secrets.token_hex(16)
    handle_file=runner/"stage-witness-session"
    with handle_file.open("xb") as f:f.write(handle.encode("ascii"))
    stage(handle_file,"cache/stage-witness-session")
    volume_exe=installed_probe("libqa_volumeprobe.so")
    PROBE=installed_probe()
    assert not j.cold.package_pids()
    seen=set()
    # Never stage the ONNX asset on Android. The only path supplying those bytes is
    # a fixed, bounded HTTP peer on an adb reverse which exists only for Start/Resume.
    expected_wire=[rp.FIRST,rp.range_request(PREFIX)]
    with rp.Peer([rp.Response(0,PREFIX,"hold"),rp.Response(PREFIX,len(model)-PREFIX)],
                 body=model) as peer,j.prior.reverse(37372,peer.server.server_port):
        with case("volumeWitnessAtPipelinePause") as proc:
            pid=barrier(proc,"volume-ready",seen)
            uid=int(j.adb("id","-u",timeout=5).stdout.strip())
            c=volume.coordinate(marker_text("volume-context"),pid,uid)
            child=volume.positive(marker_text("volume-child"),c,challenge)
            print("VOLUME_CONTEXT",json.dumps(c.facts,sort_keys=True),"matches_previous_literal",c.selected==volume.HISTORICAL,
                  "child_pid",child,"independent_bytes",len(challenge),"sha256",sha(challenge).decode(),
                  "enumerated_and_negative_errno",errno.ENOENT,flush=True)
            qualified,op,code=volume_direct(volume_exe,c,challenge)
            if not qualified:
                print("HOST_VOLUME_UNQUALIFIED",op,code,errno.errorcode.get(code,"UNKNOWN"),
                      "reported by actual syscall; no inference of empty directory",flush=True)
            assert c.mounted,"full handoff requires positively qualified mounted external directory"
            PROVIDER_DIR=c.selected;QUALIFIED_VOLUME=(c,challenge,handle)
            provider_quiet()
            signal("allow-volume-pipeline")
            barrier(proc,"http-paused",seen,pid)
            job=marker_text("selected-job");assert job and str(uuid.UUID(job))==job
            assert peer.closed[0].wait(5), "Pause did not close the original HTTP socket"
            assert peer.requests==expected_wire[:1] and peer.offered==[(0,0,PREFIX)]
            no_banks()
            paused=job_record(job,model,PREFIX)
            admission=physical(ADMISSION,0)
            child2=volume.positive(marker_text("volume-child-paused"),c,challenge)
            assert child2!=child
            print("VOLUME_PAUSED_READ",pid,"second_reader",child2,"same nodes",c.ids,"same 48 bytes",
                  "SQLite committed",PREFIX,"of",len(model),"requests",len(peer.requests),flush=True)
            no_retirement()
            provider_quiet()
            probe(paused,job=job)
            kill("paused-transfer",proc,pid);seen.add(pid)
        assert job_record(job,model,PREFIX)==paused
        provider_quiet();no_retirement()
        with case("resumeHttpAndKillTerminalCopy") as proc:
            pid=barrier(proc,"cold-paused",seen)
            assert marker_text("selected-job")==job
            assert job_record(job,model,PREFIX)==paused
            probe(paused,job=job);no_banks();no_retirement();provider_quiet()
            assert peer.requests==expected_wire[:1], "cold inspection issued network request"
            signal("allow-http-resume")
            barrier(proc,"writer-active",seen,pid)
            assert peer.requests==expected_wire and peer.offered==[(0,0,PREFIX),(1,PREFIX,len(model)-PREFIX)]
            terminal=job_record(job,model,len(model))
            for k in ("owner","lock"): assert paused[k]==terminal[k]
            assert paused["db"].record.identity[1:3]==terminal["db"].record.identity[1:3]
            rp.advanced(paused["sql"],terminal["sql"],PREFIX,len(model),body=model)
            origin=source_binding(job,model,terminal)
            dirty=epoch.snapshot()
            # No further HTTP request is allowed in the remaining native phases.
            # Verify exact DB-to-roll binding rather than trusting a selected installed file.
            assert epoch.contents(dirty,"seal").splitlines()[1]==origin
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
            probe(terminal,pid,"WRITE",job=job)
            no_retirement();provider_quiet()
            kill("writer",proc,pid);seen.add(pid)
        assert peer.requests==expected_wire
    assert not j.cold.adb("reverse","--list",timeout=5).stdout.strip(), "HTTP reverse still open"
    assert epoch.snapshot()==dirty and job_record(job,model,len(model))==terminal
    no_retirement();provider_quiet()
    probe(dirty);probe(terminal,job=job)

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
        assert job_record(job,model,len(model))==terminal
        held_descriptor(ready,pid,pg)
        probe(ready,pid,"READ")
        probe(terminal,pid,"WRITE",job=job)
        assert alive(pid,proc)
        barrier(proc,"retirement-native-blocked",seen,pid)
        no_retirement();provider_quiet()
        signal("allow-before-close")
        barrier(proc,"after-close",seen,pid)
        assert mark("finished")!=pid
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        held_descriptor(ready,pid,pg)
        probe(ready,pid,"READ")
        probe(terminal,pid,"WRITE",job=job)
        assert alive(pid,proc)
        no_retirement();provider_quiet()
        signal("allow-after-close")
        # Exact source close before running=false/refresh, while the process lives.
        # Read the unchanged per-job inode from OUTSIDE the JVM at each held boundary.
        barrier(proc,"trace-source-closed",seen,pid)
        assert mark("finished")==pid
        source_count=seq_at("trace-source-closed")
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        probe(ready);probe(terminal,job=job)
        no_retirement();provider_quiet()
        signal("allow-trace-source")
        # The old terminal check has just refused the actual default-process writer.
        # Its thread is NOT still inside admission; the job lock is independently busy.
        barrier(proc,"trace-red",seen,pid)
        assert mark("trace-ready-held")==pid
        busy_count=seq_at("trace-red")
        assert source_count<seq_at("trace-ready-held")<busy_count
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        probe(ready);probe(terminal,pid,"WRITE",job=job)
        no_retirement();provider_quiet()
        signal("allow-trace-readiness")
        barrier(proc,"trace-refresh-done",seen,pid)
        ready_count=seq_at("trace-refresh-done")
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        probe(ready);probe(terminal,job=job)
        no_retirement();provider_quiet()
        signal("allow-trace-green")
        barrier(proc,"trace-green",seen,pid)
        done_count=seq_at("trace-green")
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        probe(ready);probe(terminal,job=job)
        no_retirement();provider_quiet()
        got=claimant_oracle.verify(claimant_log(),pid,job,busy_count,ready_count,done_count,source_count=source_count)
        assert got["readiness"].seq==seq_at("trace-ready-held")
        print("OBSERVED_STOP_CLAIMANTS",json.dumps({k:asdict(v) for k,v in got.items()},sort_keys=True),
              "boundaries",source_count,busy_count,ready_count,done_count,flush=True)
        signal("allow-trace-exit")
        success("recoverAndStopRealDetector",proc);seen.add(pid)
    assert mark("finished")==pid
    assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
    probe(ready);probe(terminal,job=job)

    no_retirement();provider_quiet()
    bank_ticket=bank_retire_permit(ready,pg,origin)
    def frozen():
        assert epoch.snapshot()==ready and job_record(job,model,len(model))==terminal
        assert source_binding(job,model,terminal)==origin
        assert physical(ADMISSION,0)==admission,"admission mutex was replaced or modified"
        assert peer.requests==expected_wire,"additional original HTTP traffic"
    # Explicitly prepare while no original stages/readers/writers remain. Kill before
    # authorization to commit: a second app process must see the exact durable offer,
    # not start a provider transfer, manufacture an owner, or repair a receipt.
    with case("prepareRetirementAndWait") as proc:
        pid=barrier(proc,"retire-prepared",seen,seconds=240)
        frozen();provider_quiet();probe(ready);probe(terminal,job=job)
        prepared=retirement_snapshot(job,pg.key,origin,bank_ticket,False)
        assert len({prepared[0].ctime[:2],prepared[1].ctime[:2],terminal["owner"].ctime[:2],
                    terminal["db"].ctime[:2],terminal["lock"].ctime[:2],admission.ctime[:2]})==6
        kill("prepared-retirement",proc,pid);seen.add(pid)
    frozen();provider_quiet();assert retirement_snapshot(job,pg.key,origin,bank_ticket,False)==prepared
    with case("commitRetirementAndWait") as proc:
        pid=barrier(proc,"retire-cold-held",seen,seconds=240)
        frozen();provider_quiet();probe(ready);probe(terminal,job=job)
        assert retirement_snapshot(job,pg.key,origin,bank_ticket,False)==prepared
        signal("allow-retire-commit")
        barrier(proc,"retire-committed",seen,pid,seconds=240)
        frozen();provider_quiet();probe(ready);probe(terminal,job=job)
        committed=retirement_snapshot(job,pg.key,origin,bank_ticket,True)
        assert committed[0]==prepared[0] and committed[2]==prepared[2],"permit was rewritten"
        assert committed[1].ctime[:2]==prepared[1].ctime[:2],"decision inode was recycled"
        kill("committed-retirement",proc,pid);seen.add(pid)
    frozen();provider_quiet();assert retirement_snapshot(job,pg.key,origin,bank_ticket,True)==committed
    # Fresh process seeks legacy/provider admission for an unrelated neutral model.
    # The original SQL, owner marker, native bank and both retirement artifacts must
    # all remain byte/physical-identity identical throughout its lifecycle.
    # The successor socket is hosted outside ALL app processes. Keep the same
    # request held through literal kill, independent cold inventory, and observer.
    with successor_peer.Peer() as successor,j.prior.reverse(37371,successor.server.server_port):
        def check_wire(*,complete=False):
            if complete:successor.assert_complete()
            else:successor.assert_held()
            successor_oracle.verify_peer(successor.connections,len(successor.requests),successor.flushed,complete=complete)
            print("SUCCESSOR_HTTP",successor.connections,successor.requests,"offered",successor.flushed,flush=True)
        def original_frozen(*,held_by_enqueue=None):
            frozen()
            assert retirement_snapshot(job,pg.key,origin,bank_ticket,True)==committed
            # Exact qualification wraps the real enqueue callback. Its genuine
            # bank and source job WRITE fences stay held across this boundary
            # and both become FREE on literal death. No resumed old writer.
            kind="WRITE" if held_by_enqueue else None
            probe(ready,held_by_enqueue,kind);probe(terminal,held_by_enqueue,kind,job=job)
        with case("coldRetiredThenProvider") as proc:
            killed=barrier(proc,"provider-admitted",seen,seconds=240)
            assert successor.held.wait(10)
            check_wire();original_frozen(held_by_enqueue=killed)
            initial,token,rowid,before=provider_admitted()
            assert initial.size==PROVIDER_TOTAL and initial.prefix==successor_peer.PREFIX
            assert alive(killed,proc)
            check_wire()
            # Recheck both actual fences and the raw journal immediately before
            # literal SIGKILL, never signal the instrumented enqueue barrier.
            original_frozen(held_by_enqueue=killed)
            assert successor_journal()==before
            kill("accepted-enqueue-before-positive-ID-persistence",proc,killed);seen.add(killed)
        assert not j.cold.package_pids(),"a default UI process is already alive"
        original_frozen();check_wire()
        missing=stage_view("stage",token,rowid);middle=successor_journal()
        assert preparing_oracle.same_preparing(initial,missing,before_journal=before,after_journal=middle,
            rowid=rowid,token=token,old_pid=killed)==(rowid,token)
        assert not j.cold.package_pids()
        print("PREPARING_AFTER_LITERAL_KILL",killed,"same row",rowid,"same inode",missing.identity,
              "journal",middle,"actual prefix",missing.prefix,flush=True)
        with case("continueRetiredSuccessorAfterKill") as proc:
            pid=barrier(proc,"cold-successor-held",seen,seconds=180)
            original_frozen();check_wire()
            cold_stage=stage_view("stage",token,rowid);cold_journal=successor_journal()
            assert preparing_oracle.same_preparing(missing,cold_stage,before_journal=middle,after_journal=cold_journal,
                rowid=rowid,token=token,old_pid=killed,new_pid=pid)==(rowid,token)
            before_ui=watcher_oracle.parse_snapshot(marker_text("cold-before-ui-evidence"))
            print("PREPARING_COLD_OLD_GUARD_REFUSED",pid,"row",rowid,"inode",cold_stage.identity,
                  "journal",cold_journal,"actual prefix",cold_stage.prefix,"UI",before_ui,flush=True)
            signal("allow-successor-observe")
            barrier(proc,"cold-successor-observing",seen,pid)
            original_frozen();check_wire()
            reattached=stage_view("stage",token,rowid);reattached_journal=successor_journal()
            assert preparing_oracle.promoted_once(cold_stage,reattached,before_journal=cold_journal,
                after_journal=reattached_journal,rowid=rowid,token=token,old_pid=killed,new_pid=pid)==(rowid,token)
            observing_ui=watcher_oracle.parse_snapshot(marker_text("cold-ui-observing-evidence"))
            assert watcher_oracle.verify_live(before_ui,observing_ui,old_pid=killed,new_pid=pid,rowid=rowid,token=token)==(rowid,token)
            print("PREPARING_PROMOTED_BY_COLD_PIPELINE",pid,"original row",rowid,"inode",reattached.identity,
                  "journal before",cold_journal,"journal after",reattached_journal,"actual prefix",reattached.prefix,
                  "UI",observing_ui,flush=True)
            # No app process sends or stages payload bytes. Release the original host
            # HTTP socket only after the normal observe callback actually saw Downloading.
            assert alive(pid,proc)
            # The host never writes the model journal; ensure the newly bound
            # positive record remains exactly as independently read up to release.
            assert successor_journal()==reattached_journal
            signal("allow-provider-completion");successor.release.set()
            assert successor.complete.wait(60),"same successor HTTP body did not finish"
            check_wire(complete=True)
            success("continueRetiredSuccessorAfterKill",proc,240);seen.add(pid)
        assert mark("provider-complete")==pid
        original_frozen();check_wire(complete=True)
        final=stage_view("final",token,rowid)
        successor_oracle.same_final(reattached,final,old_pid=killed,new_pid=pid)
        assert provider_journal()=={}
        after_ui=watcher_oracle.parse_snapshot(marker_text("cold-ui-after-evidence"))
        assert watcher_oracle.verify_ui(before_ui,observing_ui,after_ui,old_pid=killed,new_pid=pid,rowid=rowid,token=token)==(rowid,token)
        trace=json.loads(marker_text("cold-ui-job-trace"))
        watcher_oracle.verify_job_trace(trace)
        print("ORDINARY_COLD_PIPELINE_UI_PASS",json.dumps([before_ui,observing_ui,after_ui],sort_keys=True),"actual jobTrace",trace,flush=True)
        print("PROVIDER_FINAL_READBACK",final.size,final.digest,final.identity,"same staged inode",flush=True)
        print("PREPARING_COLD_CONTINUATION_PASS","killed",killed,"cold",pid,"original row",rowid,"token",token,
              "prefix",initial.prefix,"final",final.size,"connections",successor.connections,"GETs",len(successor.requests),flush=True)
    assert not j.cold.adb("reverse","--list",timeout=5).stdout.strip()
    print("HTTP_NATIVE_OWNER_RETIREMENT_OBSERVER_PASS", "terminal",len(model),sha(model).decode(),
          "generation",job,"original_http",expected_wire,"bank_inode",ready.rows[D+"/bank1"].ino,
          "offer",committed[2].decode(),"provider",PROVIDER_TOTAL,"2 ordinary successful Android tests + 5 literal process deaths; no artifact",flush=True)

if __name__=="__main__":
    if sys.argv[1:]==["--probe-source"]: print(PROBE_C,end="")
    elif sys.argv[1:]==["--guard"]: guard()
    elif sys.argv[1:]==["--scenario"]:
        guard()
        try:main()
        except BaseException:
            # Keep raw actual events even if the causal oracle or a later handoff gate refuses.
            try:print("CLAIMANT_TRACE_ON_FAILURE",claimant_log(),flush=True)
            except Exception as e:print("CLAIMANT_TRACE_UNAVAILABLE",str(e),flush=True)
            raise
    else: raise SystemExit("expected --guard, --probe-source or --scenario")
