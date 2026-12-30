"""Bounded real-socket controls for the independent successor origin."""
import hashlib
import http.client
import socket
import unittest

from successor_peer import BODY, PATH, PIN, PREFIX, TAG, TOTAL, Peer


def client(peer):
    return http.client.HTTPConnection("127.0.0.1", peer.server.server_port, timeout=5)


def first(peer):
    conn = client(peer)
    conn.request("GET", PATH)
    response = conn.getresponse()
    assert response.status == 200
    assert response.getheader("Content-Length") == str(TOTAL)
    assert response.getheader("ETag") == TAG
    return conn, response


class SuccessorPeer(unittest.TestCase):
    def test_real_socket_prefix_gate_and_exact_finish(self):
        with Peer() as p:
            conn, response = first(p)
            try:
                prefix = response.read(PREFIX)
                self.assertEqual(prefix, BODY[:PREFIX])
                self.assertTrue(p.held.wait(5))
                p.assert_held()
                self.assertEqual(p.flushed, PREFIX)
                self.assertFalse(p.complete.wait(0.1))
                self.assertEqual(p.flushed, PREFIX)
                p.release.set()
                rest = response.read()
                self.assertTrue(p.complete.wait(5))
                p.assert_complete()
                self.assertEqual(len(prefix + rest), TOTAL)
                self.assertEqual(hashlib.sha256(prefix + rest).hexdigest(), PIN)
                self.assertEqual(prefix + rest, BODY)
            finally:
                response.close()
                conn.close()
        self.assertFalse(p.thread.is_alive())

    def test_duplicate_during_hold_recorded_and_rejected(self):
        with self.assertRaises(AssertionError):
            with Peer() as p:
                conn, response = first(p)
                duplicate = client(p)
                try:
                    self.assertEqual(response.read(PREFIX), BODY[:PREFIX])
                    self.assertTrue(p.held.wait(5)); p.assert_held()
                    duplicate.request("GET", PATH)
                    denied = duplicate.getresponse()
                    self.assertEqual(denied.status, 400)
                    denied.close()
                    self.assertTrue(p.faulted.wait(5))
                    self.assertEqual(len(p.requests), 2)
                    self.assertIn("duplicate request", p.faults)
                    self.assertEqual(p.flushed, PREFIX)
                finally:
                    duplicate.close(); response.close(); conn.close()
        self.assertFalse(p.complete.is_set())

    def test_late_duplicate_after_full_send_cannot_pass(self):
        with self.assertRaises(AssertionError):
            with Peer() as p:
                conn, response = first(p)
                try:
                    self.assertEqual(response.read(PREFIX), BODY[:PREFIX])
                    self.assertTrue(p.held.wait(5)); p.release.set()
                    self.assertEqual(response.read(), BODY[PREFIX:])
                    self.assertTrue(p.complete.wait(5)); p.assert_complete()
                finally:
                    response.close(); conn.close()
                late = client(p)
                try:
                    late.request("GET", PATH)
                    denied = late.getresponse()
                    self.assertEqual(denied.status, 400); denied.close()
                    self.assertTrue(p.faulted.wait(5))
                    self.assertEqual(len(p.requests), 2)
                finally:
                    late.close()

    def test_range_and_wrong_route_fail_closed(self):
        for path, headers in [(PATH, {"Range": "bytes=1-"}), ("/model", {})]:
            with self.subTest(path=path, headers=headers):
                with self.assertRaises(AssertionError):
                    with Peer() as p:
                        conn = client(p)
                        try:
                            conn.request("GET", path, headers=headers)
                            denied = conn.getresponse()
                            self.assertEqual(denied.status, 400); denied.close()
                            self.assertTrue(p.faulted.wait(5))
                            self.assertEqual(len(p.requests), 1)
                            self.assertEqual(p.flushed, 0)
                        finally:
                            conn.close()
                self.assertFalse(p.complete.is_set())

    def test_malformed_and_truncated_requests_detected(self):
        for data in [b"GET BAD REQUEST\r\n\r\n", b"GET /retirement-provider HTTP/1.1\r\n"]:
            with self.subTest(data=data):
                with self.assertRaises(AssertionError):
                    with Peer() as p:
                        with socket.create_connection(("127.0.0.1", p.server.server_port), 5) as conn:
                            conn.sendall(data)
                            conn.shutdown(socket.SHUT_WR)
                            self.assertIn(b"400 Bad Request", conn.recv(4096))
                            self.assertTrue(p.faulted.wait(5))
                            self.assertEqual(p.flushed, 0)
                self.assertFalse(p.complete.is_set())

    def test_malformed_first_connection_cannot_authorize_a_second(self):
        with self.assertRaises(AssertionError):
            with Peer() as p:
                with socket.create_connection(("127.0.0.1", p.server.server_port), 5) as conn:
                    conn.sendall(b"bad\r\n\r\n")
                    self.assertIn(b"400 Bad Request", conn.recv(4096))
                self.assertTrue(p.faulted.wait(5))
                retry = client(p)
                try:
                    retry.request("GET", PATH)
                    denied = retry.getresponse()
                    self.assertEqual(denied.status, 400); denied.close()
                    self.assertEqual(p.flushed, 0)
                finally:
                    retry.close()
        self.assertFalse(p.held.is_set() or p.complete.is_set())

    def test_disconnect_at_prefix_never_reports_completion(self):
        with self.assertRaises(AssertionError):
            with Peer() as p:
                with socket.create_connection(("127.0.0.1", p.server.server_port), 5) as conn:
                    conn.sendall(f"GET {PATH} HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".encode())
                    received = bytearray()
                    while len(received.split(b"\r\n\r\n", 1)[-1]) < PREFIX or b"\r\n\r\n" not in received:
                        chunk = conn.recv(65536)
                        self.assertTrue(chunk)
                        received.extend(chunk)
                    self.assertEqual(received.split(b"\r\n\r\n", 1)[1], BODY[:PREFIX])
                    self.assertTrue(p.held.wait(5)); p.assert_held()
                    conn.shutdown(socket.SHUT_RDWR)
                self.assertTrue(p.faulted.wait(5))
                self.assertIn("client disconnected before body completion", p.faults)
                self.assertEqual(p.flushed, PREFIX)
        self.assertFalse(p.complete.is_set())

    def test_teardown_does_not_release_held_body(self):
        with self.assertRaises(AssertionError):
            with Peer() as p:
                conn, response = first(p)
                try:
                    self.assertEqual(response.read(PREFIX), BODY[:PREFIX])
                    self.assertTrue(p.held.wait(5)); p.assert_held()
                finally:
                    # Context exit itself must not permit or synthesize completion.
                    response.close(); conn.close()
        self.assertFalse(p.release.is_set() or p.complete.is_set())
        self.assertEqual(p.flushed, PREFIX)
        self.assertFalse(p.thread.is_alive())


if __name__ == "__main__":
    unittest.main(verbosity=2)
