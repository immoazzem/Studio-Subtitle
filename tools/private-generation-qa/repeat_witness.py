"""Independent, bounded read-only repeat witness. Never supplies an input to the transaction.
Publisher journal, UI observation and actual storage are separate evidence, not interchangeable."""
import hashlib,re,stat,uuid
from dataclasses import dataclass,field
import journey as j
import repeat_journey as r
ID=r"[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"
GEN="g-"+ID+r"\.bin"
ENTRY=r"(?:"+GEN+r"|writer\.lock|readers\.lock|base\.(?:owner|creation)|active|operation|settled|retire\.(?:ready|intent|issuance)|retired|(?:pointer|bootstrap)\.next|legacy\.(?:bin|receipt)|chunks\.sqlite)"
TOP=r"(?:store|legacy|external\.owner|terminal\.proof|studio-(?:private-(?:generations-v1|legacy-v1|settled-"+ID+r")|model-(?:admission-v1\.lock|job-"+ID+r")|(?:repeat-qa-v1|quote-sample)-[23]))"
PATH=TOP+"(?:/"+ENTRY+")?"
NUM=r"(?:0|[1-9][0-9]{0,18})"
REASON=r"(?:CAPACITY_CHANGED|CAPACITY_BEFORE|EXISTING_STAGE|PARENT_NOT_RETIRED|UNQUALIFIED_IDENTITY|INELIGIBLE_PATH|NATIVE_PROBE_FAILED|NONEXACT_PATH|SOURCE_IDENTITY|ALLOCATION_UNAVAILABLE|QUALIFIED_ORIGIN_MISSING|UNQUALIFIED_ALLOCATION|READER_BUSY|OTHER|NO_MESSAGE)"
@dataclass
class Trace:
    pid:int;step:int;round:int
    phases:list=field(default_factory=list);rows:dict=field(default_factory=dict);caps:dict=field(default_factory=dict)
    failed:str="";errors:list=field(default_factory=list)
def req(ok):
    if not ok:raise ValueError("invalid or incomplete fixed repeat witness")
def parse_trace(raw):
    req(0<len(raw)<=49152 and raw.endswith(b"\n"))
    lines=raw.decode("ascii").splitlines()
    req(0<len(lines)<=360 and all(len(l)<=320 for l in lines))
    m=re.fullmatch(r"RUN ([1-9][0-9]{0,9}) (1|6) ([23])",lines[0])
    req(m and ((m[2],m[3]) in (("1","2"),("6","3"))))
    t=Trace(*map(int,m.groups()))
    for line in lines[1:]:
        m=re.fullmatch(r"PHASE ([A-Z][A-Z0-9_]{0,47})",line)
        if m:t.phases.append(m[1]);continue
        m=re.fullmatch(r"ITEM (QUOTE|TAIL|RECHECK) ("+PATH+r") ("+NUM+r") ("+NUM+r") ("+NUM+r") ("+NUM+r")",line)
        if m:
            group=t.rows.setdefault(m[1],{});row=tuple(map(int,m.groups()[2:]))
            req(m[2] not in group and row[0]>0 and row[1]>0 and row[:2] not in [v[:2] for v in group.values()] and len(group)<72)
            group[m[2]]=row;continue
        m=re.fullmatch(r"CAP (CALL|QUOTE|TAIL|RECHECK) ("+NUM+r") ("+NUM+r") (-1|"+NUM+r") ("+NUM+r") ("+NUM+r")",line)
        if m:
            req(m[1] not in t.caps);t.caps[m[1]]=tuple(map(int,m.groups()[1:]));continue
        m=re.fullmatch(r"OUTCOME REFUSED ("+REASON+r")",line)
        if m:req(not t.failed);t.failed=m[1];continue
        if re.fullmatch(r"ERROR [0-2] [A-Za-z][A-Za-z0-9_]{0,62} "+REASON,line) or re.fullmatch(r"FRAME [0-2] [A-Za-z0-9_$]{1,80} [A-Za-z0-9_$<>-]{1,80} "+NUM,line):
            t.errors.append(line);continue
        req(False)
    return t
