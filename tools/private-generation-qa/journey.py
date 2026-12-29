#!/usr/bin/env python3
"""Host-owned evidence at the real disposable Android Pipeline entry. Synthetic bytes only."""
import hashlib
import http.server
import os
import re
import socket
import stat
import subprocess
import sys
import threading
import time
import uuid
from contextlib import contextmanager
from pathlib import Path
from typing import NamedTuple

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/model-pipeline-owned-qa"))
import run as pipeline
from repeat_peer import BODY, PIN, FIRST, Peer, Response, range_request, advanced
from journey_preflight import source

cold, prior = pipeline.cold, pipeline.prior
TOTAL, PREFIX = len(BODY), 8193
DIR = "no_backup/studio-private-generations-v1"
LEGACY = "no_backup/studio-private-legacy-v1"
LEGACY_SOURCE_UUID = "c7695af3-b2ce-4d6a-bd80-2f7011ac7362"
OLD = b"O" * TOTAL
OLD_PIN = hashlib.sha256(OLD).hexdigest()
EXPECTED_WIRE = [FIRST, range_request(PREFIX)]
CAP = 32768
UUID_TEXT = r"[a-f0-9-]{36}"
OLD_BODY_PIN = "ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532"
assert OLD_PIN == OLD_BODY_PIN and hashlib.sha256(BODY).hexdigest() == PIN

def adb(*args, **kwargs):
    return cold.adb("shell", "run-as", cold.PACKAGE, *args, **kwargs)

def entries(path):
    lines = adb("ls", "-1A", path, timeout=15).stdout.splitlines()
    assert len(lines) <= 12 and len(set(lines)) == len(lines), "unexpected fixture inventory"
    return set(lines)

class File(NamedTuple):
    body: bytes
    identity: tuple[int, int, int, int, int, str]

def record(path, cap=CAP, links=None):
    expected_links = links if links is not None else 1
    """Bound reads and verify a regular file's stable independent identity before/after."""
    def identity():
        out = adb("stat", "-c", "%f:%d:%i:%s:%h:%Y", path, timeout=10).stdout.strip()
        m = re.fullmatch(r"([a-fA-F0-9]+):(\d+):(\d+):(\d+):(\d+):([0-9]+)", out)
        assert m, path
        mode, dev, ino, size, links = int(m[1],16), *(int(x) for x in m.groups()[1:5])
        assert stat.S_ISREG(mode) and 0 <= size <= cap and links == expected_links
        return mode, dev, ino, size, links, m[6]
    before = identity()
    r = subprocess.run(["adb", "shell", "-T", "run-as", cold.PACKAGE, "head", "-c", str(cap+1), path],
                       capture_output=True, timeout=15, check=True)
    assert not r.stderr and len(r.stdout) == before[3] <= cap and identity() == before
    return File(r.stdout, before)

def creation_stamp(path,modtime=False):
    """Toybox human time includes nanoseconds; capital escape gives epoch seconds."""
    raw=adb("stat","-c","%d:%i:%Y:%y" if modtime else "%d:%i:%Z:%z",path,timeout=10).stdout.strip()
    m=re.fullmatch(r"([0-9]+):([1-9][0-9]*):([0-9]+):[^\n]+[.]([0-9]{9})(?: ?(?:[+-][0-9]{4}|[+-][0-9]{2}:[0-9]{2}|[A-Z]+))?",raw)
    assert m, "no exact device change stamp: "+raw
    return tuple(map(int,m.groups()))


def stable_fields(line):
    """Canonical native witness receipt. Do not assert independent ioctl evidence from Toybox."""
    m=re.fullmatch(rb"(0|[1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*) (0|[1-9][0-9]*) ([1-9][0-9]*) (0|[1-9][0-9]*) ([1-9][0-9]*)\n",line)
    assert m,"noncanonical qualified creation witness"
    values=tuple(map(int,m.groups()))
    assert values[0]>0 and values[3]<1_000_000_000 and values[3]>0 and values[4]<=0xffffffff
    assert all(v<=0x7fffffffffffffff for v in values) and values[6]<=0xffffffff
    return values


app_uid=None

def owner_uid(path):
    global app_uid
    if app_uid is None:
        u=adb("id","-u",timeout=10).stdout.strip()
        assert re.fullmatch(r"[1-9][0-9]*",u) and int(u)>=10000
        app_uid=int(u)
        print("INDEPENDENT DISPOSABLE APP UID",app_uid,flush=True)
    s=adb("stat","-c","%u",path,timeout=10).stdout.strip()
    assert re.fullmatch(r"0|[1-9][0-9]*",s)
    assert int(s)==app_uid,"private file not owned by disposable app UID"
    return int(s)


