#!/usr/bin/env python3
"""Host tests for the same independent oracle used by the Android bridge observer."""
import hashlib
import http.client
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "model-pipeline-owned-qa"))
import repeat_peer as rp

MODEL = bytes((i * 19 + (i >> 5) * 11) & 255 for i in range(24607))
PIN = hashlib.sha256(MODEL).hexdigest()
JOB = "18bae401-5299-4542-b09f-22729f72ca3b"
OTHER = "18bae401-5299-4542-b09f-22729f72ca3c"
STREAM = "a6ab5a36-4dd5-4944-878c-c5a612d3140b"
NAME = "whisperseg-ja-asmr.onnx"
PREFIX = 8193

def make_db(prefix, data=MODEL, job=JOB, name=NAME, split_original=False):
    """Independent specimen encoder; never consumed by the Android application."""
    sha = lambda x: hashlib.sha256(x).hexdigest()
    identity = "\n".join((job, name, sha(b"http://127.0.0.1:37372/model"), str(len(data)), sha(data)))
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / "witness.sqlite"
        with sqlite3.connect(path) as db:
            db.executescript("""
                PRAGMA user_version=2;
                CREATE TABLE receipt(k,identity,stream,tag,prefix,psum,phase,original,osum);
                CREATE TABLE chunk(pos,kind,stream,body,proof);
            """)
            db.execute("INSERT INTO receipt VALUES (?,?,?,?,?,?,?,?,?)",
                (1,identity,STREAM,rp.TAG,prefix,sha(data[:prefix]),2 if prefix==len(data) else 1,
                 PREFIX,sha(data[:PREFIX])))
            for a,b,kind in ((0,PREFIX,"P"),(PREFIX,prefix,"R")):
                width = 4095 if split_original and kind=="P" else 4096
                for pos in range(a,b,width):
                    body=data[pos:min(pos+width,b)]
                    proof=sha(f"{identity}\n{STREAM}\n{kind}\n{pos}\n".encode("ascii")+body)
                    db.execute("INSERT INTO chunk VALUES (?,?,?,?,?)",(pos,kind,STREAM,body,proof))
        return path.read_bytes()

class Oracle(unittest.TestCase):
    def oracle(self, blob, prefix):
        return rp.snapshot_bytes(blob,JOB,prefix,PREFIX,body=MODEL,pin=PIN,name=NAME)

    def test_exact_resume_retains_original_rows(self):
        old=self.oracle(make_db(PREFIX),PREFIX)
        done=self.oracle(make_db(len(MODEL)),len(MODEL))
        rp.advanced(old,done,PREFIX,len(MODEL),body=MODEL)
        self.assertEqual(MODEL,b"".join(row[3] for row in done.rows))

    def test_same_size_but_wrong_pinned_body_refused(self):
        wrong=bytes([MODEL[0]^1])+MODEL[1:]
        with self.assertRaises(AssertionError):
            self.oracle(make_db(len(MODEL),data=wrong),len(MODEL))

    def test_wrong_generation_with_valid_self_consistent_pins_refused(self):
        with self.assertRaises(AssertionError):
            self.oracle(make_db(len(MODEL),job=OTHER),len(MODEL))

    def test_wrong_catalog_name_refused(self):
        with self.assertRaises(AssertionError):
            self.oracle(make_db(len(MODEL),name="qa-owned-original.bin"),len(MODEL))

    def test_rechunked_prefix_is_not_same_paused_rows(self):
        old=self.oracle(make_db(PREFIX),PREFIX)
        done=self.oracle(make_db(len(MODEL),split_original=True),len(MODEL))
        with self.assertRaises(AssertionError):
            rp.advanced(old,done,PREFIX,len(MODEL),body=MODEL)

    def test_peer_supplies_the_requested_custom_model_exactly(self):
        with rp.Peer([rp.Response(0,len(MODEL))],body=MODEL) as peer:
            c=http.client.HTTPConnection("127.0.0.1",peer.server.server_port,timeout=4)
            try:
                c.request("GET","/model",headers={"Accept-Encoding":"identity"})
                r=c.getresponse()
                self.assertEqual(200,r.status)
                self.assertEqual(MODEL,r.read())
            finally:
                c.close()
            self.assertEqual([rp.FIRST],peer.requests)

if __name__ == "__main__":
    unittest.main(verbosity=2)