def conclusion(t,before,now):
    if t.failed=="EXISTING_STAGE" and "CHECK_FRESH_NAMESPACE" in t.phases and "QUOTA_ADMITTED" not in t.phases and "TAIL" not in t.caps:
        return "REFUSED_EXISTING_STAGE_NOT_CAPACITY"
    if t.failed!="CAPACITY_CHANGED" or not {"QUOTE","TAIL"}<=t.caps.keys():return "UNVERIFIED"
    q,f,r0,need,u=t.caps["QUOTE"];last="RECHECK" if "RECHECK_GATE_BEGIN" in t.phases else "TAIL"
    if last not in t.caps:return "UNVERIFIED"
    q2,free,used,floor,u2=t.caps[last]
    # Current specimen-backed receipts and archived pre-quote receipts have distinct
    # independently recognizable shapes. A failed readback never grants success.
    sample="studio-quote-sample-"+str(t.round)
    if sample in before:
        try:
            from repeat_shape_oracle import layout
            names=layout(t.round)
            req({k[len(sample)+1:] for k in before if k.startswith(sample+"/")}==set(names))
            extra=before[sample+"/writer.lock"][3];req(u==4096 and extra in (0,4096) and before[sample][2]==u)
            for k,size in names.items():req(before[sample+"/"+k][2]==size)
            req(all(v[3]==r.round_up(v[2],u)+extra for v in before.values()))
            allowance=sum(v[3] for k,v in before.items() if k==sample or k.startswith(sample+"/"))
        except (KeyError,ValueError):return "UNVERIFIED"
    else:allowance=(64<<10)+r.round_up(r.SIZES[t.round-1],u)+r.round_up(r.SIZES[t.round],u) if u>0 else -1
    if (q!=q2 or f<need or floor!=32<<20 or u2!=0 or u<512 or u>65536 or u&(u-1) or
            q!=r0+need or need!=floor+allowance or
            r0!=sum(x[3] for x in before.values()) or not before or t.rows.get("QUOTE")!=before):return "UNVERIFIED"
    if "PUB_STAGE_VERIFIED" not in t.phases or "TAIL_GATE_BEGIN" not in t.phases or "PUB_SWITCH_MOVED" in t.phases:return "UNVERIFIED"
    if free<floor and used==-1:return "VOLUME_FREE_SHORT_AT_TAIL"
    if sample in before and free<floor+(64<<10) and used==sum(v[3] for v in now.values()) and t.rows.get(last)==now and now:
        return "VOLUME_FREE_SHORT_AT_TAIL"
    if (free>=floor and used==sum(x[3] for x in now.values()) and used+floor>q and t.rows.get(last)==now and now):
        return "ATTRIBUTED_QUOTA_SHORT_AT_TAIL"
    return "UNVERIFIED"
def side_shape(data,n):
    """Identify only explicitly bound pointers; candidate existence alone proves no issuance."""
    pointer,oldbody,newbody,nxt,receipt="UNKNOWN","UNCONFIRMED","UNCONFIRMED",("DIFFERENT" if "pointer.next" in data else "ABSENT"),"ABSENT"
    old=data.get("base.owner",b"").removeprefix(b"PG-BASE-1\n")
    try:
        req(data.get("base.owner")==b"PG-BASE-1\n"+old and j.ref(old)[1:]==(r.SIZES[n-1],r.PINS[n-1]))
    except (ValueError,AssertionError):return pointer,oldbody,newbody,nxt,receipt
    on=j.path_for(old);oldbody="EXACT" if data.get(on)==r.BODIES[n-1] else "ABSENT_OR_DIFFERENT"
    if data.get("active")==b"PG-ACTIVE-1\n"+old:pointer="PREDECESSOR"
    ops=[s for s in ("operation","settled") if s in data]
    if len(ops)!=1:return pointer,oldbody,newbody,nxt,"AMBIGUOUS" if ops else receipt
    prefix=b"PG-OP-1\n"+r.JOBS[n].encode()+b"\n"+old
    op=data[ops[0]];new=op.removeprefix(prefix)
    try:
        req(op.startswith(prefix) and j.ref(new)[1:]==(r.SIZES[n],r.PINS[n]) and j.path_for(new)!=on)
    except (ValueError,AssertionError):return pointer,oldbody,newbody,nxt,"DIFFERENT"
    receipt=ops[0].upper()
    newbody="EXACT" if data.get(j.path_for(new))==r.BODIES[n] else "ABSENT_OR_DIFFERENT"
    if data.get("active")==b"PG-ACTIVE-1\n"+new:pointer="CANDIDATE"
    if data.get("pointer.next")==b"PG-ACTIVE-1\n"+new:nxt="EXACT"
    return pointer,oldbody,newbody,nxt,receipt
def norm(rows):
    return {k.removeprefix("no_backup/"):(v.dev,v.ino,v.size,v.allocated) for k,v in rows.items()}
