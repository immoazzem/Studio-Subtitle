"""Reference arbiter for one already-paused, app-owned Linux QA asset.
Not imported into the Android project. No network, enqueue, install, cleanup or transfer authority.
"""
import contextlib
import dataclasses
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import uuid

from shapes import Asset, Budget, Demand, Prefix, Row, View

MAX = (1 << 63) - 1
FLOOR = 32 << 20
NOFOLLOW = os.O_NOFOLLOW | os.O_NONBLOCK


class Refused(Exception):
    pass


def need(condition, reason='RECONCILE'):
    if not condition:
        raise Refused(reason)


def lng(x):
    need(type(x) is int and 0 <= x <= MAX)
    return x


def rounded(n, unit):
    # No intermediate addition of (unit-1) to a near-MAX input.
    blocks, tail = divmod(lng(n), unit)
    return lng((blocks + bool(tail)) * unit)


def add(*amounts):
    return lng(sum(lng(x) for x in amounts))


def asset(a):
    need(isinstance(a, Asset) and type(a.name) is str
         and re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]{0,126}\.(?:bin|gguf|onnx)',a.name)
         and type(a.source) is str and 0 < len(a.source) <= 4096
         and type(a.pin) is str and re.fullmatch(r'[a-f0-9]{64}',a.pin) and lng(a.total)>0)


def generation(s):
    need(type(s) is str and str(uuid.UUID(s)) == s)
    return s


def checked_dir(p, dev):
    s=p.lstat()
    need(stat.S_ISDIR(s.st_mode) and s.st_dev == dev)


def key(s):
    return (s.st_dev,s.st_ino)


def state(s):
    return (key(s), s.st_size, s.st_blocks, s.st_mtime_ns, s.st_ctime_ns)


def materialized(p, identity, count, unit, dev, digest=None, links=1):
    """Credit only dense, unshared-name, same-volume append stages already reflected by statvfs."""
    lng(count)
    fd=os.open(p,os.O_RDONLY|NOFOLLOW)
    try:
        s=os.fstat(fd)
        need(stat.S_ISREG(s.st_mode) and s.st_nlink==links and s.st_dev==dev and key(s)==identity and s.st_size==count)
        credit=rounded(count,unit)
        if count:
            # Necessary checks for the stated local non-CoW fixture, not a portable allocation oracle.
            # Reject unknown hole reporting, pre-sized sparse stages or uncaptured physical allocation.
            need(os.lseek(fd,0,os.SEEK_DATA)==0 and os.lseek(fd,0,os.SEEK_HOLE)>=count
                 and lng(s.st_blocks*512)>=credit)
        if digest is not None:
            os.lseek(fd,0,os.SEEK_SET)
            h=hashlib.sha256()
            while b:=os.read(fd,8192):
                h.update(b)
            need(h.hexdigest()==digest)
        need(state(s)==state(os.fstat(fd))==state(p.lstat()))
        return credit, state(s)
    finally:
        os.close(fd)


def app_prefix(root, owner, dev, unit):
    need(isinstance(owner,Prefix))
    a=owner.asset
    asset(a); generation(owner.gen)
    need(0<lng(owner.offset)<a.total and type(owner.digest) is str and re.fullmatch(r'[a-f0-9]{64}',owner.digest))
    group=root/'owned'/a.name
    checked_dir(group,dev)
    p=group/(owner.gen+'.part')
    _,w=materialized(p,owner.key,owner.offset,unit,dev,owner.digest)
    return w


