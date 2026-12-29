#!/usr/bin/env python3
"""Only the interrupted-copy scenario on a fresh API35 x86_64 emulator. No large duplicate pulls."""
import contextlib, hashlib, importlib.util, json, os, re, sqlite3, subprocess, tempfile
from pathlib import Path
def module(name,path):
    s=importlib.util.spec_from_file_location(name,path);m=importlib.util.module_from_spec(s);s.loader.exec_module(m);return m
scale=module("scale_interrupt_parent","tools/model-sqlite-scale-qa/run.py")
obs=module("capture_observer","tools/model-readback-observer-qa/candidate_pull.py")
cold=scale.cold
def exact_probe(rel):
    p=obs.probe(rel);s=p["stat"]["out"];h=p["sha"]["out"]
    print("device probe",rel,json.dumps(p,sort_keys=True),flush=True)
    assert p["adb"]["rc"]==0 and p["adb"]["out"]=="device" and p["stat"]["rc"]==0 and p["sha"]["rc"]==0,p
    assert re.fullmatch(r"\d+:\d+:\d+:\d+",s) and re.fullmatch(r"[0-9a-f]{64}[ \t]+"+re.escape(rel),h),p
    return s,h[:64]
def invocation(case,negative=False):
    a=scale.command(case,negative);a[-2]=a[-2].replace("ScaleJourney","InterruptedJourney")
    r=subprocess.run(a,text=True,capture_output=True,timeout=240)
    print("negative-control" if negative else "Android positive",case,r.returncode,r.stdout,r.stderr,flush=True)
    if negative:
        assert r.returncode==0 and "no distinct retry candidate" in r.stdout and "FAILURES!!!" in r.stdout and not re.search(r"^OK \(",r.stdout,re.M)
    else:assert r.returncode==0 and re.search(r"^OK \(1 test\)\s*$",r.stdout,re.M),case
def verify_db(db,original,g,spec):
    # Do not trust device hashes alone: independently validate the SQL structure, identities, wire
    # receipt, contiguous rows and every original byte. Only ONE DB crosses ADB.
    with contextlib.closing(sqlite3.connect(db.as_uri()+"?mode=ro&immutable=1",uri=True)) as c,original.open("rb") as f:
        assert c.execute("PRAGMA integrity_check").fetchall()==[("ok",)]
        [(identity,stream,tag,n,psum,phase)]=c.execute("SELECT identity,stream,tag,prefix,psum,phase FROM receipt").fetchall()
        assert identity==spec and str(scale.uuid.UUID(stream))==stream and tag==scale.TAG and n==scale.PREFIX and phase==2
        whole,first=hashlib.sha256(),hashlib.sha256();off=rows=0
        for pos,kind,token,body,proof in c.execute("SELECT pos,kind,stream,body,proof FROM chunk ORDER BY pos"):
            assert pos==off and token==stream and len(body)==min(scale.BLOCK,scale.TOTAL-pos)
            assert kind==("P" if pos<n else "R") and not pos<n<pos+len(body)
            assert f.read(len(body))==body,("database byte mismatch",pos)
            assert proof==hashlib.sha256((spec+"\n"+stream+"\n"+kind+"\n"+str(pos)+"\n").encode("ascii")+body).hexdigest()
            whole.update(body)
            if pos<n:first.update(body)
            off+=len(body);rows+=1
        assert f.read(1)==b"" and (rows,off,whole.hexdigest(),first.hexdigest())==(513,scale.TOTAL,scale.PIN,psum)
        assert psum==obs.PART[1]
        print("DB VERIFIED generation",g,"stream",stream,"rows",rows,"data_bytes",off,"prefix_sha",psum,"full_sha",whole.hexdigest(),flush=True)
def listing(d,expected):
    r=cold.adb("shell","run-as",cold.PACKAGE,"ls","-1",d)
    got=set(r.stdout.splitlines());assert got==set(expected),(got,expected)
