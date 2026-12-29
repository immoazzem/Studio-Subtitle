#!/usr/bin/env python3
"""Host controls for independent observer, not an Android runtime substitute."""
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import journey as j

JOB = "11111111-1111-4111-8111-111111111111"
OLD_ID = "22222222-2222-4222-8222-222222222222"
NEW_ID = "33333333-3333-4333-8333-333333333333"
OLDREF = f"{OLD_ID} {j.TOTAL} {j.OLD_PIN}\n".encode()
NEWREF = f"{NEW_ID} {j.TOTAL} {j.PIN}\n".encode()

class ObserverControls(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.store = self.root / j.DIR
        self.store.mkdir(parents=True)
        self.patchers = [
            patch.object(j,"record",self.record),
            patch.object(j,"entries",lambda p:{x.name for x in (self.root/p).iterdir()}),
            patch.object(j,"absent",lambda p:self.assertFalse((self.root/p).exists()))
        ]
        for p in self.patchers:
            p.start(); self.addCleanup(p.stop)
        self.write("writer.lock", b"")
        self.write("base.owner", b"PG-BASE-1\n"+OLDREF)
        self.write("active", b"PG-ACTIVE-1\n"+OLDREF)
        self.write(j.path_for(OLDREF),j.OLD)
        self.oldref,self.base,self.initial=j.base_snapshot()
        self.assertEqual(OLDREF,self.oldref)
    def record(self,path,cap=j.CAP):
        p=self.root/path
        st=p.lstat()
        b=p.read_bytes()
        self.assertLessEqual(len(b),cap)
        return j.File(b,(st.st_mode,st.st_dev,st.st_ino,st.st_size,st.st_nlink,str(st.st_mtime_ns)))
    def write(self,name,data):
        (self.store/name).write_bytes(data)
    def stage(self):
        self.write(j.path_for(NEWREF),j.BODY)
        self.write("operation",b"PG-OP-1\n"+JOB.encode()+b"\n"+OLDREF+NEWREF)
        self.write("pointer.next",b"PG-ACTIVE-1\n"+NEWREF)
    def observe(self,phase="staged",staged=None):
        return j.phases(JOB,self.oldref,self.base,self.initial,phase,staged)
    def commit(self):
        os.replace(self.store/"pointer.next",self.store/"active")
    def settle(self):
        os.rename(self.store/"operation",self.store/"settled")
    def test_full_sequence_uses_same_generation_and_exact_rename(self):
        self.stage(); stage=self.observe()
        self.assertEqual(stage,self.observe())
        self.commit();self.assertEqual(stage,self.observe("published",stage))
        self.settle();self.assertEqual(stage,self.observe("settled",stage))
    def test_noncanonical_reference_rejected(self):
        for ref in (NEWREF.replace(b"3333",b"333G",1), NEWREF.replace(b"24607",b"024607"),
                    NEWREF+b"\n",NEWREF.replace(j.PIN.encode(),j.PIN.upper().encode())):
            with self.subTest(ref=ref),self.assertRaises((AssertionError,ValueError)): j.ref(ref)
    def test_wrong_pointer_rejected(self):
        self.stage();self.write("pointer.next",b"PG-ACTIVE-1\n"+OLDREF)
        with self.assertRaises(AssertionError):self.observe()
    def test_unowned_inventory_rejected(self):
        self.stage();self.write("qa-unowned-decoy",b"")
        with self.assertRaises(AssertionError):self.observe()
    def test_corrupt_equal_length_candidate_rejected(self):
        self.stage();self.write(j.path_for(NEWREF),bytes([j.BODY[0]^1])+j.BODY[1:])
        with self.assertRaises(AssertionError):self.observe()
    def test_changed_old_bytes_rejected(self):
        self.stage();self.write(j.path_for(OLDREF),b"X"*j.TOTAL)
        with self.assertRaises(AssertionError):self.observe()
    def test_same_candidate_bytes_wrong_inode_rejected(self):
        self.stage();stage=self.observe()
        self.write("recreated",j.BODY);os.replace(self.store/"recreated",self.store/j.path_for(NEWREF))
        self.commit()
        with self.assertRaises(AssertionError):self.observe("published",stage)
    def test_same_pointer_bytes_wrong_inode_rejected(self):
        self.stage();stage=self.observe();self.commit()
        self.write("recreated",b"PG-ACTIVE-1\n"+NEWREF);os.replace(self.store/"recreated",self.store/"active")
        with self.assertRaises(AssertionError):self.observe("published",stage)
    def test_wrong_owner_rejected(self):
        self.stage();self.write("operation",b"PG-OP-1\n"+NEW_ID.encode()+b"\n"+OLDREF+NEWREF)
        with self.assertRaises(AssertionError):self.observe()
    def test_exact_legacy_record_and_origin_bytes(self):
        path=self.root/j.LEGACY;path.mkdir()
        (path/"legacy.bin").write_bytes(j.OLD);(path/"writer.lock").write_bytes(b"")
        receipt=("STUDIO_LEGACY_FIXTURE 1\n"+j.LEGACY_SOURCE_UUID+"\nTERMINAL\n"
                 +str(j.TOTAL)+"\n"+j.OLD_PIN+"\n").encode()
        (path/"legacy.receipt").write_bytes(receipt)
        self.assertEqual(j.legacy_snapshot()["legacy.bin"].body,j.OLD)
        (path/"legacy.receipt").write_bytes(receipt.replace(b"TERMINAL",b"ACTIVE"))
        with self.assertRaises(AssertionError):j.legacy_snapshot()

if __name__=="__main__":unittest.main()
