#!/usr/bin/env python3
"""Independent shell-UID -> ordinary run-as observations, never an input to enrollment or removal."""
import re,stat,subprocess
import journey as j
import repeat_journey as rr
import reader_journey as rd
from slot_preflight import source
D="no_backup/studio-slot-qa-v1";A="no_backup/studio-slot-qa-first";B="no_backup/studio-slot-qa-switch";OUT="files/qa-slot-result"
ORIGIN="no_backup/studio-slot-qa-origin"
J="0bbd79a8-ff39-4d49-91a2-35e08a94c3d1"
STATES=("LOW","ENROLLED","OPEN","SETTLED","BUSY","CLOSED","RETIRED")
def absent(path):
    j.absent(path)
    assert j.adb("test","-L",path,check=False,timeout=5).returncode==1
def records():
    return {n:j.record(D+"/"+n,cap=128<<10) for n in j.entries(D)}
def charges(stage):
    if stage=="LOW":
        for p in (D,A,B):absent(p)
        return {}
    xs=[D,A]+([B] if stage not in ("ENROLLED","OPEN") else [])
    return rr.stats(xs+[D+"/"+n for n in sorted(j.entries(D))])
def seed_record(legacy,base):
    seed=j.record(ORIGIN,cap=1024);xs=seed.body.splitlines();assert len(xs)==8 and xs[0]==b"SLOT-ORIGIN-1"
    assert xs[3]==rr.sha(base["base.creation"].body) and xs[7]==j.OLD_PIN.encode()
    for x,path,actual in ((xs[1],ORIGIN,seed),(xs[2],j.DIR+"/base.creation",base["base.creation"])):
        j.verify_stable(x+b"\n",actual,path)
    for x,n in ((xs[4],"legacy.bin"),(xs[5],"legacy.receipt")):
        f=j.stable_fields(x+b"\n");p=j.LEGACY+"/"+n
        assert f[:2]==legacy[n].identity[1:3] and (f[5],f[6])==(j.owner_uid(p),61267)
        birth=j.birthtime(p)
        if birth is not None:assert birth==f[2:4]
    assert tuple(map(int,xs[6].split()))==j.creation_stamp(j.LEGACY+"/writer.lock")
    return seed
def anchored_inventory(job):
    rows=rr.inventory(job,());rows.update(rr.stats([ORIGIN]));assert len({(r.dev,r.ino) for r in rows.values()})==len(rows);return rows
def verify_first(job,origin,seed,seal,dataset,old_active):
    f=seal.body.splitlines();assert len(f)==10 and f[:3]==[b"SLOT-ROOT-1",job.encode(),origin]
    assert f[3]==rr.sha(seed.body)
    dev,ino=map(int,f[4].split());ds=rr.stats([D])[D];assert (dev,ino)==(ds.dev,ds.ino)
    for row,path,rec in ((f[5],A,seal),(f[6],D+"/base.owner",dataset["base.owner"]),(f[7],D+"/base.creation",dataset["base.creation"])):
        j.verify_stable(row+b"\n",rec,path)
    assert f[8]==rr.sha(dataset["base.owner"].body+dataset["base.creation"].body)
    if old_active:j.verify_stable(f[9]+b"\n",dataset["active"],D+"/active")
    else:j.stable_fields(f[9]+b"\n")
def verify_switch(first,sw,data,phase):
    stage=phase=="STAGED";p="pointer.next" if stage else "active";k="operation" if stage else "settled"
    f=sw.body.splitlines()
    assert len(f)==7 and f[:2]==[b"SLOT-SWITCH-1",rr.sha(first.body)]
    for row,path,rec in ((f[2],B,sw),(f[3],D+"/"+p,data[p]),(f[4],D+"/"+k,data[k]),(f[5],D+"/retire.issuance",data["retire.issuance"])):
        j.verify_stable(row+b"\n",rec,path)
    assert f[6]==rr.sha(data[p].body+data[k].body+data["retire.issuance"].body)
