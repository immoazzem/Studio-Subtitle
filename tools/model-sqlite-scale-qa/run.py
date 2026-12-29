#!/usr/bin/env python3
"""Host-only independent scale fixture, wire and SQLite/candidate readbacks on disposable API35."""
import contextlib
import hashlib
import http.server
import importlib.util
import os
from pathlib import Path
import re
import socket
import sqlite3
import subprocess
import tempfile
import threading
import uuid

def module(name, path):
    s = importlib.util.spec_from_file_location(name, path)
    m = importlib.util.module_from_spec(s)
    s.loader.exec_module(m)
    return m

bound = module("bound_scale", "tools/model-bound-generation-qa/run.py")
prior, cold = bound.prior, bound.cold
BLOCK = 65536
TOTAL = 33554469
PREFIX = 8388608
PORT = 37375
URL = "http://127.0.0.1:37375/scale"
PIN = "7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce"
TAG = '"large-A"'
FIRST = ("GET", "/scale", (), (), ("identity",))
RANGE = ("GET", "/scale", (f"bytes={PREFIX}-{TOTAL-1}",), (TAG,), ("identity",))
MARKER = "no_backup/studio-model-owner-v1"
INSTALLED = "files/qa-installed.bin"

def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()

def fixture(path):
    with path.open("wb") as f:
        for pos in range(0, TOTAL, BLOCK):
            f.write(hashlib.shake_256(b"studio-sqlite-scale-v1/"+str(pos).encode())
                    .digest(min(BLOCK, TOTAL-pos)))
    assert path.stat().st_size == TOTAL and digest(path) == PIN
    print("host independent original", TOTAL, "sha256", PIN, flush=True)

@contextlib.contextmanager
def origin(path):
    requests, offered, errors = [], [], []
    closed = threading.Event()
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        def log_message(self, *_):
            pass
        def do_GET(self):
            def headers(name):
                return tuple(self.headers.get_all(name, []))
            req = (self.command, self.path, headers("Range"), headers("If-Match"),
                   headers("Accept-Encoding"))
            requests.append(req)
            self.close_connection = True
            expected = FIRST if len(requests) == 1 else RANGE if len(requests) == 2 else None
            if req != expected:
                errors.append(("unexpected GET", req))
                self.send_error(400)
                return
            first = req == FIRST
            start, count = (0, PREFIX) if first else (PREFIX, TOTAL-PREFIX)
            self.send_response(200 if first else 206)
            self.send_header("ETag", TAG)
            self.send_header("Content-Length", str(TOTAL if first else count))
            if not first:
                self.send_header("Content-Range", f"bytes {PREFIX}-{TOTAL-1}/{TOTAL}")
            self.end_headers()
            try:
                with path.open("rb") as f:
                    f.seek(start)
                    remaining = count
                    while remaining:
                        block = f.read(min(BLOCK, remaining))
                        assert block
                        self.wfile.write(block)
                        remaining -= len(block)
                self.wfile.flush()
                offered.append(count)
                if first:
                    # No remainder is ever sent. Require actual disconnect.
                    self.connection.settimeout(30)
                    try:
                        if self.connection.recv(1) == b"":
                            closed.set()
                    except ConnectionResetError:
                        closed.set()
                    except socket.timeout:
                        errors.append(("first GET did not disconnect",))
            except (BrokenPipeError, ConnectionResetError) as e:
                errors.append(("body write failed", type(e).__name__))
    with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        try:
            with prior.reverse(PORT, server.server_port):
                yield requests, offered, closed, errors
        finally:
            server.shutdown()
            t.join(timeout=10)

def command(case, baseline=False):
    args = ["adb", "shell", "am", "instrument", "-w", "-e", "modelFixture", "loopback"]
    if baseline:
        args += ["-e", "scaleBaseline", "yes"]
    return args + ["-e", "class", "com.studiosubtitle.ScaleJourney#"+case, cold.RUNNER]

