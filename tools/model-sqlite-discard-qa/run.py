#!/usr/bin/env python3
"""One disposable API35 emulator; retry/discard crash observations without bulk ADB pulls."""
import hashlib
import importlib.util
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import traceback
import uuid

TOOLS = Path(__file__).resolve().parents[1]
TRANSPORT = TOOLS / "model-sqlite-retry-transport-qa"
sys.path.insert(0, str(TRANSPORT))
import monitor

def load_parent():
    spec=importlib.util.spec_from_file_location("retry_transport_parent", TRANSPORT/"run.py")
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

transport=load_parent()
old=transport.old
s,obs,cold=old.scale,old.obs,old.cold
RETRY_BYTES=4*1024*1024
RETRY_PIN="25daa6dcef3736faac41da9d4fbf1d82abb43278c2c60588f1166c16dde49f5a"
INTERNAL=s.INSTALLED
EXTERNAL="/storage/emulated/0/Android/data/com.studiosubtitle/files/studio-models/qa-scale-original.bin"
BASE={"writer.lock","chunks.sqlite"}
PARTIAL=BASE|{"qa-candidate.bin"}
BOTH=PARTIAL|{"qa-explicit-retry.bin"}
DISCARD=PARTIAL|{"qa-discard.intent"}
SETTLED={"writer.lock","qa-discard.intent"}

def canonical(g):
    return str(uuid.UUID(g))==g

def directory(g):
    if not canonical(g):
        raise ValueError("noncanonical generation")
    return "no_backup/studio-model-job-"+g

def allowed_path(path):
    m=re.fullmatch(r"no_backup/studio-model-job-([0-9a-f-]{36})/(writer\.lock|chunks\.sqlite|qa-candidate\.bin|qa-explicit-retry\.bin|qa-discard\.intent|independent\.sentinel)",path)
    if path in (INTERNAL,EXTERNAL,s.MARKER) or (m and canonical(m[1])):
        return path
    raise ValueError("not an allowlisted private fixture path")

external_route=None
def metadata(path):
    global external_route
    path=allowed_path(path)
    if path!=EXTERNAL:
        return transport.metadata(path)
    # Run-as does not necessarily enter the target's emulated-storage mount namespace.
    # Use a fixed path and pin the first read-only identity that can see it. No root or
    # grant; never recover a mismatch by switching identities later.
    errors=[]
    for route in ([external_route] if external_route is not None else [[],["run-as",cold.PACKAGE]]):
        pre=["shell","-T",*route]
        st=obs.command(pre+["stat","-c","%s:%b:%d:%i",EXTERNAL]);sha=obs.command(pre+["sha256sum",EXTERNAL])
        if st["rc"]==0 and sha["rc"]==0 and not st["err"] and not sha["err"] and re.fullmatch(r"\d+:\d+:\d+:\d+",st["out"]) and re.fullmatch(r"[0-9a-f]{64}[ \t]+"+re.escape(EXTERNAL),sha["out"]):
            m=st["out"],sha["out"][:64]
            assert int(m[0].split(":")[0])==len(b"unrelated installed fixture\n")
            assert m[1]==hashlib.sha256(b"unrelated installed fixture\n").hexdigest()
            external_route=route
            print("RETAINED-EXTERNAL-SENTINEL",("run-as" if route else "shell"),EXTERNAL,*m,flush=True)
            return m
        errors.append((route,st,sha))
    raise AssertionError(("no verified fixed external sentinel",errors))

def listing(d,names):
    assert re.fullmatch(r"no_backup/studio-model-job-[0-9a-f-]{36}",d) and canonical(d.removeprefix("no_backup/studio-model-job-"))
    r=obs.command(["shell","-T","run-as",cold.PACKAGE,"ls","-1A",d])
    assert r["rc"]==0 and not r["err"] and set(r["out"].splitlines())==set(names),(d,names,r)
    print("EXACT-INVENTORY",d,sorted(names),flush=True)

def snapshot(d,names):
    listing(d,names)
    return {name:metadata(d+"/"+name) for name in sorted(names)}

def absent(path):
    r=obs.command(["shell","-T","run-as",cold.PACKAGE,"test","-e",allowed_path(path)])
    assert (r["rc"],r["out"],r["err"])==(1,"",""),(path,r)
    state=obs.command(["get-state"])
    assert (state["rc"],state["out"],state["err"])==(0,"device",""),state

def small_text(path):
    assert path in (s.MARKER,"files/qa-other-generation","files/qa-new-generation","files/qa-retry-kill","files/qa-discard-kill")
    r=obs.command(["shell","-T","run-as",cold.PACKAGE,"cat",path])
    assert r["rc"]==0 and not r["err"],(path,r)
    return r["out"]