birth_support=None

def birthtime(path):
    """Optional second birth-time view. Toybox on the tested API may not expose %w/%W."""
    global birth_support
    if birth_support is False:return None
    result=adb("stat","-c","%W:%w",path,check=False,timeout=10)
    raw=result.stdout.strip()
    m=re.fullmatch(r"([1-9][0-9]*):[^\n]+[.]([0-9]{9})(?: ?(?:[+-][0-9]{4}|[+-][0-9]{2}:[0-9]{2}|[A-Z]+))?",raw)
    if m and result.returncode==0:
        birth_support=True
        return tuple(map(int,m.groups()))
    assert birth_support is not True,"previously available independent birth-time view disappeared"
    birth_support=False
    print("INDEPENDENT TOYBOX BIRTHTIME UNAVAILABLE; native qualified birthtime/generation from exact receipt, not separate ioctl",flush=True)
    return None


reported_stamps=set()

def verify_stable(line,actual,path):
    fields=stable_fields(line)
    assert stat.S_IMODE(actual.identity[0])==0o400 and actual.identity[4]==1
    assert fields[:2]==actual.identity[1:3] and fields[5]==owner_uid(path), "witness does not identify actual sealed single-link object"
    observed=birthtime(path)
    if observed is not None:assert observed==fields[2:4],"different independently observed birth time"
    key=(path,fields)
    if key not in reported_stamps and len(reported_stamps)<12:
        reported_stamps.add(key)
        print("QUALIFIED NATIVE RECEIPT",path.rsplit("/",1)[-1],"stamp",fields,
              "independent inode",actual.identity[1:3],"bytes",len(actual.body),"sha256",hashlib.sha256(actual.body).hexdigest(),
              "birthtime independently matched" if observed is not None else "native birthtime/generation; inode independently matched",flush=True)
    return fields


def verify_creation(base,oldref,old_present=True,directory=None):
    directory=DIR if directory is None else directory
    name=path_for(oldref)
    creation=base["base.creation"]
    prefix=b"PG-CREATION-1\n"+oldref
    assert creation.body.startswith(prefix) and stat.S_IMODE(creation.identity[0])==0o400
    stamps=creation.body.removeprefix(prefix).splitlines(keepends=True)
    assert len(stamps)==4
    for index,(line,key) in enumerate(zip(stamps,(name,"readers.lock","writer.lock"))):
        m=re.fullmatch(rb"(0|[1-9][0-9]*) ([1-9][0-9]*) (0|[1-9][0-9]*) (0|[1-9][0-9]*)\n",line)
        assert m and int(m[4])<1_000_000_000
        if index==0 and not old_present: continue
        registered=base[key]
        assert stat.S_IMODE(registered.identity[0])==(0o400 if index==0 else 0o600)
        assert tuple(map(int,m.groups()[:2]))==registered.identity[1:3]
        assert tuple(map(int,m.groups()))==creation_stamp(directory+"/"+key), "different creation/lock identity: "+key
    if old_present: verify_stable(stamps[3],base[name],directory+"/"+name)
    else: stable_fields(stamps[3])


def verify_issuance(job,newref,issuance,candidate,marker,marker_name="retire.ready",context=None,directory=None):
    directory=DIR if directory is None else directory
    prefix=b"PG-ISSUANCE-2\n"+job.encode("ascii")+b"\n"+newref
    assert issuance.body.startswith(prefix) and stat.S_IMODE(issuance.identity[0])==0o400 and issuance.identity[4]==1
    lines=issuance.body.removeprefix(prefix).splitlines(keepends=True)
    assert len(lines)==4 and re.fullmatch(rb"[a-f0-9]{64}\n",lines[3])
    successor=verify_stable(lines[0],candidate,directory+"/"+path_for(newref))
    ctime=re.fullmatch(rb"(0|[1-9][0-9]*) ([1-9][0-9]*) (0|[1-9][0-9]*) (0|[1-9][0-9]*)\n",lines[1])
    assert ctime and int(ctime[4])<1000000000
    assert tuple(map(int,ctime.groups()))==creation_stamp(directory+"/"+path_for(newref)), "successor ctime changed"
    assert tuple(map(int,ctime.groups()[:2]))==successor[:2]
    retired_marker=verify_stable(lines[2],marker,directory+"/"+marker_name)
    assert retired_marker[:2]!=successor[:2]
    if context is not None: assert lines[3]==context+b"\n", "external issuance context changed"