def fixed_side(n,parent_binding,original_job):
    p=r.SIDE+str(n)
    exists=j.adb("test","-e",p,timeout=5,check=False).returncode
    req(exists in (0,1))
    if exists==1:
        # A dangling symlink is not an absent namespace.
        req(j.adb("test","-L",p,timeout=5,check=False).returncode==1)
        print("SIDE",n,"ABSENT",flush=True);return [],{},True
    info=r.stats([p])[p];req(stat.S_ISDIR(info.mode))
    names=j.entries(p);known=sorted(k for k in names if re.fullmatch(ENTRY,k))
    req(sum(bool(re.fullmatch(GEN,k)) for k in known)<=2)
    print("SIDE",n,"entries",len(names),"unread unknown",len(names)-len(known),flush=True)
    paths=[p]+[p+"/"+k for k in known];data={}
    for k in known:
        item=try_read("side entry "+str(n)+" "+k,lambda:j.record(p+"/"+k,cap=(r.SIZES[n] if re.fullmatch(GEN,k) else 1024)))
        if item is None:continue
        data[k]=item.body
        print("SIDE_FILE",n,k,"dev",item.identity[1],"ino",item.identity[2],"logical",len(item.body),"sha256",hashlib.sha256(item.body).hexdigest(),flush=True)
    shape=side_shape(data,n)
    print("SIDE_SHAPE",n,*shape,flush=True)
    if parent_binding is not None and shape[:3] in (("PREDECESSOR","EXACT","EXACT"),("CANDIDATE","EXACT","EXACT")) and "retire.ready" in data:
        def issuance():
            old=data["base.owner"].split(b"\n",1)[1]
            receipt=data["operation"] if "operation" in data else data["settled"]
            new=receipt.removeprefix(b"PG-OP-1\n"+r.JOBS[n].encode()+b"\n"+old)
            cur=j.path_for(new);old_name=j.path_for(old)
            fixed={k:j.record(p+"/"+k,cap=r.SIZES[n]) for k in ("base.creation",old_name,"readers.lock","writer.lock")}
            j.verify_creation(fixed,old,True,directory=p)
            ctx=r.side_context(original_job,n,parent_binding)
            j.verify_issuance(r.JOBS[n],new,j.record(p+"/retire.issuance"),j.record(p+"/"+cur,cap=r.SIZES[n]),
                              j.record(p+"/retire.ready"),"retire.ready",context=ctx,directory=p)
            print("INDEPENDENT_SIDE_BINDING",n,"old",old_name,"new",cur,"context",ctx.decode(),"MATCH",flush=True)
        try_read("side creation/issuance binding",issuance)
    return paths,data,len(known)==len(names)==len(data)
def try_read(label,fn):
    try:return fn()
    except Exception as e:print("WITNESS_UNVERIFIED",label,type(e).__name__,flush=True);return None
def verify(label,fn):
    def read():
        print("ORIGINAL",label,"MATCH" if fn() else "DIFFERENT",flush=True)
    try_read(label,read)
