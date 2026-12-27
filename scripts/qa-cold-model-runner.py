#!/usr/bin/env python3
"""Host-owned synthetic HTTP fixture survives a deliberate QA app-process death.

Run only on the disposable API 35 emulator after the provider readiness test.
Do not force-stop or clear the package between the two instrumentation phases.
"""
import argparse
import contextlib
import http.server
import os
import re
import subprocess
import threading
import time

PACKAGE = "com.studiosubtitle"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
TEST = PACKAGE + ".ModelDownloadControlJourneyTest"
PORT = 37371
CHUNK = 65536
TOTAL = CHUNK * 64
KEYS = ("speech", "vad", "other")
CASES = ("stop", "complete", "conflict", "error", "admitted", "swapped")


def adb(*args, check=True, timeout=20):
    return subprocess.run(["adb", *args], check=check, text=True,
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          timeout=timeout)


def wait_for(label, test, seconds=60):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = test()
        if result:
            return result
        time.sleep(0.2)
    raise RuntimeError("Timed out: " + label)


class Fixture(http.server.ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, case):
        self.case = case
        self.changed = threading.Condition()
        self.levels = dict.fromkeys(KEYS, 9)
        self.gets = dict.fromkeys(KEYS, 0)
        self.sent = dict.fromkeys(KEYS, 0)
        self.closing = False
        super().__init__(("127.0.0.1", PORT), Handler)

    def release(self, **levels):
        with self.changed:
            self.levels.update(levels)
            self.changed.notify_all()

    def await_bytes(self, **levels):
        def reached():
            with self.changed:
                return all(self.sent[k] >= n * CHUNK for k, n in levels.items())
        wait_for("host served released chunks: " + repr(levels), reached)
        with self.changed:
            print("Host byte offsets after death:", dict(self.sent), flush=True)

    def close_handlers(self):
        with self.changed:
            self.closing = True
            self.changed.notify_all()


