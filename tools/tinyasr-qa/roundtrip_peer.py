#!/usr/bin/env python3
"""Independent bounded two-object peer and verifier for the disposable Android QA journey.

The HTTP peer uses original, pinned compressed model bytes, not prerecorded
Android progress. The instrumentation emits a snapshot of the actual provider
query; this host checks that snapshot against a separately read on-disk journal,
the exact paths and the actual independently offered source bytes. The final
SAF backup files are pulled and hashed independently, compressed AND inflated.
"""
import argparse
from dataclasses import dataclass
import gzip
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import subprocess
import threading
import time
import xml.etree.ElementTree as ET

from fixture import PINS

PACKAGE = "com.studiosubtitle"
MARK = "cache/tinyasr-roundtrip/"
JOURNAL = "shared_prefs/studio_model_downloads_v1.xml"
APP_ROOT = "/storage/emulated/0/Android/data/" + PACKAGE + "/files/studio-models/"
BACKUP_DIR = "/sdcard/Download/StudioTinyASRQA"
ORIGIN = "http://127.0.0.1:37371"
CLASS = PACKAGE + ".TinyAsrDownloadBackupJourneyTest"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
PREFIX = 1 << 20
DESCRIPTION = "Download continues if you leave the app"
ROW_FIELDS = {"id","name","url","uri","status","bytes","total","local","description","journalId","stageDev","stageIno"}


@dataclass(frozen=True)
class Pin:
    size: int
    sha: str
    raw_size: int
    raw_sha: str


SPECS = {name: Pin(size, digest, raw_size, raw_sha)
         for name, size, digest, raw_size, raw_sha in PINS}


def hash_stream(stream, limit):
    h = hashlib.sha256()
    count = 0
    while chunk := stream.read(128 * 1024):
        count += len(chunk)
        assert count <= limit, "stream exceeded the pinned finite extent"
        h.update(chunk)
    return count, h.hexdigest()


def verify_pair(root, specs=SPECS, *, exact=False):
    root = Path(root)
    assert root.is_dir() and not root.is_symlink()
    if exact:
        assert {p.name for p in root.iterdir()} == set(specs), "unexpected backup filenames"
    result = {}
    for name, pin in specs.items():
        path = root / name
        assert path.is_file() and not path.is_symlink(), f"missing ordinary pinned file: {name}"
        with path.open("rb") as file:
            compressed = hash_stream(file, pin.size)
        with gzip.open(path, "rb") as file:
            raw = hash_stream(file, pin.raw_size)
        assert compressed == (pin.size, pin.sha), f"{name} compressed SHA/size mismatch"
        assert raw == (pin.raw_size, pin.raw_sha), f"{name} decompressed SHA/size mismatch"
        result[name] = {"bytes":compressed[0], "sha256":compressed[1],
                        "rawBytes":raw[0],"rawSha256":raw[1]}
    return result


@dataclass
class Offered:
    requests: int = 0
    count: int = 0
    sha: str = ""
    held: bool = False
    complete: bool = False