def collect(root, owner, read, unit, dev, candidate_key, candidate_count, requests):
    v=read()
    pref = app_prefix(root,owner,dev,unit)
    need(isinstance(v,View))
    rows={r.row:r for r in v.provider if isinstance(r,Row)}
    need(len(rows)==len(v.provider)==len(v.journal))
    seen={owner.asset.name.casefold()}
    sources={owner.asset.source}
    inodes={pref[0]}
    ids=set()
    witnesses=[]
    future=0
    for j in v.journal:
        need(isinstance(j,Demand))
        a=j.asset
        asset(a)
        need(a.name.casefold() not in seen and a.source not in sources and lng(j.row)>0 and j.row not in ids and j.row in rows)
        seen.add(a.name.casefold()); sources.add(a.source); ids.add(j.row)
        g='' if j.gen is None else '.'+generation(j.gen)
        path=root/'legacy'/(a.name+g+'.part')
        r=rows[j.row]
        need(lng(r.row)==j.row and r.source==a.source and r.gen==j.gen and r.dest==str(path))
        need(lng(r.declared_total)==a.total and r.status in ('PENDING','RUNNING','PAUSED','SUCCESSFUL')
             and lng(r.count)<=a.total
             and (r.status!='SUCCESSFUL' or r.count==a.total))
        if j.key is None:
            # A positively identified pending row with no stage and zero bytes can cost its entire pin.
            need(j.gen is not None and r.status=='PENDING' and r.count==0)
            try:
                path.lstat()
            except FileNotFoundError:
                pass
            else:
                raise Refused('RECONCILE')
            occupied,w=0,None
        else:
            occupied,w=materialized(path,j.key,r.count,unit,dev)
            need(w[0] not in inodes)
            inodes.add(w[0])
        future=add(future,rounded(a.total,unit)-occupied)
        witnesses.append((j,r,w))
    need(ids==rows.keys())
    cstage=None
    used=0
    if candidate_key is not None:
        p=root/'arb'/(owner.gen+'.candidate')
        need(lng(candidate_count)<=owner.asset.total and candidate_key not in inodes)
        used,cstage=materialized(p,candidate_key,candidate_count,unit,dev,links=2)
    pending=0
    batch=tuple(requests)
    for a in batch:
        asset(a)
        need(a.name.casefold() not in seen and a.source not in sources)
        seen.add(a.name.casefold()); sources.add(a.source)
        pending=add(pending,rounded(a.total,unit))
    candidate=rounded(owner.asset.total,unit)-used
    total=add(FLOOR,future,candidate,pending)
    return (future,candidate,pending,total),(pref,cstage,tuple(sorted(witnesses,key=lambda x:x[0].row)),batch)


@contextlib.contextmanager
def volume_lock(arb,dev):
    # One fixed, app-configured directory per volume, never one lock per model or attempt.
    fd=os.open(arb/'lock',os.O_CREAT|os.O_RDWR|NOFOLLOW,0o600)
    try:
        s=os.fstat(fd)
        need(stat.S_ISREG(s.st_mode) and s.st_nlink==1 and s.st_dev==dev)
        fcntl.flock(fd,fcntl.LOCK_EX)
        need(key(s)==key((arb/'lock').lstat()))
        yield
    finally:
        os.close(fd)


@contextlib.contextmanager
def prefix_lease(root,owner,dev):
    # Different jobs bring different stages; every admission takes the global arbiter first.
    # Java FileChannel.tryLock() is a POSIX byte-range lock on Linux (NOT flock).
    need(isinstance(owner,Prefix))
    asset(owner.asset)
    group=root/'owned'/owner.asset.name
    checked_dir(group,dev)
    lock=group/'writer.lock'
    fd=os.open(lock,os.O_RDWR|NOFOLLOW)  # existing checkpoint only; never silently recreate a lease
    try:
        s=os.fstat(fd)
        need(stat.S_ISREG(s.st_mode) and s.st_dev==dev and s.st_nlink==1)
        try:
            fcntl.lockf(fd,fcntl.LOCK_EX|fcntl.LOCK_NB)
        except BlockingIOError as e:
            raise Refused('BUSY') from e
        need(key(s)==key(lock.lstat()))
        yield
    finally:
        os.close(fd)


def canonical(value):
    return json.dumps(value,sort_keys=True,separators=(',',':'),ensure_ascii=True).encode('ascii')


def immutable(owner,dev):
    return {'v':1,'volume':dev,'asset':dataclasses.asdict(owner.asset),'gen':owner.gen,
            'key':list(owner.key),'offset':owner.offset,'digest':owner.digest}


