#!/usr/bin/env python3
"""Local host controls for the test driver, NOT Android or product test evidence."""
import contextlib
import http.client
import io
import socket
import unittest
import run

class Controller(unittest.TestCase):
    def test_baseline_requires_expected_missing_control(self):
        failure = ("java.lang.AssertionError: PIPELINE_OWNED_UI: missing Local QA model selected\n"
                   "FAILURES!!!\nTests run: 1,  Failures: 1\n")
        with contextlib.redirect_stdout(io.StringIO()):
            run.verdict("baseline",failure,0,baseline=True)
            with self.assertRaises(AssertionError):
                run.verdict("baseline","OK (1 test)",0,baseline=True)
            with self.assertRaises(AssertionError):
                run.verdict("baseline",failure.replace("Local QA model selected","Studio launcher"),0,baseline=True)
            with self.assertRaises(AssertionError):
                run.verdict("baseline",failure,0,baseline=False)
            with self.assertRaises(AssertionError):
                run.verdict("green","OK (1 test)",1)
            run.verdict("green","OK (1 test)",0)

    def test_primary_peer_holds_actual_prefix_and_observes_close(self):
        self.roundtrip(8193)

    def test_secondary_peer_is_independent_boundary(self):
        self.roundtrip(5137)

    def roundtrip(self,n):
        previous=run.old.N
        run.old.N=n
        try:
            with run.old.OriginContext() as peer:
                with socket.create_connection(("127.0.0.1",peer.server.server_port),timeout=3) as client:
                    client.sendall(b"GET /model HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept-Encoding: identity\r\n\r\n")
                    data=b""
                    while b"\r\n\r\n" not in data: data+=client.recv(4096)
                    head,body=data.split(b"\r\n\r\n",1)
                    assert b"Content-Length: 24607" in head
                    while len(body)<n: body+=client.recv(n-len(body))
                    self.assertEqual(run.BODY[:n],body)
                    client.settimeout(.25)
                    with self.assertRaises(socket.timeout): client.recv(1)
                    self.assertFalse(peer.closed.is_set())
                self.assertTrue(peer.closed.wait(5))
                self.assertEqual([run.old.FIRST],peer.requests)
                self.assertEqual([n],peer.offered)
                if n==8193:
                    # Deliberately stale 206 accepts the original If-Match (server-side negative).
                    for tag in ('"stale"',run.old.TAG):
                        peer.range_tag=tag
                        c=http.client.HTTPConnection("127.0.0.1",peer.server.server_port,timeout=3)
                        try:
                            c.request("GET","/model",headers={"Accept-Encoding":"identity","Range":"bytes=8193-24606","If-Match":run.old.TAG})
                            r=c.getresponse()
                            self.assertEqual(206,r.status)
                            self.assertEqual(tag,r.getheader("ETag"))
                            self.assertEqual(run.BODY[n:],r.read())
                        finally:c.close()
                    self.assertEqual([run.old.FIRST,run.RANGE,run.RANGE],peer.requests)
        finally:run.old.N=previous

if __name__=="__main__":unittest.main()