class Handler(http.server.BaseHTTPRequestHandler):
    # Close only after the body has completed or Android removes its row.
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        print("HTTP", self.server.case, fmt % args, flush=True)

    def empty(self, status, headers=None):
        self.send_response(status)
        for key, value in (headers or {}).items():
            self.send_header(key, value)
        self.send_header("Content-Length", "0")
        self.send_header("Connection", "close")
        self.end_headers()

    def do_GET(self):
        key = self.path.removeprefix("/")
        fixture = self.server
        self.close_connection = True
        if key not in KEYS:
            self.empty(404)
            return
        with fixture.changed:
            fixture.gets[key] += 1
        if fixture.case == "error" and key == "speech":
            self.empty(404)
            return
        tag = '"' + key + '-v1"'
        if self.headers.get("If-Match", tag) != tag:
            self.empty(412)
            return
        request_range = self.headers.get("Range")
        use_range = request_range is not None and self.headers.get("If-Range", tag) == tag
        offset = 0
        if use_range:
            match = re.fullmatch(r"bytes=([0-9]+)-", request_range)
            if match is None or int(match.group(1)) >= TOTAL:
                self.empty(416, {"Content-Range": f"bytes */{TOTAL}"})
                return
            offset = int(match.group(1))
        self.send_response(206 if use_range else 200)
        if use_range:
            self.send_header("Content-Range", f"bytes {offset}-{TOTAL-1}/{TOTAL}")
        self.send_header("Content-Length", str(TOTAL-offset))
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("ETag", tag)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Connection", "close")
        self.end_headers()
        data = (b"S" if key == "speech" else b"V") * CHUNK
        self.connection.settimeout(15)
        try:
            for i in range(offset // CHUNK, 64):
                with fixture.changed:
                    fixture.changed.wait_for(
                        lambda: fixture.closing or i < fixture.levels[key])
                    if fixture.closing:
                        return
                    partial = fixture.levels[key] < 64
                skip = offset % CHUNK if i == offset // CHUNK else 0
                self.wfile.write(data[skip:])
                self.wfile.flush()
                with fixture.changed:
                    fixture.sent[key] = max(fixture.sent[key], (i+1) * CHUNK)
                    fixture.changed.notify_all()
                # Match the in-process fixture: allow DownloadProvider's persisted
                # progress counter time to catch up while a partial transfer is gated.
                if partial:
                    time.sleep(0.45)
        except OSError as exc:
            print(f"{fixture.case}: {key} stream closed: {exc}", flush=True)


@contextlib.contextmanager
def fixture_for(case):
    fixture = Fixture(case)
    thread = threading.Thread(target=fixture.serve_forever, daemon=True)
    thread.start()
    try:
        yield fixture
    finally:
        fixture.close_handlers()
        fixture.shutdown()
        fixture.server_close()
        thread.join(timeout=5)


def instrumentation(case, method):
    return ["adb", "shell", "am", "instrument", "-w", "-e", "modelFixture",
            "loopback", "-e", "coldCase", case, "-e", "class",
            TEST + "#" + method, RUNNER]


def package_pids():
    result = adb("shell", "pidof", PACKAGE, check=False)
    out = result.stdout.strip()
    if result.returncode == 1 and not out:
        return []
    if result.returncode != 0 or not re.fullmatch(r"[0-9]+(?:\s+[0-9]+)*", out):
        raise RuntimeError("Unable to read exact package PID: " + repr(result))
    return out.split()


def execute_case(case):
    print("\n==== COLD CASE", case, "====", flush=True)
    # Clears are allowed only between independent cases on this disposable emulator.
    result = adb("shell", "pm", "clear", PACKAGE)
    if result.stdout.strip() != "Success":
        raise RuntimeError("App clear failed: " + result.stdout)
    with fixture_for(case) as fixture:
        prepare = subprocess.Popen(
            instrumentation(case, "coldPrepareForHostDeath"), text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        try:
            def marker_ready():
                if prepare.poll() is not None:
                    raise RuntimeError("Prephase exited before host death:\n" + prepare.communicate()[0])
                marker = adb("shell", "run-as", PACKAGE, "cat",
                             "files/qa-cold-ready", check=False)
                if marker.returncode != 0:
                    return False
                pid = marker.stdout.strip()
                if not re.fullmatch(r"[1-9][0-9]*", pid):
                    # The app syncs its PID before host reads. A tiny partially
                    # written marker is not authorization to kill any process.
                    return False
                return pid if package_pids() == [pid] else False
            pid = wait_for("synced marker and exact current application PID", marker_ready, 180)
            if prepare.poll() is not None or package_pids() != [pid]:
                raise RuntimeError("Marker no longer belongs to the live instrumentation app")
            print(f"{case}: marker and pidof agree: {pid}; killing only that PID", flush=True)
            killed = adb("shell", "run-as", PACKAGE, "kill", "-9", pid)
            if killed.stdout.strip():
                print("kill:", killed.stdout, flush=True)
            wait_for("previous PID gone", lambda: pid not in package_pids())
            pre_log, _ = prepare.communicate(timeout=40)
            print("Prephase instrumentation (expected process crash):\n" + pre_log, flush=True)
            if not re.search(r"shortMsg\s*=\s*Process crashed", pre_log, re.IGNORECASE):
                raise RuntimeError("Prephase did not report the expected instrumentation process crash")
            if re.search(r"^OK \(", pre_log, re.MULTILINE):
                raise RuntimeError("Prephase returned normally instead of dying")
        finally:
            if prepare.poll() is None:
                prepare.terminate()
                prepare.communicate(timeout=10)
        # The HTTP server was not in the app process. OS-owned connections
        # survive the death. Never launch the app until these gates are released.
        levels = {"vad": 64}
        if case in ("stop", "admitted", "swapped"):
            levels["speech"] = 30
        elif case in ("complete", "conflict"):
            levels["speech"] = 64
        fixture.release(**levels)
        fixture.await_bytes(**levels)
        # The second instrumentation verifies terminal/partial rows and original
        # bytes before the test's actual LauncherActivity start (not host surrogates).
        verify = subprocess.run(
            instrumentation(case, "coldVerifyAfterHostDeath"), text=True,
            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=240)
        print("Postphase instrumentation:\n" + verify.stdout, flush=True)
        with fixture.changed:
            actual = dict(fixture.gets)
        expected = {"speech": 1, "vad": 1, "other": 1 if case in ("stop", "admitted", "swapped") else 0}
        print(f"{case}: HTTP GET counts actual={actual}, expected={expected}", flush=True)
        if verify.returncode != 0 or not re.search(r"^OK \(1 test\)\s*$", verify.stdout, re.MULTILINE):
            raise RuntimeError("Postphase failed (no OK (1 test))")
        if actual != expected:
            raise RuntimeError("Unexpected HTTP GETs: re-request or missing original request")
        print(case + ": verified both phases and HTTP request counts", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("cases", nargs="*", help="Any subset of: " + ", ".join(CASES))
    args = parser.parse_args()
    cases = args.cases or CASES
    if len(cases) != len(set(cases)) or any(case not in CASES for case in cases):
        parser.error("Specify each valid case at most once")
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("GITHUB_REF") != "refs/heads/qa/model-download-cold-selection":
        raise SystemExit("Run only in the isolated QA workflow")
    if not any(adb("shell", "getprop", prop).stdout.strip() == "1"
               for prop in ("ro.kernel.qemu", "ro.boot.qemu")):
        raise SystemExit("Refusing to clear or kill app on a non-emulator device")
    failures = []
    adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
    try:
        for case in cases:
            try:
                execute_case(case)
            except Exception as exc:
                failures.append(case)
                print(f"{case}: FAILED: {exc}", flush=True)
        print("Cold cases:", list(cases), "; failures:", failures, flush=True)
    finally:
        adb("reverse", "--remove", f"tcp:{PORT}")
    return int(bool(failures))


if __name__ == "__main__":
    raise SystemExit(main())
