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
            patch.object(j,"creation_stamp",self.creation_stamp),
            patch.object(j,"owner_uid",lambda path:(self.root/path).stat().st_uid),
            patch.object(j,"birthtime",lambda path:None),
            patch.object(j,"entries",lambda p:{x.name for x in (self.root/p).iterdir()}),
            patch.object(j,"absent",lambda p:self.assertFalse((self.root/p).exists()))
        ]
        for p in self.patchers:
            p.start(); self.addCleanup(p.stop)
        self.write("writer.lock", b"")
        self.write("readers.lock", b"")
        self.write("base.owner", b"PG-BASE-1\n"+OLDREF)
        self.write("active", b"PG-ACTIVE-1\n"+OLDREF)
        self.write(j.path_for(OLDREF),j.OLD)
        (self.store/j.path_for(OLDREF)).chmod(0o400)
        (self.store/"readers.lock").chmod(0o600)
        (self.store/"writer.lock").chmod(0o600)
        def stamp(name):
            st=(self.store/name).stat()
            return f"{st.st_dev} {st.st_ino} {st.st_ctime_ns//10**9} {st.st_ctime_ns%10**9}\n".encode()
        self.write("base.creation",b"PG-CREATION-1\n"+OLDREF+b"".join(map(stamp,(j.path_for(OLDREF),"readers.lock","writer.lock")))+self.stable(j.path_for(OLDREF)))
        (self.store/"base.creation").chmod(0o400)
        self.oldref,self.base,self.initial=j.base_snapshot()
        self.assertEqual(OLDREF,self.oldref)
    def creation_stamp(self,path,modtime=False):
        st=(self.root/path).stat()
        ns=st.st_mtime_ns if modtime else st.st_ctime_ns
        return st.st_dev,st.st_ino,ns//10**9,ns%10**9
    def stable(self,name):
        # Deliberately synthetic witness values for testing observer parsing only, not a kernel capability claim.
        st=(self.store/name).stat()
        return f"{st.st_dev} {st.st_ino} 1 2 3 {st.st_uid} 61267\n".encode()
    def record(self,path,cap=j.CAP,links=None):
        p=self.root/path
        st=p.lstat()
        b=p.read_bytes()
        self.assertLessEqual(len(b),cap)
        return j.File(b,(st.st_mode,st.st_dev,st.st_ino,st.st_size,st.st_nlink,str(st.st_mtime_ns)))
    def write(self,name,data):
        (self.store/name).write_bytes(data)
    def stage(self):
        self.write(j.path_for(NEWREF),j.BODY)
        (self.store/j.path_for(NEWREF)).chmod(0o400)
        self.write("operation",b"PG-OP-1\n"+JOB.encode()+b"\n"+OLDREF+NEWREF)
        self.write("pointer.next",b"PG-ACTIVE-1\n"+NEWREF)
        self.write("retire.ready",b"PG-RETIRE-1\n"+JOB.encode()+b"\n"+OLDREF+NEWREF)
        (self.store/"retire.ready").chmod(0o400)
        self.write("retire.issuance",b"PG-ISSUANCE-2\n"+JOB.encode()+b"\n"+NEWREF+self.stable(j.path_for(NEWREF))+(" ".join(map(str,self.creation_stamp(j.DIR+"/"+j.path_for(NEWREF))))+"\n").encode()+self.stable("retire.ready")+b"1"*64+b"\n")
        (self.store/"retire.issuance").chmod(0o400)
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
        self.stage();path=self.store/j.path_for(NEWREF);path.chmod(0o600)
        self.write(j.path_for(NEWREF),bytes([j.BODY[0]^1])+j.BODY[1:]);path.chmod(0o400)
        with self.assertRaises(AssertionError):self.observe()
    def test_changed_old_bytes_rejected(self):
        self.stage();old=self.store/j.path_for(OLDREF);old.chmod(0o600)
        self.write(j.path_for(OLDREF),b"X"*j.TOTAL);old.chmod(0o400)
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