def run(case, baseline=False):
    r = subprocess.run(command(case, baseline), text=True, stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=300)
    print(case, "BASELINE" if baseline else "", r.stdout, flush=True)
    if baseline:
        assert "no separate candidate" in r.stdout
        assert re.search(r"FAILURES!!!", r.stdout) and not re.search(r"^OK \(", r.stdout, re.M)
    else:
        assert r.returncode == 0 and re.search(r"^OK \(1 test\)\s*$", r.stdout, re.M), case

def pull(remote, local):
    # Persist binary ADB output to a temporary host file, never a whole-file capture.
    with local.open("wb") as f:
        subprocess.run(["adb", "exec-out", "run-as", cold.PACKAGE, "cat", remote],
                       stdout=f, stderr=subprocess.PIPE, timeout=120, check=True)

def present(remote):
    return cold.adb("shell", "run-as", cold.PACKAGE, "test", "-e", remote,
                    check=False).returncode == 0

def compare(local, original, n):
    assert local.stat().st_size == n
    h = hashlib.sha256()
    with local.open("rb") as a, original.open("rb") as b:
        for off in range(0, n, BLOCK):
            size = min(BLOCK, n-off)
            chunk = a.read(size)
            assert len(chunk) == size and chunk == b.read(size), (local.name, off)
            h.update(chunk)
        assert a.read(1) == b""
    return h.hexdigest()

def owner():
    g = prior.read("files/scale-owner").decode("ascii").strip()
    assert str(uuid.UUID(g)) == g
    spec = "\n".join([g, "qa-scale-original.bin", hashlib.sha256(URL.encode()).hexdigest(),
                       str(TOTAL), PIN])
    expected = ("STUDIO_MODEL_OWNER 2\n"+spec+"\n").encode("ascii")
    assert prior.read(MARKER) == expected
    assert prior.read(INSTALLED) == b"unrelated installed fixture\n"
    return g, spec

def snapshot(root, original, g, spec, candidate=None):
    d = "no_backup/studio-model-job-"+g
    names = set(cold.adb("shell", "run-as", cold.PACKAGE, "ls", "-1", d).stdout.splitlines())
    expected = {"chunks.sqlite", "writer.lock"}
    if candidate is not None:
        expected.add("qa-candidate.bin")
    assert names == expected, (names, expected)
    assert owner() == (g, spec)
    db = root/"readback.sqlite"
    pull(d+"/chunks.sqlite", db)
    h = hashlib.sha256()
    prefix_hash = hashlib.sha256()
    off = rows = 0
    with original.open("rb") as f, contextlib.closing(sqlite3.connect(
            db.as_uri()+"?mode=ro&immutable=1", uri=True)) as c:
        assert c.execute("PRAGMA integrity_check").fetchall() == [("ok",)]
        [(identity, stream, tag, n, psum, phase)] = c.execute(
            "SELECT identity,stream,tag,prefix,psum,phase FROM receipt").fetchall()
        assert identity == spec and str(uuid.UUID(stream)) == stream
        assert tag == TAG and n == PREFIX and phase == 2
        for pos, kind, token, body, proof in c.execute(
                "SELECT pos,kind,stream,body,proof FROM chunk ORDER BY pos"):
            assert pos == off and token == stream and len(body) == min(BLOCK, TOTAL-pos)
            assert kind == ("P" if pos < PREFIX else "R") and not (pos < PREFIX < pos+len(body))
            assert body == f.read(len(body)), ("wrong committed byte", pos)
            assert proof == hashlib.sha256((spec+"\n"+stream+"\n"+kind+"\n"+
                                            str(pos)+"\n").encode("ascii")+body).hexdigest()
            h.update(body)
            if pos < PREFIX:
                prefix_hash.update(body)
            off += len(body)
            rows += 1
        assert f.read(1) == b""
    assert (rows, off, h.hexdigest(), prefix_hash.hexdigest()) == (513, TOTAL, PIN, psum)
    dbhash = digest(db)
    print("independent SQLite readback", rows, "rows", off, "bytes", "prefix", n,
          "prefix sha256", psum, "full sha256", PIN, "database sha256", dbhash, flush=True)
    if candidate is not None:
        local = root/"candidate.bin"
        pull(d+"/qa-candidate.bin", local)
        candidate_hash = compare(local, original, candidate)
        if candidate == TOTAL:
            assert candidate_hash == PIN
        else:
            assert candidate_hash == psum and candidate == PREFIX
        print("separate candidate readback", candidate, "bytes", candidate_hash, flush=True)
    return dbhash

