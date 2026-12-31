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
    requests: int = 0             # accepted responses, not connections
    count: int = 0                # contiguous distinct source bytes offered
    sha: str = ""
    held: bool = False
    complete: bool = False
    wire: int = 0                 # includes any overlapping suffixes
    resumes: int = 0
    last_start: int = 0
    active: bool = False


class Refused(ValueError):
    def __init__(self, reason, status=400):
        super().__init__(reason)
        self.status = status


def select_span(pin, row, ranges, if_range, if_match, released):
    """Return the exact [start,end) for this immutable representation, or refuse.
    AOSP may use If-Match, not If-Range. Never infer either from the preceding GET.
    """
    tag = '"' + pin.sha + '"'
    if any(len(v)>1 for v in (ranges,if_range,if_match)):
        raise Refused("duplicate range or validator")
    if row.active:
        raise Refused("overlapping active request",409)
    if not ranges:
        if if_range or if_match or row.requests:
            raise Refused("duplicate or conditional full request",412)
        return 0,pin.size
    value=ranges[0]
    m=re.fullmatch(r"bytes=([0-9]{1,18})-([0-9]{0,18})",value)
    if not m:
        raise Refused("malformed or multiple ranges",416)
    start=int(m[1])
    end=pin.size if not m[2] else int(m[2])+1
    if m[1]!=str(start) or (m[2] and m[2]!=str(end-1)) or not (0<start<end==pin.size):
        raise Refused("not an exact positive in-bounds suffix",416)
    if not (if_range or if_match):
        raise Refused("missing strong continuation validator",412)
    if any(v!=tag for v in if_range+if_match):
        raise Refused("wrong or weak continuation validator",412)
    if not released or not row.held or not row.requests or start>row.count:
        raise Refused("no prior authorized contiguous offer reaches offset",409)
    if row.resumes>=2 or start<=row.last_start:
        raise Refused("repeated, regressing or over-budget continuation",409)
    return start,end