class Peer:
    def __init__(self, root, specs=SPECS, prefix=PREFIX):
        self.root = Path(root)
        self.specs = specs
        assert 0 < prefix and all(prefix < pin.size for pin in specs.values())
        self.prefix = prefix
        self.files = verify_pair(root, specs)
        self.rows = {n:Offered() for n in specs}
        self.errors = []
        self.lock = threading.Lock()
        self.release = threading.Event()
        self.abort = threading.Event()
        outer = self

        class Handler(BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            def log_message(self, format, *args):
                # Independent structured events below, no untrusted request logging.
                pass
            def refuse(self, reason, status=400):
                outer.record_error(reason)
                self.close_connection = True
                self.send_error(status, reason)
            def do_HEAD(self):
                self.refuse("unexpected HEAD")
            def do_POST(self):
                self.refuse("unexpected POST")
            def do_GET(self):
                self.close_connection = True
                if self.headers.get_all("Range") or self.headers.get_all("If-Range"):
                    return self.refuse("range request forbidden")
                names = [n for n in outer.specs if self.path == "/models/" + n]
                if len(names) != 1:
                    return self.refuse("unexpected source", 404)
                name = names[0]
                with outer.lock:
                    row = outer.rows[name]
                    row.requests += 1
                    duplicate = row.requests != 1
                if duplicate:
                    return self.refuse("duplicate provider request")
                pin = outer.specs[name]
                try:
                    self.connection.settimeout(30)
                    self.send_response(200)
                    self.send_header("Content-Type", "application/octet-stream")
                    self.send_header("Content-Length", str(pin.size))
                    self.send_header("ETag", '"' + pin.sha + '"')
                    self.send_header("Accept-Ranges", "none")
                    self.send_header("Connection", "close")
                    self.end_headers()
                    digest = hashlib.sha256()
                    with (outer.root / name).open("rb") as source:
                        for bound in (outer.prefix, pin.size):
                            while row.count < bound:
                                data = source.read(min(65536, bound - row.count))
                                if not data:
                                    raise AssertionError("pinned source became truncated")
                                self.wfile.write(data)
                                self.wfile.flush()
                                digest.update(data)
                                with outer.lock:
                                    row.count += len(data)
                            if bound == outer.prefix:
                                with outer.lock:
                                    row.held = True
                                print("TINYASR_PEER_HELD",name,row.count,flush=True)
                                if not outer.release.wait(180) or outer.abort.is_set():
                                    raise AssertionError("host did not authorize remainder")
                        assert not source.read(1), "source grew during request"
                    actual = digest.hexdigest()
                    assert row.count == pin.size and actual == pin.sha, "sent bytes failed exact source pin"
                    with outer.lock:
                        row.sha = actual
                        row.complete = True
                    print("TINYASR_PEER_COMPLETE",name,row.count,actual,flush=True)
                except Exception as exc:
                    outer.record_error(f"{name}: {type(exc).__name__}: {exc}")

            def send_error(self, code, message=None, explain=None):
                if self.command not in ("GET","HEAD","POST"):
                    outer.record_error("unexpected HTTP method")
                super().send_error(code, message, explain)

        class Server(ThreadingHTTPServer):
            daemon_threads = True
            allow_reuse_address = False

        self.server=Server(("127.0.0.1",0),Handler)
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True)

    @property
    def port(self):
        return self.server.server_port

    def record_error(self, error):
        with self.lock:
            self.errors.append(error)

    def snapshot(self):
        with self.lock:
            assert not self.errors, f"HTTP peer rejected a request: {self.errors}"
            return {n:Offered(**vars(row)) for n,row in self.rows.items()}

    def assert_complete(self):
        rows=self.snapshot()
        assert all(row.requests == 1 and row.held and row.complete and
            (row.count,row.sha)==(self.specs[n].size,self.specs[n].sha) for n,row in rows.items()), rows
        return rows

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self,typ,value,trace):
        self.abort.set()
        self.release.set()
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)


def strict_json(raw):
    assert type(raw) is bytes and 0 < len(raw) <= 32768, "missing or oversized device snapshot"
    def unique(pairs):
        result={}
        for k,v in pairs:
            assert k not in result, "duplicate JSON field"
            result[k]=v
        return result
    return json.loads(raw.decode("utf-8",errors="strict"),object_pairs_hook=unique,
                      parse_constant=lambda x: (_ for _ in ()).throw(AssertionError("invalid JSON number")))


def parse_journal(raw):
    assert type(raw) is bytes and 0 < len(raw) <= 4096 and b"<!" not in raw, "bad journal"
    root=ET.fromstring(raw)
    assert root.tag=="map" and not root.attrib and not (root.text or "").strip()
    result={}
    for element in root:
        assert element.tag=="long" and set(element.attrib)=={"name","value"} and not len(element)
        assert not (element.text or "").strip() and not (element.tail or "").strip()
        name,value=element.get("name"),element.get("value")
        assert name not in result and re.fullmatch(r"[1-9][0-9]*",value), "journal not an exact positive row map"
        result[name]=int(value)
    return result


def verify_held(raw,journal,offers,specs=SPECS,prefix=PREFIX):
    data = strict_json(raw)
    assert type(data) is dict and set(data)=={"rows"} and type(data["rows"]) is list and len(data["rows"])==len(specs)
    expected = parse_journal(journal)
    assert set(expected)==set(specs) and len(set(expected.values()))==len(specs), "journal not exactly two distinct issued rows"
    found=set()
    live=set()
    actors=set()
    for row in data["rows"]:
        assert type(row) is dict and set(row)==ROW_FIELDS, "unqualified provider evidence"
        name=row["name"]
        assert type(name) is str and name in specs and name not in found
        found.add(name)
        assert all(type(row[k]) is int for k in ("id","journalId","status","bytes","total","stageDev","stageIno"))
        assert row["id"]==row["journalId"]==expected[name] and row["id"]>0
        url=ORIGIN+"/models/"+name
        local="file://"+APP_ROOT+name+".part"
        assert row["url"]==row["uri"]==url and row["description"]==DESCRIPTION
        # Both requests already enqueued. DM may have only one worker active;
        # no fabricated positive bytes or required local file for pending row.
        assert row["status"] in (1,2) and 0<=row["bytes"]<=prefix
        assert row["total"] in (-1,0,specs[name].size)
        assert row["local"] in (None,"",local)
        identity=(row["stageDev"],row["stageIno"])
        assert identity==(0,0) or all(x>0 for x in identity)
        if identity!=(0,0):
            assert identity not in actors, "model stage inode collision"
            actors.add(identity)
        offer=offers[name]
        assert offer.requests in (0,1) and not offer.complete and 0<=offer.count<=prefix
        if row["status"]==1:
            assert row["bytes"]==0, "pending provider row claims transferred bytes"
        if row["bytes"]>0:
            assert row["status"]==2 and row["total"]==specs[name].size and row["local"]==local
            assert identity!=(0,0) and offer.requests==1 and offer.count>=row["bytes"], "provider bytes not corroborated by real offered source"
            live.add(name)
    assert found==set(specs) and live, "no actually running held prefix"
    assert any(offers[n].held and offers[n].count==prefix for n in live), "no completed host prefix offer"
    return {"rows":data["rows"],"journal":expected,"journalSha256":hashlib.sha256(journal).hexdigest()}


