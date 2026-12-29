#!/usr/bin/env python3
"""Bounded independent read-only failure witness for the disposable generation slot.
This is a post-failure snapshot, never validation, repair, adoption or retry. It
accepts incomplete inventories and single-link receipts so a failed creation can
be observed. Only fixed slot names and at most two canonical UUID model names
are read, on the already-guarded single synthetic emulator.
"""
import hashlib
import re
import stat
import uuid

import journey as j

FIXED=frozenset(("writer.lock","readers.lock","base.owner","base.creation","active",
    "operation","settled","retire.ready","retire.witness","retire.issuance",
    "pointer.next","retire.intent","retired"))
GEN=re.compile(r"g-([a-f0-9-]{36})[.]bin")
TAGS={"OwnedPubDiag","QaRetireAction","QaPipelineStage"}
TOKEN=r"[A-Za-z][A-Za-z0-9_]{0,62}"


def safe_names(raw):
    assert len(raw)<=16 and len(set(raw))==len(raw), "inventory exceeded read budget"
    known=set(); generation=0
    for name in raw:
        if name in FIXED:
            known.add(name);continue
        m=GEN.fullmatch(name)
        if not m:continue
        try: canon=str(uuid.UUID(m[1]))==m[1]
        except ValueError:continue
        if canon:
            generation+=1
            assert generation<=2,"more than two model object names"
            known.add(name)
    return known,len(raw)-len(known)


def digest(data):return hashlib.sha256(data).hexdigest()


def fixed_record(name):
    assert name in FIXED or GEN.fullmatch(name)
    p=j.DIR+"/"+name
    raw=j.adb("stat","-c","%f:%d:%i:%s:%h:%Y",p,timeout=5).stdout.strip()
    m=re.fullmatch(r"([a-fA-F0-9]+):([0-9]+):([0-9]+):([0-9]+):([0-9]+):([0-9]+)",raw)
    assert m,"invalid bounded stat"
    mode,dev,ino,size,links=int(m[1],16),*map(int,m.groups()[1:5])
    limit=j.TOTAL if GEN.fullmatch(name) else 512
    info=f"{name} mode={mode:06o} dev={dev} ino={ino} bytes={size} links={links} mtime={m[6]}"
    if not stat.S_ISREG(mode) or not 0<=size<=limit or links not in (1,2):
        print("FAILURE FIXED SLOT",info,"BODY_NOT_READ",flush=True)
        return None
    try:
        record=j.record(p,cap=limit,links=links)
        assert record.identity==(mode,dev,ino,size,links,m[6]),"stat changed while observing"
    except Exception as e:
        print("FAILURE FIXED SLOT",info,"BODY_UNVERIFIED",type(e).__name__,flush=True)
        return None
    print("FAILURE FIXED SLOT",info,"sha256="+digest(record.body),flush=True)
    return record


