#!/usr/bin/env python3
"""Outside-app observation on a disposable emulator; actual launch/Pipeline controls only."""
import argparse
import hashlib
import importlib.util
import os
import re
import subprocess
import sqlite3
import tempfile
from pathlib import Path
import xml.etree.ElementTree as ET

def module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m

sql = module("sql", "tools/model-sqlite-checkpoint-qa/run.py")
old, prior, cold = sql.old, sql.prior, sql.cold
BODY, PIN = old.BODY, old.PIN
MARKER = "no_backup/studio-model-owner-v1"
PREF = "shared_prefs/studio_owned_fixture_qa.xml"
ACK = "files/pipeline-owned-ack"
NAME = "qa-non-catalog-installed-sentinel.bin"
SENTINELS = {
    "/storage/emulated/0/Android/data/" + cold.PACKAGE + "/files/studio-models/" + NAME:
        b"external-installed-sentinel-v1",
    "files/studio/models/" + NAME: b"legacy-installed-sentinel-v1",
}
external_route = None
RANGE = old.RANGE
CLASS = "com.studiosubtitle.PipelineOwnedJourneyTest"

def command(case, prefix=8193):
    return ["adb","shell","am","instrument","-w","-e","ownedPipeline","loopback",
            "-e","prefix",str(prefix),"-e","class",CLASS+"#"+case,cold.RUNNER]

def verdict(case, output, code, baseline=False):
    print(case, "exit", code, output, flush=True)
    if baseline:
        assert re.search(r"FAILURES!!!\s*Tests run: 1,\s+Failures: 1", output), "not a meaningful baseline test failure"
        assert "PIPELINE_OWNED_UI: missing Local QA model selected" in output
        assert not re.search(r"^OK \(", output, re.M)
    else:
        assert code == 0 and re.search(r"^OK \(1 test\)\s*$", output, re.M), case

def run(case, prefix=8193, baseline=False):
    result = subprocess.run(command(case,prefix), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, timeout=90)
    verdict(case,result.stdout,result.returncode,baseline)

def preflight():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/pipeline-owned-fixture"
    devices = subprocess.check_output(["adb","devices"], text=True, timeout=10)
    assert len(re.findall(r"^emulator-\d+\s+device$",devices,re.M))==1
    assert len([x for x in devices.splitlines()[1:] if x.strip()])==1
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    assert cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    assert hashlib.sha256(BODY).hexdigest()==PIN

def reset():
    global external_route
    external_route = None
    assert cold.adb("shell","pm","clear",cold.PACKAGE).stdout.strip()=="Success"

def marker_expected(g):
    return ("STUDIO_MODEL_OWNER 2\n"+g+"\nqa-owned-original.bin\n"+
            hashlib.sha256(b"http://127.0.0.1:37372/model").hexdigest()+"\n24607\n"+PIN+"\n").encode()

def generation_ref(g):
    root = ET.fromstring(prior.read(PREF))
    assert root.find("./boolean[@name='selected']").attrib["value"]=="true"
    assert root.find("./string[@name='generation']").text==g

def unchanged_installed():
    global external_route
    for path, sample in SENTINELS.items():
        if not path.startswith("/"):
            assert prior.read(path)==sample, path
            continue
        # API 35 run-as can be in a different emulated-storage mount namespace.
        # Pin one independently observed read-only route per disposable scenario.
        routes=[external_route] if external_route is not None else [[],["run-as",cold.PACKAGE]]
        for route in routes:
            result=subprocess.run(["adb","shell","-T",*route,"cat",path],
                stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=15)
            if result.returncode==0:
                assert result.stdout==sample and not result.stderr,path
                external_route=route
                print("EXTERNAL-SENTINEL",("run-as" if route else "shell"),
                    len(sample),hashlib.sha256(result.stdout).hexdigest(),flush=True)
                break
        else: raise AssertionError("cannot read fixed external sentinel: "+path)

def snapshot(g,terminal=False):
    blob=sql.snapshot("no_backup/studio-model-job-"+g,g,terminal)
    # Count actual rows independently; socket read sizes are not fixed, and bounds alone are not proof of bytes.
    with tempfile.TemporaryDirectory() as x:
        f=Path(x)/"readback.sqlite";f.write_bytes(blob)
        with sqlite3.connect(f.as_uri()+"?mode=ro&immutable=1",uri=True) as cx:
            [(n,)]=cx.execute("SELECT count(*) FROM chunk").fetchall()
    expected=(old.N+4095)//4096
    if terminal: expected+=(len(BODY)-old.N+4095)//4096
    assert expected<=n<=256,(n,expected)
    print("Independent chunk count",n,flush=True)
    return blob