def capture(i,live,job,prev,foundation,original_owner,legacy,db,peer,prior_receipt,bindings):
    """Before releasing a failure barrier. No state-changing store API or mutating adb invoked."""
    n=2 if i<5 else 3;positive=1 if n==2 else 6
    print("BEGIN POST-CLICK INDEPENDENT READBACK step",i,"expected-live-pid",live,"observed-pids",
          try_read("pids",j.cold.package_pids),flush=True)
    def journal():
        tr=parse_trace(j.record("files/qa-repeat-publish-"+str(positive),cap=49152).body)
        req(tr.step==positive and (not live or str(tr.pid)==str(live)))
        print("WITNESS_JOURNAL pid",tr.pid,"step",tr.step,"phases"," ".join(tr.phases),"outcome",tr.failed or "NO_REFUSAL_RECORDED",flush=True)
        for e in tr.errors:print("WITNESS_"+e,flush=True)
        for k,v in tr.caps.items():print("WITNESS_CAP",k,"quota free retained required unit",*v,flush=True)
        return tr
    tr=try_read("publisher journal",journal)
    def ui():
        raw=j.record("files/qa-repeat-ui-"+str(positive),cap=320).body
        m=re.fullmatch(rb"([1-9][0-9]*) (1|6) (DISPATCH|RECEIPT|FAILED) (NOT_CLICKED|CLICK_REJECTED|CLICK_ACCEPTED) (true|false) (true|false) (true|false) (true|false)\n",raw)
        req(m and int(m[2])==positive and (not live or m[1].decode()==str(live)))
        print("WITNESS_UI",raw.decode().strip(),"visibility/actionability current,next",flush=True)
    try_read("actual instrumented UI",ui)
    def receipt():
        raw=j.record(r.OUT,cap=512)
        m=re.fullmatch(rb"([1-9][0-9]*) ([0-9]+) (LOW|SETTLED|BUSY|CLOSED|RETIRED|LIMIT) [^\n]{1,400}\n",raw.body);req(m)
        print("WITNESS_LAST_ACTION_RECEIPT",*(x.decode() for x in m.groups()),"equals prior",raw==prior_receipt,flush=True)
    try_read("last action receipt",receipt)
    def disk():
        # Foundation paths came from the successful exact inventory. Never follow a
        # newly discovered noncanonical pathname or open an unknown/symlinked entry.
        old=[p for p in prev if not p.startswith(r.SIDE)];complete=True
        for side in (2,3):
            res=try_read("side "+str(side),lambda:fixed_side(side,bindings.get(side-1),job))
            if res is None:complete=False;continue
            paths,data,ok=res;old.extend(paths);complete=complete and ok
        measured=try_read("full stat set",lambda:r.stats(old))
        if measured is None:
            # Preserve recoverable rows even if one named inode was removed or replaced.
            complete=False;measured={}
            for p in old:
                row=try_read("individual stat "+p,lambda:r.stats([p]))
                if row:measured.update(row)
        now=norm(measured);before=norm(prev)
        for k,(dev,ino,b,a) in sorted(now.items()):print("READBACK_ENTRY",k,"dev",dev,"ino",ino,"logical",b,"allocated",a,flush=True)
        print("READBACK_TOTAL",len(now),sum(v[3] for v in now.values()),flush=True)
        if tr:
            verdict=conclusion(tr,before,now) if complete else "UNVERIFIED"
            print("INDEPENDENT_CAUSE",verdict,"quote_inventory_matches",tr.rows.get("QUOTE")==before,
                  "tail_inventory_matches",tr.rows.get("TAIL")==now,flush=True)
            if verdict=="ATTRIBUTED_QUOTA_SHORT_AT_TAIL":
                q,free,retained,floor,_=tr.caps["RECHECK" if "RECHECK_GATE_BEGIN" in tr.phases else "TAIL"]
                print("MEASURED_SHORTFALL",retained+floor-q,"retained",retained,"quota",q,"real-usable",free,"floor",floor,flush=True)
    try_read("fixed allocation",disk)
    def compare_foundation():
        current=r.snapshot(j.DIR)
        ref=current["active"].body.removeprefix(b"PG-ACTIVE-1\n");body=current[j.path_for(ref)]
        print("ORIGINAL_CURRENT",j.path_for(ref),"dev",body.identity[1],"ino",body.identity[2],
              "logical",len(body.body),"sha256",hashlib.sha256(body.body).hexdigest(),"exact",body.body==r.BODIES[1],flush=True)
        return current==foundation
    verify("retired foundation all file bytes and identities",compare_foundation)
    verify("legacy all 3 entries bytes and identities",lambda:j.legacy_snapshot()==legacy)
    def owner():
        j.absent(j.pipeline.MARKER)
        f=j.record("no_backup/studio-private-settled-"+job)
        print("ORIGINAL_OWNER",f.identity[:5],len(f.body),hashlib.sha256(f.body).hexdigest(),flush=True)
        return f==original_owner
    verify("archived owner (no live owner)",owner)
    def sql():
        rd=j.pipeline.snapshot(job,j.TOTAL,j.PREFIX)
        print("TERMINAL_SQLITE",len(rd.blob),"rows",len(rd.rows),"payload",sum(len(row[3]) for row in rd.rows),
              "sha256",hashlib.sha256(rd.blob).hexdigest(),flush=True)
        return rd==db
    verify("terminal sqlite bytes rows and stream",sql)
    verify("installed sentinels",lambda:(j.pipeline.unchanged_installed(),True)[1])
    print("LOOPBACK_GETS",len(peer.requests),"exact",peer.requests==j.EXPECTED_WIRE,
          "offered",peer.offered==[(0,0,j.PREFIX),(1,j.PREFIX,j.TOTAL-j.PREFIX)],flush=True)
    print("END POST-CLICK INDEPENDENT READBACK (observation only)",flush=True)
