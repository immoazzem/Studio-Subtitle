#!/usr/bin/env python3
"""Outer ordinary-UID readback of the disposable Pipeline, qualified receipts, real allocated
sectors and active fixture bodies. The observer never creates a model, opens its DB for writes
or repairs any state. The controller's only mutation requests are explicitly labeled UI taps."""
import hashlib,re,stat,subprocess
from typing import NamedTuple
import journey as j
import reader_journey as r
from repeat_preflight import source
SIDE="no_backup/studio-repeat-qa-v1-"
SIZES={1:24607,2:57391,3:98333}
JOBS={2:"b1ba0702-3523-46f4-ab3c-92998b42f102",3:"8ffa0103-2f24-484d-901a-1f27780eb203"}
BODIES={1:j.BODY,**{n: bytes((i*31+n*19+(i>>9)*7)%256 for i in range(SIZES[n])) for n in (2,3)}}
PINS={n: hashlib.sha256(b).hexdigest() for n,b in BODIES.items()}
LABELS=("LOW","SETTLED","BUSY","CLOSED","RETIRED","LOW","SETTLED","BUSY","CLOSED","RETIRED","LIMIT")
OUT="files/qa-repeat-result"
def sha(b):return hashlib.sha256(b).hexdigest().encode("ascii")
def accepted_binding(job,active,creation,issuance,retired):
    return sha(b"PG-RETIRED-BINDING-1\n"+job.encode()+b"\n"+active+creation+issuance+retired)
def side_context(original,n,prior):
    return sha(b"PG-REPEAT-1\n"+original.encode()+b"\n"+str(n).encode()+b"\n"+JOBS[n].encode()+b"\n"+prior+b"\n"+PINS[n].encode()+b"\n")
class Stat(NamedTuple):
    mode:int; dev:int; ino:int; size:int; allocated:int; links:int
def decode_stats(raw,paths):
    rows=raw.strip().splitlines()
    assert len(rows)==len(paths) and len(set(paths))==len(paths),"partial or duplicate allocation inventory"
    out={};seen=set()
    for p,line in zip(paths,rows):
        m=re.fullmatch(r"([0-9a-fA-F]+):(\d+):([1-9]\d*):(\d+):(\d+):([1-9]\d*)",line)
        assert m,"cannot measure actual file allocation"
        s=Stat(int(m[1],16),int(m[2]),int(m[3]),int(m[4]),int(m[5])*512,int(m[6]))
        key=(s.dev,s.ino);assert key not in seen;seen.add(key)
        assert stat.S_ISDIR(s.mode) or (stat.S_ISREG(s.mode) and s.links==1)
        out[p]=s
    assert len({v.dev for v in out.values()})==1,"more than one volume"
    return out
def stats(paths):
    assert 0<len(paths)<=72
    for p in paths: assert re.fullmatch(r"no_backup/[a-zA-Z0-9._-]+(?:/[a-zA-Z0-9._-]+)?",p)
    return decode_stats(j.adb("stat","-c","%f:%d:%i:%s:%b:%h",*paths,timeout=12).stdout,paths)
def inventory(job,rounds):
    dirs=[j.DIR,j.LEGACY,"no_backup/studio-model-job-"+job]+["no_backup/studio-quote-sample-"+str(n) for n in (2,3)]+[SIDE+str(n) for n in rounds]
    paths=["no_backup/studio-model-admission-v1.lock","no_backup/studio-private-settled-"+job]
    for d in dirs:
        paths.append(d);paths.extend(d+"/"+name for name in sorted(j.entries(d)))
    return stats(paths)
