"""Independent oracle negative controls. No emulator simulation."""
import hashlib
import unittest
from unittest.mock import patch
import reader_journey as r
import journey as j


class ReaderOracle(unittest.TestCase):
    pid = "1042"
    old = j.File(j.OLD,(0o100400,17,12,j.TOTAL,1,"123"))
    fresh = j.File(j.BODY,(0o100400,17,25,j.TOTAL,1,"124"))

    def encode(self, file, state, pid=None):
        n = j.PREFIX if state == "HOLD" else j.TOTAL
        return f"{pid or self.pid} {state} {file.identity[1]} {file.identity[2]} {j.TOTAL} {n} {hashlib.sha256(file.body[:n]).hexdigest()}\n".encode()

    def assert_bad(self, raw, state="HOLD", body=None):
        with self.assertRaises(AssertionError):
            r.assert_receipt(raw,self.pid,state,body or self.old)

    def test_independent_hash_and_inode_accept_each_expected_body_and_phase(self):
        for obj in (self.old,self.fresh):
            for state in ("HOLD","DONE"):
                seen = r.assert_receipt(self.encode(obj,state),self.pid,state,obj)
                self.assertEqual(seen.inode,obj.identity[2])

    def test_swapped_generation_rejected(self):
        self.assert_bad(self.encode(self.fresh,"HOLD"))
        self.assert_bad(self.encode(self.old,"DONE"),"DONE",self.fresh)

    def test_same_bytes_different_inode_rejected(self):
        replaced = self.old._replace(identity=(0o100400,17,983,j.TOTAL,1,"123"))
        self.assert_bad(self.encode(replaced,"HOLD"))

    def test_stale_pid_or_early_done_rejected(self):
        self.assert_bad(self.encode(self.old,"HOLD","1043"))
        self.assert_bad(self.encode(self.old,"DONE"))

    def test_tampered_prefix_hash_rejected(self):
        data = self.encode(self.old,"HOLD")
        self.assert_bad(data[:-65]+b"0"*64+b"\n")

    def test_wrong_size_or_consumed_rejected(self):
        data = self.encode(self.old,"HOLD")
        self.assert_bad(data.replace(b"24607",b"24608"))
        self.assert_bad(data.replace(b"8193",b"8192"))

    def test_refused_requires_distinct_strict_receipt(self):
        self.assertEqual(r.assert_receipt(b"1042 REFUSED\n",self.pid,"REFUSED").state,"REFUSED")
        with self.assertRaises(AssertionError):
            r.assert_receipt(self.encode(self.old,"HOLD"),self.pid,"REFUSED")
        with self.assertRaises(AssertionError):
            r.assert_receipt(b"1043 REFUSED\n",self.pid,"REFUSED")

    def test_trailing_or_noncanonical_record_rejected(self):
        data = self.encode(self.old,"HOLD")
        for bad in [data+b"\n",data.replace(b"1042",b"01042"),data.replace(b" 17 ",b" 017 "),data.rstrip(),data.replace(b"HOLD",b"hold")]:
            self.assert_bad(bad)


if __name__ == "__main__":
    unittest.main(verbosity=2)