class Peer:
    def __init__(self, root, specs=SPECS, prefix=PREFIX, *, authority=None):
        self.root = Path(root)
        self.specs = specs
        assert 0 < prefix and all(prefix < pin.size for pin in specs.values())
        self.prefix = prefix
        self.files = verify_pair(root,specs)
        # Serve immutable objects checked against the strong packed identity.
        self.bodies={}
        for name,pin in specs.items():
            with (self.root/name).open("rb") as f:
                body=f.read(pin.size+1)
            assert (len(body),hashlib.sha256(body).hexdigest())==(pin.size,pin.sha)
            self.bodies[name]=body
        self.rows={n:Offered() for n in specs}
        self.hashers={n:hashlib.sha256() for n in specs}
        self.errors=[]
        self.lock=threading.Lock()
        self.release=threading.Event()
        self.abort=threading.Event()
        self.conns={}
        self.next_conn=0
        self.trace=[]
        outer=self

        class Handler(BaseHTTPRequestHandler):
            protocol_version="HTTP/1.1"
            def log_message(self, format, *args):
                pass
            def do_HEAD(self): self.handle_method()
            def do_POST(self): self.handle_method()
            def do_GET(self): self.handle_method()
            def handle_method(self):
                self.close_connection=True
                conn=outer.conns[self.connection]
                vals=lambda key:self.headers.get_all(key) or []
                ranges,ir,im=vals("Range"),vals("If-Range"),vals("If-Match")
                # These are only the synthetic peer's bounded HTTP fields.
                # Never dump arbitrary headers (credentials/cookies, etc.).
                clipped=lambda vs:[v[:160] for v in vs[:3]]
                named=next((n for n in outer.specs if self.path=="/models/"+n),None)
                parsed=re.fullmatch(r"bytes=([0-9]{1,18})-([0-9]{0,18})",ranges[0]) if len(ranges)==1 else None
                outer.event("request",conn,method=self.command,path=self.path[:160],host=clipped(vals("Host")),
                            range=clipped(ranges),ifRange=clipped(ir),ifMatch=clipped(im),
                            requestedOffset=int(parsed[1]) if parsed else None)
                row=None
                start=end=pos=None
                status=None
                digest=hashlib.sha256()
                try:
                    if self.command!="GET":raise Refused("unexpected method",405)
                    if vals("Host")!=[outer.authority]:raise Refused("unexpected source authority",421)
                    if named is None:raise Refused("unexpected object path",404)
                    if any(vals(key) for key in ("If-None-Match","If-Modified-Since","If-Unmodified-Since","Transfer-Encoding")):
                        raise Refused("unexpected request condition")
                    pin=outer.specs[named]
                    with outer.lock:
                        state=outer.rows[named]
                        start,end=select_span(pin,state,ranges,ir,im,outer.release.is_set())
                        state.active=True
                        row=state
                        row.requests+=1
                        if start:row.resumes+=1;row.last_start=start
                    pos=start
                    status=206 if start else 200
                    self.connection.settimeout(30)
                    self.send_response(status)
                    self.send_header("Content-Type","application/octet-stream")
                    self.send_header("Content-Length",str(end-start))
                    self.send_header("ETag",'"'+pin.sha+'"')
                    self.send_header("Accept-Ranges","bytes")
                    if start:self.send_header("Content-Range",f"bytes {start}-{end-1}/{pin.size}")
                    self.send_header("Connection","close")
                    self.end_headers()
                    outer.event("response",conn,status=status,start=start,endExclusive=end,etag=pin.sha)
                    body=memoryview(outer.bodies[named])
                    while pos<end:
                        target=outer.prefix if pos<outer.prefix and not row.held else end
                        piece=body[pos:min(pos+65536,target)]
                        self.wfile.write(piece);self.wfile.flush()
                        old_pos=pos
                        pos+=len(piece)
                        digest.update(piece)
                        with outer.lock:
                            assert old_pos<=row.count
                            if pos>row.count:
                                outer.hashers[named].update(piece[row.count-old_pos:])
                                row.count=pos
                            row.wire+=len(piece)
                            assert row.wire<=3*pin.size
                            wait_for_host=not row.held and pos==outer.prefix
                            if wait_for_host:row.held=True
                        if wait_for_host:
                            outer.event("held",conn,path=self.path,offeredThrough=pos)
                            if not outer.release.wait(180) or outer.abort.is_set():
                                raise AssertionError("host did not authorize remainder")
                    assert digest.hexdigest()==hashlib.sha256(body[start:end]).hexdigest()
                    with outer.lock:
                        assert row.count==pin.size and outer.hashers[named].hexdigest()==pin.sha
                        row.sha=pin.sha
                        row.complete=True
                    outer.event("body_offered",conn,status=status,start=start,endExclusive=pos,
                                offered=pos-start,bodySha=digest.hexdigest())
                except Refused as exc:
                    outer.event("refused",conn,status=exc.status,reason=str(exc),offered=0)
                    outer.record_error(f"connection {conn}: {exc}")
                    self.send_error(exc.status,str(exc))
                except (BrokenPipeError,ConnectionResetError,TimeoutError) as exc:
                    # A write can be interrupted by the client. Only counted successful
                    # writes contribute to coverage; a later exact conditional suffix
                    # and an independent installed read are still mandatory to pass.
                    outer.event("write_interrupted",conn,status=status,start=start,endExclusive=pos,
                                offered=pos-start if pos is not None else 0,bodySha=digest.hexdigest(),error=type(exc).__name__)
                    if row is None or not row.held:outer.record_error("connection ended before held evidence")
                except Exception as exc:
                    outer.event("handler_error",conn,reason=type(exc).__name__,position=pos)
                    outer.record_error(f"connection {conn}: {type(exc).__name__}: {exc}")
                finally:
                    if row is not None:
                        with outer.lock:row.active=False

            def send_error(self,code,message=None,explain=None):
                if self.command not in ("GET","HEAD","POST"):
                    outer.record_error("unexpected HTTP method")
                super().send_error(code,message,explain)

        class Server(ThreadingHTTPServer):
            daemon_threads=True
            allow_reuse_address=False
            def get_request(self):
                sock,addr=super().get_request()
                with outer.lock:
                    outer.next_conn+=1
                    conn=outer.next_conn
                    outer.conns[sock]=conn
                outer.event("socket_open",conn,clientPort=addr[1])
                return sock,addr
            def close_request(self,sock):
                with outer.lock:conn=outer.conns.pop(sock,None)
                super().close_request(sock)
                outer.event("socket_closed",conn)

        self.server=Server(("127.0.0.1",0),Handler)
        self.authority=authority or f"127.0.0.1:{self.server.server_port}"
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True)

    @property
    def port(self):
        return self.server.server_port

    def event(self,kind,conn,**fields):
        with self.lock:
            if len(self.trace)>=128:
                if "trace budget exceeded" not in self.errors:self.errors.append("trace budget exceeded")
                return
            evt=dict(seq=len(self.trace)+1,kind=kind,connection=conn,**fields)
            self.trace.append(evt)
            print("TINYASR_PEER_EVENT",json.dumps(evt,sort_keys=True),flush=True)

    def record_error(self,error):
        with self.lock:self.errors.append(error)

    def snapshot(self):
        with self.lock:
            assert not self.errors,f"HTTP peer rejected a request: {self.errors}"
            return {n:Offered(**vars(row)) for n,row in self.rows.items()}

    def assert_complete(self):
        rows=self.snapshot()
        assert all(row.requests==1+row.resumes and 0<=row.resumes<=2 and not row.active and
            row.held and row.complete and (row.count,row.sha)==(self.specs[n].size,self.specs[n].sha) and
            row.count<=row.wire<=row.requests*row.count for n,row in rows.items()),rows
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