def adb(*args, check=True, timeout=30, **kw):
    return subprocess.run(["adb",*args],check=check,timeout=timeout,capture_output=True,**kw)


def private_file(name, optional=False):
    # Shell v2 forwards the real remote status and uses separate stderr;
    # exec-out may return a successful transport on a missing marker.
    r=adb("shell","-T","run-as",PACKAGE,"cat",name,check=False,timeout=10)
    if r.returncode:
        if optional:return None
        raise AssertionError(f"cannot independently read {name}: {r.stderr!r}")
    return r.stdout


def wait_for_marker(name,proc,peer,seconds):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        peer.snapshot()
        raw=private_file(MARK+name,optional=True)
        if raw is not None and len(raw)>0:
            return raw
        assert proc.poll() is None,f"instrumentation exited before {name}: {proc.returncode}"
        time.sleep(.25)
    raise AssertionError("missing device marker "+name)


def wait_until(check,seconds,why):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        if check():return
        time.sleep(.25)
    raise AssertionError(why)


def device_markers():
    raw=adb("logcat","-d","-v","raw","-s","System.out:I",timeout=15).stdout
    assert len(raw)<=2*1024*1024,"device logcat exceeded bounded proof extent"
    lines=[line for line in raw.decode("utf-8",errors="strict").splitlines() if line.startswith("TINYASR_")]
    assert len(lines)<=100 and all(len(line)<=4096 for line in lines),"device markers exceeded bounds"
    return lines


def verify_device_markers(lines):
    def subset(prefix):
        return [line for line in lines if line.startswith(prefix+" ")]
    grant=subset("TINYASR_SAF_TREE_GRANTED")
    assert len(grant)==1 and re.fullmatch(
        r"TINYASR_SAF_TREE_GRANTED id=primary:Download/StudioTinyASRQA read=true write=true confirmationClicked=(?:true|false)",
        grant[0]),"missing actual persisted SAF tree grant"
    negatives=subset("TINYASR_SAF_NEGATIVE_RESTORE")
    assert len(negatives)==3
    for index,line in enumerate(negatives):
        assert line.startswith(f"TINYASR_SAF_NEGATIVE_RESTORE index={index} error=1 file(s) not restored.")
        assert ("failed model verification" if index==2 else "supported model size or name") in line
    japanese=subset("TINYASR_ROUNDTRIP_JAPANESE")
    assert len(japanese)==2
    projects=[]
    for label,line in zip(("before-restore","after-restore"),japanese):
        match=re.fullmatch(rf"TINYASR_ROUNDTRIP_JAPANESE label={label} project=(\S+) cues=([1-9][0-9]*) text=(.+)",line)
        assert match and sum(term in match[3] for term in ("今日","天気","明日","図書館","としょかん","てんき"))>=2,"missing original timed Japanese output"
        projects.append(match[1])
    assert len(set(projects))==2,"same project cannot prove a fresh restored-model job"
    final=subset("TINYASR_DOWNLOAD_SAF_ROUNDTRIP_PASS")
    assert final==[f"TINYASR_DOWNLOAD_SAF_ROUNDTRIP_PASS original={projects[0]} restored={projects[1]} modelCount=2 files=[ja.tzf.gz, silero_vad.onnx.gz]"] or final==[f"TINYASR_DOWNLOAD_SAF_ROUNDTRIP_PASS original={projects[0]} restored={projects[1]} modelCount=2 files=[silero_vad.onnx.gz, ja.tzf.gz]"],"missing actual roundtrip result linked to both Japanese projects"
    return projects


def bounded_tail(path,limit=65536):
    with path.open("rb") as f:
        f.seek(0,2)
        size=f.tell()
        f.seek(max(0,size-limit))
        return f.read(limit).decode("utf-8",errors="replace")