def scan_slot(arb,owner,dev):
    names=set(os.listdir(arb))-{'lock'}
    if not names:
        return None
    need('slot' in names)
    with os.fdopen(os.open(arb/'slot',os.O_RDONLY|NOFOLLOW),'rb') as f:
        s=os.fstat(f.fileno())
        need(stat.S_ISREG(s.st_mode) and s.st_nlink==1 and s.st_dev==dev and 0<s.st_size<=16_384)
        record=f.read(16_385)
        need(len(record)==s.st_size and state(s)==state(os.fstat(f.fileno()))==state((arb/'slot').lstat()))
    envelope=json.loads(record)
    value=envelope['claim']
    need(envelope=={'claim':value,'checksum':hashlib.sha256(canonical(value)).hexdigest()})
    g=generation(value['gen'])
    need(names=={'slot','anchor',g+'.candidate'} and value['v']==1 and value['volume']==dev)
    stored=value['candidate']
    need(type(stored) is list and len(stored)==2 and all(type(i) is int and i>=0 for i in stored))
    s=(arb/(g+'.candidate')).lstat()
    anchor=(arb/'anchor').lstat()
    need(stat.S_ISREG(s.st_mode) and stat.S_ISREG(anchor.st_mode) and s.st_nlink==anchor.st_nlink==2
         and s.st_dev==dev and key(s)==key(anchor) and list(key(s))==stored)
    return value


def persist(arb,owner,dev):
    # Never recover/delete an orphan by guessing. A crash during either publication step blocks a new claim.
    path=arb/(owner.gen+'.candidate')
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|NOFOLLOW,0o600)
    try:
        # Retain this inode across process death even if the write path is unlinked. Merely
        # comparing persisted st_dev/st_ino is unsafe: ext4 can recycle the number immediately.
        os.link(path,arb/'anchor',follow_symlinks=False)
        os.fsync(fd)
        claim={**immutable(owner,dev),'candidate':list(key(os.fstat(fd)))}
    finally:
        os.close(fd)
    envelope=canonical({'claim':claim,'checksum':hashlib.sha256(canonical(claim)).hexdigest()})
    with os.fdopen(os.open(arb/'slot',os.O_WRONLY|os.O_CREAT|os.O_EXCL|NOFOLLOW,0o600),'wb') as f:
        f.write(envelope)
        f.flush();os.fsync(f.fileno())
    fd=os.open(arb,os.O_RDONLY|os.O_DIRECTORY|NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)
    need(scan_slot(arb,owner,dev)==claim)


def run(root, owner, read, claiming, candidate_count, requests, cap):
    # Only this cooperative model directory; not arbitrary directories or other volumes.
    try:
        need(isinstance(root,Path) and root.is_absolute() and root==root.resolve(strict=True))
        dev=root.lstat().st_dev
        arb=root/'arb'
        for p in (root,arb,root/'legacy',root/'owned'):
            checked_dir(p,dev)
        # Coordinator metadata is private; all parent dirs and supplied catalogs trusted test fixtures.
        need(stat.S_IMODE(arb.stat().st_mode)&0o077 == 0)
        with volume_lock(arb,dev), prefix_lease(root,owner,dev):
            current=scan_slot(arb,owner,dev)
            if claiming:
                need(current is None,'DUPLICATE')
                candidate_key=None
            else:
                need(current is not None and current=={**immutable(owner,dev),'candidate':current['candidate']})
                candidate_key=tuple(current['candidate'])
            # Geometry is not a free-space admission sample. Read the usable count strictly BETWEEN observations.
            unit=lng(os.statvfs(root).f_frsize)
            need(unit>0 and unit%512==0)
            first=collect(root,owner,read,unit,dev,candidate_key,candidate_count,requests)
            fs=os.statvfs(root)
            need(fs.f_frsize==unit)
            actual=lng(lng(fs.f_bavail)*unit)
            available=actual if cap is None else min(actual,lng(cap))
            second=collect(root,owner,read,unit,dev,candidate_key,candidate_count,requests)
            need(first==second and scan_slot(arb,owner,dev)==current,'STALE')
            legacy,candidate,new,total=first[0]
            need(available>=total,'SPACE')
            if claiming:
                persist(arb,owner,dev)
            return Budget(actual,available,unit,legacy,candidate,new,FLOOR,total)
    except (OSError,ValueError,TypeError,KeyError,OverflowError) as e:
        raise Refused('RECONCILE') from e


def reserve(root, owner, read, *, cap=None):
    """Persist one owned candidate obligation. Never starts HTTP or authorizes legacy enqueue."""
    return run(root,owner,read,True,None,(),cap)


def quote(root, owner, read, candidate_count, requests=(), *, cap=None):
    """Budget a prospective legacy batch alongside the existing slot. Read-only, NOT a reservation for that batch."""
    return run(root,owner,read,False,candidate_count,requests,cap)