def parse_external_log(content,pid):
    """Only three canonical, bounded context messages from the actual live fixture PID."""
    values={};triplets=[]
    for line in content.splitlines()[-96:]:
        m=re.fullmatch(r"\d\d-\d\d \d\d:\d\d:\d\d[.]\d{3}\s+([1-9][0-9]*)\s+[1-9][0-9]*\s+[VDIWEF]\s+OwnedPubDiag\s*:\s*CONTEXT_(OWNER|SQLITE|SHA)=(.{1,160})",line)
        if not m or m[1]!=pid:continue
        key,raw=m[2],m[3].encode("ascii")
        if key=="OWNER": values={"OWNER":raw};stable_fields(raw+b"\n")
        elif key=="SQLITE" and list(values)==["OWNER"]:values[key]=raw;stable_fields(raw+b"\n")
        elif key=="SHA" and list(values)==["OWNER","SQLITE"]:
            assert re.fullmatch(rb"[a-f0-9]{64}",raw)
            triplets.append((values["OWNER"],values["SQLITE"],raw));values={}
        else:values={}
    assert triplets,"no qualified owner/SQLite context witness from actual publication PID"
    assert all(t==triplets[0] for t in triplets),"inconsistent external context witnesses"
    return triplets[0]


def capture_external_context(pid):
    assert re.fullmatch(r"[1-9][0-9]*",pid)
    data=cold.adb("logcat","-d","-t","4096","-v","threadtime","OwnedPubDiag:V","*:S",timeout=10).stdout
    return parse_external_log(data,pid)


def verify_external_context(job,db,triplet,settled=False):
    owner_path="no_backup/studio-private-settled-"+job if settled else pipeline.MARKER
    db_path="no_backup/studio-model-job-"+job+"/chunks.sqlite"
    owner=exact_record(owner_path,pipeline.marker_expected(job))
    sql=record(db_path,cap=512*1024)
    assert sql.body==db.blob
    owner_stamp,db_stamp,declared=triplet
    for raw,actual,path in ((owner_stamp,owner,owner_path),(db_stamp,sql,db_path)):
        coords=stable_fields(raw+b"\n")
        assert coords[:2]==actual.identity[1:3] and coords[5]==owner_uid(path) and actual.identity[4]==1
        observed=birthtime(path)
        if observed is not None:assert observed==coords[2:4]
    recipe=b"PG-EXTERNAL-1\n"+job.encode("ascii")+b"\n"+owner_stamp+b"\n"+db_stamp+b"\n"+str(len(sql.body)).encode()+b"\n"+hashlib.sha256(owner.body).hexdigest().encode()+b"\n"+hashlib.sha256(sql.body).hexdigest().encode()+b"\n"
    observed=hashlib.sha256(recipe).hexdigest().encode("ascii")
    assert observed==declared,"external context digest mismatch"
    return observed


def absent(path):
    assert adb("test", "-e", path, check=False, timeout=10).returncode == 1, path

def quiet_stop():
    cold.adb("shell", "am", "force-stop", cold.PACKAGE)
    cold.wait_for("disposable app stopped", lambda: not cold.package_pids(), 20)

def exact_record(path, body):
    f = record(path)
    assert f.body == body, (path, len(f.body), hashlib.sha256(f.body).hexdigest())
    return f

def ref(raw):
    m = re.fullmatch(rb"([a-f0-9-]{36}) (0|[1-9][0-9]*) ([a-f0-9]{64})\n", raw)
    assert m, "invalid generation reference"
    g, size, pin = m[1].decode(), int(m[2]), m[3].decode()
    assert str(uuid.UUID(g)) == g
    return g, size, pin

def path_for(raw):
    return "g-" + ref(raw)[0] + ".bin"

def legacy_snapshot():
    assert entries(LEGACY) == {"legacy.bin", "legacy.receipt", "writer.lock"}
    receipt = ("STUDIO_LEGACY_FIXTURE 1\n" + LEGACY_SOURCE_UUID +
               "\nTERMINAL\n" + str(TOTAL) + "\n" + OLD_PIN + "\n").encode("ascii")
    return {"legacy.bin": exact_record(LEGACY+"/legacy.bin", OLD),
            "legacy.receipt": exact_record(LEGACY+"/legacy.receipt", receipt),
            "writer.lock": exact_record(LEGACY+"/writer.lock", b"")}