def run(fixture, tmp):
    tmp=Path(tmp)
    assert tmp.is_dir()
    print("TINYASR_SOURCE_PINS",json.dumps(verify_pair(fixture),sort_keys=True),flush=True)
    assert adb("reverse","--list").stdout.strip()==b"", "unexpected preexisting adb reverse mapping"
    with Peer(fixture) as peer:
        adb("reverse","tcp:37371","tcp:"+str(peer.port))
        proc=None
        removed=False
        printed=False
        logs_printed=False
        log=tmp/"roundtrip-instrumentation.txt"
        try:
            with log.open("wb") as output:
                proc=subprocess.Popen(["adb","shell","am","instrument","-w","-r","-e","class",CLASS,RUNNER],
                                      stdout=output,stderr=subprocess.STDOUT)
                raw=wait_for_marker("provider-held.json",proc,peer,150)
                # Provider may have reported bytes before peer bookkeeping sees
                # its full 1 MiB write. Wait briefly for a real held prefix.
                wait_until(lambda:any(r.held for r in peer.snapshot().values()),20,"peer never offered a complete prefix")
                before=private_file(JOURNAL)
                witness=verify_held(raw,before,peer.snapshot())
                assert private_file(JOURNAL)==before,"provider journal changed at held boundary"
                assert private_file(MARK+"provider-held.json")==raw,"provider marker changed while inspected"
                print("TINYASR_PROVIDER_JOURNAL_HELD",json.dumps(witness,sort_keys=True),flush=True)
                peer.release.set()
                wait_for_marker("download-complete",proc,peer,180)
                complete=peer.assert_complete()
                assert parse_journal(private_file(JOURNAL))=={}, "journal not cleared after settled downloads"
                print("TINYASR_DOWNLOADS_SETTLED",json.dumps({n:vars(v) for n,v in complete.items()},sort_keys=True),flush=True)
                adb("reverse","--remove","tcp:37371")
                removed=True
                adb("shell","svc","wifi","disable")
                adb("shell","svc","data","disable")
                wait_until(lambda:adb("shell","settings","get","global","wifi_on").stdout.strip()==b"0" and
                                 adb("shell","settings","get","global","mobile_data").stdout.strip()==b"0" and
                                 not adb("reverse","--list").stdout.strip(),30,"could not verify disabled WiFi/cellular/reverse")
                print("TINYASR_OFFLINE_CONFIRMED wifi_on=0 mobile_data=0 adb_reverse=none",flush=True)
                assert private_file(MARK+"offline-ready",optional=True) is None
                adb("shell","run-as",PACKAGE,"touch",MARK+"offline-ready")
                final=wait_for_marker("roundtrip-complete",proc,peer,300)
                assert final.strip(), "missing completion marker"
                assert proc.wait(timeout=60)==0, "Android test runner did not settle"
            actual=bounded_tail(log)
            print(actual,flush=True)
            printed=True
            assert re.search(r"^OK \(1 test\)\s*$",actual,re.M), "Android instrumentation did not pass exactly 1 test"
            lines=device_markers()
            print("TINYASR_DEVICE_PROOF_LOGS",*lines,sep="\n",flush=True)
            logs_printed=True
            verify_device_markers(lines)
            assert peer.assert_complete()==complete,"peer changed after offline roundtrip"
            names=adb("shell","ls","-1A",BACKUP_DIR,timeout=10).stdout.decode().splitlines()
            assert len(names)==len(set(names)) and set(names)==set(SPECS),f"unexpected SAF destination contents: {names}"
            local=tmp/"independent-backup"
            local.mkdir()
            for name in SPECS:
                adb("pull",BACKUP_DIR+"/"+name,str(local/name),timeout=120)
            backup=verify_pair(local,exact=True)
            print("TINYASR_REAL_SAF_BACKUP_INDEPENDENT_PINS",BACKUP_DIR,json.dumps(backup,sort_keys=True),flush=True)
            assert not adb("reverse","--list").stdout.strip()
            print("TINYASR_DOWNLOAD_BACKUP_ROUNDTRIP_HOST_PASS",flush=True)
        finally:
            if not removed:
                adb("reverse","--remove","tcp:37371",check=False)
            if proc is not None and proc.poll() is None:
                proc.terminate()
                try:proc.wait(timeout=5)
                except subprocess.TimeoutExpired:proc.kill();proc.wait(timeout=5)
            if log.is_file() and not printed:
                print("TINYASR_INSTRUMENTATION_TAIL_ON_FAILURE",bounded_tail(log),sep="\n",flush=True)
            if not logs_printed:
                try:print("TINYASR_DEVICE_LOGS_ON_FAILURE",*device_markers(),sep="\n",flush=True)
                except Exception as exc:print("TINYASR_DEVICE_LOGS_UNAVAILABLE",type(exc).__name__,str(exc)[:300],flush=True)


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("fixture",type=Path)
    parser.add_argument("temp",type=Path)
    args=parser.parse_args()
    run(args.fixture,args.temp)
