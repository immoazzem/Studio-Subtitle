#!/usr/bin/env python3
"""Independent ordinary-shell/run-as observer; no authority or page data enters the app."""
import hashlib, re, stat, struct, sys, uuid
from pathlib import Path
from typing import NamedTuple
ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"tools/private-generation-qa"))
import journey as j
import reader_journey as rd
import repeat_journey as rr
import slot_journey as ss
from epoch_preflight import source

D="no_backup/studio-epoch-banks"
SEAL="no_backup/studio-epoch-enrollment"
NAMES=("bank0","bank1","page0","page1","readers","intent","permit")
MAX=98333
ZERO=b"0"*64

def body(n):
    # Separate implementation of the synthetic fixture formula.
    k=1 if n in (1,3) else n%4
    return bytes((31*i+19*k+7*(i//512))%256 for i in range((24607,57391,98333,48129)[k]))

def sha(data):return hashlib.sha256(data).hexdigest().encode("ascii")
def stamp(row):return sha(" ".join(str(x) for x in row).encode("ascii"))
def hex64(b):return re.fullmatch(rb"[a-f0-9]{64}",b) is not None

class Page(NamedTuple):
    scope:bytes; epoch:int; nonce:bytes; size:int; pin:bytes; witness:bytes; previous:bytes; prevstamp:bytes; key:bytes
def parse_page(raw,scope,index):
    assert len(raw)==512 and hashlib.sha256(raw[:480]).digest()==raw[480:],"torn page"
    end=raw[:480].find(b"\x00");assert 0<end<480 and raw[end:480]==bytes(480-end),"nonzero padding"
    rows=raw[:end].split(b"\n");assert len(rows)==10 and rows[0]==b"ROLL-PAGE-1" and rows[-1]==b""
    s,n,i,size,pin,w,prev,prevstamp=rows[1:-1]
    assert s==scope and all(hex64(x) for x in (s,pin,w,prev,prevstamp))
    assert re.fullmatch(rb"0|[1-9][0-9]*",n) and re.fullmatch(rb"[1-9][0-9]*",size)
    n,size=int(n),int(size)
    assert n%2==index and n<=2**63-1 and 1<=size<=MAX
    assert str(uuid.UUID(i.decode("ascii"))).encode()==i
    return Page(s,n,i,size,pin,w,prev,prevstamp,sha(raw))

class Intent(NamedTuple):
    scope:bytes; epoch:int; target:int; parent:bytes; parent_stamp:bytes; old_page:bytes; old_page_stamp:bytes
    old_body_stamp:tuple; size:int; pin:bytes; binding:bytes; nonce:bytes; old_intent_stamp:tuple; old_permit_stamp:tuple; key:bytes

def checked_frame(raw,magic):
    assert len(raw)==512 and raw[:16]==magic.ljust(16,b"\x00") and hashlib.sha256(raw[:480]).digest()==raw[480:],"invalid fixed receipt"

def parse_intent(raw,scope):
    checked_frame(raw,b"ROLL-INTENT-1")
    assert raw[16:48].hex().encode()==scope and raw[372:480]==bytes(108),"foreign intent or padding"
    epoch,target=struct.unpack_from(">qi",raw,48);old_body_stamp=struct.unpack_from(">qqqq",raw,188)
    size=struct.unpack_from(">q",raw,220)[0]
    old_intent_stamp=struct.unpack_from(">qqqq",raw,308);old_permit_stamp=struct.unpack_from(">qqqq",raw,340)
    assert 0<=epoch<2**63-1 and target==1-epoch%2 and 1<=size<=MAX
    assert all(all(x>0 for x in stamp_tuple[:3]) and 0<=stamp_tuple[3]<10**9 for stamp_tuple in (old_body_stamp,old_intent_stamp,old_permit_stamp))
    h=lambda a:raw[a:a+32].hex().encode("ascii")
    return Intent(scope,epoch,target,h(60),h(92),h(124),h(156),old_body_stamp,size,h(228),h(260),str(uuid.UUID(bytes=raw[292:308])).encode("ascii"),old_intent_stamp,old_permit_stamp,sha(raw))

def parse_permit(raw,scope,intent,ctime):
    checked_frame(raw,b"ROLL-PERMIT-1")
    assert raw[16:48].hex().encode()==scope and raw[48:80].hex().encode()==intent.key and raw[80:112].hex().encode()==stamp(ctime)
    assert raw[112:480]==bytes(368),"nonzero permit padding"

class Physical(NamedTuple):
    record:object; ctime:tuple; mtime:tuple

class Snapshot(NamedTuple):
    rows:dict; files:dict

def snapshot():
    assert j.entries(D)==set(NAMES)
    # Fixed external registration only: reject extra enrollment or stage names.
    outer=j.adb("ls","-1A","no_backup",timeout=12).stdout.splitlines()
    assert {n for n in outer if n.startswith("studio-epoch-")}=={D.split("/")[-1],SEAL.split("/")[-1]}
    paths=[D,SEAL]+[D+"/"+n for n in NAMES]
    rows=rr.stats(paths)
    assert stat.S_ISDIR(rows[D].mode) and stat.S_IMODE(rows[D].mode)==0o700
    files={}
    for path in paths[1:]:
        cap=2048 if path==SEAL else MAX if path.rsplit("/",1)[-1].startswith("bank") else 512
        files[path]=Physical(j.record(path,cap=cap),j.creation_stamp(path),j.creation_stamp(path,modtime=True))
        f=files[path];r=rows[path]
        assert f.record.identity[:5]==(r.mode,r.dev,r.ino,r.size,r.links)
        assert (r.dev,r.ino)==f.ctime[:2]==f.mtime[:2]
        assert stat.S_IMODE(r.mode)==(0o400 if path==SEAL else 0o600)
    assert rows==rr.stats(paths)
    assert files[D+"/readers"].record.body==b""
    assert sum(rows[D+"/"+x].size for x in NAMES)<=2*MAX+2048
    return Snapshot(rows,files)

def contents(s,name):
    path=SEAL if name=="seal" else D+"/"+name
    return s.files[path].record.body

def verify_anchor(s,expected_origin):
    seal=contents(s,"seal");lines=seal.splitlines(keepends=True)
    assert len(lines)==17 and lines[0]==b"ROLL-ENROLL-2\n" and lines[1]==expected_origin+b"\n" and lines[2]==str(MAX).encode()+b"\n"
    for name,line in zip(("seal","bank0","bank1","page0","page1","intent","permit"),lines[3:8]+lines[9:11]):
        path=SEAL if name=="seal" else D+"/"+name
        f=j.stable_fields(line)
        assert f[:2]==s.files[path].record.identity[1:3] and (f[5],f[6])==(j.owner_uid(path),61267)
        birth=j.birthtime(path)
        if birth is not None:assert birth==f[2:4]
    assert lines[8]==" ".join(map(str,s.files[D+"/readers"].ctime)).encode()+b"\n"
    genesis=tuple(x.rstrip(b"\n") for x in lines[11:])
    assert all(hex64(x) for x in genesis)
    return sha(b"".join(lines[:11])),genesis

def verify_page(s,scope,i,n,expected=None):
    p=parse_page(contents(s,"page"+str(i)),scope,i)
    b=contents(s,"bank"+str(i))
    assert p.epoch==n and b==(body(n) if expected is None else expected) and p.size==len(b) and p.pin==sha(b)
    assert p.witness==stamp(s.files[D+"/bank"+str(i)].ctime)
    return p

def same_identity(a,b):
    assert set(a.rows)==set(b.rows)
    for k in a.rows:
        x,y=a.rows[k],b.rows[k]
        assert (x.mode,x.dev,x.ino,x.links)==(y.mode,y.dev,y.ino,y.links),"physical ownership changed: "+k
    assert a.rows[D]==b.rows[D]
    assert a.files[SEAL]==b.files[SEAL] and a.rows[SEAL]==b.rows[SEAL]
    assert a.files[D+"/readers"]==b.files[D+"/readers"] and a.rows[D+"/readers"]==b.rows[D+"/readers"]

def stable_path(a,b,name):
    path=D+"/"+name
    assert a.files[path]==b.files[path] and a.rows[path]==b.rows[path],"unexpected write: "+name

def verify_intent(s,prior,scope,previous,expected_source,binding):
    intent=parse_intent(contents(s,"intent"),scope)
    ix=intent.target;old=1-ix
    parse_permit(contents(s,"permit"),scope,intent,s.files[D+"/intent"].ctime)
    assert intent.epoch==previous.epoch and intent.parent==previous.key
    assert intent.parent_stamp==stamp(prior.files[D+"/page"+str(old)].ctime)
    assert intent.old_page==sha(contents(prior,"page"+str(ix))) and intent.old_page_stamp==stamp(prior.files[D+"/page"+str(ix)].ctime)
    assert intent.old_body_stamp==prior.files[D+"/bank"+str(ix)].ctime
    assert (intent.old_intent_stamp,intent.old_permit_stamp)==(prior.files[D+"/intent"].ctime,prior.files[D+"/permit"].ctime)
    assert (intent.size,intent.pin,intent.binding)==(len(expected_source),sha(expected_source),binding)
    return intent

def verify_epoch(s,scope,genesis,n,prior=None,expected=None):
    ix=n%2;old=1-ix;pg=verify_page(s,scope,ix,n,expected)
    if n==0:
        assert pg.previous==pg.prevstamp==ZERO and contents(s,"bank1")==contents(s,"page1")==b""
        assert contents(s,"intent")==contents(s,"permit")==b""
        assert genesis==(pg.key,stamp(s.files[D+"/page0"].ctime),stamp(s.files[D+"/bank1"].ctime),stamp(s.files[D+"/page1"].ctime),stamp(s.files[D+"/intent"].ctime),stamp(s.files[D+"/permit"].ctime))
    else:
        prev=verify_page(s,scope,old,n-1)
        assert pg.previous==prev.key and pg.prevstamp==stamp(s.files[D+"/page"+str(old)].ctime)
        assert pg.nonce!=prev.nonce
        same_identity(prior,s)
        for name in ("bank","page"):stable_path(prior,s,name+str(old))
    return pg

def pending_only(s,prior):
    same_identity(prior,s)
    for name in ("bank0","bank1","page0","page1"):stable_path(prior,s,name)
    assert contents(s,"intent")!=contents(prior,"intent") and contents(s,"permit")!=contents(prior,"permit")

def dirty_only(s,prior,expected):
    same_identity(prior,s)
    for name in ("bank0","page0","page1","intent","permit"):stable_path(prior,s,name)
    assert contents(s,"bank1")==expected[:4096]+body(5)[4096:]
    assert contents(s,"bank1")!=contents(prior,"bank1")
    assert s.files[D+"/bank1"].ctime!=prior.files[D+"/bank1"].ctime

def epochs(job,db,peer,seen,frozen):
    ss.absent(D);ss.absent(SEAL)
    # Derive the enrollment anchor from independently verified prior root bytes,
    # not from an enrollment receipt or a publisher-supplied expected value.
    root=rr.snapshot(j.DIR)
    original=rr.accepted_binding(job,root["active"].body.removeprefix(b"PG-ACTIVE-1\n"),root["base.creation"].body,root["retire.issuance"].body,root["retired"].body)
    legacy=sha(j.record(ss.ORIGIN,cap=1024).body)
    expected_origin=sha(b"ROLL-ANDROID-ORIGIN-1\n"+job.encode()+b"\n"+original+b"\n"+legacy+b"\n")
    history=[];pages=[];context={};dirty={}
    def unchanged_originals(pid):
        # The previous slot scenario's cold assertion independently checks both exact
        # selected bodies, external receipts, legacy, terminal DB and literal two GETs.
        frozen(pid)
    def step(n,pid):
        unchanged_originals(pid);s=snapshot()
        if n==0:context["scope"],context["genesis"]=verify_anchor(s,expected_origin)
        pg=verify_epoch(s,context["scope"],context["genesis"],n,history[-1] if history else None)
        assert all(pg.key!=p.key and pg.nonce!=p.nonce for p in pages),"ticket or generation replay"
        if n:
            receipt=verify_intent(s,history[-1],context["scope"],pages[-1],body(n),ZERO)
            assert receipt.nonce==pg.nonce
        if n==3:assert pg.pin==pages[1].pin and pg.size==pages[1].size
        history.append(s);pages.append(pg)
        print("ROLLING_EPOCH",n,"pid",pid,"bank",n%2,"body",pg.size,"sha256",pg.pin.decode(),"ticket",pg.key.decode(),"bytes-inside",sum(s.rows[D+"/"+name].size for name in NAMES),"allocated",rr.sum_alloc(s.rows),"files",[(name,s.rows[D+"/"+name].ino,s.rows[D+"/"+name].size,s.rows[D+"/"+name].allocated) for name in NAMES],flush=True)
    phases=[]
    def hold(pid):
        unchanged_originals(pid);assert snapshot()==history[-1]
    for n in range(7):
        phases.append((f"epoch-bank-{n}",lambda pid,x=n:step(x,pid)))
        if n==1:phases.append(("epoch-bank-refused",hold))
        if n==3:phases.append(("epoch-bank-aba",hold))
    rd.reader_case("epochBanksRotate",phases,seen)
    rd.reader_case("epochBanksCold",[("epoch-bank-cold",hold)],seen)
    def intent_then_partial(pid):
        # One instrumentation PID, two externally witnessed boundaries. Release only the
        # first; rd.reader_case SIGKILLs the same process at the second while it awaits kill.
        unchanged_originals(pid);start=snapshot();pending_only(start,history[-1]);dirty["intent"]=start
        triplet=j.capture_external_context(pid);j.verify_external_context(job,db,triplet,True)
        source_binding=sha(b"ROLL-ANDROID-TERMINAL-1\n"+job.encode()+b"\n"+original+b"\n"+triplet[1]+b"\n"+str(j.TOTAL).encode()+b"\n"+sha(j.BODY)+b"\n")
        receipt=verify_intent(start,history[-1],context["scope"],pages[-1],j.BODY,source_binding)
        dirty["receipt"]=receipt
        print("ROLLING_DURABLE_INTENT",pid,"epoch",receipt.epoch,"target",receipt.target,"pin",receipt.pin.decode(),"terminal-binding",source_binding.decode(),"intent",receipt.key.decode(),"bank-bytes-unchanged",flush=True)
        release="files/qa-reader-release-epoch-bank-intent";j.absent(release);j.adb("touch",release,timeout=5)
        def ack():
            raw=j.adb("cat","files/qa-reader-barrier-epoch-bank-dirty",check=False,timeout=4)
            return raw.returncode==0 and raw.stdout.strip()==pid and j.cold.package_pids()==[pid]
        j.cold.wait_for("same live PID wrote exactly 4096 original SQLite bytes",ack,100)
        unchanged_originals(pid);s=snapshot();dirty_only(s,start,j.BODY);dirty["live"]=s
        print("ROLLING_DIRTY",pid,"inactive",1,"overwritten",4096,"preserved-selected",pages[-1].pin.decode(),"dirty-digest",sha(contents(s,"bank1")).decode(),flush=True)
    rd.reader_case("epochBanksInterrupted",[("epoch-bank-intent",intent_then_partial)],seen,kill=True)
    assert snapshot()==dirty["live"]
    def held(pid):
        unchanged_originals(pid);assert snapshot()==dirty["live"]
        print("ROLLING_COLD_HOLD",pid,"no repair, no publication, exact dirty bytes retained; selected body and original intact",flush=True)
    rd.reader_case("epochBanksColdHold",[("epoch-bank-held",held)],seen)
    assert snapshot()==dirty["live"]
    def retry(pid):
        unchanged_originals(pid);s=snapshot();same_identity(dirty["live"],s)
        for name in ("bank0","page0","intent","permit"):stable_path(dirty["live"],s,name)
        pg=verify_epoch(s,context["scope"],context["genesis"],7,history[-1],j.BODY)
        assert pg.nonce==dirty["receipt"].nonce and pg.pin==sha(j.BODY) and pg.size==24607
        dirty["recovered"]=s;history.append(s)
        print("ROLLING_EXPLICIT_RETRY",pid,"epoch",pg.epoch,"selected",pg.size,"sha256",pg.pin.decode(),"preserved-prior-bank",pages[-1].size,"terminal-db",len(db.blob),"wire-requests",len(peer.requests),flush=True)
    rd.reader_case("epochBanksExplicitRetry",[("epoch-bank-retry-ready",held),("epoch-bank-retried",retry)],seen)
    def recovered(pid):
        unchanged_originals(pid);assert snapshot()==dirty["recovered"]
        print("ROLLING_RECOVERY_COLD",pid,"same full bytes, all issued metadata unchanged",flush=True)
    rd.reader_case("epochBanksColdRecovered",[("epoch-bank-recovered-cold",recovered)],seen)
    assert snapshot()==dirty["recovered"]
    print("ROLLING_RESULT epochs=8 files=7 permanent inodes; exact refusal/cold snapshots, literal dirty-stage kill, explicit terminal retry, original and two GETs preserved. Observed peak logical",max(sum(s.rows[D+"/"+n].size for n in NAMES) for s in history),"peak allocated including enrollment and directory",max(rr.sum_alloc(s.rows) for s in history+[dirty["intent"],dirty["live"]]),flush=True)

if __name__=="__main__":
    ss.source=source
    ss.main(after_cold=epochs)
