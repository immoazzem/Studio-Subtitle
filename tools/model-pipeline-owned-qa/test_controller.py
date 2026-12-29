#!/usr/bin/env python3
"""Local host controls for the test driver, NOT Android or product test evidence."""
import contextlib
import http.client
import io
import socket
import unittest
import hashlib
import tempfile
import sqlite3
from pathlib import Path
import repeat_peer as rp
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
        # Exercise actual HTTP bytes, premature EOF and observed client closes,
        # not mock response objects. No adb or product runtime is used.
        first, later = 5137,13589
        specs = [rp.Response(0,first,"hold"),rp.Response(first,later-first,"hold"),
                 rp.Response(later,0,"stale"),rp.Response(later,733,"truncated"),
                 rp.Response(later,len(rp.BODY)-later)]
        with rp.Peer(specs) as peer:
            for i,(start,count,mode) in enumerate(specs):
                with socket.create_connection(("127.0.0.1",peer.server.server_port),timeout=3) as c:
                    headers = f"Range: bytes={start}-24606\r\nIf-Match: {rp.TAG}\r\n" if start else ""
                    c.sendall(("GET /model HTTP/1.1\r\nHost: localhost\r\nAccept-Encoding: identity\r\n"
                               +headers+"\r\n").encode())
                    data=b""
                    while b"\r\n\r\n" not in data:
                        got=c.recv(4096); self.assertTrue(got); data+=got
                    head,body=data.split(b"\r\n\r\n",1)
                    self.assertIn(f"Content-Length: {24607-start}".encode(),head)
                    self.assertIn(b"206" if start else b"200",head)
                    if start:self.assertIn(f"Content-Range: bytes {start}-24606/24607".encode(),head)
                    self.assertIn(b'ETag: "stale"' if mode=="stale" else b'ETag: "qa-version-A"',head)
                    while len(body)<count:
                        got=c.recv(count-len(body)); self.assertTrue(got);body+=got
                    self.assertEqual(rp.BODY[start:start+count],body)
                    if mode=="hold":
                        c.settimeout(.2)
                        with self.assertRaises(socket.timeout):c.recv(1)
                        self.assertFalse(peer.closed[i].is_set())
                    else:self.assertEqual(b"",c.recv(1))
                if mode=="hold": self.assertTrue(peer.closed[i].wait(5))
            self.assertEqual([rp.FIRST,rp.range_request(first)]+[rp.range_request(later)]*3,peer.requests)
            self.assertEqual([(i,start,count) for i,(start,count,_) in enumerate(specs)],peer.offered)

    def test_direct_peer_sends_whole_200(self):
        with rp.Peer([rp.Response(0,24607)]) as peer:
            c=http.client.HTTPConnection("127.0.0.1",peer.server.server_port,timeout=3)
            try:
                c.request("GET","/model",headers={"Accept-Encoding":"identity"})
                r=c.getresponse()
                self.assertEqual(200,r.status)
                self.assertEqual(rp.BODY,r.read())
                self.assertEqual([rp.FIRST],peer.requests)
                self.assertEqual([(0,0,24607)],peer.offered)
            finally:c.close()

    def test_v2_oracle_rejects_rewritten_rows_even_if_valid(self):
        generation="11111111-1111-4111-8111-111111111111"
        stream="22222222-2222-4222-8222-222222222222"
        sha=lambda b:hashlib.sha256(b).hexdigest()
        spec="\n".join([generation,"qa-owned-original.bin",sha(b"http://127.0.0.1:37372/model"),"24607",rp.PIN])
        with tempfile.TemporaryDirectory() as d:
            path=Path(d)/"test.sqlite"
            conn=sqlite3.connect(path)
            conn.executescript("CREATE TABLE receipt(k INTEGER PRIMARY KEY,identity TEXT,stream TEXT,tag TEXT,prefix INTEGER,psum TEXT,phase INTEGER,original INTEGER,osum TEXT); CREATE TABLE chunk(pos INTEGER PRIMARY KEY,kind TEXT,stream TEXT,body BLOB,proof TEXT); PRAGMA user_version=2;")
            def row(pos,count,kind):
                b=rp.BODY[pos:pos+count]
                conn.execute("INSERT INTO chunk VALUES(?,?,?,?,?)",(pos,kind,stream,b,sha(f"{spec}\n{stream}\n{kind}\n{pos}\n".encode()+b)))
            conn.execute("INSERT INTO receipt VALUES(1,?,?,?,?,?,?,?,?)",(spec,stream,rp.TAG,5137,sha(rp.BODY[:5137]),1,5137,sha(rp.BODY[:5137])))
            row(0,4096,"P");row(4096,1041,"P");conn.commit()
            before=rp.snapshot_bytes(path.read_bytes(),generation,5137,5137)
            row(5137,4096,"R");row(9233,4096,"R");row(13329,260,"R")
            conn.execute("UPDATE receipt SET prefix=13589,psum=?",(sha(rp.BODY[:13589]),));conn.commit()
            after=rp.snapshot_bytes(path.read_bytes(),generation,13589,5137)
            rp.advanced(before,after,5137,13589)
            # Same bytes and valid proofs alone insufficient if old row partition was rewritten.
            conn.execute("DELETE FROM chunk WHERE pos<5137")
            row(0,3000,"P");row(3000,2137,"P");conn.commit()
            rewritten=rp.snapshot_bytes(path.read_bytes(),generation,13589,5137)
            with self.assertRaises(AssertionError):rp.advanced(before,rewritten,5137,13589)
            conn.execute("UPDATE chunk SET proof='bad' WHERE pos=0");conn.commit()
            with self.assertRaises(AssertionError):rp.snapshot_bytes(path.read_bytes(),generation,13589,5137)
            conn.close()

    def test_repeat_baseline_rejects_wrong_missing_control(self):
        failure="java.lang.AssertionError: PIPELINE_OWNED_UI: missing Pause download during live resumed suffix (sampled while held)\nFAILURES!!!\nTests run: 1, Failures: 1\n"
        with contextlib.redirect_stdout(io.StringIO()):
            run.verdict("repeat",failure,0,baseline="Pause download during live resumed suffix (sampled while held)")
            with self.assertRaises(AssertionError):
                run.verdict("repeat",failure.replace("Pause download during live resumed suffix (sampled while held)","Resuming QA model"),0,baseline="Pause download during live resumed suffix (sampled while held)")
            with self.assertRaises(AssertionError):
                run.verdict("repeat",failure.replace("Pause download during live resumed suffix (sampled while held)","Pause download during resumed suffix"),0,baseline="Pause download during live resumed suffix (sampled while held)")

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