def describe(found,job=None,oldref=None):
    """Parse only bounded synthetic canonical metadata; do not infer a durable phase."""
    result={"pointer":"UNKNOWN","target":"UNCONFIRMED","receipt":"UNKNOWN",
            "pre_pointer":"ABSENT" if "pointer.next" not in found else "UNCONFIRMED",
            "stage_shape":"INCOMPLETE"}
    def body(name):return found[name].body if name in found else None
    def ref(raw,pin):
        try: _,n,h=j.ref(raw);return n==j.TOTAL and h==pin
        except (AssertionError,ValueError,TypeError,AttributeError):return False
    if oldref is None and body("base.owner") is not None and body("base.owner").startswith(b"PG-BASE-1\n"):
        candidate=body("base.owner").removeprefix(b"PG-BASE-1\n")
        if ref(candidate,j.OLD_PIN):oldref=candidate
    if not ref(oldref,j.OLD_PIN):return result
    if body("active")==b"PG-ACTIVE-1\n"+oldref:result["pointer"]="OLD"
    result["predecessor"]="EXACT_OLD" if body(j.path_for(oldref))==j.OLD else "ABSENT_OR_DIFFERENT"
    if not job or not re.fullmatch(r"[a-f0-9-]{36}",job):return result
    operation=body("operation") if body("operation") is not None else body("settled")
    prefix=b"PG-OP-1\n"+job.encode("ascii")+b"\n"+oldref
    if operation is None or not operation.startswith(prefix):return result
    newref=operation.removeprefix(prefix)
    if not ref(newref,j.PIN) or j.path_for(newref)==j.path_for(oldref):return result
    result["target"]="EXACT_NEW" if body(j.path_for(newref))==j.BODY else "ABSENT_OR_DIFFERENT"
    if body("active")==b"PG-ACTIVE-1\n"+newref:result["pointer"]="NEW"
    if body("pointer.next")==b"PG-ACTIVE-1\n"+newref:result["pre_pointer"]="EXACT_NEXT"
    expected=b"PG-RETIRE-1\n"+job.encode("ascii")+b"\n"+oldref+newref
    marker_names=[name for name in ("retire.ready","retire.intent","retired") if name in found]
    if len(marker_names)==1:
        marker=marker_names[0];m=found[marker];w=found.get("retire.witness")
        if m.body==expected and w is None and marker=="retire.ready" and m.identity[4]==1:
            result["receipt"]="UNPAIRED_READY"
        elif m.body==expected and w==m and m.identity[4]==2 and stat.S_IMODE(m.identity[0])==0o400:
            result["receipt"]="EXACT_PAIR"
        else:result["receipt"]="MISMATCH"
    elif marker_names:result["receipt"]="MISMATCH"
    if all((result["pointer"]=="OLD",result["target"]=="EXACT_NEW",result["receipt"]=="EXACT_PAIR",
            result["pre_pointer"]=="EXACT_NEXT","retire.issuance" in found)):
        result["stage_shape"]="ALL_PUBLICATION_FILES_PRESENT_NOT_VALIDATED"
    return result


def filter_log(content):
    """No unbounded log dump or arbitrary exception messages in public CI."""
    out=[]
    for line in content.splitlines()[-96:]:
        m=re.fullmatch(r"\d\d-\d\d \d\d:\d\d:\d\d[.]\d{3}\s+([1-9][0-9]*)\s+[1-9][0-9]*\s+[VDIWEF]\s+([A-Za-z]+)\s*:\s*(.{1,192})",line)
        if not m or m[2] not in TAGS:continue
        pid,tag,msg=m.groups()
        if tag=="OwnedPubDiag" and re.fullmatch(r"(?:STORE=[A-Z][A-Z0-9_]{0,47}|PHASE=[A-Z][A-Z0-9_]{0,47}|REFUSE=[A-Z][A-Z0-9_]{0,47} TYPE="+TOKEN+r" ROOT="+TOKEN+r")",msg):
            out.append((pid,tag,msg))
        elif tag=="QaPipelineStage" and re.fullmatch(r"PANEL_PRESENT (?:[A-Z][A-Z0-9_]{0,47})(?:,[A-Z][A-Z0-9_]{0,47})*",msg):out.append((pid,tag,msg))
        elif tag=="QaRetireAction":
            match=re.match(r"refused ("+TOKEN+r")(?: |$)",msg)
            if match:out.append((pid,tag,"refused "+match[1]))
    return out


