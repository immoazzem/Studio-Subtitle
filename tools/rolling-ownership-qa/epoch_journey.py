#!/usr/bin/env python3
"""Independent ordinary-shell/run-as observer; no authority or page data enters the app."""
import hashlib, re, stat, sys, uuid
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
NAMES=("bank0","bank1","page0","page1","readers")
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
    assert sum(rows[D+"/"+x].size for x in NAMES)<=2*MAX+1024
    return Snapshot(rows,files)

def contents(s,name):
    path=SEAL if name=="seal" else D+"/"+name
    return s.files[path].record.body

def verify_anchor(s,expected_origin):
    seal=contents(s,"seal");lines=seal.splitlines(keepends=True)
    assert len(lines)==13 and lines[0]==b"ROLL-ENROLL-1\n" and lines[1]==expected_origin+b"\n" and lines[2]==str(MAX).encode()+b"\n"
    for name,line in zip(("seal","bank0","bank1","page0","page1"),lines[3:8]):
        path=SEAL if name=="seal" else D+"/"+name
        f=j.stable_fields(line)
        assert f[:2]==s.files[path].record.identity[1:3] and (f[5],f[6])==(j.owner_uid(path),61267)
        birth=j.birthtime(path)
        if birth is not None:assert birth==f[2:4]
    assert lines[8]==" ".join(map(str,s.files[D+"/readers"].ctime)).encode()+b"\n"
    genesis=tuple(x.rstrip(b"\n") for x in lines[9:])
    assert all(hex64(x) for x in genesis)
    return sha(b"".join(lines[:9])),genesis

def verify_page(s,scope,i,n):
    p=parse_page(contents(s,"page"+str(i)),scope,i)
    b=contents(s,"bank"+str(i))
    assert p.epoch==n and b==body(n) and p.size==len(b) and p.pin==sha(b)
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

def verify_epoch(s,scope,genesis,n,prior=None):
    ix=n%2;old=1-ix;pg=verify_page(s,scope,ix,n)
    if n==0:
        assert pg.previous==pg.prevstamp==ZERO and contents(s,"bank1")==contents(s,"page1")==b""
        assert genesis==(pg.key,stamp(s.files[D+"/page0"].ctime),stamp(s.files[D+"/bank1"].ctime),stamp(s.files[D+"/page1"].ctime))
    else:
        prev=verify_page(s,scope,old,n-1)
        assert pg.previous==prev.key and pg.prevstamp==stamp(s.files[D+"/page"+str(old)].ctime)
        assert pg.nonce!=prev.nonce
        same_identity(prior,s)
        for name in ("bank","page"):stable_path(prior,s,name+str(old))
    return pg

def dirty_only(s,prior):
    same_identity(prior,s)
    for name in ("bank0","page0","page1"):stable_path(prior,s,name)
    assert contents(s,"bank1")==body(7)[:4096]+body(5)[4096:]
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
    def partial(pid):
        unchanged_originals(pid);s=snapshot();dirty_only(s,history[-1]);dirty["live"]=s
        print("ROLLING_DIRTY",pid,"inactive",1,"overwritten",4096,"preserved-selected",pages[-1].pin.decode(),"dirty-digest",sha(contents(s,"bank1")).decode(),flush=True)
    rd.reader_case("epochBanksInterrupted",[("epoch-bank-dirty",partial)],seen,kill=True)
    assert snapshot()==dirty["live"]
    def held(pid):
        unchanged_originals(pid);assert snapshot()==dirty["live"]
        print("ROLLING_COLD_HOLD",pid,"no repair, no publication, exact dirty bytes retained; selected body and original intact",flush=True)
    rd.reader_case("epochBanksColdHold",[("epoch-bank-held",held)],seen)
    assert snapshot()==dirty["live"]
    print("ROLLING_RESULT epochs=7 files=5 permanent inodes; exact refusal/cold snapshots, literal dirty-stage kill, original and two GETs preserved. Observed peak logical",max(sum(s.rows[D+"/"+n].size for n in NAMES) for s in history),"peak allocated including enrollment and directory",max(rr.sum_alloc(s.rows) for s in history+[dirty["live"]]),flush=True)

if __name__=="__main__":
    ss.source=source
    ss.main(after_cold=epochs)