def interrupt(g,peer):
    # No DB/candidate extraction or other scenario can preempt the actual kill.
    proc=subprocess.Popen(scale.command("copyUntilExternalKill"),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    try:
        def ack():
            if proc.poll() is not None:raise AssertionError("copy ended before acknowledged prefix: "+proc.communicate()[0])
            r=cold.adb("shell","run-as",cold.PACKAGE,"cat","files/scale-kill",check=False)
            m=re.fullmatch(r"([1-9]\d*) ([a-f0-9-]{36}) 8388608",r.stdout.strip())
            return m[1] if r.returncode==0 and m and m[2]==g and cold.package_pids()==[m[1]] else None
        pid=cold.wait_for("fresh 8MiB force+ACK and exact package PID",ack,100)
        assert proc.poll() is None and cold.package_pids()==[pid];scale.check_wire(peer)
        cold.adb("shell","run-as",cold.PACKAGE,"kill","-9",pid)
        cold.wait_for("exact acknowledged PID gone",lambda:pid not in cold.package_pids())
        msg=proc.communicate(timeout=30)[0]
        print("EXTERNALLY KILLED forced=8388608 pid="+pid+" g="+g+" adb_instrument_rc="+str(proc.returncode)+" "+msg,flush=True)
        assert re.search(r"shortMsg\s*=\s*Process crashed",msg,re.I) and not re.search(r"^OK \(",msg,re.M)
    finally:
        if proc.poll() is None:proc.terminate();proc.communicate(timeout=10)
def main():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/model-sqlite-interrupted-copy"
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu"))
    assert [cold.adb("shell","getprop",k).stdout.strip() for k in ("ro.build.version.sdk","ro.product.cpu.abi")]==["35","x86_64"]
    with tempfile.TemporaryDirectory() as tmp:
        root=Path(tmp);original=root/"original.bin";scale.fixture(original)
        with scale.origin(original) as peer:
            scale.run("seedAndVerify");g,spec=scale.owner()
            d="no_backup/studio-model-job-"+g;db=d+"/chunks.sqlite";part=d+"/qa-candidate.bin";retry=d+"/qa-explicit-retry.bin"
            initial={"writer.lock","chunks.sqlite"};listing(d,initial);scale.check_wire(peer)
            sealed=exact_probe(db);dbsize=int(sealed[0].split(":")[0]);assert 0<dbsize<=40*(1<<20)
            interrupt(g,peer);assert scale.owner()==(g,spec);listing(d,initial|{"qa-candidate.bin"});scale.check_wire(peer)
            invocation("coldHoldsUnpublishedPrefix");assert scale.owner()==(g,spec);scale.check_wire(peer)
            assert exact_probe(db)==sealed,"sealed DB changed after external kill and cold hold"
            dbcap=obs.capture(db,(dbsize,sealed[1]),root/"only.sqlite");assert dbcap["errors"]==[]
            verify_db(root/"only.sqlite",original,g,spec)
            partial=obs.capture(part,obs.PART,root/"only-part");assert scale.compare(root/"only-part",original,scale.PREFIX)==obs.PART[1]
            invocation("explicitRetryPreservesInterruptedCandidate",negative=True);scale.check_wire(peer)
            invocation("explicitRetryPreservesInterruptedCandidate");scale.check_wire(peer)
            invocation("laterColdStillHoldsBoth");assert scale.owner()==(g,spec);scale.check_wire(peer)
            listing(d,initial|{"qa-candidate.bin","qa-explicit-retry.bin"})
            assert exact_probe(db)==sealed and exact_probe(part)==(partial["after"]["stat"]["out"],obs.PART[1])
            final=obs.capture(retry,obs.FULL,root/"only-full");assert final["errors"]==[]
            assert scale.compare(root/"only-full",original,scale.TOTAL)==scale.PIN
            scale.check_wire(peer)
            print("FINAL both external byte comparisons passed; sealed DB independently verified; 2 total GETs, 0 after seed; published=0; owner retained; 4 positive Android JUnit invocations, 1 deliberate red, 1 externally killed; binary ADB captures=3 (each different file, once)",flush=True)
if __name__=="__main__":main()