class FailureWitness:
    def __init__(self,peer=None):
        self.peer=peer;self.done=False;self.job=None;self.oldref=None;self.base=None;self.initial=None;self.legacy=None;self.db=None;self.owner_marker=None
    def __enter__(self):return self
    def __exit__(self,typ,exc,tb):
        if exc is not None:self.capture("scenario",exc)
        return False
    def bind(self,job,oldref,base,initial,legacy,db=None):
        self.job=job;self.oldref=oldref;self.base=base;self.initial=initial;self.legacy=legacy;self.db=db
        if self.owner_marker is None:
            try:self.owner_marker=j.exact_record(j.pipeline.MARKER,j.pipeline.marker_expected(job))
            except Exception as e:print("ORIGINAL OWNER INODE UNVERIFIED",type(e).__name__,flush=True)
    @staticmethod
    def check(label,action):
        try:
            v=action();print("FAILURE BASELINE",label,"MATCH" if v else "DIFFERENT",flush=True)
        except Exception as e:
            print("FAILURE BASELINE",label,"UNVERIFIED",type(e).__name__,flush=True)
    def capture(self,phase,exc):
        if self.done:return
        self.done=True
        print("BEGIN FAILURE WITNESS BEFORE EMULATOR TEARDOWN",phase,type(exc).__name__,flush=True)
        try:
            pids=j.cold.package_pids();print("FAILURE OBSERVED LIVE APP PIDS",[p for p in pids if re.fullmatch(r"[1-9][0-9]*",p)],flush=True)
        except Exception as e:print("FAILURE PID UNVERIFIED",type(e).__name__,flush=True)
        try:
            logs=j.cold.adb("logcat","-d","-t","4096","-v","threadtime","OwnedPubDiag:V","QaRetireAction:V","QaPipelineStage:V","*:S",timeout=10).stdout
            for pid,tag,msg in filter_log(logs):print("FAILURE TAG",pid,tag,msg,flush=True)
        except Exception as e:print("FAILURE TAGS UNVERIFIED",type(e).__name__,flush=True)
        found={}
        try:
            ls=j.adb("ls","-1A",j.DIR,timeout=10).stdout.splitlines()
            paths,unknown=safe_names(ls)
            print("FAILURE INVENTORY",len(ls),"unknown",unknown,"fixed/canonical",len(paths),flush=True)
            print("FAILURE KNOWN ABSENT",sorted(FIXED-paths),flush=True)
            for name in sorted(paths):
                try:
                    row=fixed_record(name)
                    if row is not None:found[name]=row
                except Exception as e:print("FAILURE FIXED SLOT",name,"UNVERIFIED",type(e).__name__,flush=True)
        except Exception as e:print("FAILURE INVENTORY UNVERIFIED",type(e).__name__,flush=True)
        try: print("FAILURE READBACK SHAPE",describe(found,self.job,self.oldref),flush=True)
        except Exception as e: print("FAILURE READBACK SHAPE UNVERIFIED",type(e).__name__,flush=True)
        if self.base is not None:
            for name,record in sorted(self.base.items()):
                print("FAILURE ORIGINAL REGISTERED",name,"MATCH" if found.get(name)==record else "ABSENT_OR_DIFFERENT_OR_UNVERIFIED",flush=True)
        if self.initial is not None:
            print("FAILURE ORIGINAL ACTIVE POINTER","MATCH" if found.get("active")==self.initial else "ABSENT_OR_DIFFERENT_OR_UNVERIFIED",flush=True)
        if self.legacy is not None:self.check("legacy",lambda:j.legacy_snapshot()==self.legacy)
        if self.db is not None and self.job is not None:self.check("terminal SQLite",lambda:j.pipeline.snapshot(self.job,j.TOTAL,j.PREFIX)==self.db)
        if self.job is not None:
            def owner():
                live=j.adb("test","-e",j.pipeline.MARKER,check=False,timeout=5).returncode==0
                archive="no_backup/studio-private-settled-"+self.job
                archived=j.adb("test","-e",archive,check=False,timeout=5).returncode==0
                assert live!=archived
                found_owner=j.exact_record(j.pipeline.MARKER if live else archive,j.pipeline.marker_expected(self.job))
                mode,dev,ino,size,links,mtime=found_owner.identity
                print("FAILURE EXTERNAL OWNER", "LIVE" if live else "ARCHIVED",f"mode={mode:06o} dev={dev} ino={ino} bytes={size} links={links} mtime={mtime}","sha256="+digest(found_owner.body),flush=True)
                if self.owner_marker is None: print("FAILURE ORIGINAL OWNER INODE UNVERIFIED",flush=True)
                else: print("FAILURE ORIGINAL OWNER INODE", "MATCH" if found_owner==self.owner_marker else "DIFFERENT",flush=True)
                return True
            self.check("external owner",owner)
            self.check("generation preference",lambda:(j.pipeline.generation_ref(self.job),True)[1])
        self.check("installed sentinels",lambda:(j.pipeline.unchanged_installed(),True)[1])
        if self.peer is not None:
            print("FAILURE LOOPBACK REQUESTS count",len(self.peer.requests),"exact_expected",self.peer.requests==j.EXPECTED_WIRE,
                  "expected_offered",self.peer.offered==[(0,0,j.PREFIX),(1,j.PREFIX,j.TOTAL-j.PREFIX)],flush=True)
        print("END FAILURE WITNESS (diagnostic only; failure remains a failure)",flush=True)