def sum_alloc(d):return sum(x.allocated for x in d.values())
def round_up(size,unit):return ((size+unit-1)//unit)*unit
def quote_growth(rows,n):
    # Reconstruct the stage charge from actual external stat rows; never use the publisher sum.
    from repeat_shape_oracle import layout
    d="no_backup/studio-quote-sample-"+str(n)
    names=layout(n)
    assert d in rows and rows[d].size==4096 and stat.S_ISDIR(rows[d].mode)
    assert {p[len(d)+1:] for p in rows if p.startswith(d+"/")}==set(names)
    for k,size in names.items():
        a=rows[d+"/"+k];assert a.size==size and stat.S_ISREG(a.mode) and a.links==1
    u=rows[d+"/writer.lock"].allocated
    assert u in (0,4096) and all(v.allocated==round_up(v.size,4096)+u for v in rows.values())
    return rows[d].allocated+sum(rows[d+"/"+k].allocated for k in names)
def check_report(raw,pid,i,prev,now):
    m=re.fullmatch(rb"([1-9]\d*) (\d+) (LOW|SETTLED|BUSY|CLOSED|RETIRED|LIMIT) ([23]) (\d+) (\d+) (\d+) (\d+) (\d+) (\d+) (-|[a-f0-9]{64})\n",raw)
    assert m
    n=2 if i<5 else 3;state=LABELS[i]
    assert (m[1].decode(),int(m[2]),m[3].decode(),int(m[4]))==(pid,i,state,n)
    pre,needed,minimum,free,unit,post=map(int,m.groups()[4:10])
    assert unit>=512 and unit<=65536 and unit&(unit-1)==0
    assert (pre,post)==(sum_alloc(prev),sum_alloc(now)),"claimed vs actual allocated sectors"
    assert unit==4096 and needed==(32<<20)+quote_growth(prev,n)
    assert minimum==pre+needed and free>=needed+(64<<10)
    digest=b"-" if state=="LOW" else PINS[n-1 if state in ("BUSY","CLOSED") else n].encode()
    assert m[11]==digest,"read handle returned wrong fixture"
    if state in ("LOW","BUSY","CLOSED","LIMIT"):assert prev==now,"read/refusal changed allocation/inodes"
    print("MEASURED",i,state,n,"before",pre,"after",post,"required-free",needed,"minimum-quota",minimum,
          "available-at-gate",free,"allocation-unit",unit,"read-pin",m[11].decode(),flush=True)
    return minimum,free
def snapshot(path):
    return {name:j.record(path+"/"+name,cap=128<<10) for name in j.entries(path)}
def read_slot(path,job,old,new,phase,context):
    data=snapshot(path);oldref=data["base.owner"].body.removeprefix(b"PG-BASE-1\n")
    newref=data["active"].body.removeprefix(b"PG-ACTIVE-1\n");on,nn=j.path_for(oldref),j.path_for(newref)
    assert data["base.owner"].body==b"PG-BASE-1\n"+oldref and data["active"].body==b"PG-ACTIVE-1\n"+newref
    assert on!=nn and j.ref(oldref)[1:]==(len(old),sha(old).decode()) and j.ref(newref)[1:]==(len(new),sha(new).decode())
    marker="retire.ready" if phase=="SETTLED" else "retired"
    names={"writer.lock","readers.lock","base.creation","base.owner","active","settled",nn,"retire.issuance",marker}
    if phase=="SETTLED":names.add(on);assert data[on].body==old
    assert set(data)==names and data[nn].body==new
    assert data["settled"].body==b"PG-OP-1\n"+job.encode()+b"\n"+oldref+newref
    assert data[marker].body==b"PG-RETIRE-1\n"+job.encode()+b"\n"+oldref+newref
    j.verify_creation(data,oldref,phase=="SETTLED",directory=path)
    j.verify_issuance(job,newref,data["retire.issuance"],data[nn],data[marker],marker,context=context,directory=path)
    return data,oldref,newref
def retires_only(before,after,oldref):
    b=dict(before);a=dict(after)
    assert a.pop("retired")==b.pop("retire.ready")
    del b[j.path_for(oldref)]
    assert a==b,"something other than registered predecessor or marker changed"
def diagnostic(case,e):
    # Keep failures useful and bounded; no unfiltered dumps.
    print("REPEAT FAILED",case,type(e).__name__,str(e)[:700],flush=True)
    out=j.cold.adb("logcat","-d","-t","320","QaRepeatAction:I","*:S",timeout=8,check=False)
    for l in out.stdout.splitlines()[-12:]:
        if "QaRepeatAction" in l:print(l[:250],flush=True)
def main():
    import repeat_witness as witness
    source()
    devices=subprocess.check_output(["adb","devices"],text=True,timeout=10)
    assert devices.strip().splitlines()[1:]==["emulator-5554\tdevice"]
    assert j.cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert j.cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    assert any(j.cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    j.pipeline.reset()
    with j.Peer([j.Response(0,j.PREFIX,"hold"),j.Response(j.PREFIX,j.TOTAL-j.PREFIX)]) as peer,j.prior.reverse(37372,peer.server.server_port):
        job,checkpoint,pid=j.pipeline.pause(peer,j.PREFIX,j.PREFIX)
        seen={pid};legacy=j.legacy_snapshot();old,base,_=j.base_snapshot()
        j.pipeline.run("coldPausedNoAutoResume");j.pipeline.unique_cold_pid(seen)
        j.pipeline.retained(peer,job,checkpoint,[j.FIRST],j.PREFIX,j.PREFIX)
        j.pipeline.run("exactRangeVerifies");j.pipeline.unique_cold_pid(seen)
        db=j.pipeline.snapshot(job,j.TOTAL,j.PREFIX);j.advanced(checkpoint,db,j.PREFIX,j.TOTAL)
        original_owner=j.record(j.pipeline.MARKER)
        foundation={};actual={};contexts={};active={};done={};before={};cost=[None];latest=[None];rounds=[]
        def unchanged():
            assert j.legacy_snapshot()==legacy and j.record("no_backup/studio-private-settled-"+job)==original_owner
            j.owner_and_wire(job,db,peer,True)
        def begin(pid):
            original=j.capture_external_context(pid);ctx=j.verify_external_context(job,db,original,True)
            record,oref,nref=read_slot(j.DIR,job,j.OLD,j.BODY,"SETTLED",ctx)
            assert oref==old and all(record[k]==v for k,v in base.items())
            foundation.update(ctx=ctx,original=original,record=record,oref=oref,nref=nref)
            unchanged()
        def end(pid):
            record,oref,nref=read_slot(j.DIR,job,j.OLD,j.BODY,"RETIRED",foundation["ctx"])
            retires_only(foundation["record"],record,oref);done[1]=record
            contexts[1]=accepted_binding(job,nref,record["base.creation"].body,record["retire.issuance"].body,record["retired"].body)
            active[1]=record[j.path_for(nref)]
            for n in (2,3,4):j.absent(SIDE+str(n))
            cost[0]=inventory(job,());unchanged()
            print("FOUNDATION",job,"current",len(active[1].body),"terminal-SQL-bytes",len(db.blob),
                  "root-binding",contexts[1].decode(),"allocated",sum_alloc(cost[0]),flush=True)
        r.reader_case("repeatOriginalQualifiedRetirement",[("repeat-foundation-settled",begin),("repeat-foundation-retired",end)],seen,failure=diagnostic)
        captured=set();last_step=[-1]
        def capture(i,pid=None):
            if i not in captured:
                captured.add(i)
                witness.capture(i,pid,job,cost[0],done[1],original_owner,legacy,db,peer,latest[0],contexts)
        def diagnostic_live(case,e):
            try:
                idx=last_step[0]+1
                if idx not in captured and 1<=idx<=10:capture(idx)
            finally:diagnostic(case,e)
        def step(i,pid):
            last_step[0]=i
            n=2 if i<5 else 3;state=LABELS[i];path=SIDE+str(n)
            if state=="SETTLED":rounds.append(n)
            now=inventory(job,rounds)
            if state=="SETTLED":
                # Even a passing trace is not proof that quota was ample at the tail.
                # The pending pointer can disappear at commit; this capture is explicitly post-settlement.
                capture(i,pid)
                tr=witness.parse_trace(j.record("files/qa-repeat-publish-"+str(i),cap=49152).body)
                assert str(tr.pid)==pid and tr.step==i and not tr.failed and "PUB_COMMITTED" in tr.phases and "RESULT_SYNCED" in tr.phases
                assert "RECHECK_GATE_PASSED" in tr.phases and tr.rows["TAIL"]==tr.rows["RECHECK"] and tr.caps["TAIL"][2:]==tr.caps["RECHECK"][2:]
            latest[0]=j.record(OUT,cap=512)
            check_report(latest[0].body,pid,i,cost[0],now)
            assert snapshot(j.DIR)==done[1]
            if n==3:assert snapshot(SIDE+"2")==done[2]
            unchanged()
            if state=="LOW":
                j.absent(path)
            elif state=="SETTLED":
                ctx=side_context(job,n,contexts[n-1]);rec,oref,newref=read_slot(path,JOBS[n],BODIES[n-1],BODIES[n],"SETTLED",ctx)
                assert rec[j.path_for(oref)].identity[1:3]!=active[n-1].identity[1:3]
                assert rec[j.path_for(oref)].body==active[n-1].body
                actual[n]=(rec,oref,newref,ctx);before[n]=now
                active[n]=rec[j.path_for(newref)]
            elif state in ("BUSY","CLOSED"):
                assert snapshot(path)==actual[n][0] and now==before[n]
            elif state=="RETIRED":
                original,oldref,newref,ctx=actual[n];rec,old2,new2=read_slot(path,JOBS[n],BODIES[n-1],BODIES[n],"RETIRED",ctx)
                assert (old2,new2)==(oldref,newref);retires_only(original,rec,oldref);done[n]=rec
                freed=before[n][path+"/"+j.path_for(oldref)].allocated
                assert sum_alloc(before[n])-sum_alloc(now)==freed
                contexts[n]=accepted_binding(JOBS[n],newref,rec["base.creation"].body,rec["retire.issuance"].body,rec["retired"].body)
                print("EXACT RETIRED",n,"old logical",len(BODIES[n-1]),"old allocated",freed,
                      "current logical",SIZES[n],"current allocated",now[path+"/"+j.path_for(newref)].allocated,
                      "kept prior source",active[n-1].identity[1:3],"retired copy",original[j.path_for(oldref)].identity[1:3],
                      "qualified-context",ctx.decode(),"root-binding",contexts[n].decode(),flush=True)
            elif state=="LIMIT":
                j.absent(SIDE+"4");assert snapshot(SIDE+"3")==done[3]
            cost[0]=now
        def staged(i,pid):
            n=2 if i==1 else 3
            import repeat_witness as w
            prev=cost[0];actual=inventory(job,[*rounds,n]);d=SIDE+str(n)
            trace=w.parse_trace(j.record("files/qa-repeat-publish-"+str(i),cap=49152).body)
            assert str(trace.pid)==pid and trace.step==i and not trace.failed
            assert "TAIL_GATE_PASSED" in trace.phases and "PUB_SWITCH_BEGIN" not in trace.phases
            assert trace.rows.get("QUOTE")==w.norm(prev) and trace.rows.get("TAIL")==w.norm(actual)
            assert all(actual.get(k)==v for k,v in prev.items()) and len(actual)==len(prev)+12
            grow=quote_growth(prev,n);q,free,pre,need,unit=trace.caps["QUOTE"];q2,tail,used,floor,_=trace.caps["TAIL"]
            assert q==q2==sum_alloc(prev)+(32<<20)+grow and unit==4096 and pre==sum_alloc(prev)
            assert used==sum_alloc(actual)==pre+grow and floor==(32<<20) and need==floor+grow and free>=need+(64<<10) and tail>=floor+(64<<10)
            records=snapshot(d);data={k:v.body for k,v in records.items()}
            assert w.side_shape(data,n)==("PREDECESSOR","EXACT","EXACT","EXACT","OPERATION")
            old=data["base.owner"].split(b"\n",1)[1]
            new=data["pointer.next"].split(b"\n",1)[1]
            assert records[j.path_for(old)].identity[1:3]!=active[n-1].identity[1:3]
            ctx=side_context(job,n,contexts[n-1]);j.verify_creation(records,old,True,directory=d)
            j.verify_issuance(JOBS[n],new,records["retire.issuance"],records[j.path_for(new)],records["retire.ready"],"retire.ready",context=ctx,directory=d)
            assert snapshot(j.DIR)==done[1]
            if n==3:assert snapshot(SIDE+"2")==done[2]
            unchanged() # byte-level SQLite, legacy, archived owner, sentinels, wire count
            print("INDEPENDENT STAGE",n,"PID",pid,"before",len(prev),pre,"staged",len(actual),used,"growth",grow,"quota",q,
                  "sample2",quote_growth(prev,2),"sample3",quote_growth(prev,3),"available",free,tail,"exact per-inode agreement",flush=True)
        sequence=[];alternatives={}
        for i in range(11):
            if i in (1,6):
                marker="repeat-staged-"+str(i)
                sequence.append((marker,lambda p,x=i:staged(x,p)))
                alternatives[marker]=("repeat-failed-"+str(i),lambda p,x=i:capture(x,p))
                alternatives["repeat-step-"+str(i)]=alternatives[marker]
            sequence.append(("repeat-step-"+str(i),lambda p,x=i:step(x,p)))
        r.reader_case("repeatTwoRegisteredUpdates",sequence,seen,failure=diagnostic_live,alternatives=alternatives)
        def cold(pid):
            assert j.record(OUT,cap=512)==latest[0],"cold open wrote repeat action receipt"
            assert inventory(job,(2,3))==cost[0] and snapshot(j.DIR)==done[1]
            for n in (2,3):assert snapshot(SIDE+str(n))==done[n]
            j.absent(SIDE+"4");unchanged()
            assert j.verify_external_context(job,db,foundation["original"],True)==foundation["ctx"]
        r.reader_case("repeatColdReadOnly",[("repeat-cold",cold)],seen,failure=diagnostic)
        print("FINAL TWO FOLLOW-ONS three retained active bodies",sum(SIZES.values()),"logical bytes in",sum(len(x) for x in done.values()),
              "slot entries; charged fixture allocation",sum_alloc(cost[0]),"exact two GETs; unique PIDs",sorted(seen),flush=True)
if __name__=="__main__":main()