def check_wire(peer):
    requests, offered, closed, errors = peer
    assert closed.wait(8), "first GET did not close with suffix withheld"
    assert requests == [FIRST, RANGE] and offered == [PREFIX, TOTAL-PREFIX] and not errors, (
        requests, offered, errors)
    print("wire GET history", requests, "offered", offered, flush=True)

def reset():
    assert cold.adb("shell", "pm", "clear", cold.PACKAGE).stdout.strip() == "Success"

def main():
    assert os.getenv("GITHUB_ACTIONS") == "true"
    assert os.getenv("GITHUB_REF") == "refs/heads/qa/model-sqlite-scale-publication"
    assert any(cold.adb("shell", "getprop", k).stdout.strip() == "1"
               for k in ("ro.kernel.qemu", "ro.boot.qemu"))
    assert cold.adb("shell", "getprop", "ro.build.version.sdk").stdout.strip() == "35"
    assert cold.adb("shell", "getprop", "ro.product.cpu.abi").stdout.strip() == "x86_64"
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        original = root/"host-original.bin"
        fixture(original)
        reset()
        with origin(original) as peer:
            run("seedAndVerify")
            check_wire(peer)
            g, spec = owner()
            before = snapshot(root, original, g, spec)
            # Red: the same QA assertion without candidate creation.
            run("materializeAndReadBack", baseline=True)
            assert snapshot(root, original, g, spec) == before
            check_wire(peer)
            run("materializeAndReadBack")
            assert snapshot(root, original, g, spec, TOTAL) == before
            check_wire(peer)
            run("heldAndUntouched")
            assert snapshot(root, original, g, spec, TOTAL) == before
            check_wire(peer)
        reset()
        with origin(original) as peer:
            run("seedAndVerify")
            check_wire(peer)
            g, spec = owner()
            before = snapshot(root, original, g, spec)
            live = subprocess.Popen(command("copyUntilExternalKill"),
                                    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            try:
                def acknowledged():
                    if live.poll() is not None:
                        raise AssertionError("copy ended before forced-prefix ACK: "+live.communicate()[0])
                    r = cold.adb("shell", "run-as", cold.PACKAGE, "cat", "files/scale-kill", check=False)
                    m = re.fullmatch(r"([1-9][0-9]*) ([a-f0-9-]{36}) 8388608", r.stdout.strip())
                    if r.returncode == 0 and m and m[2] == g and cold.package_pids() == [m[1]]:
                        return m[1]
                pid = cold.wait_for("exact live PID/generation with forced 8MiB candidate",
                                    acknowledged, 120)
                d = "no_backup/studio-model-job-"+g
                candidate = root/"live-prefix.bin"
                pull(d+"/qa-candidate.bin", candidate)
                compare(candidate, original, PREFIX)
                check_wire(peer)
                assert live.poll() is None and cold.package_pids() == [pid]
                cold.adb("shell", "run-as", cold.PACKAGE, "kill", "-9", pid)
                cold.wait_for("forced-prefix writer PID gone", lambda: pid not in cold.package_pids())
                out = live.communicate(timeout=30)[0]
                print("literal external SIGKILL", pid, g, out, flush=True)
                assert re.search(r"shortMsg\s*=\s*Process crashed", out, re.I)
                assert not re.search(r"^OK \(", out, re.M)
            finally:
                if live.poll() is None:
                    live.terminate()
                    live.communicate(timeout=15)
            assert snapshot(root, original, g, spec, PREFIX) == before
            check_wire(peer)
            run("heldAndUntouched")
            assert snapshot(root, original, g, spec, PREFIX) == before
            check_wire(peer)
        print("5 passing instrumentation executions, 1 intentional baseline RED, 1 externally killed execution;"
              " separate full and 8MiB partial candidates; no new GETs during materialization/cold holds.",
              flush=True)

if __name__ == "__main__":
    main()