def base_snapshot():
    owner = record(DIR+"/base.owner")
    assert owner.body.startswith(b"PG-BASE-1\n")
    oldref = owner.body.removeprefix(b"PG-BASE-1\n")
    _, size, pin = ref(oldref)
    assert (size,pin) == (TOTAL, OLD_PIN)
    name = path_for(oldref)
    assert entries(DIR) == {"writer.lock", "readers.lock", "base.owner", "base.creation", "active", name}
    base = {"writer.lock": exact_record(DIR+"/writer.lock", b""),
            "readers.lock": exact_record(DIR+"/readers.lock", b""),
            "base.owner": owner,
            name: exact_record(DIR+"/"+name, OLD)}
    creation = record(DIR+"/base.creation")
    base["base.creation"] = creation
    verify_creation(base,oldref)
    pointer = exact_record(DIR+"/active", b"PG-ACTIVE-1\n"+oldref)
    return oldref, base, pointer

def phases(job, oldref, base, initial, phase, staged=None):
    """Independent exact state machine assertions; no app-provided paths or matcher."""
    name = path_for(oldref)
    assert name in base
    newop = "settled" if phase == "settled" else "operation"
    operation = record(DIR+"/"+newop)
    prefix = b"PG-OP-1\n" + job.encode("ascii") + b"\n" + oldref
    assert operation.body.startswith(prefix)
    newref = operation.body.removeprefix(prefix)
    ng, nsize, npin = ref(newref)
    assert (nsize, npin) == (TOTAL, PIN) and ng != ref(oldref)[0]
    newpath = path_for(newref)
    expected = {*base, "active", newpath, newop, "retire.ready", "retire.issuance"}
    if phase == "staged": expected.add("pointer.next")
    assert entries(DIR) == expected
    for k,v in base.items():
        assert record(DIR+"/"+k) == v, "old object/receipt mutated: " + k
    verify_creation(base,oldref)
    registration = b"PG-RETIRE-1\n" + job.encode("ascii") + b"\n" + oldref + newref
    ready = exact_record(DIR+"/retire.ready",registration)
    assert stat.S_IMODE(ready.identity[0])==0o400 and ready.identity[4]==1
    candidate = exact_record(DIR+"/"+newpath, BODY)
    issuance=record(DIR+"/retire.issuance")
    verify_issuance(job,newref,issuance,candidate,ready)
    assert candidate.identity[1:3] != base[name].identity[1:3]
    pointer = exact_record(DIR+"/active", b"PG-ACTIVE-1\n"+(oldref if phase == "staged" else newref))
    if phase == "staged":
        assert pointer == initial
        next_pointer = exact_record(DIR+"/pointer.next", b"PG-ACTIVE-1\n"+newref)
        return newref, candidate, operation, next_pointer, ready, issuance
    assert staged is not None
    assert (newref,candidate,operation,pointer,ready,issuance) == staged, "not same verified candidate, receipt and committed pointer"
    absent(DIR+"/pointer.next")
    return staged

def owner_and_wire(job, db, peer, settled=False):
    marker = pipeline.MARKER
    archive = "no_backup/studio-private-settled-"+job
    if settled:
        absent(marker)
        exact_record(archive, pipeline.marker_expected(job))
    else:
        exact_record(marker, pipeline.marker_expected(job))
        absent(archive)
    generation = pipeline.snapshot(job, TOTAL, PREFIX)
    assert generation == db, "terminal SQLite changed"
    pipeline.generation_ref(job)
    pipeline.unchanged_installed()
    assert peer.requests == EXPECTED_WIRE and peer.offered == [(0,0,PREFIX),(1,PREFIX,TOTAL-PREFIX)]

