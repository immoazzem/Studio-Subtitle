#!/usr/bin/env python3
"""Observe the single outstanding full retry on a fresh disposable emulator. No product routing."""
import importlib.util, json, os, re, subprocess, sys, tempfile, traceback
from pathlib import Path
import monitor
from stream_status import observe

def load(path):
    s=importlib.util.spec_from_file_location("interrupt_qa_parent",path)
    m=importlib.util.module_from_spec(s);s.loader.exec_module(m);return m
old=load("tools/model-sqlite-interrupt-qa/run.py")
s,obs,cold=old.scale,old.obs,old.cold

def metadata(rel):
    p=obs.probe(rel)
    assert all(p[k]["rc"]==0 and not p[k]["err"] for k in p),p
    assert p["adb"]["out"]=="device" and re.fullmatch(r"\d+:\d+:\d+:\d+",p["stat"]["out"]),p
    assert re.fullmatch(r"[0-9a-f]{64}[ \t]+"+re.escape(rel),p["sha"]["out"]),p
    value=p["stat"]["out"],p["sha"]["out"][:64]
    print("RETAINED-METADATA",rel,*value,flush=True)
    return value

def preflight():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/model-sqlite-retry-transport"
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu"))
    assert [cold.adb("shell","getprop",k).stdout.strip() for k in ("ro.build.version.sdk","ro.product.cpu.abi")]==["35","x86_64"]
    serial=subprocess.check_output(["adb","get-serialno"],timeout=5,text=True).strip()
    assert re.fullmatch(r"emulator-\d+",serial);os.environ["ANDROID_SERIAL"]=serial
    feats=subprocess.check_output(["adb","-s",serial,"features"],text=True,timeout=5)
    assert "shell_v2" in re.split(r"[\s,]+",feats),feats
    p=subprocess.run(["adb","-s",serial,"shell","-T","exit","47"],capture_output=True,timeout=5)
    print("SHELL-V2-STATUS-CONTROL",serial,"rc",p.returncode,"stdout_bytes",len(p.stdout),"stderr_bytes",len(p.stderr),flush=True)
    assert (p.returncode,p.stdout,p.stderr)==(47,b"",b"")

def retry_stream(rel,original):
    obs.validate_target(rel,obs.FULL)
    pre=obs.probe(rel); health1=monitor.sample("immediately before only stream")
    # Same peer and shell-v2 no-PTY as before. No DB/prefix binary transfers precede it.
    # A bound N+1 reveals a growing file; do not 'fix' short reads with another command.
    argv=["adb","-s",os.environ["ANDROID_SERIAL"],"shell","-T","run-as",cold.PACKAGE,
          "head","-c",str(s.TOTAL+1),rel]
    with original.open("rb") as source:
        out=observe(argv,source,s.TOTAL,s.PIN)
    print("RETRY-STREAM",json.dumps(out,sort_keys=True),flush=True)
    health2=monitor.sample("immediately after only stream")
    post=obs.probe(rel)
    r=dict(relative=rel,before=pre,after=post,count=out["received"],sha=out["sha256"],
           copy=dict(rc=out["rc"],out="",err=out["stderr_sample"]))
    issues=obs.classify(r,obs.FULL)+out["errors"]
    if not monitor.stable(health1,health2): issues.append("unchanged live emulator and ADB status not confirmed")
    print("RETRY-VERDICT",json.dumps(dict(metadata=r,errors=issues),sort_keys=True),flush=True)
    if issues: raise RuntimeError("retry readback rejected: "+repr(issues))

def exercise(original,peer):
    s.run("seedAndVerify");g,spec=s.owner()
    d="no_backup/studio-model-job-"+g;db=d+"/chunks.sqlite";part=d+"/qa-candidate.bin";retry=d+"/qa-explicit-retry.bin"
    initial={"writer.lock","chunks.sqlite"}
    old.listing(d,initial);s.check_wire(peer)
    sealed=metadata(db); assert 0<int(sealed[0].split(":")[0])<=40*(1<<20)
    old.interrupt(g,peer)
    assert s.owner()==(g,spec);old.listing(d,initial|{"qa-candidate.bin"});s.check_wire(peer)
    old.invocation("coldHoldsUnpublishedPrefix")
    assert s.owner()==(g,spec) and metadata(db)==sealed
    retained=metadata(part);assert (int(retained[0].split(":")[0]),retained[1])==obs.PART
    s.check_wire(peer)
    old.invocation("explicitRetryPreservesInterruptedCandidate",negative=True);s.check_wire(peer)
    old.invocation("explicitRetryPreservesInterruptedCandidate")
    assert s.owner()==(g,spec);s.check_wire(peer)
    old.listing(d,initial|{"qa-candidate.bin","qa-explicit-retry.bin"})
    retry_stream(retry,original)
    old.invocation("laterColdStillHoldsBoth")
    assert s.owner()==(g,spec) and metadata(part)==retained and metadata(db)==sealed
    old.listing(d,initial|{"qa-candidate.bin","qa-explicit-retry.bin"});s.check_wire(peer)
    print("FINAL full independent retry comparison",s.TOTAL,"bytes; original partial and sealed DB stable on device;",
          "four positive Android invocations, one baseline red, one real SIGKILL; 2 seed GETs, zero since;",
          "installed sentinel unchanged; one large binary stream, zero DB or partial binary captures in this run",flush=True)

def main():
    preflight()
    with monitor.Watch(),tempfile.TemporaryDirectory() as t:
        p=Path(t)/"host-original.bin";s.fixture(p)
        with s.origin(p) as peer:
            try:
                exercise(p,peer)
            except Exception:
                # Keep the initial failure even if reversing the disposable socket also fails.
                print("ORIGINAL SCENARIO FAILURE BEFORE ORIGIN CLEANUP",flush=True);traceback.print_exc(file=sys.stdout)
                monitor.sample("primary failure before cleanup")
                raise
if __name__=="__main__":
    main()