def main(after_cold=None):
    source()
    assert subprocess.check_output(["adb","devices"],text=True,timeout=10).strip().splitlines()[1:]==["emulator-5554\tdevice"]
    assert j.cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert j.cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    j.pipeline.reset()
    with j.Peer([j.Response(0,j.PREFIX,"hold"),j.Response(j.PREFIX,j.TOTAL-j.PREFIX)]) as peer,j.prior.reverse(37372,peer.server.server_port):
        prior_command=j.pipeline.command
        def fresh(case,*args,**kw):
            cmd=prior_command(case,*args,**kw)
            if case=="pauseAndWaitForExternalKill":cmd[5:5]=["-e","slotSeed","fresh"]
            return cmd
        j.pipeline.command=fresh
        try:job,checkpoint,pid=j.pipeline.pause(peer,j.PREFIX,j.PREFIX)
        finally:j.pipeline.command=prior_command
        seen={pid}
        legacy=j.legacy_snapshot();old,initial,_=j.base_snapshot();seed=seed_record(legacy,initial)
        j.pipeline.run("coldPausedNoAutoResume");j.pipeline.unique_cold_pid(seen);j.pipeline.retained(peer,job,checkpoint,[j.FIRST],j.PREFIX,j.PREFIX)
        j.pipeline.run("exactRangeVerifies");j.pipeline.unique_cold_pid(seen)
        db=j.pipeline.snapshot(job,j.TOTAL,j.PREFIX);j.advanced(checkpoint,db,j.PREFIX,j.TOTAL)
        owner=j.record(j.pipeline.MARKER);saved={};seq={}
        def originals():
            assert j.legacy_snapshot()==legacy
            assert j.record("no_backup/studio-private-settled-"+job)==owner
            j.owner_and_wire(job,db,peer,True)
            absent(rr.SIDE+"2");absent(rr.SIDE+"3")
        def foundation_set(pid):
            ctx=j.verify_external_context(job,db,j.capture_external_context(pid),True)
            s,o,n=rr.read_slot(j.DIR,job,j.OLD,j.BODY,"SETTLED",ctx);assert o==old and all(s[k]==v for k,v in initial.items())
            saved.update(ctx=ctx,settled=s,old=o,ref=n)
        def foundation_done(pid):
            s,o,n=rr.read_slot(j.DIR,job,j.OLD,j.BODY,"RETIRED",saved["ctx"]);rr.retires_only(saved["settled"],s,o)
            saved.update(root=s,origin=rr.accepted_binding(job,n,s["base.creation"].body,s["retire.issuance"].body,s["retired"].body),baseline=anchored_inventory(job))
            assert (o,n)==(saved["old"],saved["ref"]);originals()
        rd.reader_case("repeatOriginalQualifiedRetirement",[("repeat-foundation-settled",foundation_set),("repeat-foundation-retired",foundation_done)],seen)
        def frozen():
            originals();assert rr.snapshot(j.DIR)==saved["root"] and saved["baseline"]==anchored_inventory(job) and seed==j.record(ORIGIN)
        def stage(pid):
            frozen();now=charges("STAGED");data=records();first=j.record(A);sw=j.record(B)
            assert first==seq["first"] and data["active"]==seq["second"]["active"]
            o=seq["old"];n=data["pointer.next"].body.removeprefix(b"PG-ACTIVE-1\n")
            assert data["pointer.next"].body==b"PG-ACTIVE-1\n"+n and j.ref(n)[1:]==(rr.SIZES[3],rr.PINS[3])
            on,nn=j.path_for(o),j.path_for(n)
            assert set(data)=={"base.owner","base.creation","active","writer.lock","readers.lock","operation","retire.issuance","retire.ready","pointer.next",on,nn}
            assert all(data[k]==v for k,v in seq["second"].items())
            assert data[nn].body==rr.BODIES[3] and data[on].body==rr.BODIES[2] and data[nn].identity[1:3]!=data[on].identity[1:3]
            assert data["operation"].body==b"PG-OP-1\n"+J.encode()+b"\n"+o+n
            assert data["retire.ready"].body==b"PG-RETIRE-1\n"+J.encode()+b"\n"+o+n
            j.verify_creation(data,o,True,directory=D);j.verify_issuance(J,n,data["retire.issuance"],data[nn],data["retire.ready"],context=rr.sha(first.body),directory=D)
            verify_first(job,saved["origin"],seed,first,data,True);verify_switch(first,sw,data,"STAGED")
            assert len(now)==14 and rr.sum_alloc(now)==seq["peak"]
            seq.update(stage=data,switch=sw,new=n,peakrows=now)
            print("SINGLE_SLOT_BEFORE_SWITCH",pid,"old_inode",data[on].identity[1:3],"new_inode",data[nn].identity[1:3],"entries",len(now),"charge",rr.sum_alloc(now),flush=True)
        def step(i,pid):
            s=STATES[i];frozen();now=charges(s);raw=j.record(OUT,cap=384);p=raw.body.decode("ascii").split()
            assert len(p)==9 and p[:3]==[pid,str(i),s]
            minimum,base,peak,before,after=map(int,p[3:8]);extra=saved["baseline"]["no_backup/studio-quote-sample-2/writer.lock"].allocated
            expected_peak=(10*4096+rr.round_up(rr.SIZES[2],4096)+rr.round_up(rr.SIZES[3],4096)+14*extra)
            assert (base,peak)==(rr.sum_alloc(saved["baseline"]),expected_peak) and minimum==base+(32<<20)+peak
            assert (before,after)==(seq.get("last_used",0),rr.sum_alloc(now))
            assert p[8]==("-" if i in (0,1) else rr.PINS[2 if i in (2,4,5) else 3])
            seq.update(peak=peak,last_used=after,report=raw)
            if i==0:assert not now
            elif i==1:
                data=records();o=data["base.owner"].body.removeprefix(b"PG-BASE-1\n");on=j.path_for(o)
                assert data["base.owner"].body==b"PG-BASE-1\n"+o and data["active"].body==b"PG-ACTIVE-1\n"+o and j.ref(o)[1:]==(rr.SIZES[2],rr.PINS[2])
                assert set(data)=={"base.owner","base.creation","active","writer.lock","readers.lock",on} and data[on].body==rr.BODIES[2]
                j.verify_creation(data,o,True,directory=D)
                first=j.record(A);absent(B);verify_first(job,saved["origin"],seed,first,data,True)
                seq.update(first=first,second=data,old=o,seconddisk=now)
            elif i==2:assert seq["second"]==records() and seq["seconddisk"]==now
            elif i==3:
                data,o,n=rr.read_slot(D,J,rr.BODIES[2],rr.BODIES[3],"SETTLED",rr.sha(seq["first"].body))
                assert (o,n)==(seq["old"],seq["new"]) and data["active"]==seq["stage"]["pointer.next"] and data["settled"]==seq["stage"]["operation"]
                assert j.record(A)==seq["first"] and j.record(B)==seq["switch"];verify_switch(seq["first"],seq["switch"],data,"SETTLED")
                for key in (j.path_for(o),j.path_for(n),"base.owner","base.creation","retire.issuance","retire.ready"):
                    assert data[key]==seq["stage"][key]
                seq.update(settled=data,settledrows=now)
            elif i in (4,5):assert records()==seq["settled"] and now==seq["settledrows"]
            else:
                data,o,n=rr.read_slot(D,J,rr.BODIES[2],rr.BODIES[3],"RETIRED",rr.sha(seq["first"].body))
                rr.retires_only(seq["settled"],data,o);verify_first(job,saved["origin"],seed,seq["first"],data,False);verify_switch(seq["first"],seq["switch"],data,"RETIRED")
                assert j.record(A)==seq["first"] and j.record(B)==seq["switch"]
                freed=seq["settledrows"][D+"/"+j.path_for(o)].allocated
                assert before-after==freed and (o,n)==(seq["old"],seq["new"])
                seq.update(last=data,finalrows=now)
                print("RETIRED_EXACT",rr.SIZES[2],freed,"inode",seq["second"][j.path_for(o)].identity[1:3],"kept",rr.SIZES[3],now[D+"/"+j.path_for(n)].allocated,"foundation",j.TOTAL,"slot-final",after,"total-selected",base+after,flush=True)
            print("SLOT_ACTION",i,s,"pid",pid,"threshold",minimum,"foundation+specimens",base,"max-addition",peak,"before",before,"after",after,flush=True)
        phases=[]
        for i in range(7):
            if i==3:phases.append(("slot-staged",stage))
            phases.append(("slot-step-"+str(i),lambda pid,x=i:step(x,pid)))
        def failure(case,e):
            log=j.cold.adb("logcat","-d","-t","500","QaSlotAction:I","*:S",timeout=8,check=False).stdout
            for line in log.splitlines()[-8:]:
                if "QaSlotAction" in line:print(line[:250],flush=True)
        rd.reader_case("slotTwoNewActives",phases,seen,failure=failure)
        def cold_verify(pid):
            frozen();assert records()==seq["last"] and charges("RETIRED")==seq["finalrows"] and j.record(OUT,cap=384)==seq["report"]
            assert j.record(A)==seq["first"] and j.record(B)==seq["switch"]
        def cold(pid):
            cold_verify(pid)
            print("COLD_SINGLE_SLOT",pid,"selected",rr.SIZES[3],"root",j.TOTAL,"requests",len(peer.requests),"DB-bytes",len(db.blob),"tracked entries",len(seq["finalrows"]),flush=True)
        rd.reader_case("slotColdReadOnly",[("slot-cold",cold)],seen,failure=failure)
        if after_cold is not None:
            after_cold(job,db,peer,seen,cold_verify)
if __name__=="__main__":main()