def verify_settlement(raw,witness,journal,specs=SPECS):
    data=strict_json(raw)
    assert type(data) is dict and set(data)=={"previous","remaining","installed"}
    assert type(data["previous"]) is dict and all(type(v) is int for v in data["previous"].values())
    assert data["previous"]==witness["journal"] and set(data["previous"])==set(specs)
    assert data["remaining"]==[] and parse_journal(journal)=={}, "provider or durable row not settled"
    assert type(data["installed"]) is dict and set(data["installed"])==set(specs)
    held={r["name"]:r for r in witness["rows"]}
    ids=set()
    for name,pin in specs.items():
        f=data["installed"][name]
        assert type(f) is dict and set(f)=={"path","size","dev","ino"}
        assert all(type(f[k]) is int and f[k]>0 for k in ("size","dev","ino"))
        assert f["path"]==APP_ROOT+name and f["size"]==pin.size
        identity=(f["dev"],f["ino"])
        assert identity not in ids
        ids.add(identity)
        if held[name]["stageIno"] and held[name]["status"]==2:
            assert identity==(held[name]["stageDev"],held[name]["stageIno"])
    return data


def app_readback(directory,specs=SPECS):
    """Read actual final Android files with a size cap, never from the source fixture.
    Keep this result separate from the app's own verification and the later SAF pull.
    """
    import stat
    directory.mkdir()
    def run_as(*cmd,timeout=15):
        return adb("shell","-T","run-as",PACKAGE,*cmd,timeout=timeout).stdout
    def names():
        return run_as("ls","-1A",APP_ROOT).decode("utf-8").splitlines()
    def file_stat(path,pin):
        # toybox stat defaults to lstat (no -L); device view only, compare in this namespace.
        values=run_as("stat","-c","%f:%s:%d:%i",path).decode("ascii").strip().split(":")
        assert len(values)==4
        mode,size,dev,ino=int(values[0],16),*(int(n) for n in values[1:])
        assert stat.S_ISREG(mode) and size==pin.size and dev>0 and ino>0
        return values
    assert sorted(names())==sorted(specs),"unexpected pre-SAF model directory contents"
    observed={}
    for name,pin in specs.items():
        path=APP_ROOT+name
        seen=file_stat(path,pin)
        with (directory/name).open("xb") as out:
            r=subprocess.run(["adb","shell","-T","run-as",PACKAGE,"head","-c",str(pin.size+1),path],
                             stdout=out,stderr=subprocess.PIPE,timeout=120,check=True)
            assert not r.stderr.strip(), "unexpected stderr during independent installed read"
        assert file_stat(path,pin)==seen,"installed identity changed during independent read"
        observed[name]=seen
    assert sorted(names())==sorted(specs)
    verified=verify_pair(directory,specs,exact=True)
    print("TINYASR_INSTALLED_BEFORE_SAF_PINS",json.dumps(verified,sort_keys=True),flush=True)
    print("TINYASR_INSTALLED_STAT_STABLE",json.dumps(observed,sort_keys=True),flush=True)
    return verified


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
    with Peer(fixture,authority=ORIGIN.removeprefix("http://")) as peer:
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
                raw_settled=wait_for_marker("download-complete",proc,peer,320)
                wait_until(lambda:all(not r.active for r in peer.snapshot().values()),5,"peer response not settled")
                complete=peer.assert_complete()
                settled=verify_settlement(raw_settled,witness,private_file(JOURNAL))
                print("TINYASR_DOWNLOADS_SETTLED",json.dumps(settled,sort_keys=True),flush=True)
                print("TINYASR_DISTINCT_AND_WIRE_OFFERS",json.dumps({n:vars(v) for n,v in complete.items()},sort_keys=True),flush=True)
                assert private_file(MARK+"offline-ready",optional=True) is None
                installed=app_readback(tmp/"independent-installed-before-saf")
                assert installed==peer.files,"device readback differs from independent official source"
                assert private_file(MARK+"download-complete")==raw_settled and parse_journal(private_file(JOURNAL))=={}
                assert peer.assert_complete()==complete,"new request while independently checking installed models"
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