def ack_pid(text,g,extent,pids):
    m=re.fullmatch(r"([1-9]\d*) ([a-f0-9-]{36}) ([1-9]\d*)",text)
    if m and m[2]==g and m[3]==str(extent) and pids==[m[1]]:
        return m[1]
    return None

def crashed(out):
    return bool(re.search(r"shortMsg\s*=\s*Process crashed",out,re.I) and not re.search(r"^OK \(",out,re.M))

def command(case,baseline=False):
    args=s.command(case,baseline)
    args[-2]=args[-2].replace("ScaleJourney","DiscardJourney")
    return args

def invocation(case,baseline=False):
    r=subprocess.run(command(case,baseline),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=300)
    print("BASELINE RED" if baseline else "ANDROID POSITIVE",case,r.returncode,r.stdout,flush=True)
    if baseline:
        assert r.returncode==0 and "no explicit discard settlement" in r.stdout and "FAILURES!!!" in r.stdout and not re.search(r"^OK \(",r.stdout,re.M),case
    else:
        assert r.returncode==0 and re.search(r"^OK \(1 test\)\s*$",r.stdout,re.M),case

def externally_kill(case,ackpath,extent,g,spec,peer,at_barrier):
    assert ackpath in ("files/qa-retry-kill","files/qa-discard-kill")
    r=obs.command(["shell","-T","run-as",cold.PACKAGE,"test","-e",ackpath])
    assert (r["rc"],r["out"],r["err"])==(1,"",""),("preexisting ACK",ackpath,r)
    health1=monitor.sample("before "+case)
    proc=subprocess.Popen(command(case),text=True,stdout=subprocess.PIPE,stderr=subprocess.STDOUT)
    try:
        def ack():
            if proc.poll() is not None:
                raise AssertionError("ended without matching forced ACK: "+proc.communicate()[0])
            r=obs.command(["shell","-T","run-as",cold.PACKAGE,"cat",ackpath])
            if r["rc"]!=0 or r["err"]:
                return None
            return ack_pid(r["out"],g,extent,cold.package_pids())
        pid=cold.wait_for(case+" fresh forced ACK for exact PID/generation",ack,120)
        assert s.owner()==(g,spec)
        at_barrier()
        s.check_wire(peer)
        assert s.owner()==(g,spec) and ack_pid(small_text(ackpath),g,extent,cold.package_pids())==pid
        assert proc.poll() is None
        cold.adb("shell","run-as",cold.PACKAGE,"kill","-9",pid)
        cold.wait_for("exact acknowledged PID gone",lambda:pid not in cold.package_pids())
        out=proc.communicate(timeout=30)[0]
        print("EXTERNAL SIGKILL",case,"pid",pid,"generation",g,"forced",extent,"instrument_rc",proc.returncode,out,flush=True)
        assert crashed(out),out
        assert s.owner()==(g,spec)
        assert monitor.stable(health1,monitor.sample("after "+case)),case
    finally:
        if proc.poll() is None:
            proc.terminate()
            proc.communicate(timeout=15)

def matches_prefix(meta,n,pin):
    assert (int(meta[0].split(":")[0]),meta[1])==(n,pin),meta