def retained(peer,g,record,expected,terminal=False):
    assert peer.requests==expected, (peer.requests,expected)
    assert prior.read(MARKER)==marker_expected(g), "marker changed"
    assert snapshot(g,terminal)==record, "durable bytes changed"
    generation_ref(g)
    unchanged_installed()

def pause(peer,prefix=8193):
    proc = subprocess.Popen(command("pauseAndWaitForExternalKill",prefix), stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT,text=True)
    try:
        def ack():
            if proc.poll() is not None:
                raise AssertionError("UI journey ended before ACK: "+proc.communicate(timeout=5)[0])
            r = cold.adb("shell","run-as",cold.PACKAGE,"cat",ACK,check=False)
            m = re.fullmatch(r"([1-9][0-9]*) ([a-f0-9-]{36})",r.stdout.strip())
            return m.groups() if r.returncode==0 and m and cold.package_pids()==[m[1]] else None
        pid,g = cold.wait_for("real UI pause + committed prefix acknowledged in live PID",ack,75)
        assert prior.read(MARKER)==marker_expected(g)
        record=snapshot(g)
        generation_ref(g)
        unchanged_installed()
        assert peer.closed.wait(8), "peer never saw close while remaining content held"
        assert peer.requests==[old.FIRST] and peer.offered==[prefix]
        assert proc.poll() is None and cold.package_pids()==[pid]
        cold.adb("shell","run-as",cold.PACKAGE,"kill","-9",pid)
        cold.wait_for("acknowledged app PID gone",lambda: pid not in cold.package_pids(),20)
        result=proc.communicate(timeout=25)[0]
        print("LITERAL SIGKILL",pid,g,"prefix",prefix,result,flush=True)
        assert re.search(r"shortMsg\s*=\s*Process crashed",result,re.I)
        assert not re.search(r"^OK \(",result,re.M)
        return g,record
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.communicate(timeout=10)
            except subprocess.TimeoutExpired:
                proc.kill();proc.communicate(timeout=10)

def unique_cold_pid(seen):
    pid=prior.read("files/pipeline-cold-pid").decode("ascii")
    assert re.fullmatch(r"[1-9][0-9]*",pid) and pid not in seen,(pid,seen)
    seen.add(pid)
    print("Observed distinct cold PID",pid,flush=True)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--baseline",action="store_true")
    args=parser.parse_args()
    preflight();reset()
    if args.baseline:
        # No origin or reverse is opened, no Download click, no real catalog requests.
        run("missingFixtureUiBaseline",baseline=True)
        return
    run("missingFixtureUiBaseline")
    reset()
    with old.OriginContext() as peer,prior.reverse(37372,peer.server.server_port):
        run("actualLegacyStageRefusesFreshClaim")
        assert peer.requests==[]
        assert cold.adb("shell","run-as",cold.PACKAGE,"test","-e",MARKER,check=False).returncode==1
        assert prior.read("files/studio/models/qa-legacy-stage.part")==b"unresolved-legacy-stage-retained"
        print("Legacy stage stopped actual Pipeline claim; no owner or HTTP request; original stage intact",flush=True)
        reset()
        g,record=pause(peer)
        seen={prior.read(ACK).decode("ascii").split()[0]}
        for case in ("coldPausedNoAutoResume","actualLegacyEntryPointsRejectHeldOwner","coldMissingGenerationHolds",
                     "coldWrongGenerationHolds","coldLowCapacityRefuses"):
            run(case)
            unique_cold_pid(seen)
            retained(peer,g,record,[old.FIRST])
        peer.range_tag='"stale"'
        run("staleRangeKeepsCheckpoint")
        unique_cold_pid(seen)
        retained(peer,g,record,[old.FIRST,RANGE])
        peer.range_tag=old.TAG
        run("exactRangeVerifies")
        unique_cold_pid(seen)
        complete=snapshot(g,True)
        assert complete!=record
        retained(peer,g,complete,[old.FIRST,RANGE,RANGE],True)
        run("coldVerifiedWithoutAutoDownload")
        unique_cold_pid(seen)
        retained(peer,g,complete,[old.FIRST,RANGE,RANGE],True)
        print("Primary requests:",peer.requests,"original 24607 bytes",PIN,flush=True)
    # Independent second starting prefix; no change to the product threshold or fixture body.
    reset()
    primary=old.N
    try:
        old.N=5137
        with old.OriginContext() as peer,prior.reverse(37372,peer.server.server_port):
            g,record=pause(peer,5137)
            run("coldPausedNoAutoResume",5137)
            unique_cold_pid({prior.read(ACK).decode("ascii").split()[0]})
            retained(peer,g,record,[old.FIRST])
            print("Secondary peer withheld prefix at independent 5137-byte boundary",flush=True)
    finally:
        old.N=primary

if __name__=="__main__":
    main()
