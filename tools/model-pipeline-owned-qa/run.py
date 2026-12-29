#!/usr/bin/env python3
"""Outside-app observation on a disposable emulator; actual launch/Pipeline controls only."""
import argparse
import hashlib
import importlib.util
import os
import re
import subprocess
import xml.etree.ElementTree as ET
from repeat_peer import Peer, Response, range_request, snapshot_bytes, advanced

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
        label = "Local QA model selected" if baseline is True else baseline
        assert ("PIPELINE_OWNED_UI: missing "+label) in output
        assert not re.search(r"^OK \(", output, re.M)
    else:
        assert code == 0 and re.search(r"^OK \(1 test\)\s*$", output, re.M), case

def run(case, prefix=8193, baseline=False):
    result = subprocess.run(command(case,prefix), stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, timeout=90)
    verdict(case,result.stdout,result.returncode,baseline)

def old_red_while_live(peer):
    """Observe withheld wire response, then negotiate an independent actual live UI sample."""
    path="files/qa-old-suffix-live"
    sample="files/qa-old-suffix-observed"
    label="Pause download during live resumed suffix (sampled while held)"
    for name in (path,sample):
        assert cold.adb("shell","run-as",cold.PACKAGE,"test","-e",name,check=False).returncode==1
    cmd=command("pauseSuffixAndWaitForExternalKill",5137)
    cmd[5:5]=["-e","repeatBaseline","old-only"]
    proc=subprocess.Popen(cmd,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True)
    try:
        def offered():
            assert proc.poll() is None,"old UI exited before live peer response"
            return peer.offered==[(0,0,5137),(1,5137,8452)]
        cold.wait_for("withheld old suffix offered",offered,75)
        assert peer.requests==[old.FIRST,range_request(5137)]
        assert not peer.closed[1].is_set(),"old response closed before sample request"
        cold.adb("shell","run-as",cold.PACKAGE,"touch",path,timeout=2)
        # Every poll verifies the server still sees the connection live. The marker
        # can only be written after 400ms of actual UI/absence checks.
        def sampled():
            assert proc.poll() is None and not peer.closed[1].is_set(),"old suffix closed before UI sample"
            r=cold.adb("shell","run-as",cold.PACKAGE,"cat",sample,check=False,timeout=2)
            if r.returncode!=0:return None
            pid=r.stdout.strip()
            assert re.fullmatch(r"[1-9][0-9]*",pid)
            assert cold.package_pids()==[pid] and not peer.closed[1].is_set()
            return pid
        pid=cold.wait_for("400ms actual live Resuming UI with no Pause",sampled,3)
        print("OLD LIVE NEGATIVE",pid,"8452 suffix bytes offered; no actionable Pause for 400ms",flush=True)
        output=proc.communicate(timeout=25)[0]
        verdict("old_repeat_live_baseline",output,proc.returncode,baseline=label)
        assert peer.closed[1].wait(8),"old suffix connection not naturally closed"
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:proc.communicate(timeout=10)
            except subprocess.TimeoutExpired:proc.kill();proc.communicate(timeout=10)


def preflight():
    assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/pipeline-atomic-fixture-publication"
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

def snapshot(g,prefix,original,legacy_schema=False):
    directory="no_backup/studio-model-job-"+g
    if legacy_schema:
        return sql.snapshot(directory,g,False)
    names=set(cold.adb("shell","run-as",cold.PACKAGE,"ls","-1",directory).stdout.splitlines())
    assert names=={"writer.lock","chunks.sqlite"},names
    return snapshot_bytes(prior.read(directory+"/chunks.sqlite"),g,prefix,original)


def retained(peer,g,record,expected,prefix,original,legacy_schema=False):
    assert peer.requests==expected, (peer.requests,expected)
    assert prior.read(MARKER)==marker_expected(g), "marker changed"
    assert snapshot(g,prefix,original,legacy_schema)==record, "durable bytes changed"
    generation_ref(g)
    unchanged_installed()