def kill_phase(method, job, seen, verify, *, failure=None):
    proc = subprocess.Popen(pipeline.command(method), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    try:
        def ack():
            if proc.poll() is not None:
                raise AssertionError("journey ended before live UI ACK: "+proc.communicate(timeout=5)[0])
            r = adb("cat",pipeline.ACK,check=False,timeout=5)
            m = re.fullmatch(r"([1-9][0-9]*) ("+UUID_TEXT+r")",r.stdout.strip())
            if not m or r.returncode != 0 or m[1] in seen or m[2] != job:
                return None
            return m[1] if cold.package_pids() == [m[1]] else None
        pid = cold.wait_for("live actual Pipeline UI "+method, ack, 90)
        state = verify()  # outside app before kill, while instrumentation stays live
        assert proc.poll() is None and cold.package_pids() == [pid]
        adb("kill","-9",pid)
        cold.wait_for("acknowledged process gone",lambda:pid not in cold.package_pids(),20)
        output = proc.communicate(timeout=30)[0]
        assert re.search(r"shortMsg\s*=\s*Process crashed",output,re.I)
        assert not re.search(r"^OK \(",output,re.M)
        seen.add(pid)
        print("LITERAL SIGKILL",method,pid,job,output,flush=True)
        assert verify() == state, "kill itself changed pinned store"
        return state
    except Exception as err:
        if failure is not None: failure(method,err)
        raise
    finally:
        if proc.poll() is None:
            proc.terminate()
            try: proc.communicate(timeout=10)
            except subprocess.TimeoutExpired: proc.kill(); proc.communicate(timeout=10)

@contextmanager
def legacy_peer():
    """Real independent active DownloadManager row: never serves a full representation."""
    observed = []
    offered = threading.Event()
    closed = threading.Event()
    done = threading.Event()
    finish = threading.Event()
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        def log_message(self, *_): pass
        def do_GET(self):
            observed.append((self.command,self.path))
            self.close_connection = True
            if observed != [("GET","/legacy")]:
                self.send_error(400); return
            self.send_response(200)
            self.send_header("Content-Length",str(4194304))
            self.send_header("Content-Type","application/octet-stream")
            self.send_header("Connection","close")
            self.end_headers()
            try:
                # DownloadManager batches durable progress updates. Keep more than
                # one update interval alive before freezing this tiny transfer.
                for i in range(9):
                    self.wfile.write(b"L"*65536)
                    self.wfile.flush()
                    if i!=8: time.sleep(0.5)
                offered.set()
                self.connection.settimeout(.25)
                while not done.is_set():
                    if finish.is_set():
                        self.connection.settimeout(15)
                        self.wfile.write(b"L"*(4194304-589824))
                        self.wfile.flush()
                        break
                    try:
                        if self.connection.recv(1)==b"":
                            closed.set()
                        break
                    except socket.timeout: pass
            except (BrokenPipeError,ConnectionResetError):
                closed.set()
    server = http.server.ThreadingHTTPServer(("127.0.0.1",0),Handler)
    thread = threading.Thread(target=server.serve_forever,daemon=True);thread.start()
    try:
        yield server.server_port,observed,offered,closed,finish
    finally:
        done.set();server.shutdown();server.server_close();thread.join()

def active_legacy_control():
    pipeline.reset()
    with legacy_peer() as (port, requests, offered, closed, finish), prior.reverse(37372,port):
        proc = subprocess.Popen(pipeline.command("generationRefusesActiveLegacy"),
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT,text=True)
        try:
            def ack():
                if proc.poll() is not None:
                    raise AssertionError("real provider case ended before live readback: "+proc.communicate(timeout=5)[0])
                r = adb("cat","files/generation-legacy-ack",check=False,timeout=3)
                m = re.fullmatch(r"([1-9][0-9]*) ([1-9][0-9]*) ([1-9][0-9]*)",r.stdout.strip())
                if not m or r.returncode!=0: return None
                assert cold.package_pids() == [m[1]]
                return m.groups()
            pid,row,n = cold.wait_for("actual RUNNING partial provider row refused migration",ack,75)
            assert offered.wait(12) and requests==[("GET","/legacy")] and not closed.is_set()
            assert 0<int(n)<4194304
            absent(DIR);absent(LEGACY);absent(pipeline.MARKER)
            assert proc.poll() is None and not closed.is_set()
            adb("touch","files/generation-legacy-release")
            finish.set()
            out = proc.communicate(timeout=60)[0]
            pipeline.verdict("generationRefusesActiveLegacy",out,proc.returncode)
            assert requests==[("GET","/legacy")]
            print("LEGACY LIVE HOLD",pid,"row",row,"partial provider bytes",n,"server flushed 589824 of 4194304",flush=True)
            absent(DIR);absent(LEGACY);absent(pipeline.MARKER)
            path = "/storage/emulated/0/Android/data/"+cold.PACKAGE+"/files/studio-models/qa-live-legacy-source.bin"
            for route in ([],["run-as",cold.PACKAGE]):
                r = subprocess.run(["adb","shell","-T",*route,"head","-c",str(4194305),path],
                                   capture_output=True,timeout=20)
                if r.returncode==0:
                    assert r.stdout==b"L"*4194304 and not r.stderr
                    print("LEGACY FINISHED",len(r.stdout),hashlib.sha256(r.stdout).hexdigest(),"untouched completed control file",flush=True)
                    break
            else:
                raise AssertionError("Could not independently read the completed legacy control")
        finally:
            if proc.poll() is None:
                proc.terminate()
                try:proc.communicate(timeout=10)
                except subprocess.TimeoutExpired:proc.kill();proc.communicate(timeout=10)

def main():
    source()
    devices = subprocess.check_output(["adb","devices"],text=True,timeout=10)
    assert [line for line in devices.splitlines()[1:] if line.strip()] == ["emulator-5554\tdevice"]
    assert any(cold.adb("shell","getprop",k).stdout.strip()=="1" for k in ("ro.boot.qemu","ro.kernel.qemu"))
    assert cold.adb("shell","getprop","ro.build.version.sdk").stdout.strip()=="35"
    assert cold.adb("shell","getprop","ro.product.cpu.abi").stdout.strip()=="x86_64"
    pipeline.reset()
    with Peer([Response(0,PREFIX,"hold"),Response(PREFIX,TOTAL-PREFIX)]) as peer, prior.reverse(37372,peer.server.server_port):
        job, checkpoint, pid = pipeline.pause(peer,PREFIX,PREFIX)
        seen = {pid}
        legacy = legacy_snapshot()
        oldref, base, initial = base_snapshot()
        assert base[path_for(oldref)].identity[1:3] != legacy["legacy.bin"].identity[1:3]
        print("OLD predecessor",ref(oldref),"fresh inode",base[path_for(oldref)].identity,
              "retained legacy inode",legacy["legacy.bin"].identity,flush=True)
        pipeline.run("coldPausedNoAutoResume",PREFIX)
        pipeline.unique_cold_pid(seen)
        pipeline.retained(peer,job,checkpoint,[FIRST],PREFIX,PREFIX)
        assert base_snapshot() == (oldref,base,initial) and legacy_snapshot()==legacy
        pipeline.run("exactRangeVerifies",PREFIX)
        pipeline.unique_cold_pid(seen)
        db = pipeline.snapshot(job,TOTAL,PREFIX)
        advanced(checkpoint,db,PREFIX,TOTAL)
        owner_and_wire(job,db,peer)
        assert base_snapshot() == (oldref,base,initial) and legacy_snapshot()==legacy
        pipeline.run("coldVerifiedWithoutAutoDownload",PREFIX)
        pipeline.unique_cold_pid(seen)
        owner_and_wire(job,db,peer)
        def verified(phase, staged=None, settled=False):
            result = phases(job,oldref,base,initial,phase,staged)
            assert legacy_snapshot() == legacy
            owner_and_wire(job,db,peer,settled)
            return result
        staged = kill_phase("generationPrePointerKill",job,seen,lambda:verified("staged"))
        print("BEFORE pointer replacement:",ref(staged[0]),"candidate inode",staged[1].identity,flush=True)
        pipeline.run("generationColdStaged")
        pipeline.unique_cold_pid(seen)
        assert verified("staged")==staged
        # Unknown inventory explicitly holds; it is neither adopted nor cleaned.
        quiet_stop()
        decoy = DIR+"/qa-unowned-decoy"
        absent(decoy);adb("touch",decoy)
        decoy_record = exact_record(decoy,b"")
        pipeline.run("generationColdHeld")
        pipeline.unique_cold_pid(seen)
        assert exact_record(decoy,b"")==decoy_record
        quiet_stop()
        assert exact_record(decoy,b"")==decoy_record
        adb("rm",decoy);absent(decoy)
        assert verified("staged")==staged
        kill_phase("generationPostPointerKill",job,seen,lambda:verified("published",staged))
        print("AFTER pointer replacement:",ref(staged[0]),"same candidate inode",staged[1].identity,flush=True)
        pipeline.run("generationColdPublished")
        pipeline.unique_cold_pid(seen)
        verified("published",staged)
        pipeline.run("generationSettleExplicitly")
        pipeline.unique_cold_pid(seen)
        verified("settled",staged,True)
        pipeline.run("generationColdSettled")
        pipeline.unique_cold_pid(seen)
        verified("settled",staged,True)
        print("FINAL", sorted(seen),"one initial GET, one exact Range GET; three actual process deaths, no cold GET or automatic publish/settle; old and legacy copies retained, terminal DB unchanged",flush=True)
    # Run provider control last: requireLegacyIdle rejects even completed rows.
    # No assumption that resetting a package eliminates OS-owned row history.
    active_legacy_control()

if __name__ == "__main__":
    main()
