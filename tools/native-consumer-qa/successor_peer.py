"""Independent localhost-only HTTP origin for the disposable successor transfer.

All transmitted bytes are neutral synthetic ASCII R. A completed send is not proof of
provider installation; the separate Android observer must still read back the file.
"""
import hashlib
import re
import select
import socket
import socketserver
import threading
import time

PATH = "/retirement-provider"
TOTAL = 4_194_304
CHUNK = 65_536
PREFIX = 589_824
BODY = b"R" * TOTAL
PIN = "342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef"
TAG = '"qa-retirement-provider-v1"'
assert hashlib.sha256(BODY).hexdigest() == PIN
_HEADER = re.compile(rb"[!#$%&'*+.^_`|~0-9A-Za-z-]+")
_REQUEST = re.compile(rb"([A-Z]+) ([!-~]+) (HTTP/1\.[01])")
_MAX_HEADER = 16_384


class Peer:
    """One full GET, paced prefix, then an explicit external release.

    Records all accepted connections, every parsed request, successful socket sends
    and faults. No alternate route, Range, retry, redirect or live model origin.
    """
    def __init__(self):
        self.held = threading.Event()
        self.release = threading.Event()
        self.complete = threading.Event()
        self.faulted = threading.Event()
        self._stop = threading.Event()
        self._lock = threading.Lock()
        self._condition = threading.Condition(self._lock)
        self._requests = []
        self._faults = []
        self._flushed = 0
        self._accepted = 0
        self._active = {}
        self._entered = False
        peer = self

        class Server(socketserver.ThreadingTCPServer):
            daemon_threads = True

            def process_request(self, request, address):
                with peer._condition:
                    peer._accepted += 1
                    peer._active[request] = peer._accepted
                try:
                    super().process_request(request, address)
                except BaseException:
                    with peer._condition:
                        peer._active.pop(request, None)
                        peer._condition.notify_all()
                    raise

        class Handler(socketserver.BaseRequestHandler):
            def handle(self):
                try:
                    peer._serve(self.request)
                except (OSError, ValueError, AssertionError) as error:
                    peer._fault(str(error) or type(error).__name__)
                finally:
                    with peer._condition:
                        peer._active.pop(self.request, None)
                        peer._condition.notify_all()

        self.server = Server(("127.0.0.1", 0), Handler)
        self.server.server_port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever,
                                       kwargs={"poll_interval": 0.05}, daemon=True,
                                       name="qa-successor-origin")

    @property
    def connections(self):
        with self._lock:
            return self._accepted

    @property
    def requests(self):
        with self._lock:
            return tuple(self._requests)

    @property
    def flushed(self):
        with self._lock:
            return self._flushed

    @property
    def faults(self):
        with self._lock:
            return tuple(self._faults)

    def _fault(self, reason):
        with self._lock:
            self._faults.append(reason)
            self.faulted.set()

    @staticmethod
    def _reject(conn):
        try:
            conn.sendall(b"HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n")
        except OSError:
            pass

    def _read_request(self, conn, accepted_ordinal):
        raw = bytearray()
        end = time.monotonic() + 5
        while b"\r\n\r\n" not in raw:
            remaining = end - time.monotonic()
            if remaining <= 0 or len(raw) >= _MAX_HEADER:
                raise ValueError("incomplete or oversized request")
            conn.settimeout(remaining)
            new = conn.recv(min(4096, _MAX_HEADER - len(raw)))
            if not new:
                raise ValueError("client disconnected before complete request")
            raw.extend(new)
        header, _, trailer = bytes(raw).partition(b"\r\n\r\n")
        lines = header.split(b"\r\n")
        match = _REQUEST.fullmatch(lines[0])
        if match is None:
            raise ValueError("malformed request line")
        method, path, version = (field.decode("ascii") for field in match.groups())
        headers = {}
        for line in lines[1:]:
            name, sep, value = line.partition(b":")
            if not sep or not _HEADER.fullmatch(name) or any(c < 32 and c != 9 or c > 126 for c in value):
                raise ValueError("malformed HTTP header")
            headers.setdefault(name.lower(), []).append(value.strip().decode("ascii"))
        record = (method, path, version, tuple(headers.get(b"range", ())))
        with self._lock:
            self._requests.append(record)
        if accepted_ordinal != 1:
            raise ValueError("duplicate request")
        if method != "GET" or path != PATH or b"range" in headers:
            raise ValueError("unexpected method, path or Range")
        if (b"transfer-encoding" in headers or headers.get(b"content-length", ["0"]) != ["0"]
                or trailer):
            raise ValueError("unexpected HTTP request body or pipelined data")
        if version == "HTTP/1.1" and (len(headers.get(b"host", ())) != 1 or not headers[b"host"][0]):
            raise ValueError("missing or ambiguous Host")

    @staticmethod
    def _no_client_input(conn):
        # A FIN/RST or pipelined request during the intentionally held body is a
        # failure, not a signal to release. This socket is never used for another GET.
        if select.select([conn], [], [], 0)[0]:
            data = conn.recv(1, socket.MSG_PEEK)
            if not data:
                raise ValueError("client disconnected before body completion")
            raise ValueError("unexpected client input during response")

    def _serve(self, conn):
        with self._lock:
            accepted_ordinal = self._active[conn]
        try:
            self._read_request(conn, accepted_ordinal)
        except (OSError, ValueError):
            self._reject(conn)
            raise
        conn.settimeout(5)
        response = ("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/octet-stream\r\n"
                    f"ETag: {TAG}\r\nAccept-Ranges: bytes\r\nContent-Length: {TOTAL}\r\n\r\n")
        conn.sendall(response.encode("ascii"))
        for offset in range(0, TOTAL, CHUNK):
            if self._stop.is_set():
                raise ValueError("peer stopped before full body completion")
            if offset < PREFIX and self.release.is_set():
                raise ValueError("release preceded held prefix")
            if offset == PREFIX:
                self.held.set()
                deadline = time.monotonic() + 180
                while True:
                    if self._stop.is_set():
                        raise ValueError("peer stopped at held prefix")
                    self._no_client_input(conn)
                    if self.release.is_set():
                        break
                    if time.monotonic() >= deadline:
                        raise ValueError("explicit peer release timed out")
                    self.release.wait(0.05)
            conn.sendall(BODY[offset:offset + CHUNK])
            with self._lock:
                assert self._flushed == offset, "duplicate or disordered body send"
                self._flushed += CHUNK
            if offset < PREFIX - CHUNK:
                self._stop.wait(0.1)
        self.complete.set()

    def _assert(self, count, completed):
        with self._lock:
            assert not self._faults, tuple(self._faults)
            assert self._accepted == 1 and len(self._requests) == 1, (
                self._accepted, tuple(self._requests))
            method, path, version, ranges = self._requests[0]
            assert (method, path, ranges) == ("GET", PATH, ()) and version in (
                "HTTP/1.0", "HTTP/1.1"), self._requests
            assert self._flushed == count, self._flushed
            assert self.held.is_set()
            assert self.complete.is_set() == completed
            assert self.release.is_set() == completed

    def assert_held(self):
        self._assert(PREFIX, False)

    def assert_complete(self):
        self._assert(TOTAL, True)

    def __enter__(self):
        assert not self._entered
        self._entered = True
        self.thread.start()
        return self

    def __exit__(self, exc_type, *_):
        # Do not turn teardown into permission to send held bytes. Freeze accepts,
        # stop, interrupt remaining sockets, and wait for all workers boundedly.
        try:
            self.server.shutdown()
        finally:
            self.server.server_close()
            self._stop.set()
            with self._condition:
                active = tuple(self._active)
            for conn in active:
                try:
                    conn.shutdown(socket.SHUT_RDWR)
                except OSError:
                    pass
            self.thread.join(2)
            with self._condition:
                stopped = self._condition.wait_for(lambda: not self._active, timeout=6)
            if self.thread.is_alive() or not stopped:
                self._fault("origin shutdown did not drain all workers")
        if exc_type is None:
            self.assert_complete()
