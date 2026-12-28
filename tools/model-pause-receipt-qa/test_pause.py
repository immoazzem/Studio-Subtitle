"""Black-box tests of real CLI processes, a private directory, and a loopback HTTP origin."""
import hashlib
import http.server
import os
from pathlib import Path
import queue
import socket
import subprocess
import tempfile
import threading
import unittest

CLASSES = os.environ["STUDIO_PAUSE_CLASSES"]
BODY = bytes((73*i + 17*(i//4) + i//32 + 91) % 256 for i in range(24607))
PIN = "6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b"
N = 8193
TAG = '"qa-version-A"'
FIRST = ("GET", "/model", (), (), ("identity",))
RANGE = ("GET", "/model", ("bytes=8193-24606",), (TAG,), ("identity",))
WAIT = 8


class Origin:
    def __init__(self):
        self.requests = []
        self.closed = threading.Event()
        self.range_seen = threading.Event()
        self.allow_range = threading.Event()
        self.allow_range.set()
        self.first_tags = [TAG]
        self.range_tag = TAG
        self.offered = []
        origin = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, *_):
                pass

            def do_GET(self):
                def headers(name):
                    return tuple(self.headers.get_all(name, []))
                origin.requests.append((self.command, self.path, headers("Range"),
                                        headers("If-Match"), headers("Accept-Encoding")))
                self.close_connection = True
                if not headers("Range"):
                    self.send_response(200)
                    self.send_header("Content-Length", str(len(BODY)))
                    for tag in origin.first_tags:
                        self.send_header("ETag", tag)
                    self.end_headers()
                    try:
                        self.wfile.write(BODY[:N])
                        self.wfile.flush()
                        origin.offered.append(N)
                        # Never send the remainder. An actual close, not a clock delay,
                        # releases this request. Bound a broken client's test instead.
                        self.connection.settimeout(WAIT * 2)
                        if self.connection.recv(1) == b"":
                            origin.closed.set()
                    except (BrokenPipeError, ConnectionResetError):
                        origin.closed.set()
                    except socket.timeout:
                        pass
                else:
                    origin.range_seen.set()
                    if not origin.allow_range.wait(WAIT * 2):
                        return
                    self.send_response(206)
                    self.send_header("ETag", origin.range_tag)
                    self.send_header("Content-Range", "bytes 8193-24606/24607")
                    self.send_header("Content-Length", str(len(BODY)-N))
                    self.end_headers()
                    try:
                        self.wfile.write(BODY[N:])
                        self.wfile.flush()
                        origin.offered.append(len(BODY)-N)
                    except (BrokenPipeError, ConnectionResetError):
                        pass

        self.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever,
                                       kwargs={"poll_interval": 0.02}, daemon=True)
        self.thread.start()
        self.url = "http://127.0.0.1:%d/model" % self.server.server_port

    def close(self):
        self.allow_range.set()
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(WAIT)


class Live:
    def __init__(self, argv):
        self.proc = subprocess.Popen(argv, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.lines = queue.Queue()

        def collect():
            for line in self.proc.stdout:
                self.lines.put(line.rstrip())
            self.lines.put(None)
        self.reader = threading.Thread(target=collect, daemon=True)
        self.reader.start()

    def until(self, expected):
        seen = []
        while True:
            try:
                msg = self.lines.get(timeout=WAIT)
            except queue.Empty:
                raise AssertionError(f"waiting for {expected!r}: {seen}") from None
            seen.append(msg)
            if msg == expected:
                return
            if msg is None or msg.startswith("REFUSED"):
                raise AssertionError(f"wanted {expected!r}: {seen}")

    def send(self, command):
        self.proc.stdin.write(command + "\n")
        self.proc.stdin.flush()

    def kill(self):
        if self.proc.poll() is None:
            self.proc.kill()
        self.proc.wait(timeout=WAIT)
        self.reader.join(timeout=WAIT)
        self.proc.stdin.close()
        self.proc.stdout.close()


class Proof(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.origin = Origin()
        self.addCleanup(self.origin.close)
        self.assertEqual(hashlib.sha256(BODY).hexdigest(), PIN)

    def argv(self, op, url=None, length=None, pin=None):
        return ["java", "-Xmx32m", "-cp", CLASSES, "PauseProbe", op, str(self.root),
                url or self.origin.url, str(length or len(BODY)), pin or PIN]

    def cli(self, op, expected, **kw):
        proc = subprocess.run(self.argv(op, **kw), input="", text=True,
                              capture_output=True, timeout=WAIT)
        self.assertEqual((proc.returncode, proc.stdout.strip()),
                         (2 if expected.startswith("REFUSED") else 0, expected),
                         f"{op}: {proc.stdout!r} {proc.stderr!r}")

    def start(self):
        live = Live(self.argv("capture"))
        self.addCleanup(live.kill)
        live.until("STAGED 8193")
        self.assertEqual(self.origin.requests, [FIRST])
        self.assertEqual(self.stage().read_bytes(), BODY[:N])
        self.assertFalse((self.root / "receipt").exists(), "optimistic receipt during live GET")
        return live

    def stage(self):
        paths = list(self.root.glob("*.part"))
        self.assertEqual(len(paths), 1)
        return paths[0]

    def pause(self, live=None):
        live = live or self.start()
        live.send("PAUSE")
        live.until("PAUSED 8193")
        self.assertTrue(self.origin.closed.wait(WAIT),
                        "first HTTP stream still open with its body withheld")
        self.assertEqual(self.origin.requests, [FIRST])
        self.assertEqual(self.stage().read_bytes(), BODY[:N])
        self.assertTrue((self.root / "receipt").is_file())
        return live

    def snapshot(self):
        # A read-only operation may update atime; it must not rewrite anything.
        state = {}
        for p in self.root.iterdir():
            if p.name == "writer.lock":
                continue
            st = p.lstat()
            state[p.name] = (st.st_ino, st.st_size, st.st_mtime_ns,
                             os.readlink(p) if p.is_symlink() else p.read_bytes())
        return state

    def test_real_pause_kill_cold_restore_and_explicit_range(self):
        live = self.pause()
        before = self.snapshot()
        for p in (self.stage(), self.root / "receipt"):
            self.assertEqual(p.stat().st_mode & 0o077, 0)
        live.send("STATUS")
        live.until("PAUSED 8193")
        live.kill()
        self.assertLess(live.proc.returncode, 0, "paused writer JVM was not killed")
        for _ in range(2):   # different JVMs, both cold
            self.cli("inspect", "PAUSED 8193")
        self.assertEqual(self.snapshot(), before)
        self.assertEqual(self.origin.requests, [FIRST])
        self.assertEqual(self.origin.offered, [N])
        print(f"ACK={N}; first peer closed; killed PID {live.proc.pid}; "
              "two cold reads: 0 GET, identical receipt and prefix", flush=True)
        self.cli("resume", "VERIFIED 24607")
        self.assertEqual(self.origin.requests, [FIRST, RANGE])
        self.assertEqual(self.stage().read_bytes(), BODY)
        self.assertEqual(hashlib.sha256(self.stage().read_bytes()).hexdigest(), PIN)
        self.cli("inspect", "VERIFIED 24607")
        self.cli("resume", "REFUSED ALREADY_COMPLETE")
        self.assertEqual(self.origin.requests, [FIRST, RANGE])
        print(f"explicit Range={RANGE[2][0]} If-Match={TAG}; "
              f"readback {len(BODY)} original bytes SHA-256 {PIN}", flush=True)

    def test_only_one_writer_during_capture_and_during_resume(self):
        live = self.start()
        self.cli("capture", "REFUSED BUSY")
        self.cli("resume", "REFUSED BUSY")
        self.cli("inspect", "REFUSED BUSY")
        self.pause(live)
        self.origin.allow_range.clear()
        first = Live(self.argv("resume"))
        self.addCleanup(first.kill)
        self.assertTrue(self.origin.range_seen.wait(WAIT), "explicit resume never reached server")
        self.cli("capture", "REFUSED BUSY")
        self.cli("resume", "REFUSED BUSY")
        self.assertEqual(self.origin.requests, [FIRST, RANGE])
        self.origin.allow_range.set()
        first.until("VERIFIED 24607")
        self.assertEqual(first.proc.wait(WAIT), 0)
        self.assertEqual(self.stage().read_bytes(), BODY)

    def test_kill_before_ack_is_interrupted_not_paused(self):
        live = self.start()
        live.kill()
        before = self.snapshot()
        self.cli("inspect", "REFUSED INTERRUPTED")
        self.cli("resume", "REFUSED INTERRUPTED")
        self.cli("capture", "REFUSED INTERRUPTED")
        self.assertEqual(self.snapshot(), before)
        self.assertEqual(self.origin.requests, [FIRST])

    def test_receipt_publish_failure_must_not_acknowledge_pause(self):
        live = self.start()
        # A directory with this name cannot be replaced by a regular file rename.
        (self.root / "receipt").mkdir()
        live.send("PAUSE")
        live.until("REFUSED CHECKPOINT_IO")
        self.assertEqual(live.proc.wait(WAIT), 2)
        self.assertTrue(self.origin.closed.wait(WAIT))
        self.assertEqual(self.stage().read_bytes(), BODY[:N])
        self.cli("resume", "REFUSED INVALID")
        self.assertEqual(self.origin.requests, [FIRST])
        self.assertFalse(list(self.root.glob("*.tmp")), "unpublished receipt remains")

    def local_refusal(self):
        before = self.snapshot()
        self.cli("inspect", "REFUSED INVALID")
        self.cli("resume", "REFUSED INVALID")
        self.cli("capture", "REFUSED INVALID")
        self.assertEqual(self.snapshot(), before)
        self.assertEqual(self.origin.requests, [FIRST], "invalid state caused an HTTP request")

    def test_truncated_receipt(self):
        self.pause()
        f = self.root / "receipt"
        f.write_bytes(f.read_bytes()[:9])
        self.local_refusal()

    def test_changed_receipt_same_length(self):
        self.pause()
        f = self.root / "receipt"
        data = f.read_bytes()
        self.assertIn(TAG.encode(), data)
        f.write_bytes(data.replace(TAG.encode(), b'"qa-version-B"'))
        self.local_refusal()

    def test_truncated_stage(self):
        self.pause()
        with self.stage().open("r+b") as f:
            f.truncate(N-1)
        self.local_refusal()

    def test_longer_stage(self):
        self.pause()
        with self.stage().open("ab") as f:
            f.write(b"x")
        self.local_refusal()

    def test_same_length_changed_stage(self):
        self.pause()
        with self.stage().open("r+b") as f:
            f.seek(97)
            f.write(bytes([BODY[97] ^ 4]))
        self.local_refusal()

    def test_replaced_stage_same_bytes(self):
        self.pause()
        p = self.stage()
        replacement = self.root / "new"
        replacement.write_bytes(p.read_bytes())
        replacement.chmod(0o600)
        replacement.replace(p)
        self.local_refusal()

    def test_symlink_stage(self):
        self.pause()
        p = self.stage()
        other = self.root / "untouched-original"
        p.rename(other)
        p.symlink_to(other)
        self.local_refusal()
        self.assertEqual(other.read_bytes(), BODY[:N])

    def test_wrong_trusted_catalog_sends_no_get(self):
        self.pause()
        before = self.snapshot()
        with OriginContext() as other:
            for bad in (dict(url=other.url), dict(length=len(BODY)+1), dict(pin="0"*64)):
                self.cli("resume", "REFUSED IDENTITY", **bad)
            self.assertEqual(other.requests, [])
        self.assertEqual(self.snapshot(), before)
        self.assertEqual(self.origin.requests, [FIRST])

    def test_stale_206_preserves_durable_receipt_and_stage(self):
        self.pause()
        before = self.snapshot()
        self.origin.range_tag = '"current-B"'
        self.cli("resume", "REFUSED VALIDATOR")
        self.assertEqual(self.snapshot(), before)
        self.cli("inspect", "PAUSED 8193")
        self.assertEqual(self.origin.requests, [FIRST, RANGE])

    def test_initial_weak_missing_duplicate_validator(self):
        for tags in (["W/"+TAG], [], [TAG, TAG]):
            with self.subTest(tags=tags):
                self.origin.first_tags = tags
                self.cli("capture", "REFUSED INITIAL_HEADERS")
                self.assertFalse((self.root / "receipt").exists())
                self.assertFalse(list(self.root.glob("*.part")))
        self.assertEqual(self.origin.requests, [FIRST]*3)

    def test_reject_noncanonical_source_before_contact(self):
        for suffix in ("?token=ephemeral", "#fragment", "/../model"):
            with self.subTest(suffix=suffix):
                self.cli("capture", "REFUSED CATALOG", url=self.origin.url + suffix)
        self.assertEqual(self.origin.requests, [])


class OriginContext(Origin):
    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.close()


if __name__ == "__main__":
    unittest.main(verbosity=2)
