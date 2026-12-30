"""Independent tiny HTTP origin and immutable SQLite evidence; no Android hooks."""
import hashlib
import http.server
import re
import socket
import sqlite3
import tempfile
import threading
import uuid
from pathlib import Path
from typing import NamedTuple

BODY = bytes((73*i + 17*(i//4) + i//32 + 91) % 256 for i in range(24607))
PIN = "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b"
TAG = '"qa-version-A"'
FIRST = ("GET", "/model", (), (), ("identity",))
TOTAL = len(BODY)


def range_request(start):
    return ("GET", "/model", (f"bytes={start}-{TOTAL-1}",), (TAG,), ("identity",))


class Response(NamedTuple):
    start: int
    count: int
    mode: str = "complete"


class Peer:
    """Prescribed responses; even a wrong/duplicate request is counted and refused."""
    def __init__(self, responses, *, body=BODY):
        assert isinstance(body, bytes) and len(body) == TOTAL
        self.body = body
        self.responses = tuple(responses)
        self.requests = []
        self.offered = []
        self.closed = [threading.Event() for _ in responses]
        self.drained = threading.Event()
        self.lock = threading.Lock()
        peer = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *_):
                pass

            def do_GET(self):
                def headers(name):
                    return tuple(self.headers.get_all(name, []))
                req = (self.command, self.path, headers("Range"), headers("If-Match"), headers("Accept-Encoding"))
                with peer.lock:
                    i = len(peer.requests)
                    peer.requests.append(req)
                self.close_connection = True
                if i >= len(peer.responses):
                    self.send_error(400)
                    return
                response = peer.responses[i]
                start, count, mode = response
                if req != (range_request(start) if start else FIRST):
                    self.send_error(400)
                    return
                self.send_response(206 if start else 200)
                self.send_header("ETag", '"stale"' if mode == "stale" else TAG)
                if start:
                    self.send_header("Content-Range", f"bytes {start}-{TOTAL-1}/{TOTAL}")
                self.send_header("Content-Length", str(TOTAL-start))
                self.send_header("Connection", "close")
                self.end_headers()
                try:
                    self.wfile.write(peer.body[start:start+count])
                    self.wfile.flush()
                    with peer.lock:
                        peer.offered.append((i, start, count))
                    if mode == "hold":
                        # Remaining body is *never* released. Closure must be observed from
                        # the actual client, before the host kills any live app PID.
                        self.connection.settimeout(0.25)
                        import time
                        end = time.monotonic()+30
                        while time.monotonic()<end and not peer.drained.is_set():
                            try:
                                if self.connection.recv(1) == b"":
                                    peer.closed[i].set()
                                break
                            except socket.timeout:
                                continue
                except (BrokenPipeError, ConnectionResetError):
                    if mode == "hold":
                        peer.closed[i].set()

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.drained.set()
        self.server.shutdown()
        self.server.server_close()
        self.thread.join()


class Snapshot(NamedTuple):
    blob: bytes
    rows: tuple
    stream: str


def snapshot_bytes(blob, generation, prefix, original, *, body=BODY, pin=PIN, name="qa-owned-original.bin"):
    """Validate full independent data and exact row roles/digests, not UI or receipt claims."""
    assert isinstance(body, bytes) and len(body) == TOTAL and 0 < original <= prefix <= TOTAL
    assert str(uuid.UUID(generation)) == generation
    assert re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]{0,127}", name)
    spec = "\n".join([generation, name,
        hashlib.sha256(b"http://127.0.0.1:37372/model").hexdigest(), str(TOTAL), pin])
    sha = lambda data: hashlib.sha256(data).hexdigest()
    assert sha(body) == pin
    with tempfile.TemporaryDirectory() as d:
        db = Path(d) / "readback.sqlite"
        db.write_bytes(blob)
        with sqlite3.connect(db.as_uri()+"?mode=ro&immutable=1", uri=True) as c:
            assert c.execute("PRAGMA integrity_check").fetchall() == [("ok",)]
            assert c.execute("PRAGMA user_version").fetchall() == [(2,)]
            [(key, identity, stream, tag, pos, psum, phase, start, osum)] = c.execute(
                "SELECT k,identity,stream,tag,prefix,psum,phase,original,osum FROM receipt").fetchall()
            assert key == 1 and identity == spec and tag == TAG and str(uuid.UUID(stream)) == stream
            assert pos == prefix and start == original and phase == (2 if prefix == TOTAL else 1)
            assert psum == sha(body[:prefix]) and osum == sha(body[:original])
            off = 0
            rows = tuple(c.execute("SELECT pos,kind,stream,body,proof FROM chunk ORDER BY pos"))
            assert 0 < len(rows) <= 256
            for pos, kind, token, data, proof in rows:
                assert pos == off and token == stream and 0 < len(data) <= 4096
                assert kind == ("P" if off < original else "R")
                assert not (off < original < off+len(data)), "row crosses original boundary"
                assert proof == sha(f"{spec}\n{stream}\n{kind}\n{pos}\n".encode("ascii")+data)
                assert data == body[off:off+len(data)]
                off += len(data)
            assert off == prefix
            print("Independent v2 readback", "terminal" if prefix==TOTAL else "paused", "original", original,
                  "durable", prefix, "rows", len(rows), "sha", psum, flush=True)
    return Snapshot(blob, rows, stream)


def advanced(before, after, prior, now, *, body=BODY):
    """Prove old rows survive *exactly*, and account for every newly committed byte."""
    assert before.stream == after.stream and before.rows == after.rows[:len(before.rows)]
    new_rows = after.rows[len(before.rows):]
    assert new_rows and new_rows[0][0] == prior
    assert all(r[1] == "R" for r in new_rows)
    tail = b"".join(r[3] for r in new_rows)
    assert now-prior == len(tail) and tail == body[prior:now]