def exercise(original,peer):
    with original.open("rb") as f:
        h=hashlib.sha256()
        for _ in range(RETRY_BYTES//s.BLOCK):
            chunk=f.read(s.BLOCK)
            assert len(chunk)==s.BLOCK
            h.update(chunk)
        assert h.hexdigest()==RETRY_PIN
    print("HOST ORIGINAL PREFIX",RETRY_BYTES,RETRY_PIN,flush=True)
    s.run("seedAndVerify")
    g,spec=s.owner()
    d=directory(g)
    sealed=snapshot(d,BASE)
    marker=metadata(s.MARKER)
    assert 0<int(sealed["chunks.sqlite"][0].split(":")[0])<=40*(1<<20)
    sentinels={p:metadata(p) for p in (INTERNAL,EXTERNAL)}
    s.check_wire(peer)

    def held(names,expected=None):
        assert s.owner()==(g,spec) and metadata(s.MARKER)==marker
        current=snapshot(d,names)
        if expected is not None:
            assert current==expected,(current,expected)
        assert {p:metadata(p) for p in sentinels}==sentinels
        s.check_wire(peer)
        return current

    before_first=monitor.sample("before first copy SIGKILL")
    old.interrupt(g,peer)
    assert monitor.stable(before_first,monitor.sample("after first copy SIGKILL"))
    partial=held(PARTIAL)
    assert {n:partial[n] for n in BASE}==sealed
    matches_prefix(partial["qa-candidate.bin"],*obs.PART)
    old.invocation("coldHoldsUnpublishedPrefix")
    held(PARTIAL,partial)
    invocation("seedUnrelated")
    other=small_text("files/qa-other-generation")
    assert canonical(other) and other!=g
    other_dir=directory(other)
    independent=snapshot(other_dir,{"writer.lock","independent.sentinel"})
    held(PARTIAL,partial)

    def untouched():
        assert snapshot(other_dir,set(independent))==independent
        assert small_text("files/qa-other-generation")==other
        assert {p:metadata(p) for p in sentinels}==sentinels
        s.check_wire(peer)

    retry_at_barrier={}
    def retry_barrier():
        retry_at_barrier.update(held(BOTH))
        assert {n:retry_at_barrier[n] for n in PARTIAL}==partial
        matches_prefix(retry_at_barrier["qa-explicit-retry.bin"],RETRY_BYTES,RETRY_PIN)
        untouched()
    externally_kill("retryUntilExternalKill","files/qa-retry-kill",RETRY_BYTES,g,spec,peer,retry_barrier)
    held(BOTH,retry_at_barrier)
    untouched()
    invocation("coldHoldsInterruptedRetryAndRejectsBadInputs")
    held(BOTH,retry_at_barrier)
    untouched()
    invocation("discardUntilExternalKill",baseline=True)
    held(BOTH,retry_at_barrier)
    untouched()

    discard_at_barrier={}
    def discard_barrier():
        discard_at_barrier.update(held(DISCARD))
        assert {n:discard_at_barrier[n] for n in PARTIAL}==partial
        assert int(discard_at_barrier["qa-discard.intent"][0].split(":")[0])>0
        untouched()
    externally_kill("discardUntilExternalKill","files/qa-discard-kill",1,g,spec,peer,discard_barrier)
    held(DISCARD,discard_at_barrier)
    untouched()
    invocation("coldHoldsInterruptedDiscard")
    held(DISCARD,discard_at_barrier)
    untouched()
    invocation("explicitlyContinueDiscard")
    absent(s.MARKER)
    settled=snapshot(d,SETTLED)
    assert settled["writer.lock"]==partial["writer.lock"]
    # The immutable intent survives; disappearance of the three exact payloads is the terminal state.
    assert settled["qa-discard.intent"]==discard_at_barrier["qa-discard.intent"]
    untouched()
    invocation("idempotentAndNewOwner")
    new_marker=small_text(s.MARKER).splitlines()
    assert len(new_marker)==6 and new_marker[0]=="STUDIO_MODEL_OWNER 2",new_marker
    new_g=new_marker[1]
    assert canonical(new_g) and new_g not in (g,other) and small_text("files/qa-new-generation")==new_g
    assert new_marker[2:]==spec.splitlines()[1:],new_marker
    metadata(s.MARKER)
    snapshot(directory(new_g),{"writer.lock"})
    assert snapshot(d,SETTLED)==settled
    untouched()
    print("FINAL explicit discard settled only original generation; distinct new owner held;",
          "three external SIGKILLs, one deliberate baseline red, seven positive Android invocations;",
          "two initial GETs and none later; zero bulk ADB binary pulls; two independent sentinels and unrelated generation stable",flush=True)

def preflight():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/model-sqlite-retry-discard"
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.kernel.qemu","ro.boot.qemu"))
    assert [cold.adb("shell","getprop",k).stdout.strip() for k in ("ro.build.version.sdk","ro.product.cpu.abi")]==["35","x86_64"]
    serial=subprocess.check_output(["adb","get-serialno"],text=True,timeout=5).strip()
    assert re.fullmatch(r"emulator-\d+",serial)
    os.environ["ANDROID_SERIAL"]=serial
    features=subprocess.check_output(["adb","-s",serial,"features"],text=True,timeout=5)
    assert "shell_v2" in re.split(r"[\s,]+",features)
    rc=subprocess.run(["adb","-s",serial,"shell","-T","exit","47"],capture_output=True,timeout=5)
    assert (rc.returncode,rc.stdout,rc.stderr)==(47,b"",b"")
    print("SHELL V2 STATUS CONTROL",serial,rc.returncode,flush=True)
    absent(s.MARKER)

def main():
    preflight()
    with monitor.Watch(),tempfile.TemporaryDirectory() as t:
        initial=monitor.sample("before discard scenario")
        p=Path(t)/"host-original.bin"
        s.fixture(p)
        with s.origin(p) as peer:
            try:
                exercise(p,peer)
                assert monitor.stable(initial,monitor.sample("after discard scenario"))
            except Exception:
                print("ORIGINAL SCENARIO FAILURE BEFORE ORIGIN CLEANUP",flush=True)
                traceback.print_exc(file=sys.stdout)
                monitor.sample("primary failure before cleanup")
                raise
if __name__=="__main__":
    main()