def pause(peer,prefix=8193,committed=8193,prior_pid=None,generation=None,legacy_schema=False):
    second=prior_pid is not None
    case="pauseSuffixAndWaitForExternalKill" if second else "pauseAndWaitForExternalKill"
    proc = subprocess.Popen(command(case,prefix), stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT,text=True)
    try:
        def ack():
            if proc.poll() is not None:
                raise AssertionError("UI journey ended before ACK: "+proc.communicate(timeout=5)[0])
            r = cold.adb("shell","run-as",cold.PACKAGE,"cat",ACK,check=False)
            m = re.fullmatch(r"([1-9][0-9]*) ([a-f0-9-]{36})",r.stdout.strip())
            return m.groups() if r.returncode==0 and m and m[1]!=prior_pid and cold.package_pids()==[m[1]] else None
        pid,g = cold.wait_for("real UI pause + committed prefix acknowledged in live PID",ack,75)
        assert generation is None or g==generation,"generation changed"
        assert prior.read(MARKER)==marker_expected(g)
        record=snapshot(g,committed,prefix,legacy_schema)
        generation_ref(g)
        unchanged_installed()
        if isinstance(peer,Peer):
            i=int(second)
            assert peer.closed[i].wait(8),"peer never saw resumed/first close with remainder withheld"
            assert peer.requests==([old.FIRST,range_request(prefix)] if second else [old.FIRST])
            assert peer.offered==([(0,0,prefix),(1,prefix,committed-prefix)] if second else [(0,0,prefix)])
        else:
            assert peer.closed.wait(8), "peer never saw close while remaining content held"
            assert peer.requests==[old.FIRST] and peer.offered==[prefix]
        assert proc.poll() is None and cold.package_pids()==[pid]
        cold.adb("shell","run-as",cold.PACKAGE,"kill","-9",pid)
        cold.wait_for("acknowledged app PID gone",lambda: pid not in cold.package_pids(),20)
        result=proc.communicate(timeout=25)[0]
        print("LITERAL SIGKILL",pid,g,"prefix",committed,result,flush=True)
        assert re.search(r"shortMsg\s*=\s*Process crashed",result,re.I)
        assert not re.search(r"^OK \(",result,re.M)
        return g,record,pid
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
    parser.add_argument("--repeat-baseline",action="store_true")
    args=parser.parse_args()
    preflight();reset()
    if args.baseline:
        # No origin or reverse is opened, no Download click, no real catalog requests.
        run("missingFixtureUiBaseline",baseline="Local QA model selected")
        return
    if args.repeat_baseline:
        # Old full-only fixture: real first Pause+kill and v1 bytes, but no second
        # actionable Pause. No wrong-schema failure masquerades as a behavioral red.
        old.N=5137
        with Peer([Response(0,5137,"hold"),Response(5137,8452,"hold")]) as peer,prior.reverse(37372,peer.server.server_port):
            g,record,pid=pause(peer,5137,5137,legacy_schema=True)
            run("coldPausedNoAutoResume",5137)
            unique_cold_pid({pid})
            retained(peer,g,record,[old.FIRST],5137,5137,True)
            old_red_while_live(peer)
            assert peer.requests==[old.FIRST,range_request(5137)]
            assert peer.offered==[(0,0,5137),(1,5137,8452)]
            retained(peer,g,record,[old.FIRST,range_request(5137)],5137,5137,True)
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
        g,record,pid=pause(peer)
        seen={pid}
        for case in ("coldPausedNoAutoResume","actualLegacyEntryPointsRejectHeldOwner","coldMissingGenerationHolds",
                     "coldWrongGenerationHolds","coldLowCapacityRefuses"):
            run(case)
            unique_cold_pid(seen)
            retained(peer,g,record,[old.FIRST],8193,8193)
        peer.range_tag='"stale"'
        run("staleRangeKeepsCheckpoint")
        unique_cold_pid(seen)
        retained(peer,g,record,[old.FIRST,RANGE],8193,8193)
        peer.range_tag=old.TAG
        run("exactRangeVerifies")
        unique_cold_pid(seen)
        complete=snapshot(g,24607,8193)
        advanced(record,complete,8193,24607)
        retained(peer,g,complete,[old.FIRST,RANGE,RANGE],24607,8193)
        run("coldVerifiedWithoutAutoDownload")
        unique_cold_pid(seen)
        retained(peer,g,complete,[old.FIRST,RANGE,RANGE],24607,8193)
        print("Primary requests:",peer.requests,"original 24607 bytes",PIN,flush=True)
    reset()
    # Same generation, 5137 first + 8452 newly committed + 11018 final bytes.
    first, second, total = 5137,13589,24607
    responses=[Response(0,first,"hold"), Response(first,second-first,"hold"),
               Response(second,0,"stale"), Response(second,733,"truncated"),
               Response(second,total-second)]
    expected=[old.FIRST]
    with Peer(responses) as peer,prior.reverse(37372,peer.server.server_port):
        g,record,pid=pause(peer,first,first)
        seen={pid}
        run("coldPausedNoAutoResume",first)
        unique_cold_pid(seen)
        retained(peer,g,record,expected,first,first)
        # New PID for Pause #2, not instrumentation output replay; marker and generation same.
        g2,later,pid2=pause(peer,first,second,pid,g)
        assert g2==g and pid2 not in seen
        seen.add(pid2)
        advanced(record,later,first,second)
        expected.append(range_request(first))
        run("coldPausedNoAutoResume",second)
        unique_cold_pid(seen)
        retained(peer,g,later,expected,second,first)
        # Valid Range request, incorrect ETag; then valid headers but actual truncated body.
        for case in ("staleRangeKeepsCheckpoint","truncatedRangeKeepsCheckpoint"):
            run(case,second)
            unique_cold_pid(seen)
            expected.append(range_request(second))
            retained(peer,g,later,expected,second,first)
        run("exactRangeVerifies",second)
        unique_cold_pid(seen)
        expected.append(range_request(second))
        complete=snapshot(g,total,first)
        advanced(later,complete,second,total)
        retained(peer,g,complete,expected,total,first)
        run("coldVerifiedWithoutAutoDownload",second)
        unique_cold_pid(seen)
        retained(peer,g,complete,expected,total,first)
        assert peer.offered==[(0,0,first),(1,first,second-first),(2,second,0),(3,second,733),(4,second,total-second)]
        print("Repeat requests:",peer.requests,"two SIGKILLs, exact 5137 + 8452 + 11018 bytes",PIN,flush=True)
    reset()
    with Peer([Response(0,24607)]) as peer,prior.reverse(37372,peer.server.server_port):
        run("uninterruptedOriginalVerifies")
        pid,g=prior.read(ACK).decode("ascii").split()
        assert re.fullmatch(r"[1-9][0-9]*",pid)
        complete=snapshot(g,24607,24607)
        retained(peer,g,complete,[old.FIRST],24607,24607)
        run("coldVerifiedWithoutAutoDownload")
        unique_cold_pid({pid})
        retained(peer,g,complete,[old.FIRST],24607,24607)
        assert peer.offered==[(0,0,24607)]
        print("One uninterrupted 200 verified, no Pause and no cold GET",PIN,flush=True)

if __name__=="__main__":
    main()
